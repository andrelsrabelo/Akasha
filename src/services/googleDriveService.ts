import {
  DEMO_SERIES,
  generateDemoCbzBlob,
} from '../data/demoCatalog';
import {
  extractCoverAndMetadataFromCbz,
  extractCoverAndMetadataFromPdf,
} from './cbzParser';
import {
  extractCoverAndMetadataFromEbook,
  isEbookFileType,
} from './ebookParser';
import { offlineStorage } from './offlineStorage';
import {
  deriveLooseItemGroupName,
  extractGoogleDriveFolderId,
  normalizeSeriesSlug,
} from '../utils/slug';
import type {
  AppModule,
  ComicFileMetadata,
  ComicIssue,
  DownloadProgress,
  MediaFileType,
  Publisher,
  Series,
} from '../types/comic';

const DRIVE_API_BASE = 'https://www.googleapis.com/drive/v3';
const FOLDER_MIME = 'application/vnd.google-apps.folder';

const naturalCollator = new Intl.Collator(undefined, {
  numeric: true,
  sensitivity: 'base',
});

interface DriveFileItem {
  id: string;
  name: string;
  mimeType: string;
  size?: string;
  thumbnailLink?: string;
  shortcutDetails?: {
    targetId?: string;
    targetMimeType?: string;
  };
}

interface DriveListResponse {
  files?: DriveFileItem[];
  nextPageToken?: string;
}

export interface DriveAccessTestResult {
  folderId: string;
  folderName: string;
  childrenCount: number;
}

export interface LoadedCatalog {
  publishers: Publisher[];
  series: Series[];
  sourceMode: 'gdrive' | 'local' | 'demo';
}

let activeRootFolderId: string | null = null;

function getApiKey(): string {
  return ((import.meta.env.VITE_GDRIVE_API_KEY as string | undefined) ?? '').trim();
}

function getEffectiveRootFolderId(overrideRootId?: string | null): string {
  if (overrideRootId?.trim()) return overrideRootId.trim();
  if (activeRootFolderId?.trim()) return activeRootFolderId.trim();
  return '';
}

function detectFileType(
  fileName: string,
  mimeType: string,
  module: AppModule = 'comics'
): MediaFileType | null {
  const lower = fileName.toLowerCase();
  if (module === 'ebooks') {
    if (lower.endsWith('.epub') || mimeType === 'application/epub+zip') return 'epub';
    if (lower.endsWith('.mobi') || mimeType === 'application/x-mobipocket-ebook') return 'mobi';
    if (lower.endsWith('.azw3')) return 'azw3';
    if (lower.endsWith('.azw')) return 'azw';
    if (lower.endsWith('.fb2')) return 'fb2';
    if (lower.endsWith('.txt') || mimeType === 'text/plain') return 'txt';
    if (lower.endsWith('.pdf') || mimeType === 'application/pdf') return 'pdf';
    return null;
  }

  if (lower.endsWith('.cbz')) return 'cbz';
  if (lower.endsWith('.zip')) return 'zip';
  if (lower.endsWith('.pdf') || mimeType === 'application/pdf') return 'pdf';
  return null;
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

async function listDriveChildren(folderId: string, extraQuery = ''): Promise<DriveFileItem[]> {
  const apiKey = getApiKey();
  if (!apiKey) {
    throw new Error('VITE_GDRIVE_API_KEY não configurada no ambiente.');
  }

  const qParts = [`'${folderId}' in parents`, 'trashed = false'];
  if (extraQuery) qParts.push(extraQuery);

  const allFiles: DriveFileItem[] = [];
  let pageToken: string | undefined;

  do {
    const params = new URLSearchParams({
      q: qParts.join(' and '),
      fields: 'nextPageToken, files(id, name, mimeType, size, thumbnailLink, shortcutDetails(targetId, targetMimeType))',
      pageSize: '200',
      orderBy: 'name',
      supportsAllDrives: 'true',
      includeItemsFromAllDrives: 'true',
      key: apiKey,
    });
    if (pageToken) params.set('pageToken', pageToken);

    const res = await fetch(`${DRIVE_API_BASE}/files?${params.toString()}`);
    if (!res.ok) {
      throw new Error(`Google Drive API error (${res.status}): ${await res.text()}`);
    }
    const json = (await res.json()) as DriveListResponse;
    if (json.files) {
      for (const f of json.files) {
        if (
          f.mimeType === 'application/vnd.google-apps.shortcut' &&
          f.shortcutDetails?.targetId
        ) {
          allFiles.push({
            ...f,
            id: f.shortcutDetails.targetId,
            mimeType: f.shortcutDetails.targetMimeType || f.mimeType,
          });
        } else {
          allFiles.push(f);
        }
      }
    }
    pageToken = json.nextPageToken;
  } while (pageToken);

  return allFiles;
}

function buildDriveMediaUrl(fileId: string): string {
  const apiKey = getApiKey();
  return `${DRIVE_API_BASE}/files/${encodeURIComponent(fileId)}?alt=media&supportsAllDrives=true&key=${encodeURIComponent(apiKey)}`;
}

function buildDriveProxyMediaUrl(fileId: string): string {
  const apiKey = getApiKey();
  return `/gdrive-proxy/files/${encodeURIComponent(fileId)}?alt=media&supportsAllDrives=true&key=${encodeURIComponent(apiKey)}`;
}

async function fetchDriveFileBlob(
  fileId: string,
  onProgress?: (progress: DownloadProgress) => void
): Promise<Blob> {
  const url = buildDriveMediaUrl(fileId);
  let response: Response;

  try {
    response = await fetch(url);
  } catch (directErr) {
    // Fallback via proxy local em dev caso o redirecionamento do Google Drive seja bloqueado por CORS
    if (import.meta.env.DEV) {
      response = await fetch(buildDriveProxyMediaUrl(fileId));
    } else {
      throw directErr;
    }
  }

  if (!response.ok) {
    const errBody = await response.text().catch(() => '');
    if (
      response.status === 403 &&
      (/<title>Sorry/i.test(errBody) || /automated queries/i.test(errBody))
    ) {
      throw new Error(
        'O Google Drive bloqueou temporariamente downloads diretos nesta rede por excesso de requisições recentes. Aguarde alguns minutos e tente novamente.'
      );
    }
    let detail = '';
    try {
      const parsed = JSON.parse(errBody) as { error?: { message?: string } };
      detail = parsed.error?.message ? ` — ${parsed.error.message}` : '';
    } catch {
      if (errBody) detail = ` — ${errBody.slice(0, 160)}`;
    }
    throw new Error(
      `Falha no download do arquivo ${fileId} (HTTP ${response.status})${detail}`
    );
  }

  const contentLengthHeader = response.headers.get('content-length');
  const totalBytes = contentLengthHeader ? parseInt(contentLengthHeader, 10) : 0;

  if (!response.body || !onProgress) {
    const blob = await response.blob();
    onProgress?.({
      fileId,
      loadedBytes: blob.size,
      totalBytes: blob.size,
      percentage: 100,
      status: 'done',
    });
    return blob;
  }

  const reader = response.body.getReader();
  const chunks: Uint8Array<ArrayBuffer>[] = [];
  let loadedBytes = 0;

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (value) {
      chunks.push(new Uint8Array(value));
      loadedBytes += value.byteLength;
      const percentage =
        totalBytes > 0 ? Math.min(99, Math.round((loadedBytes / totalBytes) * 100)) : 0;

      onProgress({
        fileId,
        loadedBytes,
        totalBytes,
        percentage,
        status: 'downloading',
      });
    }
  }

  const blob = new Blob(chunks);
  onProgress({
    fileId,
    loadedBytes: blob.size,
    totalBytes: totalBytes || blob.size,
    percentage: 100,
    status: 'done',
  });
  return blob;
}

async function buildSeriesFromDriveFolder(
  folder: DriveFileItem,
  publisher: Publisher,
  preloadedFiles?: DriveFileItem[],
  module: AppModule = 'comics'
): Promise<Series> {
  const files =
    preloadedFiles ??
    (await listDriveChildren(folder.id, `mimeType != '${FOLDER_MIME}'`));

  const coverFile = files.find((f) => /^cover\.(jpe?g|png|webp)$/i.test(f.name));
  const comicFiles = files
    .filter((f) => detectFileType(f.name, f.mimeType, module) !== null)
    .sort((a, b) => naturalCollator.compare(a.name, b.name));

  let coverUrl = await offlineStorage.getCover(folder.id);
  let fileMetadata: ComicFileMetadata | null =
    await offlineStorage.getFileMetadataCache(folder.id);

  const sampleFileNames = comicFiles.slice(0, 5).map((f) => f.name);

  if (coverFile && !coverUrl) {
    coverUrl =
      coverFile.thumbnailLink?.replace(/=s\d+$/, '=s600') ||
      buildDriveMediaUrl(coverFile.id);
    await offlineStorage.saveCover(folder.id, coverUrl);
  }

  if (!coverUrl && comicFiles[0]?.thumbnailLink) {
    coverUrl = comicFiles[0].thumbnailLink.replace(/=s\d+$/, '=s600');
    await offlineStorage.saveCover(folder.id, coverUrl);
  }

  // Extrai capa/metadados apenas se o arquivo já estiver baixado offline (evita disparar
  // dezenas de downloads simultâneos no Drive durante o carregamento do catálogo, o que causa HTTP 403)
  if (comicFiles.length > 0 && (!coverUrl || !fileMetadata)) {
    const firstComic = comicFiles[0];
    const firstType = detectFileType(firstComic.name, firstComic.mimeType, module);
    if (firstType) {
      try {
        const blob = await offlineStorage.getOfflineIssueBlob(firstComic.id);

        if (blob) {
          const parsed =
            firstType === 'pdf'
              ? await extractCoverAndMetadataFromPdf(blob, {
                  extractCover: !coverUrl,
                  extractMetadata: !fileMetadata,
                })
              : isEbookFileType(firstType)
                ? await extractCoverAndMetadataFromEbook(
                    blob,
                    firstType,
                    firstComic.name
                  )
                : await extractCoverAndMetadataFromCbz(blob, {
                    extractCover: !coverUrl,
                    extractMetadata: !fileMetadata,
                  });

          if (!coverUrl && parsed.coverUrl) {
            coverUrl = parsed.coverUrl;
            await offlineStorage.saveCover(folder.id, parsed.coverUrl);
          }
          if (!fileMetadata && parsed.metadata) {
            fileMetadata = parsed.metadata;
            await offlineStorage.saveFileMetadataCache(folder.id, parsed.metadata);
          }
        }
      } catch (err) {
        console.warn(
          `[googleDriveService] Não foi possível extrair capa/metadados de ${firstComic.name}:`,
          err
        );
      }
    }
  }

  return {
    id: folder.id,
    slug: normalizeSeriesSlug(folder.name),
    publisherId: publisher.id,
    publisherName: publisher.name,
    folderName: folder.name,
    sourceType: 'gdrive',
    coverFileId: coverFile?.id,
    coverUrl: coverUrl ?? undefined,
    issuesCount: comicFiles.length,
    sampleFileNames,
    fileMetadata: fileMetadata ?? undefined,
  };
}

export const googleDriveService = {
  setActiveRootFolderId(folderId: string | null): void {
    activeRootFolderId = folderId?.trim() || null;
  },

  hasApiKey(): boolean {
    return Boolean(getApiKey());
  },

  isConfigured(overrideRootId?: string | null): boolean {
    return Boolean(getApiKey() && getEffectiveRootFolderId(overrideRootId));
  },

  /**
   * Extrai o folderId via Regex e testa o acesso via Google Drive API v3 (`VITE_GDRIVE_API_KEY`).
   */
  async testFolderAccess(folderUrlOrId: string): Promise<DriveAccessTestResult> {
    const apiKey = getApiKey();
    if (!apiKey) {
      throw new Error(
        'Chave VITE_GDRIVE_API_KEY não encontrada no arquivo .env.'
      );
    }

    const folderId = extractGoogleDriveFolderId(folderUrlOrId);
    if (!folderId) {
      throw new Error(
        'Link inválido. Cole uma URL de pasta do Google Drive (ex: https://drive.google.com/drive/folders/ID).'
      );
    }

    const metaParams = new URLSearchParams({
      fields: 'id,name,mimeType',
      key: apiKey,
    });
    const metaRes = await fetch(
      `${DRIVE_API_BASE}/files/${encodeURIComponent(folderId)}?${metaParams.toString()}`
    );

    if (!metaRes.ok) {
      if (metaRes.status === 404 || metaRes.status === 403) {
        throw new Error(
          'Pasta não acessível. Verifique se o compartilhamento está como "Qualquer pessoa com o link (Leitor)".'
        );
      }
      throw new Error(`Erro na API do Google Drive (HTTP ${metaRes.status}).`);
    }

    const meta = (await metaRes.json()) as DriveFileItem;
    if (meta.mimeType !== FOLDER_MIME) {
      throw new Error('O link informado aponta para um arquivo, não para uma pasta.');
    }

    const children = await listDriveChildren(folderId);
    return {
      folderId: meta.id,
      folderName: meta.name,
      childrenCount: children.length,
    };
  },

  /**
   * Estrutura de Leitura Dinâmica:
   * Aceita tanto `Editora > Série > Edições` quanto pastas diretas `Série > Edições`
   * (e até arquivos soltos na raiz), extraindo `cover.jpg` ou a primeira página do primeiro CBZ/PDF.
   */
  async loadCatalog(
    overrideRootId?: string | null,
    module: AppModule = 'comics'
  ): Promise<LoadedCatalog> {
    const rootFolderId = getEffectiveRootFolderId(overrideRootId);
    if (!getApiKey() || !rootFolderId) {
      return {
        publishers: [],
        series: [],
        sourceMode: 'gdrive',
      };
    }

    const rootChildren = await listDriveChildren(rootFolderId);
    const rootFolders = rootChildren
      .filter((item) => item.mimeType === FOLDER_MIME)
      .sort((a, b) => naturalCollator.compare(a.name, b.name));
    const rootComicFiles = rootChildren.filter(
      (item) =>
        item.mimeType !== FOLDER_MIME &&
        detectFileType(item.name, item.mimeType, module) !== null
    );

    const publishers: Publisher[] = [];
    const allSeries: Series[] = [];

    const directPublisher: Publisher = {
      id: `direct-${rootFolderId}`,
      name: module === 'ebooks' ? 'Meus Livros' : 'Minha Biblioteca',
      shortCode: module === 'ebooks' ? 'LIV' : 'HQ',
      accentColor: '#E5A93C',
      seriesCount: 0,
      issuesCount: 0,
    };
    const directSeriesList: Series[] = [];

    // Caso 0: arquivos soltos diretamente na pasta raiz (mesmo que também existam subpastas!)
    if (rootComicFiles.length > 0) {
      const looseGroups = new Map<string, { title: string; files: DriveFileItem[] }>();

      for (const file of rootComicFiles) {
        const groupTitle = deriveLooseItemGroupName(file.name, module === 'ebooks');
        const groupSlug = normalizeSeriesSlug(groupTitle);
        const existing = looseGroups.get(groupSlug);
        if (existing) {
          existing.files.push(file);
        } else {
          looseGroups.set(groupSlug, { title: groupTitle, files: [file] });
        }
      }

      const offlineIds = await offlineStorage.getOfflineIssueIds();

      const looseSeriesList = await Promise.all(
        Array.from(looseGroups.entries()).map(async ([groupSlug, group]) => {
          const virtualFolderId = `loose-${rootFolderId}-${groupSlug}`;
          const matchingLooseCover = rootChildren.find(
            (item) =>
              item.mimeType !== FOLDER_MIME &&
              new RegExp(`^${groupSlug.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\.cover\\.(jpe?g|png|webp)$`, 'i').test(
                item.name
              )
          );
          const groupFiles = matchingLooseCover
            ? [...group.files, { ...matchingLooseCover, name: 'cover.jpg' }]
            : group.files;
          const built = await buildSeriesFromDriveFolder(
            { id: virtualFolderId, name: group.title, mimeType: FOLDER_MIME },
            directPublisher,
            groupFiles,
            module
          );

          // Anexa as edições diretamente (já que arquivos soltos não têm subpasta própria no Drive)
          const sortedFiles = [...group.files].sort((a, b) =>
            naturalCollator.compare(a.name, b.name)
          );
          const issues: ComicIssue[] = sortedFiles
            .map((file) => {
              const fileType = detectFileType(file.name, file.mimeType, module);
              if (!fileType) return null;
              const { title, issueNumber } = cleanIssueTitle(file.name);
              return {
                id: file.id,
                seriesFolderId: virtualFolderId,
                seriesSlug: built.slug,
                sourceType: 'gdrive' as const,
                name: file.name,
                title,
                issueNumber,
                mimeType: file.mimeType,
                fileType,
                sizeBytes: file.size ? parseInt(file.size, 10) : undefined,
                coverUrl: built.coverUrl,
                category: 'issue' as const,
                isOffline: offlineIds.has(file.id),
              };
            })
            .filter((item): item is NonNullable<typeof item> => item !== null);

          return {
            ...built,
            issues,
            issuesCount: issues.length,
          };
        })
      );

      directSeriesList.push(...looseSeriesList.filter((s) => s.issuesCount > 0));
    }

    await Promise.all(
      rootFolders.map(async (level1Folder) => {
        const children = await listDriveChildren(level1Folder.id);
        const subFolders = children
          .filter((c) => c.mimeType === FOLDER_MIME)
          .sort((a, b) => naturalCollator.compare(a.name, b.name));
        const files = children.filter((c) => c.mimeType !== FOLDER_MIME);
        const directComics = files.filter(
          (f) => detectFileType(f.name, f.mimeType, module) !== null
        );

        if (subFolders.length > 0) {
          const pub: Publisher = {
            id: level1Folder.id,
            name: level1Folder.name,
            shortCode: level1Folder.name.slice(0, 3).toUpperCase() || (module === 'ebooks' ? 'LIV' : 'HQ'),
            accentColor: '#E5A93C',
            seriesCount: 0,
            issuesCount: 0,
          };

          const pubSeries = await Promise.all(
            subFolders.map((seriesFolder) =>
              buildSeriesFromDriveFolder(seriesFolder, pub, undefined, module)
            )
          );

          if (directComics.length > 0) {
            const extraSeries = await buildSeriesFromDriveFolder(
              level1Folder,
              pub,
              files,
              module
            );
            pubSeries.unshift(extraSeries);
          }

          const validSeries = pubSeries.filter((s) => s.issuesCount > 0);
          if (validSeries.length > 0) {
            pub.seriesCount = validSeries.length;
            pub.issuesCount = validSeries.reduce((acc, s) => acc + s.issuesCount, 0);
            publishers.push(pub);
            allSeries.push(...validSeries);
          }
        } else if (directComics.length > 0) {
          const seriesItem = await buildSeriesFromDriveFolder(
            level1Folder,
            directPublisher,
            files,
            module
          );
          directSeriesList.push(seriesItem);
        }
      })
    );

    if (directSeriesList.length > 0) {
      directSeriesList.sort((a, b) => naturalCollator.compare(a.folderName, b.folderName));
      directPublisher.seriesCount = directSeriesList.length;
      directPublisher.issuesCount = directSeriesList.reduce(
        (acc, s) => acc + s.issuesCount,
        0
      );
      publishers.unshift(directPublisher);
      allSeries.push(...directSeriesList);
    }

    publishers.sort((a, b) => naturalCollator.compare(a.name, b.name));

    return {
      publishers,
      series: allSeries,
      sourceMode: 'gdrive',
    };
  },

  /**
   * Lista as edições (.cbz, .zip, .pdf) dentro de uma pasta de série no Google Drive.
   */
  async listIssuesBySeries(
    series: Series,
    module: AppModule = 'comics'
  ): Promise<ComicIssue[]> {
    const offlineIds = await offlineStorage.getOfflineIssueIds();

    if (series.id.startsWith('loose-') && series.issues && series.issues.length > 0) {
      return series.issues.map((issue) => ({
        ...issue,
        coverUrl: issue.coverUrl || series.coverUrl,
        isOffline: offlineIds.has(issue.id),
      }));
    }

    if (!this.isConfigured() || series.sourceType !== 'gdrive') {
      const demo = DEMO_SERIES.find((s) => s.id === series.id);
      return (demo?.issues ?? []).map((issue) => ({
        ...issue,
        isOffline: offlineIds.has(issue.id),
      }));
    }

    const files = await listDriveChildren(
      series.id,
      `mimeType != '${FOLDER_MIME}'`
    );

    return files
      .map((file) => {
        const fileType = detectFileType(file.name, file.mimeType, module);
        if (!fileType) return null;
        const { title, issueNumber } = cleanIssueTitle(file.name);
        return {
          id: file.id,
          seriesFolderId: series.id,
          seriesSlug: series.slug,
          sourceType: 'gdrive' as const,
          name: file.name,
          title,
          issueNumber,
          mimeType: file.mimeType,
          fileType,
          sizeBytes: file.size ? parseInt(file.size, 10) : undefined,
          coverUrl: series.coverUrl,
          category: 'issue' as const,
          isOffline: offlineIds.has(file.id),
        };
      })
      .filter((item): item is NonNullable<typeof item> => item !== null)
      .sort((a, b) => naturalCollator.compare(a.name, b.name));
  },

  /**
   * Baixa a edição do Drive (com progresso via ReadableStream) ou gera demo CBZ.
   */
  async downloadIssue(
    issue: ComicIssue,
    seriesTitle: string,
    onProgress?: (progress: DownloadProgress) => void
  ): Promise<Blob> {
    const cached = await offlineStorage.getOfflineIssueBlob(issue.id);
    if (cached) {
      onProgress?.({
        fileId: issue.id,
        loadedBytes: cached.size,
        totalBytes: cached.size,
        percentage: 100,
        status: 'done',
      });
      return cached;
    }

    if (!this.isConfigured() || issue.sourceType !== 'gdrive') {
      for (const pct of [20, 55, 85]) {
        onProgress?.({
          fileId: issue.id,
          loadedBytes: pct * 1024,
          totalBytes: 100 * 1024,
          percentage: pct,
          status: 'downloading',
        });
        await new Promise((r) => setTimeout(r, 110));
      }
      const demoBlob = await generateDemoCbzBlob(issue, seriesTitle);
      await offlineStorage.saveOfflineIssue(
        issue.id,
        issue.seriesFolderId,
        issue.name,
        issue.fileType,
        demoBlob
      );
      onProgress?.({
        fileId: issue.id,
        loadedBytes: demoBlob.size,
        totalBytes: demoBlob.size,
        percentage: 100,
        status: 'done',
      });
      return demoBlob;
    }

    const blob = await fetchDriveFileBlob(issue.id, onProgress);
    await offlineStorage.saveOfflineIssue(
      issue.id,
      issue.seriesFolderId,
      issue.name,
      issue.fileType,
      blob
    );
    return blob;
  },

  hasOAuthUploadConfig(): boolean {
    return Boolean(
      ((import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined) ?? '').trim()
    );
  },

  /**
   * Faz upload de uma capa personalizada diretamente para a pasta do Google Drive do usuário
   * via Google Identity Services OAuth2 (`VITE_GOOGLE_CLIENT_ID`).
   * - Para séries com pasta própria: salva como `cover.jpg` dentro da pasta da série.
   * - Para livros/HQs soltos na raiz: salva como `<series.slug>.cover.jpg` na pasta raiz.
   */
  async uploadCoverToDrive(
    series: Series,
    imageBlob: Blob,
    overrideRootId?: string | null
  ): Promise<{ uploadedToDrive: boolean; fileId?: string; message?: string }> {
    const clientId = (
      (import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined) ?? ''
    ).trim();

    if (!clientId) {
      return {
        uploadedToDrive: false,
        message:
          'Capa salva localmente. Para gravar também no Google Drive, configure VITE_GOOGLE_CLIENT_ID (OAuth) no .env.',
      };
    }

    const parentFolderId = series.id.startsWith('loose-')
      ? getEffectiveRootFolderId(overrideRootId)
      : series.id;

    if (!parentFolderId) {
      return {
        uploadedToDrive: false,
        message: 'Pasta de destino no Google Drive não identificada.',
      };
    }

    const accessToken = await requestGoogleDriveWriteToken(clientId);
    const fileName = series.id.startsWith('loose-')
      ? `${series.slug}.cover.jpg`
      : 'cover.jpg';

    const metadata = {
      name: fileName,
      parents: [parentFolderId],
      mimeType: imageBlob.type || 'image/jpeg',
    };

    const form = new FormData();
    form.append(
      'metadata',
      new Blob([JSON.stringify(metadata)], { type: 'application/json' })
    );
    form.append('file', imageBlob, fileName);

    const res = await fetch(
      'https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&supportsAllDrives=true',
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${accessToken}`,
        },
        body: form,
      }
    );

    if (!res.ok) {
      const errText = await res.text().catch(() => '');
      throw new Error(`Falha ao salvar capa no Google Drive (${res.status}): ${errText}`);
    }

    const json = (await res.json()) as { id?: string };
    return {
      uploadedToDrive: true,
      fileId: json.id,
      message: `Capa salva no seu Google Drive (${fileName}).`,
    };
  },
};

let cachedOAuthToken: { token: string; expiresAt: number } | null = null;

function loadGoogleGsiScript(): Promise<void> {
  return new Promise((resolve, reject) => {
    const g = (window as unknown as { google?: { accounts?: { oauth2?: unknown } } }).google;
    if (g?.accounts?.oauth2) {
      resolve();
      return;
    }
    const existing = document.querySelector<HTMLScriptElement>(
      'script[src="https://accounts.google.com/gsi/client"]'
    );
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('Falha ao carregar Google Identity Services.')), { once: true });
      return;
    }
    const script = document.createElement('script');
    script.src = 'https://accounts.google.com/gsi/client';
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () =>
      reject(new Error('Falha ao carregar Google Identity Services.'));
    document.head.appendChild(script);
  });
}

async function requestGoogleDriveWriteToken(clientId: string): Promise<string> {
  if (cachedOAuthToken && Date.now() < cachedOAuthToken.expiresAt - 60_000) {
    return cachedOAuthToken.token;
  }

  await loadGoogleGsiScript();

  return new Promise<string>((resolve, reject) => {
    const googleApi = (
      window as unknown as {
        google?: {
          accounts?: {
            oauth2?: {
              initTokenClient: (cfg: {
                client_id: string;
                scope: string;
                callback: (resp: {
                  access_token?: string;
                  expires_in?: number;
                  error?: string;
                }) => void;
              }) => { requestAccessToken: () => void };
            };
          };
        };
      }
    ).google;

    const oauth2 = googleApi?.accounts?.oauth2;
    if (!oauth2) {
      reject(new Error('Google OAuth2 indisponível no navegador.'));
      return;
    }

    const tokenClient = oauth2.initTokenClient({
      client_id: clientId,
      scope: 'https://www.googleapis.com/auth/drive',
      callback: (resp) => {
        if (resp.error || !resp.access_token) {
          reject(new Error(resp.error || 'Autorização do Google Drive cancelada.'));
          return;
        }
        cachedOAuthToken = {
          token: resp.access_token,
          expiresAt: Date.now() + (resp.expires_in ?? 3600) * 1000,
        };
        resolve(resp.access_token);
      },
    });

    tokenClient.requestAccessToken();
  });
}
