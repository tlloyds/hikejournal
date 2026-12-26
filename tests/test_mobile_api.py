from __future__ import annotations

import asyncio
from datetime import UTC, date, datetime
import logging
from types import SimpleNamespace

import pytest
from botocore.exceptions import ClientError
from fastapi import BackgroundTasks, HTTPException
from fastapi.testclient import TestClient

import mobile_api
from hike_journal.models import PhotoMetadata, ProcessedImage, SpeciesCandidate
from hike_journal.services.inat import InatRequestError
from hike_journal.services.storage import StorageService
from mobile_api import (
    CoverPhotoInput,
    HikeInput,
    KnownSpeciesInput,
    ReviewCandidateInput,
    ReviewDecisionInput,
    ReviewQueueInput,
    SpeciesQuestInput,
    _build_species_payloads,
    _active_quest_focus_taxon_ids,
    _briefing_research_questions,
    _hike_payload,
    _photo_payload,
    _mobile_inat_client,
    _publish_item_payload,
    _advance_inat_update_job,
    get_inat_update_check,
    _parse_picker_taken_at,
    _standalone_hike_payload,
    _review_candidates,
    _species_key,
    _validate_picker_coordinate,
    app,
    assign_known_species_to_photo,
    create_hike,
    create_species_quest,
    delete_species_quest,
    get_nearby_species,
    get_nearby_species_sightings,
    get_species_quest_sightings,
    get_hike,
    get_hike_photos,
    get_hike_route,
    get_place_profile,
    list_discovery_areas,
    list_hikes,
    list_hike_locations,
    list_map_routes,
    list_sightings,
    get_mobile_map_summary,
    get_mobile_map_viewport,
    decide_species_review,
    derive_mobile_api_token,
    queue_photo_for_species_review,
    require_mobile_key,
    request_species_recommendation,
    request_species_batch_recommendation,
    start_species_batch_recommendation,
    get_species_batch_recommendation_status,
    PublishBatchInput,
    PublishBatchGroupInput,
    start_species_publish_batch,
    get_species_publish_batch_status,
    set_photo_species_review,
    update_hike_cover,
    ReviewBatchInput,
    ReviewBatchGroupInput,
)


def test_field_briefing_uses_only_focused_targets_from_active_quests():
    quests = [
        {
            "status": "active",
            "taxa": [
                {"taxon_id": 1, "focus_order": 1},
                {"taxon_id": 2, "focus_order": None},
            ],
        },
        {"status": "archived", "taxa": [{"taxon_id": 3, "focus_order": 1}]},
        {"status": "active", "taxa": [{"taxon_id": "4", "focus_order": 2}]},
    ]

    assert _active_quest_focus_taxon_ids(quests) == {1, 4}


def test_briefing_research_questions_are_place_scoped_and_hide_photo_coordinates(monkeypatch):
    owner_id = "00000000-0000-4000-8000-000000000001"
    questions = [
        {
            "id": "question-near",
            "question": "Look under the leaf",
            "status": "open",
            "tentative_name": "Orchid",
            "evidence": "Check the vein pattern",
            "revisit_on": "2026-12-15",
            "hike_id": "hike-at-place",
            "anchor_photo_id": "photo-1",
        },
        {
            "id": "question-far",
            "question": "Inspect another plant",
            "status": "open",
            "hike_id": "hike-elsewhere",
            "anchor_photo_id": "photo-2",
        },
    ]

    class Query:
        def select(self, *_args): return self
        def eq(self, *_args): return self
        def in_(self, *_args): return self
        def order(self, *_args, **_kwargs): return self
        def limit(self, *_args): return self
        def execute(self): return SimpleNamespace(data=questions)

    class Client:
        def table(self, _name): return Query()

    service = SimpleNamespace(
        client=Client(),
        repository=SimpleNamespace(decorate_media_row=lambda row: {
            **row,
            "public_url": "https://example.test/photo.jpg",
            "thumbnail_url": "https://example.test/thumb.jpg",
        }),
    )
    monkeypatch.setattr(
        mobile_api,
        "_second_look_photo_rows",
        lambda *_args: {
            "photo-1": {
                "id": "photo-1", "hike_id": "hike-at-place", "taken_at": "2026-12-01",
                "caption": "Old leaf", "lat": 28.1, "lng": -82.2,
            },
            "photo-2": {"id": "photo-2", "hike_id": "hike-elsewhere"},
        },
    )

    result = _briefing_research_questions(
        service,
        owner_id=owner_id,
        location_id="place-1",
        place_hike_ids={"hike-at-place"},
        area={"lat": 28.1, "lng": -82.2},
        target_date=date(2026, 12, 13),
        radius_km=10,
    )

    assert [item["id"] for item in result] == ["question-near"]
    assert result[0]["anchor_photo"]["thumbnail_url"] == "https://example.test/thumb.jpg"
    assert "lat" not in result[0]["anchor_photo"]
    assert "lng" not in result[0]["anchor_photo"]


def test_hike_comparison_includes_owner_visible_route_overlap(monkeypatch):
    hike_a_id = "11111111-1111-4111-8111-111111111111"
    hike_b_id = "22222222-2222-4222-8222-222222222222"

    class Repository:
        def get_mobile_hike_route_import(self, hike_id):
            return {"track_geojson": {
                "type": "LineString",
                "coordinates": [[0, 0], [0.002, 0]],
            }}

        def list_photos(self, _hike_id):
            return []

    repository = Repository()
    service = SimpleNamespace(repository=repository)
    hikes = {
        hike_a_id: {"id": hike_a_id, "title": "A", "hike_date": "2026-12-01", "distance_miles": 1},
        hike_b_id: {"id": hike_b_id, "title": "B", "hike_date": "2026-12-02", "distance_miles": 1},
    }
    monkeypatch.setattr(mobile_api, "get_services", lambda: service)
    monkeypatch.setattr(mobile_api, "_get_visible_hike", lambda _repo, hike_id: dict(hikes[hike_id]))
    monkeypatch.setattr(mobile_api, "_dated_visible_observations", lambda _service: [])
    monkeypatch.setattr(mobile_api, "_weather_payload", lambda *_args: None)

    result = mobile_api.compare_hikes(hike_a_id, hike_b_id)

    assert result["route_overlap"]["method_version"] == "route-overlap-v1"
    assert result["route_overlap"]["headline_percent"] == 100.0
    assert result["route_overlap"]["route_a"]["percent"] == 100.0


def test_route_section_evidence_is_nearby_and_does_not_return_photo_coordinates():
    overlap = {
        "segments": [{
            "id": "a:0",
            "coordinates": [{"lat": 28.0, "lng": -82.0}, {"lat": 28.001, "lng": -82.0}],
        }],
    }
    photos = {
        "near": {
            "id": "near", "lat": 28.0005, "lng": -82.0001,
            "thumbnail_url": "https://example.test/thumb.jpg", "caption": "Flowering plant",
            "taken_at": "2026-04-01",
        },
        "far": {"id": "far", "lat": 28.02, "lng": -82.0, "public_url": "https://example.test/far.jpg"},
        "unlocated": {"id": "unlocated", "public_url": "https://example.test/unlocated.jpg"},
    }

    mobile_api._attach_route_section_photos(overlap, photos, {"near": ["Example plant"]})

    assert [photo["id"] for photo in overlap["segments"][0]["nearby_photos"]] == ["near"]
    evidence = overlap["segments"][0]["nearby_photos"][0]
    assert evidence["species_names"] == ["Example plant"]
    assert "lat" not in evidence and "lng" not in evidence


def test_inat_update_check_fetches_grouped_post_once_and_keeps_all_local_photos(monkeypatch):
    owner = "11111111-1111-4111-8111-111111111111"
    job = {
        "id": "33333333-3333-4333-8333-333333333333",
        "owner_user_id": owner,
        "status": "running",
        "next_cursor": 0,
        "checked_count": 0,
        "total_count": 1,
        "results": [],
        "observation_refs": [{
            "inat_observation_id": 99,
            "local_records": [
                {"id": "11111111-1111-4111-8111-111111111101", "photo_id": "photo-a", "taxon_id": 456, "rank": "species", "common_name": "Pokeweed", "scientific_name": "Phytolacca americana", "updated_at": "2026-12-01T00:00:00+00:00"},
                {"id": "11111111-1111-4111-8111-111111111102", "photo_id": "photo-b", "taxon_id": 456, "rank": "species", "common_name": "Pokeweed", "scientific_name": "Phytolacca americana", "updated_at": "2026-12-01T00:00:00+00:00"},
            ],
        }],
    }
    writes = []

    class Query:
        def __init__(self, table_name):
            self.table_name = table_name
            self.filters = []
            self.payload = None
        def select(self, *_args): return self
        def eq(self, key, value): self.filters.append((key, value)); return self
        def in_(self, *_args): return self
        def update(self, payload): self.payload = payload; return self
        def execute(self):
            if self.table_name == "inat_sync_decisions":
                return SimpleNamespace(data=[])
            writes.append(self.payload)
            return SimpleNamespace(data=[{**job, **(self.payload or {})}])

    class Repository:
        def _select_all_rows(self, query_factory, **_kwargs):
            return query_factory().execute().data

    class InatClient:
        def validate_credentials(self): pass
        def fetch_observations(self, ids):
            assert ids == ["99"]
            return [{"id": 99, "updated_at": "2026-12-02T00:00:00Z", "taxon": {"id": 789, "name": "Phytolacca rigida", "rank": "species", "preferred_common_name": "Maritime pokeweed"}}]

    service = SimpleNamespace(repository=Repository(), client=SimpleNamespace(table=lambda name: Query(name)))
    monkeypatch.setattr(mobile_api, "_mobile_inat_account_connected", lambda: True)
    monkeypatch.setattr(mobile_api, "_mobile_inat_client", InatClient)

    result = _advance_inat_update_job(service, owner, job)

    assert result["status"] == "complete"
    assert result["checked_count"] == 1
    assert len(result["results"]) == 2
    assert {item["photo_id"] for item in result["results"]} == {"photo-a", "photo-b"}
    assert all(len(item["grouped_local_records"]) == 2 for item in result["results"])
    assert result["results"][0]["local"]["updated_at"] == "2026-12-01T00:00:00+00:00"
    assert writes[0]["last_successful_check_at"]


def test_inat_update_check_keeps_local_taxon_when_remote_post_is_unavailable(monkeypatch):
    owner = "11111111-1111-4111-8111-111111111111"
    job = {
        "id": "33333333-3333-4333-8333-333333333333",
        "status": "running",
        "next_cursor": 0,
        "checked_count": 0,
        "total_count": 1,
        "results": [],
        "observation_refs": [{"inat_observation_id": 99, "local_records": [{"id": "local", "taxon_id": 456}]}],
    }
    class Query:
        def __init__(self, table_name): self.table_name = table_name; self.payload = None
        def select(self, *_args): return self
        def eq(self, *_args): return self
        def in_(self, *_args): return self
        def update(self, payload): self.payload = payload; return self
        def execute(self): return SimpleNamespace(data=[{**job, **(self.payload or {})}])
    class Repository:
        def _select_all_rows(self, query_factory, **_kwargs): return query_factory().execute().data
    class InatClient:
        def validate_credentials(self): pass
        def fetch_observations(self, _ids): return []
    service = SimpleNamespace(repository=Repository(), client=SimpleNamespace(table=lambda name: Query(name)))
    monkeypatch.setattr(mobile_api, "_mobile_inat_account_connected", lambda: True)
    monkeypatch.setattr(mobile_api, "_mobile_inat_client", InatClient)

    result = _advance_inat_update_job(service, owner, job)

    assert result["status"] == "complete"
    assert result["results"][0]["state"] == "unavailable"
    assert result["results"][0]["local"]["taxon_id"] == 456


def test_inat_update_jobs_are_read_only_for_their_canonical_owner(monkeypatch):
    owner = "11111111-1111-4111-8111-111111111111"
    rows = [
        {"id": "33333333-3333-4333-8333-333333333333", "owner_user_id": owner, "status": "complete", "checked_count": 1, "total_count": 1, "results": []},
        {"id": "44444444-4444-4444-8444-444444444444", "owner_user_id": "22222222-2222-4222-8222-222222222222", "status": "complete", "checked_count": 1, "total_count": 1, "results": [{"private": True}]},
    ]

    class Query:
        def __init__(self): self.filters = []
        def select(self, *_args): return self
        def eq(self, key, value): self.filters.append((key, value)); return self
        def execute(self):
            result = [row for row in rows if all(row.get(key) == value for key, value in self.filters)]
            return SimpleNamespace(data=result)
    class Repository:
        def _select_all_rows(self, query_factory, **_kwargs): return query_factory().execute().data
    service = SimpleNamespace(repository=Repository(), client=SimpleNamespace(table=lambda _name: Query()))
    monkeypatch.setattr(mobile_api, "get_services", lambda: service)
    monkeypatch.setattr(mobile_api, "current_entitlement_user_id", lambda _svc: owner)

    own = get_inat_update_check(rows[0]["id"])
    assert own["id"] == rows[0]["id"]
    with pytest.raises(HTTPException) as error:
        get_inat_update_check(rows[1]["id"])
    assert error.value.status_code == 404


def test_field_checklists_are_scoped_to_the_canonical_account(monkeypatch):
    owner = "11111111-1111-4111-8111-111111111111"
    lists = [
        {"id": "list-a", "owner_user_id": owner, "title": "Orchids", "kind": "species", "revision": 2},
    ]
    entries = [
        {"id": "entry-a", "checklist_id": "list-a", "reference_id": "inat:42", "name": "Orchid", "taxon_id": 42},
    ]

    class Query:
        def __init__(self, rows):
            self.rows = rows
            self.filters = []

        def select(self, *_args): return self
        def eq(self, key, value): self.filters.append((key, value)); return self
        def in_(self, key, values): self.filters.append((key, values)); return self
        def gte(self, key, value): self.filters.append((f"gte:{key}", value)); return self
        def order(self, *_args, **_kwargs): return self
        def range(self, *_args): return self
        def execute(self):
            result = self.rows
            for key, expected in self.filters:
                if key.startswith("gte:"):
                    column = key.removeprefix("gte:")
                    result = [row for row in result if row.get(column, "") >= expected]
                elif isinstance(expected, list):
                    result = [row for row in result if row.get(key) in expected]
                else:
                    result = [row for row in result if row.get(key) == expected]
            return SimpleNamespace(data=result)

    class Repository:
        def _select_all_rows(self, query_factory, **_kwargs):
            return query_factory().execute().data

    client = SimpleNamespace(table=lambda table: Query(lists if table == "field_checklists" else entries))
    service = SimpleNamespace(repository=Repository(), client=client)
    monkeypatch.setattr(mobile_api, "get_services", lambda: service)
    monkeypatch.setattr(mobile_api, "current_entitlement_user_id", lambda _svc: owner)

    response = mobile_api.list_field_checklists()

    assert response["checklists"][0]["owner_user_id"] == owner
    assert response["checklists"][0]["entries"][0]["taxon_id"] == 42
    assert response["full_snapshot"] is True


def test_field_checklist_incremental_read_returns_owned_changed_parents(monkeypatch):
    owner = "11111111-1111-4111-8111-111111111111"
    cursor = datetime(2026, 12, 1, tzinfo=UTC)
    lists = [
        {"id": "owned-changed", "owner_user_id": owner, "title": "Changed", "kind": "places", "updated_at": "2026-12-02T00:00:00+00:00"},
        {"id": "owned-old", "owner_user_id": owner, "title": "Old", "kind": "places", "updated_at": "2026-11-30T00:00:00+00:00"},
        {"id": "other-owner", "owner_user_id": "22222222-2222-4222-8222-222222222222", "title": "Private", "kind": "places", "updated_at": "2026-12-02T00:00:00+00:00"},
    ]
    entries = [
        {"id": "entry-new", "checklist_id": "owned-changed", "reference_id": "p1", "name": "Park", "updated_at": "2026-12-02T00:00:00+00:00"},
        {"id": "entry-old", "checklist_id": "owned-old", "reference_id": "p2", "name": "Old Park", "updated_at": "2026-11-30T00:00:00+00:00"},
        {"id": "entry-other", "checklist_id": "other-owner", "reference_id": "p3", "name": "Private Park", "updated_at": "2026-12-02T00:00:00+00:00"},
    ]

    class Query:
        def __init__(self, rows):
            self.rows = rows
            self.filters = []
        def select(self, *_args): return self
        def eq(self, key, value): self.filters.append(("eq", key, value)); return self
        def in_(self, key, values): self.filters.append(("in", key, values)); return self
        def gte(self, key, value): self.filters.append(("gte", key, value)); return self
        def order(self, *_args, **_kwargs): return self
        def range(self, *_args): return self
        def execute(self):
            result = self.rows
            for op, key, expected in self.filters:
                if op == "eq": result = [row for row in result if row.get(key) == expected]
                elif op == "in": result = [row for row in result if row.get(key) in expected]
                else: result = [row for row in result if row.get(key, "") >= expected]
            return SimpleNamespace(data=result)

    class Repository:
        def _select_all_rows(self, query_factory, **_kwargs): return query_factory().execute().data

    client = SimpleNamespace(table=lambda table: Query(lists if table == "field_checklists" else entries))
    service = SimpleNamespace(repository=Repository(), client=client)
    monkeypatch.setattr(mobile_api, "get_services", lambda: service)
    monkeypatch.setattr(mobile_api, "current_entitlement_user_id", lambda _svc: owner)

    response = mobile_api.list_field_checklists(updated_after=cursor)

    assert response["full_snapshot"] is False
    assert [row["id"] for row in response["checklists"]] == ["owned-changed"]
    assert response["checklists"][0]["entries"][0]["id"] == "entry-new"


def test_checklist_sync_passes_only_valid_idempotent_operations(monkeypatch):
    owner = "11111111-1111-4111-8111-111111111111"
    operation_id = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    captured = {}

    class Rpc:
        def execute(self):
            return SimpleNamespace(data=[{"operation_id": operation_id, "status": "applied"}])

    class Client:
        def rpc(self, name, params):
            captured["name"] = name
            captured["params"] = params
            return Rpc()

    class Repository:
        def _select_all_rows(self, _query_factory, **_kwargs): return []

    service = SimpleNamespace(repository=Repository(), client=Client())
    monkeypatch.setattr(mobile_api, "get_services", lambda: service)
    monkeypatch.setattr(mobile_api, "current_entitlement_user_id", lambda _svc: owner)
    monkeypatch.setattr(mobile_api, "list_field_checklists", lambda: {"checklists": [], "server_time": "now"})

    response = mobile_api.sync_field_checklists(mobile_api.FieldChecklistSyncInput(operations=[{
        "operation_id": operation_id,
        "type": "create_list",
        "list": {"id": "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb", "title": "Spring plants", "kind": "species"},
    }]))

    assert captured["name"] == "apply_field_checklist_operations"
    assert captured["params"]["p_user_id"] == owner
    assert response["results"][0]["status"] == "applied"

    with pytest.raises(HTTPException) as error:
        mobile_api.sync_field_checklists(mobile_api.FieldChecklistSyncInput(operations=[{
            "operation_id": "not-a-uuid", "type": "create_list",
        }]))
    assert error.value.status_code == 422


def test_request_log_message_contains_correlation_and_timing_fields(
    monkeypatch,
    caplog,
):
    monkeypatch.setattr(mobile_api, "services", None)
    caplog.set_level(logging.INFO, logger="mobile_api")

    response = TestClient(app).get(
        "/health",
        headers={"X-Request-ID": "personal-apk-request-1"},
    )

    assert response.status_code == 200
    message = next(
        record.getMessage()
        for record in caplog.records
        if record.name == "mobile_api" and "request completed" in record.getMessage()
    )
    assert "request_id=personal-apk-request-1" in message
    assert "method=GET" in message
    assert "route=/health" in message
    assert "status=200" in message
    assert "latency_ms=" in message


def test_mobile_token_is_deterministic_without_exposing_source(monkeypatch):
    monkeypatch.delenv("MOBILE_API_TOKEN", raising=False)
    source = "server-secret-value"
    token = derive_mobile_api_token(source)

    assert token == derive_mobile_api_token(source)
    assert source not in token
    assert len(token) == 64


def test_explicit_mobile_token_wins(monkeypatch):
    monkeypatch.setenv("MOBILE_API_TOKEN", "paired-device-token")

    assert derive_mobile_api_token("ignored") == "paired-device-token"


def test_hosted_mobile_api_requires_an_explicit_pairing_token(monkeypatch):
    monkeypatch.delenv("MOBILE_API_TOKEN", raising=False)
    monkeypatch.setenv("MOBILE_REQUIRE_EXPLICIT_TOKEN", "true")

    assert derive_mobile_api_token("must-not-be-derived-in-production") == ""


def test_hosted_mobile_api_rejects_weak_or_unscoped_configuration(monkeypatch):
    monkeypatch.setenv("MOBILE_REQUIRE_EXPLICIT_TOKEN", "true")
    monkeypatch.setenv("MOBILE_API_TOKEN", "too-short")
    monkeypatch.delenv("MOBILE_OWNER_EMAIL", raising=False)
    monkeypatch.delenv("MOBILE_OWNER_SUBJECT", raising=False)

    with pytest.raises(RuntimeError, match="MOBILE_API_TOKEN") as failure:
        mobile_api._validate_hosted_mobile_configuration()

    assert "MOBILE_OWNER_EMAIL" in str(failure.value)
    assert "MOBILE_OWNER_SUBJECT" in str(failure.value)
    assert "too-short" not in str(failure.value)


def test_hosted_mobile_api_accepts_strong_owner_scoped_configuration(monkeypatch):
    monkeypatch.setenv("MOBILE_REQUIRE_EXPLICIT_TOKEN", "true")
    monkeypatch.setenv(
        "MOBILE_API_TOKEN",
        "qA7-random-personal-pairing-key_92vX5mN3z",
    )
    monkeypatch.setenv("MOBILE_OWNER_EMAIL", "owner@example.com")
    monkeypatch.setenv("MOBILE_OWNER_SUBJECT", "personal-owner-2026")

    mobile_api._validate_hosted_mobile_configuration()


def test_photo_payload_uses_mobile_contract_names():
    payload = _photo_payload(
        {
            "id": "photo-1",
            "hike_id": "hike-1",
            "public_url": "https://images.example/photo.jpg",
            "caption": "Boardwalk at dusk",
            "processing_status": "ready",
        }
    )

    assert payload["url"] == "https://images.example/photo.jpg"
    assert payload["caption"] == "Boardwalk at dusk"
    assert payload["species"] == []


def test_publish_payload_assigns_standalone_items_to_everyday_sightings():
    payload = _publish_item_payload(
        {"id": "observation-1", "common_name": "Eastern gray squirrel"},
        {"id": "photo-1", "taken_at": "2026-08-04T10:00:00"},
        None,
    )

    assert payload["hike_id"] == "everyday"
    assert payload["hike_title"] == "Everyday sightings"
    assert payload["hike_date"] == "2026-08-04T10:00:00"


def test_mobile_publishing_upgrades_legacy_oauth_token_to_an_api_jwt(monkeypatch):
    saved = {}
    monkeypatch.setattr("mobile_api._user_context", lambda: {"subject": "user-1", "email": "hiker@example.com"})
    monkeypatch.setattr("mobile_api._load_mobile_inat_token", lambda _email: "legacy-oauth-token")
    monkeypatch.setattr("mobile_api.fetch_api_token_for_oauth_access_token", lambda token: f"jwt.for.{token}")
    monkeypatch.setattr("mobile_api.get_services", lambda: object())
    monkeypatch.setattr(
        "mobile_api._save_mobile_inat_token",
        lambda _service, *, email, access_token: saved.update(email=email, access_token=access_token),
    )

    client = _mobile_inat_client()

    assert client.access_token == "jwt.for.legacy-oauth-token"
    assert saved == {"email": "hiker@example.com", "access_token": "jwt.for.legacy-oauth-token"}


def test_mobile_publishing_uses_a_fresh_jwt_from_stored_oauth_credentials(monkeypatch):
    monkeypatch.setattr("mobile_api._user_context", lambda: {"subject": "user-1", "email": "hiker@example.com"})
    monkeypatch.setattr(
        "mobile_api._load_mobile_inat_token",
        lambda _email: '{"oauth_access_token":"renewable-oauth-token","refresh_token":"refresh-token"}',
    )
    monkeypatch.setattr("mobile_api.fetch_api_token_for_oauth_access_token", lambda token: f"jwt.for.{token}")

    client = _mobile_inat_client()

    assert client.access_token == "jwt.for.renewable-oauth-token"


def test_photo_payload_includes_stored_species_wikipedia_info():
    payload = _photo_payload(
        {"id": "photo-1"},
        species=[
            {
                "taxon_id": 47126,
                "common_name": "Eastern gray squirrel",
                "scientific_name": "Sciurus carolinensis",
                "status": "confirmed",
                "is_primary": True,
                "raw_response_json": {
                    "taxon_enrichment": {
                        "wikipedia_url": "https://en.wikipedia.org/wiki/Eastern_gray_squirrel",
                        "wikipedia_summary": "<i><b>The eastern gray squirrel</b></i> is a tree squirrel.",
                    }
                },
            }
        ],
    )

    assert payload["species"] == [
        {
            "common_name": "Eastern gray squirrel",
            "scientific_name": "Sciurus carolinensis",
            "status": "confirmed",
            "is_primary": True,
            "taxon_id": 47126,
            "edibility": None,
            "wikipedia_url": "https://en.wikipedia.org/wiki/Eastern_gray_squirrel",
            "wikipedia_summary": "The eastern gray squirrel is a tree squirrel.",
        }
    ]


def test_photo_payload_includes_wikipedia_info_from_field_guide_records():
    payload = _photo_payload(
        {"id": "photo-1"},
        species=[
            {
                "common_name": "Eastern gray squirrel",
                "scientific_name": "Sciurus carolinensis",
                "status": "confirmed",
                "is_primary": True,
                "wikipedia_url": "https://en.wikipedia.org/wiki/Eastern_gray_squirrel",
                "wikipedia_summary": "The eastern gray squirrel is a tree squirrel.",
            }
        ],
    )

    assert payload["species"][0]["wikipedia_summary"] == "The eastern gray squirrel is a tree squirrel."
    assert payload["species"][0]["wikipedia_url"] == "https://en.wikipedia.org/wiki/Eastern_gray_squirrel"


def test_hike_detail_includes_route_segments_for_native_map(monkeypatch):
    class Repository:
        def list_photos(self, _hike_id):
            return []

        def list_observations(self, _hike_id):
            return []

        def get_hike_route_import(self, hike_id):
            assert hike_id == "hike-1"
            return {
                "track_geojson": {
                    "type": "LineString",
                    "coordinates": [[-82.1, 28.1], [-82.2, 28.2]],
                }
            }

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._get_visible_hike",
        lambda _repository, _hike_id: {"id": "hike-1", "title": "Pine Loop"},
    )

    payload = get_hike("hike-1")

    assert payload["route_segments"] == [
        [{"lat": 28.1, "lng": -82.1}, {"lat": 28.2, "lng": -82.2}]
    ]


def test_hike_photo_page_is_bounded_for_large_hikes(monkeypatch):
    class Repository:
        def list_photos_page(self, _hike_id, *, offset, limit):
            return [
                {"id": f"photo-{index}", "hike_id": "hike-1", "public_url": "https://images.example/photo.jpg"}
                for index in range(offset, min(offset + limit, 256))
            ]

        def list_observations_for_photo_ids(self, _photo_ids):
            return []

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda *_args: {"id": "hike-1"})

    first_page = get_hike_photos("hike-1", offset=0, limit=50)
    final_page = get_hike_photos("hike-1", offset=250, limit=50)

    assert len(first_page["photos"]) == 50
    assert first_page["next_offset"] == 50
    assert len(final_page["photos"]) == 6
    assert final_page["next_offset"] is None


def test_hike_list_hydrates_saved_weather_in_one_batch(monkeypatch):
    class Repository:
        def _select_all_rows(self, _query_factory):
            return []

        def list_hike_weather_snapshots(self):
            return [
                {
                    "hike_id": "hike-1",
                    "provider": "open-meteo",
                    "condition_label": "Partly cloudy",
                    "enriched_at": "2026-08-10T03:00:00Z",
                }
            ]

    service = type("Service", (), {"repository": Repository(), "client": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._visible_hikes",
        lambda _repository: [{"id": "hike-1", "title": "Pine Loop"}],
    )
    monkeypatch.setattr("mobile_api._visible_species_data", lambda _service: ([], {}, {}))
    monkeypatch.setattr(
        "mobile_api._standalone_hike_payload",
        lambda _service: {"id": "everyday", "title": "Everyday sightings"},
    )

    payload = list_hikes()

    assert payload[0]["weather"]["condition_label"] == "Partly cloudy"
    assert "owner_email" not in payload[0]["weather"]
    assert payload[1]["id"] == "everyday"


def test_hike_list_resolves_selected_cover_missing_from_bulk_photo_scan(monkeypatch):
    hike_id = "11111111-1111-4111-8111-111111111111"
    photo_id = "22222222-2222-4222-8222-222222222222"

    class Repository:
        def _select_all_rows(self, _query_factory):
            return []

        def list_photo_records_for_ids(self, photo_ids):
            assert photo_ids == [photo_id]
            return [{
                "id": photo_id,
                "hike_id": hike_id,
                "public_url": "https://img/selected.jpg",
            }]

        def list_hike_weather_snapshots(self):
            return []

    service = type("Service", (), {"repository": Repository(), "client": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._visible_hikes",
        lambda _repository: [{
            "id": hike_id,
            "title": "Pine Loop",
            "cover_photo_id": photo_id,
        }],
    )
    monkeypatch.setattr("mobile_api._visible_species_data", lambda _service: ([], {}, {}))
    monkeypatch.setattr(
        "mobile_api._standalone_hike_payload",
        lambda _service: {"id": "everyday", "title": "Everyday sightings"},
    )

    payload = list_hikes()

    assert payload[0]["cover_photo_id"] == photo_id
    assert payload[0]["cover_url"] == "https://img/selected.jpg"


def test_hike_list_only_decorates_selected_cover_from_lightweight_photo_index(monkeypatch):
    hike_id = "11111111-1111-4111-8111-111111111111"
    cover_id = "22222222-2222-4222-8222-222222222222"
    photo_rows = [
        {
            "id": cover_id,
            "hike_id": hike_id,
            "public_url": "r2://photos/cover.jpg",
            "storage_path": "photos/cover.jpg",
            "taken_at": "2026-08-01T10:00:00Z",
            "created_at": "2026-08-01T10:00:00Z",
        },
        {
            "id": "33333333-3333-4333-8333-333333333333",
            "hike_id": hike_id,
            "public_url": "r2://photos/other.jpg",
            "storage_path": "photos/other.jpg",
            "taken_at": "2026-08-01T10:01:00Z",
            "created_at": "2026-08-01T10:01:00Z",
        },
    ]

    class Repository:
        def list_photo_index_for_hikes(self, hike_ids):
            assert hike_ids == [hike_id]
            return photo_rows

        def decorate_media_row(self, photo):
            return {**photo, "public_url": f"https://signed.example/{photo['id']}"}

        def list_hike_weather_snapshots(self):
            return []

    service = type("Service", (), {"repository": Repository(), "client": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._visible_hikes",
        lambda _repository: [{"id": hike_id, "title": "Pine Loop", "cover_photo_id": cover_id}],
    )
    monkeypatch.setattr("mobile_api._visible_species_data", lambda _service: ([], {}, {}))
    monkeypatch.setattr(
        "mobile_api._standalone_hike_payload",
        lambda _service: {"id": "everyday", "title": "Everyday sightings"},
    )

    payload = list_hikes()

    assert payload[0]["cover_url"] == f"https://signed.example/{cover_id}"


def test_hike_list_uses_compact_library_summaries_when_available(monkeypatch):
    hike_id = "11111111-1111-4111-8111-111111111111"
    cover_id = "22222222-2222-4222-8222-222222222222"

    class Repository:
        def list_mobile_hike_library_summaries(self, hike_ids, user_context):
            assert hike_ids == [hike_id]
            assert user_context["mode"] == "local-dev"
            return [{
                "hike_id": hike_id,
                "photo_count": 12,
                "species_count": 3,
                "id": cover_id,
                "public_url": "r2://photos/cover.jpg",
                "storage_path": "photos/cover.jpg",
            }]

        def list_photo_index_for_hikes(self, _hike_ids):
            raise AssertionError("The row-by-row photo index should be skipped.")

        def list_hike_weather_snapshots(self):
            return []

        def decorate_media_row(self, photo):
            return {**photo, "public_url": "https://signed.example/cover.jpg"}

    service = type("Service", (), {"repository": Repository(), "client": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {"mode": "local-dev", "subject": None, "email": None},
    )
    monkeypatch.setattr(
        "mobile_api._visible_hikes",
        lambda _repository: [{"id": hike_id, "title": "Pine Loop"}],
    )
    monkeypatch.setattr("mobile_api._standalone_hike_payload", lambda _service: {"id": "everyday"})

    payload = list_hikes()

    assert payload[0]["photo_count"] == 12
    assert payload[0]["species_count"] == 3
    assert payload[0]["cover_url"] == "https://signed.example/cover.jpg"


def test_everyday_hike_header_respects_photo_exclusion_and_compact_summary(monkeypatch):
    cover_id = "22222222-2222-4222-8222-222222222222"
    calls = []

    class Repository:
        def get_mobile_standalone_library_summary(self, user_context):
            calls.append(user_context)
            return {
                "photo_count": 7,
                "species_count": 2,
                "latest_date": "2026-09-28T14:00:00Z",
                "cover_photo_id": cover_id,
                "public_url": "r2://photos/cover.jpg",
                "storage_path": "photos/cover.jpg",
                "thumbnail_storage_path": "photos/thumb.jpg",
            }

        def list_standalone_photos(self):
            raise AssertionError("The compact header should not list every photo.")

        def decorate_media_row(self, photo):
            return {**photo, "public_url": "https://signed.example/cover.jpg", "thumbnail_url": "https://signed.example/thumb.jpg"}

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {"mode": "local-dev", "subject": None, "email": None},
    )

    payload = get_hike("everyday", include_photos=False, include_route=False)

    assert len(calls) == 1
    assert payload["photo_count"] == 7
    assert payload["species_count"] == 2
    assert payload["cover_url"] == "https://signed.example/cover.jpg"
    assert payload["cover_thumbnail_url"] == "https://signed.example/thumb.jpg"
    assert "photos" not in payload


def test_hike_species_counts_scope_observations_to_visible_hikes_and_photos(monkeypatch):
    calls = []
    direct = {
        "id": "observation-1",
        "hike_id": "hike-1",
        "photo_id": "photo-1",
        "status": "confirmed",
        "taxon_id": 17,
    }
    legacy_unlinked = {**direct, "id": "observation-legacy", "hike_id": None}

    class Repository:
        def list_lightweight_observations(self, *, status, hike_ids=None, photo_ids=None):
            calls.append((status, hike_ids, photo_ids))
            return [direct] if hike_ids is not None else [legacy_unlinked]

    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {"mode": "local-dev", "subject": None, "email": None},
    )
    service = type("Service", (), {"repository": Repository()})()

    counts = mobile_api._visible_species_counts_by_hike(
        service,
        {"hike-1"},
        visible_photo_ids=["photo-1"],
        photos_by_id={"photo-1": {"id": "photo-1", "hike_id": "hike-1"}},
    )

    assert counts == {"hike-1": 1}
    assert calls == [
        ("confirmed", ["hike-1"], None),
        ("confirmed", None, ["photo-1"]),
    ]


def test_main_map_routes_include_visible_hike_tracks(monkeypatch):
    calls = []

    class Repository:
        def list_mobile_map_route_imports(self, hike_ids):
            calls.append(hike_ids)
            return [{
                "hike_id": "hike-1",
                "track_geojson": {
                    "type": "LineString",
                    "coordinates": [[-82.1, 28.1], [-82.2, 28.2]],
                }
            }]

        def list_hike_route_imports(self):
            raise AssertionError("The map must not fetch route rows for every account.")

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._visible_hikes", lambda _repository: [{"id": "hike-1"}])

    assert list_map_routes() == [{
        "hike_id": "hike-1",
        "route_segments": [[{"lat": 28.1, "lng": -82.1}, {"lat": 28.2, "lng": -82.2}]],
    }]
    assert calls == [["hike-1"]]


def test_main_map_sightings_use_owner_scoped_projection(monkeypatch):
    calls = []

    class Repository:
        def list_mobile_map_sightings(self, hike_ids, user_context):
            calls.append((hike_ids, user_context))
            return [{
                "id": "photo-1",
                "hike_id": "hike-1",
                "public_url": "https://images.example/photo.jpg",
                "thumbnail_url": "https://images.example/thumb.jpg",
                "caption": "Red-tailed hawk",
                "taken_at": "2026-09-28T14:00:00Z",
                "lat": 28.1,
                "lng": -82.1,
                "species_name": "Red-tailed Hawk",
                "scientific_name": "Buteo jamaicensis",
                "confirmed": True,
            }]

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._visible_hikes",
        lambda _repository: [{
            "id": "hike-1",
            "title": "Pine Loop",
            "hike_date": "2026-09-28",
            "location_name": "Pine Preserve",
        }],
    )

    assert list_sightings() == [{
        "id": "photo-1",
        "hike_id": "hike-1",
        "hike_title": "Pine Loop",
        "hike_date": "2026-09-28",
        "location_name": "Pine Preserve",
        "url": "https://images.example/photo.jpg",
        "thumbnail_url": "https://images.example/thumb.jpg",
        "caption": "Red-tailed hawk",
        "taken_at": "2026-09-28T14:00:00Z",
        "lat": 28.1,
        "lng": -82.1,
        "species_name": "Red-tailed Hawk",
        "scientific_name": "Buteo jamaicensis",
        "confirmed": True,
    }]
    assert calls[0][0] == ["hike-1"]


def test_main_map_summary_is_owner_scoped_and_keeps_only_extent_and_count(monkeypatch):
    calls = []

    class Repository:
        def get_mobile_map_summary(self, user_context):
            calls.append(user_context)
            return {"photo_count": 127, "bounds": [-82.1, 27.9, -81.0, 29.2]}

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._user_context", lambda: {"subject": "google-1"})

    assert get_mobile_map_summary() == {
        "photo_count": 127,
        "bounds": [-82.1, 27.9, -81.0, 29.2],
    }
    assert calls == [{"subject": "google-1"}]


def test_mobile_config_advertises_viewport_map_photos(monkeypatch):
    monkeypatch.setattr(
        "mobile_api._mobile_job_store",
        lambda: mobile_api.InMemoryMobileJobStore(),
    )

    assert "viewport_map_photos" in mobile_api.app_config()["capabilities"]


def test_main_map_viewport_returns_only_current_points_and_cluster_counts(monkeypatch):
    calls = []

    class Repository:
        def get_mobile_map_viewport(self, user_context, viewport):
            calls.append((user_context, viewport))
            return {
                "type": "FeatureCollection",
                "features": [
                    {
                        "type": "Feature",
                        "geometry": {"type": "Point", "coordinates": [-82.1, 28.2]},
                        "properties": {
                            "kind": "photo",
                            "id": "photo-1",
                            "hike_id": "hike-1",
                            "caption": "Egret",
                            "storage_path": "photos/one.jpg",
                            "thumbnail_storage_path": "thumbs/one.jpg",
                        },
                    },
                    {
                        "type": "Feature",
                        "geometry": {"type": "Point", "coordinates": [-82.0, 28.3]},
                        "properties": {"kind": "cluster", "id": "cluster:1:2", "cluster_count": 37},
                    },
                ],
                "meta": {"matched": 38, "clustered": True},
            }

        def decorate_media_row(self, photo):
            assert photo["storage_path"] == "photos/one.jpg"
            assert photo["thumbnail_storage_path"] == "thumbs/one.jpg"
            return {"public_url": "https://images.example/photo", "thumbnail_url": "https://images.example/thumb"}

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._user_context", lambda: {"subject": "google-1"})

    payload = get_mobile_map_viewport(west=-83, south=27, east=-80, north=30, zoom=8)

    assert payload["meta"] == {"matched": 38, "clustered": True}
    assert payload["features"] == [
        {
            "kind": "photo",
            "id": "photo-1",
            "hike_id": "hike-1",
            "caption": "Egret",
            "lat": 28.2,
            "lng": -82.1,
            "hike_title": "Everyday sighting",
            "hike_date": "",
            "location_name": "",
            "species_name": "",
            "scientific_name": "",
            "confirmed": False,
            "url": "https://images.example/photo",
            "thumbnail_url": "https://images.example/thumb",
        },
        {
            "kind": "cluster",
            "id": "cluster:1:2",
            "cluster_count": 37,
            "lat": 28.3,
            "lng": -82.0,
        },
    ]
    assert calls[0][0] == {"subject": "google-1"}
    assert calls[0][1] == mobile_api.MapViewport(-83, 27, -80, 30, 8)


def test_main_map_viewport_rejects_empty_bounds():
    with pytest.raises(HTTPException) as raised:
        get_mobile_map_viewport(west=-82, south=28, east=-82, north=28, zoom=8)

    assert raised.value.status_code == 422


def test_everyday_journal_photo_page_and_route_are_available_to_android(monkeypatch):
    class Repository:
        def list_observations_for_photo_ids(self, photo_ids):
            assert photo_ids == ["everyday-photo"]
            return []

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._visible_standalone_photos",
        lambda _service: [{"id": "everyday-photo", "public_url": "https://images.example/everyday.jpg"}],
    )

    page = get_hike_photos("everyday", offset=0, limit=50)

    assert [photo["id"] for photo in page["photos"]] == ["everyday-photo"]
    assert page["next_offset"] is None
    assert get_hike_route("everyday") == {
        "route_segments": [],
        "started_at": None,
        "duration_seconds": None,
        "distance_miles": None,
        "track_point_count": 0,
    }


def test_hike_route_includes_recording_metadata(monkeypatch):
    class Repository:
        def get_hike_route_import(self, hike_id):
            assert hike_id == "hike-1"
            return {
                "started_at": "2026-07-31T13:00:00+00:00",
                "duration_seconds": 3723,
                "distance_miles": 4.625,
                "track_point_count": 42,
                "track_geojson": {
                    "type": "MultiLineString",
                    "coordinates": [
                        [[-82.1, 28.1], [-82.2, 28.2]],
                        [[-82.3, 28.3], [-82.4, 28.4]],
                    ],
                },
            }

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda *_args: {"id": "hike-1"})

    assert get_hike_route("hike-1") == {
        "route_segments": [
            [{"lat": 28.1, "lng": -82.1}, {"lat": 28.2, "lng": -82.2}],
            [{"lat": 28.3, "lng": -82.3}, {"lat": 28.4, "lng": -82.4}],
        ],
        "started_at": "2026-07-31T13:00:00+00:00",
        "duration_seconds": 3723,
        "distance_miles": 4.625,
        "track_point_count": 42,
    }


def test_mobile_route_upload_saves_tcx_and_returns_map_segments(monkeypatch):
    class Repository:
        def get_hike_route_import(self, hike_id):
            assert hike_id == "hike-1"
            return None

    route_import = {
        "track_point_count": 2,
        "track_geojson": {
            "type": "LineString",
            "coordinates": [[-82.1, 28.1], [-82.2, 28.2]],
        },
    }
    service = type("Service", (), {"repository": Repository(), "storage": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda *_args: {"id": "hike-1"})
    captured = {}

    def sync(**kwargs):
        captured["name"] = kwargs["uploaded_file"].name
        captured["contents"] = kwargs["uploaded_file"].getvalue()
        captured["source_type"] = kwargs["source_type"]
        return route_import, None

    monkeypatch.setattr("mobile_api.sync_hike_route_import", sync)
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).post(
            "/v1/hikes/hike-1/route",
            files={"file": ("pine-loop.tcx.txt", b"<TrainingCenterDatabase/>", "text/plain")},
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 201
    assert captured == {
        "name": "pine-loop.tcx.txt",
        "contents": b"<TrainingCenterDatabase/>",
        "source_type": None,
    }
    assert response.json() == {
        "route_segments": [[{"lat": 28.1, "lng": -82.1}, {"lat": 28.2, "lng": -82.2}]],
        "track_point_count": 2,
    }


def test_mobile_route_upload_accepts_native_android_and_ios_gps_sources(monkeypatch):
    class Repository:
        def get_hike_route_import(self, _hike_id):
            return None

    service = type("Service", (), {"repository": Repository(), "storage": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda *_args: {"id": "hike-1"})
    captured = {}

    def sync(**kwargs):
        captured["source_type"] = kwargs["source_type"]
        return {"track_point_count": 0, "track_geojson": {}}, None

    monkeypatch.setattr("mobile_api.sync_hike_route_import", sync)
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        native_response = TestClient(app).post(
            "/v1/hikes/hike-1/route",
            files={"file": ("recording.tcx", b"<TrainingCenterDatabase/>", "application/xml")},
            data={"source_type": "hikejournal_android_gps"},
        )
        ios_response = TestClient(app).post(
            "/v1/hikes/hike-1/route",
            files={"file": ("recording.tcx", b"<TrainingCenterDatabase/>", "application/xml")},
            data={"source_type": "hikejournal_ios_gps"},
        )
        invalid_response = TestClient(app).post(
            "/v1/hikes/hike-1/route",
            files={"file": ("recording.tcx", b"<TrainingCenterDatabase/>", "application/xml")},
            data={"source_type": "other_gps_app"},
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert native_response.status_code == 201
    assert ios_response.status_code == 201
    assert captured == {"source_type": "hikejournal_ios_gps"}
    assert invalid_response.status_code == 422


def test_mobile_weather_endpoint_returns_persisted_summary(monkeypatch):
    service = type("Service", (), {"repository": object()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._get_visible_hike",
        lambda *_args: {"id": "hike-1", "hike_date": "2026-08-09"},
    )
    monkeypatch.setattr(
        "mobile_api._enrich_weather_for_hike",
        lambda _service, hike, force=False: {
            "hike_id": hike["id"],
            "provider": "open-meteo",
            "condition_label": "Rain",
            "temperature_min_c": 25.0,
            "temperature_max_c": 29.0,
            "force": force,
        },
    )
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).post("/v1/hikes/hike-1/weather?force=true")
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 200
    assert response.json()["provider"] == "open-meteo"
    assert response.json()["force"] is True


def test_picker_metadata_fallback_parses_capture_time_and_coordinates():
    taken_at = _parse_picker_taken_at("2026-07-19T14:32:10Z")

    assert taken_at is not None
    assert taken_at.isoformat() == "2026-07-19T14:32:10+00:00"
    assert _validate_picker_coordinate(28.5, minimum=-90, maximum=90, label="latitude") == 28.5
    assert _validate_picker_coordinate(-81.25, minimum=-180, maximum=180, label="longitude") == -81.25


def test_picker_metadata_treats_missing_android_capture_time_as_absent():
    assert _parse_picker_taken_at("") is None
    assert _parse_picker_taken_at("null") is None


def test_large_video_waits_for_storage_and_finishes_once(monkeypatch):
    owner = {"mode": "google", "user_id": "video-owner"}
    records = {}
    objects = {}
    signed = []

    def head_object(*, Bucket, Key):
        if Key not in objects:
            raise ClientError({"ResponseMetadata": {"HTTPStatusCode": 404}}, "HeadObject")
        return objects[Key]

    def sign_upload(operation, *, Params, ExpiresIn):
        assert operation == "put_object"
        assert ExpiresIn == 3600
        signed.append(Params)
        return "https://private-storage.example/upload"

    def create_photo(record):
        assert record["id"] not in records
        records[record["id"]] = record
        return record

    storage = StorageService.__new__(StorageService)
    storage.backend = "r2"
    storage.r2_bucket = "journal-videos"
    storage._r2_client = SimpleNamespace(head_object=head_object, generate_presigned_url=sign_upload)
    repository = SimpleNamespace(
        list_mobile_photo_records_for_ids=lambda ids, **_: [records[key] for key in ids if key in records],
        create_photo=create_photo,
        decorate_media_row=lambda row: row,
    )
    monkeypatch.setattr(mobile_api, "get_services", lambda: SimpleNamespace(storage=storage, repository=repository))
    monkeypatch.setattr(mobile_api, "_user_context", lambda: owner)
    monkeypatch.setitem(app.dependency_overrides, require_mobile_key, lambda: None)
    client = TestClient(app)
    url = "/v1/hikes/everyday/video-uploads"
    payload = {
        "photo_id": "46358995-abbf-40ee-b1a2-86aa30baf800",
        "content_type": "video/mp4",
        "extension": "mp4",
        "size_bytes": 250 * 1024 * 1024,
        "caption": "Trail clip",
        "taken_at": "2026-11-18T18:12:00Z",
        "lat": 28.5,
        "lng": -81.25,
    }

    assert client.post(url, json={**payload, "size_bytes": payload["size_bytes"] + 1}).status_code == 413
    assert not signed
    presigned = client.post(url, json=payload)
    assert presigned.json() == {"upload_url": "https://private-storage.example/upload"}
    assert not records
    key = signed[0]["Key"]
    assert signed[0] == {
        "Bucket": "journal-videos", "Key": key, "ContentLength": payload["size_bytes"],
        "ContentType": "video/mp4", "IfNoneMatch": "*",
    }
    objects[key] = {"ContentLength": 42, "ContentType": "video/mp4"}
    assert client.post(url, json=payload).status_code == 409
    assert not records

    objects[key]["ContentLength"] = payload["size_bytes"]
    finished = client.post(url, json=payload)
    assert finished.status_code == 200
    video = finished.json()["photo"]
    assert video["id"] == payload["photo_id"]
    assert video["hike_id"] is None
    assert video["content_type"] == "video/mp4"
    assert video["processing_status"] == "ready"
    assert (video["lat"], video["lng"]) == (28.5, -81.25)
    assert client.post(url, json=payload).json() == finished.json()
    owner["user_id"] = "other-owner"
    assert client.post(url, json=payload).status_code == 409


def test_photo_upload_uses_picker_metadata_when_file_exif_is_redacted(monkeypatch):
    class Repository:
        created = None

        def create_photo(self, payload):
            self.created = payload
            return {"id": "photo-1", **payload}

    class Storage:
        def upload_hike_photo(self, *_args, **_kwargs):
            return "hikes/hike-1/photo-1.jpg", "https://images.example/photo-1.jpg"

        def delete_file(self, _path):
            raise AssertionError("Successful uploads must not be deleted.")

    repository = Repository()
    service = type("Service", (), {"repository": repository, "storage": Storage()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {
            "mode": "google",
            "user_id": "11111111-1111-4111-8111-111111111111",
            "subject": "google-subject-1",
            "email": "hiker@example.com",
        },
    )
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda _repository, _hike_id: {"id": "hike-1"})
    monkeypatch.setattr(
        "mobile_api.extract_metadata",
        lambda _bytes: PhotoMetadata(
            lat=None,
            lng=None,
            taken_at=None,
            exif_json={
                "datetime_original": None,
                "gps_latitude": None,
                "gps_longitude": None,
            },
        ),
    )
    monkeypatch.setattr(
        "mobile_api.optimize_image",
        lambda _bytes: ProcessedImage(
            bytes_data=b"optimized",
            width=1600,
            height=1200,
            format="JPEG",
            content_type="image/jpeg",
        ),
    )
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).post(
            "/v1/hikes/hike-1/photos",
            files={"file": ("trail.jpg", b"redacted-image", "image/jpeg")},
            data={
                "taken_at": "2026-07-19T14:32:10Z",
                "lat": "28.5",
                "lng": "-81.25",
            },
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 201
    assert repository.created["taken_at"] == "2026-07-19T14:32:10+00:00"
    assert repository.created["lat"] == 28.5
    assert repository.created["lng"] == -81.25
    assert repository.created["owner_user_id"] == "11111111-1111-4111-8111-111111111111"
    assert repository.created["owner_subject"] == "google-subject-1"
    assert repository.created["owner_email"] == "hiker@example.com"
    assert repository.created["exif_json"]["picker_taken_at"] == "2026-07-19T14:32:10+00:00"


def test_photo_upload_without_capture_time_or_gps_can_enter_review(monkeypatch):
    class Repository:
        created = None

        def create_photo(self, payload):
            self.created = payload
            return {"id": "photo-1", **payload}

    class Storage:
        def upload_hike_photo(self, *_args, **_kwargs):
            return "hikes/hike-1/photo-1.jpg", "https://images.example/photo-1.jpg"

        def delete_file(self, _path):
            raise AssertionError("Successful uploads must not be deleted.")

    repository = Repository()
    service = type("Service", (), {"repository": repository, "storage": Storage()})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda _repository, _hike_id: {"id": "hike-1"})
    monkeypatch.setattr(
        "mobile_api.extract_metadata",
        lambda _bytes: PhotoMetadata(
            lat=None,
            lng=None,
            taken_at=None,
            exif_json={
                "datetime_original": None,
                "gps_latitude": None,
                "gps_longitude": None,
            },
        ),
    )
    monkeypatch.setattr(
        "mobile_api.optimize_image",
        lambda _bytes: ProcessedImage(
            bytes_data=b"optimized",
            width=1600,
            height=1200,
            format="JPEG",
            content_type="image/jpeg",
        ),
    )
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).post(
            "/v1/hikes/hike-1/photos",
            files={"file": ("trail.jpg", b"image-without-metadata", "image/jpeg")},
            data={"taken_at": "null", "queue_for_review": "true"},
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 201
    assert repository.created["taken_at"] is None
    assert repository.created["lat"] is None
    assert repository.created["lng"] is None
    assert repository.created["processing_status"] == "in_review"


def test_species_key_prefers_stable_taxon_id():
    assert _species_key(
        {"taxon_id": 1234, "scientific_name": "Liatris gracilis", "common_name": "Blazing star"}
    ) == "taxon:1234"


def test_species_key_credits_infraspecies_to_its_parent_species():
    assert _species_key(
        {
            "taxon_id": 5678,
            "species_taxon_id": 1234,
            "scientific_name": "Liatris gracilis var. gracilis",
        }
    ) == "taxon:1234"


def test_species_key_falls_back_to_normalized_scientific_name():
    assert _species_key(
        {"taxon_id": None, "scientific_name": "  Liatris Gracilis ", "common_name": "Blazing star"}
    ) == "scientific:liatris gracilis"


def test_species_payload_counts_unique_photo_encounters_and_hikes():
    observations = [
        {
            "taxon_id": 42,
            "photo_id": "photo-a",
            "hike_id": "hike-a",
            "common_name": "Pinewoods milkweed",
            "scientific_name": "Asclepias humistrata",
            "iconic_taxon_name": "Plantae",
            "wikipedia_url": "https://en.wikipedia.org/wiki/Asclepias_humistrata",
            "wikipedia_summary": "Pinewoods milkweed is a flowering plant.",
        },
        {
            "taxon_id": 42,
            "photo_id": "photo-a",
            "hike_id": "hike-a",
            "common_name": "Pinewoods milkweed",
            "scientific_name": "Asclepias humistrata",
        },
        {
            "taxon_id": 42,
            "photo_id": "photo-b",
            "hike_id": "hike-b",
            "common_name": "Pinewoods milkweed",
            "scientific_name": "Asclepias humistrata",
        },
    ]
    photos = {
        "photo-a": {"id": "photo-a", "hike_id": "hike-a", "public_url": "https://img/a.jpg", "taken_at": "2026-01-01"},
        "photo-b": {"id": "photo-b", "hike_id": "hike-b", "public_url": "https://img/b.jpg", "taken_at": "2026-02-01"},
    }
    hikes = {
        "hike-a": {"id": "hike-a", "hike_date": "2026-01-01"},
        "hike-b": {"id": "hike-b", "hike_date": "2026-02-01"},
    }

    payload = _build_species_payloads(observations, photos, hikes)[0]

    assert payload["encounter_count"] == 2
    assert payload["hike_count"] == 2
    assert payload["hike_ids"] == ["hike-a", "hike-b"]
    assert payload["hike_encounter_counts"] == {"hike-a": 1, "hike-b": 1}
    assert payload["hike_cover_urls"] == {
        "hike-a": "https://img/a.jpg",
        "hike-b": "https://img/b.jpg",
    }
    assert payload["hike_latest_seen"] == {
        "hike-a": "2026-01-01",
        "hike-b": "2026-02-01",
    }
    assert payload["latest_seen"] == "2026-02-01"
    assert payload["cover_url"] == "https://img/b.jpg"
    assert payload["iconic_taxon_name"] == "Plantae"
    assert payload["wikipedia_summary"] == "Pinewoods milkweed is a flowering plant."


def test_species_payload_compares_observation_instants_across_timezones():
    observations = [
        {
            "taxon_id": 42,
            "photo_id": "photo-local-next-day",
            "hike_id": "hike-a",
            "common_name": "Pinewoods milkweed",
            "scientific_name": "Asclepias humistrata",
        },
        {
            "taxon_id": 42,
            "photo_id": "photo-later-utc",
            "hike_id": "hike-a",
            "common_name": "Pinewoods milkweed",
            "scientific_name": "Asclepias humistrata",
        },
    ]
    photos = {
        "photo-local-next-day": {
            "id": "photo-local-next-day",
            "hike_id": "hike-a",
            "public_url": "https://img/local-next-day.jpg",
            "taken_at": "2026-07-30T00:30:00+02:00",
        },
        "photo-later-utc": {
            "id": "photo-later-utc",
            "hike_id": "hike-a",
            "public_url": "https://img/later-utc.jpg",
            "taken_at": "2026-07-29T23:00:00Z",
        },
    }
    hikes = {"hike-a": {"id": "hike-a", "hike_date": "2026-07-29"}}

    payload = _build_species_payloads(observations, photos, hikes)[0]

    assert payload["latest_seen"] == "2026-07-29T23:00:00Z"
    assert payload["hike_latest_seen"] == {"hike-a": "2026-07-29T23:00:00Z"}
    assert payload["cover_url"] == "https://img/later-utc.jpg"


def test_review_candidates_put_current_suggestion_first_and_deduplicate():
    candidates = _review_candidates(
        {
            "taxon_id": 42,
            "common_name": "Pinewoods milkweed",
            "scientific_name": "Asclepias humistrata",
            "confidence": 0.87,
            "raw_response_json": {
                "grouped_cv": True,
                "aggregate_candidates": [
                    {
                        "taxon_id": 42,
                        "common_name": "Pinewoods milkweed",
                        "scientific_name": "Asclepias humistrata",
                        "average_confidence": 0.87,
                    },
                    {
                        "taxon_id": 43,
                        "common_name": "Curtiss' milkweed",
                        "scientific_name": "Asclepias curtissii",
                        "average_confidence": 0.22,
                    },
                ],
            },
        }
    )

    assert [candidate["taxon_id"] for candidate in candidates] == [42, 43]
    assert candidates[0]["confidence"] == 0.87


def test_review_candidates_show_regional_subspecies_separately_from_cv_confidence():
    candidates = _review_candidates(
        {
            "taxon_id": 27137,
            "common_name": "North American Racer",
            "scientific_name": "Coluber constrictor",
            "confidence": 0.91,
            "raw_response_json": {
                "results": [
                    {
                        "score": 0.91,
                        "taxon": {
                            "id": 27137,
                            "name": "Coluber constrictor",
                            "preferred_common_name": "North American Racer",
                            "rank": "species",
                        },
                    }
                ],
                "hikejournal_regional_suggestions": [
                    {
                        "parent_taxon_id": 27137,
                        "taxon_id": 27140,
                        "common_name": "Southern Black Racer",
                        "scientific_name": "Coluber constrictor ssp. priapus",
                        "rank": "subspecies",
                        "iconic_taxon_name": "Reptilia",
                        "observation_count": 8,
                        "radius_km": 50,
                    },
                    {
                        "parent_taxon_id": 999,
                        "taxon_id": 9,
                        "common_name": "Unrelated species",
                        "scientific_name": "Other species",
                        "rank": "subspecies",
                        "observation_count": 20,
                        "radius_km": 50,
                    },
                ],
            },
        }
    )

    assert candidates[0]["confidence"] == 0.91
    assert candidates[0]["regional_suggestions"] == [
        {
            "taxon_id": 27140,
            "common_name": "Southern Black Racer",
            "scientific_name": "Coluber constrictor ssp. priapus",
            "rank": "subspecies",
            "iconic_taxon_name": "Reptilia",
            "observation_count": 8,
            "radius_km": 50,
        }
    ]


def test_review_candidates_keep_manual_suggestion_without_alternates():
    candidates = _review_candidates(
        {
            "taxon_id": None,
            "common_name": "Local morph",
            "scientific_name": "Species example",
            "confidence": None,
            "raw_response_json": {"manual_override": True},
        }
    )

    assert candidates == [
        {
            "taxon_id": None,
            "common_name": "Local morph",
            "scientific_name": "Species example",
            "confidence": None,
        }
    ]


def test_mobile_review_can_confirm_an_alternate_candidate(monkeypatch):
    class Repository:
        applied = None
        photo_status = None

        def list_observations_by_ids(self, _ids):
            return [{"id": "obs-1", "photo_id": "photo-1", "raw_response_json": {"source": "cv"}}]

        def apply_candidate_to_observation(self, observation_id, **kwargs):
            self.applied = (observation_id, kwargs)

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._review_queue_payload",
        lambda _service: [{"id": "photo-1", "observation_id": "obs-1"}],
    )

    result = decide_species_review(
        "photo-1",
        ReviewDecisionInput(
            action="confirm",
            observation_id="obs-1",
            candidate=ReviewCandidateInput(
                taxon_id=43,
                common_name="Curtiss' milkweed",
                scientific_name="Asclepias curtissii",
                confidence=0.22,
            ),
        ),
    )

    assert result["ok"] is True
    assert repository.applied[0] == "obs-1"
    assert repository.applied[1]["candidate"].taxon_id == 43
    assert repository.applied[1]["status"] == "confirmed"
    assert repository.photo_status == ("photo-1", "ready")


def test_mobile_review_rechecks_the_current_photo_suggestion_when_id_is_stale(monkeypatch):
    class Repository:
        applied = None
        photo_status = None

        def list_observations_by_ids(self, _ids):
            return []

        def list_observations_for_photo_ids(self, _ids):
            return [{
                "id": "obs-current",
                "photo_id": "photo-1",
                "is_primary": True,
                "raw_response_json": {"source": "fresh-cv"},
            }]

        def apply_candidate_to_observation(self, observation_id, **kwargs):
            self.applied = (observation_id, kwargs)

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._review_queue_payload",
        lambda _service: [{"id": "photo-1", "observation_id": "obs-stale", "hike_id": "hike-1"}],
    )

    result = decide_species_review(
        "photo-1",
        ReviewDecisionInput(
            action="confirm",
            observation_id="obs-stale",
            candidate=ReviewCandidateInput(
                taxon_id=43,
                common_name="Curtiss' milkweed",
                scientific_name="Asclepias curtissii",
                confidence=0.22,
            ),
        ),
    )

    assert result["ok"] is True
    assert repository.applied[0] == "obs-current"
    assert repository.photo_status == ("photo-1", "ready")


def test_mobile_review_recovers_a_decision_when_the_queue_projection_is_gone(monkeypatch):
    class Repository:
        applied = None
        photo_status = None

        def list_photo_records_for_ids(self, _ids):
            return [{"id": "photo-1", "hike_id": "hike-1", "processing_status": "ready"}]

        def list_observations_for_photo_ids(self, _ids):
            return [{
                "id": "obs-current",
                "photo_id": "photo-1",
                "is_primary": True,
                "status": "pending",
                "raw_response_json": {},
            }]

        def list_observations_by_ids(self, _ids):
            return []

        def apply_candidate_to_observation(self, observation_id, **kwargs):
            self.applied = (observation_id, kwargs)

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._review_queue_payload", lambda _service: [])

    result = decide_species_review(
        "photo-1",
        ReviewDecisionInput(
            action="confirm",
            observation_id="obs-stale",
            candidate=ReviewCandidateInput(
                taxon_id=43,
                common_name="Curtiss' milkweed",
                scientific_name="Asclepias curtissii",
                confidence=0.22,
            ),
        ),
    )

    assert result["ok"] is True
    assert repository.applied[0] == "obs-current"
    assert repository.photo_status == ("photo-1", "ready")


def test_mobile_review_reject_keeps_photo_in_review(monkeypatch):
    class Repository:
        deleted = None
        photo_status = None

        def list_observations_by_ids(self, _ids):
            return [{"id": "obs-1", "photo_id": "photo-1"}]

        def delete_observations(self, ids):
            self.deleted = ids

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._review_queue_payload",
        lambda _service: [{"id": "photo-1", "observation_id": "obs-1"}],
    )

    decide_species_review(
        "photo-1",
        ReviewDecisionInput(action="reject", observation_id="obs-1"),
    )

    assert repository.deleted == ["obs-1"]
    assert repository.photo_status == ("photo-1", "in_review")


def test_mobile_review_batch_saves_one_shared_suggestion_for_a_group(monkeypatch):
    class Repository:
        def __init__(self):
            self.saved = []

        def list_photo_records_for_ids(self, photo_ids):
            return [photo for photo in photos if photo["id"] in photo_ids]

        def upsert_observation(self, _hike_id, photo_id, candidate, **_kwargs):
            self.saved.append((photo_id, candidate))
            return {"id": f"obs-{photo_id}", "photo_id": photo_id}

    class InatClient:
        def validate_credentials(self):
            return None

        def score_species_candidates(self, *, filename, **_kwargs):
            if filename == "photo-a.jpg":
                return [
                    SpeciesCandidate("Species 10", "Species testus 10", 0.76, 10, {}),
                    SpeciesCandidate("Species 20", "Species testus 20", 0.40, 20, {}),
                ], {}
            return [
                SpeciesCandidate("Species 20", "Species testus 20", 0.91, 20, {}),
                SpeciesCandidate("Species 10", "Species testus 10", 0.30, 10, {}),
            ], {}

    repository = Repository()

    class Storage:
        def __init__(self):
            self.downloaded = []

        def download_file(self, storage_path):
            self.downloaded.append(storage_path)
            return b"image"

    storage = Storage()
    service = type("Service", (), {"repository": repository, "storage": storage})()
    photos = [
        {"id": "photo-a", "hike_id": "hike-1", "storage_path": "photos/photo-a.jpg", "lat": 28.6, "lng": -81.1, "taken_at": "2026-08-05T10:00:00Z"},
        {"id": "photo-b", "hike_id": "hike-1", "storage_path": "photos/photo-b.jpg", "lat": 28.60001, "lng": -81.10001, "taken_at": "2026-08-05T10:01:00Z"},
    ]
    queue = [
        {"id": photo["id"], "photo": photo, "candidates": []}
        for photo in photos
    ]
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._mobile_inat_client", lambda: InatClient())
    monkeypatch.setattr("mobile_api._review_queue_payload", lambda _service: queue)
    monkeypatch.setattr("mobile_api.ensure_observation_taxonomy", lambda *_args: None)

    result = request_species_batch_recommendation(
        ReviewBatchInput(
            groups=[ReviewBatchGroupInput(photo_ids=["photo-a", "photo-b"])]
        )
    )

    assert result["processed_photo_ids"] == ["photo-a", "photo-b"]
    assert result["grouped_count"] == 1
    assert result["individual_count"] == 0
    assert [candidate.taxon_id for _photo_id, candidate in repository.saved] == [20, 20]
    assert all(candidate.raw_payload["grouped_cv"] for _photo_id, candidate in repository.saved)
    assert storage.downloaded == ["photos/photo-a.jpg", "photos/photo-b.jpg"]


def test_mobile_review_batch_status_reports_completion_after_background_work(monkeypatch):
    class Repository:
        def list_photo_records_for_ids(self, photo_ids):
            return [
                {
                    "id": photo_id,
                    "hike_id": "hike-1",
                    "storage_path": f"photos/{photo_id}.jpg",
                    "lat": 28.6,
                    "lng": -81.1,
                    "taken_at": "2026-08-05T10:00:00Z",
                }
                for photo_id in photo_ids
            ]

        def upsert_observation(self, _hike_id, photo_id, _candidate, **_kwargs):
            return {"id": f"obs-{photo_id}", "photo_id": photo_id}

    class Storage:
        def download_file(self, _storage_path):
            return b"image"

    class InatClient:
        def validate_credentials(self):
            return None

        def identify_species(self, **_kwargs):
            return SpeciesCandidate("Species", "Species testus", 0.8, 10, {})

    repository = Repository()
    service = type("Service", (), {"repository": repository, "storage": Storage()})()
    queue = [
        {"id": "photo-a", "photo": {"id": "photo-a"}, "candidates": []},
        {"id": "photo-b", "photo": {"id": "photo-b"}, "candidates": []},
    ]
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._mobile_inat_client", lambda: InatClient())
    monkeypatch.setattr("mobile_api._review_queue_payload", lambda _service: queue)
    monkeypatch.setattr("mobile_api.ensure_observation_taxonomy", lambda *_args: None)

    tasks = BackgroundTasks()
    job = start_species_batch_recommendation(
        ReviewBatchInput(
            groups=[
                ReviewBatchGroupInput(photo_ids=["photo-a"]),
                ReviewBatchGroupInput(photo_ids=["photo-b"]),
            ]
        ),
        tasks,
    )

    assert job["state"] == "queued"
    assert job["total_photos"] == 2
    asyncio.run(tasks())

    status = get_species_batch_recommendation_status(job["job_id"])
    assert status["state"] == "completed"
    assert status["processed_photo_ids"] == ["photo-a", "photo-b"]
    assert status["current_photo_number"] == 2


def test_mobile_review_batch_skips_one_bad_photo_and_continues(monkeypatch):
    class Repository:
        def __init__(self):
            self.saved = []

        def list_photo_records_for_ids(self, photo_ids):
            return [
                {
                    "id": photo_id,
                    "hike_id": "hike-1",
                    "storage_path": f"photos/{photo_id}.jpg",
                }
                for photo_id in photo_ids
            ]

        def upsert_observation(self, _hike_id, photo_id, candidate, **_kwargs):
            self.saved.append((photo_id, candidate))
            return {"id": f"obs-{photo_id}", "photo_id": photo_id}

    class Storage:
        def download_file(self, _storage_path):
            return b"image"

    class InatClient:
        def validate_credentials(self):
            return None

        def identify_species(self, *, filename, **_kwargs):
            if filename == "photo-a.jpg":
                raise InatRequestError("no usable suggestion")
            return SpeciesCandidate("Species", "Species testus", 0.8, 10, {})

    repository = Repository()
    service = type("Service", (), {"repository": repository, "storage": Storage()})()
    queue = [
        {"id": photo_id, "photo": {"id": photo_id}, "candidates": []}
        for photo_id in ("photo-a", "photo-b")
    ]
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._mobile_inat_client", lambda: InatClient())
    monkeypatch.setattr("mobile_api._review_queue_payload", lambda _service: queue)
    monkeypatch.setattr("mobile_api.ensure_observation_taxonomy", lambda *_args: None)

    result = request_species_batch_recommendation(
        ReviewBatchInput(
            groups=[
                ReviewBatchGroupInput(photo_ids=["photo-a"]),
                ReviewBatchGroupInput(photo_ids=["photo-b"]),
            ]
        )
    )

    assert result["processed_photo_ids"] == ["photo-b"]
    assert [photo_id for photo_id, _candidate in repository.saved] == ["photo-b"]
    assert result["warnings"] == ["photo-a: no usable suggestion"]


@pytest.mark.parametrize(
    ("path", "expected_detail"),
    [
        (
            "/v1/species/review/batch-recommendation/not-a-uuid",
            "Species identification batch not found.",
        ),
        (
            "/v1/species/publish/batch/not-a-uuid",
            "iNaturalist publish batch not found.",
        ),
    ],
)
def test_malformed_job_status_id_returns_404_without_querying_durable_uuid_store(
    monkeypatch,
    path,
    expected_detail,
):
    class GuardStore(mobile_api.InMemoryMobileJobStore):
        def get(self, _job_id):
            raise AssertionError("a malformed UUID must not reach durable lookup")

        def list_recoverable(self, *, job_types=None):
            raise AssertionError("a single status lookup must not scan the queue")

    monkeypatch.setattr(mobile_api, "services", None)
    monkeypatch.setattr(mobile_api, "_local_mobile_job_store", GuardStore())
    monkeypatch.setattr(mobile_api, "_species_batch_jobs", {})
    monkeypatch.setattr(mobile_api, "_species_publish_jobs", {})
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).get(path)
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 404
    assert response.json() == {"detail": expected_detail}


def test_legacy_process_local_status_id_remains_pollable(monkeypatch):
    owner = {"subject": "subject-1", "email": "owner@example.com"}
    cached = {
        "job_id": "legacy-job-1",
        "state": "running",
        "processed_photo_ids": [],
        "warnings": [],
        "items": [],
        "owner_context": owner,
    }
    monkeypatch.setattr(mobile_api, "services", None)
    monkeypatch.setattr(mobile_api, "_species_batch_jobs", {"legacy-job-1": cached})
    monkeypatch.setattr(mobile_api, "_user_context", lambda: owner)

    status = get_species_batch_recommendation_status("legacy-job-1")

    assert status["job_id"] == "legacy-job-1"
    assert status["state"] == "running"


def test_mobile_review_batch_start_reuses_a_client_request_after_a_lost_response(monkeypatch):
    owner = {"subject": "subject-1", "email": "owner@example.com"}
    existing = {
        "job_id": "job-1",
        "state": "running",
        "total_photos": 2,
        "processed_count": 1,
        "processed_photo_ids": ["photo-a"],
        "current_photo_number": 2,
        "current_photo_id": "photo-b",
        "total_groups": 2,
        "current_group": 2,
        "grouped_count": 0,
        "individual_count": 1,
        "warnings": [],
        "error": None,
        "items": [],
        "owner_context": owner,
        "client_request_id": "request-1",
    }
    monkeypatch.setattr("mobile_api._user_context", lambda: owner)
    monkeypatch.setattr("mobile_api._species_batch_jobs", {"job-1": existing})

    result = start_species_batch_recommendation(
        ReviewBatchInput(
            groups=[ReviewBatchGroupInput(photo_ids=["photo-a"])],
            client_request_id="request-1",
        ),
        BackgroundTasks(),
    )

    assert result["job_id"] == "job-1"
    assert result["state"] == "running"
    assert "owner_context" not in result
    assert "client_request_id" not in result


def test_mobile_publish_batch_status_reports_each_group_after_background_work(monkeypatch):
    observations = [
        {
            "id": "observation-a",
            "photo_id": "photo-a",
            "status": "confirmed",
            "taxon_id": 10,
            "common_name": "Species",
            "scientific_name": "Species testus",
        },
        {
            "id": "observation-b",
            "photo_id": "photo-b",
            "status": "confirmed",
            "taxon_id": 10,
            "common_name": "Species",
            "scientific_name": "Species testus",
        },
    ]
    photos = [
        {
            "id": "photo-a",
            "hike_id": "hike-1",
            "lat": 28.6,
            "lng": -81.1,
            "taken_at": "2026-08-05T10:00:00Z",
            "public_url": "https://images.example/a.jpg",
        },
        {
            "id": "photo-b",
            "hike_id": "hike-1",
            "lat": 28.60001,
            "lng": -81.10001,
            "taken_at": "2026-08-05T10:01:00Z",
            "public_url": "https://images.example/b.jpg",
        },
    ]

    class Repository:
        def list_observations_by_ids(self, observation_ids):
            return [observation for observation in observations if observation["id"] in observation_ids]

    class InatClient:
        is_configured = True

    service = type("Service", (), {"repository": Repository()})()
    calls = []

    def fake_publish(_repository, _inat_client, records, **_kwargs):
        calls.append([observation["id"] for observation, _photo in records])
        return {"observation_id": 123, "photo_attached": True}

    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._visible_species_data", lambda _service: (observations, {photo["id"]: photo for photo in photos}, {"hike-1": {"id": "hike-1", "location_name": "Pine Loop"}}))
    monkeypatch.setattr("mobile_api._visible_hikes", lambda _repository: [{"id": "hike-1", "location_name": "Pine Loop"}])
    monkeypatch.setattr("mobile_api._mobile_inat_client", lambda: InatClient())
    monkeypatch.setattr("mobile_api.publish_observation_group", fake_publish)

    payload = PublishBatchInput(
        acknowledged_public=True,
        groups=[
            PublishBatchGroupInput(observation_ids=["observation-a"]),
            PublishBatchGroupInput(observation_ids=["observation-b"]),
        ],
        client_request_id="publish-request-1",
    )
    tasks = BackgroundTasks()
    job = start_species_publish_batch(payload, tasks)

    assert job["state"] == "queued"
    assert job["total_groups"] == 2
    assert job["total_photos"] == 2
    retry_tasks = BackgroundTasks()
    retry_job = start_species_publish_batch(payload, retry_tasks)
    assert retry_job["job_id"] == job["job_id"]
    assert retry_tasks.tasks == []
    asyncio.run(tasks())

    status = get_species_publish_batch_status(job["job_id"])
    assert status["state"] == "completed"
    assert status["posted_group_count"] == 2
    assert status["processed_photo_count"] == 2
    assert status["processed_observation_ids"] == ["observation-a", "observation-b"]
    assert calls == [["observation-a"], ["observation-b"]]


def test_inaturalist_publish_loader_reads_private_storage_directly() -> None:
    class Storage:
        def __init__(self):
            self.downloaded = []

        def download_file(self, storage_path):
            self.downloaded.append(storage_path)
            return b"private-image"

    storage = Storage()
    service = type("Service", (), {"storage": storage})()
    records = [
        (
            {"id": "observation-a"},
            {
                "id": "photo-a",
                "public_url": "https://signed.example/photo-a.jpg?token=test",
                "storage_path": "hikes/hike-1/photo-a.jpg",
            },
        )
    ]

    loader = mobile_api._stored_media_image_loader(service, records)

    assert loader is not None
    assert loader(records[0][1]["public_url"]) == b"private-image"
    assert storage.downloaded == ["hikes/hike-1/photo-a.jpg"]


def test_existing_photo_can_be_queued_for_species_review(monkeypatch):
    class Repository:
        photo_status = None

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr(
        "mobile_api._get_visible_photo",
        lambda photo_id: (service, {"id": photo_id}),
    )

    result = queue_photo_for_species_review("photo-1")

    assert result == {"queued": True}
    assert repository.photo_status == ("photo-1", "in_review")


def test_existing_photo_can_be_removed_from_species_review(monkeypatch):
    class Repository:
        photo_status = None

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr(
        "mobile_api._get_visible_photo",
        lambda photo_id: (service, {"id": photo_id, "content_type": "image/jpeg"}),
    )

    result = set_photo_species_review("photo-1", ReviewQueueInput(queued=False))

    assert result == {"queued": False}
    assert repository.photo_status == ("photo-1", "ready")


def test_known_species_can_be_assigned_to_an_untagged_photo(monkeypatch):
    class Repository:
        created = None
        photo_status = None

        def list_observations_for_photo_ids(self, _photo_ids):
            return []

        def list_observations_by_ids(self, observation_ids):
            if observation_ids == ["observation-source"]:
                return [{"raw_response_json": {"taxon_enrichment": {"rank": "species"}}}]
            assert observation_ids == ["observation-new"]
            return [{**self.created, "id": "observation-new", "raw_response_json": self.created["raw_payload"]}]

        def create_manual_observation(self, **kwargs):
            self.created = kwargs
            return {**kwargs, "id": "observation-new"}

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    photo = {
        "id": "photo-1",
        "hike_id": "hike-1",
        "content_type": "image/jpeg",
        "owner_email": "hiker@example.com",
    }
    monkeypatch.setattr("mobile_api._get_visible_photo", lambda _photo_id: (service, photo))
    monkeypatch.setattr("mobile_api.ensure_observation_taxonomy", lambda *_args: True)
    monkeypatch.setattr(
        "mobile_api._visible_species_data",
        lambda _service: (
            [
                {
                    "id": "observation-source",
                    "taxon_id": 123,
                    "common_name": "Gopher tortoise",
                    "scientific_name": "Gopherus polyphemus",
                    "status": "confirmed",
                }
            ],
            {},
            {},
        ),
    )

    result = assign_known_species_to_photo(
        "photo-1",
        KnownSpeciesInput(
            taxon_id=123,
            common_name="Gopher tortoise",
            scientific_name="Gopherus polyphemus",
        ),
    )

    assert repository.created["source"] == "known_species"
    assert repository.created["status"] == "confirmed"
    assert repository.created["is_primary"] is True
    assert repository.created["raw_payload"]["known_species_assignment"]["source_observation_id"] == "observation-source"
    assert repository.created["raw_payload"]["taxon_enrichment"] == {"rank": "species"}
    assert repository.photo_status == ("photo-1", "ready")
    assert result["species"][0]["common_name"] == "Gopher tortoise"


def test_known_species_assignment_is_idempotent_after_sync_retry(monkeypatch):
    existing = {
        "id": "observation-existing",
        "photo_id": "photo-1",
        "taxon_id": 123,
        "common_name": "Gopher tortoise",
        "scientific_name": "Gopherus polyphemus",
        "status": "confirmed",
        "is_primary": True,
    }

    class Repository:
        photo_status = None

        def list_observations_for_photo_ids(self, _photo_ids):
            return [existing]

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr(
        "mobile_api._get_visible_photo",
        lambda _photo_id: (service, {"id": "photo-1", "content_type": "image/jpeg"}),
    )

    result = assign_known_species_to_photo(
        "photo-1",
        KnownSpeciesInput(taxon_id=123, common_name="Gopher tortoise"),
    )

    assert repository.photo_status == ("photo-1", "ready")
    assert result["species"][0]["common_name"] == "Gopher tortoise"


def test_species_tag_can_be_replaced_with_a_manual_id(monkeypatch):
    class Repository:
        created = None
        photo_status = None

        def list_observations_for_photo_ids(self, _photo_ids):
            return []

        def list_observations_by_ids(self, observation_ids):
            assert observation_ids == ["observation-new"]
            return [{**self.created, "id": "observation-new", "raw_response_json": self.created["raw_payload"]}]

        def create_manual_observation(self, **kwargs):
            self.created = kwargs
            return {**kwargs, "id": "observation-new"}

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    photo = {"id": "photo-1", "hike_id": "hike-1", "content_type": "image/jpeg"}
    monkeypatch.setattr("mobile_api._get_visible_photo", lambda _photo_id: (service, photo))
    monkeypatch.setattr("mobile_api._visible_species_data", lambda _service: ([], {}, {}))

    result = assign_known_species_to_photo(
        "photo-1",
        KnownSpeciesInput(common_name="A species I entered", scientific_name="Mystery species"),
    )

    assert repository.created["source"] == "manual_override"
    assert repository.created["common_name"] == "A species I entered"
    assert repository.created["scientific_name"] == "Mystery species"
    assert repository.photo_status == ("photo-1", "ready")
    assert result["species"][0]["common_name"] == "A species I entered"


def test_species_tag_can_be_removed_from_a_photo(monkeypatch):
    class Repository:
        deleted = None
        photo_status = None

        def list_observations_for_photo_ids(self, _photo_ids):
            return [{
                "id": "observation-1",
                "photo_id": "photo-1",
                "common_name": "Wrong species",
                "is_primary": True,
            }]

        def delete_observations(self, observation_ids):
            self.deleted = observation_ids

        def update_photo_processing_status(self, photo_id, status):
            self.photo_status = (photo_id, status)

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr(
        "mobile_api._get_visible_photo",
        lambda _photo_id: (service, {"id": "photo-1", "content_type": "image/jpeg"}),
    )

    result = assign_known_species_to_photo("photo-1", KnownSpeciesInput(action="remove"))

    assert repository.deleted == ["observation-1"]
    assert repository.photo_status == ("photo-1", "ready")
    assert result["species"] == []


def test_hike_cover_can_be_selected_from_the_same_hike(monkeypatch):
    hike_id = "11111111-1111-4111-8111-111111111111"
    photo_id = "22222222-2222-4222-8222-222222222222"

    class Repository:
        selected_cover = None

        def update_hike_cover_photo(self, updated_hike_id, updated_photo_id):
            self.selected_cover = (updated_hike_id, updated_photo_id)
            return {"id": updated_hike_id, "title": "Pine Loop", "cover_photo_id": updated_photo_id}

        def list_photos(self, _hike_id):
            return [{"id": photo_id, "hike_id": hike_id, "public_url": "https://img/cover.jpg"}]

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_hike", lambda _repository, _hike_id: {"id": hike_id})
    monkeypatch.setattr(
        "mobile_api._get_visible_photo",
        lambda _photo_id: (service, {"id": photo_id, "hike_id": hike_id}),
    )

    result = update_hike_cover(hike_id, CoverPhotoInput(photo_id=photo_id))

    assert repository.selected_cover == (hike_id, photo_id)
    assert result["cover_photo_id"] == photo_id
    assert result["cover_url"] == "https://img/cover.jpg"


def test_explicit_hike_cover_never_falls_back_to_a_different_photo():
    payload = _hike_payload(
        {"id": "hike-1", "cover_photo_id": "selected-photo"},
        photos=[
            {
                "id": "latest-photo",
                "public_url": "https://img/latest.jpg",
                "taken_at": "2026-08-10T12:00:00Z",
            }
        ],
    )

    assert payload["cover_photo_id"] == "selected-photo"
    assert payload["cover_url"] == ""


def test_lightweight_hike_header_resolves_the_selected_cover(monkeypatch):
    hike_id = "11111111-1111-4111-8111-111111111111"
    photo_id = "22222222-2222-4222-8222-222222222222"

    class Repository:
        def list_photo_records_for_ids(self, photo_ids):
            assert photo_ids == [photo_id]
            return [{"id": photo_id, "hike_id": hike_id, "public_url": "https://img/selected.jpg"}]

        def get_hike_route_import(self, _hike_id):
            return None

        def list_field_marks(self, _hike_id):
            return []

        def get_hike_weather_snapshot(self, _hike_id):
            return None

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._get_visible_hike",
        lambda _repository, _hike_id: {"id": hike_id, "cover_photo_id": photo_id},
    )

    payload = get_hike(hike_id, include_photos=False, include_route=False)

    assert payload["cover_photo_id"] == photo_id
    assert payload["cover_url"] == "https://img/selected.jpg"


def test_everyday_journal_includes_standalone_photos_and_species(monkeypatch):
    photo = {
        "id": "photo-1",
        "hike_id": None,
        "public_url": "https://img/everyday.jpg",
        "taken_at": "2026-07-30T14:00:00Z",
        "created_at": "2026-07-30T14:05:00Z",
    }

    class Repository:
        def list_observations_for_photo_ids(self, photo_ids):
            assert photo_ids == ["photo-1"]
            return [
                {
                    "photo_id": "photo-1",
                    "status": "confirmed",
                    "taxon_id": 123,
                    "common_name": "Gopher tortoise",
                }
            ]

    service = type("Service", (), {"repository": Repository()})()
    monkeypatch.setattr("mobile_api._visible_standalone_photos", lambda _service: [photo])
    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {"mode": "local-dev", "email": None, "subject": None, "auth_configured": False},
    )

    payload = _standalone_hike_payload(service, include_details=True)

    assert payload["id"] == "everyday"
    assert payload["is_standalone"] is True
    assert payload["photo_count"] == 1
    assert payload["species_count"] == 1
    assert payload["cover_url"] == "https://img/everyday.jpg"
    assert payload["photos"][0]["species"][0]["common_name"] == "Gopher tortoise"


def test_discovery_area_endpoint_returns_coordinate_backed_locations(monkeypatch):
    repository = type(
        "Repository",
        (),
        {
            "list_hike_locations": lambda _self: [
                {"id": "area-1", "name": "Alafia Scrub Preserve", "lat": 27.86, "lng": -82.34}
            ]
        },
    )()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)

    result = list_discovery_areas("alafia")

    assert result[0]["id"] == "area-1"


def test_saved_discovery_area_uses_direct_place_read(monkeypatch):
    class Repository:
        def get_hike_location(self, location_id):
            assert location_id == "area-1"
            return {"id": "area-1", "name": "Wetland", "slug": "wetland", "lat": 28.1, "lng": -82.2}

        def list_hike_locations(self):
            raise AssertionError("The nationwide place library must not be fetched")

    monkeypatch.setattr("mobile_api._user_context", lambda: {"mode": "local-dev"})
    service = type("Service", (), {"repository": Repository()})()

    area = mobile_api._resolve_visible_discovery_area(service, "area-1")

    assert area["id"] == "area-1"
    assert area["lat"] == 28.1


def test_missing_discovery_area_does_not_scan_place_library(monkeypatch):
    class Repository:
        def get_hike_location(self, location_id):
            assert location_id == "missing"
            return None

        def list_hike_locations(self):
            raise AssertionError("The nationwide place library must not be fetched")

    service = type("Service", (), {"repository": Repository()})()

    with pytest.raises(ValueError, match="Choose a saved area"):
        mobile_api._resolve_visible_discovery_area(service, "missing")


def test_place_profile_endpoint_allows_planning_before_a_recorded_visit(monkeypatch):
    repository = type(
        "Repository",
        (),
        {
            "get_hike_location": lambda _self, _location_id: {
                "id": "area-1",
                "name": "Unvisited Preserve",
                "lat": 28.1,
                "lng": -81.2,
            },
            "list_hike_locations": lambda _self: [
                {
                    "id": "area-1",
                    "name": "Unvisited Preserve",
                    "lat": 28.1,
                    "lng": -81.2,
                }
            ],
        },
    )()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._place_profile_data", lambda _service, _location_id: ([], []))

    result = get_place_profile("area-1")

    assert result["summary"]["outing_count"] == 0
    assert result["location"]["lat"] == 28.1
    assert result["visits"] == []


def test_place_profile_keeps_archived_outings_in_the_historical_record(monkeypatch):
    class Repository:
        def get_hike_location(self, _location_id):
            return {
                "id": "area-1",
                "name": "Oak Flat",
                "lat": 28.1,
                "lng": -81.2,
            }

        def list_hike_locations(self):
            return [self.get_hike_location("area-1")]

        def list_hike_route_imports(self):
            return [{
                "hike_id": "hike-archived",
                "track_geojson": {
                    "type": "LineString",
                    "coordinates": [[-82.0, 28.0], [-81.9, 28.1]],
                },
            }]

        def list_photos(self, _hike_id):
            return []

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._visible_hikes",
        lambda _repository: [
            {
                "id": "hike-archived",
                "title": "Earlier visit",
                "hike_date": "2025-08-01",
                "distance_miles": 3.2,
                "is_archived": True,
                "location_tags": [{"id": "area-1"}],
            }
        ],
    )
    monkeypatch.setattr("mobile_api._dated_visible_observations", lambda _service: [])

    result = get_place_profile("area-1")

    assert result["summary"]["outing_count"] == 1
    assert result["visits"][0]["hike_id"] == "hike-archived"
    assert result["routes"][0]["hike_id"] == "hike-archived"
    assert result["routes"][0]["route_segments"] == [[
        {"lat": 28.0, "lng": -82.0},
        {"lat": 28.1, "lng": -81.9},
    ]]


def test_place_profile_data_scopes_reads_to_selected_place(monkeypatch):
    calls = []

    class Repository:
        def list_hike_location_tags_for_location(self, location_id):
            calls.append(("tags", location_id))
            return [{"hike_id": "hike-1"}]

        def list_hikes_by_ids(self, hike_ids):
            calls.append(("hikes", hike_ids))
            return [{"id": "hike-1", "title": "Oak Flat", "hike_date": "2026-08-16"}]

        def list_hike_route_imports(self):
            calls.append(("routes",))
            return []

        def list_photos_for_hike_ids(self, hike_ids):
            calls.append(("photos", hike_ids))
            return [{"id": "photo-1", "hike_id": "hike-1", "public_url": "cover.jpg"}]

        def list_lightweight_observations(self, *, hike_ids, status):
            calls.append(("observations", hike_ids, status))
            return [{
                "id": "observation-1",
                "hike_id": "hike-1",
                "photo_id": "photo-1",
                "status": "confirmed",
                "taxon_id": 1,
                "common_name": "Oak",
                "scientific_name": "Quercus alba",
                "iconic_taxon_name": "Plantae",
            }]

    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {"mode": "local-dev", "subject": None, "email": None},
    )

    hikes, observations = mobile_api._place_profile_data(
        type("Service", (), {"repository": Repository()})(),
        "place-1",
    )

    assert [hike["id"] for hike in hikes] == ["hike-1"]
    assert observations[0]["reference_photo_url"] == "cover.jpg"
    assert calls == [
        ("tags", "place-1"),
        ("hikes", ["hike-1"]),
        ("routes",),
        ("photos", ["hike-1"]),
        ("observations", ["hike-1"], "confirmed"),
    ]


def test_native_hike_locations_returns_imported_library(monkeypatch):
    repository = type(
        "Repository",
        (),
        {
            "list_hike_locations": lambda _self: [
                {
                    "id": "location-1",
                    "name": "Alafia Scrub Preserve",
                    "lat": 27.8609,
                    "lng": -82.3359,
                },
                {"id": "", "name": "Ignored"},
            ]
        },
    )()
    monkeypatch.setattr(
        "mobile_api.get_services",
        lambda: type("Service", (), {"repository": repository})(),
    )

    assert list_hike_locations() == [
        {
            "id": "location-1",
            "name": "Alafia Scrub Preserve",
            "lat": 27.8609,
            "lng": -82.3359,
        },
    ]


def test_native_hike_locations_returns_selected_state_and_personal_places(monkeypatch):
    repository = type(
        "Repository",
        (),
        {
            "list_hike_locations": lambda _self: [
                {
                    "id": "florida-1",
                    "name": "Florida Trail",
                    "state": "FL",
                    "lat": 28.0,
                    "lng": -82.0,
                },
                {
                    "id": "maine-1",
                    "name": "Acadia Loop",
                    "state": "ME",
                    "lat": 44.0,
                    "lng": -68.0,
                },
                {
                    "id": "personal-1",
                    "name": "Family Woods",
                    "owner_subject": "person-1",
                    "lat": 43.0,
                    "lng": -70.0,
                },
            ]
        },
    )()
    monkeypatch.setattr(
        "mobile_api.get_services",
        lambda: type("Service", (), {"repository": repository})(),
    )
    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {"mode": "google", "subject": "person-1", "email": "hiker@example.com"},
    )

    assert list_hike_locations("me") == [
        {
            "id": "maine-1",
            "name": "Acadia Loop",
            "lat": 44.0,
            "lng": -68.0,
            "state": "ME",
        },
        {
            "id": "personal-1",
            "name": "Family Woods",
            "lat": 43.0,
            "lng": -70.0,
            "is_user_place": True,
        },
    ]


def test_native_hike_locations_queries_only_requested_state_and_owner(monkeypatch):
    calls = []

    class Repository:
        def list_hike_locations(self):
            raise AssertionError("The nationwide place library must not be fetched")

        def list_mobile_hike_locations_for_state(self, state_code, **kwargs):
            calls.append((state_code, kwargs))
            return [
                {"id": "maine", "name": "Acadia", "state": "ME", "lat": 44, "lng": -68},
                {"id": "other", "name": "Private", "owner_subject": "someone-else"},
                {"id": "mine", "name": "Family Woods", "owner_subject": "person-1"},
            ]

    monkeypatch.setattr("mobile_api.get_services", lambda: type("Service", (), {"repository": Repository()})())
    monkeypatch.setattr("mobile_api._user_context", lambda: {
        "mode": "google", "subject": "person-1", "email": "hiker@example.com",
    })

    result = list_hike_locations("ME")

    assert [location["id"] for location in result] == ["maine", "mine"]
    assert calls == [("ME", {
        "include_legacy_florida": False,
        "owner_subject": "person-1",
        "owner_email": "hiker@example.com",
    })]


def test_visible_hikes_resolve_only_tagged_locations_and_canonical_alias(monkeypatch):
    calls = []

    class Repository:
        def list_hikes(self):
            return [{"id": "hike-1", "title": "Black Bear"}]

        def list_hike_location_tags_for_hike_ids(self, hike_ids):
            calls.append(("tags", hike_ids))
            return [{"hike_id": "hike-1", "location_id": "alias", "is_primary": True}]

        def list_hike_locations_by_ids(self, location_ids):
            calls.append(("ids", location_ids))
            return [{"id": "alias", "name": "Black Bear Loop", "slug": "black-bear-wilderness-loop"}]

        def list_hike_locations_by_slugs(self, slugs):
            calls.append(("slugs", slugs))
            return [{"id": "canonical", "name": "Black Bear Wilderness Area", "slug": "black-bear-wilderness-area"}]

        def list_hike_locations(self):
            raise AssertionError("The nationwide place library must not be fetched")

    monkeypatch.setattr("mobile_api._user_context", lambda: {"mode": "local-dev"})
    mobile_api._visible_hikes_cache.clear()
    try:
        hikes = mobile_api._visible_hikes(Repository())
    finally:
        mobile_api._visible_hikes_cache.clear()

    tag = hikes[0]["location_tags"][0]
    assert tag["id"] == "canonical"
    assert tag["name"] == "Black Bear Wilderness Area"
    assert tag["is_primary"] is True
    assert calls == [
        ("tags", ["hike-1"]),
        ("ids", ["alias"]),
        ("slugs", ["black-bear-wilderness-area"]),
    ]


def test_native_hike_locations_rejects_non_state_code():
    with pytest.raises(HTTPException) as error:
        list_hike_locations("XX")

    assert error.value.status_code == 422


def test_create_hike_correlates_selected_imported_location(monkeypatch):
    location_id = "22222222-2222-4222-8222-222222222222"

    class Repository:
        location_tags = None
        created_draft = None

        def create_hike(self, draft, hike_id=None):
            assert draft.location_name == "Alafia Scrub Preserve"
            self.created_draft = draft
            return {
                "id": "11111111-1111-4111-8111-111111111111",
                "title": draft.title,
                "hike_date": draft.hike_date,
                "distance_miles": draft.distance_miles,
                "location_name": draft.location_name,
                "notes": draft.notes,
            }

        def list_hike_locations(self):
            return [{"id": location_id, "name": "Alafia Scrub Preserve"}]

        def set_hike_location_tags(self, hike_id, location_ids):
            self.location_tags = (hike_id, location_ids)

    repository = Repository()
    monkeypatch.setattr(
        "mobile_api.get_services",
        lambda: type("Service", (), {"repository": repository})(),
    )
    monkeypatch.setattr(
        "mobile_api._user_context",
        lambda: {
            "mode": "google",
            "user_id": "11111111-1111-4111-8111-111111111111",
            "subject": "google-subject-1",
            "email": "hiker@example.com",
        },
    )
    monkeypatch.setattr("mobile_api._invalidate_species_data_cache", lambda: None)

    result = create_hike(
        HikeInput(
            title="Scrub loop",
            hike_date="2026-07-31",
            location_name="Alafia Scrub Preserve",
            location_id=location_id,
        )
    )

    assert result["location_name"] == "Alafia Scrub Preserve"
    assert repository.location_tags == (result["id"], [location_id])
    assert repository.created_draft.owner_user_id == "11111111-1111-4111-8111-111111111111"
    assert repository.created_draft.owner_subject == "google-subject-1"
    assert repository.created_draft.owner_email == "hiker@example.com"
    assert mobile_api.EXISTING_MOBILE_ENTITLEMENT_ENFORCEMENT_ENABLED is False


def test_selected_hike_location_write_avoids_nationwide_scan(monkeypatch):
    class Repository:
        tags = None

        def list_hike_locations_by_ids(self, location_ids):
            assert location_ids == ["selected"]
            return [{"id": "selected", "name": "Local preserve", "slug": "local-preserve"}]

        def list_hike_locations_by_slugs(self, slugs):
            assert slugs == []
            return []

        def list_hike_locations(self):
            raise AssertionError("The nationwide place library must not be fetched")

        def set_hike_location_tags(self, hike_id, location_ids):
            self.tags = (hike_id, location_ids)

    repository = Repository()
    monkeypatch.setattr("mobile_api._user_context", lambda: {"mode": "local-dev"})

    mobile_api._sync_hike_location_tags(
        repository,
        {"id": "hike-1"},
        HikeInput(title="Walk", hike_date="2026-09-30", location_id="selected"),
    )

    assert repository.tags == ("hike-1", ["selected"])


def test_unknown_selected_hike_location_write_does_not_scan_library(monkeypatch):
    class Repository:
        tags = None

        def list_hike_locations_by_ids(self, location_ids):
            assert location_ids == ["unknown"]
            return []

        def list_hike_locations(self):
            raise AssertionError("The nationwide place library must not be fetched")

        def set_hike_location_tags(self, hike_id, location_ids):
            self.tags = (hike_id, location_ids)

    repository = Repository()
    monkeypatch.setattr("mobile_api._user_context", lambda: {"mode": "local-dev"})

    mobile_api._sync_hike_location_tags(
        repository,
        {"id": "hike-1"},
        HikeInput(title="Walk", hike_date="2026-09-30", location_id="unknown"),
    )

    assert repository.tags == ("hike-1", [])


def test_current_location_discovery_rounds_coordinates_before_query(monkeypatch):
    captured = {}
    repository = object()
    service_container = type("Service", (), {"repository": repository})()

    class Discovery:
        def __init__(self, _repository):
            pass

        def nearby(self, **kwargs):
            captured.update(kwargs)
            return {"taxa": [], "progress": {"collected_count": 0, "total_count": 0}}

    monkeypatch.setattr("mobile_api.get_services", lambda: service_container)
    monkeypatch.setattr("mobile_api.SpeciesDiscoveryService", Discovery)
    monkeypatch.setattr("mobile_api._discovery_collection_data", lambda _service: ([], {}))

    get_nearby_species(
        area_id=None,
        target_date=__import__("datetime").date(2026, 7, 26),
        radius_km=10,
        iconic_taxon=None,
        lat=28.12345,
        lng=-82.67891,
        area_name="Current area",
        limit=50,
    )

    assert captured["area"]["lat"] == 28.12
    assert captured["area"]["lng"] == -82.68
    assert captured["limit"] == 50


def test_current_location_endpoint_parses_android_discovery_query(monkeypatch):
    captured = {}
    repository = object()
    service_container = type("Service", (), {"repository": repository})()

    class Discovery:
        def __init__(self, _repository):
            pass

        def nearby(self, **kwargs):
            captured.update(kwargs)
            return {"taxa": [], "progress": {"collected_count": 0, "total_count": 0}}

    monkeypatch.setattr("mobile_api.get_services", lambda: service_container)
    monkeypatch.setattr("mobile_api.SpeciesDiscoveryService", Discovery)
    monkeypatch.setattr("mobile_api._discovery_collection_data", lambda _service: ([], {}))
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        for limit in ("50", "100"):
            response = TestClient(app).get(
                "/v1/discovery/nearby",
                params={
                    "date": "2026-07-27",
                    "radius_km": "10",
                    "lat": "28.12345",
                    "lng": "-82.67891",
                    "area_name": "Current area",
                    "limit": limit,
                },
            )

            assert response.status_code == 200
            assert captured["radius_km"] == 10
            assert captured["limit"] == int(limit)
            assert captured["area"]["lat"] == 28.12
            assert captured["area"]["lng"] == -82.68
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)


def test_create_species_quest_uses_current_search_coordinates_without_saved_area(monkeypatch):
    captured = {}

    class Repository:
        def create_species_quest(self, payload, taxa):
            captured["payload"] = payload
            captured["taxa"] = taxa
            return {"id": "quest-1", "taxa": taxa}

    repository = Repository()
    service_container = type("Service", (), {"repository": repository})()

    class Discovery:
        def __init__(self, received_repository):
            assert received_repository is repository

        def nearby(self, **_kwargs):
            return {
                "period": {"label": "Late July", "months": [6, 7, 8]},
                "filters": {"iconic_taxon": None},
                "taxa": [{"taxon_id": 1}],
            }

        def quest_payload(self, quest, **_kwargs):
            return quest

    monkeypatch.setattr("mobile_api.get_services", lambda: service_container)
    monkeypatch.setattr("mobile_api._user_context", lambda: {"subject": None, "email": None})
    monkeypatch.setattr("mobile_api._discovery_collection_data", lambda _service: ([], {}))
    monkeypatch.setattr("mobile_api.SpeciesDiscoveryService", Discovery)

    result = create_species_quest(
        SpeciesQuestInput(
            area_name="Current location",
            lat=28.12345,
            lng=-82.67891,
            target_date=date(2026, 7, 31),
        )
    )

    assert result["id"] == "quest-1"
    assert captured["payload"]["location_id"] is None
    assert captured["payload"]["area_name"] == "Current location"
    assert captured["payload"]["lat"] == 28.123
    assert captured["payload"]["lng"] == -82.679


def test_nearby_sightings_endpoint_accepts_the_current_result_context(monkeypatch):
    captured = {}
    repository = object()
    service_container = type("Service", (), {"repository": repository})()

    class Discovery:
        def __init__(self, received_repository):
            assert received_repository is repository

        def nearby_sightings_payload(self, **kwargs):
            captured.update(kwargs)
            return {"mapped_count": 1, "sightings": [{"id": "obs-1"}]}

    monkeypatch.setattr("mobile_api.get_services", lambda: service_container)
    monkeypatch.setattr("mobile_api.SpeciesDiscoveryService", Discovery)

    result = get_nearby_species_sightings(
        taxon_id=163916,
        area_id=None,
        target_date=__import__("datetime").date(2026, 7, 28),
        radius_km=10,
        lat=28.12345,
        lng=-82.67891,
        area_name="Current area",
    )

    assert result["mapped_count"] == 1
    assert captured["area"]["lat"] == 28.12
    assert captured["area"]["lng"] == -82.68
    assert captured["taxon_id"] == 163916

    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).get(
            "/v1/discovery/nearby/sightings",
            params={
                "taxon_id": "163916",
                "date": "2026-07-28",
                "radius_km": "10",
                "lat": "28.12345",
                "lng": "-82.67891",
                "area_name": "Current area",
            },
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 200
    assert response.json()["sightings"] == [{"id": "obs-1"}]


def test_nearby_endpoint_rejects_unsupported_radius_after_query_parsing():
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).get(
            "/v1/discovery/nearby",
            params={
                "date": "2026-07-27",
                "radius_km": "7",
                "lat": "28.12",
                "lng": "-82.68",
            },
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 422
    assert response.json()["detail"] == "Radius must be one of (5, 10, 25)."


def test_nearby_endpoint_rejects_unsupported_limit_after_query_parsing():
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).get(
            "/v1/discovery/nearby",
            params={
                "date": "2026-07-27",
                "radius_km": "10",
                "lat": "28.12",
                "lng": "-82.68",
                "limit": "75",
            },
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 422
    assert response.json()["detail"] == "Species limit must be one of (50, 100)."


def test_delete_species_quest_checks_visibility_then_deletes(monkeypatch):
    class Repository:
        deleted = None

        def delete_species_quest(self, quest_id):
            self.deleted = quest_id

    repository = Repository()
    service = type("Service", (), {"repository": repository})()
    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr(
        "mobile_api._get_visible_quest",
        lambda _service, quest_id: {"id": quest_id, "title": "Wetland birds"},
    )

    result = delete_species_quest("quest-1")

    assert result == {"deleted": True, "id": "quest-1"}
    assert repository.deleted == "quest-1"


def test_create_species_quest_converts_target_save_failure_to_service_error(monkeypatch):
    class Repository:
        def list_hike_locations(self):
            return [{"id": "area-1", "name": "Wetland", "lat": 28.1, "lng": -82.2}]

        def create_species_quest(self, _payload, _taxa):
            raise RuntimeError("Field Quest targets could not be saved.")

    repository = Repository()
    service_container = type("Service", (), {"repository": repository})()

    class Discovery:
        def __init__(self, received_repository):
            assert received_repository is repository

        def resolve_area(self, _repository, area_id, *, locations=None):
            assert area_id == "area-1"
            assert len(locations) == 1
            assert {key: locations[0][key] for key in ("id", "name", "lat", "lng")} == {
                "id": "area-1", "name": "Wetland", "lat": 28.1, "lng": -82.2,
            }
            return {"id": "area-1", "name": "Wetland", "lat": 28.1, "lng": -82.2}

        def nearby(self, **_kwargs):
            return {
                "period": {"label": "Late July", "months": [6, 7, 8]},
                "filters": {"iconic_taxon": None},
                "taxa": [{"taxon_id": 1}],
            }

    monkeypatch.setattr("mobile_api.get_services", lambda: service_container)
    monkeypatch.setattr("mobile_api._user_context", lambda: {"subject": None, "email": None})
    monkeypatch.setattr("mobile_api._discovery_collection_data", lambda _service: ([], {}))
    monkeypatch.setattr("mobile_api.SpeciesDiscoveryService", Discovery)

    with pytest.raises(HTTPException) as error:
        create_species_quest(SpeciesQuestInput(area_id="area-1", target_date=date(2026, 7, 31)))

    assert error.value.status_code == 503
    assert error.value.detail == "Field Quest targets could not be saved."


def test_quest_sightings_endpoint_checks_quest_visibility_and_species(monkeypatch):
    captured = {}
    repository = object()
    service = type("Service", (), {"repository": repository})()
    quest = {
        "id": "quest-1",
        "taxa": [{"taxon_id": 163916, "common_name": "Alligator lily"}],
    }

    class Discovery:
        def __init__(self, received_repository):
            assert received_repository is repository

        def quest_sightings_payload(self, received_quest, *, taxon_id):
            captured["quest"] = received_quest
            captured["taxon_id"] = taxon_id
            return {"mapped_count": 1, "sightings": [{"id": "obs-1"}]}

    monkeypatch.setattr("mobile_api.get_services", lambda: service)
    monkeypatch.setattr("mobile_api._get_visible_quest", lambda _service, _quest_id: quest)
    monkeypatch.setattr("mobile_api.SpeciesDiscoveryService", Discovery)

    result = get_species_quest_sightings("quest-1", taxon_id=163916)

    assert result["mapped_count"] == 1
    assert captured == {"quest": quest, "taxon_id": 163916}
    app.dependency_overrides[require_mobile_key] = lambda: None
    try:
        response = TestClient(app).get(
            "/v1/discovery/quests/quest-1/sightings",
            params={"taxon_id": "163916"},
        )
    finally:
        app.dependency_overrides.pop(require_mobile_key, None)

    assert response.status_code == 200
    assert response.json()["sightings"] == [{"id": "obs-1"}]


def test_mobile_review_can_request_and_save_an_inaturalist_recommendation(monkeypatch):
    class Repository:
        saved = None

        def upsert_observation(self, hike_id, photo_id, candidate, **kwargs):
            self.saved = (hike_id, photo_id, candidate, kwargs)

    repository = Repository()
    service = type("Service", (), {"repository": repository, "storage": object()})()
    photo = {
        "id": "photo-1",
        "hike_id": "hike-1",
        "processing_status": "in_review",
        "storage_path": "hikes/hike-1/photo-1.jpg",
        "lat": 28.7,
        "lng": -81.2,
        "taken_at": "2026-07-20T09:15:00",
        "owner_subject": "subject-1",
        "owner_email": "owner@example.com",
    }

    class InatClient:
        def score_species_candidates(self, **kwargs):
            assert kwargs["image_bytes"] == b"field-photo"
            assert kwargs["lat"] == 28.7
            assert kwargs["lng"] == -81.2
            assert kwargs["observed_on"].date().isoformat() == "2026-07-20"
            return [
                SpeciesCandidate(
                    taxon_id=42,
                    common_name="Gopher Tortoise",
                    scientific_name="Gopherus polyphemus",
                    confidence=0.91,
                    raw_payload={"results": []},
                )
            ], {"results": []}

    monkeypatch.setattr("mobile_api._get_visible_photo", lambda _photo_id: (service, photo))
    monkeypatch.setattr("mobile_api._download_photo_for_cv", lambda _svc, _photo: b"field-photo")
    monkeypatch.setattr("mobile_api._mobile_inat_client", InatClient)
    monkeypatch.setattr(
        "mobile_api._review_queue_payload",
        lambda _service: [{"id": "photo-1", "candidates": [{"taxon_id": 42}]}],
    )

    result = request_species_recommendation("photo-1")

    assert result["id"] == "photo-1"
    assert repository.saved[0:2] == ("hike-1", "photo-1")
    assert repository.saved[2].taxon_id == 42
    assert repository.saved[3] == {"owner_subject": "subject-1", "owner_email": "owner@example.com"}


def test_mobile_recommendation_starts_review_for_an_unqueued_photo(monkeypatch):
    class Repository:
        def __init__(self):
            self.status_updates = []

        def update_photo_processing_status(self, photo_id, status):
            self.status_updates.append((photo_id, status))

        def upsert_observation(self, *_args, **_kwargs):
            return None

    repository = Repository()
    service = type("Service", (), {"repository": repository, "storage": object()})()
    photo = {"id": "photo-2", "hike_id": "everyday", "processing_status": "ready"}
    candidate = SpeciesCandidate(
        taxon_id=42,
        common_name="Gopher Tortoise",
        scientific_name="Gopherus polyphemus",
        confidence=0.91,
        raw_payload={},
    )

    class InatClient:
        def score_species_candidates(self, **_kwargs):
            return [candidate], {"results": []}

    monkeypatch.setattr("mobile_api._get_visible_photo", lambda _photo_id: (service, photo))
    monkeypatch.setattr("mobile_api._download_photo_for_cv", lambda _svc, _photo: b"field-photo")
    monkeypatch.setattr("mobile_api._mobile_inat_client", InatClient)
    monkeypatch.setattr("mobile_api._review_queue_payload", lambda _service: [{"id": "photo-2"}])

    assert request_species_recommendation("photo-2")["id"] == "photo-2"
    assert repository.status_updates == [("photo-2", "in_review")]


def test_species_detail_queries_only_matching_species_and_signs_only_visible_photos(monkeypatch):
    from types import SimpleNamespace

    import mobile_api

    owner = {"mode": "google", "auth_configured": True, "user_id": "mine", "subject": "legacy-mine", "email": "me@example.test"}
    shared_fields = {"status": "confirmed", "scientific_name": "Example plant", "common_name": "Example plant"}
    observations = [
        {**shared_fields, "id": "mine-1", "taxon_id": 42, "photo_id": "photo-1", "hike_id": "my-hike"},
        {**shared_fields, "id": "mine-2", "taxon_id": 43, "species_taxon_id": 42, "photo_id": "photo-2",
         "hike_id": None, "owner_subject": "legacy-mine", "rank": "variety"},
        {**shared_fields, "id": "unrelated", "taxon_id": 42, "species_taxon_id": 71,
         "photo_id": "unrelated-photo", "hike_id": "my-hike"},
        {**shared_fields, "id": "unconfirmed", "taxon_id": 42, "photo_id": "unconfirmed-photo", "hike_id": "my-hike",
         "status": "pending"},
        {**shared_fields, "id": "other-hike", "taxon_id": 42, "photo_id": "foreign-photo", "hike_id": "private-hike"},
        {**shared_fields, "id": "other-standalone", "taxon_id": 42, "photo_id": "private-standalone",
         "owner_subject": "someone-else"},
        {**shared_fields, "id": "moved-photo", "taxon_id": 42, "photo_id": "moved", "hike_id": "my-hike"},
    ]
    photos = [
        {"id": "photo-1", "hike_id": "my-hike", "taken_at": "2026-11-10", "public_url": "photo-1.jpg"},
        {"id": "photo-2", "owner_user_id": "mine", "taken_at": "2026-11-12", "public_url": "photo-2.jpg"},
        {"id": "foreign-photo", "hike_id": "private-hike"},
        {"id": "moved", "hike_id": "private-hike"},
    ]

    def read_photos(ids, *, decorate):
        assert ids == ["photo-1", "photo-2", "foreign-photo", "moved"]
        assert not decorate
        return photos

    def read_hikes(ids):
        assert ids == ["my-hike", "private-hike"]
        return [
            {"id": "my-hike", "owner_user_id": "mine", "title": "Local hike", "location_name": "Orange Trail"},
            {"id": "private-hike", "owner_user_id": "someone-else", "owner_subject": "legacy-mine"},
        ]

    def sign(rows):
        assert [row["id"] for row in rows] == ["photo-1", "photo-2"]
        return [{**row, "public_url": f"https://example.test/{row['public_url']}"} for row in rows]

    def read_annotations(ids):
        assert ids == ["mine-1", "mine-2"]
        return [{"observation_id": "mine-1", "category": "phenophase", "code": "flowering"}]

    requested = []
    repository = SimpleNamespace(
        list_mobile_species_detail_observations=lambda group_id: requested.append(group_id) or observations,
        list_mobile_photo_records_for_ids=read_photos,
        list_hikes_by_ids=read_hikes,
        decorate_media_rows=sign,
        list_observation_annotations=read_annotations,
        list_identification_events=lambda ids: [],
    )
    monkeypatch.setattr(mobile_api, "get_services", lambda: SimpleNamespace(repository=repository))
    monkeypatch.setattr(mobile_api, "_user_context", lambda: owner)
    monkeypatch.setattr(mobile_api, "_visible_species_data", lambda *args, **kwargs: pytest.fail("A detail read loaded the index"))
    reference_calls = []
    monkeypatch.setattr(
        mobile_api, "_edibility_reference",
        lambda svc, rows, **kwargs: reference_calls.append((rows, kwargs)) or mobile_api.EdibilityReference(),
    )
    detail = mobile_api.get_species_detail("taxon:42")
    assert requested == [42]
    assert detail["encounter_count"] == 2
    assert detail["hike_count"] == 1
    assert [encounter["photo"]["id"] for encounter in detail["encounters"]] == ["photo-2", "photo-1"]
    assert detail["encounters"][1]["location_name"] == "Orange Trail"
    assert detail["encounters"][1]["photo"]["species"][0]["phenophases"][0]["code"] == "flowering"
    assert reference_calls[0][1] == {"lookup_limit": 2}


def test_species_detail_keeps_legacy_scientific_name_keys(monkeypatch):
    from types import SimpleNamespace

    import mobile_api

    context = {"mode": "local-dev"}
    repository = SimpleNamespace(
        list_mobile_species_detail_observations=lambda group_id: [
            {"id": "matches", "photo_id": "p1", "scientific_name": "  Éxample plant\t", "status": "confirmed"},
            {"id": "another", "photo_id": "p2", "scientific_name": "Other plant", "status": "confirmed"},
        ] if group_id is None else pytest.fail("Used a taxon query for a legacy name"),
        list_mobile_photo_records_for_ids=lambda ids, *, decorate: [{"id": item} for item in ids],
        list_hikes_by_ids=lambda ids: pytest.fail("Queried hikes for a standalone photo"),
        decorate_media_rows=lambda photos: photos,
    )
    monkeypatch.setattr(mobile_api, "_user_context", lambda: context)
    service = SimpleNamespace(repository=repository)
    rows, photos, hikes = mobile_api._visible_species_detail_data(service, "scientific:éxample plant")
    assert [row["id"] for row in rows] == ["matches"]
    assert list(photos) == ["p1"]
    assert hikes == {}


def test_species_edit_exposes_exact_saved_subspecies_and_keeps_field_guide_group(monkeypatch):
    parent = {
        "id": "observation-parent", "photo_id": "photo-parent", "hike_id": "hike-1",
        "taxon_id": 27137, "species_taxon_id": 27137,
        "common_name": "North American Racer", "scientific_name": "Coluber constrictor",
        "rank": "species", "iconic_taxon_name": "Reptilia", "status": "confirmed",
        "is_primary": True,
    }
    southern = {
        **parent,
        "id": "observation-southern", "photo_id": "photo-southern", "taxon_id": 27140,
        "common_name": "Southern Black Racer", "scientific_name": "Coluber constrictor priapus",
        "rank": "subspecies",
    }
    duplicate = {**southern, "id": "observation-duplicate", "photo_id": "photo-duplicate"}
    observations = [southern, parent, duplicate]
    photos = {
        "photo-parent": {"id": "photo-parent", "hike_id": "hike-1", "taken_at": "2026-11-25"},
        "photo-southern": {"id": "photo-southern", "hike_id": "hike-1", "taken_at": "2026-11-24"},
        "photo-duplicate": {"id": "photo-duplicate", "hike_id": "hike-1", "taken_at": "2026-11-23"},
    }
    hikes = {"hike-1": {"id": "hike-1"}}
    guide = _build_species_payloads(observations, photos, hikes)
    assert len(guide) == 1
    assert guide[0]["key"] == "taxon:27137"
    assert guide[0]["taxon_id"] == 27137
    assert guide[0]["encounter_count"] == 3
    assert guide[0]["assignment_taxa"] == [
        {
            "taxon_id": 27140, "common_name": "Southern Black Racer",
            "scientific_name": "Coluber constrictor priapus",
            "rank": "subspecies", "iconic_taxon_name": "Reptilia",
        }
    ]

    class Repository:
        current = dict(parent)

        def list_observations_for_photo_ids(self, photo_ids):
            assert photo_ids == ["photo-parent"]
            return [self.current]

        def update_observation_details(self, observation_id, **kwargs):
            assert observation_id == parent["id"]
            assert kwargs["source"] == "known_species"
            self.current.update(kwargs)
            return self.current

        def update_observation_taxon_resolution(self, observation_id, **kwargs):
            assert observation_id == parent["id"]
            self.current.update(kwargs)

        def list_observations_by_ids(self, observation_ids):
            assert observation_ids == [southern["id"]]
            return [{"raw_response_json": {}}]

        def update_observation_raw_payload(self, observation_id, _payload):
            assert observation_id == parent["id"]

        def update_photo_processing_status(self, photo_id, status):
            assert (photo_id, status) == ("photo-parent", "ready")

    repository = Repository()
    service = SimpleNamespace(repository=repository)
    monkeypatch.setattr(
        "mobile_api._get_visible_photo", lambda photo_id: (service, photos[photo_id])
    )
    monkeypatch.setattr("mobile_api._visible_species_data", lambda _svc: (observations, photos, hikes))
    monkeypatch.setattr("mobile_api._invalidate_species_data_cache", lambda: None)
    option = guide[0]["assignment_taxa"][0]
    result = assign_known_species_to_photo(
        "photo-parent",
        KnownSpeciesInput(
            taxon_id=option["taxon_id"], common_name=option["common_name"],
            scientific_name=option["scientific_name"],
        ),
    )
    assert result["species"][0]["taxon_id"] == 27140
    assert result["species"][0]["common_name"] == "Southern Black Racer"
    assert repository.current["species_taxon_id"] == 27137
    assert repository.current["rank"] == "subspecies"


def test_yearbook_uses_all_visible_route_durations(monkeypatch):
    class Query:
        def select(self, *args): return self
        def eq(self, *args): return self
        def in_(self, *args): return self
        def limit(self, *args): return self
        def execute(self): return SimpleNamespace(data=[])

    svc = SimpleNamespace(
        client=SimpleNamespace(table=lambda _: Query()),
        repository=SimpleNamespace(list_mobile_map_route_imports=lambda ids: [
            {"hike_id": "a", "duration_seconds": 3600},
            {"hike_id": "b", "duration_seconds": 1800},
        ]),
    )
    monkeypatch.setattr(mobile_api, "_visible_hikes", lambda _: [
        {"id": "a", "hike_date": "2024-01-01"},
        {"id": "b", "hike_date": "2024-02-01"},
        {"id": "c", "hike_date": "2024-03-01"},
    ])
    monkeypatch.setattr(mobile_api, "_visible_species_data", lambda _: ([], {}, {}))
    result, _ = mobile_api._make_yearbook(svc, period_type="year", period_start=date(2024, 1, 1), owner_id="owner")
    assert result["summary"]["active_seconds"] == 5400
    assert result["summary"]["timed_hike_count"] == 2
    assert result["summary"]["outing_count"] == 3
