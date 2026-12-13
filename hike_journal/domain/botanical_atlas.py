from __future__ import annotations

from collections import Counter, defaultdict
from datetime import UTC, date, datetime
from math import atan, ceil, exp, floor, hypot, log, pi, radians, tan
from typing import Any, Iterable


BOTANICAL_ATLAS_VERSION = "botanical-atlas-grid100-v1"
GRID_METERS = 100.0
EARTH_RADIUS = 6_378_137.0
DEFAULT_LOCATION_UNCERTAINTY_METERS = 20.0
MAX_ASSIGNMENT_UNCERTAINTY_METERS = 100.0
ECOLOGY_LABELS = {"native", "non_native", "invasive", "unknown"}


def _species_key(item: dict[str, Any]) -> str:
    taxon = item.get("species_taxon_id") or item.get("taxon_id")
    if taxon not in (None, ""):
        return f"taxon:{taxon}"
    scientific = str(item.get("scientific_name") or "").strip().casefold()
    return f"scientific:{scientific}" if scientific else f"common:{str(item.get('common_name') or 'unknown').strip().casefold()}"


def _date_value(value: Any) -> date | None:
    if not value:
        return None
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    try:
        return date.fromisoformat(str(value)[:10])
    except ValueError:
        return None


def _project(lat: float, lng: float) -> tuple[float, float]:
    clipped_lat = max(-85.0, min(85.0, lat))
    return (
        EARTH_RADIUS * radians(lng),
        EARTH_RADIUS * log(tan(pi / 4 + radians(clipped_lat) / 2)),
    )


def _grid_cell(lat: float, lng: float) -> tuple[str, int, int, float, float, float, float]:
    x, y = _project(lat, lng)
    cell_x = floor(x / GRID_METERS)
    cell_y = floor(y / GRID_METERS)
    left = cell_x * GRID_METERS
    bottom = cell_y * GRID_METERS
    center_x = left + GRID_METERS / 2
    center_y = bottom + GRID_METERS / 2
    center_lng = center_x / EARTH_RADIUS * 180 / pi
    center_lat = (2 * atan(exp(center_y / EARTH_RADIUS)) - pi / 2) * 180 / pi
    edge_distance = min(x - left, left + GRID_METERS - x, y - bottom, bottom + GRID_METERS - y)
    return f"{BOTANICAL_ATLAS_VERSION}:{cell_x}:{cell_y}", cell_x, cell_y, center_lat, center_lng, edge_distance, x


def _phenophase_codes(value: Any) -> set[str]:
    if isinstance(value, str):
        value = [value]
    if not isinstance(value, (list, tuple, set)):
        return set()
    return {
        str(item.get("code") if isinstance(item, dict) else item).strip().casefold()
        for item in value
        if (item.get("code") if isinstance(item, dict) else item)
    }


def _ecology_details(observation: dict[str, Any]) -> dict[str, str]:
    label = str(observation.get("ecology_label") or "unknown").strip().casefold()
    if label not in ECOLOGY_LABELS:
        label = "unknown"
    region = str(observation.get("ecology_region_code") or "").strip()
    source = str(observation.get("ecology_source") or "").strip()
    source_url = str(observation.get("ecology_source_url") or "").strip()
    if not region:
        label = "unknown"
    if label == "unknown":
        source = ""
        source_url = ""
    return {
        "ecology_label": label,
        "ecology_region_code": region,
        "ecology_place_name": str(observation.get("ecology_place_name") or "").strip(),
        "ecology_source": source,
        "ecology_source_url": source_url,
    }


def _route_samples(groups: Any) -> list[tuple[tuple[int, int], float]]:
    result: list[tuple[tuple[int, int], float]] = []
    if not isinstance(groups, list):
        return result
    for group in groups:
        if not isinstance(group, list):
            continue
        points = []
        for point in group:
            if not isinstance(point, dict):
                continue
            try:
                lat, lng = float(point.get("lat")), float(point.get("lng"))
            except (TypeError, ValueError):
                continue
            if -85 <= lat <= 85 and -180 <= lng <= 180:
                points.append(_project(lat, lng))
        for (x1, y1), (x2, y2) in zip(points, points[1:]):
            length = hypot(x2 - x1, y2 - y1)
            if length < 0.25:
                continue
            samples = max(1, int(ceil(length / 25.0)))
            step = length / samples
            for index in range(samples):
                distance = (index + 0.5) * step
                ratio = distance / length
                cell_x = floor((x1 + (x2 - x1) * ratio) / GRID_METERS)
                cell_y = floor((y1 + (y2 - y1) * ratio) / GRID_METERS)
                result.append(((cell_x, cell_y), step))
    return result


def build_botanical_atlas(
    *,
    observations: Iterable[dict[str, Any]],
    photos_by_id: dict[str, dict[str, Any]],
    hikes_by_id: dict[str, dict[str, Any]],
    routes_by_hike: dict[str, list[list[dict[str, float]]]] | None = None,
    year: int | None = None,
    month: int | None = None,
    taxon_id: int | None = None,
    phenophase: str | None = None,
    ecology_status: str | None = None,
    place_id: str | None = None,
    offset: int = 0,
    limit: int = 100,
    evidence_limit: int = 12,
) -> dict[str, Any]:
    routes_by_hike = routes_by_hike or {}
    groups: dict[str, dict[str, Any]] = {}
    unlocated: list[dict[str, Any]] = []
    by_cell_outing: dict[tuple[str, str], dict[str, Any]] = defaultdict(lambda: {"species": set(), "dates": set(), "photo_ids": set()})
    place_totals: dict[str, dict[str, Any]] = defaultdict(lambda: {"name": "", "photos": 0, "species": set(), "visits": set()})
    assigned_count = uncertain_count = unlocated_count = 0
    for observation in observations:
        if str(observation.get("status") or "confirmed") != "confirmed":
            continue
        species_id = observation.get("species_taxon_id") or observation.get("taxon_id")
        if taxon_id is not None and str(species_id or "") != str(taxon_id):
            continue
        photo_id = str(observation.get("photo_id") or "")
        photo = photos_by_id.get(photo_id, {})
        hike_id = str(observation.get("hike_id") or "")
        hike = hikes_by_id.get(hike_id, {})
        actual_place_id = str(hike.get("location_id") or photo.get("location_id") or "")
        place_name = str(hike.get("location_name") or photo.get("location_name") or "")
        if place_id and actual_place_id != place_id:
            continue
        observed = _date_value(observation.get("observed_on") or photo.get("taken_at") or hike.get("hike_date"))
        if year is not None and (observed is None or observed.year != year):
            continue
        if month is not None and (observed is None or observed.month != month):
            continue
        phases = _phenophase_codes(observation.get("phenophases"))
        if phenophase and phenophase.casefold() not in phases:
            continue
        ecology = _ecology_details(observation)
        if ecology_status and ecology["ecology_label"] != ecology_status.casefold():
            continue
        species_key = _species_key(observation)
        if actual_place_id or place_name:
            place_key = actual_place_id or place_name
            place_row = place_totals[place_key]
            place_row["name"] = place_name or place_key
            place_row["photos"] += 1
            place_row["species"].add(species_key)
            if hike_id:
                place_row["visits"].add(hike_id)
        try:
            lat = float(photo.get("lat"))
            lng = float(photo.get("lng"))
        except (TypeError, ValueError):
            lat = lng = float("nan")
        if not (-90 <= lat <= 90 and -180 <= lng <= 180):
            unlocated_count += 1
            unlocated.append({
                "species_key": species_key,
                "taxon_id": species_id,
                "common_name": str(observation.get("common_name") or "Unknown species"),
                "scientific_name": str(observation.get("scientific_name") or ""),
                "photo_id": photo_id or None,
                "hike_id": hike_id or None,
                "place_id": actual_place_id or None,
                "place_name": place_name,
                "date": observed.isoformat() if observed else None,
                **ecology,
            })
            continue
        cell_key, cell_x, cell_y, center_lat, center_lng, edge_distance, _ = _grid_cell(lat, lng)
        try:
            supplied_accuracy = float(photo.get("accuracy_meters"))
            if supplied_accuracy < 0:
                supplied_accuracy = DEFAULT_LOCATION_UNCERTAINTY_METERS
        except (TypeError, ValueError):
            supplied_accuracy = DEFAULT_LOCATION_UNCERTAINTY_METERS
        is_uncertain = supplied_accuracy > MAX_ASSIGNMENT_UNCERTAINTY_METERS or edge_distance <= supplied_accuracy
        assigned_count += 1
        if is_uncertain:
            uncertain_count += 1
        row = groups.setdefault(cell_key, {
            "cell_id": cell_key,
            "grid_version": BOTANICAL_ATLAS_VERSION,
            "grid_meters": GRID_METERS,
            "grid_x": cell_x,
            "grid_y": cell_y,
            "center_lat": round(center_lat, 3),
            "center_lng": round(center_lng, 3),
            "species": {},
            "visit_ids": set(),
            "everyday_count": 0,
            "uncertain_count": 0,
            "route_meters_by_hike": Counter(),
        })
        date_text = observed.isoformat() if observed else None
        species_row = row["species"].setdefault(species_key, {
            "species_key": species_key,
            "taxon_id": species_id,
            "common_name": str(observation.get("common_name") or "Unknown species"),
            "scientific_name": str(observation.get("scientific_name") or ""),
            "dates": [],
            "photo_ids": [],
            "uncertain_photo_ids": [],
            "phenophases": set(),
            "visit_ids": set(),
            **ecology,
        })
        if species_row["ecology_label"] == "unknown" and ecology["ecology_label"] != "unknown":
            species_row.update(ecology)
        if date_text and date_text not in species_row["dates"]:
            species_row["dates"].append(date_text)
        if photo_id and photo_id not in species_row["photo_ids"]:
            species_row["photo_ids"].append(photo_id)
        if is_uncertain and photo_id and photo_id not in species_row["uncertain_photo_ids"]:
            species_row["uncertain_photo_ids"].append(photo_id)
        species_row["phenophases"].update(phases)
        if hike_id:
            row["visit_ids"].add(hike_id)
            species_row["visit_ids"].add(hike_id)
            outing = by_cell_outing[(cell_key, hike_id)]
            outing["species"].add(species_key)
            if date_text:
                outing["dates"].add(date_text)
            if photo_id:
                outing["photo_ids"].add(photo_id)
        else:
            row["everyday_count"] += 1
        if is_uncertain:
            row["uncertain_count"] += 1

    for hike_id, route_groups in routes_by_hike.items():
        for (cell_x, cell_y), length in _route_samples(route_groups):
            key = f"{BOTANICAL_ATLAS_VERSION}:{cell_x}:{cell_y}"
            if key in groups:
                groups[key]["route_meters_by_hike"][hike_id] += length

    pairs_by_cell: dict[str, Counter[tuple[str, str]]] = defaultdict(Counter)
    for (cell_id, _outing_id), outing in by_cell_outing.items():
        species = sorted(outing["species"])
        for index, first in enumerate(species):
            for second in species[index + 1:]:
                pairs_by_cell[cell_id][(first, second)] += 1
    cooccurrence_by_cell: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for cell_id, pairs in pairs_by_cell.items():
        for (first, second), visits in pairs.items():
            cooccurrence_by_cell[cell_id].append({"species_keys": [first, second], "joint_visit_count": visits})

    cells = []
    for key, row in groups.items():
        species_rows = []
        for species_row in row["species"].values():
            species_rows.append({
                **species_row,
                "first_date": min(species_row["dates"], default=None),
                "latest_date": max(species_row["dates"], default=None),
                "months": sorted({int(value[5:7]) for value in species_row["dates"] if len(value) >= 7}),
                "photo_ids": species_row["photo_ids"][:max(1, min(evidence_limit, 50))],
                "uncertain_photo_ids": species_row["uncertain_photo_ids"][:max(1, min(evidence_limit, 50))],
                "phenophases": sorted(species_row["phenophases"]),
                "ecology_label": species_row["ecology_label"],
                "ecology_region_code": species_row["ecology_region_code"],
                "ecology_place_name": species_row["ecology_place_name"],
                "ecology_source": species_row["ecology_source"],
                "ecology_source_url": species_row["ecology_source_url"],
                "visit_count": len(species_row["visit_ids"]),
                "dates": sorted(species_row["dates"]),
                "visit_ids": sorted(species_row["visit_ids"]),
            })
        species_rows.sort(key=lambda item: (item["common_name"].casefold(), item["species_key"]))
        cells.append({
            **{key: value for key, value in row.items() if key != "species" and key != "visit_ids" and key != "route_meters_by_hike"},
            "visit_count": len(row["visit_ids"]),
            "species_count": len(species_rows),
            "route_visit_count": len(row["route_meters_by_hike"]),
            "route_meters": round(sum(row["route_meters_by_hike"].values()), 1),
            "species": species_rows,
            "cooccurrences": cooccurrence_by_cell.get(key, []),
            "location_uncertainty_policy_meters": DEFAULT_LOCATION_UNCERTAINTY_METERS,
        })
    cells.sort(key=lambda item: (-item["species_count"], -item["visit_count"], item["cell_id"]))
    visible_cells = cells[max(0, offset):max(0, offset) + max(1, min(limit, 500))]
    return {
        "algorithm_version": BOTANICAL_ATLAS_VERSION,
        "grid_version": BOTANICAL_ATLAS_VERSION,
        "grid_meters": GRID_METERS,
        "filters": {"year": year, "month": month, "taxon_id": taxon_id, "phenophase": phenophase, "ecology_status": ecology_status, "place_id": place_id},
        "total_cell_count": len(cells),
        "offset": max(0, offset),
        "limit": max(1, min(limit, 500)),
        "assigned_photo_observations": assigned_count,
        "uncertain_photo_observations": uncertain_count,
        "unlocated_photo_observations": unlocated_count,
        "cells": visible_cells,
        "places_without_coordinates": [
            {"id": key, "name": value["name"], "photo_observation_count": value["photos"], "species_count": len(value["species"]), "visit_count": len(value["visits"])}
            for key, value in sorted(place_totals.items())
        ],
        "unlocated_evidence": unlocated[max(0, offset):max(0, offset) + max(1, min(evidence_limit, 100))],
        "guidance": "Map cells group private photo coordinates at a fixed 100 m grid. Cell centers are approximate; uncertain and unlocated evidence remain visible for review. Co-occurrence means both taxa were confirmed in the same cell on the same outing.",
    }
