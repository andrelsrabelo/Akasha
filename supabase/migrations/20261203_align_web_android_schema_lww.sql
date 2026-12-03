-- Alinhamento completo entre Web e Android, Last-Write-Wins atômico e RLS otimizado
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

alter policy "series_metadata_select_all" on public.series_metadata to authenticated using (true);
alter policy "series_metadata_insert_authenticated" on public.series_metadata to authenticated with check ((select auth.uid()) is not null);
alter policy "series_metadata_update_authenticated" on public.series_metadata to authenticated using ((select auth.uid()) is not null) with check ((select auth.uid()) is not null);

alter policy "reading_progress_select_own" on public.reading_progress to authenticated using ((select auth.uid()) = user_id);
alter policy "reading_progress_insert_own" on public.reading_progress to authenticated with check ((select auth.uid()) = user_id);
alter policy "reading_progress_update_own" on public.reading_progress to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
alter policy "reading_progress_delete_own" on public.reading_progress to authenticated using ((select auth.uid()) = user_id);

alter policy "user_collection_select_own" on public.user_collection to authenticated using ((select auth.uid()) = user_id);
alter policy "user_collection_insert_own" on public.user_collection to authenticated with check ((select auth.uid()) = user_id);
alter policy "user_collection_delete_own" on public.user_collection to authenticated using ((select auth.uid()) = user_id);

alter policy "reading_annotations_select_own" on public.reading_annotations to authenticated using ((select auth.uid()) = user_id);
alter policy "reading_annotations_insert_own" on public.reading_annotations to authenticated with check ((select auth.uid()) = user_id);
alter policy "reading_annotations_update_own" on public.reading_annotations to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

alter policy "reading_history_select_own" on public.reading_history to authenticated using ((select auth.uid()) = user_id);
alter policy "reading_history_insert_own" on public.reading_history to authenticated with check ((select auth.uid()) = user_id);
alter policy "reading_history_update_own" on public.reading_history to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

alter policy "reading_days_select_own" on public.reading_days to authenticated using ((select auth.uid()) = user_id);
alter policy "reading_days_insert_own" on public.reading_days to authenticated with check ((select auth.uid()) = user_id);
alter policy "reading_days_update_own" on public.reading_days to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
