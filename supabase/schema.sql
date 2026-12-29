-- Monelog: Supabase schema. Paste the whole file into Supabase → SQL Editor → Run.
-- Records, categories and sync columns. Safe to run twice.

create table if not exists public.categories (
  id                  uuid primary key,
  user_id             uuid not null default auth.uid() references auth.users(id) on delete cascade,
  parent_category_id  uuid,
  name                text not null,
  icon                text not null,
  color               integer not null,
  is_income           boolean not null,
  position            integer not null default 0,
  creation_timestamp  bigint not null,
  client_updated_at   bigint not null default 0,
  deleted             boolean not null default false,
  updated_at          timestamptz not null default now()
);

create table if not exists public.transactions (
  id                       uuid primary key,
  user_id                  uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name                     text not null,
  description              text,
  price                    numeric not null,          -- always positive; sign comes from the category
  currency                 char(3) not null,
  category_id              uuid,
  account_id               uuid,
  wishes_id                uuid,
  from_ts                  bigint not null,           -- occurrence time, epoch millis
  to_ts                    bigint not null default 0, -- end of a repeat
  completed                boolean not null,          -- paid
  removed                  boolean not null default false,
  color                    integer not null default 0,
  category_icon_color      integer not null default 0,
  repeat_type              text not null default 'NONE',
  repeat_ends_type         text not null default 'NEVER',
  repeat_every             integer not null default 0,
  repeat_occurrence        integer not null default 0,
  reminder_time            integer not null default 0,
  remind_by                integer not null default 0,
  image_ids                jsonb not null default '[]'::jsonb,
  currency_rate_when_paid  double precision not null default 0,
  imported_from            text,
  client_updated_at        bigint not null default 0,
  deleted                  boolean not null default false,
  updated_at               timestamptz not null default now()
);

create index if not exists transactions_user_updated on public.transactions (user_id, updated_at);
create index if not exists transactions_user_from on public.transactions (user_id, from_ts);
create index if not exists categories_user_updated on public.categories (user_id, updated_at);

-- The server stamps updated_at, so the phone can ask "what changed since my last pull?"
create or replace function public.touch_updated_at() returns trigger
language plpgsql as $$ begin new.updated_at := clock_timestamp(); return new; end $$;

drop trigger if exists touch_transactions on public.transactions;
create trigger touch_transactions before insert or update on public.transactions
  for each row execute function public.touch_updated_at();
drop trigger if exists touch_categories on public.categories;
create trigger touch_categories before insert or update on public.categories
  for each row execute function public.touch_updated_at();

-- Row Level Security: each signed-in user sees and writes only their own rows.
alter table public.transactions enable row level security;
alter table public.categories  enable row level security;

drop policy if exists "own transactions" on public.transactions;
create policy "own transactions" on public.transactions for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
drop policy if exists "own categories" on public.categories;
create policy "own categories" on public.categories for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

grant select, insert, update on public.transactions, public.categories to authenticated;

-- Recurring records (also in migrations/002_recurring.sql for existing projects).

alter table public.transactions add column if not exists base_id uuid;
alter table public.transactions add column if not exists base_date date;
create index if not exists transactions_base on public.transactions (base_id, base_date);

create table if not exists public.recurrences (
  id                 uuid primary key,
  user_id            uuid not null default auth.uid() references auth.users(id) on delete cascade,
  name               text not null,
  description        text,
  price              numeric not null,           -- always positive; sign comes from the category
  currency           char(3) not null,
  category_id        uuid,
  start_ts           bigint not null,            -- first occurrence, epoch millis (its time of day is reused)
  repeat_type        text not null,              -- DAY, WEEK, MONTH, LAST_DAY_OF_MONTH
  repeat_every       integer not null default 1,
  ends_type          text not null default 'NEVER', -- NEVER, COUNT, DATE
  occurrences        integer not null default 0, -- for COUNT
  end_date           date,                       -- for DATE, inclusive
  client_updated_at  bigint not null default 0,
  deleted            boolean not null default false,
  updated_at         timestamptz not null default now()
);
create index if not exists recurrences_user_updated on public.recurrences (user_id, updated_at);

drop trigger if exists touch_recurrences on public.recurrences;
create trigger touch_recurrences before insert or update on public.recurrences
  for each row execute function public.touch_updated_at();

alter table public.recurrences enable row level security;
drop policy if exists "own recurrences" on public.recurrences;
create policy "own recurrences" on public.recurrences for all to authenticated
  using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
grant select, insert, update on public.recurrences to authenticated;

-- Where records were made (also in migrations/003_locations.sql for existing projects).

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
