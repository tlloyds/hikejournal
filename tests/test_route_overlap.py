from __future__ import annotations

from hike_journal.domain.route_overlap import build_personal_coverage, build_route_overlap


def route(*points: tuple[float, float]) -> list[list[dict[str, float]]]:
    """Build equatorial points from meter coordinates (x, y)."""
    return [[{"lat": y / 111_195.0, "lng": x / 111_195.0} for x, y in points]]


def test_identical_and_reversed_routes_are_full_symmetric_matches():
    a = route((0, 0), (200, 0))
    b = route((200, 0), (0, 0))
    result = build_route_overlap(a, b)
    assert result["reliable"] is True
    assert result["headline_percent"] == 100.0
    assert result["route_a"]["percent"] == 100.0
    assert result["route_b"]["percent"] == 100.0
    assert {segment["state"] for segment in result["segments"]} == {"shared"}


def test_sustained_match_spans_many_short_recorded_gps_edges():
    dense = [(float(x), 0.0) for x in range(0, 301, 5)]
    result = build_route_overlap(route(*dense), route(*dense))
    assert result["headline_percent"] == 100.0
    assert result["route_a"]["matched_meters"] == 300.0


def test_partial_containment_uses_each_routes_own_denominator():
    result = build_route_overlap(route((0, 0), (200, 0)), route((50, 0), (150, 0)))
    assert result["route_a"]["percent"] == 50.0
    assert result["route_b"]["percent"] == 100.0
    assert 65 <= result["headline_percent"] <= 68


def test_perpendicular_crossing_does_not_earn_overlap():
    result = build_route_overlap(route((-100, 0), (100, 0)), route((0, -100), (0, 100)))
    assert result["headline_percent"] == 0.0
    assert all(segment["state"] == "only" for segment in result["segments"])


def test_uncertain_parallel_tracks_are_not_presented_as_a_match():
    result = build_route_overlap(route((0, 0), (150, 0)), route((0, 15), (150, 15)))
    assert result["headline_percent"] == 0.0
    assert result["route_a"]["unclear_meters"] > 100
    assert any(segment["state"] == "unclear" for segment in result["segments"])


def test_invalid_points_break_a_route_instead_of_drawing_across_the_gap():
    a = [[
        {"lat": 0, "lng": 0},
        {"lat": 0, "lng": 0.0007},
        {"lat": float("nan"), "lng": 0.0008},
        {"lat": 0, "lng": 0.02},
        {"lat": 0, "lng": 0.0207},
    ]]
    result = build_route_overlap(a, route((0, 0), (80, 0)))
    assert result["route_a"]["length_meters"] < 200
    assert result["status"] == "complete"


def test_missing_short_and_unsupported_routes_withhold_a_score():
    assert build_route_overlap([], route((0, 0), (200, 0)))["status"] == "missing_route"
    assert build_route_overlap(route((0, 0), (20, 0)), route((0, 0), (20, 0)))["status"] == "insufficient_route"
    assert build_route_overlap(route((0, 0), (200, 0)), route((0, 0), (200, 200_000)))["status"] == "unsupported_extent"


def test_disjoint_tracks_have_zero_overlap_and_valid_bounds():
    result = build_route_overlap(route((0, 0), (100, 0)), route((0, 100), (100, 100)))
    assert result["headline_percent"] == 0.0
    assert 0 <= result["route_a"]["percent"] <= 100
    assert 0 <= result["route_b"]["percent"] <= 100


def test_personal_coverage_counts_union_once_but_keeps_traveled_distance():
    mile = 1609.344
    first = route((0, 0), (3 * mile, 0))
    second = route((0, 0), (3 * mile, 0), (5 * mile, 0))
    new_ground = build_personal_coverage([first], second)
    assert new_ground["current_distance_meters"] == round(5 * mile, 1)
    assert new_ground["previously_recorded_meters"] == round(3 * mile, 1)
    assert new_ground["new_ground_meters"] == round(2 * mile, 1)
    assert round(3 + new_ground["new_ground_meters"] / mile) == 5


def test_personal_coverage_deduplicates_out_and_back_inside_the_same_hike():
    mile = 1609.344
    result = build_personal_coverage([], route((0, 0), (3 * mile, 0), (0, 0)))
    assert result["current_distance_meters"] == round(6 * mile, 1)
    assert result["new_ground_meters"] == round(3 * mile, 1)
    assert result["previously_recorded_meters"] == round(3 * mile, 1)
