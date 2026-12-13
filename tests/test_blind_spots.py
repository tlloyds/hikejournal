from datetime import date

from hike_journal.domain.blind_spots import build_field_guide_blind_spots


def plant_records(photo_count=20, phases=None):
    return [
        {
            "id": f"obs-{index}",
            "photo_id": f"photo-{index}",
            "hike_id": "one-hike",
            "status": "confirmed",
            "taxon_id": 999,
            "species_taxon_id": 900,
            "common_name": "Bog orchid",
            "scientific_name": "Platanthera example",
            "iconic_taxon_name": "Plantae",
            "observed_on": "2026-05-01",
            "phenophases": phases or [],
        }
        for index in range(photo_count)
    ]


def test_many_photos_from_one_hike_remain_one_visit_and_unknown_stays_unknown():
    result = build_field_guide_blind_spots(plant_records())
    one_visit = next(item for item in result["suggestions"] if item["gap_type"] == "one_visit")
    unreviewed = next(item for item in result["suggestions"] if item["gap_type"] == "unreviewed_photos")
    assert one_visit["photo_count"] == 20
    assert one_visit["visit_count"] == 1
    assert "unknown" in result["guidance"].casefold()
    assert unreviewed["unreviewed_photo_count"] == 20


def test_checked_without_tags_is_distinct_from_unreviewed_and_does_not_claim_absence():
    records = plant_records(2)
    reviews = [
        {"photo_id": "photo-0", "checked": True, "view_tags": []},
        {"photo_id": "photo-1", "checked": False, "view_tags": []},
    ]
    result = build_field_guide_blind_spots(records, reviews)
    no_tags = next(item for item in result["suggestions"] if item["gap_type"] == "no_view_evidence_tagged")
    assert no_tags["checked_without_tags_count"] == 1
    assert no_tags["unreviewed_photo_count"] == 1
    assert "unknown evidence" in no_tags["reason"].casefold()


def test_flowering_gap_requires_multiple_outings_and_only_applies_to_plants():
    plants = plant_records(2)
    plants[1]["hike_id"] = "second-hike"
    result = build_field_guide_blind_spots(plants)
    assert any(item["gap_type"] == "flowering_not_tagged" for item in result["suggestions"])
    plants[1]["phenophases"] = [{"code": "flowering"}]
    assert not any(
        item["gap_type"] == "flowering_not_tagged"
        for item in build_field_guide_blind_spots(plants)["suggestions"]
    )

    animal = [dict(item, iconic_taxon_name="Aves", taxon_id=100, species_taxon_id=100) for item in plants]
    assert not any(
        item["gap_type"] == "flowering_not_tagged"
        for item in build_field_guide_blind_spots(animal)["suggestions"]
    )


def test_snooze_dismissal_and_not_applicable_apply_to_one_evidence_need():
    records = plant_records(1)
    subject = "taxon:900:one_visit"
    dismissed = build_field_guide_blind_spots(records, actions=[{"subject_key": subject, "action": "dismissed"}])
    assert all(item["gap_type"] != "one_visit" for item in dismissed["suggestions"])
    assert any(item["gap_type"] == "unreviewed_photos" for item in dismissed["suggestions"])
    snoozed = build_field_guide_blind_spots(
        records,
        actions=[{"subject_key": subject, "action": "snoozed", "snoozed_until": "2026-12-20"}],
        current_day=date(2026, 12, 13),
    )
    assert all(item["gap_type"] != "one_visit" for item in snoozed["suggestions"])
