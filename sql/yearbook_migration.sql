-- HJ-11: user-owned report preferences and editorial choices for generated editions.
-- Editions themselves are computed from journal events; no scheduled jobs or copied
-- personal summaries are required. Rollback is additive and leaves the source journal intact.

create table if not exists public.journal_report_preferences (
    owner_user_id uuid primary key references public.app_users(id) on delete cascade,
    time_zone text not null default 'UTC' check (length(time_zone) between 1 and 80),
    updated_at timestamptz not null default timezone('utc', now())
);

create table if not exists public.journal_yearbook_edits (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    period_type text not null check (period_type in ('month','year')),
    period_start date not null,
    cover_photo_id uuid references public.photos(id) on delete set null,
    hidden_photo_ids uuid[] not null default '{}',
    note text not null default '' check (length(note) <= 500),
    updated_at timestamptz not null default timezone('utc', now()),
    unique (owner_user_id, period_type, period_start)
);

alter table public.journal_report_preferences enable row level security;
alter table public.journal_yearbook_edits enable row level security;
alter table public.journal_report_preferences force row level security;
alter table public.journal_yearbook_edits force row level security;
revoke all privileges on table public.journal_report_preferences from anon, authenticated;
revoke all privileges on table public.journal_yearbook_edits from anon, authenticated;
grant all privileges on table public.journal_report_preferences to service_role;
grant all privileges on table public.journal_yearbook_edits to service_role;
