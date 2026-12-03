-- =============================================================================
-- Akasha — TODAS as migrations do app Android em um único script
-- Junta, em ordem: 20261130_user_settings_books_folder, 20261130_reading_annotations,
-- 20261201_reading_annotations_highlights, 20261202_reading_calendar,
-- 20261203_align_web_android_schema_lww, 20261204_phase1_canonical_settings_tombstones,
-- 20261205_book_series_overrides.
--
-- Como usar: Supabase → SQL Editor → colar tudo → Run.
-- Pode rodar mais de uma vez (idempotente) e roda numa transação só: se algo falhar, nada é aplicado.
-- Diferença em relação aos arquivos originais: os `alter policy` da 20261203 viraram
-- `drop policy if exists` + `create policy` (o `alter` falhava se a policy tivesse outro nome,
-- ex.: "series_metadata_select_authenticated" no schema.sql vs "series_metadata_select_all").
-- =============================================================================

begin;

-- -----------------------------------------------------------------------------
-- 1) user_settings: pastas de Livros (books_* do Android e ebooks_* do Web)
-- -----------------------------------------------------------------------------
alter table public.user_settings
  add column if not exists books_source_type text
    check (books_source_type in ('gdrive', 'local')),
  add column if not exists books_gdrive_folder_url text,
  add column if not exists books_gdrive_root_folder_id text,
  add column if not exists books_local_directory_uri text;

-- O Web já cria estas colunas; garantimos que existam porque o trigger e o backfill abaixo as usam.
alter table public.user_settings
  add column if not exists ebooks_source_type text,
  add column if not exists ebooks_gdrive_folder_url text,
  add column if not exists ebooks_gdrive_root_folder_id text,
  add column if not exists ebooks_local_directory_uri text;

-- -----------------------------------------------------------------------------
-- 2) reading_annotations: marcadores, notas e destaques (Android)
-- -----------------------------------------------------------------------------
create table if not exists public.reading_annotations (
  id text not null,
  user_id uuid not null references auth.users (id) on delete cascade,
  item_key text not null,
  page integer not null check (page >= 1),
  note text not null default '',
  is_bookmark boolean not null default false,
  is_deleted boolean not null default false,
  updated_at timestamptz not null default timezone('utc', now()),
  primary key (user_id, id)
);

create index if not exists idx_reading_annotations_user_updated
  on public.reading_annotations (user_id, updated_at);

alter table public.reading_annotations add column if not exists kind text not null default '';
alter table public.reading_annotations add column if not exists locator text not null default '';
alter table public.reading_annotations add column if not exists quote text not null default '';
alter table public.reading_annotations add column if not exists color text not null default '';

alter table public.reading_annotations enable row level security;
grant select, insert, update on table public.reading_annotations to authenticated;

-- -----------------------------------------------------------------------------
-- 3) Calendário de leituras: reading_history e reading_days
-- -----------------------------------------------------------------------------
create table if not exists public.reading_history (
  id text not null,
  user_id uuid not null references auth.users (id) on delete cascade,
  item_key text not null,
  series_slug text not null,
  title text not null default '',
  series_title text not null default '',
  library_kind text not null default 'comics',
  started_at timestamptz not null,
  finished_at timestamptz,
  active_ms bigint not null default 0,
  is_deleted boolean not null default false,
  updated_at timestamptz not null default timezone('utc', now()),
  primary key (user_id, id)
);
create index if not exists idx_reading_history_user_updated on public.reading_history (user_id, updated_at);

create table if not exists public.reading_days (
  id text not null,
  user_id uuid not null references auth.users (id) on delete cascade,
  day text not null,
  item_key text not null,
  library_kind text not null default 'comics',
  active_ms bigint not null default 0,
  pages integer not null default 0,
  updated_at timestamptz not null default timezone('utc', now()),
  primary key (user_id, id)
);
create index if not exists idx_reading_days_user_updated on public.reading_days (user_id, updated_at);

alter table public.reading_history enable row level security;
alter table public.reading_days enable row level security;
grant select, insert, update on table public.reading_history to authenticated;
grant select, insert, update on table public.reading_days to authenticated;

-- -----------------------------------------------------------------------------
-- 4) Funções: updated_at, Last-Write-Wins e espelho books_* <-> ebooks_*
-- -----------------------------------------------------------------------------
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

-- LWW: mantém o updated_at enviado pelo cliente e ignora escrita mais antiga que a atual.
create or replace function public.enforce_lww_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if new.updated_at is null then
    new.updated_at := timezone('utc', now());
  end if;
  if old.updated_at is not null and new.updated_at < old.updated_at then
    return old;
  end if;
  return new;
end;
$$;

create or replace function public.sync_user_settings_books_columns()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if tg_op = 'INSERT' then
    new.ebooks_source_type := coalesce(new.ebooks_source_type, new.books_source_type);
    new.ebooks_gdrive_folder_url := coalesce(new.ebooks_gdrive_folder_url, new.books_gdrive_folder_url);
    new.ebooks_gdrive_root_folder_id := coalesce(new.ebooks_gdrive_root_folder_id, new.books_gdrive_root_folder_id);
    new.ebooks_local_directory_uri := coalesce(new.ebooks_local_directory_uri, new.books_local_directory_uri);

    new.books_source_type := coalesce(new.books_source_type, new.ebooks_source_type);
    new.books_gdrive_folder_url := coalesce(new.books_gdrive_folder_url, new.ebooks_gdrive_folder_url);
    new.books_gdrive_root_folder_id := coalesce(new.books_gdrive_root_folder_id, new.ebooks_gdrive_root_folder_id);
    new.books_local_directory_uri := coalesce(new.books_local_directory_uri, new.ebooks_local_directory_uri);
  else
    if new.ebooks_source_type is distinct from old.ebooks_source_type
       or new.ebooks_gdrive_folder_url is distinct from old.ebooks_gdrive_folder_url
       or new.ebooks_gdrive_root_folder_id is distinct from old.ebooks_gdrive_root_folder_id
       or new.ebooks_local_directory_uri is distinct from old.ebooks_local_directory_uri then
      new.books_source_type := new.ebooks_source_type;
      new.books_gdrive_folder_url := new.ebooks_gdrive_folder_url;
      new.books_gdrive_root_folder_id := new.ebooks_gdrive_root_folder_id;
      new.books_local_directory_uri := new.ebooks_local_directory_uri;
    elsif new.books_source_type is distinct from old.books_source_type
       or new.books_gdrive_folder_url is distinct from old.books_gdrive_folder_url
       or new.books_gdrive_root_folder_id is distinct from old.books_gdrive_root_folder_id
       or new.books_local_directory_uri is distinct from old.books_local_directory_uri then
      new.ebooks_source_type := new.books_source_type;
      new.ebooks_gdrive_folder_url := new.books_gdrive_folder_url;
      new.ebooks_gdrive_root_folder_id := new.books_gdrive_root_folder_id;
      new.ebooks_local_directory_uri := new.books_local_directory_uri;
    end if;
  end if;
  return new;
end;
$$;

create or replace trigger trg_user_settings_sync_books
  before insert or update on public.user_settings
  for each row execute function public.sync_user_settings_books_columns();

-- -----------------------------------------------------------------------------
-- 5) Nomes canônicos de colunas: item_key e series_slug (só renomeia se ainda for o nome antigo)
-- -----------------------------------------------------------------------------
do $$
begin
  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'series_metadata' and column_name = 'series_folder_id'
  ) then
    alter table public.series_metadata rename column series_folder_id to series_slug;
  end if;

  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'reading_progress' and column_name = 'comic_file_id'
  ) then
    alter table public.reading_progress rename column comic_file_id to item_key;
  end if;

  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'reading_progress' and column_name = 'series_folder_id'
  ) then
    alter table public.reading_progress rename column series_folder_id to series_slug;
  end if;

  if exists (
    select 1 from pg_constraint
    where connamespace = 'public'::regnamespace and conname = 'reading_progress_user_comic_unique'
  ) then
    alter table public.reading_progress rename constraint reading_progress_user_comic_unique to reading_progress_user_item_unique;
  end if;

  if exists (
    select 1 from information_schema.columns
    where table_schema = 'public' and table_name = 'user_collection' and column_name = 'series_folder_id'
  ) then
    alter table public.user_collection rename column series_folder_id to series_slug;
  end if;
end;
$$;

-- -----------------------------------------------------------------------------
-- 6) Triggers LWW (substituem o updated_at = now() que deixava aparelho offline sobrescrever o PC)
-- -----------------------------------------------------------------------------
create or replace trigger trg_reading_progress_updated_at
  before update on public.reading_progress
  for each row execute function public.enforce_lww_updated_at();

create or replace trigger trg_reading_annotations_lww
  before update on public.reading_annotations
  for each row execute function public.enforce_lww_updated_at();

create or replace trigger trg_reading_history_lww
  before update on public.reading_history
  for each row execute function public.enforce_lww_updated_at();

create or replace trigger trg_reading_days_lww
  before update on public.reading_days
  for each row execute function public.enforce_lww_updated_at();

-- -----------------------------------------------------------------------------
-- 7) user_settings: ebooks_* é a fonte canônica (backfill a partir de books_*)
-- -----------------------------------------------------------------------------
update public.user_settings
set
  ebooks_source_type = coalesce(ebooks_source_type, books_source_type),
  ebooks_gdrive_folder_url = coalesce(ebooks_gdrive_folder_url, books_gdrive_folder_url),
  ebooks_gdrive_root_folder_id = coalesce(ebooks_gdrive_root_folder_id, books_gdrive_root_folder_id),
  ebooks_local_directory_uri = coalesce(ebooks_local_directory_uri, books_local_directory_uri)
where books_source_type is not null
  and (ebooks_source_type is null or ebooks_gdrive_root_folder_id is null or ebooks_local_directory_uri is null);

-- -----------------------------------------------------------------------------
-- 8) user_collection: tombstone (deleted_at) + LWW por updated_at + permissão de UPDATE
-- -----------------------------------------------------------------------------
alter table public.user_collection
  add column if not exists updated_at timestamptz not null default timezone('utc', now()),
  add column if not exists deleted_at timestamptz;

create index if not exists idx_user_collection_user_active
  on public.user_collection (user_id) where deleted_at is null;

create or replace trigger trg_user_collection_lww
  before update on public.user_collection
  for each row execute function public.enforce_lww_updated_at();

-- upsert (ON CONFLICT DO UPDATE) exige UPDATE.
grant update on table public.user_collection to authenticated;

-- -----------------------------------------------------------------------------
-- 9) Policies (RLS) — recriadas com (select auth.uid()) para não reavaliar por linha
-- -----------------------------------------------------------------------------
-- series_metadata: catálogo compartilhado entre usuários autenticados
drop policy if exists "series_metadata_select_all" on public.series_metadata;
drop policy if exists "series_metadata_select_authenticated" on public.series_metadata;
create policy "series_metadata_select_authenticated" on public.series_metadata
  for select to authenticated using (true);
drop policy if exists "series_metadata_insert_authenticated" on public.series_metadata;
create policy "series_metadata_insert_authenticated" on public.series_metadata
  for insert to authenticated with check ((select auth.uid()) is not null);
drop policy if exists "series_metadata_update_authenticated" on public.series_metadata;
create policy "series_metadata_update_authenticated" on public.series_metadata
  for update to authenticated
  using ((select auth.uid()) is not null) with check ((select auth.uid()) is not null);

-- reading_progress
drop policy if exists "reading_progress_select_own" on public.reading_progress;
create policy "reading_progress_select_own" on public.reading_progress
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "reading_progress_insert_own" on public.reading_progress;
create policy "reading_progress_insert_own" on public.reading_progress
  for insert to authenticated with check ((select auth.uid()) = user_id);
drop policy if exists "reading_progress_update_own" on public.reading_progress;
create policy "reading_progress_update_own" on public.reading_progress
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
drop policy if exists "reading_progress_delete_own" on public.reading_progress;
create policy "reading_progress_delete_own" on public.reading_progress
  for delete to authenticated using ((select auth.uid()) = user_id);

-- user_collection
drop policy if exists "user_collection_select_own" on public.user_collection;
create policy "user_collection_select_own" on public.user_collection
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "user_collection_insert_own" on public.user_collection;
create policy "user_collection_insert_own" on public.user_collection
  for insert to authenticated with check ((select auth.uid()) = user_id);
drop policy if exists "user_collection_update_own" on public.user_collection;
create policy "user_collection_update_own" on public.user_collection
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
drop policy if exists "user_collection_delete_own" on public.user_collection;
create policy "user_collection_delete_own" on public.user_collection
  for delete to authenticated using ((select auth.uid()) = user_id);

-- reading_annotations
drop policy if exists "reading_annotations_select_own" on public.reading_annotations;
create policy "reading_annotations_select_own" on public.reading_annotations
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "reading_annotations_insert_own" on public.reading_annotations;
create policy "reading_annotations_insert_own" on public.reading_annotations
  for insert to authenticated with check ((select auth.uid()) = user_id);
drop policy if exists "reading_annotations_update_own" on public.reading_annotations;
create policy "reading_annotations_update_own" on public.reading_annotations
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

-- reading_history
drop policy if exists "reading_history_select_own" on public.reading_history;
create policy "reading_history_select_own" on public.reading_history
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "reading_history_insert_own" on public.reading_history;
create policy "reading_history_insert_own" on public.reading_history
  for insert to authenticated with check ((select auth.uid()) = user_id);
drop policy if exists "reading_history_update_own" on public.reading_history;
create policy "reading_history_update_own" on public.reading_history
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

-- reading_days
drop policy if exists "reading_days_select_own" on public.reading_days;
create policy "reading_days_select_own" on public.reading_days
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "reading_days_insert_own" on public.reading_days;
create policy "reading_days_insert_own" on public.reading_days
  for insert to authenticated with check ((select auth.uid()) = user_id);
drop policy if exists "reading_days_update_own" on public.reading_days;
create policy "reading_days_update_own" on public.reading_days
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

-- -----------------------------------------------------------------------------
-- 10) book_series_overrides: série/ordem dos livros (OPF, IA ou edição manual) entre aparelhos
--     (20261205_book_series_overrides)
-- -----------------------------------------------------------------------------
create table if not exists public.book_series_overrides (
  user_id uuid not null references auth.users (id) on delete cascade,
  series_slug text not null,
  saga_name text,
  saga_index real,
  saga_source smallint not null default 0,
  updated_at timestamptz not null default timezone('utc', now()),
  primary key (user_id, series_slug)
);

alter table public.book_series_overrides enable row level security;
grant select, insert, update on table public.book_series_overrides to authenticated;

create or replace trigger trg_book_series_overrides_lww
  before update on public.book_series_overrides
  for each row execute function public.enforce_lww_updated_at();

drop policy if exists "book_series_overrides_select_own" on public.book_series_overrides;
create policy "book_series_overrides_select_own" on public.book_series_overrides
  for select to authenticated using ((select auth.uid()) = user_id);
drop policy if exists "book_series_overrides_insert_own" on public.book_series_overrides;
create policy "book_series_overrides_insert_own" on public.book_series_overrides
  for insert to authenticated with check ((select auth.uid()) = user_id);
drop policy if exists "book_series_overrides_update_own" on public.book_series_overrides;
create policy "book_series_overrides_update_own" on public.book_series_overrides
  for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

commit;

-- Conferência rápida (opcional, rode depois):
-- select column_name from information_schema.columns
--  where table_schema = 'public' and table_name in ('reading_progress', 'user_collection')
--  order by table_name, ordinal_position;
