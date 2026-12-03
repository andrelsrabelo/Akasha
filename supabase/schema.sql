-- ============================================================================
-- AKASHA — Schema Supabase Multi-usuário (PostgreSQL + RLS)
-- Tabelas: user_settings, series_metadata, reading_progress, user_collection
-- ============================================================================

create extension if not exists "pgcrypto";

create or replace function public.handle_updated_at()
returns trigger
language plpgsql
as $$
begin
  new.updated_at = timezone('utc', now());
  return new;
end;
$$;

-- ============================================================================
-- 1. user_settings (Configuração de biblioteca por usuário: Google Drive ou Local)
-- ============================================================================
create table if not exists public.user_settings (
  user_id uuid primary key references auth.users (id) on delete cascade,
  source_type text not null default 'gdrive'
    check (source_type in ('gdrive', 'local')),
  gdrive_folder_url text,
  gdrive_root_folder_id text,
  local_directory_uri text,
  updated_at timestamptz not null default timezone('utc', now())
);

drop trigger if exists trg_user_settings_updated_at on public.user_settings;
create trigger trg_user_settings_updated_at
  before update on public.user_settings
  for each row execute function public.handle_updated_at();

alter table public.user_settings enable row level security;

drop policy if exists "user_settings_select_own" on public.user_settings;
create policy "user_settings_select_own"
  on public.user_settings
  for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists "user_settings_insert_own" on public.user_settings;
create policy "user_settings_insert_own"
  on public.user_settings
  for insert
  to authenticated
  with check (auth.uid() = user_id);

drop policy if exists "user_settings_update_own" on public.user_settings;
create policy "user_settings_update_own"
  on public.user_settings
  for update
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

drop policy if exists "user_settings_delete_own" on public.user_settings;
create policy "user_settings_delete_own"
  on public.user_settings
  for delete
  to authenticated
  using (auth.uid() = user_id);

-- ============================================================================
-- 2. series_metadata (Cache global inteligente enriquecido via Groq AI)
--    Leitura pública para autenticados, escrita via app
-- ============================================================================
create table if not exists public.series_metadata (
  series_slug text primary key,
  publisher_name text not null,
  clean_title text not null,
  authors text not null default 'Autor Desconhecido',
  synopsis text not null default '',
  release_period text not null default '',
  status text not null default 'EM ANDAMENTO'
    check (status in ('EM ANDAMENTO', 'COMPLETO', 'BLACK LABEL', 'CLÁSSICO')),
  genres jsonb not null default '[]'::jsonb,
  imprint_badge text not null default '',
  updated_at timestamptz not null default timezone('utc', now())
);

create index if not exists idx_series_metadata_publisher
  on public.series_metadata (publisher_name);

create index if not exists idx_series_metadata_status
  on public.series_metadata (status);

drop trigger if exists trg_series_metadata_updated_at on public.series_metadata;
create trigger trg_series_metadata_updated_at
  before update on public.series_metadata
  for each row execute function public.handle_updated_at();

alter table public.series_metadata enable row level security;

drop policy if exists "series_metadata_select_authenticated" on public.series_metadata;
create policy "series_metadata_select_authenticated"
  on public.series_metadata
  for select
  to authenticated
  using (true);

drop policy if exists "series_metadata_insert_authenticated" on public.series_metadata;
create policy "series_metadata_insert_authenticated"
  on public.series_metadata
  for insert
  to authenticated
  with check (true);

drop policy if exists "series_metadata_update_authenticated" on public.series_metadata;
create policy "series_metadata_update_authenticated"
  on public.series_metadata
  for update
  to authenticated
  using (true)
  with check (true);

-- ============================================================================
-- 3. reading_progress (Isolada por user_id, compatível com Drive e Local)
-- ============================================================================
create table if not exists public.reading_progress (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  item_key text not null,
  series_slug text not null,
  series_title text not null,
  issue_title text not null,
  current_page integer not null default 1 check (current_page >= 1),
  total_pages integer not null default 1 check (total_pages >= 1),
  percentage numeric(5, 2) not null default 0 check (percentage >= 0 and percentage <= 100),
  is_completed boolean not null default false,
  updated_at timestamptz not null default timezone('utc', now()),
  constraint reading_progress_user_item_unique unique (user_id, item_key)
);

create index if not exists idx_reading_progress_user_updated
  on public.reading_progress (user_id, updated_at desc);

create index if not exists idx_reading_progress_user_series
  on public.reading_progress (user_id, series_slug);

drop trigger if exists trg_reading_progress_updated_at on public.reading_progress;
create trigger trg_reading_progress_updated_at
  before update on public.reading_progress
  for each row execute function public.handle_updated_at();

alter table public.reading_progress enable row level security;

drop policy if exists "reading_progress_select_own" on public.reading_progress;
create policy "reading_progress_select_own"
  on public.reading_progress
  for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists "reading_progress_insert_own" on public.reading_progress;
create policy "reading_progress_insert_own"
  on public.reading_progress
  for insert
  to authenticated
  with check (auth.uid() = user_id);

drop policy if exists "reading_progress_update_own" on public.reading_progress;
create policy "reading_progress_update_own"
  on public.reading_progress
  for update
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

drop policy if exists "reading_progress_delete_own" on public.reading_progress;
create policy "reading_progress_delete_own"
  on public.reading_progress
  for delete
  to authenticated
  using (auth.uid() = user_id);

-- ============================================================================
-- 4. user_collection (Isolada por user_id, indexada por series_slug)
-- ============================================================================
create table if not exists public.user_collection (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  series_slug text not null,
  added_at timestamptz not null default timezone('utc', now()),
  constraint user_collection_user_series_unique unique (user_id, series_slug)
);

create index if not exists idx_user_collection_user
  on public.user_collection (user_id, added_at desc);

alter table public.user_collection enable row level security;

drop policy if exists "user_collection_select_own" on public.user_collection;
create policy "user_collection_select_own"
  on public.user_collection
  for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists "user_collection_insert_own" on public.user_collection;
create policy "user_collection_insert_own"
  on public.user_collection
  for insert
  to authenticated
  with check (auth.uid() = user_id);

drop policy if exists "user_collection_delete_own" on public.user_collection;
create policy "user_collection_delete_own"
  on public.user_collection
  for delete
  to authenticated
  using (auth.uid() = user_id);

-- ============================================================================
-- 5. Permissões de acesso PostgREST
-- ============================================================================
grant usage on schema public to anon, authenticated;

grant select, insert, update, delete on table public.user_settings to authenticated;
grant select, insert, update on table public.series_metadata to authenticated;
grant select, insert, update, delete on table public.reading_progress to authenticated;
grant select, insert, delete on table public.user_collection to authenticated;
