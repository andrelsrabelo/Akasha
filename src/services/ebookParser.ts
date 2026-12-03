import JSZip from 'jszip';
import { initKf8File, initMobiFile } from '@lingo-reader/mobi-parser';
import type { ComicFileMetadata, MediaFileType } from '../types/comic';

export interface EbookChapter {
  id: string;
  title: string;
  paragraphs: string[];
}

export interface ParsedEbook {
  title: string;
  author?: string;
  publisher?: string;
  description?: string;
  subjects?: string[];
  coverUrl?: string;
  format: MediaFileType;
  chapters: EbookChapter[];
}

export function isEbookFileType(fileType: MediaFileType): boolean {
  return (
    fileType === 'epub' ||
    fileType === 'mobi' ||
    fileType === 'azw' ||
    fileType === 'azw3' ||
    fileType === 'fb2' ||
    fileType === 'txt'
  );
}

function uint8ToBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

function detectImageMime(bytes: Uint8Array): string | null {
  if (bytes.length < 12) return null;
  // JPEG
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) {
    return 'image/jpeg';
  }
  // PNG
  if (
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47
  ) {
    return 'image/png';
  }
  // GIF
  if (bytes[0] === 0x47 && bytes[1] === 0x49 && bytes[2] === 0x46) {
    return 'image/gif';
  }
  // WEBP
  if (
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  ) {
    return 'image/webp';
  }
  return null;
}

function safeDecodeUri(value: string): string {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

function findZipFile(zip: JSZip, targetPath: string): JSZip.JSZipObject | null {
  const clean = targetPath.replace(/^\/+/, '');
  const direct = zip.file(clean);
  if (direct) return direct;

  const lower = clean.toLowerCase();
  const matchedKey = Object.keys(zip.files).find(
    (k) => k.replace(/^\/+/, '').toLowerCase() === lower
  );
  return matchedKey ? zip.file(matchedKey) : null;
}

function resolveRelativePath(baseFile: string, relative: string): string {
  const cleanRel = safeDecodeUri(relative.split('#')[0].split('?')[0]);
  if (cleanRel.startsWith('/')) {
    return cleanRel.replace(/^\/+/, '');
  }
  const baseParts = baseFile.split('/');
  baseParts.pop();
  const relParts = cleanRel.split('/');
  for (const part of relParts) {
    if (!part || part === '.') continue;
    if (part === '..') baseParts.pop();
    else baseParts.push(part);
  }
  return baseParts.join('/');
}

function extractParagraphsFromHtml(html: string): {
  heading?: string;
  paragraphs: string[];
} {
  const parser = new DOMParser();
  const doc = parser.parseFromString(html, 'text/html');

  // Remove elementos não textuais
  doc
    .querySelectorAll('script, style, noscript, svg, nav, head')
    .forEach((el) => el.remove());

  const headingEl = doc.querySelector('h1, h2, h3, title');
  const heading = headingEl?.textContent?.replace(/\s+/g, ' ').trim();

  const blocks: string[] = [];
  const blockNodes = doc.querySelectorAll(
    'h1, h2, h3, h4, p, li, blockquote, pre, div'
  );

  if (blockNodes.length > 0) {
    for (const node of Array.from(blockNodes)) {
      // Evita duplicar texto de divs containers que possuem filhos de bloco
      if (
        node.tagName === 'DIV' &&
        node.querySelector('p, div, h1, h2, h3, h4, blockquote, li')
      ) {
        continue;
      }
      const text = (node.textContent ?? '').replace(/\s+/g, ' ').trim();
      if (text.length > 0) {
        blocks.push(text);
      }
    }
  }

  if (blocks.length === 0) {
    const rawText = (doc.body?.textContent ?? '')
      .replace(/\r\n/g, '\n')
      .split(/\n{2,}/)
      .map((p) => p.replace(/\s+/g, ' ').trim())
      .filter(Boolean);
    blocks.push(...rawText);
  }

  return { heading: heading || undefined, paragraphs: blocks };
}

function splitLongParagraphsIntoChapters(
  paragraphs: string[],
  fallbackPrefix = 'Parte'
): EbookChapter[] {
  const chapters: EbookChapter[] = [];
  let current: string[] = [];
  let charCount = 0;
  const TARGET_CHARS = 5500;

  for (const p of paragraphs) {
    current.push(p);
    charCount += p.length;
    if (charCount >= TARGET_CHARS) {
      chapters.push({
        id: `part-${chapters.length + 1}`,
        title: `${fallbackPrefix} ${chapters.length + 1}`,
        paragraphs: current,
      });
      current = [];
      charCount = 0;
    }
  }

  if (current.length > 0) {
    chapters.push({
      id: `part-${chapters.length + 1}`,
      title: `${fallbackPrefix} ${chapters.length + 1}`,
      paragraphs: current,
    });
  }

  return chapters;
}

/**
 * Parser nativo para EPUB (.epub) usando JSZip
 */
async function parseEpub(blob: Blob, fallbackTitle: string): Promise<ParsedEbook> {
  const zip = await JSZip.loadAsync(blob);
  const parser = new DOMParser();

  let opfPath = '';
  const containerFile = zip.file('META-INF/container.xml');
  if (containerFile) {
    const containerXml = await containerFile.async('text');
    const containerDoc = parser.parseFromString(containerXml, 'application/xml');
    const rootfile = containerDoc.querySelector('rootfile');
    opfPath = rootfile?.getAttribute('full-path') ?? '';
  }

  if (!opfPath) {
    const opfEntry = Object.keys(zip.files).find((name) =>
      name.toLowerCase().endsWith('.opf')
    );
    opfPath = opfEntry ?? '';
  }

  let title = fallbackTitle;
  let author: string | undefined;
  let publisher: string | undefined;
  let description: string | undefined;
  let subjects: string[] = [];
  let coverUrl: string | undefined;
  const chapters: EbookChapter[] = [];

  if (opfPath && zip.file(opfPath)) {
    const opfXml = await zip.file(opfPath)!.async('text');
    const opfDoc = parser.parseFromString(opfXml, 'application/xml');

    const getMetaText = (tag: string) =>
      opfDoc
        .getElementsByTagNameNS('*', tag)[0]
        ?.textContent?.replace(/\s+/g, ' ')
        .trim() || undefined;

    title = getMetaText('title') || fallbackTitle;
    author = getMetaText('creator');
    publisher = getMetaText('publisher');
    description = getMetaText('description');
    subjects = Array.from(opfDoc.getElementsByTagNameNS('*', 'subject'))
      .map((el) => el.textContent?.replace(/\s+/g, ' ').trim() ?? '')
      .filter(Boolean)
      .slice(0, 5);

    const manifestMap = new Map<
      string,
      { href: string; mediaType: string; properties: string }
    >();
    const manifestItems = Array.from(opfDoc.getElementsByTagNameNS('*', 'item'));
    let coverId: string | null = null;

    const metaNodes = Array.from(opfDoc.getElementsByTagNameNS('*', 'meta'));
    for (const meta of metaNodes) {
      if (meta.getAttribute('name') === 'cover') {
        coverId = meta.getAttribute('content');
        break;
      }
    }

    for (const item of manifestItems) {
      const id = item.getAttribute('id') ?? '';
      const href = item.getAttribute('href') ?? '';
      const mediaType = item.getAttribute('media-type') ?? '';
      const properties = item.getAttribute('properties') ?? '';
      if (id && href) {
        manifestMap.set(id, { href, mediaType, properties });
        if (properties.includes('cover-image')) {
          coverId = id;
        }
      }
    }

    // Extrai capa (prioridade: manifest cover -> cover/capa.* -> primeira imagem do EPUB)
    const coverEntry = coverId ? manifestMap.get(coverId) : undefined;
    const allImagePaths = Object.keys(zip.files)
      .filter((f) => !f.includes('__MACOSX') && /\.(jpe?g|png|webp)$/i.test(f))
      .sort();

    const coverPath =
      (coverEntry
        ? resolveRelativePath(opfPath, coverEntry.href)
        : undefined) ||
      allImagePaths.find((f) => /(cover|capa|front|frente)/i.test(f)) ||
      allImagePaths[0];

    const coverZipFile = coverPath ? findZipFile(zip, coverPath) : null;
    if (coverZipFile) {
      const imgBytes = await coverZipFile.async('uint8array');
      const mime =
        coverEntry?.mediaType || detectImageMime(imgBytes) || 'image/jpeg';
      coverUrl = `data:${mime};base64,${uint8ToBase64(imgBytes)}`;
    }

    // Lê capítulos na ordem do spine
    const spineItems = Array.from(opfDoc.getElementsByTagNameNS('*', 'itemref'));
    for (let idx = 0; idx < spineItems.length; idx++) {
      const idref = spineItems[idx].getAttribute('idref');
      if (!idref) continue;
      const item = manifestMap.get(idref);
      if (!item) continue;
      const fullPath = resolveRelativePath(opfPath, item.href);
      const file = findZipFile(zip, fullPath);
      if (!file) continue;

      const html = await file.async('text');
      const { heading, paragraphs } = extractParagraphsFromHtml(html);
      if (paragraphs.length === 0) continue;

      chapters.push({
        id: `ch-${chapters.length + 1}`,
        title: heading || `Capítulo ${chapters.length + 1}`,
        paragraphs,
      });
    }
  }

  // Fallback se o spine não tinha capítulos legíveis
  if (chapters.length === 0) {
    const htmlFiles = Object.keys(zip.files)
      .filter((n) => /\.(x?html?|htm)$/i.test(n) && !n.includes('__MACOSX'))
      .sort();

    for (const filePath of htmlFiles) {
      const html = await zip.file(filePath)!.async('text');
      const { heading, paragraphs } = extractParagraphsFromHtml(html);
      if (paragraphs.length === 0) continue;
      chapters.push({
        id: `ch-${chapters.length + 1}`,
        title: heading || `Capítulo ${chapters.length + 1}`,
        paragraphs,
      });
    }
  }

  return {
    title,
    author,
    publisher,
    description,
    subjects,
    coverUrl,
    format: 'epub',
    chapters,
  };
}

async function blobUrlToDataUrl(url: string): Promise<string | undefined> {
  if (!url) return undefined;
  if (url.startsWith('data:')) return url;
  try {
    const res = await fetch(url);
    if (!res.ok) return undefined;
    const blob = await res.blob();
    return await new Promise<string>((resolve, reject) => {
      const reader = new FileReader();
      reader.onloadend = () => resolve(reader.result as string);
      reader.onerror = () => reject(reader.error);
      reader.readAsDataURL(blob);
    });
  } catch {
    return undefined;
  }
}

/**
 * Parser oficial para MOBI / AZW / AZW3 (KF8) via `@lingo-reader/mobi-parser`.
 * Suporta MOBI6, KF8/AZW3, Combo MOBI+KF8, PalmDOC, HUFF/CDIC e metadados EXTH.
 */
async function parseMobiOrAzw(
  blob: Blob,
  format: MediaFileType,
  fallbackTitle: string
): Promise<ParsedEbook> {
  const bytes = new Uint8Array(await blob.arrayBuffer());

  const tryOpen = async (
    mode: 'kf8' | 'mobi'
  ): Promise<ParsedEbook | null> => {
    const parser =
      mode === 'kf8'
        ? await initKf8File(bytes)
        : await initMobiFile(bytes);

    try {
      const meta = parser.getMetadata();
      const rawCover = parser.getCoverImage();
      const coverUrl = rawCover ? await blobUrlToDataUrl(rawCover) : undefined;
      const spine = parser.getSpine();
      const toc = parser.getToc();

      // Mapeia títulos do TOC pelo id resolvido quando possível
      const tocTitleByChapterId = new Map<string, string>();
      const walkToc = (items: typeof toc) => {
        for (const item of items) {
          if (item.href && item.label) {
            const resolved = parser.resolveHref(item.href);
            if (resolved?.id && !tocTitleByChapterId.has(resolved.id)) {
              tocTitleByChapterId.set(resolved.id, item.label.trim());
            }
          }
          if (item.children && item.children.length > 0) {
            walkToc(item.children);
          }
        }
      };
      walkToc(toc);

      const chapters: EbookChapter[] = [];
      for (const spineItem of spine) {
        const loaded = parser.loadChapter(spineItem.id);
        if (!loaded?.html) continue;
        const { heading, paragraphs } = extractParagraphsFromHtml(loaded.html);
        if (paragraphs.length === 0) continue;

        const chapterTitle =
          tocTitleByChapterId.get(spineItem.id) ||
          heading ||
          `Capítulo ${chapters.length + 1}`;

        chapters.push({
          id: `ch-${chapters.length + 1}`,
          title: chapterTitle,
          paragraphs,
        });
      }

      if (chapters.length === 0) return null;

      return {
        title: meta.title?.trim() || fallbackTitle,
        author: meta.author?.filter(Boolean).join(', ') || undefined,
        publisher: meta.publisher?.trim() || undefined,
        description: meta.description
          ? meta.description.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim()
          : undefined,
        subjects: meta.subject?.filter(Boolean) ?? [],
        coverUrl,
        format,
        chapters,
      };
    } finally {
      parser.destroy();
    }
  };

  const order: Array<'kf8' | 'mobi'> =
    format === 'azw3' ? ['kf8', 'mobi'] : ['mobi', 'kf8'];

  let lastError: unknown = null;
  for (const mode of order) {
    try {
      const result = await tryOpen(mode);
      if (result && result.chapters.length > 0) {
        return result;
      }
    } catch (err) {
      lastError = err;
    }
  }

  throw new Error(
    lastError instanceof Error
      ? `Não foi possível abrir o arquivo .${format}: ${lastError.message}`
      : `Não foi possível decodificar o arquivo .${format} (verifique se possui proteção DRM).`
  );
}

/**
 * Parser nativo para FictionBook (.fb2)
 */
async function parseFb2(blob: Blob, fallbackTitle: string): Promise<ParsedEbook> {
  const xmlText = await blob.text();
  const parser = new DOMParser();
  const doc = parser.parseFromString(xmlText, 'application/xml');

  const title =
    doc.querySelector('book-title')?.textContent?.trim() || fallbackTitle;
  const firstName = doc.querySelector('author first-name')?.textContent?.trim() ?? '';
  const lastName = doc.querySelector('author last-name')?.textContent?.trim() ?? '';
  const author = [firstName, lastName].filter(Boolean).join(' ') || undefined;
  const publisher =
    doc.querySelector('publish-info publisher')?.textContent?.trim() || undefined;
  const description =
    doc.querySelector('annotation')?.textContent?.replace(/\s+/g, ' ').trim() ||
    undefined;

  let coverUrl: string | undefined;
  const binaryNode = doc.querySelector('binary');
  if (binaryNode?.textContent) {
    const mime = binaryNode.getAttribute('content-type') || 'image/jpeg';
    const b64 = binaryNode.textContent.replace(/\s+/g, '');
    coverUrl = `data:${mime};base64,${b64}`;
  }

  const chapters: EbookChapter[] = [];
  const sectionNodes = Array.from(doc.querySelectorAll('body > section'));
  for (const sec of sectionNodes) {
    const secTitle =
      sec.querySelector(':scope > title')?.textContent?.replace(/\s+/g, ' ').trim() ||
      `Capítulo ${chapters.length + 1}`;
    const paragraphs = Array.from(sec.querySelectorAll('p'))
      .map((p) => (p.textContent ?? '').replace(/\s+/g, ' ').trim())
      .filter(Boolean);
    if (paragraphs.length > 0) {
      chapters.push({
        id: `ch-${chapters.length + 1}`,
        title: secTitle,
        paragraphs,
      });
    }
  }

  return {
    title,
    author,
    publisher,
    description,
    coverUrl,
    format: 'fb2',
    chapters,
  };
}

/**
 * Parser para texto simples (.txt)
 */
async function parseTxt(blob: Blob, fallbackTitle: string): Promise<ParsedEbook> {
  const text = await blob.text();
  const paragraphs = text
    .replace(/\r\n/g, '\n')
    .split(/\n{2,}/)
    .map((p) => p.replace(/\s+/g, ' ').trim())
    .filter(Boolean);

  return {
    title: fallbackTitle,
    format: 'txt',
    chapters: splitLongParagraphsIntoChapters(paragraphs, 'Seção'),
  };
}

export async function parseEbookBlob(
  blob: Blob,
  fileType: MediaFileType,
  fallbackTitle: string
): Promise<ParsedEbook> {
  // Detecção automática por assinatura binária (magic bytes) caso a extensão não corresponda ao conteúdo real
  const headBytes = new Uint8Array(await blob.slice(0, 128).arrayBuffer());
  const headText = new TextDecoder('ascii', { fatal: false }).decode(headBytes);

  // ZIP / EPUB real (PK\x03\x04) mesmo que renomeado como .mobi/.azw3
  if (
    headBytes.length >= 4 &&
    headBytes[0] === 0x50 &&
    headBytes[1] === 0x4b &&
    headBytes[2] === 0x03 &&
    headBytes[3] === 0x04
  ) {
    return parseEpub(blob, fallbackTitle);
  }

  // PDF real renomeado como e-book
  if (headText.startsWith('%PDF-')) {
    throw new Error(
      'Este arquivo é na verdade um PDF renomeado. Renomeie a extensão para .pdf no Drive para abrir no leitor de PDF.'
    );
  }

  // FictionBook XML
  if (headText.includes('<FictionBook')) {
    return parseFb2(blob, fallbackTitle);
  }

  // HTML salvo com extensão de e-book (ou página de erro do Drive em cache)
  if (/^\s*<!doctype\s+html|^\s*<html/i.test(headText)) {
    throw new Error(
      'O arquivo em cache contém HTML inválido (possível erro anterior de download do Drive). Clique em "Rebaixar do Drive" abaixo.'
    );
  }

  switch (fileType) {
    case 'epub':
      return parseEpub(blob, fallbackTitle);
    case 'mobi':
    case 'azw':
    case 'azw3': {
      const palmMagic =
        headBytes.length >= 68
          ? String.fromCharCode(...headBytes.subarray(60, 68))
          : '';
      if (palmMagic !== 'BOOKMOBI' && palmMagic !== 'TEXtREAd') {
        const hex = Array.from(headBytes.slice(0, 8))
          .map((b) => b.toString(16).padStart(2, '0'))
          .join(' ');
        throw new Error(
          `Arquivo .${fileType} sem cabeçalho MOBI válido (${blob.size} bytes, assinatura: ${hex || 'vazio'}). Tente "Rebaixar do Drive" ou verifique o arquivo original.`
        );
      }
      return parseMobiOrAzw(blob, fileType, fallbackTitle);
    }
    case 'fb2':
      return parseFb2(blob, fallbackTitle);
    case 'txt':
      return parseTxt(blob, fallbackTitle);
    default:
      throw new Error(`Formato de e-book não suportado: .${fileType}`);
  }
}

/**
 * Extrai capa e metadados básicos do e-book para catalogação automática
 */
export async function extractCoverAndMetadataFromEbook(
  blob: Blob,
  fileType: MediaFileType,
  fallbackTitle: string
): Promise<{ coverUrl: string | null; metadata: ComicFileMetadata | null }> {
  try {
    const parsed = await parseEbookBlob(blob, fileType, fallbackTitle);
    const metadata: ComicFileMetadata = {
      title: parsed.title,
      series: parsed.title,
      writer: parsed.author,
      publisher: parsed.publisher,
      genre: parsed.subjects?.join(', ') || undefined,
      summary: parsed.description,
    };
    return {
      coverUrl: parsed.coverUrl ?? null,
      metadata,
    };
  } catch {
    return { coverUrl: null, metadata: null };
  }
}
