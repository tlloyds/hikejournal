from __future__ import annotations

from dataclasses import dataclass
from math import atan2, cos, floor, hypot, isfinite, pi, radians
from typing import Any


METHOD_VERSION = "route-overlap-v1"
CORRIDOR_METERS = 20.0
MAX_HEADING_DEGREES = 35.0
SAMPLE_METERS = 5.0
MINIMUM_SUSTAINED_METERS = 30.0
EARTH_RADIUS_METERS = 6_371_008.8
SPATIAL_CELL_METERS = 80.0
AMBIGUOUS_OFFSET_METERS = 10.0


@dataclass(frozen=True)
class _Point:
    lat: float
    lng: float
    x: float
    y: float


@dataclass(frozen=True)
class _Edge:
    start: _Point
    end: _Point
    dx: float
    dy: float
    length: float
    heading: float


def _valid_point(raw: Any) -> tuple[float, float] | None:
    if not isinstance(raw, dict):
        return None
    try:
        lat = float(raw.get("lat"))
        lng = float(raw.get("lng"))
    except (TypeError, ValueError):
        return None
    if not isfinite(lat) or not isfinite(lng) or not -90 <= lat <= 90 or not -180 <= lng <= 180:
        return None
    return lat, lng


def _clean_groups(groups: Any) -> list[list[tuple[float, float]]]:
    if not isinstance(groups, list):
        return []
    cleaned: list[list[tuple[float, float]]] = []
    for group in groups:
        if not isinstance(group, list):
            continue
        current: list[tuple[float, float]] = []
        for raw in group:
            point = _valid_point(raw)
            if point is None:
                if len(current) >= 2:
                    cleaned.append(current)
                current = []
                continue
            if not current or point != current[-1]:
                current.append(point)
        if len(current) >= 2:
            cleaned.append(current)
    return cleaned


def _project(
    groups: list[list[tuple[float, float]]],
    *,
    origin_lat: float,
    origin_lng: float,
) -> list[list[_Point]]:
    latitude_factor = cos(radians(origin_lat))
    result: list[list[_Point]] = []
    for group in groups:
        projected = []
        previous_lng = origin_lng
        for lat, lng in group:
            # Keep the local projection continuous across the date line.
            while lng - previous_lng > 180:
                lng -= 360
            while lng - previous_lng < -180:
                lng += 360
            previous_lng = lng
            x = EARTH_RADIUS_METERS * radians(lng - origin_lng) * latitude_factor
            y = EARTH_RADIUS_METERS * radians(lat - origin_lat)
            projected.append(_Point(lat=lat, lng=((lng + 180) % 360) - 180, x=x, y=y))
        result.append(projected)
    return result


def _edges(groups: list[list[_Point]]) -> list[_Edge]:
    result = []
    for group in groups:
        for start, end in zip(group, group[1:]):
            dx = end.x - start.x
            dy = end.y - start.y
            length = hypot(dx, dy)
            if length < 0.25:
                continue
            result.append(_Edge(start, end, dx, dy, length, atan2(dy, dx)))
    return result


def _heading_difference(first: float, second: float) -> float:
    degrees = abs((first - second) * 180.0 / pi)
    return min(degrees % 180.0, 180.0 - (degrees % 180.0))


def _point_to_edge(point: _Point, edge: _Edge) -> tuple[float, float, float, float]:
    denominator = edge.dx * edge.dx + edge.dy * edge.dy
    if denominator <= 0:
        return hypot(point.x - edge.start.x, point.y - edge.start.y), edge.start.x, edge.start.y, 0.0
    raw_ratio = ((point.x - edge.start.x) * edge.dx + (point.y - edge.start.y) * edge.dy) / denominator
    ratio = max(0.0, min(1.0, raw_ratio))
    x = edge.start.x + ratio * edge.dx
    y = edge.start.y + ratio * edge.dy
    return hypot(point.x - x, point.y - y), x, y, raw_ratio


def _index_edge(index: dict[tuple[int, int], list[_Edge]], edge: _Edge) -> None:
    min_x = floor((min(edge.start.x, edge.end.x) - CORRIDOR_METERS) / SPATIAL_CELL_METERS)
    max_x = floor((max(edge.start.x, edge.end.x) + CORRIDOR_METERS) / SPATIAL_CELL_METERS)
    min_y = floor((min(edge.start.y, edge.end.y) - CORRIDOR_METERS) / SPATIAL_CELL_METERS)
    max_y = floor((max(edge.start.y, edge.end.y) + CORRIDOR_METERS) / SPATIAL_CELL_METERS)
    for cell_x in range(min_x, max_x + 1):
        for cell_y in range(min_y, max_y + 1):
            index.setdefault((cell_x, cell_y), []).append(edge)


def _spatial_index(edges: list[_Edge]) -> dict[tuple[int, int], list[_Edge]]:
    index: dict[tuple[int, int], list[_Edge]] = {}
    for edge in edges:
        _index_edge(index, edge)
    return index


def _matching_state(point: _Point, heading: float, index: dict[tuple[int, int], list[_Edge]]) -> str:
    center_x = floor(point.x / SPATIAL_CELL_METERS)
    center_y = floor(point.y / SPATIAL_CELL_METERS)
    candidates: dict[_Edge, tuple[float, float, float]] = {}
    for cell_x in range(center_x - 1, center_x + 2):
        for cell_y in range(center_y - 1, center_y + 2):
            for edge in index.get((cell_x, cell_y), []):
                angle = _heading_difference(heading, edge.heading)
                if angle > MAX_HEADING_DEGREES:
                    continue
                distance, projected_x, projected_y, along_ratio = _point_to_edge(point, edge)
                if not 0.0 <= along_ratio <= 1.0:
                    continue
                if distance <= CORRIDOR_METERS:
                    candidates[edge] = (distance, projected_x, projected_y)
    if not candidates:
        return "only"
    ranked = sorted(candidates.values(), key=lambda item: item[0])
    if ranked[0][0] > AMBIGUOUS_OFFSET_METERS:
        return "unclear"
    if len(ranked) > 1:
        first, second = ranked[0], ranked[1]
        if second[0] <= first[0] + 2.0 and hypot(second[1] - first[1], second[2] - first[2]) > 4.0:
            return "unclear"
    return "shared"


def _coordinate(edge: _Edge, distance: float) -> dict[str, float]:
    ratio = max(0.0, min(1.0, distance / edge.length))
    return {
        "lat": edge.start.lat + (edge.end.lat - edge.start.lat) * ratio,
        "lng": edge.start.lng + (edge.end.lng - edge.start.lng) * ratio,
    }


def _compare_direction(
    source_groups: list[list[_Point]],
    target_edges: list[_Edge],
    *,
    route: str,
) -> dict[str, Any]:
    index = _spatial_index(target_edges)
    shared = 0.0
    unclear = 0.0
    only = 0.0
    segments: list[dict[str, Any]] = []
    for group in source_groups:
        group_edges = _edges([group])
        bins: list[tuple[str, _Edge, float, float]] = []
        for edge in group_edges:
            sample_count = max(1, int((edge.length + SAMPLE_METERS - 1) // SAMPLE_METERS))
            step = edge.length / sample_count
            for sample_index in range(sample_count):
                start_distance = sample_index * step
                end_distance = min(edge.length, (sample_index + 1) * step)
                sample_distance = (start_distance + end_distance) / 2
                ratio = sample_distance / edge.length
                point = _Point(
                    lat=edge.start.lat + (edge.end.lat - edge.start.lat) * ratio,
                    lng=edge.start.lng + (edge.end.lng - edge.start.lng) * ratio,
                    x=edge.start.x + edge.dx * ratio,
                    y=edge.start.y + edge.dy * ratio,
                )
                bins.append((_matching_state(point, edge.heading, index), edge, start_distance, end_distance))

        run_start = 0
        while run_start < len(bins):
            state = bins[run_start][0]
            run_end = run_start + 1
            while run_end < len(bins) and bins[run_end][0] == state:
                run_end += 1
            run = bins[run_start:run_end]
            run_length = sum(end_distance - start_distance for _, _, start_distance, end_distance in run)
            if state == "shared" and run_length >= MINIMUM_SUSTAINED_METERS:
                accepted_state = "shared"
                shared += run_length
            elif state in {"shared", "unclear"}:
                # A short or competing alignment is shown as uncertain.
                accepted_state = "unclear"
                unclear += run_length
            else:
                accepted_state = "only"
                only += run_length
            if run:
                first_state, first_edge, first_start, _ = run[0]
                coordinates = [_coordinate(first_edge, first_start)]
                for _, edge, _, end_distance in run:
                    coordinates.append(_coordinate(edge, end_distance))
                segments.append({
                    "id": f"{route}:{len(segments)}",
                    "route": route,
                    "state": accepted_state,
                    "distance_meters": round(run_length, 1),
                    "coordinates": coordinates,
                })
            run_start = run_end
    return {"shared_meters": shared, "unclear_meters": unclear, "only_meters": only, "segments": segments}


def build_personal_coverage(previous_routes: Any, current_route: Any) -> dict[str, Any]:
    """Measure unique new route distance and repeated travel for one outing."""
    previous_groups: list[list[tuple[float, float]]] = []
    if isinstance(previous_routes, list):
        for route_groups in previous_routes:
            previous_groups.extend(_clean_groups(route_groups))
    current_groups = _clean_groups(current_route)
    all_groups = previous_groups + current_groups
    points = [point for group in all_groups for point in group]
    if not current_groups:
        return {
            "method_version": METHOD_VERSION,
            "status": "missing_route",
            "current_distance_meters": 0.0,
            "new_ground_meters": 0.0,
            "previously_recorded_meters": 0.0,
            "unclear_meters": 0.0,
            "segments": [],
            "guidance": "This outing has no usable recorded route geometry.",
        }
    mean_lat = sum(point[0] for point in points) / len(points)
    mean_lng = sum(point[1] for point in points) / len(points)
    latitude_span = max(point[0] for point in points) - min(point[0] for point in points)
    longitude_span = max(point[1] for point in points) - min(point[1] for point in points)
    if abs(mean_lat) >= 85 or latitude_span > 1.0 or longitude_span > 1.0:
        return {
            "method_version": METHOD_VERSION,
            "status": "unsupported_extent",
            "current_distance_meters": 0.0,
            "new_ground_meters": 0.0,
            "previously_recorded_meters": 0.0,
            "unclear_meters": 0.0,
            "segments": [],
            "guidance": "This route spans too large an area for reliable personal coverage comparison.",
        }
    projected_previous = _project(previous_groups, origin_lat=mean_lat, origin_lng=mean_lng)
    projected_current = _project(current_groups, origin_lat=mean_lat, origin_lng=mean_lng)
    seen_edges = _edges(projected_previous)
    index = _spatial_index(seen_edges)
    bins_by_group: list[list[tuple[str, _Edge, float, float]]] = []
    traveled = 0.0
    for group in projected_current:
        bins: list[tuple[str, _Edge, float, float]] = []
        group_edges = _edges([group])
        for edge in group_edges:
            traveled += edge.length
            sample_count = max(1, int((edge.length + SAMPLE_METERS - 1) // SAMPLE_METERS))
            step = edge.length / sample_count
            for sample_index in range(sample_count):
                start_distance = sample_index * step
                end_distance = min(edge.length, (sample_index + 1) * step)
                ratio = (start_distance + end_distance) / (2 * edge.length)
                point = _Point(
                    lat=edge.start.lat + (edge.end.lat - edge.start.lat) * ratio,
                    lng=edge.start.lng + (edge.end.lng - edge.start.lng) * ratio,
                    x=edge.start.x + edge.dx * ratio,
                    y=edge.start.y + edge.dy * ratio,
                )
                bins.append((_matching_state(point, edge.heading, index), edge, start_distance, end_distance))
            # Later laps and out-and-backs count traveled distance again but add
            # no new coverage. Keep each original edge as part of the visited union.
            seen_edges.append(edge)
            _index_edge(index, edge)
        bins_by_group.append(bins)

    new_ground = previously_recorded = unclear = 0.0
    segments: list[dict[str, Any]] = []
    for bins in bins_by_group:
        run_start = 0
        while run_start < len(bins):
            raw_state = bins[run_start][0]
            run_end = run_start + 1
            while run_end < len(bins) and bins[run_end][0] == raw_state:
                run_end += 1
            run = bins[run_start:run_end]
            run_length = sum(end_distance - start_distance for _, _, start_distance, end_distance in run)
            if raw_state == "shared" and run_length >= MINIMUM_SUSTAINED_METERS:
                state = "recorded_before"
                previously_recorded += run_length
            elif raw_state in {"shared", "unclear"}:
                state = "uncertain"
                unclear += run_length
            else:
                state = "new_this_outing"
                new_ground += run_length
            if run:
                coordinates = [_coordinate(run[0][1], run[0][2])]
                coordinates.extend(_coordinate(edge, end_distance) for _, edge, _, end_distance in run)
                segments.append({
                    "id": f"coverage:{len(segments)}",
                    "state": state,
                    "distance_meters": round(run_length, 1),
                    "coordinates": coordinates,
                })
            run_start = run_end

    return {
        "method_version": METHOD_VERSION,
        "status": "complete",
        "reliable": traveled >= MINIMUM_SUSTAINED_METERS,
        "current_distance_meters": round(traveled, 1),
        "new_ground_meters": round(new_ground, 1),
        "previously_recorded_meters": round(previously_recorded, 1),
        "unclear_meters": round(unclear, 1),
        "segments": segments,
        "guidance": "New ground is deduplicated against earlier owner routes and repeated stretches in this outing. Total traveled distance still counts laps and out-and-backs.",
    }


def _empty_result(status: str, guidance: str, length_a: float = 0.0, length_b: float = 0.0) -> dict[str, Any]:
    return {
        "method_version": METHOD_VERSION,
        "corridor_meters": CORRIDOR_METERS,
        "reliable": False,
        "status": status,
        "headline_percent": None,
        "route_a": {"length_meters": round(length_a, 1), "matched_meters": 0.0, "unclear_meters": 0.0, "percent": None},
        "route_b": {"length_meters": round(length_b, 1), "matched_meters": 0.0, "unclear_meters": 0.0, "percent": None},
        "segments": [],
        "guidance": guidance,
    }


def build_route_overlap(route_a_groups: Any, route_b_groups: Any) -> dict[str, Any]:
    """Compare exact recorded line lengths while preserving gaps and direction labels."""
    clean_a = _clean_groups(route_a_groups)
    clean_b = _clean_groups(route_b_groups)
    points = [point for groups in (clean_a, clean_b) for group in groups for point in group]
    if not points:
        return _empty_result("missing_route", "Both hikes need usable recorded route geometry.")
    mean_lat = sum(point[0] for point in points) / len(points)
    mean_lng = sum(point[1] for point in points) / len(points)
    latitude_span = max(point[0] for point in points) - min(point[0] for point in points)
    longitude_span = max(point[1] for point in points) - min(point[1] for point in points)
    if abs(mean_lat) >= 85 or latitude_span > 1.0 or longitude_span > 1.0:
        return _empty_result("unsupported_extent", "These routes span too large an area for a reliable local comparison.")

    projected_a = _project(clean_a, origin_lat=mean_lat, origin_lng=mean_lng)
    projected_b = _project(clean_b, origin_lat=mean_lat, origin_lng=mean_lng)
    edges_a = _edges(projected_a)
    edges_b = _edges(projected_b)
    length_a = sum(edge.length for edge in edges_a)
    length_b = sum(edge.length for edge in edges_b)
    if not edges_a or not edges_b:
        return _empty_result("missing_route", "Both hikes need usable recorded route geometry.", length_a, length_b)
    if length_a < MINIMUM_SUSTAINED_METERS or length_b < MINIMUM_SUSTAINED_METERS:
        return _empty_result(
            "insufficient_route",
            "Both hikes need at least 30 meters of usable route before a score is shown.",
            length_a,
            length_b,
        )

    result_a = _compare_direction(projected_a, edges_b, route="a")
    result_b = _compare_direction(projected_b, edges_a, route="b")
    matched_a = float(result_a["shared_meters"])
    matched_b = float(result_b["shared_meters"])
    headline = (matched_a + matched_b) / (length_a + length_b) * 100.0
    return {
        "method_version": METHOD_VERSION,
        "corridor_meters": CORRIDOR_METERS,
        "reliable": True,
        "status": "complete",
        "headline_percent": round(headline, 1),
        "route_a": {
            "length_meters": round(length_a, 1),
            "matched_meters": round(matched_a, 1),
            "unclear_meters": round(float(result_a["unclear_meters"]), 1),
            "percent": round(matched_a / length_a * 100.0, 1),
        },
        "route_b": {
            "length_meters": round(length_b, 1),
            "matched_meters": round(matched_b, 1),
            "unclear_meters": round(float(result_b["unclear_meters"]), 1),
            "percent": round(matched_b / length_b * 100.0, 1),
        },
        "segments": result_a["segments"] + result_b["segments"],
        "guidance": (
            "Scores compare recorded distance in each direction. Dotted or unclear distance is excluded; "
            "species and weather comparisons remain available."
        ),
    }
