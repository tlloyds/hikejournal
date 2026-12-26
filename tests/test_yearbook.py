from datetime import date

from hike_journal.domain.yearbook import build_yearbook


def obs(photo_id, *, hike_id=None, observed_on=None, taxon=10, name="Fern", phases=None, status="confirmed"):
    return {
        "id": f"obs-{photo_id}",
        "photo_id": photo_id,
        "hike_id": hike_id,
        "observed_on": observed_on,
        "taxon_id": taxon,
        "species_taxon_id": taxon,
        "common_name": name,
        "scientific_name": f"Species {taxon}",
        "status": status,
        "phenophases": phases or [],
    }


def test_month_boundaries_and_current_period_label():
    result = build_yearbook(
        period_type="month",
        period_start=date(2026, 11, 12),
        hikes=[
            {"id": "nov", "hike_date": "2026-11-30", "distance_miles": 2},
            {"id": "dec", "hike_date": "2026-12-01", "distance_miles": 8},
        ],
        observations=[obs("a", hike_id="nov", observed_on="2026-11-30"), obs("b", hike_id="dec", observed_on="2026-12-01")],
        today=date(2026, 12, 13),
    )
    assert result["period"]["start"] == "2026-11-01"
    assert result["period"]["end_exclusive"] == "2026-12-01"
    assert result["summary"]["outing_count"] == 1
    assert result["summary"]["miles"] == 2
    assert result["period"]["is_complete"] is True


def test_leap_february_includes_february_29():
    result = build_yearbook(
        period_type="month", period_start=date(2024, 2, 4),
        hikes=[{"id": "leap", "hike_date": "2024-02-29", "distance_miles": 1}],
        observations=[], today=date(2026, 1, 1),
    )
    assert result["period"]["end_exclusive"] == "2024-03-01"
    assert result["summary"]["outing_count"] == 1


def test_timestamp_uses_report_zone_while_date_only_values_remain_dates():
    observations = [obs("utc", observed_on=None), obs("date", observed_on="2026-03-01", taxon=11)]
    photos = {
        "utc": {"taken_at": "2026-03-01T04:30:00Z"},
        "date": {},
    }
    result = build_yearbook(
        period_type="month", period_start=date(2026, 2, 1), hikes=[], observations=observations,
        photos_by_id=photos, time_zone="America/New_York", today=date(2026, 12, 13),
    )
    assert result["summary"]["species_count"] == 1
    assert result["photos"][0]["photo_id"] == "utc"
    assert result["photos"][0]["date"] == "2026-02-28"


def test_annual_distinct_count_is_not_monthly_sum_and_firsts_use_prior_history():
    hikes = [
        {"id": "past", "hike_date": "2025-02-01", "location_id": "p1", "location_name": "Bog"},
        {"id": "jan", "hike_date": "2026-01-01", "location_id": "p1", "location_name": "Bog"},
        {"id": "feb", "hike_date": "2026-02-01", "location_id": "p2", "location_name": "Pine Flat"},
    ]
    observations = [
        obs("old", hike_id="past", observed_on="2025-02-01"),
        obs("january", hike_id="jan", observed_on="2026-01-02"),
        obs("february", hike_id="feb", observed_on="2026-02-02"),
        obs("new", hike_id="feb", observed_on="2026-02-02", taxon=11, name="Orchid"),
    ]
    result = build_yearbook(
        period_type="year", period_start=date(2026, 1, 2), hikes=hikes,
        observations=observations, today=date(2026, 12, 13),
    )
    assert result["summary"]["species_count"] == 2
    assert sum(month["species_count"] for month in result["monthly_sequence"]) == 3
    assert {item["taxon_id"] for item in result["first_records"]} == {11}
    assert {item["taxon_id"] for item in result["first_at_place"]} == {10, 11}
    assert len(result["monthly_sequence"]) == 12


def test_undated_everday_records_stay_out_of_mileage_and_date_claims():
    result = build_yearbook(
        period_type="month", period_start=date(2026, 6, 1), hikes=[],
        observations=[obs("undated", hike_id=None, observed_on=None)],
        photos_by_id={"undated": {}}, today=date(2026, 12, 13),
    )
    assert result["summary"]["miles"] == 0
    assert result["summary"]["everyday_species_count"] == 0
    assert result["summary"]["undated_confirmed_count"] == 1
    assert not result["first_records"]


def test_species_groups_count_distinct_taxa_and_respect_hidden_photos():
    observations = [
        {**obs("plant-old", observed_on="2026-01-01", taxon=1), "iconic_taxon_name": "Plantae"},
        {**obs("plant-hidden", observed_on="2026-02-01", taxon=1), "iconic_taxon_name": "Plantae"},
        {**obs("bird", observed_on="2026-02-01", taxon=2), "iconic_taxon_name": "Aves"},
        {**obs("fungus", observed_on="2026-02-01", taxon=3), "iconic_taxon_name": "Fungi"},
        obs("unknown", observed_on="2026-02-01", taxon=4),
        {**obs("pending", observed_on="2026-02-01", taxon=5, status="pending"), "iconic_taxon_name": "Plantae"},
    ]
    result = build_yearbook(
        period_type="year", period_start=date(2026, 1, 1),
        hikes=[{"id": "a", "hike_date": "2026-01-01", "duration_seconds": 3600, "location_name": "Fern Park"},
               {"id": "b", "hike_date": "2026-02-01"}],
        observations=[{**item, "hike_id": "a"} if item["photo_id"] == "plant-old" else item for item in observations],
        hidden_photo_ids=["plant-hidden"],
        photos_by_id={item["photo_id"]: {"public_url": f"https://example.test/{item['photo_id']}"}
                      for item in observations},
        today=date(2026, 12, 13),
    )
    groups = {item["group"]: item for item in result["species_groups"]}
    assert {key: value["species_count"] for key, value in groups.items()} == {
        "plants": 1, "animals": 1, "fungi": 1, "other": 1,
    }
    assert groups["plants"]["photo"]["photo_id"] == "plant-old"
    assert groups["plants"]["photo"]["location_name"] == "Fern Park"
    assert next(photo for photo in result["photos"] if photo["photo_id"] == "plant-old")["location_name"] == "Fern Park"
    assert result["summary"]["timed_hike_count"] == 1
    assert result["summary"]["active_seconds"] == 3600


def test_species_group_prefers_named_selected_covers_then_recent_named_photos():
    observations = [
        {**obs("cover", hike_id="h", observed_on="2026-01-01"), "iconic_taxon_name": "Plantae"},
        {**obs("recent", observed_on="2026-03-01"), "iconic_taxon_name": "Plantae"},
        {**obs("unknown", observed_on="2026-04-01", name="Unknown species"),
         "scientific_name": "", "iconic_taxon_name": "Plantae"},
    ]
    def group_photo(hidden=()):
        result = build_yearbook(
            period_type="year", period_start=date(2026, 1, 1),
            hikes=[{"id": "h", "hike_date": "2026-01-01", "cover_photo_id": "cover"}],
            observations=observations, hidden_photo_ids=hidden,
            photos_by_id={item["photo_id"]: {"public_url": f"https://example.test/{item['photo_id']}"}
                          for item in observations}, today=date(2026, 12, 13),
        )
        return result["species_groups"][0]["photo"]["photo_id"]

    assert group_photo() == "cover"
    assert group_photo(("cover",)) == "recent"


def test_species_group_returns_ranked_unique_visible_alternatives():
    observations = [
        {**obs("cover", hike_id="h", observed_on="2026-01-01"), "iconic_taxon_name": "Fungi"},
        {**obs("recent", observed_on="2026-03-01"), "iconic_taxon_name": "Fungi"},
        {**obs("hidden", observed_on="2026-04-01"), "iconic_taxon_name": "Fungi"},
        {**obs("recent", observed_on="2026-03-01"), "iconic_taxon_name": "Fungi"},
    ]
    result = build_yearbook(
        period_type="year", period_start=date(2026, 1, 1),
        hikes=[{"id": "h", "hike_date": "2026-01-01", "cover_photo_id": "cover"}],
        observations=observations, hidden_photo_ids=["hidden"],
        photos_by_id={item["photo_id"]: {"public_url": f"https://example.test/{item['photo_id']}"}
                      for item in observations}, today=date(2026, 12, 13),
    )
    group = result["species_groups"][0]
    assert group["photo"]["photo_id"] == "cover"
    assert [photo["photo_id"] for photo in group["photos"]] == ["cover", "recent"]
