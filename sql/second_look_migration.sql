-- HJ-07: durable owner-private identification questions and review opportunities.
-- Apply after entitlements_migration.sql, longitudinal_intelligence_migration.sql,
-- identification_event_details_migration.sql, and inat_review_migration.sql.
-- Rollback: stop mobile callers, export these tables if retaining audit data, then
-- drop the candidate trigger/function and these additive tables. Existing photos,
-- observations, identifications, annotations, and hikes are not rewritten.

create table if not exists public.second_look_candidates (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    source_event_id uuid not null references public.identification_events(id) on delete cascade,
    changed_observation_id uuid not null references public.species_observations(id) on delete cascade,
    related_observation_id uuid not null references public.species_observations(id) on delete cascade,
    former_taxon_id bigint not null,
    former_name text,
    former_rank text,
    related_revision timestamptz,
    match_reason text not null default 'same_confirmed_taxon',
    status text not null default 'open' check (status in ('open','kept','changed','unresolved','revisit','dismissed')),
    decision_note text,
    created_at timestamptz not null default timezone('utc', now()),
    updated_at timestamptz not null default timezone('utc', now()),
    unique (source_event_id, related_observation_id)
);

create table if not exists public.journal_research_questions (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    operation_id uuid,
    observation_id uuid references public.species_observations(id) on delete set null,
    anchor_photo_id uuid references public.photos(id) on delete set null,
    hike_id uuid references public.hikes(id) on delete set null,
    source_candidate_id uuid unique references public.second_look_candidates(id) on delete set null,
    question text not null check (length(trim(question)) between 1 and 1000),
    tentative_taxon_id bigint,
    tentative_name text,
    candidate_taxa jsonb not null default '[]'::jsonb check (jsonb_typeof(candidate_taxa) = 'array'),
    evidence text not null default '' check (length(evidence) <= 4000),
    private_lat double precision check (private_lat is null or private_lat between -90 and 90),
    private_lng double precision check (private_lng is null or private_lng between -180 and 180),
    revisit_on date,
    snoozed_until date,
    status text not null default 'open' check (status in ('open','snoozed','resolved','dismissed')),
    resolution_note text,
    created_at timestamptz not null default timezone('utc', now()),
    updated_at timestamptz not null default timezone('utc', now()),
    check ((private_lat is null) = (private_lng is null))
);
alter table public.journal_research_questions add column if not exists operation_id uuid;

create unique index if not exists journal_research_questions_owner_operation_idx
on public.journal_research_questions (owner_user_id, operation_id)
where operation_id is not null;

create table if not exists public.journal_research_question_photos (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    question_id uuid not null references public.journal_research_questions(id) on delete cascade,
    photo_id uuid not null references public.photos(id) on delete cascade,
    role text not null default 'linked' check (role in ('anchor','linked','evidence')),
    created_at timestamptz not null default timezone('utc', now()),
    unique (question_id, photo_id)
);

create table if not exists public.journal_research_question_events (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    question_id uuid not null references public.journal_research_questions(id) on delete cascade,
    event_type text not null check (event_type in ('created','linked_photo','snoozed','reopened','resolved','dismissed','edited')),
    operation_id uuid,
    details jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default timezone('utc', now())
);
alter table public.journal_research_question_events add column if not exists operation_id uuid;

create unique index if not exists journal_research_question_events_owner_operation_idx
on public.journal_research_question_events (owner_user_id, operation_id)
where operation_id is not null;

create table if not exists public.second_look_operations (
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    operation_id uuid not null,
    result jsonb not null,
    created_at timestamptz not null default timezone('utc', now()),
    primary key (owner_user_id, operation_id)
);

create index if not exists second_look_owner_status_created_idx
on public.second_look_candidates (owner_user_id, status, created_at desc);
create index if not exists second_look_related_observation_idx
on public.second_look_candidates (related_observation_id, status);
create index if not exists research_questions_owner_status_revisit_idx
on public.journal_research_questions (owner_user_id, status, revisit_on);
create index if not exists research_question_photos_photo_idx
on public.journal_research_question_photos (photo_id);
create index if not exists research_question_events_question_created_idx
on public.journal_research_question_events (question_id, created_at);

create or replace function public.queue_second_look_on_identification_change()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
    owner_id uuid;
    former_id bigint;
    former_label text;
    current_event_id uuid;
begin
    if old.status <> 'confirmed' or new.status <> 'confirmed' then
        return new;
    end if;
    if old.taxon_id is not distinct from new.taxon_id
       and old.species_taxon_id is not distinct from new.species_taxon_id
       and old.scientific_name is not distinct from new.scientific_name then
        return new;
    end if;

    former_id := coalesce(old.taxon_id, old.species_taxon_id);
    if former_id is null then
        return new;
    end if;
    former_label := coalesce(nullif(trim(old.scientific_name), ''), nullif(trim(old.common_name), ''));
    select photo.owner_user_id into owner_id from public.photos as photo where photo.id = new.photo_id;
    if owner_id is null then
        return new;
    end if;
    select event.id into current_event_id
    from public.identification_events as event
    where event.observation_id = new.id
    order by event.created_at desc, event.id desc
    limit 1;
    if current_event_id is null then
        return new;
    end if;

    insert into public.second_look_candidates (
        owner_user_id, source_event_id, changed_observation_id, related_observation_id,
        former_taxon_id, former_name, former_rank, related_revision
    )
    select owner_id, current_event_id, new.id, sibling.id, former_id, former_label, old.rank, sibling.updated_at
    from public.species_observations as sibling
    join public.photos as sibling_photo on sibling_photo.id = sibling.photo_id
    where sibling.id <> new.id
      and sibling.status = 'confirmed'
      and sibling_photo.owner_user_id = owner_id
      and (sibling.species_taxon_id = former_id or sibling.taxon_id = former_id)
    on conflict (source_event_id, related_observation_id) do nothing;
    return new;
end;
$$;

drop trigger if exists species_observations_queue_second_look on public.species_observations;
create trigger species_observations_queue_second_look
after update on public.species_observations
for each row execute function public.queue_second_look_on_identification_change();

create or replace function public.touch_research_question_updated_at()
returns trigger language plpgsql as $$
begin new.updated_at = timezone('utc', now()); return new; end;
$$;

create or replace function public.decide_second_look_candidate(
    p_user_id uuid,
    p_candidate_id uuid,
    p_operation_id uuid,
    p_expected_revision timestamptz,
    p_action text,
    p_taxon_id bigint default null,
    p_species_taxon_id bigint default null,
    p_rank text default null,
    p_iconic_taxon_name text default null,
    p_common_name text default null,
    p_scientific_name text default null,
    p_question text default null,
    p_candidate_taxa jsonb default '[]'::jsonb,
    p_note text default ''
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    prior_result jsonb;
    candidate public.second_look_candidates;
    target public.species_observations;
    target_photo public.photos;
    next_status text;
    question_row public.journal_research_questions;
    result jsonb;
begin
    if p_action not in ('keep','change_id','leave_unresolved','revisit','dismiss') then
        raise exception 'Unsupported Second Look decision.';
    end if;
    select stored.result into prior_result
    from public.second_look_operations as stored
    where stored.owner_user_id = p_user_id and stored.operation_id = p_operation_id;
    if prior_result is not null then return prior_result; end if;

    select * into candidate from public.second_look_candidates
    where id = p_candidate_id and owner_user_id = p_user_id and status = 'open'
    for update;
    if candidate.id is null then raise exception 'Second Look item is stale or unavailable.'; end if;
    select observation.* into target
    from public.species_observations as observation
    join public.photos as photo on photo.id = observation.photo_id and photo.owner_user_id = p_user_id
    where observation.id = candidate.related_observation_id;
    if target.id is null then raise exception 'Related observation is no longer available.'; end if;
    select * into target_photo from public.photos where id = target.photo_id and owner_user_id = p_user_id;
    if target_photo.id is null then raise exception 'Related photo is no longer available.'; end if;
    if p_expected_revision is not null and target.updated_at is distinct from p_expected_revision then
        raise exception 'Related observation changed. Refresh the comparison.';
    end if;

    if p_action = 'change_id' then
        if p_taxon_id is null or coalesce(trim(p_common_name), '') = '' or coalesce(trim(p_scientific_name), '') = '' then
            raise exception 'A taxon and both display names are required to change this identification.';
        end if;
        update public.species_observations
        set taxon_id = p_taxon_id,
            species_taxon_id = p_species_taxon_id,
            rank = nullif(trim(p_rank), ''),
            iconic_taxon_name = nullif(trim(p_iconic_taxon_name), ''),
            common_name = trim(p_common_name),
            scientific_name = trim(p_scientific_name),
            source = 'manual_override',
            identification_provenance = 'user',
            identification_confidence = 'confident',
            confidence = 1.0
        where id = target.id and updated_at = target.updated_at;
        if not found then raise exception 'Related observation changed. Refresh the comparison.'; end if;
        next_status := 'changed';
    elsif p_action = 'keep' then
        next_status := 'kept';
    elsif p_action = 'dismiss' then
        next_status := 'dismissed';
    elsif p_action in ('leave_unresolved','revisit') then
        if coalesce(trim(p_question), '') = '' then raise exception 'A revisit question is required.'; end if;
        insert into public.journal_research_questions (
            owner_user_id, observation_id, anchor_photo_id, hike_id, source_candidate_id,
            question, tentative_taxon_id, tentative_name, candidate_taxa, evidence, status
        ) values (
            p_user_id, target.id, target_photo.id, target.hike_id, candidate.id,
            trim(p_question), target.species_taxon_id, coalesce(target.common_name, target.scientific_name),
            coalesce(p_candidate_taxa, '[]'::jsonb), coalesce(p_note, ''), 'open'
        ) returning * into question_row;
        insert into public.journal_research_question_photos (owner_user_id, question_id, photo_id, role)
        values (p_user_id, question_row.id, target_photo.id, 'anchor')
        on conflict (question_id, photo_id) do nothing;
        insert into public.journal_research_question_events (owner_user_id, question_id, event_type, details)
        values (p_user_id, question_row.id, 'created', jsonb_build_object('source_candidate_id', candidate.id, 'decision', p_action));
        next_status := case when p_action = 'revisit' then 'revisit' else 'unresolved' end;
    end if;

    update public.second_look_candidates
    set status = next_status, decision_note = left(coalesce(p_note, ''), 1000), updated_at = timezone('utc', now())
    where id = candidate.id and owner_user_id = p_user_id and status = 'open';
    if not found then raise exception 'Second Look item was already decided.'; end if;
    result := jsonb_build_object(
        'candidate_id', candidate.id,
        'status', next_status,
        'observation_id', target.id,
        'updated_at', (select updated_at from public.species_observations where id = target.id),
        'question', case when question_row.id is null then null else to_jsonb(question_row) end
    );
    insert into public.second_look_operations (owner_user_id, operation_id, result)
    values (p_user_id, p_operation_id, result);
    return result;
end;
$$;

drop trigger if exists research_questions_touch_updated_at on public.journal_research_questions;
create trigger research_questions_touch_updated_at
before update on public.journal_research_questions
for each row execute function public.touch_research_question_updated_at();

alter table public.second_look_candidates enable row level security;
alter table public.journal_research_questions enable row level security;
alter table public.journal_research_question_photos enable row level security;
alter table public.journal_research_question_events enable row level security;
alter table public.second_look_operations enable row level security;
alter table public.second_look_candidates force row level security;
alter table public.journal_research_questions force row level security;
alter table public.journal_research_question_photos force row level security;
alter table public.journal_research_question_events force row level security;
alter table public.second_look_operations force row level security;

revoke all privileges on table public.second_look_candidates from anon, authenticated;
revoke all privileges on table public.journal_research_questions from anon, authenticated;
revoke all privileges on table public.journal_research_question_photos from anon, authenticated;
revoke all privileges on table public.journal_research_question_events from anon, authenticated;
revoke all privileges on table public.second_look_operations from anon, authenticated;
grant all privileges on table public.second_look_candidates to service_role;
grant all privileges on table public.journal_research_questions to service_role;
grant all privileges on table public.journal_research_question_photos to service_role;
grant all privileges on table public.journal_research_question_events to service_role;
grant all privileges on table public.second_look_operations to service_role;

revoke all on function public.queue_second_look_on_identification_change() from public, anon, authenticated;
revoke all on function public.touch_research_question_updated_at() from public, anon, authenticated;
revoke all on function public.decide_second_look_candidate(uuid,uuid,uuid,timestamptz,text,bigint,bigint,text,text,text,text,text,jsonb,text) from public, anon, authenticated;
grant execute on function public.decide_second_look_candidate(uuid,uuid,uuid,timestamptz,text,bigint,bigint,text,text,text,text,text,jsonb,text) to service_role;
