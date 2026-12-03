-- Anotações e marcadores de página do app Android (o app Web não usa esta tabela).
-- Sem trigger de updated_at: o cliente define o timestamp (UTC) para Last-Write-Wins.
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

alter table public.reading_annotations enable row level security;

drop policy if exists "reading_annotations_select_own" on public.reading_annotations;
create policy "reading_annotations_select_own" on public.reading_annotations
  for select to authenticated using (auth.uid() = user_id);

drop policy if exists "reading_annotations_insert_own" on public.reading_annotations;
create policy "reading_annotations_insert_own" on public.reading_annotations
  for insert to authenticated with check (auth.uid() = user_id);

drop policy if exists "reading_annotations_update_own" on public.reading_annotations;
create policy "reading_annotations_update_own" on public.reading_annotations
  for update to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

grant select, insert, update on table public.reading_annotations to authenticated;
