import JSZip from 'jszip';
import * as pdfjsLib from 'pdfjs-dist';
import pdfWorkerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url';
import type { ComicFileMetadata } from '../types/comic';

pdfjsLib.GlobalWorkerOptions.workerSrc = pdfWorkerUrl;

const IMAGE_EXT_REGEX = /\.(jpe?g|png|webp|gif|bmp|avif)$/i;

const naturalCollator = new Intl.Collator(undefined, {
  numeric: true,
  sensitivity: 'base',
});

export interface ParsedComicBook {
  fileType: 'cbz' | 'zip' | 'pdf';
  totalPages: number;
  /** Retorna uma Object URL (ou data URL) para a página (índice 0-based) */
  getPageUrl: (pageIndex: number) => Promise<string>;
  /** Pré-carrega páginas vizinhas (anterior e seguinte) na memória */
  preloadAround: (pageIndex: number) => void;
  /** Libera Object URLs e recursos da memória ao fechar o leitor */
  dispose: () => void;
}

function getMimeFromFilename(filename: string): string {
  const lower = filename.toLowerCase();
  if (lower.endsWith('.png')) return 'image/png';
  if (lower.endsWith('.webp')) return 'image/webp';
  if (lower.endsWith('.gif')) return 'image/gif';
  if (lower.endsWith('.avif')) return 'image/avif';
  return 'image/jpeg';
}

function isValidComicImageEntry(name: string, isDir: boolean): boolean {
  if (isDir) return false;
  if (name.startsWith('__MACOSX/') || name.includes('/._')) return false;
  const baseName = name.split('/').pop() ?? '';
  if (baseName.startsWith('.')) return false;
  return IMAGE_EXT_REGEX.test(baseName);
}

/**
 * Abre um arquivo .cbz / .zip sob demanda na memória com extração preguiçosa (lazy)
 * e cache de Object URLs + pré-carregamento das páginas vizinhas.
 */
export async function openCbzBook(blob: Blob): Promise<ParsedComicBook> {
  const zip = await JSZip.loadAsync(blob);

  const imageEntries = Object.values(zip.files)
    .filter((entry) => isValidComicImageEntry(entry.name, entry.dir))
    .sort((a, b) => naturalCollator.compare(a.name, b.name));

  if (imageEntries.length === 0) {
    throw new Error('Nenhuma imagem encontrada dentro do arquivo CBZ/ZIP.');
  }

  const pageUrlCache = new Map<number, string>();
  const pendingLoads = new Map<number, Promise<string>>();

  const getPageUrl = async (pageIndex: number): Promise<string> => {
    const safeIndex = Math.max(0, Math.min(pageIndex, imageEntries.length - 1));
    const cached = pageUrlCache.get(safeIndex);
    if (cached) return cached;

    const inflight = pendingLoads.get(safeIndex);
    if (inflight) return inflight;

    const loadPromise = (async () => {
      const entry = imageEntries[safeIndex];
      const buffer = await entry.async('arraybuffer');
      const mime = getMimeFromFilename(entry.name);
      const imageBlob = new Blob([buffer], { type: mime });
      const url = URL.createObjectURL(imageBlob);
      pageUrlCache.set(safeIndex, url);
      pendingLoads.delete(safeIndex);
      return url;
    })();

    pendingLoads.set(safeIndex, loadPromise);
    return loadPromise;
  };

  const preloadAround = (pageIndex: number) => {
    const targets = [pageIndex - 1, pageIndex + 1, pageIndex + 2];
    for (const idx of targets) {
      if (idx >= 0 && idx < imageEntries.length && !pageUrlCache.has(idx)) {
        void getPageUrl(idx).catch(() => {});
      }
    }
  };

  const dispose = () => {
    for (const url of pageUrlCache.values()) {
      URL.revokeObjectURL(url);
    }
    pageUrlCache.clear();
    pendingLoads.clear();
  };

  return {
    fileType: 'cbz',
    totalPages: imageEntries.length,
    getPageUrl,
    preloadAround,
    dispose,
  };
}

/**
 * Fallback com pdfjs-dist para leitura de arquivos .pdf
 */
export async function openPdfBook(blob: Blob): Promise<ParsedComicBook> {
  const arrayBuffer = await blob.arrayBuffer();
  const loadingTask = pdfjsLib.getDocument({ data: new Uint8Array(arrayBuffer) });
  const pdfDoc = await loadingTask.promise;

  const pageUrlCache = new Map<number, string>();
  const pendingLoads = new Map<number, Promise<string>>();

  const getPageUrl = async (pageIndex: number): Promise<string> => {
    const safeIndex = Math.max(0, Math.min(pageIndex, pdfDoc.numPages - 1));
    const cached = pageUrlCache.get(safeIndex);
    if (cached) return cached;

    const inflight = pendingLoads.get(safeIndex);
    if (inflight) return inflight;

    const loadPromise = (async () => {
      const page = await pdfDoc.getPage(safeIndex + 1);
      const viewport = page.getViewport({ scale: 1.75 });
      const canvas = document.createElement('canvas');
      canvas.width = viewport.width;
      canvas.height = viewport.height;
      const ctx = canvas.getContext('2d');
      if (!ctx) {
        throw new Error('Não foi possível inicializar o canvas para renderizar PDF.');
      }

      await page.render({ canvas, canvasContext: ctx, viewport }).promise;
      const renderedBlob = await new Promise<Blob>((resolve, reject) => {
        canvas.toBlob(
          (b) => (b ? resolve(b) : reject(new Error('Falha ao converter página PDF'))),
          'image/webp',
          0.9
        );
      });
      const url = URL.createObjectURL(renderedBlob);
      pageUrlCache.set(safeIndex, url);
      pendingLoads.delete(safeIndex);
      return url;
    })();

    pendingLoads.set(safeIndex, loadPromise);
    return loadPromise;
  };

  const preloadAround = (pageIndex: number) => {
    const targets = [pageIndex - 1, pageIndex + 1];
    for (const idx of targets) {
      if (idx >= 0 && idx < pdfDoc.numPages && !pageUrlCache.has(idx)) {
        void getPageUrl(idx).catch(() => {});
      }
    }
  };

  const dispose = () => {
    for (const url of pageUrlCache.values()) {
      URL.revokeObjectURL(url);
    }
    pageUrlCache.clear();
    pendingLoads.clear();
    void pdfDoc.destroy();
  };

  return {
    fileType: 'pdf',
    totalPages: pdfDoc.numPages,
    getPageUrl,
    preloadAround,
    dispose,
  };
}

/**
 * Abre automaticamente CBZ, ZIP ou PDF.
 */
export async function openComicBlob(
  blob: Blob,
  fileType: 'cbz' | 'zip' | 'pdf'
): Promise<ParsedComicBook> {
  if (fileType === 'pdf') {
    return openPdfBook(blob);
  }
  return openCbzBook(blob);
}

function getXmlTagText(doc: Document, tagName: string): string | undefined {
  const el =
    doc.getElementsByTagName(tagName)[0] ??
    doc.getElementsByTagName(tagName.toLowerCase())[0];
  const value = el?.textContent?.trim();
  return value ? value : undefined;
}

function parseComicInfoXml(xmlText: string): ComicFileMetadata | null {
  try {
    const parser = new DOMParser();
    const doc = parser.parseFromString(xmlText, 'text/xml');
    if (doc.getElementsByTagName('parsererror').length > 0) {
      return null;
    }

    const meta: ComicFileMetadata = {
      title: getXmlTagText(doc, 'Title'),
      series: getXmlTagText(doc, 'Series'),
      publisher: getXmlTagText(doc, 'Publisher'),
      imprint: getXmlTagText(doc, 'Imprint'),
      writer: getXmlTagText(doc, 'Writer'),
      penciller: getXmlTagText(doc, 'Penciller'),
      summary: getXmlTagText(doc, 'Summary')?.slice(0, 400),
      year: getXmlTagText(doc, 'Year'),
      genre: getXmlTagText(doc, 'Genre'),
    };

    const hasAny = Object.values(meta).some(Boolean);
    return hasAny ? meta : null;
  } catch {
    return null;
  }
}

async function extractMetadataFromZipInstance(
  zip: JSZip
): Promise<ComicFileMetadata | null> {
  const entries = Object.values(zip.files).filter(
    (e) => !e.dir && !e.name.startsWith('__MACOSX/') && !e.name.includes('/._')
  );

  let comicInfoMeta: ComicFileMetadata | null = null;

  const comicInfoEntry = entries.find((e) => {
    const base = e.name.split('/').pop()?.toLowerCase() ?? '';
    return base === 'comicinfo.xml';
  });

  if (comicInfoEntry) {
    try {
      const xmlText = await comicInfoEntry.async('string');
      comicInfoMeta = parseComicInfoXml(xmlText);
    } catch {
      // Ignora XML corrompido
    }
  }

  const internalPaths = entries
    .map((e) => e.name)
    .sort((a, b) => naturalCollator.compare(a, b))
    .slice(0, 6);

  if (!comicInfoMeta && internalPaths.length === 0) {
    return null;
  }

  return {
    ...(comicInfoMeta ?? {}),
    internalPaths: internalPaths.length > 0 ? internalPaths : undefined,
  };
}

async function extractMetadataFromPdfDoc(
  pdfDoc: pdfjsLib.PDFDocumentProxy
): Promise<ComicFileMetadata | null> {
  const meta: ComicFileMetadata = {};

  try {
    const pdfMeta = await pdfDoc.getMetadata();
    const info = (pdfMeta?.info ?? {}) as Record<string, unknown>;
    const str = (key: string): string | undefined => {
      const val = info[key];
      if (typeof val === 'string' && val.trim()) return val.trim();
      return undefined;
    };

    meta.title = str('Title');
    meta.writer = str('Author');
    meta.summary = str('Subject')?.slice(0, 300);
    meta.keywords = str('Keywords')?.slice(0, 250);
    const creator = str('Creator');
    const producer = str('Producer');
    if (creator || producer) {
      meta.imprint = [creator, producer].filter(Boolean).join(' / ').slice(0, 120);
    }
  } catch {
    // Ignora falha na leitura de metadados PDF
  }

  // Lê texto das 2 primeiras páginas (capa / ficha técnica / indicia com editora)
  try {
    const snippetParts: string[] = [];
    const maxPages = Math.min(2, pdfDoc.numPages);
    for (let pageNum = 1; pageNum <= maxPages; pageNum++) {
      const page = await pdfDoc.getPage(pageNum);
      const textContent = await page.getTextContent();
      const pageText = textContent.items
        .map((item) => ('str' in item ? item.str : ''))
        .join(' ')
        .replace(/\s+/g, ' ')
        .trim();
      if (pageText) {
        snippetParts.push(pageText);
      }
    }
    const combined = snippetParts.join(' | ').trim();
    if (combined) {
      meta.textSnippet = combined.slice(0, 600);
    }
  } catch {
    // PDF puramente escaneado em imagem pode não ter texto embutido
  }

  const hasAny = Object.values(meta).some(Boolean);
  return hasAny ? meta : null;
}

/**
 * Extrai a primeira imagem (capa) de um arquivo .cbz/.zip em Data URL
 * para uso automático quando a pasta não possui cover.jpg/cover.png.
 */
export async function extractCoverFromCbz(blob: Blob): Promise<string | null> {
  const { coverUrl } = await extractCoverAndMetadataFromCbz(blob, {
    extractCover: true,
    extractMetadata: false,
  });
  return coverUrl;
}

/**
 * Extrai metadados embutidos (ComicInfo.xml e caminhos internos) de um .cbz/.zip.
 */
export async function extractMetadataFromCbz(
  blob: Blob
): Promise<ComicFileMetadata | null> {
  const { metadata } = await extractCoverAndMetadataFromCbz(blob, {
    extractCover: false,
    extractMetadata: true,
  });
  return metadata;
}

/**
 * Extrai capa e metadados embutidos de um .cbz/.zip em uma única leitura.
 */
export async function extractCoverAndMetadataFromCbz(
  blob: Blob,
  options: { extractCover?: boolean; extractMetadata?: boolean } = {
    extractCover: true,
    extractMetadata: true,
  }
): Promise<{ coverUrl: string | null; metadata: ComicFileMetadata | null }> {
  try {
    const zip = await JSZip.loadAsync(blob);
    let coverUrl: string | null = null;
    let metadata: ComicFileMetadata | null = null;

    if (options.extractCover !== false) {
      const imageEntries = Object.values(zip.files)
        .filter((entry) => isValidComicImageEntry(entry.name, entry.dir))
        .sort((a, b) => naturalCollator.compare(a.name, b.name));

      if (imageEntries.length > 0) {
        const firstEntry = imageEntries[0];
        const base64 = await firstEntry.async('base64');
        const mime = getMimeFromFilename(firstEntry.name);
        coverUrl = `data:${mime};base64,${base64}`;
      }
    }

    if (options.extractMetadata !== false) {
      metadata = await extractMetadataFromZipInstance(zip);
    }

    return { coverUrl, metadata };
  } catch {
    return { coverUrl: null, metadata: null };
  }
}

/**
 * Extrai a primeira página de um PDF como capa em Data URL.
 */
export async function extractCoverFromPdf(blob: Blob): Promise<string | null> {
  const { coverUrl } = await extractCoverAndMetadataFromPdf(blob, {
    extractCover: true,
    extractMetadata: false,
  });
  return coverUrl;
}

/**
 * Extrai metadados do documento PDF e trecho textual das primeiras páginas.
 */
export async function extractMetadataFromPdf(
  blob: Blob
): Promise<ComicFileMetadata | null> {
  const { metadata } = await extractCoverAndMetadataFromPdf(blob, {
    extractCover: false,
    extractMetadata: true,
  });
  return metadata;
}

/**
 * Extrai capa e metadados de um PDF em uma única leitura.
 */
export async function extractCoverAndMetadataFromPdf(
  blob: Blob,
  options: { extractCover?: boolean; extractMetadata?: boolean } = {
    extractCover: true,
    extractMetadata: true,
  }
): Promise<{ coverUrl: string | null; metadata: ComicFileMetadata | null }> {
  let pdfDoc: pdfjsLib.PDFDocumentProxy | null = null;
  try {
    const arrayBuffer = await blob.arrayBuffer();
    pdfDoc = await pdfjsLib.getDocument({ data: new Uint8Array(arrayBuffer) }).promise;

    let coverUrl: string | null = null;
    let metadata: ComicFileMetadata | null = null;

    if (options.extractCover !== false) {
      const page = await pdfDoc.getPage(1);
      const viewport = page.getViewport({ scale: 0.8 });
      const canvas = document.createElement('canvas');
      canvas.width = viewport.width;
      canvas.height = viewport.height;
      const ctx = canvas.getContext('2d');
      if (ctx) {
        await page.render({ canvas, canvasContext: ctx, viewport }).promise;
        coverUrl = canvas.toDataURL('image/jpeg', 0.82);
      }
    }

    if (options.extractMetadata !== false) {
      metadata = await extractMetadataFromPdfDoc(pdfDoc);
    }

    return { coverUrl, metadata };
  } catch {
    return { coverUrl: null, metadata: null };
  } finally {
    if (pdfDoc) {
      await pdfDoc.destroy().catch(() => {});
    }
  }
}
