import json
import re
from pathlib import Path

from hike_journal.domain.badges import TRAIL_BADGE_CATALOG


ROOT = Path(__file__).resolve().parents[1]
FIXTURE = ROOT / "tests" / "fixtures" / "trail_badge_rules.json"


def snake_case(value: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "_", value).lower()


def test_all_36_platform_catalogs_match_shared_stable_ids_and_thresholds():
    fixture = json.loads(FIXTURE.read_text())
    expected = {item["id"]: (item["metric"], float(item["target"])) for item in fixture["badges"]}
    python_catalog = {item.id: (item.metric, float(item.target)) for item in TRAIL_BADGE_CATALOG}
    assert len(expected) == 36
    assert python_catalog == expected

    patterns = {
        ROOT / "android/app/src/main/java/com/hikejournal/app/data/TrailBadges.kt":
            re.compile(r'badge\("([a-z0-9_]+)"[^\n]*?,\s*BadgeMetric\.([A-Za-z]+),\s*([0-9.]+)'),
        ROOT / "ios/Packages/HikeJournalDomain/Sources/HikeJournalDomain/TrailBadges.swift":
            re.compile(r'badge\("([a-z0-9_]+)"[^\n]*?,\s*\.(hikeCount|totalMiles|longestHike|completedQuests|rareFinds|speciesCount|plants|mammals|fungi|birds|insects),\s*([0-9.]+)'),
    }
    for path, pattern in patterns.items():
        actual = {
            match.group(1): (snake_case(match.group(2)), float(match.group(3)))
            for match in pattern.finditer(path.read_text())
        }
        assert actual == expected, path.name
