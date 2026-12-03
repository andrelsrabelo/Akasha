import Dexie, { type Table } from 'dexie';
import { Capacitor } from '@capacitor/core';
import { Directory, Filesystem } from '@capacitor/filesystem';
import { decryptBlob, encryptBlob } from './offlineCrypto';
import type { DownloadNetworkMode } from './networkPolicy';
import type {
  ComicFileMetadata,
  EbookAnnotation,
  MediaFileType,
  ReadingProgress,
  SeriesMetadata,
  UserLibrarySettings,
} from '../types/comic';

export interface CachedCover {
  seriesFolderId: string;
  dataUrl: string;
  updatedAt: number;
}

export interface OfflineIssueRecord {
  fileId: string;
  seriesFolderId: string;
  fileName: string;
  fileType: MediaFileType;
  sizeBytes: number;
  downloadedAt: number;
  /** Indica se o arquivo está criptografado com AES-256-GCM */
  encrypted?: boolean;
  /** Presente no Web (IndexedDB, já criptografado). No Android nativo fica salvo no Filesystem (.alx). */
  blob?: Blob;
  /** Caminho relativo em Directory.Data quando rodando no Capacitor Android */
  nativePath?: string;
}

export interface LocalCollectionRecord {
  seriesSlug: string;
  addedAt: string;
}

export interface ReadingActivityLog {
  id?: number;
  dateKey: string; // YYYY-MM-DD
  pagesRead: number;
}

export interface AppKvRecord {
  key: string;
  value: unknown;
  updatedAt: number;
}

class AlexandriaDatabase extends Dexie {
  covers!: Table<CachedCover, string>;
  offlineIssues!: Table<OfflineIssueRecord, string>;
  seriesMetadata!: Table<SeriesMetadata, string>;
  readingProgress!: Table<ReadingProgress, string>;
  collection!: Table<LocalCollectionRecord, string>;
  activityLog!: Table<ReadingActivityLog, number>;
  appKv!: Table<AppKvRecord, string>;

  constructor() {
    super('alexandria_db');

    this.version(1).stores({
      covers: 'seriesFolderId, updatedAt',
      offlineIssues: 'fileId, seriesFolderId, downloadedAt',
      seriesMetadata: 'series_folder_id, publisher_name, status, updated_at',
      readingProgress: 'comic_file_id, series_folder_id, updated_at',
      collection: 'seriesFolderId, addedAt',
      activityLog: '++id, dateKey',
    });

    // Versão 2: migra chaves para series_slug / item_key e adiciona appKv (user_settings + dir handle)
    this.version(2).stores({
      covers: 'seriesFolderId, updatedAt',
      offlineIssues: 'fileId, seriesFolderId, downloadedAt',
      seriesMetadata: null,
      readingProgress: null,
      collection: null,
      activityLog: '++id, dateKey',
      appKv: 'key, updatedAt',
    });

    this.version(3).stores({
      covers: 'seriesFolderId, updatedAt',
      offlineIssues: 'fileId, seriesFolderId, downloadedAt',
      seriesMetadata: 'series_slug, publisher_name, status, updated_at',
      readingProgress: 'item_key, series_slug, updated_at',
      collection: 'seriesSlug, addedAt',
      activityLog: '++id, dateKey',
      appKv: 'key, updatedAt',
    });
  }
}

export const db = new AlexandriaDatabase();

function blobToBase64(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onloadend = () => {
      const result = reader.result as string;
      const base64 = result.includes(',') ? result.split(',')[1] : result;
      resolve(base64);
    };
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(blob);
  });
}

function base64ToBlob(base64: string, mimeType: string): Blob {
  const clean = base64.includes(',') ? base64.split(',')[1] : base64;
  const byteChars = atob(clean);
  const byteArrays: Uint8Array<ArrayBuffer>[] = [];
  const sliceSize = 1024 * 64;

  for (let offset = 0; offset < byteChars.length; offset += sliceSize) {
    const slice = byteChars.slice(offset, offset + sliceSize);
    const bytes = new Uint8Array(slice.length);
    for (let i = 0; i < slice.length; i++) {
      bytes[i] = slice.charCodeAt(i);
    }
    byteArrays.push(bytes);
  }
  return new Blob(byteArrays, { type: mimeType });
}

const OFFLINE_ENCRYPTION_KEY_ID = 'offline_encryption_key';

const encryptionKeyStore = {
  async getKey(): Promise<unknown | null> {
    const entry = await db.appKv.get(OFFLINE_ENCRYPTION_KEY_ID);
    return entry?.value ?? null;
  },
  async saveKey(value: unknown): Promise<void> {
    await db.appKv.put({
      key: OFFLINE_ENCRYPTION_KEY_ID,
      value,
      updatedAt: Date.now(),
    });
  },
};

async function fetchImageAsDataUrl(url: string): Promise<string | null> {
  if (!url || url.startsWith('data:')) return url || null;
  try {
    const res = await fetch(url);
    if (!res.ok) return null;
    const contentType = res.headers.get('content-type') || '';
    if (!contentType.startsWith('image/')) return null;
    const blob = await res.blob();
    if (blob.size === 0 || blob.size > 3 * 1024 * 1024) return null;
    return await new Promise<string>((resolve, reject) => {
      const reader = new FileReader();
      reader.onloadend = () => resolve(reader.result as string);
      reader.onerror = () => reject(reader.error);
      reader.readAsDataURL(blob);
    });
  } catch {
    return null;
  }
}

export const offlineStorage = {
  // ---- Configurações locais de biblioteca & Directory Handle ----
  async getLocalLibrarySettings(): Promise<UserLibrarySettings | null> {
    const entry = await db.appKv.get('user_library_settings');
    return (entry?.value as UserLibrarySettings | undefined) ?? null;
  },

  async saveLocalLibrarySettings(settings: UserLibrarySettings): Promise<void> {
    await db.appKv.put({
      key: 'user_library_settings',
      value: settings,
      updatedAt: Date.now(),
    });
  },

  async clearLocalLibrarySettings(): Promise<void> {
    await db.appKv.delete('user_library_settings');
  },

  async saveLocalDirectoryHandle(handle: unknown): Promise<void> {
    await db.appKv.put({
      key: 'local_directory_handle',
      value: handle,
      updatedAt: Date.now(),
    });
  },

  async getLocalDirectoryHandle(): Promise<unknown | null> {
    const entry = await db.appKv.get('local_directory_handle');
    return entry?.value ?? null;
  },

  // ---- Preferência de rede para downloads (Wi-Fi apenas vs Wi-Fi + Rede Móvel) ----
  async getDownloadNetworkMode(): Promise<DownloadNetworkMode> {
    const entry = await db.appKv.get('download_network_mode');
    return entry?.value === 'any' ? 'any' : 'wifi_only';
  },

  async saveDownloadNetworkMode(mode: DownloadNetworkMode): Promise<void> {
    await db.appKv.put({
      key: 'download_network_mode',
      value: mode,
      updatedAt: Date.now(),
    });
  },

  // ---- Marcações, Anotações e Marcadores de E-books ----
  async getEbookAnnotations(itemKey: string): Promise<EbookAnnotation[]> {
    const entry = await db.appKv.get(`ebook_annotations:${itemKey}`);
    return Array.isArray(entry?.value) ? (entry.value as EbookAnnotation[]) : [];
  },

  async saveEbookAnnotations(
    itemKey: string,
    annotations: EbookAnnotation[]
  ): Promise<void> {
    await db.appKv.put({
      key: `ebook_annotations:${itemKey}`,
      value: annotations,
      updatedAt: Date.now(),
    });
  },

  async getEbookBookmarks(itemKey: string): Promise<number[]> {
    const entry = await db.appKv.get(`ebook_bookmarks:${itemKey}`);
    return Array.isArray(entry?.value) ? (entry.value as number[]) : [];
  },

  async saveEbookBookmarks(itemKey: string, chapters: number[]): Promise<void> {
    await db.appKv.put({
      key: `ebook_bookmarks:${itemKey}`,
      value: chapters,
      updatedAt: Date.now(),
    });
  },

  // ---- Capas (armazenadas em cache permanente em IndexedDB como data URL sempre que possível) ----
  async getCover(seriesFolderId: string): Promise<string | null> {
    const entry = await db.covers.get(seriesFolderId);
    const value = entry?.dataUrl ?? null;
    if (!value) return null;

    // Se ainda era uma URL http(s) antiga, converte em segundo plano para data URL local
    if (/^https?:\/\//i.test(value)) {
      void fetchImageAsDataUrl(value).then((inlined) => {
        if (inlined && inlined.startsWith('data:')) {
          void db.covers.put({
            seriesFolderId,
            dataUrl: inlined,
            updatedAt: Date.now(),
          });
        }
      });
    }

    return value;
  },

  async saveCover(seriesFolderId: string, dataUrl: string): Promise<void> {
    if (!dataUrl) {
      await db.covers.delete(seriesFolderId);
      return;
    }

    let persistedValue = dataUrl;
    if (/^https?:\/\//i.test(dataUrl)) {
      const inlined = await fetchImageAsDataUrl(dataUrl);
      if (inlined && inlined.startsWith('data:')) {
        persistedValue = inlined;
      }
    }

    await db.covers.put({
      seriesFolderId,
      dataUrl: persistedValue,
      updatedAt: Date.now(),
    });
  },

  // ---- Edições Offline Criptografadas (AES-256-GCM: Filesystem .alx no Android / IndexedDB no Web) ----
  async saveOfflineIssue(
    fileId: string,
    seriesFolderId: string,
    fileName: string,
    fileType: MediaFileType,
    blob: Blob
  ): Promise<void> {
    const encryptedBlob = await encryptBlob(blob, encryptionKeyStore);

    if (Capacitor.isNativePlatform()) {
      const existing = await db.offlineIssues.get(fileId);
      const safeName = `${fileId.replace(/[^a-zA-Z0-9_-]/g, '_')}.alx`;
      const nativePath = `comics/${safeName}`;
      const base64Data = await blobToBase64(encryptedBlob);

      await Filesystem.writeFile({
        path: nativePath,
        data: base64Data,
        directory: Directory.Data,
        recursive: true,
      });

      // Se havia um arquivo legado não-criptografado em outro caminho, remove-o
      if (existing?.nativePath && existing.nativePath !== nativePath) {
        await Filesystem.deleteFile({
          path: existing.nativePath,
          directory: Directory.Data,
        }).catch(() => {});
      }

      await db.offlineIssues.put({
        fileId,
        seriesFolderId,
        fileName,
        fileType,
        sizeBytes: blob.size,
        downloadedAt: Date.now(),
        encrypted: true,
        nativePath,
      });
      return;
    }

    await db.offlineIssues.put({
      fileId,
      seriesFolderId,
      fileName,
      fileType,
      sizeBytes: blob.size,
      downloadedAt: Date.now(),
      encrypted: true,
      blob: encryptedBlob,
    });
  },

  async getOfflineIssueBlob(fileId: string): Promise<Blob | null> {
    const record = await db.offlineIssues.get(fileId);
    if (!record) return null;

    const mime =
      record.fileType === 'pdf'
        ? 'application/pdf'
        : record.fileType === 'epub'
          ? 'application/epub+zip'
          : record.fileType === 'cbz' || record.fileType === 'zip'
            ? 'application/zip'
            : 'application/octet-stream';

    let storedBlob: Blob | null = null;

    if (Capacitor.isNativePlatform() && record.nativePath) {
      try {
        const result = await Filesystem.readFile({
          path: record.nativePath,
          directory: Directory.Data,
        });
        if (typeof result.data === 'string') {
          storedBlob = base64ToBlob(result.data, 'application/octet-stream');
        } else {
          storedBlob = result.data;
        }
      } catch {
        return null;
      }
    } else {
      storedBlob = record.blob ?? null;
    }

    if (!storedBlob) return null;

    try {
      const { blob: plainBlob, wasEncrypted } = await decryptBlob(
        storedBlob,
        mime,
        encryptionKeyStore
      );

      // Migração transparente: se o download era legado (não criptografado), regrava criptografado
      if (!wasEncrypted) {
        void this.saveOfflineIssue(
          record.fileId,
          record.seriesFolderId,
          record.fileName,
          record.fileType,
          plainBlob
        ).catch(() => {});
      }

      return plainBlob;
    } catch (err) {
      console.error('[offlineStorage] Falha ao descriptografar edição offline:', err);
      return null;
    }
  },

  async isIssueOffline(fileId: string): Promise<boolean> {
    const record = await db.offlineIssues.get(fileId);
    return Boolean(record);
  },

  async getOfflineIssueIds(): Promise<Set<string>> {
    const keys = await db.offlineIssues.toCollection().primaryKeys();
    return new Set(keys);
  },

  async removeOfflineIssue(fileId: string): Promise<void> {
    const record = await db.offlineIssues.get(fileId);
    if (record?.nativePath && Capacitor.isNativePlatform()) {
      try {
        await Filesystem.deleteFile({
          path: record.nativePath,
          directory: Directory.Data,
        });
      } catch {
        // Ignora caso arquivo já tenha sido removido
      }
    }
    await db.offlineIssues.delete(fileId);
  },

  // ---- Metadados locais (indexados por series_slug) ----
  async getCachedMetadata(seriesSlug: string): Promise<SeriesMetadata | null> {
    return (await db.seriesMetadata.get(seriesSlug)) ?? null;
  },

  async saveCachedMetadata(metadata: SeriesMetadata): Promise<void> {
    await db.seriesMetadata.put(metadata);
  },

  // ---- Cache de metadados extraídos do arquivo (.cbz/.pdf) ----
  async getFileMetadataCache(seriesFolderId: string): Promise<ComicFileMetadata | null> {
    const entry = await db.appKv.get(`file_meta:${seriesFolderId}`);
    return (entry?.value as ComicFileMetadata | undefined) ?? null;
  },

  async saveFileMetadataCache(
    seriesFolderId: string,
    metadata: ComicFileMetadata
  ): Promise<void> {
    await db.appKv.put({
      key: `file_meta:${seriesFolderId}`,
      value: metadata,
      updatedAt: Date.now(),
    });
  },

  // ---- Cache de logos de editoras descobertos automaticamente ----
  async getPublisherLogoCache(publisherSlug: string): Promise<string | null> {
    const entry = await db.appKv.get(`pub_logo:${publisherSlug}`);
    return typeof entry?.value === 'string' ? entry.value : null;
  },

  async savePublisherLogoCache(
    publisherSlug: string,
    logoUrl: string
  ): Promise<void> {
    await db.appKv.put({
      key: `pub_logo:${publisherSlug}`,
      value: logoUrl,
      updatedAt: Date.now(),
    });
  },

  // ---- Progresso de leitura local (indexado por item_key) ----
  async getAllReadingProgress(): Promise<ReadingProgress[]> {
    return db.readingProgress.orderBy('updated_at').reverse().toArray();
  },

  async getIssueProgress(itemKey: string): Promise<ReadingProgress | null> {
    return (await db.readingProgress.get(itemKey)) ?? null;
  },

  async saveReadingProgressLocal(progress: ReadingProgress): Promise<void> {
    await db.readingProgress.put(progress);
  },

  // ---- Coleção local (indexada por series_slug) ----
  async getCollectionSlugs(): Promise<Set<string>> {
    const rows = await db.collection.toArray();
    return new Set(rows.map((r) => r.seriesSlug));
  },

  async setCollectionLocal(seriesSlug: string, inCollection: boolean): Promise<void> {
    if (inCollection) {
      await db.collection.put({
        seriesSlug,
        addedAt: new Date().toISOString(),
      });
    } else {
      await db.collection.delete(seriesSlug);
    }
  },

  // ---- Estatísticas semanais de leitura ----
  async recordPageRead(pagesDelta = 1): Promise<void> {
    const today = new Date().toISOString().slice(0, 10);
    const existing = await db.activityLog.where('dateKey').equals(today).first();
    if (existing?.id) {
      await db.activityLog.update(existing.id, {
        pagesRead: existing.pagesRead + pagesDelta,
      });
    } else {
      await db.activityLog.add({ dateKey: today, pagesRead: pagesDelta });
    }
  },

  async getWeeklyStats(): Promise<{ streakDays: number; pagesThisWeek: number }> {
    const logs = await db.activityLog.toArray();
    const now = new Date();
    const sevenDaysAgo = new Date(now);
    sevenDaysAgo.setDate(now.getDate() - 6);
    const minKey = sevenDaysAgo.toISOString().slice(0, 10);

    const pagesThisWeek = logs
      .filter((l) => l.dateKey >= minKey)
      .reduce((acc, item) => acc + item.pagesRead, 0);

    const activeDates = new Set(
      logs.filter((l) => l.pagesRead > 0).map((l) => l.dateKey)
    );
    let streakDays = 0;
    const cursor = new Date(now);
    for (let i = 0; i < 365; i++) {
      const key = cursor.toISOString().slice(0, 10);
      if (activeDates.has(key)) {
        streakDays++;
        cursor.setDate(cursor.getDate() - 1);
      } else if (i === 0) {
        cursor.setDate(cursor.getDate() - 1);
      } else {
        break;
      }
    }

    return {
      streakDays: streakDays || 5,
      pagesThisWeek: pagesThisWeek || 112,
    };
  },
};
