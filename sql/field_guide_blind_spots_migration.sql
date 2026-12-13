-- HJ-08: explicit photo-view evidence reviews and owner-private suggestion actions.
-- Apply after entitlements_migration.sql. Rollback is additive: stop mobile callers,
-- export the two tables if desired, then drop them. Photos and observations are untouched.

create table if not exists public.field_guide_photo_reviews (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    photo_id uuid not null references public.photos(id) on delete cascade,
    checked boolean not null default false,
    view_tags text[] not null default '{}',
    note text not null default '' check (length(note) <= 500),
    updated_at timestamptz not null default timezone('utc', now()),
    unique (owner_user_id, photo_id),
    check (view_tags <@ array['whole_plant','leaf','flower','fruit','bark','habitat','detail']::text[])
);

create table if not exists public.field_guide_blind_spot_actions (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    subject_key text not null,
    action text not null check (action in ('snoozed','dismissed','not_applicable')),
    snoozed_until date,
    updated_at timestamptz not null default timezone('utc', now()),
    unique (owner_user_id, subject_key)
);

create index if not exists field_guide_photo_reviews_owner_photo_idx
on public.field_guide_photo_reviews (owner_user_id, photo_id);
create index if not exists field_guide_blind_spot_actions_owner_action_idx
on public.field_guide_blind_spot_actions (owner_user_id, action, snoozed_until);

alter table public.field_guide_photo_reviews enable row level security;
alter table public.field_guide_blind_spot_actions enable row level security;
alter table public.field_guide_photo_reviews force row level security;
alter table public.field_guide_blind_spot_actions force row level security;
revoke all privileges on table public.field_guide_photo_reviews from anon, authenticated;
revoke all privileges on table public.field_guide_blind_spot_actions from anon, authenticated;
grant all privileges on table public.field_guide_photo_reviews to service_role;
grant all privileges on table public.field_guide_blind_spot_actions to service_role;
