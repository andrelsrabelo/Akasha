import { Capacitor } from '@capacitor/core';
import { Directory, Filesystem } from '@capacitor/filesystem';
import {
  extractCoverAndMetadataFromCbz,
  extractCoverAndMetadataFromPdf,
} from './cbzParser';
import {
  extractCoverAndMetadataFromEbook,
  isEbookFileType,
} from './ebookParser';
import { offlineStorage } from './offlineStorage';
import type { LoadedCatalog } from './googleDriveService';
import {
  buildLocalItemKey,
  deriveLooseItemGroupName,
  normalizeSeriesSlug,
} from '../utils/slug';
import type {
  ComicFileMetadata,
  ComicIssue,
  MediaFileType,
  Publisher,
  Series,
} from '../types/comic';

const naturalCollator = new Intl.Collator(undefined, {
  numeric: true,
  sensitivity: 'base',
});

// Tipos auxiliares para a File System Access API no navegador
interface BrowserFileSystemHandle {
  kind: 'file' | 'directory';
  name: string;
  queryPermission?: (desc?: { mode?: 'read' | 'readwrite' }) => Promise<'granted' | 'denied' | 'prompt'>;
  requestPermission?: (desc?: { mode?: 'read' | 'readwrite' }) => Promise<'granted' | 'denied' | 'prompt'>;
}

interface BrowserFileHandle extends BrowserFileSystemHandle {
  kind: 'file';
  getFile: () => Promise<File>;
}

export interface BrowserDirectoryHandle extends BrowserFileSystemHandle {
  kind: 'directory';
  entries: () => AsyncIterableIterator<[string, BrowserFileHandle | BrowserDirectoryHandle]>;
}

declare global {
  interface Window {
    showDirectoryPicker?: (options?: {
      id?: string;
      mode?: 'read' | 'readwrite';
    }) => Promise<BrowserDirectoryHandle>;
  }
}

interface LocalFileEntry {
  name: string;
  relativePath: string; // Ex: "DC Comics/Batman/Batman #01.cbz" ou "Batman/Batman #01.cbz"
  size?: number;
  getBlob: () => Promise<Blob>;
}

function detectFileType(fileName: string): MediaFileType | null {
  const lower = fileName.toLowerCase();
  if (lower.endsWith('.cbz')) return 'cbz';
  if (lower.endsWith('.zip')) return 'zip';
  if (lower.endsWith('.pdf')) return 'pdf';
  if (lower.endsWith('.epub')) return 'epub';
  if (lower.endsWith('.mobi')) return 'mobi';
  if (lower.endsWith('.azw3')) return 'azw3';
  if (lower.endsWith('.azw')) return 'azw';
  if (lower.endsWith('.fb2')) return 'fb2';
  if (lower.endsWith('.txt')) return 'txt';
  return null;
}

function isCoverImage(fileName: string): boolean {
  return /^cover\.(jpe?g|png|webp)$/i.test(fileName);
}

function cleanIssueTitle(fileName: string): { title: string; issueNumber: number } {
  const withoutExt = fileName
    .replace(/\.(cbz|zip|pdf|epub|mobi|azw3?|fb2|txt)$/i, '')
    .trim();
  const numMatch =
    withoutExt.match(/(?:#|ed(?:i[cç][aã]o)?\.?\s*|vol\.?\s*|cap\.?\s*|ch\.?\s*)(\d+)/i) ??
    withoutExt.match(/(\d+)/);
  const issueNumber = numMatch ? parseInt(numMatch[1], 10) : 1;
  return {
    title: withoutExt.replace(/[_]+/g, ' '),
    issueNumber: Number.isNaN(issueNumber) ? 1 : issueNumber,
  };
}

function blobToDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onloadend = () => resolve(reader.result as string);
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

// Mapa em memória dos arquivos locais descobertos na sessão atual
const issueBlobGetters = new Map<string, () => Promise<Blob>>();
const seriesIssuesCache = new Map<string, ComicIssue[]>();
let cachedCatalog: LoadedCatalog | null = null;
let activeDirectoryName: string | null = null;

async function collectFromDirectoryHandle(
  dirHandle: BrowserDirectoryHandle,
  prefix = '',
  depth = 0
): Promise<LocalFileEntry[]> {
  if (depth > 3) return [];
  const entries: LocalFileEntry[] = [];

  for await (const [name, handle] of dirHandle.entries()) {
    if (name.startsWith('.')) continue;
    const rel = prefix ? `${prefix}/${name}` : name;

    if (handle.kind === 'directory') {
      const nested = await collectFromDirectoryHandle(handle, rel, depth + 1);
      entries.push(...nested);
    } else if (detectFileType(name) !== null || isCoverImage(name)) {
      entries.push({
        name,
        relativePath: rel,
        getBlob: async () => handle.getFile(),
      });
    }
  }

  return entries;
}

async function collectFromCapacitorDir(
  basePath: string,
  directory: Directory,
  prefix = '',
  depth = 0
): Promise<LocalFileEntry[]> {
  if (depth > 3) return [];
  const fullPath = prefix ? `${basePath}/${prefix}` : basePath;
  const result = await Filesystem.readdir({ path: fullPath, directory });
  const entries: LocalFileEntry[] = [];

  for (const item of result.files) {
    if (item.name.startsWith('.')) continue;
    const rel = prefix ? `${prefix}/${item.name}` : item.name;

    if (item.type === 'directory') {
      const nested = await collectFromCapacitorDir(basePath, directory, rel, depth + 1);
      entries.push(...nested);
    } else if (detectFileType(item.name) !== null || isCoverImage(item.name)) {
      const targetPath = `${basePath}/${rel}`.replace(/\/+/g, '/');
      const fileType = detectFileType(item.name);
      const mime =
        fileType === 'pdf'
          ? 'application/pdf'
          : isCoverImage(item.name)
            ? 'image/jpeg'
            : 'application/zip';

      entries.push({
        name: item.name,
        relativePath: rel,
        size: item.size,
        getBlob: async () => {
          const read = await Filesystem.readFile({ path: targetPath, directory });
          if (typeof read.data === 'string') {
            return base64ToBlob(read.data, mime);
          }
          return read.data;
        },
      });
    }
  }

  return entries;
}

/**
 * Parser dinâmico para arquivos locais:
 * Aceita tanto `Editora/Série/Edição.cbz` quanto `Série/Edição.cbz` (ou arquivos soltos na raiz).
 */
async function buildCatalogFromEntries(
  rootLabel: string,
  entries: LocalFileEntry[]
): Promise<LoadedCatalog> {
  issueBlobGetters.clear();
  seriesIssuesCache.clear();

  type SeriesBucket = {
    publisherName: string;
    seriesName: string;
    coverEntry?: LocalFileEntry;
    comicEntries: LocalFileEntry[];
  };

  const buckets = new Map<string, SeriesBucket>();

  for (const entry of entries) {
    const parts = entry.relativePath.split('/').filter(Boolean);
    if (parts.length === 0) continue;

    let publisherName: string;
    let seriesName: string;

    if (parts.length >= 3) {
      // Editora > Série > Edição
      publisherName = parts[0];
      seriesName = parts[1];
    } else if (parts.length === 2) {
      // Série > Edição
      publisherName = 'Biblioteca Local';
      seriesName = parts[0];
    } else {
      // Arquivos soltos na raiz (sem pasta própria) — cada livro ou série de HQs ganha seu próprio grupo
      const fileType = detectFileType(entry.name);
      publisherName = 'Biblioteca Local';
      seriesName = fileType
        ? deriveLooseItemGroupName(entry.name, isEbookFileType(fileType))
        : rootLabel || 'Biblioteca Local';
    }

    const bucketKey = `${publisherName}::${seriesName}`;
    let bucket = buckets.get(bucketKey);
    if (!bucket) {
      bucket = {
        publisherName,
        seriesName,
        comicEntries: [],
      };
      buckets.set(bucketKey, bucket);
    }

    if (isCoverImage(entry.name)) {
      bucket.coverEntry = entry;
    } else if (detectFileType(entry.name) !== null) {
      bucket.comicEntries.push(entry);
    }
  }

  const publisherMap = new Map<string, Publisher>();
  const allSeries: Series[] = [];

  for (const bucket of buckets.values()) {
    if (bucket.comicEntries.length === 0) continue;

    bucket.comicEntries.sort((a, b) => naturalCollator.compare(a.name, b.name));

    const pubSlug = normalizeSeriesSlug(bucket.publisherName);
    const publisherId = `local-pub-${pubSlug}`;
    let pub = publisherMap.get(publisherId);
    if (!pub) {
      pub = {
        id: publisherId,
        name: bucket.publisherName,
        shortCode: bucket.publisherName.slice(0, 3).toUpperCase() || 'HQ',
        accentColor: '#38BDF8',
        seriesCount: 0,
        issuesCount: 0,
      };
      publisherMap.set(publisherId, pub);
    }

    const seriesSlug = normalizeSeriesSlug(bucket.seriesName);
    const seriesId = `local-series-${pubSlug}-${seriesSlug}`;

    let coverUrl = await offlineStorage.getCover(seriesId);
    let fileMetadata: ComicFileMetadata | null =
      await offlineStorage.getFileMetadataCache(seriesId);

    const sampleFileNames = bucket.comicEntries.slice(0, 5).map((f) => f.name);

    if (!coverUrl && bucket.coverEntry) {
      try {
        const coverBlob = await bucket.coverEntry.getBlob();
        coverUrl = await blobToDataUrl(coverBlob);
        await offlineStorage.saveCover(seriesId, coverUrl);
      } catch (err) {
        console.warn(`[localLibraryService] Erro ao ler capa de ${bucket.seriesName}:`, err);
      }
    }

    if (!coverUrl || !fileMetadata) {
      try {
        const firstEntry = bucket.comicEntries[0];
        const firstType = detectFileType(firstEntry.name);
        if (firstType) {
          const firstBlob = await firstEntry.getBlob();
          const parsed =
            firstType === 'pdf'
              ? await extractCoverAndMetadataFromPdf(firstBlob, {
                  extractCover: !coverUrl,
                  extractMetadata: !fileMetadata,
                })
              : isEbookFileType(firstType)
                ? await extractCoverAndMetadataFromEbook(
                    firstBlob,
                    firstType,
                    firstEntry.name
                  )
                : await extractCoverAndMetadataFromCbz(firstBlob, {
                    extractCover: !coverUrl,
                    extractMetadata: !fileMetadata,
                  });

          if (!coverUrl && parsed.coverUrl) {
            coverUrl = parsed.coverUrl;
            await offlineStorage.saveCover(seriesId, parsed.coverUrl);
          }
          if (!fileMetadata && parsed.metadata) {
            fileMetadata = parsed.metadata;
            await offlineStorage.saveFileMetadataCache(seriesId, parsed.metadata);
          }
        }
      } catch (err) {
        console.warn(
          `[localLibraryService] Erro ao extrair capa/metadados de ${bucket.seriesName}:`,
          err
        );
      }
    }

    const issues: ComicIssue[] = bucket.comicEntries.map((file) => {
      const fileType = detectFileType(file.name) ?? 'cbz';
      const { title, issueNumber } = cleanIssueTitle(file.name);
      const itemKey = buildLocalItemKey(seriesSlug, file.name);
      issueBlobGetters.set(itemKey, file.getBlob);

      return {
        id: itemKey,
        seriesFolderId: seriesId,
        seriesSlug,
        sourceType: 'local',
        localPath: file.relativePath,
        name: file.name,
        title,
        issueNumber,
        mimeType: fileType === 'pdf' ? 'application/pdf' : 'application/zip',
        fileType,
        sizeBytes: file.size,
        coverUrl: coverUrl ?? undefined,
        category: 'issue',
        isOffline: true,
      };
    });

    seriesIssuesCache.set(seriesId, issues);

    allSeries.push({
      id: seriesId,
      slug: seriesSlug,
      publisherId: pub.id,
      publisherName: pub.name,
      folderName: bucket.seriesName,
      sourceType: 'local',
      coverUrl: coverUrl ?? undefined,
      issuesCount: issues.length,
      sampleFileNames,
      fileMetadata: fileMetadata ?? undefined,
      issues,
    });

    pub.seriesCount += 1;
    pub.issuesCount += issues.length;
  }

  const publishers = Array.from(publisherMap.values()).sort((a, b) =>
    naturalCollator.compare(a.name, b.name)
  );
  allSeries.sort((a, b) => naturalCollator.compare(a.folderName, b.folderName));

  const catalog: LoadedCatalog = {
    publishers,
    series: allSeries,
    sourceMode: 'local',
  };
  cachedCatalog = catalog;
  activeDirectoryName = rootLabel;
  return catalog;
}

export const localLibraryService = {
  isNativeAndroid(): boolean {
    return Capacitor.isNativePlatform();
  },

  supportsDirectoryPicker(): boolean {
    return typeof window !== 'undefined' && typeof window.showDirectoryPicker === 'function';
  },

  getActiveDirectoryName(): string | null {
    return activeDirectoryName;
  },

  hasLoadedCatalog(): boolean {
    return cachedCatalog !== null && cachedCatalog.series.length > 0;
  },

  /**
   * Seleciona pasta local no navegador via File System Access API (`showDirectoryPicker`)
   * e persiste o handle no IndexedDB para reabertura futura.
   */
  async pickBrowserDirectory(): Promise<{ directoryUri: string; catalog: LoadedCatalog }> {
    if (!window.showDirectoryPicker) {
      throw new Error(
        'Seu navegador não suporta a File System Access API. Use o seletor de pasta alternativo.'
      );
    }

    const dirHandle = await window.showDirectoryPicker({
      id: 'alexandria-comics-library',
      mode: 'read',
    });

    await offlineStorage.saveLocalDirectoryHandle(dirHandle);
    const entries = await collectFromDirectoryHandle(dirHandle);
    if (entries.filter((e) => detectFileType(e.name) !== null).length === 0) {
      throw new Error(
        'Nenhum arquivo .cbz, .zip ou .pdf foi encontrado dentro da pasta selecionada.'
      );
    }

    const catalog = await buildCatalogFromEntries(dirHandle.name, entries);
    return {
      directoryUri: `web://${dirHandle.name}`,
      catalog,
    };
  },

  /**
   * Fallback universal para navegadores sem `showDirectoryPicker` (via <input webkitdirectory>).
   */
  async loadFromFileList(fileList: FileList): Promise<{ directoryUri: string; catalog: LoadedCatalog }> {
    const files = Array.from(fileList);
    if (files.length === 0) {
      throw new Error('Nenhum arquivo selecionado.');
    }

    let rootName = 'Pasta Local';
    const entries: LocalFileEntry[] = [];

    for (const file of files) {
      if (detectFileType(file.name) === null && !isCoverImage(file.name)) continue;
      const rawRel = (file as File & { webkitRelativePath?: string }).webkitRelativePath || file.name;
      const segments = rawRel.split('/').filter(Boolean);
      if (segments.length > 1) {
        rootName = segments[0];
      }
      const relativePath = segments.length > 1 ? segments.slice(1).join('/') : file.name;

      entries.push({
        name: file.name,
        relativePath,
        size: file.size,
        getBlob: async () => file,
      });
    }

    if (entries.filter((e) => detectFileType(e.name) !== null).length === 0) {
      throw new Error(
        'Nenhum arquivo .cbz, .zip ou .pdf foi encontrado na pasta selecionada.'
      );
    }

    const catalog = await buildCatalogFromEntries(rootName, entries);
    return {
      directoryUri: `web://${rootName}`,
      catalog,
    };
  },

  /**
   * No Android (Capacitor), escaneia um diretório no armazenamento do dispositivo
   * via `@capacitor/filesystem` (ex: `Documents/Alexandria` ou `Download/HQs`).
   */
  async loadFromCapacitorDirectory(
    relativePath: string,
    directory: Directory = Directory.Documents
  ): Promise<{ directoryUri: string; catalog: LoadedCatalog }> {
    const cleanPath = relativePath.trim().replace(/^\/+|\/+$/g, '');

    if (Capacitor.isNativePlatform()) {
      const perm = await Filesystem.requestPermissions().catch(() => null);
      if (perm && perm.publicStorage === 'denied') {
        throw new Error('Permissão de acesso ao armazenamento negada no Android.');
      }
    }

    const entries = await collectFromCapacitorDir(cleanPath, directory);
    if (entries.filter((e) => detectFileType(e.name) !== null).length === 0) {
      throw new Error(
        `Nenhum arquivo .cbz, .zip ou .pdf encontrado em ${directory}/${cleanPath || '(raiz)'}.`
      );
    }

    const label = cleanPath.split('/').pop() || directory;
    const catalog = await buildCatalogFromEntries(label, entries);
    return {
      directoryUri: `capacitor://${directory}/${cleanPath}`,
      catalog,
    };
  },

  /**
   * Tenta restaurar automaticamente a biblioteca local salva anteriormente
   * (usando FileSystemDirectoryHandle no Web ou URI Capacitor no Android).
   */
  async restoreSavedLocalCatalog(localDirectoryUri?: string | null): Promise<LoadedCatalog | null> {
    if (cachedCatalog && cachedCatalog.series.length > 0) {
      return cachedCatalog;
    }

    if (Capacitor.isNativePlatform() && localDirectoryUri?.startsWith('capacitor://')) {
      const withoutScheme = localDirectoryUri.replace('capacitor://', '');
      const [dirName, ...rest] = withoutScheme.split('/');
      const dirEnum =
        dirName === Directory.ExternalStorage
          ? Directory.ExternalStorage
          : Directory.Documents;
      const result = await this.loadFromCapacitorDirectory(rest.join('/'), dirEnum);
      return result.catalog;
    }

    const savedHandle = (await offlineStorage.getLocalDirectoryHandle()) as BrowserDirectoryHandle | null;
    if (!savedHandle) return null;

    try {
      const perm = await savedHandle.queryPermission?.({ mode: 'read' });
      if (perm !== 'granted') {
        return null;
      }
      const entries = await collectFromDirectoryHandle(savedHandle);
      return await buildCatalogFromEntries(savedHandle.name, entries);
    } catch {
      return null;
    }
  },

  /**
   * Solicita novamente permissão de leitura ao handle salvo (requer clique do usuário no navegador).
   */
  async requestSavedHandlePermission(): Promise<LoadedCatalog | null> {
    const savedHandle = (await offlineStorage.getLocalDirectoryHandle()) as BrowserDirectoryHandle | null;
    if (!savedHandle) return null;

    const granted = await savedHandle.requestPermission?.({ mode: 'read' });
    if (granted !== 'granted') {
      throw new Error('Permissão de leitura na pasta local não foi concedida.');
    }

    const entries = await collectFromDirectoryHandle(savedHandle);
    return buildCatalogFromEntries(savedHandle.name, entries);
  },

  listIssuesBySeries(series: Series): ComicIssue[] {
    return seriesIssuesCache.get(series.id) ?? series.issues ?? [];
  },

  async readIssueBlob(issue: ComicIssue): Promise<Blob> {
    const getter = issueBlobGetters.get(issue.id);
    if (getter) {
      return getter();
    }
    throw new Error(
      'Arquivo local indisponível nesta sessão. Selecione novamente sua pasta local nas Configurações.'
    );
  },

  clearCache(): void {
    cachedCatalog = null;
    issueBlobGetters.clear();
    seriesIssuesCache.clear();
  },
};
