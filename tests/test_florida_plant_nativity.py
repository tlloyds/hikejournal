from __future__ import annotations

import pytest

from hike_journal.services.ecology import build_ecology_snapshot
from hike_journal.services.florida_plant_nativity import florida_plant_snapshot
from hike_journal.services.inat import InatClient, extract_taxon_enrichment
from mobile_api import _build_species_payloads, _observation_ecology_payload


def plant(name, rank="species", **changes):
    return {"scientific_name": name, "rank": rank, "iconic_taxon_name": "Plantae", **changes}


def flora(name, rank="species", **kwargs):
    return florida_plant_snapshot(plant(name, rank), region_code="US-FL", place_id=21, **kwargs)


@pytest.mark.parametrize(("name", "expected", "reference"), [
    ("Macroptilium lathyroides", "non_native", 1541),
    ("Bidens alba", "non_native", 3604),
    ("Hyptis verticillata", "non_native", 494),
    ("Sida rhombifolia", "native", 2741),
    ("Hydrocotyle bonariensis", "non_native", 557),
])
def test_resolves_exact_or_reviewed_synonym(name, expected, reference):
    result = flora(name)
    assert result["label"] == expected
    assert result["source_url"].endswith(f"/plant/species/{reference}")


def test_dayflower_uses_more_recent_sources_for_species_and_climbing_variety():
    assert flora("Commelina diffusa")["label"] == "non_native"
    assert flora("Commelina diffusa var. diffusa", "variety")["label"] == "non_native"
    assert flora("Commelina diffusa gigas", "variety")["label"] == "non_native"
    assert flora("Commelina diffusa imaginary", "variety") is None
    assert flora("Commelina", "genus") is None


def test_reference_does_not_masquerade_as_another_region_or_taxon():
    name = "Macroptilium lathyroides"
    assert florida_plant_snapshot(plant(name), region_code="US-GA", place_id=21) is None
    assert florida_plant_snapshot(plant(name), region_code="US-FL", place_id=1) is None
    assert florida_plant_snapshot(plant(name, iconic_taxon_name="Fungi"), region_code="US-FL", place_id=21) is None
    snap = build_ecology_snapshot(
        {"preferred_establishment_means": "native",
         "establishment_means": {"establishment_means": "native", "place": {"id": 1}}},
        region_code="US-FL", place_id=21,
    )
    assert snap["label"] == "unknown"


def test_pinned_reference_overrides_inat_without_calling_usda():
    remote = {
        "id": 160818, "name": "Commelina diffusa", "rank": "species", "iconic_taxon_name": "Plantae",
        "preferred_establishment_means": "native",
        "establishment_means": {"establishment_means": "native", "place": {"id": 21}},
    }
    result = extract_taxon_enrichment(remote, ecology_region_code="US-FL", ecology_place_id=21)

    class UnexpectedLookup:
        def fetch_status(self, **kwargs):
            pytest.fail("A resolved Florida flora record must never use the USDA fallback")

    client = InatClient(access_token="", base_url="https://example.test", plant_status_client=UnexpectedLookup())
    assert client._with_plant_ecology_fallback(result)["ecology"]["label"] == "non_native"

    remote["id"], remote["name"] = 165060, "Macroptilium lathyroides"
    result = extract_taxon_enrichment(remote, ecology_region_code="US-FL", ecology_place_id=21)
    assert result["ecology"]["label"] == "non_native"
    assert result["preferred_establishment_means"] == "native"  # raw provenance intact


def test_existing_snapshots_corrected_in_field_guide_without_rewriting_taxon():
    old = {"ecology_label": "native", "ecology_region_code": "US-FL", "ecology_source": "inaturalist"}
    bean = plant("Macroptilium lathyroides", taxon_id=165060, species_taxon_id=165060, **old)
    dayflower = plant("Commelina diffusa", taxon_id=160818, species_taxon_id=160818, **old)
    assert _observation_ecology_payload(bean)["label"] == "non_native"
    assert _observation_ecology_payload(dayflower)["label"] == "non_native"
    assert _observation_ecology_payload({**bean, "ecology_region_code": "US-TX"})["label"] == "native"
    gigas = plant("Commelina diffusa var. gigas", "variety", taxon_id=756223, species_taxon_id=160818)
    guide = {item["key"]: item for item in _build_species_payloads([bean, gigas, dayflower], {}, {})}
    assert guide["taxon:165060"]["ecology"]["label"] == "non_native"
    assert guide["taxon:160818"]["ecology"]["label"] == "non_native"
    assert bean["ecology_label"] == dayflower["ecology_label"] == "native"


def test_separate_invasive_evidence_is_preserved_not_invented():
    entry = "Macroptilium lathyroides"
    assert flora(entry, previous={"region_code": "US-FL", "label": "invasive"})["label"] == "invasive"
    assert flora(entry, previous={"region_code": "US-GA", "label": "invasive"})["label"] == "non_native"


def test_ambiguous_florida_varieties_do_not_inherit_the_first_known_label():
    mixed = plant("Sophora tomentosa", taxon_id=3, species_taxon_id=3,
                  ecology_label="native", ecology_region_code="US-FL")
    confirmed = plant("Sophora tomentosa var. truncata", "variety", taxon_id=4, species_taxon_id=3)
    assert _observation_ecology_payload(mixed)["label"] == "unknown"
    guide = _build_species_payloads([confirmed, mixed], {}, {})
    assert guide[0]["ecology"]["label"] == "unknown"
