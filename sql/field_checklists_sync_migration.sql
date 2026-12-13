-- Cross-device Places and Species checklists.
-- Additive: legacy preferences remain untouched until a client verifies import.

create table if not exists public.field_checklists (
    id uuid primary key,
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    title text not null check (char_length(trim(title)) between 1 and 160),
    kind text not null check (kind in ('places', 'species')),
    revision bigint not null default 1 check (revision > 0),
    created_at timestamptz not null default timezone('utc', now()),
    updated_at timestamptz not null default timezone('utc', now()),
    deleted_at timestamptz
);

create index if not exists field_checklists_owner_updated_idx
on public.field_checklists (owner_user_id, updated_at desc);

create table if not exists public.field_checklist_entries (
    id uuid primary key,
    checklist_id uuid not null references public.field_checklists(id) on delete cascade,
    reference_id text not null check (char_length(trim(reference_id)) between 1 and 512),
    reference_key text not null check (char_length(trim(reference_key)) between 1 and 600),
    name text not null check (char_length(trim(name)) between 1 and 240),
    scientific_name text not null default '' check (char_length(scientific_name) <= 240),
    taxon_id bigint check (taxon_id is null or taxon_id > 0),
    position integer not null default 0 check (position between 0 and 10000),
    revision bigint not null default 1 check (revision > 0),
    created_at timestamptz not null default timezone('utc', now()),
    updated_at timestamptz not null default timezone('utc', now()),
    deleted_at timestamptz
);

create index if not exists field_checklist_entries_checklist_position_idx
on public.field_checklist_entries (checklist_id, position, id);

create unique index if not exists field_checklist_entries_active_reference_idx
on public.field_checklist_entries (checklist_id, reference_key)
where deleted_at is null;

create table if not exists public.field_checklist_operations (
    owner_user_id uuid not null references public.app_users(id) on delete cascade,
    operation_id uuid not null,
    result jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default timezone('utc', now()),
    primary key (owner_user_id, operation_id)
);

alter table public.field_checklists enable row level security;
alter table public.field_checklists force row level security;
alter table public.field_checklist_entries enable row level security;
alter table public.field_checklist_entries force row level security;
alter table public.field_checklist_operations enable row level security;
alter table public.field_checklist_operations force row level security;
revoke all privileges on table public.field_checklists from anon, authenticated;
revoke all privileges on table public.field_checklist_entries from anon, authenticated;
revoke all privileges on table public.field_checklist_operations from anon, authenticated;
grant all privileges on table public.field_checklists to service_role;
grant all privileges on table public.field_checklist_entries to service_role;
grant all privileges on table public.field_checklist_operations to service_role;

create or replace function public.apply_field_checklist_operations(
    p_user_id uuid,
    p_operations jsonb
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
#variable_conflict use_variable
declare
    operation jsonb;
    operation_id uuid;
    operation_kind text;
    saved_result jsonb;
    operation_results jsonb := '[]'::jsonb;
    checklist_row public.field_checklists%rowtype;
    entry_row public.field_checklist_entries%rowtype;
    target_id uuid;
    target_checklist_id uuid;
    expected_revision bigint;
    entry_name text;
    entry_reference text;
    entry_key text;
    entry_taxon bigint;
    entry_position integer;
begin
    if p_user_id is null or not exists (select 1 from public.app_users where id = p_user_id) then
        raise exception 'A canonical HikeJournal account is required.';
    end if;
    if jsonb_typeof(p_operations) <> 'array' or jsonb_array_length(p_operations) > 500 then
        raise exception 'Checklist sync requires an array of at most 500 operations.';
    end if;

    perform pg_advisory_xact_lock(hashtextextended('field-checklists:' || p_user_id::text, 0));

    for operation in select value from jsonb_array_elements(p_operations)
    loop
        operation_id := nullif(operation->>'operation_id', '')::uuid;
        operation_kind := trim(coalesce(operation->>'type', ''));
        if operation_id is null then
            raise exception 'Every checklist operation requires an operation UUID.';
        end if;

        select stored.result into saved_result
        from public.field_checklist_operations as stored
        where stored.owner_user_id = p_user_id and stored.operation_id = operation_id;
        if found then
            operation_results := operation_results || jsonb_build_array(saved_result);
            continue;
        end if;

        target_id := nullif(coalesce(operation->>'id', operation->'list'->>'id', operation->'entry'->>'id'), '')::uuid;
        saved_result := '{}'::jsonb;

        if operation_kind = 'create_list' then
            if target_id is null then raise exception 'Checklist ID is required.'; end if;
            insert into public.field_checklists (id, owner_user_id, title, kind)
            values (
                target_id,
                p_user_id,
                trim(coalesce(operation->'list'->>'title', '')),
                trim(coalesce(operation->'list'->>'kind', ''))
            ) on conflict (id) do nothing;
            select * into checklist_row from public.field_checklists
            where id = target_id and owner_user_id = p_user_id;
            if not found then raise exception 'Checklist is not available to this account.'; end if;
            saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'applied', 'list', to_jsonb(checklist_row));

        elsif operation_kind in ('rename_list', 'delete_list') then
            if target_id is null then raise exception 'Checklist ID is required.'; end if;
            select * into checklist_row from public.field_checklists
            where id = target_id and owner_user_id = p_user_id for update;
            if not found then
                saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'missing', 'id', target_id);
            else
                expected_revision := coalesce(nullif(operation->>'expected_revision', '')::bigint, 0);
                if checklist_row.revision <> expected_revision then
                    saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'conflict', 'list', to_jsonb(checklist_row));
                elsif checklist_row.deleted_at is not null then
                    saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'deleted', 'list', to_jsonb(checklist_row));
                elsif operation_kind = 'rename_list' then
                    update public.field_checklists
                    set title = trim(operation->>'title'), revision = revision + 1,
                        updated_at = timezone('utc', now())
                    where id = target_id returning * into checklist_row;
                    saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'applied', 'list', to_jsonb(checklist_row));
                else
                    update public.field_checklists
                    set deleted_at = timezone('utc', now()), revision = revision + 1,
                        updated_at = timezone('utc', now())
                    where id = target_id returning * into checklist_row;
                    update public.field_checklist_entries
                    set deleted_at = coalesce(deleted_at, timezone('utc', now())),
                        revision = revision + 1, updated_at = timezone('utc', now())
                    where checklist_id = target_id and deleted_at is null;
                    saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'applied', 'list', to_jsonb(checklist_row));
                end if;
            end if;

        elsif operation_kind in ('put_entry', 'delete_entry') then
            target_checklist_id := nullif(operation->'entry'->>'checklist_id', '')::uuid;
            if target_id is null or target_checklist_id is null then raise exception 'Checklist entry and parent IDs are required.'; end if;
            select * into checklist_row from public.field_checklists
            where id = target_checklist_id and owner_user_id = p_user_id and deleted_at is null for update;
            if not found then
                saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'missing_parent', 'checklist_id', target_checklist_id);
            else
                select * into entry_row from public.field_checklist_entries
                where id = target_id and checklist_id = target_checklist_id for update;
                expected_revision := coalesce(nullif(operation->>'expected_revision', '')::bigint, 0);
                if found and entry_row.revision <> expected_revision then
                    saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'conflict', 'entry', to_jsonb(entry_row));
                elsif found and entry_row.deleted_at is not null then
                    saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'deleted', 'entry', to_jsonb(entry_row));
                elsif operation_kind = 'delete_entry' then
                    if not found then
                        saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'missing', 'id', target_id);
                    else
                        update public.field_checklist_entries
                        set deleted_at = timezone('utc', now()), revision = revision + 1,
                            updated_at = timezone('utc', now())
                        where id = target_id returning * into entry_row;
                        saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'applied', 'entry', to_jsonb(entry_row));
                    end if;
                else
                    entry_name := trim(coalesce(operation->'entry'->>'name', ''));
                    entry_reference := trim(coalesce(operation->'entry'->>'reference_id', ''));
                    entry_taxon := nullif(operation->'entry'->>'taxon_id', '')::bigint;
                    entry_position := greatest(0, least(10000, coalesce(nullif(operation->'entry'->>'position', '')::integer, 0)));
                    entry_key := case
                        when checklist_row.kind = 'species' and entry_taxon is not null then 'taxon:' || entry_taxon::text
                        when checklist_row.kind = 'species' then 'key:' || lower(entry_reference)
                        else 'place:' || lower(entry_reference)
                    end;
                    begin
                        if found then
                            update public.field_checklist_entries
                            set reference_id = entry_reference, reference_key = entry_key,
                                name = entry_name,
                                scientific_name = coalesce(operation->'entry'->>'scientific_name', ''),
                                taxon_id = entry_taxon, position = entry_position,
                                revision = revision + 1, updated_at = timezone('utc', now())
                            where id = target_id returning * into entry_row;
                        else
                            insert into public.field_checklist_entries (
                                id, checklist_id, reference_id, reference_key, name,
                                scientific_name, taxon_id, position
                            ) values (
                                target_id, target_checklist_id, entry_reference, entry_key, entry_name,
                                coalesce(operation->'entry'->>'scientific_name', ''), entry_taxon, entry_position
                            ) returning * into entry_row;
                        end if;
                        saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'applied', 'entry', to_jsonb(entry_row));
                    exception when unique_violation then
                        saved_result := jsonb_build_object('operation_id', operation_id, 'status', 'duplicate_reference', 'checklist_id', target_checklist_id);
                    end;
                end if;
            end if;
        else
            raise exception 'Unsupported checklist operation: %', operation_kind;
        end if;

        insert into public.field_checklist_operations (owner_user_id, operation_id, result)
        values (p_user_id, operation_id, saved_result);
        operation_results := operation_results || jsonb_build_array(saved_result);
    end loop;
    return operation_results;
end;
$$;

revoke all on function public.apply_field_checklist_operations(uuid, jsonb) from public, anon, authenticated;
grant execute on function public.apply_field_checklist_operations(uuid, jsonb) to service_role;
