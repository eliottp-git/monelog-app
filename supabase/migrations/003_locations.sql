-- Monelog migration 003: locations. Paste into Supabase → SQL Editor → Run. Safe to run twice.
-- Where a record was made, in a table of its own: id = the record's id. No existing table changes, so
-- older versions of the app keep working, and an app that finds no such table keeps locations on the phone.
-- A removed location keeps its row (deleted = true) with the position and names erased.

create table if not exists public.transaction_locations (
  id                 uuid primary key,           -- the record's id in transactions
  user_id            uuid not null default auth.uid() references auth.users(id) on delete cascade,
  latitude           double precision not null,
  longitude          double precision not null,
  accuracy_m         double precision,           -- radius in metres; null when picked by hand
  approximate        boolean not null default false,
  country_code       text,                       -- ISO 3166, such as ES
  region             text,
  city               text,
  place_source       text not null default 'PENDING', -- PENDING, LOOKUP, MANUAL
  client_updated_at  bigint not null default 0,
  deleted            boolean not null default false,
  updated_at         timestamptz not null default now()
);
create index if not exists transaction_locations_user_updated on public.transaction_locations (user_id, updated_at);

drop trigger if exists touch_transaction_locations on public.transaction_locations;
create trigger touch_transaction_locations before insert or update on public.transaction_locations
  for each row execute function public.touch_updated_at();

alter table public.transaction_locations enable row level security;
drop policy if exists "own transaction_locations" on public.transaction_locations;
create policy "own transaction_locations" on public.transaction_locations for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
grant select, insert, update on public.transaction_locations to authenticated;

notify pgrst, 'reload schema';
