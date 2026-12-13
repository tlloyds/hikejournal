from pathlib import Path


def test_inat_review_migration_has_durable_owner_scoped_jobs_and_compare_and_set():
    migration = Path("sql/inat_review_migration.sql").read_text()

    assert "add column if not exists updated_at" in migration
    assert "create table if not exists public.inat_update_jobs" in migration
    assert "owner_user_id uuid not null references public.app_users(id) on delete cascade" in migration
    assert "create table if not exists public.inat_sync_decisions" in migration
    assert "create table if not exists public.inat_sync_operations" in migration
    assert "p_expected_updated_at timestamptz" in migration
    assert "p_expected_taxon_id bigint" in migration
    assert "for update of observation" in migration
    assert "current_row.updated_at is distinct from p_expected_updated_at" in migration
    assert "create trigger species_observations_touch_updated_at" in migration
    assert "force row level security" in migration
    assert "grant all privileges on table public.inat_update_jobs to service_role" in migration
    assert "apply_inat_observation_sync" in migration
