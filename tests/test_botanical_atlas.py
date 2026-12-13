from types import SimpleNamespace

import mobile_api
from hike_journal.domain.botanical_atlas import BOTANICAL_ATLAS_VERSION, build_botanical_atlas
from mobile_api import _attach_botanical_atlas_photo_details


def obs(obs_id, photo_id, taxon, hike_id, **extra):
    return {
        "id": obs_id,
        "photo_id": photo_id,
        "taxon_id": taxon,
        "species_taxon_id": taxon,
        "common_name": f"Plant {taxon}",
        "scientific_name": f"Species {taxon}",
        "iconic_taxon_name": "Plantae",
        "status": "confirmed",
        "hike_id": hike_id,
        "observed_on": "2026-04-01",
        "phenophases": [],
        **extra,
    }


def test_grid_ids_are_stable_and_nearby_taxa_cooccur_only_within_same_outing():
    observations = [
        obs("a1", "photo-a1", 10, "hike-a"),
        obs("b1", "photo-b1", 20, "hike-a"),
        obs("a2", "photo-a2", 10, "hike-b", observed_on="2026-05-01", phenophases=[{"code": "flowering"}]),
        obs("b2", "photo-b2", 20, "hike-b", observed_on="2026-05-01"),
    ]
    photos = {
        photo_id: {"lat": 0.00045, "lng": 0.00045, "taken_at": "2026-04-01T10:00:00Z"}
        for photo_id in ("photo-a1", "photo-b1", "photo-a2", "photo-b2")
    }
    result = build_botanical_atlas(
        observations=observations,
        photos_by_id=photos,
        hikes_by_id={"hike-a": {"location_id": "place-1", "location_name": "Boardwalk"}, "hike-b": {"location_id": "place-1", "location_name": "Boardwalk"}},
    )
    assert len(result["cells"]) == 1
    cell = result["cells"][0]
    assert cell["cell_id"].startswith(BOTANICAL_ATLAS_VERSION)
    assert cell["species_count"] == 2
    assert cell["visit_count"] == 2
    assert cell["cooccurrences"] == [{"species_keys": ["taxon:10", "taxon:20"], "joint_visit_count": 2}]
    assert cell["species"][0]["visit_count"] == 2
    assert 5 in next(item for item in cell["species"] if item["taxon_id"] == 10)["months"]


def test_fixed_grid_keeps_distinct_nearby_sections_and_default_accuracy_is_explicit():
    result = build_botanical_atlas(
        observations=[obs("a", "photo-a", 10, "hike-a"), obs("b", "photo-b", 10, "hike-a")],
        photos_by_id={
            "photo-a": {"lat": 0.00045, "lng": 0.00045},
            "photo-b": {"lat": 0.00045, "lng": 0.0018, "accuracy_meters": 150},
        },
        hikes_by_id={"hike-a": {}},
    )
    assert len(result["cells"]) == 2
    assert result["uncertain_photo_observations"] == 1
    assert result["cells"][0]["location_uncertainty_policy_meters"] == 20
    uncertain = next(item for cell in result["cells"] for item in cell["species"] if item["uncertain_photo_ids"])
    assert uncertain["uncertain_photo_ids"] == ["photo-b"]


def test_everyday_records_keep_place_totals_without_fabricating_visits_or_routes():
    result = build_botanical_atlas(
        observations=[obs("everyday", "photo-e", 10, None)],
        photos_by_id={"photo-e": {"lat": 0.00045, "lng": 0.00045, "location_id": "place-e", "location_name": "Home garden"}},
        hikes_by_id={},
    )
    cell = result["cells"][0]
    assert cell["visit_count"] == 0
    assert cell["everyday_count"] == 1
    assert cell["route_meters"] == 0
    assert result["places_without_coordinates"][0]["name"] == "Home garden"


def test_unlocated_evidence_and_filters_do_not_assign_a_place_centroid():
    result = build_botanical_atlas(
        observations=[obs("unlocated", "photo-u", 10, "hike-a"), obs("wrong-place", "photo-p", 11, "hike-b")],
        photos_by_id={"photo-u": {}, "photo-p": {"lat": 0.1, "lng": 0.1}},
        hikes_by_id={
            "hike-a": {"location_id": "place-1", "location_name": "Wetland"},
            "hike-b": {"location_id": "place-2", "location_name": "Pine Flat"},
        },
        place_id="place-1",
    )
    assert result["unlocated_photo_observations"] == 1
    assert result["unlocated_evidence"][0]["place_name"] == "Wetland"
    assert result["cells"] == []
    assert "lat" not in result["unlocated_evidence"][0]


def test_atlas_drilldown_adds_owner_photo_summaries_without_coordinates():
    result = {
        "cells": [{"species": [{"photo_ids": ["photo-1"], "uncertain_photo_ids": ["photo-1"]}]}],
        "unlocated_evidence": [{"photo_id": "photo-2"}],
    }
    photos = {
        "photo-1": {"id": "photo-1", "thumbnail_url": "https://example.test/thumb.jpg", "lat": 28.1, "lng": -82.2, "caption": "Flower", "hike_id": "hike-1"},
        "photo-2": {"id": "photo-2", "public_url": "https://example.test/photo.jpg", "lat": 28.2, "lng": -82.1},
    }

    _attach_botanical_atlas_photo_details(result, photos)

    assert result["cells"][0]["species"][0]["photos"][0]["url"] == "https://example.test/thumb.jpg"
    assert result["unlocated_evidence"][0]["photo"]["id"] == "photo-2"
    assert "lat" not in result["cells"][0]["species"][0]["photos"][0]
    assert "lng" not in result["unlocated_evidence"][0]["photo"]


def test_regional_ecology_filter_keeps_exact_source_and_does_not_guess_unknowns():
    observations = [
        obs(
            "native", "photo-native", 10, "hike-a",
            ecology_label="native", ecology_region_code="US-FL",
            ecology_place_name="Florida", ecology_source="iNaturalist",
            ecology_source_url="https://www.inaturalist.org/taxa/10",
        ),
        obs("unknown", "photo-unknown", 20, "hike-a"),
    ]
    kwargs = {
        "observations": observations,
        "photos_by_id": {
            "photo-native": {"lat": 0.00045, "lng": 0.00045},
            "photo-unknown": {"lat": 0.00045, "lng": 0.00045},
        },
        "hikes_by_id": {"hike-a": {"location_id": "place-1", "location_name": "Marsh"}},
    }

    native = build_botanical_atlas(**kwargs, ecology_status="native")
    assert native["filters"]["ecology_status"] == "native"
    assert native["cells"][0]["species"][0]["ecology_region_code"] == "US-FL"
    assert native["cells"][0]["species"][0]["ecology_source_url"].endswith("/10")
    assert native["cells"][0]["species_count"] == 1

    unknown = build_botanical_atlas(**kwargs, ecology_status="unknown")
    assert unknown["cells"][0]["species"][0]["ecology_label"] == "unknown"
    assert unknown["cells"][0]["species"][0]["ecology_source_url"] == ""


def test_mobile_atlas_endpoint_passes_ecology_filter_and_keeps_source_summary(monkeypatch):
    route_ids = []
    repository = SimpleNamespace(
        list_mobile_map_route_imports=lambda ids: route_ids.extend(ids) or [],
    )
    monkeypatch.setattr(mobile_api, "get_services", lambda: SimpleNamespace(repository=repository))
    monkeypatch.setattr(mobile_api, "current_entitlement_user_id", lambda _svc: "owner-1")
    monkeypatch.setattr(
        mobile_api,
        "_visible_species_data",
        lambda _svc: (
            [
                obs("native-new", "photo-new", 10, "hike-new", ecology_label="native", ecology_region_code="US-FL", ecology_place_name="Florida", ecology_source="iNaturalist", ecology_source_url="https://www.inaturalist.org/taxa/10"),
                obs("native-old", "photo-old", 10, "hike-old", ecology_label="native", ecology_region_code="US-FL", ecology_place_name="Florida", ecology_source="iNaturalist", ecology_source_url="https://www.inaturalist.org/taxa/10"),
            ],
            {
                "photo-new": {"lat": 0.00045, "lng": 0.00045},
                "photo-old": {"lat": 0.00045, "lng": 0.00045},
            },
            {
                "hike-new": {"location_id": "place-1", "location_name": "Marsh", "hike_date": "2026-04-01"},
                "hike-old": {"location_id": "place-1", "location_name": "Marsh", "hike_date": "2024-04-01"},
            },
        ),
    )

    result = mobile_api.get_botanical_atlas(
        year=None,
        month=None,
        taxon_id=None,
        phenophase=None,
        ecology_status="native",
        place_id="place-1",
        offset=0,
        limit=100,
        evidence_limit=12,
    )

    assert result["filters"]["ecology_status"] == "native"
    species = result["cells"][0]["species"][0]
    assert species["ecology_source"] == "iNaturalist"
    assert species["ecology_source_url"] == "https://www.inaturalist.org/taxa/10"
    assert route_ids == ["hike-new", "hike-old"]
