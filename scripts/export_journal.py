#!/usr/bin/env python3
"""Create a private, resumable, owner-scoped HikeJournal export."""

from __future__ import annotations

import argparse
import csv
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import UTC, datetime
import hashlib
import html
import json
import mimetypes
import os
from pathlib import Path
import re
import stat
import sys
import tempfile
from typing import Any, Iterable
from urllib.parse import urlsplit
from uuid import UUID, uuid4

from hike_journal.config import settings
from hike_journal.services.storage import StorageService
from hike_journal.services.supabase_transport import build_supabase_client


FORMAT_VERSION = 1
PAGE_SIZE = 500
IN_FILTER_SIZE = 200
MAX_WORKERS = 6
EXCLUDED_TABLES = {
    "app_users_sensitive_fields",
    "mobile_user_sessions",
    "mobile_inat_credentials",
    "mobile_api_jobs",
    "app_entitlements",
    "app_entitlement_events",
    "app_quota_reservations",
    "user_identities",
}
ROW_KEYS: dict[str, tuple[str, ...]] = {
    "hikes": ("id",),
    "photos": ("id",),
    "species_observations": ("id",),
    "identification_events": ("id",),
    "observation_annotations": ("id",),
    "field_marks": ("id",),
    "hike_weather_snapshots": ("id",),
    "hike_route_imports": ("id",),
    "hike_locations": ("id",),
    "hike_location_tags": ("hike_id", "location_id"),
    "species_quests": ("id",),
    "species_quest_taxa": ("quest_id", "taxon_id"),
    "field_checklists": ("id",),
    "field_checklist_entries": ("id",),
    "field_checklist_operations": ("operation_id",),
    "inat_update_jobs": ("id",),
    "inat_sync_decisions": ("id",),
    "inat_sync_operations": ("operation_id",),
    "second_look_candidates": ("id",),
    "journal_research_questions": ("id",),
    "journal_research_question_photos": ("id",),
    "journal_research_question_events": ("id",),
    "second_look_operations": ("operation_id",),
    "field_guide_photo_reviews": ("id",),
    "field_guide_blind_spot_actions": ("id",),
    "trail_medal_unlocks": ("id",),
    "journal_report_preferences": ("owner_user_id",),
    "journal_yearbook_edits": ("id",),
}
ORDER_KEYS: dict[str, tuple[str, ...]] = {
    "hike_location_tags": ("hike_id", "location_id"),
    "species_quest_taxa": ("quest_id", "taxon_id"),
}
USER_TEXT_FIELDS_TO_REDACT = {
    "address",
    "caption",
    "description",
    "location_name",
    "place_name",
    "notes",
    "source_file_name",
}
COORDINATE_KEYS = {
    "lat", "lng", "latitude", "longitude", "start_lat", "start_lng",
    "end_lat", "end_lng", "anchor_lat", "anchor_lng", "gps_latitude",
    "gps_longitude", "route_geojson", "track_geojson", "exif_json",
}
SECRET_KEY_PARTS = {
    "access_token", "refresh_token", "encrypted_access_token", "client_secret",
    "authorization", "signed_url", "write_url", "session", "secret",
}
URL_FIELDS_TO_OMIT = {
    "public_url", "source_public_url", "thumbnail_url", "image_url", "download_url",
    "signed_url", "write_url", "storage_path", "source_storage_path",
}
PLACE_FIELDS_TO_REDACT = {
    "slug", "location_type", "source", "source_url", "source_slug", "state",
    "region", "county", "manager_name", "manager_type", "aliases",
}
IDENTITY_FIELDS_TO_REDACT = {
    "email", "owner_email", "owner_subject", "owner_user_id", "google_subject",
    "provider_subject", "picture_url",
}


class ExportError(RuntimeError):
    pass


def utc_now() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


def canonical_json(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), default=str)


def fingerprint(value: Any) -> str:
    return hashlib.sha256(canonical_json(value).encode("utf-8")).hexdigest()


def sha256_file(path: Path, chunk_size: int = 1024 * 1024) -> tuple[str, int]:
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        while chunk := stream.read(chunk_size):
            digest.update(chunk)
            size += len(chunk)
    return digest.hexdigest(), size


def safe_error(error: BaseException) -> str:
    message = re.sub(r"https?://\S+", "[request URL omitted]", str(error))
    message = re.sub(r"(?i)(bearer\s+)[^\s,;]+", r"\1[redacted]", message)
    return f"{type(error).__name__}: {message[:500]}"


def missing_column(error: BaseException, column: str) -> bool:
    message = str(error).lower()
    code = str(getattr(error, "code", "") or "").upper()
    return column.lower() in message and (
        code in {"42703", "PGRST204"}
        or "does not exist" in message
        or "schema cache" in message
        or "could not find" in message
    )


def row_key(table: str, row: dict[str, Any]) -> tuple[str, ...]:
    keys = ROW_KEYS.get(table, ("id",))
    if all(row.get(key) is not None for key in keys):
        return tuple(str(row[key]) for key in keys)
    return (fingerprint(row),)


def merge_unique(table: str, *groups: Iterable[dict[str, Any]]) -> list[dict[str, Any]]:
    by_key: dict[tuple[str, ...], dict[str, Any]] = {}
    for group in groups:
        for row in group:
            by_key[row_key(table, row)] = row
    return sorted(by_key.values(), key=lambda row: row_key(table, row))


class JournalReader:
    """Reads personal records through explicit canonical and legacy owner filters."""

    def __init__(self, client: Any, owner_id: str, *, page_size: int = PAGE_SIZE):
        self.client = client
        self.owner_id = owner_id
        self.page_size = page_size
        self.profile: dict[str, Any] = {}
        self.subjects: list[str] = []
        self.emails: list[str] = []
        self.legacy_email_scope: list[str] = []

    def _pages(self, table: str, query_factory) -> list[dict[str, Any]]:
        result: list[dict[str, Any]] = []
        offset = 0
        order_keys = ORDER_KEYS.get(table, ROW_KEYS.get(table, ("id",)))
        while True:
            query = query_factory()
            for key in order_keys:
                query = query.order(key)
            response = query.range(offset, offset + self.page_size - 1).execute()
            rows = response.data or []
            result.extend(dict(row) for row in rows)
            if len(rows) < self.page_size:
                return result
            offset += self.page_size

    def _eq_rows(self, table: str, column: str, value: Any) -> list[dict[str, Any]]:
        return self._pages(
            table,
            lambda: self.client.table(table).select("*").eq(column, value),
        )

    def _in_rows(self, table: str, column: str, values: list[str]) -> list[dict[str, Any]]:
        if not values:
            return []
        rows: list[dict[str, Any]] = []
        for start in range(0, len(values), IN_FILTER_SIZE):
            chunk = values[start : start + IN_FILTER_SIZE]
            rows.extend(
                self._pages(
                    table,
                    lambda chunk=chunk: self.client.table(table).select("*").in_(column, chunk),
                )
            )
        return merge_unique(table, rows)

    def verify_owner(self) -> None:
        profiles = self._eq_rows("app_users", "id", self.owner_id)
        if len(profiles) != 1:
            raise ExportError("The canonical owner UUID did not resolve to exactly one HikeJournal account.")
        profile = profiles[0]
        self.profile = {
            key: profile.get(key)
            for key in ("id", "email", "display_name", "picture_url", "created_at")
            if key in profile
        }

        try:
            identities = self._eq_rows("user_identities", "user_id", self.owner_id)
        except Exception as error:
            if not any(marker in str(error).lower() for marker in ("user_identities", "does not exist", "schema cache")):
                raise
            identities = []
        subjects = {
            str(identity.get("provider_subject") or "").strip()
            for identity in identities
            if str(identity.get("provider_subject") or "").strip()
        }
        if profile.get("google_subject"):
            subjects.add(str(profile["google_subject"]).strip())

        # A legacy provider subject is safe only if it resolves to this one user.
        safe_subjects: set[str] = set()
        for subject in sorted(subjects):
            try:
                matches = self._eq_rows("user_identities", "provider_subject", subject)
                matched_users = {str(row.get("user_id") or "") for row in matches}
                if not matches and profile.get("google_subject") == subject:
                    legacy = self._eq_rows("app_users", "google_subject", subject)
                    matched_users = {str(row.get("id") or "") for row in legacy}
                if matched_users == {self.owner_id}:
                    safe_subjects.add(subject)
            except Exception as error:
                if profile.get("google_subject") == subject:
                    try:
                        legacy = self._eq_rows("app_users", "google_subject", subject)
                    except Exception:
                        raise ExportError("Could not verify the legacy owner subject safely.") from None
                    if {str(row.get("id") or "") for row in legacy} == {self.owner_id}:
                        safe_subjects.add(subject)
                else:
                    raise ExportError("Could not verify provider ownership safely.") from None
        self.subjects = sorted(safe_subjects)

        candidate_emails = {
            str(identity.get("email") or "").strip().lower()
            for identity in identities
            if str(identity.get("email") or "").strip()
        }
        if profile.get("email"):
            candidate_emails.add(str(profile["email"]).strip().lower())
        safe_emails: set[str] = set()
        for email in sorted(candidate_emails):
            try:
                matches = self._pages(
                    "app_users",
                    lambda email=email: self.client.table("app_users").select("id").ilike(
                        "email", _escape_ilike_exact(email)
                    ),
                )
            except Exception as error:
                if missing_column(error, "email"):
                    continue
                raise
            matched_users = {str(row.get("id") or "") for row in matches}
            if matched_users == {self.owner_id}:
                safe_emails.add(email)
        self.emails = sorted(safe_emails)
        self.legacy_email_scope = sorted(safe_emails)

    def _owner_rows(self, table: str) -> list[dict[str, Any]]:
        rows: list[dict[str, Any]] = []
        try:
            rows.extend(self._eq_rows(table, "owner_user_id", self.owner_id))
        except Exception as error:
            if not missing_column(error, "owner_user_id"):
                raise
        for subject in self.subjects:
            try:
                rows.extend(self._eq_rows(table, "owner_subject", subject))
            except Exception as error:
                if not missing_column(error, "owner_subject"):
                    raise
        for email in self.emails:
            try:
                rows.extend(
                    self._pages(
                        table,
                        lambda email=email: self.client.table(table).select("*").ilike(
                            "owner_email", _escape_ilike_exact(email)
                        ),
                    )
                )
            except Exception as error:
                if not missing_column(error, "owner_email"):
                    raise
        return merge_unique(table, rows)

    def _owner_consistent(self, rows: Iterable[dict[str, Any]]) -> list[dict[str, Any]]:
        result = []
        for row in rows:
            if row.get("owner_user_id") and str(row["owner_user_id"]) != self.owner_id:
                continue
            if row.get("owner_subject") and str(row["owner_subject"]) not in self.subjects:
                continue
            if row.get("owner_email") and str(row["owner_email"]).strip().lower() not in self.emails:
                continue
            result.append(row)
        return result

    def read_journal(self) -> dict[str, list[dict[str, Any]]]:
        self.verify_owner()
        tables: dict[str, list[dict[str, Any]]] = {}
        tables["hikes"] = self._owner_consistent(self._owner_rows("hikes"))
        hike_ids = [str(row["id"]) for row in tables["hikes"] if row.get("id")]
        tables["photos"] = self._owner_consistent(self._owner_rows("photos"))
        owned_hike_set = set(hike_ids)
        photos_by_hike = [
            row for row in tables["photos"]
            if row.get("hike_id") is None or str(row.get("hike_id")) in owned_hike_set
        ]
        tables["photos"] = merge_unique("photos", photos_by_hike)
        photo_ids = [str(row["id"]) for row in tables["photos"] if row.get("id")]

        observations = self._owner_rows("species_observations")
        observations.extend(self._in_rows("species_observations", "photo_id", photo_ids))
        tables["species_observations"] = merge_unique(
            "species_observations", self._owner_consistent(observations)
        )
        observation_ids = [str(row["id"]) for row in tables["species_observations"] if row.get("id")]
        tables["identification_events"] = merge_unique(
            "identification_events",
            self._owner_consistent(self._owner_rows("identification_events")),
            self._owner_consistent(self._in_rows("identification_events", "observation_id", observation_ids)),
        )
        tables["observation_annotations"] = merge_unique(
            "observation_annotations",
            self._owner_consistent(self._owner_rows("observation_annotations")),
            self._owner_consistent(self._in_rows("observation_annotations", "observation_id", observation_ids)),
        )
        tables["field_marks"] = merge_unique(
            "field_marks",
            self._owner_consistent(self._owner_rows("field_marks")),
            self._owner_consistent(self._in_rows("field_marks", "hike_id", hike_ids)),
        )
        tables["hike_weather_snapshots"] = merge_unique(
            "hike_weather_snapshots",
            self._owner_consistent(self._owner_rows("hike_weather_snapshots")),
            self._owner_consistent(self._in_rows("hike_weather_snapshots", "hike_id", hike_ids)),
        )
        tables["hike_route_imports"] = self._in_rows("hike_route_imports", "hike_id", hike_ids)
        tables["hike_location_tags"] = self._in_rows("hike_location_tags", "hike_id", hike_ids)
        location_ids = sorted({
            str(row["location_id"]) for row in tables["hike_location_tags"] if row.get("location_id")
        })
        tables["hike_locations"] = merge_unique(
            "hike_locations",
            self._owner_rows("hike_locations"),
            self._in_rows("hike_locations", "id", location_ids),
        )
        # A hike may reference a private place record created by another owner.
        # Shared catalog places have no owner; private records are retained only
        # when their explicit legacy owner scope matches this account.
        tables["hike_locations"] = [
            row for row in tables["hike_locations"]
            if self._owner_consistent([row])
        ]
        visible_location_ids = {str(row.get("id") or "") for row in tables["hike_locations"]}
        tables["hike_location_tags"] = [
            row for row in tables["hike_location_tags"]
            if str(row.get("location_id") or "") in visible_location_ids
        ]
        tables["species_quests"] = self._owner_consistent(self._owner_rows("species_quests"))
        quest_ids = [str(row["id"]) for row in tables["species_quests"] if row.get("id")]
        tables["species_quest_taxa"] = self._in_rows("species_quest_taxa", "quest_id", quest_ids)

        tables["field_checklists"] = self._owner_consistent(self._owner_rows("field_checklists"))
        checklist_ids = [str(row["id"]) for row in tables["field_checklists"] if row.get("id")]
        tables["field_checklist_entries"] = self._in_rows("field_checklist_entries", "checklist_id", checklist_ids)
        tables["field_checklist_operations"] = self._owner_consistent(self._owner_rows("field_checklist_operations"))

        tables["inat_update_jobs"] = self._owner_consistent(self._owner_rows("inat_update_jobs"))
        tables["inat_sync_decisions"] = self._owner_consistent(self._owner_rows("inat_sync_decisions"))
        tables["inat_sync_operations"] = self._owner_consistent(self._owner_rows("inat_sync_operations"))

        tables["second_look_candidates"] = self._owner_consistent(self._owner_rows("second_look_candidates"))
        tables["journal_research_questions"] = self._owner_consistent(self._owner_rows("journal_research_questions"))
        question_ids = [str(row["id"]) for row in tables["journal_research_questions"] if row.get("id")]
        tables["journal_research_question_photos"] = self._owner_consistent(
            self._in_rows("journal_research_question_photos", "question_id", question_ids)
        )
        tables["journal_research_question_events"] = self._owner_consistent(
            self._in_rows("journal_research_question_events", "question_id", question_ids)
        )
        tables["second_look_operations"] = self._owner_consistent(self._owner_rows("second_look_operations"))

        tables["field_guide_photo_reviews"] = self._owner_consistent(self._owner_rows("field_guide_photo_reviews"))
        tables["field_guide_blind_spot_actions"] = self._owner_consistent(self._owner_rows("field_guide_blind_spot_actions"))
        tables["trail_medal_unlocks"] = self._owner_consistent(self._owner_rows("trail_medal_unlocks"))
        tables["journal_report_preferences"] = self._owner_consistent(self._owner_rows("journal_report_preferences"))
        tables["journal_yearbook_edits"] = self._owner_consistent(self._owner_rows("journal_yearbook_edits"))
        return {name: tables[name] for name in ROW_KEYS if name in tables}


def _escape_ilike_exact(value: str) -> str:
    """Quote the characters that would turn a legacy email into a wildcard."""
    return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


def sanitize(value: Any, *, redacted: bool = False, table: str = "") -> Any:
    if isinstance(value, list):
        return [sanitize(item, redacted=redacted, table=table) for item in value]
    if isinstance(value, dict):
        result: dict[str, Any] = {}
        for raw_key, item in value.items():
            key = str(raw_key)
            normalized = key.lower()
            if normalized in URL_FIELDS_TO_OMIT or any(part in normalized for part in SECRET_KEY_PARTS):
                continue
            if redacted and (
                normalized in COORDINATE_KEYS
                or normalized in USER_TEXT_FIELDS_TO_REDACT
                or normalized in PLACE_FIELDS_TO_REDACT
                or normalized in IDENTITY_FIELDS_TO_REDACT
                or (table == "hike_locations" and normalized in {"name", "id"})
            ):
                continue
            if redacted and normalized in {"raw_response_json", "exif", "exif_json", "metadata"}:
                continue
            result[key] = sanitize(item, redacted=redacted, table=table)
        return result
    return value


def csv_value(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, (dict, list, bool)):
        return canonical_json(value)
    return str(value)


def atomic_write_bytes(path: Path, data: bytes, *, mode: int = 0o600) -> None:
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    os.chmod(path.parent, 0o700)
    fd, temp_name = tempfile.mkstemp(prefix=f".{path.name}.", suffix=".tmp", dir=path.parent)
    temp_path = Path(temp_name)
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(temp_path, mode)
        os.replace(temp_path, path)
        os.chmod(path, mode)
    finally:
        temp_path.unlink(missing_ok=True)


def atomic_write_json(path: Path, value: Any) -> None:
    atomic_write_bytes(path, (json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + "\n").encode("utf-8"))


def write_csv(path: Path, table: str, rows: list[dict[str, Any]]) -> None:
    columns = sorted({"row_key"} | {str(key) for row in rows for key in row})
    if "row_key" in columns:
        columns.remove("row_key")
        columns.insert(0, "row_key")
    from io import StringIO

    buffer = StringIO(newline="")
    writer = csv.DictWriter(buffer, fieldnames=columns, extrasaction="ignore", lineterminator="\n")
    writer.writeheader()
    for row in rows:
        export_row = {key: csv_value(value) for key, value in row.items()}
        export_row["row_key"] = "|".join(row_key(table, row))
        writer.writerow(export_row)
    atomic_write_bytes(path, buffer.getvalue().encode("utf-8"))


def safe_extension(path: str, content_type: str | None, default: str) -> str:
    suffix = Path(path).suffix.lower()
    if suffix and re.fullmatch(r"\.[a-z0-9]{1,8}", suffix):
        return suffix
    guessed = mimetypes.guess_extension(str(content_type or ""))
    return guessed if guessed and re.fullmatch(r"\.[a-z0-9]{1,8}", guessed) else default


def track_geojson(row: dict[str, Any]) -> dict[str, Any] | None:
    raw = row.get("track_geojson")
    if not isinstance(raw, dict) or not raw:
        return None
    geometry = raw.get("geometry") if raw.get("type") == "Feature" else raw
    if not isinstance(geometry, dict) or geometry.get("type") not in {"LineString", "MultiLineString"}:
        return None
    if geometry.get("type") == "LineString":
        coordinates = geometry.get("coordinates") or []
        segments = [coordinates] if len(coordinates) >= 2 else []
    else:
        segments = [line for line in geometry.get("coordinates") or [] if len(line) >= 2]
    if not segments:
        return None
    return {
        "type": "FeatureCollection",
        "features": [{
            "type": "Feature",
            "geometry": {"type": "MultiLineString", "coordinates": segments},
            "properties": {
                key: row.get(key)
                for key in ("hike_id", "source_type", "source_file_name", "started_at", "distance_miles", "duration_seconds", "track_point_count")
                if row.get(key) is not None
            },
        }],
    }


class ExportJob:
    def __init__(
        self,
        *,
        reader: JournalReader,
        storage: StorageService,
        output: Path,
        owner_id: str,
        environment: str,
        media_mode: str,
        redacted: bool,
        resume: bool,
        download_workers: int = 3,
    ):
        self.reader = reader
        self.storage = storage
        self.output = output
        self.owner_id = owner_id
        self.environment = environment
        self.media_mode = media_mode
        self.redacted = redacted
        self.resume = resume
        self.download_workers = max(1, min(download_workers, MAX_WORKERS))
        self.manifest_path = output / "manifest.json"
        self.manifest: dict[str, Any] = {}

    def prepare(self) -> None:
        if self.output.is_symlink():
            raise ExportError("The export directory cannot be a symbolic link.")
        if self.resume:
            if not self.output.is_dir() or not self.manifest_path.is_file():
                raise ExportError("--resume requires an existing export created by this script.")
            mode = stat.S_IMODE(self.output.stat().st_mode)
            if mode & 0o077:
                raise ExportError("The existing export directory is not private; set its permissions to 700 first.")
            self.manifest = json.loads(self.manifest_path.read_text(encoding="utf-8"))
            if self.manifest.get("format_version") != FORMAT_VERSION:
                raise ExportError("This export uses a different format version and cannot be resumed.")
            saved_owner = self.manifest.get("owner_id") or self.manifest.get("owner_scope_sha256")
            current_owner = self.owner_id if not self.redacted else fingerprint(self.owner_id)
            if saved_owner != current_owner or self.manifest.get("environment") != self.environment:
                raise ExportError("Resume owner or environment does not match the existing export.")
            if self.manifest.get("media_mode") != self.media_mode or bool(self.manifest.get("redacted")) != self.redacted:
                raise ExportError("Resume media or redaction options do not match the existing export.")
        else:
            if self.output.exists():
                raise ExportError("The output directory already exists. Choose a new path or use --resume.")
            self.output.mkdir(mode=0o700, parents=True, exist_ok=False)
            os.chmod(self.output, 0o700)
            self.manifest = {
                "format_version": FORMAT_VERSION,
                "export_id": str(uuid4()),
                "owner_id": self.owner_id if not self.redacted else None,
                "owner_scope_sha256": fingerprint(self.owner_id) if self.redacted else None,
                "environment": self.environment,
                "database_host": urlsplit(settings.supabase_url).hostname,
                "created_at": utc_now(),
                "snapshot_started_at": utc_now(),
                "media_mode": self.media_mode,
                "redacted": self.redacted,
                "status": "running",
                "tables": {},
                "files": {},
                "missing_files": [],
                "errors": [],
                "unsynced_phone_data": "Not included; this is a server snapshot.",
                "excluded_data": sorted(EXCLUDED_TABLES),
            }
            self.checkpoint()

    def checkpoint(self) -> None:
        self.manifest["updated_at"] = utc_now()
        atomic_write_json(self.manifest_path, self.manifest)

    def collect(self) -> dict[str, list[dict[str, Any]]]:
        tables = self.reader.read_journal()
        exported = {
            name: [sanitize(row, redacted=self.redacted, table=name) for row in rows]
            for name, rows in tables.items()
        }
        table_fingerprints = {name: fingerprint(rows) for name, rows in exported.items()}
        previous_tables = self.manifest.get("tables", {})
        if previous_tables:
            changed = [
                name for name, digest in table_fingerprints.items()
                if previous_tables.get(name, {}).get("sha256") != digest
            ]
            if changed:
                raise ExportError(
                    "Journal records changed since this export started; choose a new output directory."
                )
        self.manifest["owner_profile"] = (
            None if self.redacted else sanitize(self.reader.profile, table="app_users")
        )
        self.manifest["identity_scope"] = {
            "verified_subject_count": len(self.reader.subjects),
            "verified_legacy_email_count": len(self.reader.legacy_email_scope),
        }
        self.manifest["tables"] = {
            name: {"count": len(rows), "sha256": table_fingerprints[name]}
            for name, rows in exported.items()
        }
        for name, rows in exported.items():
            write_csv(self.output / "tables" / f"{name}.csv", name, rows)
        data = {
            "format_version": FORMAT_VERSION,
            "owner_id": None if self.redacted else self.owner_id,
            "owner_redacted": self.redacted,
            "environment": self.environment,
            "snapshot_started_at": self.manifest["snapshot_started_at"],
            "time_notes": {
                "timestamps": "ISO 8601 values include their stored timezone; date-only values remain date-only.",
                "distance_miles": "Stored HikeJournal distance in statute miles.",
                "coordinates": "WGS84 latitude and longitude unless otherwise specified by the source.",
                "relationships": "UUID values are stable join keys; CSV row_key mirrors each table's primary key.",
            },
            "tables": exported,
        }
        atomic_write_json(self.output / "journal.json", data)
        self._write_routes(tables)
        self._write_index(exported)
        self.checkpoint()
        return tables

    def _write_routes(self, tables: dict[str, list[dict[str, Any]]]) -> None:
        route_index: list[dict[str, Any]] = []
        for route in tables.get("hike_route_imports", []):
            hike_id = str(route.get("hike_id") or "").strip()
            if not hike_id:
                continue
            geojson = track_geojson(route)
            if geojson and not self.redacted:
                relative = f"routes/{hike_id}.geojson"
                atomic_write_json(self.output / relative, geojson)
                route_index.append({"hike_id": hike_id, "geojson_path": relative})
        self.manifest["route_assets"] = route_index

    def media_items(self, tables: dict[str, list[dict[str, Any]]]) -> list[dict[str, Any]]:
        items: list[dict[str, Any]] = []
        for photo in tables.get("photos", []):
            photo_id = str(photo.get("id") or "").strip()
            storage_path = str(photo.get("storage_path") or "").strip()
            if not photo_id or not storage_path:
                continue
            content_type = str(photo.get("content_type") or "application/octet-stream")
            extension = safe_extension(storage_path, content_type, ".bin")
            variant = "phone_original_video" if content_type.lower().startswith("video/") else "optimized_photo"
            items.append({
                "kind": "photo",
                "id": photo_id,
                "storage_path": storage_path,
                "export_path": f"media/photos/{photo_id}{extension}",
                "content_type": content_type,
                "file_name": f"{photo_id}{extension}",
                "stored_variant": variant,
                "original_available": variant == "phone_original_video",
            })
        for route in tables.get("hike_route_imports", []):
            hike_id = str(route.get("hike_id") or "").strip()
            storage_path = str(route.get("source_storage_path") or "").strip()
            if not hike_id or not storage_path:
                continue
            extension = safe_extension(storage_path, "application/vnd.garmin.tcx+xml", ".tcx")
            items.append({
                "kind": "route_source",
                "id": hike_id,
                "storage_path": storage_path,
                "export_path": f"media/routes/{hike_id}{extension}",
                "content_type": "application/vnd.garmin.tcx+xml",
                "file_name": str(route.get("source_file_name") or f"{hike_id}{extension}"),
                "stored_variant": "source_tcx",
                "original_available": True,
            })
        if self.redacted:
            for item in items:
                item["status"] = "omitted_redacted"
        elif self.media_mode == "inventory":
            for item in items:
                item["status"] = "inventory_only"
        elif self.media_mode == "none":
            for item in items:
                item["status"] = "not_requested"
        else:
            for item in items:
                item["status"] = "pending"
        return items

    def download_media(self, tables: dict[str, list[dict[str, Any]]]) -> None:
        items = self.media_items(tables)
        # Each invocation is a fresh reconciliation attempt. Previous missing
        # or failed entries may succeed after a resume.
        self.manifest["missing_files"] = []
        self.manifest["errors"] = []
        self.manifest["media"] = [self._manifest_media_item(item) for item in items]
        self.checkpoint()
        pending = [item for item in items if item["status"] == "pending"]
        if not pending:
            return

        def download(item: dict[str, Any]) -> dict[str, Any]:
            relative = str(item["export_path"])
            destination = self.output / relative
            destination.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
            os.chmod(destination.parent, 0o700)
            saved = self.manifest.get("files", {}).get(relative)
            if destination.is_file() and saved:
                actual_hash, actual_size = sha256_file(destination)
                if actual_hash == saved.get("sha256") and actual_size == saved.get("bytes"):
                    return {**item, "status": "downloaded", "sha256": actual_hash, "bytes": actual_size}
            temporary = destination.with_name(f".{destination.name}.part")
            temporary.unlink(missing_ok=True)
            try:
                with temporary.open("wb") as stream:
                    self.storage.download_to_stream(str(item["storage_path"]), stream)
                    stream.flush()
                    os.fsync(stream.fileno())
                sha, size = sha256_file(temporary)
                os.chmod(temporary, 0o600)
                os.replace(temporary, destination)
                os.chmod(destination, 0o600)
                return {**item, "status": "downloaded", "sha256": sha, "bytes": size}
            except FileNotFoundError:
                temporary.unlink(missing_ok=True)
                return {**item, "status": "missing", "error": "Stored object is unavailable."}
            except Exception as error:
                temporary.unlink(missing_ok=True)
                return {**item, "status": "failed", "error": safe_error(error)}

        results: dict[str, dict[str, Any]] = {}
        with ThreadPoolExecutor(max_workers=self.download_workers) as executor:
            futures = {executor.submit(download, item): item for item in pending}
            for future in as_completed(futures):
                result = future.result()
                key = str(result["export_path"])
                results[key] = result
                if result["status"] == "downloaded":
                    self.manifest.setdefault("files", {})[key] = {
                        "sha256": result["sha256"],
                        "bytes": result["bytes"],
                        "kind": result["kind"],
                        "id": result["id"],
                    }
                elif result["status"] == "missing":
                    self.manifest.setdefault("missing_files", []).append(key)
                elif result["status"] == "failed":
                    self.manifest.setdefault("errors", []).append(f"{key}: {result['error']}")
                self.checkpoint()
        self.manifest["media"] = [
            self._manifest_media_item(results.get(str(item["export_path"]), item)) for item in items
        ]
        self.checkpoint()

    def _manifest_media_item(self, item: dict[str, Any]) -> dict[str, Any]:
        return {
            key: value for key, value in item.items()
            if key != "storage_path" and not (self.redacted and key == "file_name")
        }

    def check_concurrent_edits(self, before: dict[str, list[dict[str, Any]]]) -> bool:
        after = self.reader.read_journal()
        changed = fingerprint(before) != fingerprint(after)
        self.manifest["concurrent_edits_detected"] = changed
        if changed:
            self.manifest.setdefault("errors", []).append(
                "Journal records changed while this export was running. Resume after edits settle."
            )
        return changed

    def _write_index(self, tables: dict[str, list[dict[str, Any]]]) -> None:
        rows = "\n".join(
            f"<tr><th>{html.escape(name)}</th><td>{len(items)}</td><td><a href=\"tables/{html.escape(name)}.csv\">CSV</a></td></tr>"
            for name, items in sorted(tables.items())
        )
        owner_line = (
            "Owner details redacted"
            if self.redacted
            else f"Owner <code>{html.escape(self.owner_id)}</code> · {html.escape(self.environment)}"
        )
        content = f"""<!doctype html>
<html lang="en"><meta charset="utf-8"><title>HikeJournal export</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{{font:16px/1.5 system-ui,sans-serif;max-width:850px;margin:40px auto;padding:0 20px;color:#20352b}}table{{border-collapse:collapse;width:100%}}th,td{{padding:9px;border-bottom:1px solid #d8dfd8;text-align:left}}small{{color:#586a5f}}</style>
<h1>HikeJournal journal export</h1>
<p>{owner_line} · format {FORMAT_VERSION}</p>
<p><a href="journal.json">Structured JSON</a> · <a href="manifest.json">Manifest and checksums</a></p>
<table><thead><tr><th>Table</th><th>Rows</th><th>Data</th></tr></thead><tbody>{rows}</tbody></table>
<p><small>This is a server snapshot. Unsynced phone-only work is not included.</small></p>
</html>
"""
        atomic_write_bytes(self.output / "index.html", content.encode("utf-8"))

    def run(self) -> int:
        self.prepare()
        try:
            before = self.collect()
            self.download_media(before)
            concurrent = self.check_concurrent_edits(before)
            self.manifest["snapshot_finished_at"] = utc_now()
            self.manifest["status"] = "incomplete" if (
                concurrent or self.manifest.get("missing_files") or self.manifest.get("errors")
            ) else "complete"
            self.manifest["phone_only_items"] = "Not available to a computer-side server export."
            self.checkpoint()
            return 0 if self.manifest["status"] == "complete" else 2
        except Exception as error:
            self.manifest["status"] = "incomplete"
            self.manifest.setdefault("errors", []).append(safe_error(error))
            self.manifest["snapshot_finished_at"] = utc_now()
            self.checkpoint()
            raise


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--owner-id", required=True, help="One canonical HikeJournal account UUID")
    parser.add_argument("--output", required=True, type=Path, help="A new private output directory")
    parser.add_argument("--environment", required=True, help="Environment label, for example production or staging")
    parser.add_argument("--media", choices=("all", "inventory", "none"), default="all")
    parser.add_argument("--redacted", action="store_true", help="Remove location-bearing fields and omit tracks and media")
    parser.add_argument("--resume", action="store_true", help="Resume this export after validating its manifest")
    parser.add_argument("--page-size", type=int, default=PAGE_SIZE)
    parser.add_argument("--download-workers", type=int, default=3)
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        owner_id = str(UUID(args.owner_id))
    except (ValueError, AttributeError):
        print("Export failed: --owner-id must be one canonical UUID.", file=sys.stderr)
        return 2
    if args.page_size < 1 or args.page_size > 2000:
        print("Export failed: --page-size must be between 1 and 2000.", file=sys.stderr)
        return 2
    if not args.environment.strip() or len(args.environment) > 80:
        print("Export failed: choose a short, explicit --environment label.", file=sys.stderr)
        return 2
    if not settings.supabase_configured:
        print("Export failed: SUPABASE_URL and the server-only SUPABASE_KEY are required.", file=sys.stderr)
        return 2
    expected_environment = os.getenv("HIKEJOURNAL_EXPORT_ENV", "").strip()
    if expected_environment and expected_environment != args.environment:
        print("Export failed: --environment does not match HIKEJOURNAL_EXPORT_ENV.", file=sys.stderr)
        return 2
    try:
        client = build_supabase_client(settings.supabase_url, settings.supabase_key)
        reader = JournalReader(client, owner_id, page_size=args.page_size)
        storage = StorageService(client)
        job = ExportJob(
            reader=reader,
            storage=storage,
            output=args.output.expanduser(),
            owner_id=owner_id,
            environment=args.environment.strip(),
            media_mode=args.media,
            redacted=args.redacted,
            resume=args.resume,
            download_workers=args.download_workers,
        )
        result = job.run()
        print(f"Export {job.manifest['status']}: {job.output}")
        print(f"Tables: {len(job.manifest.get('tables', {}))} · media items: {len(job.manifest.get('media', []))}")
        if job.manifest.get("missing_files"):
            print(f"Unavailable files: {len(job.manifest['missing_files'])}")
        return result
    except Exception as error:
        print(f"Export incomplete: {safe_error(error)}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
