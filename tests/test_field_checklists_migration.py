from pathlib import Path


MIGRATION = Path("sql/field_checklists_sync_migration.sql").read_text(encoding="utf-8").lower()


def test_checklist_storage_is_canonical_account_scoped_and_additive():
    assert "create table if not exists public.field_checklists" in MIGRATION
    assert "owner_user_id uuid not null references public.app_users(id) on delete cascade" in MIGRATION
    assert "create table if not exists public.field_checklist_entries" in MIGRATION
    assert "create table if not exists public.field_checklist_operations" in MIGRATION
    assert "on delete cascade" in MIGRATION


def test_checklist_migration_preserves_tombstones_and_idempotent_operations():
    assert "deleted_at timestamptz" in MIGRATION
    assert "create unique index if not exists field_checklist_entries_active_reference_idx" in MIGRATION
    assert "primary key (owner_user_id, operation_id)" in MIGRATION
    assert "pg_advisory_xact_lock" in MIGRATION
    assert "status', 'conflict'" in MIGRATION
    assert "status', 'deleted'" in MIGRATION
    assert "on conflict (id) do nothing" in MIGRATION


def test_checklist_tables_are_not_exposed_to_mobile_database_roles():
    assert "alter table public.field_checklists force row level security" in MIGRATION
    assert "alter table public.field_checklist_entries force row level security" in MIGRATION
    assert "revoke all privileges on table public.field_checklists from anon, authenticated" in MIGRATION
    assert "grant all privileges on table public.field_checklist_operations to service_role" in MIGRATION
