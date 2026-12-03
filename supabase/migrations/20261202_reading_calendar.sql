-- Calendário de leituras do app Android.
-- reading_history: cada leitura de uma edição (início, fim, tempo ativo). Reler cria outra linha.
-- reading_days: tempo e páginas por dia, edição e aparelho (id = dia|item_key|aparelho).
-- Sem trigger de updated_at: o cliente define o timestamp (UTC) para Last-Write-Wins.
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

drop policy if exists "reading_history_select_own" on public.reading_history;
create policy "reading_history_select_own" on public.reading_history for select to authenticated using (auth.uid() = user_id);
drop policy if exists "reading_history_insert_own" on public.reading_history;
create policy "reading_history_insert_own" on public.reading_history for insert to authenticated with check (auth.uid() = user_id);
drop policy if exists "reading_history_update_own" on public.reading_history;
create policy "reading_history_update_own" on public.reading_history for update to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

drop policy if exists "reading_days_select_own" on public.reading_days;
create policy "reading_days_select_own" on public.reading_days for select to authenticated using (auth.uid() = user_id);
drop policy if exists "reading_days_insert_own" on public.reading_days;
create policy "reading_days_insert_own" on public.reading_days for insert to authenticated with check (auth.uid() = user_id);
drop policy if exists "reading_days_update_own" on public.reading_days;
create policy "reading_days_update_own" on public.reading_days for update to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

grant select, insert, update on table public.reading_history to authenticated;
grant select, insert, update on table public.reading_days to authenticated;
