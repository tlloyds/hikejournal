from __future__ import annotations

from collections import defaultdict
from datetime import UTC, date, datetime
from typing import Any, Iterable

from hike_journal.domain.badges import TRAIL_BADGE_CATALOG, calculate_trail_badges


TRAIL_BADGE_RULE_VERSION = "trail-medals-v1"


def _moment(value: Any) -> tuple[datetime | None, str]:
    if not value:
        return None, "unknown"
    if isinstance(value, datetime):
        return (value if value.tzinfo else value.replace(tzinfo=UTC)), "recorded"
    if isinstance(value, date):
        return datetime(value.year, value.month, value.day, tzinfo=UTC), "estimated"
    raw = str(value).strip()
    if len(raw) == 10:
        try:
            parsed_date = date.fromisoformat(raw)
        except ValueError:
            return None, "unknown"
        return datetime(parsed_date.year, parsed_date.month, parsed_date.day, tzinfo=UTC), "estimated"
    try:
        parsed = datetime.fromisoformat(raw.replace("Z", "+00:00"))
    except ValueError:
        try:
            parsed_date = date.fromisoformat(raw[:10])
        except ValueError:
            return None, "unknown"
        return datetime(parsed_date.year, parsed_date.month, parsed_date.day, tzinfo=UTC), "estimated"
    return (parsed if parsed.tzinfo else parsed.replace(tzinfo=UTC)), "recorded"


def _species_key(item: dict[str, Any]) -> str:
    taxon_id = item.get("species_taxon_id") or item.get("taxon_id")
    if taxon_id not in (None, ""):
        return f"taxon:{taxon_id}"
    scientific = str(item.get("scientific_name") or "").strip().casefold()
    return f"scientific:{scientific}" if scientific else f"common:{str(item.get('common_name') or 'unknown').strip().casefold()}"


def infer_first_unlocks(
    hikes: Iterable[dict[str, Any]],
    observations: Iterable[dict[str, Any]],
    quests: Iterable[dict[str, Any]] = (),
) -> dict[str, dict[str, Any]]:
    """Replay reliable journal events; leave unsupported milestones undated."""
    hike_rows = list(hikes)
    observation_rows = list(observations)
    quest_rows = list(quests)
    eligible = {
        badge.definition.id: badge.earned
        for badge in calculate_trail_badges(hike_rows, observation_rows, quest_rows)
    }
    events: list[dict[str, Any]] = []
    for hike in hike_rows:
        hike_id = str(hike.get("id") or "")
        at, precision = _moment(hike.get("created_at") or hike.get("started_at") or hike.get("hike_date"))
        try:
            miles = max(0.0, float(hike.get("distance_miles") or 0.0))
        except (TypeError, ValueError):
            miles = 0.0
        events.append({
            "at": at,
            "precision": precision,
            "key": f"hike:{hike_id}",
            "hike_id": hike_id,
            "hike_delta": 1.0,
            "miles_delta": miles,
            "longest": miles,
            "taxon_key": None,
            "iconic_taxon_name": "",
            "source_id": hike_id,
            "kind": "hike",
        })

    # Use identification-event time for species credit. Occurrence dates alone
    # cannot establish when a later identification earned a medal.
    first_taxon_event: dict[str, dict[str, Any]] = {}
    for observation in observation_rows:
        history = observation.get("identification_history") or []
        if isinstance(history, str) or not isinstance(history, list):
            continue
        for history_event in history:
            if not isinstance(history_event, dict) or not history_event.get("became_current"):
                continue
            taxon_event = {
                "taxon_id": history_event.get("species_taxon_id") or history_event.get("taxon_id"),
                "species_taxon_id": history_event.get("species_taxon_id"),
                "scientific_name": history_event.get("scientific_name"),
                "common_name": history_event.get("common_name"),
                "iconic_taxon_name": history_event.get("iconic_taxon_name") or observation.get("iconic_taxon_name"),
            }
            key = _species_key(taxon_event)
            at, precision = _moment(history_event.get("created_at"))
            candidate = {
                "at": at,
                "precision": precision,
                "key": f"taxon:{key}:{history_event.get('id') or observation.get('id') or ''}",
                "hike_id": str(observation.get("hike_id") or ""),
                "hike_delta": 0.0,
                "miles_delta": 0.0,
                "longest": 0.0,
                "taxon_key": key,
                "iconic_taxon_name": taxon_event["iconic_taxon_name"] or "",
                "source_id": str(history_event.get("id") or observation.get("id") or ""),
                "kind": "identification",
            }
            existing = first_taxon_event.get(key)
            if existing is None or (at is not None and (existing["at"] is None or at < existing["at"])):
                first_taxon_event[key] = candidate
    events.extend(first_taxon_event.values())

    # Quest completion can be dated only if the source record actually carries
    # a completion timestamp; otherwise an eligible quest medal stays unknown.
    for quest in quest_rows:
        if not quest.get("completed_at"):
            continue
        at, precision = _moment(quest.get("completed_at"))
        events.append({
            "at": at,
            "precision": precision,
            "key": f"quest:{quest.get('id') or ''}",
            "hike_id": None,
            "hike_delta": 0.0,
            "miles_delta": 0.0,
            "longest": 0.0,
            "taxon_key": None,
            "iconic_taxon_name": "",
            "source_id": str(quest.get("id") or ""),
            "kind": "quest",
        })

    dated_events = [event for event in events if event["at"] is not None]
    dated_events.sort(key=lambda event: (event["at"], event["key"]))
    metrics: dict[str, float] = defaultdict(float)
    species_seen: set[str] = set()
    first_unlocks: dict[str, dict[str, Any]] = {}
    for event in dated_events:
        metrics["hike_count"] += float(event["hike_delta"])
        metrics["total_miles"] += float(event["miles_delta"])
        metrics["longest_hike"] = max(metrics["longest_hike"], float(event["longest"]))
        if event["taxon_key"] and event["taxon_key"] not in species_seen:
            species_seen.add(event["taxon_key"])
            metrics["species_count"] += 1
            iconic = str(event["iconic_taxon_name"]).casefold()
            if iconic in {"plantae", "plant"}:
                metrics["plants"] += 1
            elif iconic in {"mammalia", "mammal"}:
                metrics["mammals"] += 1
            elif iconic in {"fungi", "fungus"}:
                metrics["fungi"] += 1
            elif iconic in {"aves", "bird"}:
                metrics["birds"] += 1
            elif iconic in {"insecta", "insect"}:
                metrics["insects"] += 1
        if event["kind"] == "quest":
            metrics["completed_quests"] += 1
        for definition in TRAIL_BADGE_CATALOG:
            if definition.id in first_unlocks:
                continue
            if metrics[definition.metric] >= definition.target:
                first_unlocks[definition.id] = {
                    "badge_id": definition.id,
                    "rule_version": TRAIL_BADGE_RULE_VERSION,
                    "unlocked_at": event["at"].isoformat(),
                    "precision": event["precision"],
                    "evidence_type": event["kind"],
                    "source_id": event["source_id"],
                    "hike_id": event["hike_id"],
                    "metric_snapshot": {definition.metric: metrics[definition.metric]},
                }

    # Unreliable/partial historical evidence is represented honestly. Never
    # substitute the date the feature was opened for the first earned date.
    for badge_id, is_earned in eligible.items():
        if is_earned and badge_id not in first_unlocks:
            first_unlocks[badge_id] = {
                "badge_id": badge_id,
                "rule_version": TRAIL_BADGE_RULE_VERSION,
                "unlocked_at": None,
                "precision": "unknown",
                "evidence_type": "journal_snapshot",
                "source_id": None,
                "hike_id": None,
                "metric_snapshot": {},
            }
    return first_unlocks
