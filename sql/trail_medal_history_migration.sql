-- HJ-06: durable owner-scoped first-unlock history.
-- Apply after entitlements_migration.sql and provider_neutral_identity_migration.sql.
-- Historical evidence is filled by a dry-run/reconciliation endpoint; this DDL does
-- not stamp the migration date onto pre-existing medals. Rollback: stop callers,
-- export history if required, then drop the additive unlock table.

create table if not exists public.trail_medal_unlocks (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    badge_id text not null,
    rule_version text not null,
    earned_at timestamptz,
    date_precision text not null check (date_precision in ('recorded','estimated','unknown')),
    recorded_at timestamptz not null default timezone('utc', now()),
    evidence_type text not null,
    source_id text,
    source_hike_id uuid references public.hikes(id) on delete set null,
    metric_snapshot jsonb not null default '{}'::jsonb,
    unique (owner_user_id, badge_id),
    check ((date_precision = 'unknown') = (earned_at is null))
);

create table if not exists public.trail_medal_reconcile_state (
    owner_user_id uuid primary key references public.app_users(id) on delete cascade,
    rule_version text not null,
    evaluated_at timestamptz not null default timezone('utc', now()),
    last_metrics jsonb not null default '{}'::jsonb
);

create index if not exists trail_medal_unlocks_owner_time_idx
on public.trail_medal_unlocks (owner_user_id, earned_at desc nulls last, badge_id);

alter table public.trail_medal_unlocks enable row level security;
alter table public.trail_medal_reconcile_state enable row level security;
alter table public.trail_medal_unlocks force row level security;
alter table public.trail_medal_reconcile_state force row level security;
revoke all privileges on table public.trail_medal_unlocks from anon, authenticated;
revoke all privileges on table public.trail_medal_reconcile_state from anon, authenticated;
grant all privileges on table public.trail_medal_unlocks to service_role;
grant all privileges on table public.trail_medal_reconcile_state to service_role;
