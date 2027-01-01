from datetime import UTC, date, datetime, timedelta
from types import SimpleNamespace

import pytest

import mobile_api
from hike_journal.domain.longitudinal import build_field_briefing
from hike_journal.services.discovery import InatDiscoveryClient, SpeciesDiscoveryService
from hike_journal.services.inat import InatRateLimitError
from hike_journal.services.personal_discovery import discovery_history
from hike_journal.ui.views.species_log import _build_discovery_species_row_html

NOW = datetime(2026, 9, 1, tzinfo=UTC)
AREA = {"id": "trail", "name": "Lake Trail", "lat": 28.0, "lng": -81.0}
LOCAL = {"lat": 28.02, "lng": -81.0, "taken_at": "2025-07-02"}
OPTIONS = {"area": AREA, "target_date": date(2026, 7, 9), "radius_km": 5, "iconic_taxon": "Birds"}


def record(taxon_id, photo_id="one", **kwargs):
    return {
        "taxon_id": taxon_id,
        "rank": "species",
        "photo_id": photo_id,
        "status": "confirmed",
        "common_name": f"Bird {taxon_id}",
        "iconic_taxon_name": "Aves",
        **kwargs,
    }


class Repository:
    snapshot = None

    def get_species_discovery_snapshot(self, key):
        return self.snapshot

    def upsert_species_discovery_snapshot(self, payload):
        self.snapshot = payload


class Community:
    def __init__(self, count=1):
        self.count = count
        self.calls = 0

    def fetch_species_counts(self, **kwargs):
        self.calls += 1
        return {
            "results": [
                {
                    "count": 200 - key,
                    "taxon": {
                        "id": key,
                        "rank": "species",
                        "preferred_common_name": f"Public {key}",
                        "iconic_taxon_name": "Aves",
                        "name": "Example species",
                        "default_photo": {"url": "public.jpg", "attribution": "Observer"},
                    },
                }
                for key in range(1, self.count + 1)
            ]
        }


def test_shared_species_keeps_public_reports_and_only_local_days_and_photo():
    repo = Repository()
    client = Community()
    service = SpeciesDiscoveryService(repo, inat_client=client, now=NOW)
    observations = [
        record(1),
        record(11, "two", species_taxon_id=1, rank="subspecies"),
        record(1, "three"),
        record(1, "far"),
        record(2, "two"),
    ]
    photos = {
        "one": {**LOCAL, "public_url": "old.jpg"},
        "two": {**LOCAL, "public_url": "local.jpg", "taken_at": "2026-08-03"},
        "three": {**LOCAL, "taken_at": "2025-07-02T15:00:00Z"},
        "far": {**LOCAL, "public_url": "elsewhere.jpg", "lat": 30, "taken_at": "2026-08-05"},
    }
    result = service.nearby(**OPTIONS, observations=observations, photos_by_id=photos)
    shared, private = result["taxa"]
    assert result["progress"] == {"total_count": 2, "collected_count": 2, "remaining_count": 0}
    assert shared["taxon_id"] == 1 and shared["observation_count"] == 199
    assert shared["personal_days"] == 2 and shared["personal_last_seen"] == "2026-08-03"
    assert shared["common_name"] == "Public 1" and shared["frequency_band"] == "Often reported"
    assert shared["collection_photo_url"] == "local.jpg"
    assert shared["reference_photo"]["attribution"] == "Observer"
    assert "on 2 days" in shared["match_reason"] and "199 research-grade" in shared["match_reason"]
    assert private["taxon_id"] == 2 and private["observation_count"] == 0
    assert "iNaturalist" not in private["match_reason"]
    assert "research-grade" not in _build_discovery_species_row_html(private, show_focus=False)
    assert "on 1 day" in _build_discovery_species_row_html(private, show_focus=False)
    # The exact same shared cache object serves the next account.
    assert len(repo.snapshot["taxa"]) == 1 and "personal_days" not in repo.snapshot["taxa"][0]
    assert "local.jpg" not in str(repo.snapshot)
    second = service.nearby(**OPTIONS, observations=[], photos_by_id={})
    assert client.calls == 1 and second["source"]["from_cache"]
    assert len(second["taxa"]) == 1 and not second["taxa"][0]["collected"]
    assert "local.jpg" not in str(second) and "Bird 2" not in str(second)


def test_filters_use_true_dates_radius_or_tag_and_wrap_at_new_year():
    photos = {
        "gps": {**LOCAL, "taken_at": "2025-12-30"},
        "tag": {"hike_id": "h"},
        "far": {**LOCAL, "lat": 28.06, "taken_at": "2025-12-30"},
        "unknown": {"taken_at": "2026-01-01"},
        "undated": {"lat": 28, "lng": -81, "created_at": "2026-01-25"},
    }
    rows = [
        record(1, "gps"),
        record(2, "tag", hike_id="h", iconic_taxon_name="Plantae"),
        record(3, "far", hike_id="h"),
        record(4, "unknown"),
        record(5, "gps", observed_on="2025-03-10"),
        record(6, "gps", status="pending"),
        record(7, "gps", rank="genus"),
        record(8, "gps", iconic_taxon_name="Fungi"),
        record(9, "gps", observed_on="2010-01-01"),
        record(10, "gps", observed_on="2027-01-01"),
        record(11, "undated", identified_at="2026-01-25"),
        record(12, "missing", hike_id="h"),
    ]
    hikes = {"h": {"hike_date": "2026-02-28", "location_tags": [{"id": "trail"}]}}
    history = discovery_history(rows, photos, hikes)
    service = SpeciesDiscoveryService(Repository(), inat_client=Community(0), now=NOW)
    options = {
        "target_date": date(2026, 1, 5),
        "iconic_taxon": "Birds,Plants",
        "observations": history,
        "photos_by_id": photos,
    }
    result = service.nearby(**options, area=AREA, radius_km=5)
    assert result["period"]["months"] == [12, 1, 2]
    assert [item["taxon_id"] for item in result["taxa"]] == [2, 1]
    assert result["source"]["provider"] == "HikeJournal"
    current = service.nearby(**options, area={**AREA, "id": ""}, radius_km=10)
    assert {item["taxon_id"] for item in current["taxa"]} == {1, 3}


@pytest.mark.parametrize("limit", [50, 100])
def test_full_lists_leave_room_for_repeat_sightings_and_new_species(limit):
    service = SpeciesDiscoveryService(Repository(), inat_client=Community(limit), now=NOW)
    rows = [record(key) for key in range(101, 220)] + [record(200, "second")]
    photos = {"one": LOCAL, "second": {**LOCAL, "taken_at": "2024-06-02"}}
    result = service.nearby(**OPTIONS, observations=rows, photos_by_id=photos, limit=limit)
    ids = [item["taxon_id"] for item in result["taxa"]]
    assert len(set(ids)) == limit == result["progress"]["total_count"]
    assert ids[:2] == [1, 200]
    assert [item["nearby_rank"] for item in result["taxa"]] == list(range(1, limit + 1))
    briefing = build_field_briefing(
        target_date=OPTIONS["target_date"],
        nearby_taxa=result["taxa"],
        observations=rows,
        limit=3,
    )
    picks = [item for section in briefing["sections"] for item in section["items"]]
    assert len(picks) == 3 and any(not item["collected"] for item in picks)
    assert any(item["taxon_id"] == 200 and item["personal_days"] == 2 for item in picks)


def test_unavailable_inaturalist_uses_personal_records_without_faking_a_snapshot():
    class Unavailable:
        def fetch_species_counts(self, **kwargs):
            raise InatRateLimitError("slow down")

    repo = Repository()
    service = SpeciesDiscoveryService(repo, inat_client=Unavailable(), now=NOW)
    result = service.nearby(**OPTIONS, observations=[record(2)], photos_by_id={"one": LOCAL})
    assert result["source"]["provider"] == "HikeJournal"
    assert "unavailable" in result["data_density"]["message"]
    assert repo.snapshot is None
    with pytest.raises(InatRateLimitError):
        service.nearby(**OPTIONS, observations=[], photos_by_id={})
    repo.snapshot = {
        "taxa": [{"taxon_id": 1, "observation_count": 37}],
        "expires_at": (NOW - timedelta(days=1)).isoformat(),
    }
    recovered = service.nearby(**OPTIONS, observations=[record(2)], photos_by_id={"one": LOCAL})
    assert recovered["source"]["from_cache"] and len(recovered["taxa"]) == 2


def test_frozen_quest_refreshes_local_evidence_without_adding_or_removing_targets():
    service = SpeciesDiscoveryService(Repository(), inat_client=Community(1), now=NOW)
    photos = {"one": {**LOCAL, "public_url": "private.jpg"}}
    nearby = service.nearby(**OPTIONS, observations=[record(2)], photos_by_id=photos)
    # Only public reference photos are stored in species_quest_taxa.
    frozen = [
        {key: row[key] for key in ("taxon_id", "nearby_rank", "frequency_band", "observation_count")}
        for row in nearby["taxa"]
    ]
    frozen[1]["focus_order"] = 1
    quest = {
        "id": "quest",
        "location_id": "trail",
        "lat": AREA["lat"],
        "lng": AREA["lng"],
        "months": [6, 7, 8],
        "target_count": 2,
        "taxa": frozen,
        "iconic_taxon": "Aves",
    }
    saved = service.quest_payload(quest, observations=[record(1), record(2), record(3)], photos_by_id=photos)
    assert saved["focus_taxa"][0]["personal_days"] == 1
    assert saved["focus_taxa"][0]["collection_photo_url"] == "private.jpg"
    assert saved["focus_progress"]["collected_count"] == 1
    assert saved["progress"]["total_count"] == 2 == len(saved["taxa"])
    corrected = service.quest_payload(quest, observations=[], photos_by_id={})
    target = corrected["focus_taxa"][0]
    assert target["taxon_id"] == 2 and not target["collected"] and target["personal_days"] == 0
    assert "journal" in target["match_reason"] and "iNaturalist" not in target["match_reason"]
    assert "private.jpg" not in str(corrected)


def test_briefing_uses_only_the_request_owners_records_on_a_shared_cache_hit(monkeypatch):
    class Accounts(Repository):
        def list_hikes(self):
            return [
                {"id": owner, "owner_subject": owner, "hike_date": "2025-07-26"} for owner in ("alice", "bob")
            ]

        def list_hike_location_tags(self):
            return [{"location_id": AREA["id"], "hike_id": owner} for owner in ("alice", "bob")]

        def list_hike_locations_by_ids(self, ids):
            return [AREA]

        def list_lightweight_observations(self, *, status):
            assert status == "confirmed"
            return [record(2, "alice", hike_id="alice"), record(3, "bob", hike_id="bob")]

        def list_photo_records_for_ids(self, ids):
            return [{"hike_id": owner, "id": owner, "public_url": f"{owner}.jpg"} for owner in ids]

        def list_species_quests(self, **kwargs):
            return []

    repository = Accounts()
    client = Community()
    wiki_lookups = []
    context = {"mode": "google", "auth_configured": True}
    monkeypatch.setattr(mobile_api, "_user_context", lambda: context)
    monkeypatch.setattr(mobile_api, "get_services", lambda: SimpleNamespace(repository=repository))
    monkeypatch.setattr(mobile_api, "_require_discovery_enabled", lambda: None)
    monkeypatch.setattr(mobile_api, "_resolve_visible_discovery_area", lambda svc, key: AREA)
    monkeypatch.setattr(mobile_api, "_species_data_cache", {})
    monkeypatch.setattr(mobile_api, "_visible_hikes_cache", {})
    monkeypatch.setattr(mobile_api, "current_entitlement_user_id", lambda svc: context["subject"])
    monkeypatch.setattr(mobile_api, "_briefing_research_questions", lambda *args, **kwargs: [])
    monkeypatch.setattr(
        mobile_api,
        "enrich_missing_wikipedia_summaries",
        lambda items: wiki_lookups.extend(item["taxon_id"] for item in items) or items,
    )
    monkeypatch.setattr(InatDiscoveryClient, "fetch_species_counts", client.fetch_species_counts)
    for owner, expected in (("alice", 2), ("bob", 3)):
        context["subject"] = owner
        briefing = mobile_api.get_field_briefing(
            location_id=AREA["id"],
            target_date=OPTIONS["target_date"],
            radius_km=5,
            iconic_taxon="Aves",
            limit=2,
        )
        picks = {item["taxon_id"]: item for section in briefing["sections"] for item in section["items"]}
        assert set(picks) == {1, expected}
        assert picks[expected]["reference_photo"]["url"] == f"{owner}.jpg"
        assert picks[expected]["personal_days"] == 1
        assert "iNaturalist" not in " ".join(picks[expected]["reasons"])
        assert briefing["source"]["from_cache"] == (owner == "bob")
    assert client.calls == 1 and wiki_lookups == [1, 1]
