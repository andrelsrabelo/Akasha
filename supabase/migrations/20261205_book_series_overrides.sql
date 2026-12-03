-- Série (saga) e ordem dos livros vindas de OPF, IA ou edição manual (Plano §3.3 "Sincronização").
-- Só livros com saga de origem 1 (OPF/IA) ou 2 (manual) — ou o "voltar ao nome do arquivo" (0) — chegam aqui;
-- a saga tirada do nome do arquivo cada aparelho recalcula sozinho. LWW por updated_at do cliente.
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
