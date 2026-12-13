-- Preserve the exact rank and iconic group in longitudinal identification history.
-- Safe to reapply. Existing rows are backfilled only when they match the current row;
-- unknown historical ranks remain null rather than being invented.

alter table public.identification_events add column if not exists rank text;
alter table public.identification_events add column if not exists iconic_taxon_name text;

update public.identification_events as event
set rank = observation.rank,
    iconic_taxon_name = observation.iconic_taxon_name
from public.species_observations as observation
where observation.id = event.observation_id
  and event.rank is null
  and event.taxon_id is not distinct from observation.taxon_id
  and event.species_taxon_id is not distinct from observation.species_taxon_id
  and event.scientific_name is not distinct from observation.scientific_name;

create or replace function public.capture_identification_event()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    if tg_op = 'INSERT'
       or old.taxon_id is distinct from new.taxon_id
       or old.species_taxon_id is distinct from new.species_taxon_id
       or old.rank is distinct from new.rank
       or old.iconic_taxon_name is distinct from new.iconic_taxon_name
       or old.scientific_name is distinct from new.scientific_name
       or old.common_name is distinct from new.common_name
       or old.identification_confidence is distinct from new.identification_confidence
       or old.identification_provenance is distinct from new.identification_provenance
       or old.status is distinct from new.status then
        insert into public.identification_events (
            observation_id, owner_subject, owner_email, taxon_id, species_taxon_id,
            rank, iconic_taxon_name, scientific_name, common_name, source, confidence,
            source_reference_id, actor, became_current, created_at
        ) values (
            new.id, new.owner_subject, new.owner_email, new.taxon_id, new.species_taxon_id,
            new.rank, new.iconic_taxon_name, new.scientific_name, new.common_name,
            public.hikejournal_normalize_identification_source(new.identification_provenance),
            new.identification_confidence, new.inat_observation_id::text, 'HikeJournal',
            new.status = 'confirmed', timezone('utc', now())
        );
    end if;
    return new;
end;
$$;

revoke all on function public.capture_identification_event() from public, anon, authenticated;
