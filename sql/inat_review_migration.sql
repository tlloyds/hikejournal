-- Durable, owner-scoped iNaturalist change checks and compare-and-set writes.
-- Rollback: stop using the HJ-03 endpoints, then drop the functions/tables and
-- the additive species_observations.updated_at column after exporting decisions.

alter table public.species_observations
    add column if not exists updated_at timestamptz not null default timezone('utc', now());

create or replace function public.touch_species_observation_updated_at()
returns trigger
language plpgsql
set search_path = public
as $$
begin
    new.updated_at := timezone('utc', now());
    return new;
end;
$$;

drop trigger if exists species_observations_touch_updated_at on public.species_observations;
create trigger species_observations_touch_updated_at
before update on public.species_observations
for each row execute function public.touch_species_observation_updated_at();

create table if not exists public.inat_update_jobs (
    id uuid primary key default gen_random_uuid(),
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    status text not null default 'running'
        check (status in ('running', 'complete', 'paused', 'reconnect_required', 'failed')),
    observation_refs jsonb not null default '[]'::jsonb,
    results jsonb not null default '[]'::jsonb,
    next_cursor integer not null default 0 check (next_cursor >= 0),
    checked_count integer not null default 0 check (checked_count >= 0),
    total_count integer not null default 0 check (total_count >= 0),
    last_successful_check_at timestamptz,
    error text,
    created_at timestamptz not null default timezone('utc', now()),
    updated_at timestamptz not null default timezone('utc', now())
);

create index if not exists inat_update_jobs_owner_updated_idx
on public.inat_update_jobs (owner_user_id, updated_at desc);

create table if not exists public.inat_sync_decisions (
    id uuid primary key default gen_random_uuid(),
    operation_id uuid not null,
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    observation_id uuid not null references public.species_observations(id) on delete cascade,
    inat_observation_id bigint not null,
    local_taxon_id bigint,
    remote_taxon_id bigint,
    decision text not null check (decision in ('keep_mine', 'review_later', 'accepted')),
    result jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default timezone('utc', now()),
    updated_at timestamptz not null default timezone('utc', now()),
    unique (owner_user_id, operation_id),
    unique (owner_user_id, observation_id, inat_observation_id, local_taxon_id, remote_taxon_id)
);

create index if not exists inat_sync_decisions_owner_idx
on public.inat_sync_decisions (owner_user_id, observation_id);

create table if not exists public.inat_sync_operations (
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    operation_id uuid not null,
    result jsonb not null,
    created_at timestamptz not null default timezone('utc', now()),
    primary key (owner_user_id, operation_id)
);

create or replace function public.record_inat_sync_decision(
    p_user_id uuid,
    p_operation_id uuid,
    p_observation_id uuid,
    p_inat_observation_id bigint,
    p_local_taxon_id bigint,
    p_remote_taxon_id bigint,
    p_decision text,
    p_result jsonb
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    previous_result jsonb;
begin
    if p_decision not in ('keep_mine', 'review_later') then
        raise exception 'Unsupported non-mutating iNaturalist decision.' using errcode = '22023';
    end if;
    select decision.result into previous_result
    from public.inat_sync_decisions as decision
    where decision.owner_user_id = p_user_id and decision.operation_id = p_operation_id;
    if previous_result is not null then
        return previous_result;
    end if;
    insert into public.inat_sync_decisions (
        operation_id, owner_user_id, observation_id, inat_observation_id,
        local_taxon_id, remote_taxon_id, decision, result
    )
    select p_operation_id, p_user_id, observation.id, p_inat_observation_id,
        p_local_taxon_id, p_remote_taxon_id, p_decision, p_result
    from public.species_observations as observation
    join public.photos as photo on photo.id = observation.photo_id
    where observation.id = p_observation_id
      and photo.owner_user_id = p_user_id
      and observation.status = 'confirmed';
    if not found then
        raise exception 'Observation is no longer available to this account.' using errcode = 'P0002';
    end if;
    return p_result;
end;
$$;

create or replace function public.apply_inat_observation_sync(
    p_user_id uuid,
    p_observation_id uuid,
    p_expected_updated_at timestamptz,
    p_expected_taxon_id bigint,
    p_expected_inat_observation_id bigint,
    p_snapshot jsonb,
    p_operation_id uuid
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    previous_result jsonb;
    current_row public.species_observations;
    updated_row public.species_observations;
    v_taxon_id bigint;
    v_taxon_rank text;
    snapshot jsonb;
    result jsonb;
begin
    if p_user_id is null or p_operation_id is null or p_snapshot is null then
        raise exception 'Owner, operation ID and iNaturalist snapshot are required.' using errcode = '22023';
    end if;

    select stored.result into previous_result
    from public.inat_sync_operations as stored
    where stored.owner_user_id = p_user_id and stored.operation_id = p_operation_id;
    if previous_result is not null then
        return previous_result;
    end if;

    select observation.* into current_row
    from public.species_observations as observation
    join public.photos as photo on photo.id = observation.photo_id
    where observation.id = p_observation_id
      and photo.owner_user_id = p_user_id
      and observation.status = 'confirmed'
    for update of observation;

    if not found then
        raise exception 'Observation is no longer available to this account.' using errcode = 'P0002';
    end if;
    if current_row.updated_at is distinct from p_expected_updated_at
       or current_row.taxon_id is distinct from p_expected_taxon_id
       or current_row.inat_observation_id is distinct from p_expected_inat_observation_id then
        raise exception 'The journal identification changed after this comparison. Refresh it before accepting.' using errcode = '40001';
    end if;

    begin
        v_taxon_id := nullif(p_snapshot->>'taxon_id', '')::bigint;
    exception when invalid_text_representation then
        raise exception 'iNaturalist taxon ID is invalid.' using errcode = '22023';
    end;
    v_taxon_rank := nullif(trim(p_snapshot->>'rank'), '');
    if v_taxon_id is null then
        raise exception 'iNaturalist did not provide a current taxon.' using errcode = '22023';
    end if;

    snapshot := jsonb_build_object(
        'taxon_id', v_taxon_id,
        'species_taxon_id', nullif(p_snapshot->>'species_taxon_id', '')::bigint,
        'rank', v_taxon_rank,
        'common_name', nullif(trim(p_snapshot->>'common_name'), ''),
        'scientific_name', nullif(trim(p_snapshot->>'scientific_name'), ''),
        'community_taxon_id', nullif(p_snapshot->>'community_taxon_id', '')::bigint,
        'quality_grade', nullif(trim(p_snapshot->>'quality_grade'), ''),
        'observation_updated_at', nullif(trim(p_snapshot->>'observation_updated_at'), ''),
        'observation_id', current_row.inat_observation_id,
        'uri', coalesce(nullif(trim(p_snapshot->>'uri'), ''), current_row.inat_observation_url)
    );

    update public.species_observations
    set taxon_id = v_taxon_id,
        species_taxon_id = coalesce(
            nullif(p_snapshot->>'species_taxon_id', '')::bigint,
            case when v_taxon_rank = 'species' then v_taxon_id else null end
        ),
        rank = v_taxon_rank,
        iconic_taxon_name = nullif(trim(p_snapshot->>'iconic_taxon_name'), ''),
        common_name = coalesce(nullif(trim(p_snapshot->>'common_name'), ''), nullif(trim(p_snapshot->>'scientific_name'), '')),
        scientific_name = coalesce(nullif(trim(p_snapshot->>'scientific_name'), ''), nullif(trim(p_snapshot->>'common_name'), '')),
        inat_observation_url = coalesce(nullif(trim(p_snapshot->>'uri'), ''), inat_observation_url),
        identification_confidence = 'externally_confirmed',
        identification_provenance = 'inat_community',
        source = 'inaturalist_sync',
        raw_response_json = coalesce(raw_response_json, '{}'::jsonb) || jsonb_build_object(
            'inat_sync_last_accepted', snapshot,
            'inat_sync_previous_taxon_id', current_row.taxon_id,
            'inat_sync_accepted_at', timezone('utc', now())
        )
    where id = p_observation_id
    returning * into updated_row;

    result := jsonb_build_object(
        'observation_id', updated_row.id,
        'taxon_id', updated_row.taxon_id,
        'previous_taxon_id', current_row.taxon_id,
        'inat_observation_id', updated_row.inat_observation_id,
        'updated_at', updated_row.updated_at
    );
    insert into public.inat_sync_operations (owner_user_id, operation_id, result)
    values (p_user_id, p_operation_id, result);
    insert into public.inat_sync_decisions (
        operation_id, owner_user_id, observation_id, inat_observation_id,
        local_taxon_id, remote_taxon_id, decision, result
    ) values (
        p_operation_id, p_user_id, p_observation_id, current_row.inat_observation_id,
        current_row.taxon_id, v_taxon_id, 'accepted',
        jsonb_build_object('decision', 'accept', 'result', result)
    );
    return result;
end;
$$;

alter table public.inat_update_jobs enable row level security;
alter table public.inat_update_jobs force row level security;
alter table public.inat_sync_decisions enable row level security;
alter table public.inat_sync_decisions force row level security;
alter table public.inat_sync_operations enable row level security;
alter table public.inat_sync_operations force row level security;

revoke all privileges on table public.inat_update_jobs from anon, authenticated;
revoke all privileges on table public.inat_sync_decisions from anon, authenticated;
revoke all privileges on table public.inat_sync_operations from anon, authenticated;
grant all privileges on table public.inat_update_jobs to service_role;
grant all privileges on table public.inat_sync_decisions to service_role;
grant all privileges on table public.inat_sync_operations to service_role;
revoke execute on function public.apply_inat_observation_sync(uuid, uuid, timestamptz, bigint, bigint, jsonb, uuid)
from public, anon, authenticated;
grant execute on function public.apply_inat_observation_sync(uuid, uuid, timestamptz, bigint, bigint, jsonb, uuid)
to service_role;
revoke execute on function public.record_inat_sync_decision(uuid, uuid, uuid, bigint, bigint, bigint, text, jsonb)
from public, anon, authenticated;
grant execute on function public.record_inat_sync_decision(uuid, uuid, uuid, bigint, bigint, bigint, text, jsonb)
to service_role;

-- Repeatable sanity checks after applying:
-- select count(*) from public.inat_update_jobs;
-- select count(*) from public.inat_sync_decisions;
-- select count(*) from public.species_observations where updated_at is null;
