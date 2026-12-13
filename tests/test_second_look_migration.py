from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def test_second_look_migration_is_owner_scoped_and_additive():
    sql = (ROOT / "sql" / "second_look_migration.sql").read_text()
    assert "create table if not exists public.second_look_candidates" in sql
    assert "create table if not exists public.journal_research_questions" in sql
    assert "owner_user_id uuid not null references public.app_users(id) on delete cascade" in sql
    assert "force row level security" in sql
    assert "from anon, authenticated" in sql
    assert "queue_second_look_on_identification_change" in sql
    assert "sibling_photo.owner_user_id = owner_id" in sql
    assert "former_id := coalesce(old.taxon_id, old.species_taxon_id)" in sql
    assert "unique (source_event_id, related_observation_id)" in sql


def test_second_look_decision_is_revision_checked_and_idempotent():
    sql = (ROOT / "sql" / "second_look_migration.sql").read_text()
    assert "second_look_operations" in sql
    assert "p_expected_revision" in sql
    assert "target.updated_at is distinct from p_expected_revision" in sql
    assert "for update" in sql
    assert "on conflict (source_event_id, related_observation_id) do nothing" in sql
    assert "grant execute on function public.decide_second_look_candidate" in sql
