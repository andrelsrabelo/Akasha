-- Fase 1 (CLAUDE/Plano de Correções): colunas canônicas e tombstones para sync offline.
-- Idempotente. Aplicar no Supabase de produção ANTES de publicar a versão do app que usa estes campos.

-- 1) user_settings: `ebooks_*` é a fonte canônica (o app Web já usa). Preenche só o que falta a partir de `books_*`.
--    As colunas `books_*` NÃO são removidas aqui: o trigger da migração 20261203 mantém as duas em espelho
--    enquanto houver clientes antigos. Remova-as em uma migração futura, depois que todos os aparelhos atualizarem.
update public.user_settings
set
  ebooks_source_type = coalesce(ebooks_source_type, books_source_type),
  ebooks_gdrive_folder_url = coalesce(ebooks_gdrive_folder_url, books_gdrive_folder_url),
  ebooks_gdrive_root_folder_id = coalesce(ebooks_gdrive_root_folder_id, books_gdrive_root_folder_id),
  ebooks_local_directory_uri = coalesce(ebooks_local_directory_uri, books_local_directory_uri)
where books_source_type is not null
  and (ebooks_source_type is null or ebooks_gdrive_root_folder_id is null or ebooks_local_directory_uri is null);

-- 2) user_collection: remoção passa a ser tombstone (`deleted_at`) em vez de DELETE imediato,
--    para que uma remoção feita offline em um aparelho chegue aos outros com LWW por `updated_at`.
alter table public.user_collection
  add column if not exists updated_at timestamptz not null default timezone('utc', now()),
  add column if not exists deleted_at timestamptz;

create index if not exists idx_user_collection_user_active
  on public.user_collection (user_id) where deleted_at is null;

create or replace trigger trg_user_collection_lww
  before update on public.user_collection
  for each row execute function public.enforce_lww_updated_at();

-- upsert (ON CONFLICT DO UPDATE) exige UPDATE: a versão anterior só tinha select/insert/delete.
grant update on table public.user_collection to authenticated;

drop policy if exists "user_collection_update_own" on public.user_collection;
create policy "user_collection_update_own"
  on public.user_collection
  for update
  to authenticated
  using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);
