from hike_journal.domain.medals import infer_first_unlocks


def test_first_hike_and_long_hike_use_recorded_journal_event_time():
    result = infer_first_unlocks(
        [{
            "id": "hike-1",
            "hike_date": "2026-03-01",
            "created_at": "2026-03-02T10:15:00Z",
            "distance_miles": 12,
        }],
        [],
    )
    assert result["hikes_1"]["unlocked_at"] == "2026-03-02T10:15:00+00:00"
    assert result["hikes_1"]["precision"] == "recorded"
    assert result["long_hike_10"]["hike_id"] == "hike-1"


def test_distance_threshold_uses_cumulative_recorded_miles_and_stable_order():
    result = infer_first_unlocks(
        [
            {"id": "a", "hike_date": "2026-01-01", "distance_miles": 15},
            {"id": "b", "hike_date": "2026-01-08", "distance_miles": 10},
        ],
        [],
    )
    assert result["miles_25"]["unlocked_at"].startswith("2026-01-08")
    assert result["miles_25"]["precision"] == "estimated"
    assert result["miles_25"]["hike_id"] == "b"


def test_species_medals_use_identification_history_not_occurrence_date():
    observations = [{
        "id": "observation-1",
        "status": "confirmed",
        "taxon_id": 991,
        "species_taxon_id": 991,
        "common_name": "Marsh orchid",
        "scientific_name": "Orchis marshii",
        "iconic_taxon_name": "Plantae",
        "observed_on": "2026-01-01",
        "identification_history": [{
            "id": "event-1",
            "taxon_id": 991,
            "species_taxon_id": 991,
            "common_name": "Marsh orchid",
            "scientific_name": "Orchis marshii",
            "became_current": True,
            "created_at": "2026-03-04T08:00:00Z",
        }],
    }]
    result = infer_first_unlocks([], observations)
    assert result["species_1"]["unlocked_at"] == "2026-03-04T08:00:00+00:00"
    assert result["species_1"]["evidence_type"] == "identification"


def test_eligible_medal_without_a_supported_crossing_date_stays_unknown():
    result = infer_first_unlocks(
        [],
        [{"id": "observation-1", "status": "confirmed", "taxon_id": 12, "common_name": "Fern"}],
    )
    assert result["species_1"]["unlocked_at"] is None
    assert result["species_1"]["precision"] == "unknown"
