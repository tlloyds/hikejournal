from __future__ import annotations

import csv
import hashlib
import json
import os
import stat
from pathlib import Path
from types import SimpleNamespace

import pytest

from scripts.export_journal import (
    ExportError,
    ExportJob,
    JournalReader,
    sanitize,
    track_geojson,
)


OWNER_A = "11111111-1111-4111-8111-111111111111"
OWNER_B = "22222222-2222-4222-8222-222222222222"


class Query:
    def __init__(self, rows):
        self.rows = rows
        self.filters = []
        self.sort_keys = []
        self.bounds = (0, 999999)

    def select(self, *_args):
        return self

    def eq(self, column, value):
        self.filters.append(("eq", column, value))
        return self

    def ilike(self, column, value):
        self.filters.append(("ilike", column, value))
        return self

    def in_(self, column, values):
        self.filters.append(("in", column, values))
        return self

    def order(self, key):
        self.sort_keys.append(key)
        return self

    def range(self, start, end):
        self.bounds = (start, end)
        return self

    def execute(self):
        rows = self.rows
        for operation, column, expected in self.filters:
            if operation == "in":
                rows = [row for row in rows if row.get(column) in expected]
            elif operation == "ilike":
                rows = [row for row in rows if str(row.get(column) or "").lower() == expected.lower()]
            else:
                rows = [row for row in rows if row.get(column) == expected]
        for key in reversed(self.sort_keys):
            rows = sorted(rows, key=lambda row: str(row.get(key) or ""))
        start, end = self.bounds
        return SimpleNamespace(data=[dict(row) for row in rows[start : end + 1]])


class FakeClient:
    def __init__(self):
        self.rows = {
            "app_users": [
                {"id": OWNER_A, "google_subject": "subject-a", "email": "a@example.test", "display_name": "A"},
                {"id": OWNER_B, "google_subject": "subject-b", "email": "b@example.test", "display_name": "B"},
            ],
            "user_identities": [
                {"user_id": OWNER_A, "provider": "google", "provider_subject": "subject-a", "email": "a@example.test"},
                {"user_id": OWNER_B, "provider": "google", "provider_subject": "subject-b", "email": "b@example.test"},
            ],
            "hikes": [
                {"id": "hike-a", "owner_user_id": OWNER_A, "owner_subject": "subject-a", "title": "Archive hike"},
                {"id": "hike-b", "owner_user_id": OWNER_B, "owner_subject": "subject-b", "title": "Other hike"},
            ],
            "photos": [
                {"id": "photo-a", "hike_id": "hike-a", "owner_user_id": OWNER_A, "owner_subject": "subject-a", "storage_path": "private/a.jpg", "public_url": "https://signed.test/a"},
                {"id": "photo-b", "hike_id": "hike-b", "owner_user_id": OWNER_B, "owner_subject": "subject-b", "storage_path": "private/b.jpg"},
            ],
            "species_observations": [
                {"id": "obs-a", "photo_id": "photo-a", "owner_subject": "subject-a", "taxon_id": 41, "status": "confirmed"},
                {"id": "obs-b", "photo_id": "photo-b", "owner_subject": "subject-b", "taxon_id": 42, "status": "confirmed"},
            ],
            "identification_events": [
                {"id": "event-a", "observation_id": "obs-a", "owner_subject": "subject-a", "taxon_id": 41},
                {"id": "event-b", "observation_id": "obs-b", "owner_subject": "subject-b", "taxon_id": 42},
            ],
            "observation_annotations": [],
            "field_marks": [],
            "hike_weather_snapshots": [],
            "hike_route_imports": [
                {"id": "route-a", "hike_id": "hike-a", "source_storage_path": "routes/a.tcx", "track_geojson": {"type": "MultiLineString", "coordinates": [[[0, 0], [1, 1]], [[4, 4], [5, 5]]]}},
            ],
            "hike_location_tags": [
                {"hike_id": "hike-a", "location_id": "shared-place"},
                {"hike_id": "hike-a", "location_id": "private-place-b"},
            ],
            "hike_locations": [
                {"id": "shared-place", "name": "Public preserve", "slug": "public-preserve", "lat": 1.0},
                {"id": "private-place-b", "name": "B private place", "owner_subject": "subject-b"},
            ],
            "species_quests": [],
            "species_quest_taxa": [],
        }

    def table(self, name):
        return Query(self.rows.get(name, []))


class MemoryStorage:
    def download_to_stream(self, _storage_path, output):
        output.write(b"phone original")
        return len(b"phone original")


def make_reader():
    return JournalReader(FakeClient(), OWNER_A, page_size=1)


def test_reader_scopes_linked_records_to_verified_owner_and_parents():
    tables = make_reader().read_journal()
    assert [row["id"] for row in tables["hikes"]] == ["hike-a"]
    assert [row["id"] for row in tables["photos"]] == ["photo-a"]
    assert [row["id"] for row in tables["species_observations"]] == ["obs-a"]
    assert [row["id"] for row in tables["identification_events"]] == ["event-a"]
    assert [row["id"] for row in tables["hike_locations"]] == ["shared-place"]
    assert [row["location_id"] for row in tables["hike_location_tags"]] == ["shared-place"]


def test_redacted_export_removes_location_and_identity_fields_recursively():
    value = {
        "email": "a@example.test",
        "notes": "Near the north gate",
        "lat": 25.0,
        "nested": {"exif_json": {"gps_latitude": 25.0}},
    }
    assert sanitize(value, redacted=True) == {"nested": {}}
    place = sanitize({"id": "place-1", "name": "Private preserve", "lat": 25.0}, redacted=True, table="hike_locations")
    assert place == {}


def test_route_geojson_keeps_recorded_segments_without_joining_gaps():
    output = track_geojson({
        "hike_id": "hike-a",
        "track_geojson": {
            "type": "MultiLineString",
            "coordinates": [[[0, 0], [1, 1]], [[4, 4], [5, 5]]],
        },
    })
    assert output["features"][0]["geometry"]["coordinates"] == [[[0, 0], [1, 1]], [[4, 4], [5, 5]]]


def test_export_writes_private_manifest_csv_media_and_checksums(tmp_path):
    output = tmp_path / "archive"
    reader = make_reader()
    job = ExportJob(
        reader=reader,
        storage=MemoryStorage(),
        output=output,
        owner_id=OWNER_A,
        environment="test",
        media_mode="all",
        redacted=False,
        resume=False,
    )

    assert job.run() == 0
    assert stat.S_IMODE(output.stat().st_mode) == 0o700
    assert stat.S_IMODE((output / "journal.json").stat().st_mode) == 0o600
    assert (output / "index.html").is_file()
    assert json.loads((output / "journal.json").read_text())["tables"]["photos"][0]["id"] == "photo-a"
    assert "private/a.jpg" not in (output / "journal.json").read_text()
    with (output / "tables" / "photos.csv").open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream))
    assert rows[0]["row_key"] == "photo-a"
    media = output / "media" / "photos" / "photo-a.jpg"
    assert media.read_bytes() == b"phone original"
    expected = hashlib.sha256(b"phone original").hexdigest()
    manifest = json.loads((output / "manifest.json").read_text())
    assert manifest["files"]["media/photos/photo-a.jpg"] == {
        "sha256": expected,
        "bytes": len(b"phone original"),
        "kind": "photo",
        "id": "photo-a",
    }
    assert manifest["status"] == "complete"


def test_resume_rejects_changed_owner_and_does_not_overwrite(tmp_path):
    output = tmp_path / "archive"
    output.mkdir(mode=0o700)
    os.chmod(output, 0o700)
    (output / "manifest.json").write_text(json.dumps({
        "format_version": 1,
        "owner_id": OWNER_B,
        "environment": "test",
        "media_mode": "all",
        "redacted": False,
    }))
    job = ExportJob(
        reader=make_reader(), storage=MemoryStorage(), output=output,
        owner_id=OWNER_A, environment="test", media_mode="all",
        redacted=False, resume=True,
    )
    with pytest.raises(ExportError, match="owner or environment"):
        job.prepare()


def test_inventory_redacted_export_does_not_download_or_reveal_account(tmp_path):
    output = tmp_path / "redacted"

    class NoDownload:
        def download_to_stream(self, *_args, **_kwargs):
            raise AssertionError("redacted inventory should not download media")

    job = ExportJob(
        reader=make_reader(), storage=NoDownload(), output=output,
        owner_id=OWNER_A, environment="test", media_mode="inventory",
        redacted=True, resume=False,
    )
    assert job.run() == 0
    archive = (output / "journal.json").read_text()
    manifest = json.loads((output / "manifest.json").read_text())
    assert OWNER_A not in archive
    assert "Private preserve" not in archive
    assert "private/a.jpg" not in archive
    assert manifest["media"][0]["status"] == "omitted_redacted"
    assert "storage_path" not in manifest["media"][0]
