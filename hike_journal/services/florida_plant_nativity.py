"""Taxon-scoped Florida flora evidence; no network calls on the read path."""
from __future__ import annotations

from functools import lru_cache
import json
from pathlib import Path
from typing import Any
import unicodedata
from urllib.parse import urlencode

FLORIDA_REGION = "US-FL"
FLORIDA_INAT_PLACE = 21
FLORIDA_ATLAS = "https://florida.plantatlas.usf.edu"
REFERENCE_PATH = Path(__file__).resolve().parents[1] / "data" / "florida_plant_nativity.json"
_PLANT_RANKS = {"species", "subspecies", "variety", "form", "hybrid", "infrahybrid"}
_RANK_MARKERS = {"var", "subsp", "ssp", "forma", "fo", "f"}


def _normalize_name(value: Any) -> str:
    text = unicodedata.normalize("NFKC", str(value or "")).casefold().replace("×", " x ")
    return " ".join(token for token in text.split() if token.strip(".") not in _RANK_MARKERS)


@lru_cache(maxsize=1)
def _reference() -> dict[str, Any]:
    return json.loads(REFERENCE_PATH.read_text(encoding="utf-8"))["taxa"]


def florida_plant_snapshot(
    taxon: dict[str, Any], *, region_code: str, place_id: int | None,
    previous: dict[str, Any] | None = None,
) -> dict[str, Any] | None:
    """Return authoritative evidence, including explicit ambiguity, or no match."""
    if (
        region_code != FLORIDA_REGION
        or place_id != FLORIDA_INAT_PLACE
        or str(taxon.get("iconic_taxon_name") or "").casefold() != "plantae"
        or str(taxon.get("rank") or "").casefold() not in _PLANT_RANKS
    ):
        return None
    name = _normalize_name(taxon.get("scientific_name"))
    match = _reference().get(name)
    if not match:
        return None
    means, evidence = match
    is_atlas = isinstance(evidence, list)
    if not is_atlas:
        url = evidence
    elif len(evidence) == 1:
        url = f"{FLORIDA_ATLAS}/plant/species/{evidence[0]}"
    else:
        query = urlencode({
            "KeywordSearch": name, "KeywordCategory": "sci_name", "SearchType": "any",
            "IncludeAccepted": "true", "IncludeSynonyms": "true",
        })
        url = f"{FLORIDA_ATLAS}/plant/results?{query}"
    # Nativity is separate from invasive designation. Never turn an Atlas
    # introduction into a new invasive claim, but preserve existing same-region evidence.
    prior = previous or {}
    invasive = (
        means == "introduced" and prior.get("region_code") == FLORIDA_REGION
        and prior.get("label") == "invasive"
    )
    label = "unknown"
    if means in {"native", "endemic"}:
        label = "native"
    elif means == "introduced":
        label = "invasive" if invasive else "non_native"
    return {
        "label": label,
        "establishment_status": means,
        "invasive_status": "invasive" if invasive else "unknown",
        "establishment_means": means,
        "region_code": FLORIDA_REGION,
        "place_id": FLORIDA_INAT_PLACE,
        "place_name": "Florida",
        "source": "florida_plant_atlas" if is_atlas else "botanical_reference",
        "source_url": url,
    }
