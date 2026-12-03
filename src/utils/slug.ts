/**
 * Normaliza o título de uma série em um slug consistente para cache global
 * na tabela `series_metadata` e sincronização multi-dispositivo.
 * Ex: "Batman: Detective Comics" -> "batman-detective-comics"
 */
export function normalizeSeriesSlug(rawTitle: string): string {
  const normalized = rawTitle
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/&/g, ' e ')
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .replace(/-{2,}/g, '-');

  return normalized || 'serie-desconhecida';
}

/**
 * Gera uma chave estável (`item_key`) para arquivos locais (CBZ/ZIP/PDF)
 * baseada no slug da série + nome normalizado do arquivo, permitindo sincronizar
 * progresso mesmo em bibliotecas locais.
 */
export function buildLocalItemKey(seriesSlug: string, fileName: string): string {
  const cleanFile = fileName
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9.]+/g, '-')
    .replace(/^-+|-+$/g, '');

  return `local:${seriesSlug}:${cleanFile}`;
}

/**
 * Extrai automaticamente o `folderId` de qualquer URL compartilhada do Google Drive
 * (ex: /drive/folders/ID, /drive/u/0/folders/ID, ?id=ID) ou aceita o ID puro.
 */
export function extractGoogleDriveFolderId(input: string): string | null {
  const trimmed = input.trim();
  if (!trimmed) return null;

  // Padrão 1: .../folders/<ID>
  const foldersMatch = trimmed.match(/\/folders\/([a-zA-Z0-9_-]{10,})/);
  if (foldersMatch?.[1]) {
    return foldersMatch[1];
  }

  // Padrão 2: ...?id=<ID> ou &id=<ID>
  const queryIdMatch = trimmed.match(/[?&]id=([a-zA-Z0-9_-]{10,})/);
  if (queryIdMatch?.[1]) {
    return queryIdMatch[1];
  }

  // Padrão 3: ID direto colado sem URL
  if (/^[a-zA-Z0-9_-]{15,}$/.test(trimmed)) {
    return trimmed;
  }

  return null;
}

/**
 * Deriva o nome de série/livro a partir de um arquivo solto (sem pasta própria).
 * - Para e-books: mantém o título limpo do livro para que cada livro tenha seu próprio card.
 * - Para HQs: remove numeração de edição/capítulo/volume para agrupar edições da mesma série
 *   (ex: "Batman #01.cbz" e "Batman #02.cbz" -> "Batman").
 */
export function deriveLooseItemGroupName(
  fileName: string,
  isEbook: boolean
): string {
  let base = fileName
    .replace(/\.(cbz|zip|pdf|epub|mobi|azw3?|fb2|txt)$/i, '')
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(/[_]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();

  if (isEbook) {
    return base || fileName;
  }

  // Remove anos/tags entre parênteses no final, ex: "(2024)" ou "(Digital)"
  base = base.replace(/\s*\([^)]*\)\s*$/g, '').trim();

  // Remove marcadores de edição/capítulo/volume no final para agrupar HQs da mesma série
  const stripped = base
    .replace(
      /(?:\s*[-–—:]\s*|\s+)(?:#|n[º°]?\.?\s*|ed(?:i[cç][aã]o)?\.?\s*|cap(?:[ií]tulo)?\.?\s*|ch(?:apter)?\.?\s*|vol(?:ume)?\.?\s*|v\.?\s*|parte\s*|pt\.?\s*)?\d+(?:\s*de\s*\d+)?$/i,
      ''
    )
    .replace(/[-–—:\s]+$/, '')
    .trim();

  return stripped.length >= 2 ? stripped : base || fileName;
}
