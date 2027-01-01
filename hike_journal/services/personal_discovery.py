"""Private, request-scoped evidence for seasonal species discovery."""

from __future__ import annotations

from collections import defaultdict
from datetime import date
from typing import Any

from hike_journal.domain.discovery import JOURNAL_BAND, credited_species_taxon_id
from hike_journal.domain.longitudinal import observation_date
from hike_journal.services.encounters import distance_meters


def discovery_history(
    observations: list[dict[str, Any]],
    photos_by_id: dict[str, dict[str, Any]],
    hikes_by_id: dict[str, dict[str, Any]],
) -> list[dict[str, Any]]:
    """Add dates and place tags from visible hikes without changing cached records."""
    places = {
        key: {str(tag["id"]) for tag in hike.get("location_tags") or [] if tag.get("id")}
        for key, hike in hikes_by_id.items()
    }
    history = []
    for item in observations:
        if item.get("status", "confirmed") != "confirmed":
            continue
        photo = photos_by_id.get(str(item.get("photo_id") or ""), {})
        hike_id = str(item.get("hike_id") or photo.get("hike_id") or "")
        history.append(
            {
                **item,
                "taken_at": photo.get("taken_at"),
                "hike_date": hikes_by_id.get(hike_id, {}).get("hike_date"),
                "place_ids": places.get(hike_id, ()),
            }
        )
    return history


def seasonal_sightings(
    observations: list[dict[str, Any]],
    photos_by_id: dict[str, dict[str, Any]],
    *,
    area: dict[str, Any],
    radius_km: int,
    months: tuple[int, ...],
    iconic_taxon: str | None,
    since: date,
    today: date,
) -> dict[int, dict[str, Any]]:
    groups = set(iconic_taxon.split(",")) if iconic_taxon else set()
    place_id = str(area.get("id") or "")
    days: dict[int, set[date]] = defaultdict(set)
    latest: dict[int, tuple[date, str]] = {}
    matches = {}
    for item in observations:
        if item.get("status", "confirmed") != "confirmed":
            continue
        if groups and item.get("iconic_taxon_name") not in groups:
            continue
        taxon_id = credited_species_taxon_id(item)
        photo_id = str(item.get("photo_id") or "")
        photo = photos_by_id.get(photo_id)
        if not taxon_id or taxon_id < 0 or photo is None:
            continue
        # Import, review and upload dates are not evidence of the season.
        observed = observation_date(item, sighting_only=True)
        if observed is None:
            observed = observation_date(photo, sighting_only=True)
        if not observed or observed.month not in months or not since <= observed <= today:
            continue
        distance = distance_meters(area, photo)
        if distance is None:
            if not place_id or place_id not in item.get("place_ids", ()):
                continue
        elif distance > radius_km * 1000:
            continue

        # A burst of photos on one outing should not outweigh repeat visits.
        days[taxon_id].add(observed)
        if taxon_id in latest and (observed, photo_id) <= latest[taxon_id]:
            continue
        latest[taxon_id] = (observed, photo_id)
        matches[taxon_id] = {
            "taxon_id": taxon_id,
            "common_name": item.get("common_name") or item.get("scientific_name") or "Unknown species",
            "scientific_name": item.get("scientific_name") or "",
            "rank": "species",
            "iconic_taxon_name": item.get("iconic_taxon_name") or "Other",
            "observation_count": 0,
            "frequency_band": JOURNAL_BAND,
            "personal_last_seen": observed.isoformat(),
            "collection_photo_url": photo.get("public_url") or None,
        }
    for taxon_id, match in matches.items():
        match["personal_days"] = len(days[taxon_id])
    return matches


def blend_taxa(
    public: list[dict[str, Any]],
    personal: dict[int, dict[str, Any]],
    limit: int,
) -> list[dict[str, Any]]:
    """Interleave repeat local sightings with the public list, retaining public metadata."""
    if not personal:
        return public
    by_id = {item["taxon_id"]: item for item in public}
    journal_ids = sorted(
        personal,
        key=lambda key: (
            -personal[key]["personal_days"],
            -date.fromisoformat(personal[key]["personal_last_seen"]).toordinal(),
            key,
        ),
    )
    # Give the journal one turn in four, filling unused slots from either
    # list. A match in both lists takes one slot and keeps its public band.
    community = iter(by_id)
    journal = iter(journal_ids)
    selected: dict[int, dict[str, Any]] = {}
    while len(selected) < limit:
        first, second = (journal, community) if len(selected) % 4 == 1 else (community, journal)
        key = next((key for key in first if key not in selected), None)
        if key is None:
            key = next((key for key in second if key not in selected), None)
        if key is None:
            break
        taxon = by_id.get(key) or personal[key]
        selected[key] = {**taxon, "nearby_rank": len(selected) + 1}
    return list(selected.values())
