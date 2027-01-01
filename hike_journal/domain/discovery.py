from __future__ import annotations

from datetime import date
import hashlib
from html import unescape
import json
import re
from typing import Any


PUBLIC_SNAPSHOT_VERSION = "inat-frequency-v2"
DISCOVERY_ALGORITHM_VERSION = "seasonal-discovery-v3"
JOURNAL_BAND = "From your journal"
DISCOVERY_LIMIT = 50
DISCOVERY_EXPANDED_LIMIT = 100
DISCOVERY_LIMITS = (DISCOVERY_LIMIT, DISCOVERY_EXPANDED_LIMIT)
DISCOVERY_RADII_KM = (5, 10, 25)
DISCOVERY_GROUPS: dict[str, str | None] = {
    "All Life": None,
    "Plants": "Plantae",
    "Birds": "Aves",
    "Mammals": "Mammalia",
    "Reptiles": "Reptilia",
    "Amphibians": "Amphibia",
    "Insects": "Insecta",
    "Arachnids": "Arachnida",
    "Fungi": "Fungi",
    "Fish": "Actinopterygii",
    "Mollusks": "Mollusca",
}
COARSER_THAN_SPECIES_RANKS = {
    "stateofmatter",
    "kingdom",
    "phylum",
    "subphylum",
    "superclass",
    "class",
    "subclass",
    "infraclass",
    "subterclass",
    "superorder",
    "order",
    "suborder",
    "infraorder",
    "parvorder",
    "zoosection",
    "zoosubsection",
    "superfamily",
    "epifamily",
    "family",
    "subfamily",
    "supertribe",
    "tribe",
    "subtribe",
    "genus",
    "genushybrid",
    "subgenus",
    "section",
    "subsection",
    "complex",
}
INFRASPECIES_RANKS = {
    "subspecies",
    "variety",
    "form",
    "subvariety",
    "subform",
    "infrahybrid",
    "hybrid",
}
NON_SPECIES_EPITHETS = {"sp", "spp", "cf", "aff", "x"}


def seasonal_months(value: date) -> tuple[int, int, int]:
    return (
        12 if value.month == 1 else value.month - 1,
        value.month,
        1 if value.month == 12 else value.month + 1,
    )


def normalize_radius(value: int | float) -> int:
    radius = int(value)
    if radius not in DISCOVERY_RADII_KM:
        raise ValueError(f"Radius must be one of {DISCOVERY_RADII_KM}.")
    return radius


def normalize_discovery_limit(value: int | float) -> int:
    limit = int(value)
    if limit not in DISCOVERY_LIMITS:
        raise ValueError(f"Species limit must be one of {DISCOVERY_LIMITS}.")
    return limit


def normalize_iconic_taxon(value: str | None) -> str | None:
    if not value or value.strip() == "All Life":
        return None
    groups_by_value = {item: item for item in DISCOVERY_GROUPS.values() if item}
    groups_by_value.update(
        {label: iconic_taxon for label, iconic_taxon in DISCOVERY_GROUPS.items() if iconic_taxon}
    )
    normalized: list[str] = []
    for group in value.split(","):
        candidate = group.strip()
        if not candidate:
            continue
        iconic_taxon = groups_by_value.get(candidate)
        if iconic_taxon is None:
            raise ValueError("Unknown species group.")
        if iconic_taxon not in normalized:
            normalized.append(iconic_taxon)
    if not normalized:
        return None
    group_order = {iconic_taxon: index for index, iconic_taxon in enumerate(groups_by_value.values())}
    return ",".join(sorted(normalized, key=lambda item: group_order[item]))


def discovery_cache_key(
    *,
    lat: float,
    lng: float,
    radius_km: int,
    months: tuple[int, int, int],
    iconic_taxon: str | None,
    observed_after: str,
    limit: int = DISCOVERY_LIMIT,
) -> str:
    payload = {
        "algorithm": PUBLIC_SNAPSHOT_VERSION,
        "lat": round(float(lat), 3),
        "lng": round(float(lng), 3),
        "radius_km": int(radius_km),
        "months": sorted(months),
        "iconic_taxon": iconic_taxon,
        "observed_after": observed_after,
        "limit": normalize_discovery_limit(limit),
    }
    serialized = json.dumps(payload, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(serialized.encode("utf-8")).hexdigest()


def _photo_payload(photo: Any) -> dict[str, Any] | None:
    if not isinstance(photo, dict):
        return None
    url = str(
        photo.get("medium_url")
        or photo.get("url")
        or photo.get("small_url")
        or ""
    ).strip()
    if not url:
        return None
    return {
        "url": url,
        "attribution": str(photo.get("attribution") or "").strip(),
        "license_code": str(photo.get("license_code") or "").strip(),
    }


def plain_text(value: Any) -> str:
    text = re.sub(r"<[^>]+>", "", str(value or ""))
    return re.sub(r"\s+", " ", unescape(text)).strip()


def normalize_species_counts(payload: dict[str, Any], *, limit: int = DISCOVERY_LIMIT) -> list[dict[str, Any]]:
    normalized_limit = normalize_discovery_limit(limit)
    results = payload.get("results") or []
    normalized: list[dict[str, Any]] = []
    seen_taxon_ids: set[int] = set()
    for entry in results:
        if not isinstance(entry, dict) or not isinstance(entry.get("taxon"), dict):
            continue
        taxon = entry["taxon"]
        try:
            taxon_id = int(taxon.get("id"))
            count = int(entry.get("count") or 0)
        except (TypeError, ValueError):
            continue
        rank = str(taxon.get("rank") or "").strip().lower()
        if not taxon_id or taxon_id in seen_taxon_ids or (rank and rank != "species"):
            continue
        seen_taxon_ids.add(taxon_id)
        normalized.append(
            {
                "taxon_id": taxon_id,
                "common_name": str(
                    taxon.get("preferred_common_name")
                    or taxon.get("english_common_name")
                    or taxon.get("name")
                    or "Unknown species"
                ),
                "scientific_name": str(taxon.get("name") or ""),
                "rank": rank or "species",
                "iconic_taxon_name": str(taxon.get("iconic_taxon_name") or "Other"),
                "observation_count": max(count, 0),
                "reference_photo": _photo_payload(taxon.get("default_photo")),
                "wikipedia_url": str(taxon.get("wikipedia_url") or "").strip(),
                "wikipedia_summary": plain_text(taxon.get("wikipedia_summary")),
            }
        )
        if len(normalized) >= normalized_limit:
            break
    normalized.sort(key=lambda item: (-item["observation_count"], item["common_name"].casefold()))
    return apply_frequency_bands(normalized)


def apply_frequency_bands(taxa: list[dict[str, Any]]) -> list[dict[str, Any]]:
    total = max(len(taxa), 1)
    banded: list[dict[str, Any]] = []
    for index, item in enumerate(taxa):
        percentile = index / total
        if percentile < 0.2:
            band = "Often reported"
        elif percentile < 0.5:
            band = "Regularly reported"
        else:
            band = "Less often reported"
        banded.append({**item, "nearby_rank": index + 1, "frequency_band": band})
    return banded


def credited_species_taxon_id(observation: dict[str, Any]) -> int | None:
    explicit = observation.get("species_taxon_id")
    if explicit not in (None, ""):
        try:
            return int(explicit)
        except (TypeError, ValueError):
            return None
    rank = str(observation.get("rank") or "").strip().lower()
    if rank in COARSER_THAN_SPECIES_RANKS:
        return None
    taxon_id = observation.get("taxon_id")
    if taxon_id in (None, ""):
        return None
    if rank and rank != "species":
        return None
    scientific_name = str(observation.get("scientific_name") or "").strip()
    if not rank and len(re.findall(r"[A-Za-z][A-Za-z.-]+", scientific_name)) < 2:
        return None
    try:
        return int(taxon_id)
    except (TypeError, ValueError):
        return None


def scientific_species_key(scientific_name: str) -> str | None:
    tokens = re.findall(r"[A-Za-z][A-Za-z.-]+", scientific_name.strip())
    if len(tokens) < 2 or tokens[1].lower().rstrip(".") in NON_SPECIES_EPITHETS:
        return None
    return f"scientific:{tokens[0].casefold()} {tokens[1].casefold()}"


def infraspecies_parent_key(observation: dict[str, Any]) -> str | None:
    scientific_name = str(observation.get("scientific_name") or "").strip()
    tokens = re.findall(r"[A-Za-z][A-Za-z.-]+", scientific_name)
    rank = str(observation.get("rank") or "").strip().lower()
    if rank not in INFRASPECIES_RANKS and len(tokens) < 3:
        return None
    return scientific_species_key(scientific_name)


def species_ancestor_taxon_id(taxon: dict[str, Any], taxon_id: int) -> int | None:
    ancestors = taxon.get("ancestors")
    if isinstance(ancestors, list):
        for ancestor in reversed(ancestors):
            if not isinstance(ancestor, dict) or str(ancestor.get("rank") or "").lower() != "species":
                continue
            try:
                return int(ancestor.get("id"))
            except (TypeError, ValueError):
                continue
    ancestor_ids = taxon.get("ancestor_ids")
    if isinstance(ancestor_ids, list):
        for value in reversed(ancestor_ids):
            try:
                ancestor_id = int(value)
            except (TypeError, ValueError):
                continue
            if ancestor_id != int(taxon_id):
                return ancestor_id
    try:
        resolved = int(taxon.get("species_taxon_id"))
    except (TypeError, ValueError):
        return None
    return resolved if resolved != int(taxon_id) else None


def candidate_taxon_snapshot(
    *,
    taxon_id: int | None,
    scientific_name: str,
    raw_payload: dict[str, Any],
) -> dict[str, Any]:
    if taxon_id is None:
        return {"rank": None, "iconic_taxon_name": None, "species_taxon_id": None}
    entries = raw_payload.get("results") or raw_payload.get("taxa") or raw_payload.get("scores") or []
    matched: dict[str, Any] | None = None
    for entry in entries if isinstance(entries, list) else []:
        if not isinstance(entry, dict):
            continue
        taxon = entry.get("taxon") if isinstance(entry.get("taxon"), dict) else entry
        try:
            matches = int(taxon.get("id")) == int(taxon_id)
        except (TypeError, ValueError):
            matches = False
        if matches:
            matched = taxon
            break
    if matched is None:
        for suggestion in raw_payload.get("hikejournal_regional_suggestions") or []:
            if not isinstance(suggestion, dict):
                continue
            try:
                matches = int(suggestion.get("taxon_id")) == int(taxon_id)
            except (TypeError, ValueError):
                matches = False
            if matches:
                matched = suggestion
                break
    if matched is None and isinstance(raw_payload.get("taxon_enrichment"), dict):
        matched = raw_payload["taxon_enrichment"]
    rank = str((matched or {}).get("rank") or "").strip().lower()
    species_taxon_id: int | None = None
    if rank == "species":
        species_taxon_id = int(taxon_id)
    elif rank in INFRASPECIES_RANKS:
        try:
            species_taxon_id = int((matched or {}).get("parent_taxon_id"))
        except (TypeError, ValueError):
            species_taxon_id = species_ancestor_taxon_id(matched or {}, int(taxon_id))
    elif not rank and len(re.findall(r"[A-Za-z][A-Za-z.-]+", scientific_name.strip())) == 2:
        species_taxon_id = int(taxon_id)
    return {
        "rank": rank or None,
        "iconic_taxon_name": str((matched or {}).get("iconic_taxon_name") or "").strip() or None,
        "species_taxon_id": species_taxon_id,
    }


def build_collection_index(
    observations: list[dict[str, Any]],
    photos_by_id: dict[str, dict[str, Any]],
) -> dict[int | str, dict[str, Any]]:
    collection: dict[int | str, dict[str, Any]] = {}
    for observation in observations:
        if observation.get("status", "confirmed") != "confirmed":
            continue
        taxon_id = credited_species_taxon_id(observation)
        parent_key = infraspecies_parent_key(observation)
        credit_keys: list[int | str] = []
        if taxon_id is not None:
            credit_keys.append(taxon_id)
        if parent_key is not None:
            credit_keys.append(parent_key)
        if not credit_keys:
            continue
        photo = photos_by_id.get(str(observation.get("photo_id") or ""), {})
        observed_at = str(photo.get("taken_at") or observation.get("identified_at") or "")
        for credit_key in credit_keys:
            current = collection.get(credit_key)
            current_observed_at = str((current or {}).get("collected_at") or "")
            if current is None or observed_at > current_observed_at:
                collection[credit_key] = {
                    "collected_at": observed_at or None,
                    "collection_photo_url": str(photo.get("public_url") or "") or None,
                }
    return collection


def attach_collection_progress(
    taxa: list[dict[str, Any]],
    collection: dict[int | str, dict[str, Any]],
    *,
    focus_taxon_ids: list[int] | None = None,
    personal: dict[int, dict[str, Any]] | None = None,
) -> dict[str, Any]:
    focus_order = {int(taxon_id): index + 1 for index, taxon_id in enumerate(focus_taxon_ids or [])}
    personal = personal or {}
    enriched: list[dict[str, Any]] = []
    for item in taxa:
        taxon_id = int(item["taxon_id"])
        collected = collection.get(taxon_id)
        if collected is None:
            scientific_key = scientific_species_key(str(item.get("scientific_name") or ""))
            if scientific_key is not None:
                collected = collection.get(scientific_key)
        local = personal.get(taxon_id)
        enriched.append(
            {
                **item,
                "personal_days": local["personal_days"] if local else 0,
                "personal_last_seen": local["personal_last_seen"] if local else None,
                "collected": collected is not None or local is not None,
                "collected_at": local["personal_last_seen"] if local else (collected or {}).get("collected_at"),
                "collection_photo_url": (local or collected or {}).get("collection_photo_url"),
                "focus_order": focus_order.get(taxon_id),
                "pending_credit": False,
            }
        )
    # Keep the blended order on Nearby. Saved checklists and lists
    # without local evidence still put uncollected species first.
    if focus_taxon_ids is not None or not personal:
        enriched.sort(
            key=lambda item: (bool(item["collected"]), int(item.get("nearby_rank") or 0))
        )
    collected_count = sum(1 for item in enriched if item["collected"])
    return {
        "taxa": enriched,
        "progress": {
            "collected_count": collected_count,
            "total_count": len(enriched),
            "remaining_count": max(len(enriched) - collected_count, 0),
        },
    }


def attach_discovery_reasons(
    taxa: list[dict[str, Any]],
    *,
    area_name: str,
    radius_km: int,
    period_label: str,
) -> list[dict[str, Any]]:
    place = area_name.strip() or "the selected area"
    period = period_label.strip() or "the selected season"
    result = []
    for item in taxa:
        reasons = []
        days = item.get("personal_days") or 0
        if days == 1:
            reasons.append(f"You recorded this near {place} on {item['personal_last_seen']}.")
        elif days:
            reasons.append(
                f"You recorded this near {place} on {days} days during {period}, "
                f"most recently on {item['personal_last_seen']}."
            )
        if item.get("frequency_band") == JOURNAL_BAND:
            if not days:
                reasons.append("This target came from your journal when you saved the quest.")
        else:
            count = int(item.get("observation_count") or 0)
            reasons.append(
                f"iNaturalist has {count:,} research-grade report{'s' if count != 1 else ''} "
                f"within {int(radius_km)} km of {place} during {period}."
            )
            if not days:
                reasons.append("Both the location and date window are applied.")
        result.append({**item, "match_reason": " ".join(reasons)})
    return result


def classify_data_density(taxa: list[dict[str, Any]]) -> dict[str, Any]:
    observation_total = sum(int(item.get("observation_count") or 0) for item in taxa)
    sparse = len(taxa) < 20 or observation_total < 50
    return {
        "level": "sparse" if sparse else "normal",
        "message": (
            "Local iNaturalist coverage is limited. Try a 25 km radius or a broader species group."
            if sparse
            else ""
        ),
    }
