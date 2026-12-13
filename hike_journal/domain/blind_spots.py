from __future__ import annotations

from collections import defaultdict
from datetime import UTC, date, datetime
from typing import Any, Iterable


BLIND_SPOTS_ALGORITHM_VERSION = "field-guide-blind-spots-v1"
PLANT_TAXA = {"plantae", "plant"}


def _identity(item: dict[str, Any]) -> str:
    taxon = item.get("species_taxon_id") or item.get("taxon_id")
    if taxon not in (None, ""):
        return f"taxon:{taxon}"
    scientific = str(item.get("scientific_name") or "").strip().casefold()
    return f"scientific:{scientific}" if scientific else f"common:{str(item.get('common_name') or 'unknown').strip().casefold()}"


def _codes(value: Any) -> set[str]:
    if isinstance(value, str):
        return {value.casefold()}
    if not isinstance(value, (list, tuple, set)):
        return set()
    return {
        str(item.get("code") if isinstance(item, dict) else item).strip().casefold()
        for item in value
        if (item.get("code") if isinstance(item, dict) else item)
    }


def build_field_guide_blind_spots(
    observations: Iterable[dict[str, Any]],
    photo_reviews: Iterable[dict[str, Any]] = (),
    *,
    actions: Iterable[dict[str, Any]] = (),
    max_items: int = 20,
    current_day: date | None = None,
) -> dict[str, Any]:
    """Build explainable evidence gaps without inferring biological absence."""
    reviews = {str(item.get("photo_id") or ""): item for item in photo_reviews}
    action_by_key = {
        str(item.get("subject_key") or ""): item
        for item in actions
    }
    groups: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for item in observations:
        if str(item.get("status") or "confirmed") != "confirmed":
            continue
        groups[_identity(item)].append(item)

    suggestions: list[dict[str, Any]] = []
    current_day = current_day or datetime.now(UTC).date()
    for key, records in groups.items():
        records.sort(key=lambda item: (str(item.get("observed_on") or ""), str(item.get("photo_id") or "")))
        first = records[0]
        name = str(first.get("common_name") or first.get("scientific_name") or "Unknown species")
        photos_by_id: dict[str, dict[str, Any]] = {}
        visits: set[str] = set()
        dates: set[str] = set()
        phases: set[str] = set()
        for item in records:
            photo_id = str(item.get("photo_id") or "")
            if photo_id:
                photos_by_id[photo_id] = item
            hike_id = str(item.get("hike_id") or "")
            if hike_id:
                visits.add(hike_id)
            observed = str(item.get("observed_on") or item.get("hike_date") or "")
            if observed:
                dates.add(observed[:10])
            phases.update(_codes(item.get("phenophases")))
        photos = list(photos_by_id.values())
        photo_ids = list(photos_by_id)
        checked = [reviews.get(photo_id) for photo_id in photo_ids]
        reviewed_count = sum(1 for item in checked if item and item.get("checked"))
        unreviewed_count = max(0, len(photo_ids) - reviewed_count)
        no_tags_count = sum(
            1 for item in checked
            if item and item.get("checked") and not _codes(item.get("view_tags"))
        )
        view_tags = set().union(*(_codes(item.get("view_tags")) for item in checked if item)) if checked else set()
        visits_count = len(visits)
        place_ids = sorted({str(item.get("place_id") or "") for item in records if item.get("place_id")})
        place_name = next((str(item.get("place_name") or "") for item in records if item.get("place_name")), "")
        common = {
            "subject_key": key,
            "taxon_id": first.get("species_taxon_id") or first.get("taxon_id"),
            "common_name": str(first.get("common_name") or ""),
            "scientific_name": str(first.get("scientific_name") or ""),
            "photo_ids": photo_ids,
            "photo_count": len(photo_ids),
            "visit_count": visits_count,
            "dates": sorted(dates),
            "place_ids": place_ids,
            "place_name": place_name,
            "reviewed_photo_count": reviewed_count,
            "unreviewed_photo_count": unreviewed_count,
            "checked_without_tags_count": no_tags_count,
            "view_tags": sorted(view_tags),
        }
        def add(gap_type: str, title: str, reason: str, action_label: str, priority: int) -> None:
            action_key = f"{key}:{gap_type}"
            action = action_by_key.get(action_key) or {}
            action_state = str(action.get("action") or "")
            if action_state in {"dismissed", "not_applicable"}:
                return
            snoozed_until = str(action.get("snoozed_until") or "")
            if action_state == "snoozed" and snoozed_until and snoozed_until >= current_day.isoformat():
                return
            if action_state == "snoozed" and snoozed_until and snoozed_until < current_day.isoformat():
                action_state = ""
            suggestions.append({
                **common,
                "subject_key": action_key,
                "gap_type": gap_type,
                "title": title,
                "reason": reason,
                "next_action": action_label,
                "priority": priority,
                "action": action_state or None,
                "algorithm_version": BLIND_SPOTS_ALGORITHM_VERSION,
            })

        if unreviewed_count:
            add(
                "unreviewed_photos",
                f"Review {unreviewed_count} unreviewed photo{'s' if unreviewed_count != 1 else ''} of {name}",
                "These images have not been checked for useful views yet.",
                "Tag existing evidence",
                1,
            )
        if no_tags_count:
            add(
                "no_view_evidence_tagged",
                f"{no_tags_count} checked photo{'s' if no_tags_count != 1 else ''} have no view tags",
                "Checked photos without a tag are unknown evidence, not evidence of absence.",
                "Review photos in sequence",
                2,
            )
        visits_label = f"{visits_count} distinct outing{'s' if visits_count != 1 else ''}"
        if visits_count == 1:
            add(
                "one_visit",
                f"Only one outing documents {name}",
                f"{len(photo_ids)} photo{'s' if len(photo_ids) != 1 else ''} came from {visits_label}.",
                "Look for a second encounter",
                3,
            )
        iconic = str(first.get("iconic_taxon_name") or "").strip().casefold()
        if iconic in PLANT_TAXA and visits_count >= 2 and not phases.intersection({"flowering", "flower", "flowers"}):
            add(
                "flowering_not_tagged",
                f"{len(photo_ids)} photos across {visits_count} outings. No flowers tagged.",
                "No flowering annotation is recorded. Untagged photos do not establish that flowers were absent.",
                "Inspect older photos or plan a return",
                4,
            )
        if photo_ids and reviewed_count == len(photo_ids) and view_tags and view_tags <= {"leaf", "leaves"}:
            add(
                "more_views",
                f"All {len(photo_ids)} checked photos show leaves",
                "Every reviewed view was explicitly tagged as a leaf view.",
                "Request a whole plant, flower, fruit, or bark view",
                5,
            )

    suggestions.sort(key=lambda item: (int(item["priority"]), -int(item["visit_count"]), item["common_name"].casefold(), item["subject_key"]))
    return {
        "algorithm_version": BLIND_SPOTS_ALGORITHM_VERSION,
        "suggestions": suggestions[:max(0, min(int(max_items), 50))],
        "guidance": "Suggestions describe what your journal has documented. Missing evidence is unknown, not biological absence.",
    }
