from __future__ import annotations

from collections import Counter, defaultdict
from datetime import UTC, date, datetime, time, timedelta
from typing import Any, Iterable
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError


YEARBOOK_ALGORITHM_VERSION = "journal-yearbook-v1"


def _period_bounds(period_type: str, period_start: date) -> tuple[date, date]:
    if period_type == "month":
        start = period_start.replace(day=1)
        end = date(start.year + (1 if start.month == 12 else 0), 1 if start.month == 12 else start.month + 1, 1)
        return start, end
    if period_type == "year":
        return date(period_start.year, 1, 1), date(period_start.year + 1, 1, 1)
    raise ValueError("period_type must be month or year")


def _date_value(value: Any, zone: ZoneInfo) -> tuple[date | None, str]:
    if value is None or value == "":
        return None, "unknown"
    if isinstance(value, datetime):
        parsed = value
    elif isinstance(value, date):
        return value, "date"
    else:
        raw = str(value).strip()
        if len(raw) == 10:
            try:
                return date.fromisoformat(raw), "date"
            except ValueError:
                return None, "unknown"
        try:
            parsed = datetime.fromisoformat(raw.replace("Z", "+00:00"))
        except ValueError:
            return None, "unknown"
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=UTC)
    return parsed.astimezone(zone).date(), "timestamp"


def _species_key(item: dict[str, Any]) -> str:
    value = item.get("species_taxon_id") or item.get("taxon_id")
    if value not in (None, ""):
        return f"taxon:{value}"
    scientific = str(item.get("scientific_name") or "").strip().casefold()
    return f"scientific:{scientific}" if scientific else f"common:{str(item.get('common_name') or 'unknown').strip().casefold()}"


def _species_group(observation: dict[str, Any]) -> str:
    iconic = str(observation.get("iconic_taxon_name") or "").strip().casefold()
    if iconic == "plantae":
        return "plants"
    if iconic == "fungi":
        return "fungi"
    if iconic in {
        "animalia", "aves", "mammalia", "insecta", "arachnida", "reptilia",
        "amphibia", "actinopterygii", "chondrichthyes", "mollusca",
        "gastropoda", "annelida", "myriapoda",
        "malacostraca", "echinodermata", "cnidaria",
    }:
        return "animals"
    return "other"


def _occurrence_date(
    observation: dict[str, Any],
    photos_by_id: dict[str, dict[str, Any]],
    hikes_by_id: dict[str, dict[str, Any]],
    zone: ZoneInfo,
) -> tuple[date | None, str]:
    if observation.get("observed_on"):
        return _date_value(observation.get("observed_on"), zone)
    photo = photos_by_id.get(str(observation.get("photo_id") or ""), {})
    if photo.get("taken_at"):
        result, precision = _date_value(photo.get("taken_at"), zone)
        return result, "photo_capture" if precision != "unknown" else precision
    hike = hikes_by_id.get(str(observation.get("hike_id") or ""), {})
    if hike.get("hike_date"):
        result, _ = _date_value(hike.get("hike_date"), zone)
        return result, "outing_date" if result else "unknown"
    return None, "unknown"


def _in_period(value: date | None, start: date, end: date) -> bool:
    return value is not None and start <= value < end


def _monthly_summary(year: int, month: int, hikes: list[dict[str, Any]], dated_observations: list[dict[str, Any]]) -> dict[str, Any]:
    hike_ids = {str(item.get("id") or "") for item in hikes if str(item.get("hike_date") or "").startswith(f"{year:04d}-{month:02d}")}
    observations = [item for item in dated_observations if item["date"].year == year and item["date"].month == month]
    return {
        "year": year,
        "month": month,
        "outing_count": len(hike_ids),
        "miles": round(sum(float(item.get("distance_miles") or 0) for item in hikes if str(item.get("id") or "") in hike_ids), 2),
        "species_count": len({_species_key(item["observation"]) for item in observations}),
        "photo_count": len({str(item["observation"].get("photo_id") or "") for item in observations if item["observation"].get("photo_id")}),
    }


def build_yearbook(
    *,
    period_type: str,
    period_start: date,
    hikes: Iterable[dict[str, Any]],
    observations: Iterable[dict[str, Any]],
    photos_by_id: dict[str, dict[str, Any]] | None = None,
    medals: Iterable[dict[str, Any]] = (),
    questions: Iterable[dict[str, Any]] = (),
    time_zone: str = "UTC",
    today: date | None = None,
    cover_photo_id: str | None = None,
    hidden_photo_ids: Iterable[str] = (),
    note: str = "",
    evidence_limit: int = 100,
) -> dict[str, Any]:
    try:
        zone = ZoneInfo(time_zone)
    except ZoneInfoNotFoundError as exc:
        raise ValueError("Unknown time zone") from exc
    start, end = _period_bounds(period_type, period_start)
    today = today or datetime.now(zone).date()
    effective_end = min(end, today + timedelta(days=1)) if start <= today < end else end
    hidden = set(hidden_photo_ids)
    hikes_all = list(hikes)
    observations_all = [item for item in observations if str(item.get("status") or "confirmed") == "confirmed"]
    photos_by_id = photos_by_id or {}
    hikes_by_id = {str(item.get("id") or ""): item for item in hikes_all}
    dated = []
    for observation in observations_all:
        observed, precision = _occurrence_date(observation, photos_by_id, hikes_by_id, zone)
        if observed is not None:
            dated.append({"observation": observation, "date": observed, "precision": precision})
    selected = [item for item in dated if _in_period(item["date"], start, effective_end)]
    period_hikes = [
        hike for hike in hikes_all
        if (hike_date := _date_value(hike.get("hike_date"), zone)[0]) is not None
        and _in_period(hike_date, start, effective_end)
    ]

    prior_by_species: dict[str, list[date]] = defaultdict(list)
    prior_by_place: dict[tuple[str, str], list[date]] = defaultdict(list)
    for item in dated:
        observation = item["observation"]
        key = _species_key(observation)
        prior_by_species[key].append(item["date"])
        hike = hikes_by_id.get(str(observation.get("hike_id") or ""), {})
        place = str(hike.get("location_id") or hike.get("location_name") or "")
        if place:
            prior_by_place[(key, place)].append(item["date"])
    for values in prior_by_species.values():
        values.sort()
    for values in prior_by_place.values():
        values.sort()

    first_records: dict[str, dict[str, Any]] = {}
    first_at_place: dict[tuple[str, str], dict[str, Any]] = {}
    rediscoveries: dict[str, dict[str, Any]] = {}
    yearly_firsts: dict[str, dict[str, Any]] = {}
    for item in sorted(selected, key=lambda row: (row["date"], str(row["observation"].get("photo_id") or ""))):
        observation = item["observation"]
        key = _species_key(observation)
        record = {
            "species_key": key,
            "taxon_id": observation.get("species_taxon_id") or observation.get("taxon_id"),
            "common_name": str(observation.get("common_name") or "Unknown species"),
            "scientific_name": str(observation.get("scientific_name") or ""),
            "date": item["date"].isoformat(),
            "date_precision": item["precision"],
            "photo_id": str(observation.get("photo_id") or "") or None,
            "hike_id": str(observation.get("hike_id") or "") or None,
        }
        hike = hikes_by_id.get(str(observation.get("hike_id") or ""), {})
        place = str(hike.get("location_id") or hike.get("location_name") or "")
        if key not in first_records:
            prior = [value for value in prior_by_species[key] if value < item["date"]]
            if not prior:
                first_records[key] = {**record, "first_type": "first_ever"}
            else:
                previous = max(prior)
                if (item["date"] - previous).days >= 365:
                    rediscoveries[key] = {**record, "first_type": "rediscovery", "previous_record_date": previous.isoformat(), "gap_days": (item["date"] - previous).days}
        year_prior = [value for value in prior_by_species[key] if value.year == item["date"].year and value < item["date"]]
        if item["date"].year == start.year and not year_prior and key not in yearly_firsts:
            yearly_firsts[key] = {**record, "first_type": "first_this_year"}
        if place and (key, place) not in first_at_place:
            prior_here = [value for value in prior_by_place[(key, place)] if value < item["date"]]
            if not prior_here:
                first_at_place[(key, place)] = {**record, "first_type": "first_at_place", "place_id_or_name": place}

    photos = []
    hidden_photos = []
    seen_photo_ids: set[str] = set()
    seen_hidden_photo_ids: set[str] = set()
    photo_limit = max(1, min(evidence_limit, 500))
    def photo_location(observation: dict[str, Any], photo: dict[str, Any]) -> str:
        hike_id = str(observation.get("hike_id") or photo.get("hike_id") or "")
        return str(hikes_by_id.get(hike_id, {}).get("location_name") or "")

    for item in sorted(selected, key=lambda row: (row["date"], str(row["observation"].get("photo_id") or "")), reverse=True):
        observation = item["observation"]
        photo_id = str(observation.get("photo_id") or "")
        if not photo_id:
            continue
        destination = hidden_photos if photo_id in hidden else photos
        seen = seen_hidden_photo_ids if photo_id in hidden else seen_photo_ids
        if photo_id in seen or len(destination) >= photo_limit:
            continue
        seen.add(photo_id)
        photo = photos_by_id.get(photo_id, {})
        destination.append({
            "photo_id": photo_id,
            "date": item["date"].isoformat(),
            "common_name": str(observation.get("common_name") or ""),
            "scientific_name": str(observation.get("scientific_name") or ""),
            "caption": str(photo.get("caption") or ""),
            "location_name": photo_location(observation, photo),
            "url": str(photo.get("public_url") or ""),
        })
    preferred_covers = {str(hike.get("cover_photo_id") or "") for hike in hikes_all}
    if cover_photo_id:
        preferred_covers.add(cover_photo_id)
    if cover_photo_id not in seen_photo_ids:
        cover_photo_id = photos[0]["photo_id"] if photos else None

    place_counts: Counter[str] = Counter()
    for hike in period_hikes:
        place = str(hike.get("location_name") or "Everyday")
        place_counts[place] += 1
    species = {_species_key(item["observation"]) for item in selected}
    # Count distinct taxa once, even when they have many photographs. Prefer a
    # classified observation if an older record lacks its iconic taxon.
    species_groups_by_key: dict[str, str] = {}
    for item in selected:
        observation = item["observation"]
        key = _species_key(observation)
        group = _species_group(observation)
        if key not in species_groups_by_key or species_groups_by_key[key] == "other":
            species_groups_by_key[key] = group
    group_counts = Counter(species_groups_by_key.values())
    group_photos: dict[str, list[dict[str, Any]]] = defaultdict(list)
    group_photo_ids: set[str] = set()

    def photo_rank(item: dict[str, Any]) -> tuple[bool, bool, date]:
        observation = item["observation"]
        names = (str(observation.get("common_name") or "").strip(),
                 str(observation.get("scientific_name") or "").strip())
        named = any(name and name.casefold() not in {"unknown", "unknown species", "nearby species"} for name in names)
        return named, str(observation.get("photo_id") or "") in preferred_covers, item["date"]

    for item in sorted(selected, key=photo_rank, reverse=True):
        observation = item["observation"]
        group = species_groups_by_key[_species_key(observation)]
        photo_id = str(observation.get("photo_id") or "")
        photo = photos_by_id.get(photo_id, {})
        if (photo_rank(item)[0] and len(group_photos[group]) < 12 and photo_id
                and photo_id not in hidden and photo_id not in group_photo_ids and photo.get("public_url")):
            group_photo_ids.add(photo_id)
            group_photos[group].append({
                "photo_id": photo_id, "date": item["date"].isoformat(),
                "common_name": str(observation.get("common_name") or ""),
                "scientific_name": str(observation.get("scientific_name") or ""),
                "caption": str(photo.get("caption") or ""), "url": str(photo["public_url"]),
                "location_name": photo_location(observation, photo),
            })
    species_groups = [
        {"group": group, "species_count": group_counts[group],
         "photo": next(iter(group_photos[group]), None), "photos": group_photos[group]}
        for group in ("plants", "animals", "fungi", "other") if group_counts[group]
    ]
    stage_counts: Counter[str] = Counter()
    species_stage: dict[str, dict[str, Any]] = {}
    for item in selected:
        observation = item["observation"]
        key = _species_key(observation)
        phases = observation.get("phenophases") or []
        if isinstance(phases, str):
            phases = [phases]
        for phase in phases:
            code = str(phase.get("code") if isinstance(phase, dict) else phase).strip()
            if not code:
                continue
            stage_counts[code] += 1
            species_stage.setdefault(key, {"species_key": key, "name": observation.get("common_name") or observation.get("scientific_name"), "phases": set(), "photo_ids": set()})
            species_stage[key]["phases"].add(code)
            if observation.get("photo_id"):
                species_stage[key]["photo_ids"].add(str(observation["photo_id"]))
    stages = [{**value, "phases": sorted(value["phases"]), "photo_ids": sorted(value["photo_ids"])} for value in species_stage.values()]
    month_summaries = []
    if period_type == "year":
        month_summaries = [_monthly_summary(start.year, month, hikes_all, dated) for month in range(1, 13)]
    else:
        month_summaries = [_monthly_summary(start.year, start.month, hikes_all, dated)]
    current_period = start <= today < end
    label = (start.strftime("%B %Y") if period_type == "month" else str(start.year))
    if current_period:
        label += " · month so far" if period_type == "month" else " · year so far"
    medals_in_period = [
        item for item in medals
        if item.get("earned_at") and _in_period(_date_value(item.get("earned_at"), zone)[0], start, effective_end)
    ]
    return {
        "algorithm_version": YEARBOOK_ALGORITHM_VERSION,
        "period": {"type": period_type, "start": start.isoformat(), "end_exclusive": effective_end.isoformat(), "label": label, "time_zone": time_zone, "is_complete": not current_period},
        "summary": {
            "outing_count": len(period_hikes),
            "miles": round(sum(float(item.get("distance_miles") or 0) for item in period_hikes), 2),
            "active_seconds": sum(int(item.get("duration_seconds") or 0) for item in period_hikes),
            "timed_hike_count": sum(int(item.get("duration_seconds") or 0) > 0 for item in period_hikes),
            "place_count": len(place_counts),
            "places": [{"name": name, "outing_count": count} for name, count in place_counts.most_common()],
            "species_count": len(species),
            "photo_count": len({str(item["observation"].get("photo_id") or "") for item in selected if item["observation"].get("photo_id")}),
            "everyday_species_count": len({_species_key(item["observation"]) for item in selected if not item["observation"].get("hike_id")}),
            "undated_confirmed_count": sum(1 for observation in observations_all if not any(item["observation"] is observation for item in dated)),
        },
        "outings": [
            {
                "id": str(hike.get("id") or ""),
                "title": str(hike.get("title") or "Untitled outing"),
                "hike_date": str(hike.get("hike_date") or ""),
                "distance_miles": float(hike.get("distance_miles") or 0),
                "duration_seconds": int(hike.get("duration_seconds") or 0),
                "location_name": str(hike.get("location_name") or ""),
                "is_archived": bool(hike.get("is_archived")),
            }
            for hike in sorted(period_hikes, key=lambda item: (str(item.get("hike_date") or ""), str(item.get("id") or "")))
        ],
        "cover": {"photo_id": cover_photo_id, "note": note[:500], "photo": next((item for item in photos if item["photo_id"] == cover_photo_id), None)},
        "hidden_photo_ids": sorted(hidden),
        "species_groups": species_groups,
        "photos": photos,
        "hidden_photos": hidden_photos,
        "first_records": list(first_records.values()),
        "first_at_place": list(first_at_place.values()),
        "first_this_year": list(yearly_firsts.values()),
        "rediscoveries": list(rediscoveries.values()),
        "season": {"phenophase_counts": dict(stage_counts), "species": stages},
        "milestones": medals_in_period,
        "open_questions": [item for item in questions if str(item.get("status") or "") == "open"],
        "monthly_sequence": month_summaries,
        "guidance": "Counts come from dated journal records. Photo totals do not imply population change; undated records are excluded from date-specific claims.",
    }
