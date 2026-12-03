export type SeriesStatus = 'EM ANDAMENTO' | 'COMPLETO' | 'BLACK LABEL' | 'CLÁSSICO';

export type ReaderMode = 'panel' | 'single' | 'webtoon' | 'double';

export type AppTab = 'home' | 'series' | 'explore' | 'collection' | 'reader';

export type AppModule = 'comics' | 'ebooks';

export type LibrarySourceType = 'gdrive' | 'local';

export type MediaFileType =
  | 'cbz'
  | 'zip'
  | 'pdf'
  | 'epub'
  | 'mobi'
  | 'azw'
  | 'azw3'
  | 'fb2'
  | 'txt';

export interface UserLibrarySettings {
  user_id?: string;
  source_type: LibrarySourceType;
  gdrive_folder_url?: string | null;
  gdrive_root_folder_id?: string | null;
  local_directory_uri?: string | null;
  ebooks_source_type?: LibrarySourceType | null;
  ebooks_gdrive_folder_url?: string | null;
  ebooks_gdrive_root_folder_id?: string | null;
  ebooks_local_directory_uri?: string | null;
  updated_at?: string;
}

export interface ComicFileMetadata {
  title?: string;
  series?: string;
  publisher?: string;
  imprint?: string;
  writer?: string;
  penciller?: string;
  summary?: string;
  year?: string;
  genre?: string;
  keywords?: string;
  internalPaths?: string[];
  textSnippet?: string;
}

export interface SeriesMetadata {
  series_slug: string;
  publisher_name: string;
  clean_title: string;
  authors: string;
  synopsis: string;
  release_period: string;
  status: SeriesStatus;
  genres: string[];
  imprint_badge: string;
  book_series?: string | null;
  book_series_order?: number | null;
  original_title?: string | null;
  publisher_logo_url?: string;
  publisher_domain?: string;
  publisher_short_code?: string;
  publisher_accent_color?: string;
  updated_at?: string;
}

export interface Publisher {
  id: string;
  name: string;
  shortCode: string;
  accentColor: string;
  logoUrl?: string;
  seriesCount: number;
  issuesCount: number;
  description?: string;
}

export interface ComicIssue {
  id: string; // item_key: Google Drive fileId ou chave normalizada do arquivo local
  seriesFolderId: string;
  seriesSlug: string;
  sourceType?: LibrarySourceType;
  localPath?: string; // Caminho relativo/URI para leitura local
  name: string; // Raw file name
  title: string; // Clean display title
  issueNumber: number;
  mimeType: string;
  fileType: MediaFileType;
  sizeBytes?: number;
  pageCount?: number;
  coverUrl?: string;
  category?: 'issue' | 'collected' | 'extra';
  badge?: string;
  isOffline?: boolean;
}

export interface Series {
  id: string; // Drive folderId ou identificador local da pasta
  slug: string; // Slug normalizado (series_slug), ex: "batman-detective-comics"
  publisherId: string;
  publisherName: string;
  folderName: string;
  sourceType?: LibrarySourceType;
  coverFileId?: string;
  coverUrl?: string;
  issuesCount: number;
  rating?: number;
  reviewsCount?: string;
  volumeLabel?: string;
  sampleFileNames?: string[];
  fileMetadata?: ComicFileMetadata;
  metadata?: SeriesMetadata;
  issues?: ComicIssue[];
}

export interface ReadingProgress {
  id?: string;
  user_id?: string;
  item_key: string; // Drive fileId ou hash/nome normalizado do arquivo local
  series_slug: string;
  series_title: string;
  issue_title: string;
  current_page: number;
  total_pages: number;
  percentage: number;
  is_completed: boolean;
  updated_at: string;
  cover_url?: string;
  publisher_name?: string;
}

export interface DownloadProgress {
  fileId: string;
  loadedBytes: number;
  totalBytes: number;
  percentage: number;
  status: 'idle' | 'downloading' | 'done' | 'error';
  errorMessage?: string;
}

export interface WeeklyReadingStats {
  streakDays: number;
  pagesThisWeek: number;
}

export type HighlightColor = 'amber' | 'emerald' | 'sky' | 'rose';

export interface EbookAnnotation {
  id: string;
  itemKey: string;
  chapterIndex: number;
  chapterTitle: string;
  paragraphIndex: number;
  selectedText: string;
  startOffset: number;
  endOffset: number;
  color: HighlightColor;
  note?: string;
  createdAt: string;
  updatedAt: string;
}
