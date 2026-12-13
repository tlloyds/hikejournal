from __future__ import annotations

from datetime import UTC, datetime
import base64
import json
import re
import time
from threading import Lock
from typing import Any
from urllib.parse import urlencode

import requests

from hike_journal.domain.discovery import INFRASPECIES_RANKS, plain_text
from hike_journal.services.ecology import build_ecology_snapshot, ecology_display_label
from hike_journal.services.florida_plant_nativity import FLORIDA_INAT_PLACE, FLORIDA_REGION, florida_plant_snapshot
from hike_journal.services.usda_plants import USDAPlantsClient, USDAPlantRequestError
from hike_journal.config import (
    load_inat_token_record_for_user,
    save_inat_access_token,
    save_inat_access_token_for_user,
    save_inat_token_record_for_user,
    settings,
)
from hike_journal.domain.discovery import species_ancestor_taxon_id
from hike_journal.models import SpeciesCandidate


class InatConfigurationError(RuntimeError):
    """Raised when iNaturalist is not configured."""


class InatRequestError(RuntimeError):
    """Raised when iNaturalist request fails."""


class InatAuthError(InatRequestError):
    """Raised when iNaturalist authentication fails."""


class InatComputerVisionBlockedError(InatRequestError):
    """Raised when iNaturalist refuses computer-vision suggestions."""


class InatRateLimitError(InatRequestError):
    """Raised when iNaturalist asks the client to slow down."""

    def __init__(self, message: str, *, retry_after: float | None = None):
        super().__init__(message)
        self.retry_after = retry_after


INFRASPECIFIC_RANKS = frozenset(
    {"subspecies", "variety", "form", "subvariety", "subform", "infrahybrid", "hybrid"}
)
REGIONAL_EVIDENCE_RADIUS_KM = 50
REGIONAL_EVIDENCE_CACHE_TTL_SECONDS = 6 * 60 * 60
_regional_evidence_cache: dict[tuple[float, float], tuple[float, dict[int, dict[str, Any]]]] = {}
_regional_evidence_cache_lock = Lock()


class InatClient:
    def __init__(
        self,
        access_token: str | None = None,
        base_url: str | None = None,
        *,
        plant_status_client: USDAPlantsClient | None = None,
        reference_timeout: float = 30,
        reference_retry: bool = True,
    ):
        self.access_token = access_token or settings.inat_access_token
        self.base_url = (base_url or settings.inat_base_url).rstrip("/")
        self.web_base_url = settings.inat_web_base_url
        self.request_interval_seconds = 0.75
        self.cv_request_interval_seconds = max(self.request_interval_seconds, settings.inat_cv_request_interval_seconds)
        self._last_request_at = 0.0
        self._regional_evidence_cache = _regional_evidence_cache
        self.user_agent = "HikeJournal/1.0 (personal field journal; contact: addlloyd@gmail.com)"
        self.plant_status_client = plant_status_client or USDAPlantsClient()
        self.reference_timeout = reference_timeout
        self.reference_retry = reference_retry

    @property
    def is_configured(self) -> bool:
        return bool(self.access_token)

    @property
    def token_expiry(self) -> datetime | None:
        return _extract_token_expiry(self.access_token)

    def validate_credentials(self) -> None:
        if not self.is_configured:
            raise InatConfigurationError("No iNaturalist token is configured yet. Paste one into the token panel below to keep species review running.")

        expiry = _extract_token_expiry(self.access_token)
        if expiry and expiry <= datetime.now(UTC):
            raise InatAuthError("Your iNaturalist token has expired. Visit /users/api_token, copy a fresh token, and paste it below before processing photos.")

        url = f"{self.base_url}/users/me"
        headers = self._headers(auth=True)
        response = self._request("get", url, headers=headers, timeout=15)
        if response.status_code == 401:
            raise InatAuthError("iNaturalist rejected this token. Visit /users/api_token, copy a fresh token, and paste it below before processing photos.")
        if response.status_code >= 400 and expiry is None:
            raise InatAuthError(f"iNaturalist credential check failed with {response.status_code}. Please refresh your token and try again.")

    def score_species_candidates(
        self,
        *,
        image_bytes: bytes,
        filename: str,
        lat: float | None,
        lng: float | None,
        observed_on: datetime | None,
        limit: int | None = 5,
    ) -> tuple[list[SpeciesCandidate], dict[str, Any]]:
        if not self.is_configured:
            raise InatConfigurationError("INAT_ACCESS_TOKEN is not configured yet.")

        url = f"{self.base_url}/computervision/score_image"
        headers = self._headers(auth=True)
        data: dict[str, Any] = {}
        if lat is not None:
            data["lat"] = str(lat)
        if lng is not None:
            data["lng"] = str(lng)
        if observed_on is not None:
            data["observed_on"] = observed_on.date().isoformat()

        response = self._request(
            "post",
            url,
            headers=headers,
            data=data,
            files={"image": (filename, image_bytes, "image/jpeg")},
            min_interval=self.cv_request_interval_seconds,
            transport_retries=2,
            timeout=45,
        )
        if response.status_code == 401:
            raise InatAuthError("iNaturalist rejected this token while processing photos. Paste a fresh token below and try the batch again.")
        if response.status_code == 403:
            raise InatComputerVisionBlockedError(
                "iNaturalist is blocking computer-vision suggestions from this server right now. "
                "Your token can still be valid for posting observations; this only affects Process selected / image ID requests."
            )
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist returned {response.status_code}: {response.text[:200]}")

        payload = response.json()
        candidates = parse_candidates(payload, limit=limit)
        if not candidates:
            raise InatRequestError("iNaturalist returned no usable species suggestions.")
        try:
            regional_suggestions = self._regional_infraspecific_suggestions(
                candidates,
                lat=lat,
                lng=lng,
            )
        except (InatRateLimitError, InatRequestError, ValueError, TypeError, AttributeError):
            # Regional evidence is useful but optional. Keep the original CV
            # recommendations available when the supplementary lookup fails.
            regional_suggestions = []
        if regional_suggestions:
            payload["hikejournal_regional_suggestions"] = regional_suggestions
            for candidate in candidates:
                candidate.raw_payload = payload
        return candidates, payload

    def _regional_infraspecific_suggestions(
        self,
        candidates: list[SpeciesCandidate],
        *,
        lat: float | None,
        lng: float | None,
    ) -> list[dict[str, Any]]:
        parent_ids = {
            candidate.taxon_id
            for candidate in candidates
            if candidate.taxon_id is not None
            and (candidate.rank or "").casefold() == "species"
        }
        if not parent_ids or lat is None or lng is None:
            return []
        try:
            latitude = float(lat)
            longitude = float(lng)
        except (TypeError, ValueError):
            return []
        if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
            return []

        region = self._regional_taxa_near(latitude, longitude)
        results: list[dict[str, Any]] = []
        for parent_id in sorted(parent_ids):
            matching = [
                taxon
                for taxon in region.values()
                if parent_id in taxon["ancestor_ids"]
            ]
            matching.sort(
                key=lambda taxon: (
                    -int(taxon["observation_count"]),
                    -int(taxon.get("observations_count") or 0),
                    str(taxon["scientific_name"]).casefold(),
                )
            )
            results.extend(
                {
                    "parent_taxon_id": parent_id,
                    "taxon_id": taxon["taxon_id"],
                    "common_name": taxon["common_name"],
                    "scientific_name": taxon["scientific_name"],
                    "rank": taxon["rank"],
                    "iconic_taxon_name": taxon["iconic_taxon_name"],
                    "observation_count": taxon["observation_count"],
                    "radius_km": REGIONAL_EVIDENCE_RADIUS_KM,
                }
                for taxon in matching[:3]
            )
        return results

    def _regional_taxa_near(self, latitude: float, longitude: float) -> dict[int, dict[str, Any]]:
        # Coarsen the coordinates before looking up public occurrence evidence;
        # cache by the same coarse cell so a batch from one outing reuses it.
        region_key = (round(latitude, 1), round(longitude, 1))
        now = time.monotonic()
        with _regional_evidence_cache_lock:
            cached = self._regional_evidence_cache.get(region_key)
            if cached and cached[0] > now:
                return cached[1]

        observations_response = self._request(
            "get",
            f"{self.base_url}/observations",
            headers=self._headers(auth=False),
            params={
                "lat": region_key[0],
                "lng": region_key[1],
                "radius": REGIONAL_EVIDENCE_RADIUS_KM,
                "rank": ",".join(sorted(INFRASPECIFIC_RANKS)),
                "quality_grade": "research",
                "per_page": 200,
                "order_by": "observed_on",
                "order": "desc",
            },
            timeout=3,
            transport_retries=0,
            retry_rate_limit=False,
        )
        if observations_response.status_code >= 400:
            raise InatRequestError(
                f"iNaturalist regional observation lookup returned {observations_response.status_code}"
            )
        observation_counts: dict[int, int] = {}
        for observation in observations_response.json().get("results") or []:
            if not isinstance(observation, dict):
                continue
            taxon = observation.get("taxon")
            if not isinstance(taxon, dict):
                continue
            taxon_id = _coerce_int(taxon.get("id"))
            rank = str(taxon.get("rank") or "").casefold()
            if taxon_id is None or rank not in INFRASPECIFIC_RANKS:
                continue
            observation_key = _coerce_int(observation.get("id"))
            observation_counts.setdefault(taxon_id, 0)
            # The API can return multiple IDs for one observation in some
            # exports; counting each taxon at most once keeps this evidence
            # conservative.
            if observation_key is not None:
                observation_counts[taxon_id] += 1

        taxa_by_id: dict[int, dict[str, Any]] = {}
        if observation_counts:
            taxon_ids = ",".join(str(taxon_id) for taxon_id in sorted(observation_counts))
            taxa_response = self._request(
                "get",
                f"{self.base_url}/taxa",
                headers=self._headers(auth=False),
                params={
                    "taxon_id": taxon_ids,
                    "is_active": "true",
                    "per_page": len(observation_counts),
                },
                timeout=3,
                transport_retries=0,
                retry_rate_limit=False,
            )
            if taxa_response.status_code >= 400:
                raise InatRequestError(
                    f"iNaturalist active taxon lookup returned {taxa_response.status_code}"
                )
            for taxon in taxa_response.json().get("results") or []:
                if not isinstance(taxon, dict) or taxon.get("is_active") is not True:
                    continue
                taxon_id = _coerce_int(taxon.get("id"))
                rank = str(taxon.get("rank") or "").casefold()
                if taxon_id is None or rank not in INFRASPECIFIC_RANKS:
                    continue
                ancestor_ids = _taxon_ancestor_ids(taxon)
                taxa_by_id[taxon_id] = {
                    "taxon_id": taxon_id,
                    "common_name": str(
                        taxon.get("preferred_common_name")
                        or taxon.get("english_common_name")
                        or taxon.get("name")
                        or "Unknown taxon"
                    ),
                    "scientific_name": str(taxon.get("name") or "Unknown taxon"),
                    "rank": rank,
                    "iconic_taxon_name": str(taxon.get("iconic_taxon_name") or "Other"),
                    "ancestor_ids": ancestor_ids,
                    "observation_count": observation_counts.get(taxon_id, 0),
                    "observations_count": _coerce_int(taxon.get("observations_count")) or 0,
                }

        with _regional_evidence_cache_lock:
            if len(self._regional_evidence_cache) >= 256:
                oldest_key = min(self._regional_evidence_cache, key=lambda key: self._regional_evidence_cache[key][0])
                self._regional_evidence_cache.pop(oldest_key, None)
            self._regional_evidence_cache[region_key] = (
                time.monotonic() + REGIONAL_EVIDENCE_CACHE_TTL_SECONDS,
                taxa_by_id,
            )
        return taxa_by_id

    def identify_species(
        self,
        *,
        image_bytes: bytes,
        filename: str,
        lat: float | None,
        lng: float | None,
        observed_on: datetime | None,
    ) -> SpeciesCandidate:
        candidates, _ = self.score_species_candidates(
            image_bytes=image_bytes,
            filename=filename,
            lat=lat,
            lng=lng,
            observed_on=observed_on,
            limit=1,
        )
        return candidates[0]

    def fetch_taxon_enrichment(
        self,
        taxon_id: int,
        *,
        preferred_place_id: int | None = None,
    ) -> dict[str, Any]:
        url = f"{self.base_url}/taxa/{taxon_id}"
        headers = self._headers(auth=False)
        place_id = preferred_place_id if preferred_place_id is not None else settings.inat_ecology_place_id
        params = {"preferred_place_id": place_id} if place_id else None
        response = self._request("get", url, headers=headers, params=params, timeout=30)
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist taxon lookup returned {response.status_code}: {response.text[:200]}")
        payload = response.json()
        results = payload.get("results") or []
        if not results or not isinstance(results[0], dict):
            raise InatRequestError("iNaturalist taxon lookup returned no usable taxon details.")
        return self._with_plant_ecology_fallback(extract_taxon_enrichment(
            results[0],
            ecology_region_code=settings.inat_ecology_region if place_id == settings.inat_ecology_place_id else "unknown",
            ecology_place_id=place_id,
        ))

    def fetch_taxon_enrichments(
        self,
        taxon_ids: list[int],
        *,
        preferred_place_id: int | None = None,
    ) -> dict[int, dict[str, Any]]:
        normalized_ids: list[int] = []
        for value in taxon_ids:
            taxon_id = _coerce_int(value)
            if taxon_id is not None and taxon_id > 0 and taxon_id not in normalized_ids:
                normalized_ids.append(taxon_id)
        enrichments: dict[int, dict[str, Any]] = {}
        url = f"{self.base_url}/taxa"
        headers = self._headers(auth=False)
        place_id = preferred_place_id if preferred_place_id is not None else settings.inat_ecology_place_id
        for start in range(0, len(normalized_ids), 100):
            chunk = normalized_ids[start : start + 100]
            params: list[tuple[str, Any]] = [
                *(("id", taxon_id) for taxon_id in chunk),
                ("per_page", 200),
            ]
            if place_id:
                params.append(("preferred_place_id", place_id))
            response = self._request(
                "get",
                url,
                headers=headers,
                params=params,
                timeout=30,
            )
            if response.status_code >= 400:
                raise InatRequestError(f"iNaturalist taxon lookup returned {response.status_code}: {response.text[:200]}")
            for taxon in response.json().get("results") or []:
                if not isinstance(taxon, dict):
                    continue
                enrichment = extract_taxon_enrichment(
                    taxon,
                    ecology_region_code=settings.inat_ecology_region if place_id == settings.inat_ecology_place_id else "unknown",
                    ecology_place_id=place_id,
                )
                if enrichment.get("taxon_id") is not None:
                    enrichments[int(enrichment["taxon_id"])] = enrichment

        # The list endpoint omits inactive taxa by default. Preserve historical
        # observations by looking up only the missing IDs individually.
        for taxon_id in normalized_ids:
            if taxon_id not in enrichments:
                try:
                    enrichments[taxon_id] = self.fetch_taxon_enrichment(
                        taxon_id,
                        preferred_place_id=place_id,
                    )
                except InatRequestError:
                    continue
        return {
            taxon_id: self._with_plant_ecology_fallback(enrichment)
            for taxon_id, enrichment in enrichments.items()
        }

    def fetch_exact_taxon_enrichment(self, query: str) -> dict[str, Any] | None:
        normalized_query = _normalize_name(query)
        if not normalized_query:
            return None
        url = f"{self.base_url}/taxa"
        headers = self._headers(auth=False)
        for active_filter in (None, "false"):
            params: dict[str, Any] = {
                "q": query.strip(),
                "per_page": 30,
                "preferred_place_id": settings.inat_ecology_place_id,
            }
            if active_filter is not None:
                params["is_active"] = active_filter
            response = self._request("get", url, headers=headers, params=params, timeout=30)
            if response.status_code >= 400:
                raise InatRequestError(f"iNaturalist taxon search returned {response.status_code}: {response.text[:200]}")
            results = [item for item in response.json().get("results") or [] if isinstance(item, dict)]
            scientific_matches = [
                item
                for item in results
                if _normalize_name(item.get("name")) == normalized_query
            ]
            if scientific_matches:
                return self._with_plant_ecology_fallback(extract_taxon_enrichment(
                    scientific_matches[0],
                    ecology_region_code=settings.inat_ecology_region,
                    ecology_place_id=settings.inat_ecology_place_id,
                ))
            common_matches = [
                item
                for item in results
                if normalized_query
                in {
                    _normalize_name(item.get("preferred_common_name")),
                    _normalize_name(item.get("english_common_name")),
                }
            ]
            if len(common_matches) == 1:
                return self._with_plant_ecology_fallback(extract_taxon_enrichment(
                    common_matches[0],
                    ecology_region_code=settings.inat_ecology_region,
                    ecology_place_id=settings.inat_ecology_place_id,
                ))
        return None

    def find_active_scientific_taxon_ids(self, scientific_name: str) -> set[int] | None:
        """Find all active exact scientific matches, or None for an incomplete search."""
        response = self._request(
            "get", f"{self.base_url}/taxa", headers=self._headers(auth=False),
            params={"q": scientific_name, "is_active": "true", "per_page": 100},
            timeout=self.reference_timeout, transport_retries=2 if self.reference_retry else 0,
            retry_rate_limit=self.reference_retry,
        )
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist scientific search returned {response.status_code}")
        payload = response.json()
        results = payload.get("results") or []
        total = _coerce_int(payload.get("total_results"))
        if total is None or total != len(results):
            return None
        return {
            identity_id for taxon in results if isinstance(taxon, dict)
            and taxon.get("is_active") is True
            and _normalize_name(taxon.get("name")) == _normalize_name(scientific_name)
            and (identity_id := _coerce_int(taxon.get("id"))) is not None
        }

    def fetch_taxon_reference_identity(self, taxon_id: int) -> dict[str, Any] | None:
        """Fetch a single taxon and its lineage for offline reference matching."""
        return self.fetch_taxon_reference_identities([taxon_id]).get(taxon_id)

    def fetch_taxon_reference_identities(self, taxon_ids: list[int]) -> dict[int, dict[str, Any]]:
        """Resolve one batch of public iNaturalist taxa with their current lineages."""
        requested = set(taxon_ids)
        if not 1 <= len(requested) <= 30:
            raise ValueError("Use between 1 and 30 taxon IDs per request")
        path = ",".join(str(value) for value in sorted(requested))
        response = self._request(
            "get", f"{self.base_url}/taxa/{path}", headers=self._headers(auth=False),
            params={"per_page": len(requested)}, timeout=self.reference_timeout,
            transport_retries=2 if self.reference_retry else 0, retry_rate_limit=self.reference_retry,
        )
        if response.status_code == 404:
            return {}
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist reference taxon lookup returned {response.status_code}")
        payload = response.json()
        results = payload.get("results") or []
        if _coerce_int(payload.get("total_results")) != len(results):
            raise InatRequestError("iNaturalist reference lookup did not return a complete page")
        identities = {}
        for taxon in results:
            key = _coerce_int(taxon.get("id")) if isinstance(taxon, dict) else None
            if key not in requested or key in identities:
                raise InatRequestError("iNaturalist reference lookup did not resolve the requested taxa")
            identities[key] = {
                **extract_taxon_enrichment(taxon),
                "family": next((
                    _coerce_text(ancestor.get("name")) for ancestor in taxon.get("ancestors") or []
                    if isinstance(ancestor, dict) and ancestor.get("rank") == "family"
                ), None),
                "authority": _coerce_text(taxon.get("name_authority")),
            }
        return identities

    def _with_plant_ecology_fallback(self, enrichment: dict[str, Any]) -> dict[str, Any]:
        if not settings.usda_plants_enabled:
            return enrichment
        if (_coerce_text(enrichment.get("iconic_taxon_name")) or "").casefold() != "plantae":
            return enrichment
        ecology = enrichment.get("ecology") or {}
        if (
            ecology.get("region_code") != FLORIDA_REGION
            or ecology.get("place_id") != FLORIDA_INAT_PLACE
            or settings.usda_plants_state_name.casefold() != "florida"
            or ecology.get("source") in {"florida_plant_atlas", "botanical_reference"}
            or ecology_display_label(ecology) != "unknown"
        ):
            return enrichment
        try:
            fallback = self.plant_status_client.fetch_status(
                scientific_name=_coerce_text(enrichment.get("scientific_name")) or "",
                common_name=_coerce_text(enrichment.get("preferred_common_name")),
                rank=_coerce_text(enrichment.get("rank")),
            )
        except USDAPlantRequestError:
            return enrichment
        if not fallback:
            return enrichment
        updated = dict(enrichment)
        ecology = dict(enrichment.get("ecology") or {})
        ecology.update(
            {
                "label": fallback["label"],
                "establishment_status": fallback["establishment_status"],
                "invasive_status": fallback["invasive_status"],
                "establishment_means": fallback["establishment_means"],
                "source": fallback["source"],
                "source_url": fallback["source_url"],
                "place_name": fallback.get("place_name") or ecology.get("place_name") or "",
            }
        )
        updated["ecology"] = ecology
        return updated

    def fetch_observation(self, observation_id: int | str) -> dict[str, Any]:
        observations = self.fetch_observations([observation_id])
        if not observations:
            raise InatRequestError(f"iNaturalist returned no observation for {observation_id}.")
        return observations[0]

    def fetch_observations(self, observation_ids: list[int | str]) -> list[dict[str, Any]]:
        normalized_ids = [str(observation_id).strip() for observation_id in observation_ids if str(observation_id).strip()]
        if not normalized_ids:
            return []
        url = f"{self.base_url}/observations/{','.join(normalized_ids)}"
        headers = self._headers(auth=bool(self.access_token))
        response = self._request("get", url, headers=headers, timeout=30)
        if response.status_code == 401:
            raise InatAuthError("iNaturalist rejected this token while checking posted observations. Paste a fresh token and try again.")
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist observation lookup returned {response.status_code}: {response.text[:200]}")
        payload = response.json()
        if isinstance(payload, dict):
            results = payload.get("results")
            if isinstance(results, list):
                return [item for item in results if isinstance(item, dict)]
            return [payload]
        if isinstance(payload, list):
            return [item for item in payload if isinstance(item, dict)]
        raise InatRequestError("iNaturalist returned an unexpected observation lookup response.")

    def autocomplete_taxa(self, query: str) -> list[dict[str, Any]]:
        if not query.strip():
            return []
        url = f"{self.base_url}/taxa/autocomplete"
        headers = self._headers(auth=bool(self.access_token))
        response = self._request("get", url, headers=headers, params={"q": query.strip()}, timeout=20)
        if response.status_code == 401:
            raise InatAuthError("iNaturalist rejected this token during taxon search. Paste a fresh token below and try again.")
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist taxon autocomplete returned {response.status_code}: {response.text[:200]}")
        payload = response.json()
        return payload.get("results") or []

    def create_observation(
        self,
        *,
        taxon_id: int | None,
        species_guess: str | None,
        observed_on: datetime | None,
        lat: float | None,
        lng: float | None,
        place_guess: str | None = None,
        description: str | None = None,
        tags: list[str] | None = None,
        geoprivacy: str | None = None,
        captive: bool = False,
    ) -> dict[str, Any]:
        if not self.is_configured:
            raise InatConfigurationError("No iNaturalist token is configured yet.")

        # The Node /v1 observations endpoint accepts only a small subset of
        # create fields and has been returning 500s after creating empty
        # records. Use the Rails JSON endpoint that powers the web publisher.
        url = f"{self.web_base_url}/observations.json"
        headers = self._headers(auth=True)
        observation_payload: dict[str, Any] = {}
        if taxon_id:
            observation_payload["taxon_id"] = int(taxon_id)
        elif species_guess:
            observation_payload["species_guess"] = species_guess.strip()
        else:
            raise InatConfigurationError("A species name or taxon is required before posting to iNaturalist.")
        if observed_on is not None:
            observation_payload["observed_on_string"] = observed_on.strftime("%Y-%m-%d %H:%M:%S")
        if lat is not None:
            observation_payload["latitude"] = float(lat)
        if lng is not None:
            observation_payload["longitude"] = float(lng)
        if place_guess:
            observation_payload["place_guess"] = place_guess.strip()
        if description:
            observation_payload["description"] = description.strip()
        if tags:
            observation_payload["tag_list"] = ",".join(tag.strip() for tag in tags if tag.strip())
        if geoprivacy in {"open", "obscured", "private"}:
            observation_payload["geoprivacy"] = geoprivacy
        if captive:
            observation_payload["captive_flag"] = True

        response = self._request(
            "post",
            url,
            headers=headers,
            data={f"observation[{key}]": str(value).lower() if isinstance(value, bool) else str(value)
                  for key, value in observation_payload.items()},
            timeout=30,
        )
        if response.status_code == 401:
            raise InatAuthError("iNaturalist rejected this token while creating an observation. Paste a fresh token below and try again.")
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist observation create returned {response.status_code}: {response.text[:250]}")
        payload = response.json()
        if isinstance(payload, list) and payload and isinstance(payload[0], dict):
            return payload[0]
        if isinstance(payload, dict):
            results = payload.get("results")
            if isinstance(results, list) and results:
                first = results[0]
                if isinstance(first, dict):
                    return first
            return payload
        raise InatRequestError("iNaturalist returned an unexpected observation response.")

    def attach_photo_to_observation(
        self,
        *,
        observation_id: int,
        image_bytes: bytes,
        filename: str,
        content_type: str = "image/jpeg",
    ) -> dict[str, Any]:
        if not self.is_configured:
            raise InatConfigurationError("No iNaturalist token is configured yet.")

        url = f"{self.web_base_url}/observation_photos.json"
        headers = self._headers(auth=True)
        response = self._request(
            "post",
            url,
            headers=headers,
            data={"observation_photo[observation_id]": str(observation_id)},
            files={"file": (filename, image_bytes, content_type)},
            timeout=45,
        )
        if response.status_code == 401:
            raise InatAuthError("iNaturalist rejected this token while uploading the photo. Paste a fresh token below and try again.")
        if response.status_code >= 400:
            raise InatRequestError(f"iNaturalist photo upload returned {response.status_code}: {response.text[:250]}")
        payload = response.json()
        if isinstance(payload, dict):
            results = payload.get("results")
            if isinstance(results, list) and results:
                first = results[0]
                if isinstance(first, dict):
                    return first
            return payload
        raise InatRequestError("iNaturalist returned an unexpected photo-upload response.")

    def _headers(self, *, auth: bool) -> dict[str, str]:
        headers = {
            "Accept": "application/json",
            "User-Agent": self.user_agent,
        }
        if auth and self.access_token:
            headers["Authorization"] = f"Bearer {self.access_token}"
        return headers

    def _request(self, method: str, url: str, **kwargs: Any) -> requests.Response:
        request_interval = float(kwargs.pop("min_interval", self.request_interval_seconds))
        retry_rate_limit = kwargs.pop("retry_rate_limit", True)
        transport_retries = int(
            kwargs.pop("transport_retries", 2 if method.lower() == "get" else 0)
        )

        def send() -> requests.Response:
            for attempt in range(transport_retries + 1):
                elapsed = time.monotonic() - self._last_request_at
                if self._last_request_at and elapsed < request_interval:
                    time.sleep(request_interval - elapsed)
                try:
                    response = requests.request(method, url, **kwargs)
                except requests.RequestException as error:
                    self._last_request_at = time.monotonic()
                    if attempt >= transport_retries:
                        raise InatRequestError(
                            "The connection to iNaturalist was interrupted. Please try again."
                        ) from error
                    time.sleep(min(2 ** attempt, 4))
                    continue
                self._last_request_at = time.monotonic()
                return response
            raise AssertionError("unreachable")

        response = send()
        if response.status_code != 429:
            return response
        retry_after = _parse_retry_after(response.headers.get("Retry-After"))
        wait_seconds = retry_after if retry_after is not None else 5.0
        if retry_rate_limit:
            time.sleep(min(max(wait_seconds, request_interval), 20.0))
            response = send()
        if response.status_code == 429:
            raise InatRateLimitError(
                "iNaturalist is rate limiting these requests. Wait a minute, then continue processing.",
                retry_after=retry_after,
            )
        return response


def normalize_access_token(raw_value: str) -> str:
    raw_value = raw_value.strip()
    if not raw_value:
        return ""
    if raw_value.startswith("{"):
        try:
            payload = json.loads(raw_value)
            return str(payload.get("api_token") or "").strip()
        except (ValueError, TypeError, json.JSONDecodeError):
            return raw_value
    return raw_value


def persist_access_token(access_token: str) -> None:
    normalized = normalize_access_token(access_token)
    if not normalized:
        raise InatConfigurationError("Paste a token first.")
    save_inat_access_token(normalized)


def persist_access_token_for_user(access_token: str, *, subject: str | None, email: str | None) -> None:
    normalized = normalize_access_token(access_token)
    if not normalized:
        raise InatConfigurationError("Paste a token first.")
    save_inat_access_token_for_user(access_token=normalized, subject=subject, email=email)


def build_oauth_authorize_url(*, state: str, redirect_uri: str | None = None) -> str:
    if not settings.inat_oauth_configured:
        raise InatConfigurationError("iNaturalist OAuth is not configured yet. Add the iNaturalist OAuth client ID, secret, and redirect URI first.")
    resolved_redirect_uri = (redirect_uri or settings.inat_oauth_redirect_uri).strip()
    query = urlencode(
        {
            "client_id": settings.inat_oauth_client_id,
            "redirect_uri": resolved_redirect_uri,
            "response_type": "code",
            "scope": "write",
            "state": state,
        }
    )
    return f"{settings.inat_oauth_authorize_url}?{query}"


def exchange_oauth_code(*, code: str, redirect_uri: str | None = None) -> dict[str, Any]:
    if not settings.inat_oauth_configured:
        raise InatConfigurationError("iNaturalist OAuth is not configured yet.")
    resolved_redirect_uri = (redirect_uri or settings.inat_oauth_redirect_uri).strip()
    response = requests.post(
        settings.inat_oauth_token_url,
        data={
            "client_id": settings.inat_oauth_client_id,
            "client_secret": settings.inat_oauth_client_secret,
            "grant_type": "authorization_code",
            "redirect_uri": resolved_redirect_uri,
            "code": code,
        },
        timeout=30,
    )
    if response.status_code >= 400:
        raise InatAuthError(f"iNaturalist OAuth token exchange failed with {response.status_code}: {response.text[:250]}")
    payload = response.json()
    if not isinstance(payload, dict) or not payload.get("access_token"):
        raise InatAuthError("iNaturalist OAuth did not return an access token.")
    return payload


def refresh_oauth_access_token(*, refresh_token: str) -> dict[str, Any]:
    if not settings.inat_oauth_configured:
        raise InatConfigurationError("iNaturalist OAuth is not configured yet.")
    response = requests.post(
        settings.inat_oauth_token_url,
        data={
            "client_id": settings.inat_oauth_client_id,
            "client_secret": settings.inat_oauth_client_secret,
            "grant_type": "refresh_token",
            "refresh_token": refresh_token,
        },
        timeout=30,
    )
    if response.status_code >= 400:
        raise InatAuthError(f"iNaturalist OAuth refresh failed with {response.status_code}: {response.text[:250]}")
    payload = response.json()
    if not isinstance(payload, dict) or not payload.get("access_token"):
        raise InatAuthError("iNaturalist OAuth refresh did not return an access token.")
    return payload


def fetch_api_token_for_oauth_access_token(oauth_access_token: str) -> str:
    if not oauth_access_token.strip():
        raise InatAuthError("iNaturalist OAuth did not return a usable access token.")
    response = requests.get(
        settings.inat_api_token_url,
        headers={
            "Accept": "application/json",
            "Authorization": f"Bearer {oauth_access_token.strip()}",
            "User-Agent": "HikeJournal/1.0 (personal field journal; contact: addlloyd@gmail.com)",
        },
        timeout=30,
    )
    if response.status_code >= 400:
        raise InatAuthError(f"iNaturalist API token exchange failed with {response.status_code}: {response.text[:250]}")
    payload = response.json()
    api_token = str(payload.get("api_token") or "").strip() if isinstance(payload, dict) else ""
    if not api_token:
        raise InatAuthError("iNaturalist did not return an API token for this OAuth session.")
    return api_token


def save_oauth_token_payload_for_user(
    token_payload: dict[str, Any],
    *,
    subject: str | None,
    email: str | None,
) -> None:
    oauth_access_token = str(token_payload.get("access_token") or "").strip()
    api_token = fetch_api_token_for_oauth_access_token(oauth_access_token)
    expires_at: str | None = None
    expires_in = token_payload.get("expires_in")
    try:
        if expires_in is not None:
            expires_at = datetime.fromtimestamp(
                datetime.now(UTC).timestamp() + int(expires_in),
                tz=UTC,
            ).isoformat()
    except (TypeError, ValueError):
        expires_at = None
    save_inat_token_record_for_user(
        record={
            "token_kind": "oauth",
            "api_token": api_token,
            "oauth_access_token": oauth_access_token,
            "refresh_token": str(token_payload.get("refresh_token") or "").strip(),
            "expires_at": expires_at,
        },
        subject=subject,
        email=email,
    )


def resolve_access_token_for_user(*, subject: str | None, email: str | None) -> str:
    record = load_inat_token_record_for_user(subject=subject, email=email)
    if not record:
        return ""
    token_kind = str(record.get("token_kind") or "").strip().lower()
    if token_kind != "oauth":
        return str(record.get("api_token") or record.get("access_token") or "").strip()
    api_token = str(record.get("api_token") or "").strip()
    legacy_access_token = str(record.get("access_token") or "").strip()
    oauth_access_token = str(record.get("oauth_access_token") or "").strip()
    if legacy_access_token:
        if _extract_token_expiry(legacy_access_token):
            api_token = api_token or legacy_access_token
        else:
            oauth_access_token = oauth_access_token or legacy_access_token
    refresh_token = str(record.get("refresh_token") or "").strip()
    expires_at_raw = str(record.get("expires_at") or "").strip()
    expires_at: datetime | None = None
    if expires_at_raw:
        try:
            expires_at = datetime.fromisoformat(expires_at_raw.replace("Z", "+00:00"))
        except ValueError:
            expires_at = None
    api_token_expiry = _extract_token_expiry(api_token)
    if api_token and (api_token_expiry is None or api_token_expiry > datetime.now(UTC)):
        return api_token
    if oauth_access_token and (expires_at is None or expires_at > datetime.now(UTC)):
        api_token = fetch_api_token_for_oauth_access_token(oauth_access_token)
        refreshed_record = dict(record)
        refreshed_record.pop("access_token", None)
        refreshed_record["api_token"] = api_token
        refreshed_record["oauth_access_token"] = oauth_access_token
        save_inat_token_record_for_user(record=refreshed_record, subject=subject, email=email)
        return api_token
    if refresh_token:
        refreshed = refresh_oauth_access_token(refresh_token=refresh_token)
        if not refreshed.get("refresh_token"):
            refreshed["refresh_token"] = refresh_token
        save_oauth_token_payload_for_user(refreshed, subject=subject, email=email)
        return resolve_access_token_for_user(subject=subject, email=email)
    return api_token


def parse_candidates(payload: dict[str, Any], *, limit: int | None = None) -> list[SpeciesCandidate]:
    entries = payload.get("results") or payload.get("taxa") or payload.get("scores") or []
    candidates: list[SpeciesCandidate] = []
    seen_taxon_ids: set[int | None] = set()

    for entry in entries:
        taxon = entry.get("taxon") if isinstance(entry, dict) else None
        taxon = taxon or entry
        if not isinstance(taxon, dict):
            continue

        score_raw = entry.get("combined_score") or entry.get("score") or entry.get("vision_score") or 0
        try:
            confidence = float(score_raw)
        except (TypeError, ValueError):
            confidence = 0.0

        candidate = SpeciesCandidate(
            common_name=str(taxon.get("preferred_common_name") or taxon.get("english_common_name") or taxon.get("name") or "Unknown species"),
            scientific_name=str(taxon.get("name") or taxon.get("preferred_common_name") or "Unknown species"),
            confidence=confidence,
            taxon_id=_coerce_int(taxon.get("id")),
            raw_payload=payload,
            rank=_coerce_text(taxon.get("rank")),
        )
        if candidate.taxon_id in seen_taxon_ids:
            continue
        seen_taxon_ids.add(candidate.taxon_id)
        candidates.append(candidate)

    candidates.sort(key=lambda candidate: candidate.confidence or 0.0, reverse=True)
    if limit is not None:
        return candidates[:limit]
    return candidates


def parse_candidate(payload: dict[str, Any]) -> SpeciesCandidate | None:
    candidates = parse_candidates(payload, limit=1)
    return candidates[0] if candidates else None


def extract_observation_taxon_snapshot(observation_payload: dict[str, Any]) -> dict[str, Any] | None:
    observation = _extract_observation_record(observation_payload)
    if not observation:
        return None
    taxon = observation.get("taxon")
    if not isinstance(taxon, dict):
        return None
    taxon_id = _coerce_int(taxon.get("id"))
    if taxon_id is None:
        return None
    rank = _coerce_text(taxon.get("rank"))
    species_taxon_id = taxon_id if rank == "species" else None
    ancestors = taxon.get("ancestors")
    if species_taxon_id is None and isinstance(ancestors, list):
        species_taxon_id = next(
            (
                ancestor_id
                for ancestor in ancestors
                if isinstance(ancestor, dict)
                and str(ancestor.get("rank") or "").casefold() == "species"
                and (ancestor_id := _coerce_int(ancestor.get("id"))) is not None
            ),
            None,
        )
    common_name = _coerce_text(
        taxon.get("preferred_common_name")
        or taxon.get("english_common_name")
        or observation.get("species_guess")
        or taxon.get("name")
    )
    scientific_name = _coerce_text(taxon.get("name") or common_name)
    return {
        "taxon_id": taxon_id,
        "species_taxon_id": species_taxon_id,
        "common_name": common_name or scientific_name or "Unknown species",
        "scientific_name": scientific_name or common_name or "Unknown species",
        "rank": rank,
        "iconic_taxon_name": _coerce_text(taxon.get("iconic_taxon_name")),
        "community_taxon_id": _coerce_int(observation.get("community_taxon_id")),
        "quality_grade": _coerce_text(observation.get("quality_grade")),
        "observation_updated_at": _coerce_text(observation.get("updated_at")),
        "observation_id": _coerce_int(observation.get("id")),
        "uri": _coerce_text(observation.get("uri")),
        "identification_count": len(observation.get("identifications") or []),
        "raw_observation": observation,
    }


def group_posted_observations_by_remote_id(
    observations: list[dict[str, Any]],
) -> dict[str, list[dict[str, Any]]]:
    """Deduplicate remote fetches without dropping local records sharing a post."""
    grouped: dict[str, list[dict[str, Any]]] = {}
    for observation in observations:
        remote_id = _coerce_text(observation.get("inat_observation_id"))
        if remote_id:
            grouped.setdefault(remote_id, []).append(observation)
    return grouped


def build_observation_sync_candidate(
    local_observation: dict[str, Any],
    inat_observation: dict[str, Any],
) -> dict[str, Any] | None:
    snapshot = extract_observation_taxon_snapshot(inat_observation)
    if not snapshot:
        return None
    local_taxon_id = _coerce_int(local_observation.get("taxon_id"))
    local_rank = _coerce_text(local_observation.get("rank"))
    remote_rank = _coerce_text(snapshot.get("rank"))
    if (
        local_taxon_id is not None
        and local_taxon_id == snapshot["taxon_id"]
        and (not local_rank or not remote_rank or local_rank == remote_rank)
    ):
        return None
    local_common = _normalize_name(local_observation.get("common_name"))
    local_scientific = _normalize_name(local_observation.get("scientific_name"))
    remote_common = _normalize_name(snapshot.get("common_name"))
    remote_scientific = _normalize_name(snapshot.get("scientific_name"))
    names_match = bool(({local_common, local_scientific} & {remote_common, remote_scientific}) - {""})
    if local_taxon_id is None and not snapshot.get("taxon_id"):
        return None
    if local_taxon_id is not None and names_match and snapshot.get("taxon_id") is None:
        return None
    rank_order = {
        "kingdom": 0,
        "phylum": 1,
        "class": 2,
        "order": 3,
        "family": 4,
        "genus": 5,
        "species": 6,
        "subspecies": 7,
        "variety": 7,
        "form": 7,
    }
    if local_taxon_id is None:
        change_kind = "name_only"
    elif local_taxon_id == snapshot["taxon_id"]:
        change_kind = "rank_changed"
    elif local_rank in rank_order and remote_rank in rank_order and rank_order[remote_rank] > rank_order[local_rank]:
        change_kind = "refinement"
    elif local_rank in rank_order and remote_rank in rank_order and rank_order[remote_rank] < rank_order[local_rank]:
        change_kind = "broader"
    else:
        change_kind = "different_taxon"
    return {
        "observation_id": str(local_observation.get("id") or ""),
        "inat_observation_id": snapshot.get("observation_id") or _coerce_int(local_observation.get("inat_observation_id")),
        "inat_observation_url": _coerce_text(local_observation.get("inat_observation_url")) or snapshot.get("uri"),
        "local": {
            "taxon_id": local_taxon_id,
            "common_name": _coerce_text(local_observation.get("common_name")),
            "scientific_name": _coerce_text(local_observation.get("scientific_name")),
            "rank": local_rank,
        },
        "inat": snapshot,
        "change_kind": change_kind,
        "reason": "missing_local_taxon" if local_taxon_id is None else "changed_taxon",
    }


def _extract_observation_record(payload: dict[str, Any]) -> dict[str, Any] | None:
    if not isinstance(payload, dict):
        return None
    results = payload.get("results")
    if isinstance(results, list) and results and isinstance(results[0], dict):
        return results[0]
    return payload


def _coerce_int(value: Any) -> int | None:
    try:
        return int(value) if value is not None else None
    except (TypeError, ValueError):
        return None


def _taxon_ancestor_ids(taxon: dict[str, Any]) -> set[int]:
    values: list[Any] = []
    for key in ("ancestor_ids", "parent_id"):
        raw = taxon.get(key)
        if isinstance(raw, (list, tuple)):
            values.extend(raw)
        elif raw is not None:
            values.append(raw)
    ancestry = taxon.get("ancestry")
    if isinstance(ancestry, str):
        values.extend(ancestry.split("/"))
    ancestors = taxon.get("ancestors")
    if isinstance(ancestors, list):
        values.extend(
            ancestor.get("id")
            for ancestor in ancestors
            if isinstance(ancestor, dict)
        )
    return {
        ancestor_id
        for value in values
        if (ancestor_id := _coerce_int(value)) is not None
    }


def extract_taxon_enrichment(
    taxon: dict[str, Any],
    *,
    ecology_region_code: str = "unknown",
    ecology_place_id: int | None = None,
) -> dict[str, Any]:
    preferred_common_name = _coerce_text(taxon.get("preferred_common_name"))
    english_common_name = _coerce_text(taxon.get("english_common_name"))
    scientific_name = _coerce_text(taxon.get("name"))
    raw_wikipedia_summary = _coerce_text(taxon.get("wikipedia_summary"))
    wikipedia_summary = plain_text(raw_wikipedia_summary)
    alias_names = sorted(
        {
            alias
            for alias in [
                preferred_common_name,
                english_common_name,
                *_extract_common_names_from_summary(raw_wikipedia_summary),
            ]
            if alias
        }
    )
    rank = _coerce_text(taxon.get("rank"))
    taxon_id = _coerce_int(taxon.get("id"))
    ancestor_ids = [
        ancestor_id
        for value in (taxon.get("ancestor_ids") or [])
        if (ancestor_id := _coerce_int(value)) is not None
    ]
    species_taxon_id = taxon_id if rank == "species" else None
    if (
        taxon_id is not None
        and rank in INFRASPECIES_RANKS
    ):
        species_taxon_id = species_ancestor_taxon_id(taxon, taxon_id)
    enrichment = {
        "taxon_id": taxon_id,
        "preferred_common_name": preferred_common_name,
        "english_common_name": english_common_name,
        "rank": rank,
        "iconic_taxon_name": _coerce_text(taxon.get("iconic_taxon_name")),
        "ancestor_ids": ancestor_ids,
        "species_taxon_id": species_taxon_id,
        "is_active": taxon.get("is_active"),
        "current_synonymous_taxon_ids": [
            synonym_id
            for value in (taxon.get("current_synonymous_taxon_ids") or [])
            if (synonym_id := _coerce_int(value)) is not None
        ],
        "wikipedia_url": _coerce_text(taxon.get("wikipedia_url")),
        "wikipedia_summary": wikipedia_summary,
        "alias_names": alias_names,
        "scientific_name": scientific_name,
        "preferred_establishment_means": _coerce_text(taxon.get("preferred_establishment_means")),
        "establishment_means": taxon.get("establishment_means")
        if isinstance(taxon.get("establishment_means"), (dict, str))
        else None,
    }
    provider_ecology = build_ecology_snapshot(
        enrichment,
        region_code=ecology_region_code,
        place_id=ecology_place_id,
    )
    enrichment["ecology"] = florida_plant_snapshot(
        enrichment, region_code=ecology_region_code, place_id=ecology_place_id,
        previous=provider_ecology,
    ) or provider_ecology
    return enrichment


def _coerce_text(value: Any) -> str | None:
    if value is None:
        return None
    text = str(value).strip()
    return text or None


def _parse_retry_after(value: str | None) -> float | None:
    if not value:
        return None
    try:
        return max(float(value), 0.0)
    except (TypeError, ValueError):
        return None


def _normalize_name(value: Any) -> str:
    text = _coerce_text(value) or ""
    return re.sub(r"\s+", " ", text).strip().lower()


def _extract_common_names_from_summary(summary: str | None) -> list[str]:
    if not summary:
        return []
    matches = re.findall(r"<b>([^<]+)</b>", summary)
    aliases = []
    for match in matches:
        cleaned = re.sub(r"\s+", " ", match).strip()
        if cleaned:
            aliases.append(cleaned)
    return aliases


def _extract_token_expiry(access_token: str | None) -> datetime | None:
    if not access_token or access_token.count(".") < 2:
        return None
    try:
        payload_segment = access_token.split(".")[1]
        padded = payload_segment + "=" * (-len(payload_segment) % 4)
        payload = json.loads(base64.urlsafe_b64decode(padded.encode("utf-8")).decode("utf-8"))
        expiry = payload.get("exp")
        if expiry is None:
            return None
        return datetime.fromtimestamp(int(expiry), tz=UTC)
    except (ValueError, TypeError, json.JSONDecodeError):
        return None
