-- Destaques, notas e marcadores por trecho dos livros EPUB (app Android).
-- kind: '' (anotação por página), 'bookmark' ou 'highlight'.
-- locator: JSON com capítulo + intervalo de caracteres; quote: trecho; color: cor do destaque.
alter table public.reading_annotations add column if not exists kind text not null default '';
alter table public.reading_annotations add column if not exists locator text not null default '';
alter table public.reading_annotations add column if not exists quote text not null default '';
alter table public.reading_annotations add column if not exists color text not null default '';
