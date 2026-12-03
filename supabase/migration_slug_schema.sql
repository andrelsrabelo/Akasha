-- ============================================================================
-- AKASHA — Migração Segura (Sem perda de dados)
-- Preserva `user_settings` (dados e colunas existentes) e renomeia colunas
-- antigas (`series_folder_id` -> `series_slug`, `comic_file_id` -> `item_key`)
-- ============================================================================

-- 1. Função handle_updated_at com search_path seguro
create or replace function public.handle_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  new.updated_at = timezone('utc', now());
  return new;
end;
$$;

-- 2. user_settings (preserva dados e colunas existentes; garante RLS otimizada)
alter table public.user_settings enable row level security;

drop policy if exists "user_settings_select_own" on public.user_settings;
create policy "user_settings_select_own"
  on public.user_settings
  for select
  to authenticated
  using ((select auth.uid()) = user_id);

drop policy if exists "user_settings_insert_own" on public.user_settings;
create policy "user_settings_insert_own"
  on public.user_settings
  for insert
  to authenticated
  with check ((select auth.uid()) = user_id);

drop policy if exists "user_settings_update_own" on public.user_settings;
create policy "user_settings_update_own"
  on public.user_settings
  for update
  to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);

drop policy if exists "user_settings_delete_own" on public.user_settings;
create policy "user_settings_delete_own"
  on public.user_settings
  for delete
  to authenticated
  using ((select auth.uid()) = user_id);

drop trigger if exists trg_user_settings_updated_at on public.user_settings;
create trigger trg_user_settings_updated_at
  before update on public.user_settings
  for each row execute function public.handle_updated_at();

-- 3. series_metadata: migra series_folder_id -> series_slug e RLS para autenticados
do $$
begin
  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public'
      and table_name = 'series_metadata'
      and column_name = 'series_folder_id'
  ) then
    alter table public.series_metadata rename column series_folder_id to series_slug;
  end if;
end $$;

alter table public.series_metadata enable row level security;

drop policy if exists "series_metadata_select_all" on public.series_metadata;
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

-- 4. reading_progress: migra comic_file_id -> item_key e series_folder_id -> series_slug
do $$
begin
  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public'
      and table_name = 'reading_progress'
      and column_name = 'comic_file_id'
  ) then
    alter table public.reading_progress rename column comic_file_id to item_key;
  end if;

  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public'
      and table_name = 'reading_progress'
      and column_name = 'series_folder_id'
  ) then
    alter table public.reading_progress rename column series_folder_id to series_slug;
  end if;

  if exists (
    select 1 from pg_constraint
    where conname = 'reading_progress_user_comic_unique'
      and conrelid = 'public.reading_progress'::regclass
  ) then
    alter table public.reading_progress
      rename constraint reading_progress_user_comic_unique to reading_progress_user_item_unique;
  end if;
end $$;

create index if not exists idx_reading_progress_user_series
  on public.reading_progress (user_id, series_slug);

alter table public.reading_progress enable row level security;

drop policy if exists "reading_progress_select_own" on public.reading_progress;
create policy "reading_progress_select_own"
  on public.reading_progress
  for select
  to authenticated
  using ((select auth.uid()) = user_id);

drop policy if exists "reading_progress_insert_own" on public.reading_progress;
create policy "reading_progress_insert_own"
  on public.reading_progress
  for insert
  to authenticated
  with check ((select auth.uid()) = user_id);

drop policy if exists "reading_progress_update_own" on public.reading_progress;
create policy "reading_progress_update_own"
  on public.reading_progress
  for update
  to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);

drop policy if exists "reading_progress_delete_own" on public.reading_progress;
create policy "reading_progress_delete_own"
  on public.reading_progress
  for delete
  to authenticated
  using ((select auth.uid()) = user_id);

-- 5. user_collection: migra series_folder_id -> series_slug
do $$
begin
  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public'
      and table_name = 'user_collection'
      and column_name = 'series_folder_id'
  ) then
    alter table public.user_collection rename column series_folder_id to series_slug;
  end if;
end $$;

alter table public.user_collection enable row level security;

drop policy if exists "user_collection_select_own" on public.user_collection;
create policy "user_collection_select_own"
  on public.user_collection
  for select
  to authenticated
  using ((select auth.uid()) = user_id);

drop policy if exists "user_collection_insert_own" on public.user_collection;
create policy "user_collection_insert_own"
  on public.user_collection
  for insert
  to authenticated
  with check ((select auth.uid()) = user_id);

drop policy if exists "user_collection_delete_own" on public.user_collection;
create policy "user_collection_delete_own"
  on public.user_collection
  for delete
  to authenticated
  using ((select auth.uid()) = user_id);

-- 6. Grants PostgREST
grant usage on schema public to anon, authenticated;
grant select, insert, update, delete on table public.user_settings to authenticated;
grant select, insert, update on table public.series_metadata to authenticated;
grant select, insert, update, delete on table public.reading_progress to authenticated;
grant select, insert, delete on table public.user_collection to authenticated;
