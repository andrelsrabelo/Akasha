-- Pasta independente de Livros (o app nativo separa HQs & Mangás de Livros).
-- As colunas originais (source_type, gdrive_*, local_directory_uri) continuam sendo a pasta de HQs & Mangás.
alter table public.user_settings
  add column if not exists books_source_type text
    check (books_source_type in ('gdrive', 'local')),
  add column if not exists books_gdrive_folder_url text,
  add column if not exists books_gdrive_root_folder_id text,
  add column if not exists books_local_directory_uri text;
