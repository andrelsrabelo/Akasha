import { offlineStorage } from '../services/offlineStorage';
import { normalizeSeriesSlug } from '../utils/slug';

export interface PublisherBrand {
  shortCode: string;
  accentColor: string;
  logoUrl?: string;
}

interface PublisherRule extends PublisherBrand {
  canonicalName: string;
  patterns: string[];
}

const PUBLISHER_RULES: PublisherRule[] = [
  {
    canonicalName: 'Marvel',
    patterns: [
      'marvel',
      'marvel comics',
      'marvel entertainment',
      'marvel worldwide',
      'marvel studios',
      'marvel knights',
      'marvel max',
      'ultimate marvel',
    ],
    shortCode: 'MARVEL',
    accentColor: '#ED1D24',
    logoUrl: '/logos/publishers/marvel.webp',
  },
  {
    canonicalName: 'DC Black Label',
    patterns: ['dc black label', 'black label'],
    shortCode: 'DC BL',
    accentColor: '#18181B',
    logoUrl: '/logos/publishers/dc-black-label.svg',
  },
  {
    canonicalName: 'DC Comics',
    patterns: ['dc comics', 'dc', 'detective comics', 'dc entertainment'],
    shortCode: 'DC',
    accentColor: '#0476F2',
    logoUrl: '/logos/publishers/dc-comics.svg',
  },
  {
    canonicalName: 'Image Comics',
    patterns: ['image comics', 'image'],
    shortCode: 'IMG',
    accentColor: '#4B5563',
    logoUrl: '/logos/publishers/image-comics.svg',
  },
  {
    canonicalName: 'Dark Horse',
    patterns: ['dark horse', 'dark horse comics'],
    shortCode: 'DH',
    accentColor: '#10B981',
    logoUrl: '/logos/publishers/dark-horse.svg',
  },
  {
    canonicalName: 'IDW Publishing',
    patterns: ['idw', 'idw publishing', 'idw comics'],
    shortCode: 'IDW',
    accentColor: '#F87171',
    logoUrl: '/logos/publishers/idw-publishing.webp',
  },
  {
    canonicalName: 'Shonen Jump',
    patterns: ['shonen jump', 'weekly shonen jump', 'jump', 'shueisha'],
    shortCode: 'SJ',
    accentColor: '#F59E0B',
    logoUrl: '/logos/publishers/shonen-jump.webp',
  },
  {
    canonicalName: 'Archie Comics',
    patterns: ['archie', 'archie comics'],
    shortCode: 'ARCHIE',
    accentColor: '#FACC15',
    logoUrl: '/logos/publishers/archie-comics.webp',
  },
  {
    canonicalName: 'BOOM! Studios',
    patterns: ['boom', 'boom!', 'boom studios', 'boom! studios'],
    shortCode: 'BOOM!',
    accentColor: '#EC4899',
    logoUrl: '/logos/publishers/boom-studios.svg',
  },
  {
    canonicalName: 'Dynamite Entertainment',
    patterns: ['dynamite', 'dynamite entertainment'],
    shortCode: 'DYN',
    accentColor: '#EF4444',
    logoUrl: '/logos/publishers/dynamite-entertainment.svg',
  },
  {
    canonicalName: 'Pipoca & Nanquim',
    patterns: ['pipoca & nanquim', 'pipoca e nanquim', 'pipoca nanquim'],
    shortCode: 'P&N',
    accentColor: '#38BDF8',
    logoUrl: '/logos/publishers/pipoca-e-nanquim.svg',
  },
];

const GENERIC_FOLDER_NAMES = new Set([
  '',
  'biblioteca local',
  'minha biblioteca',
  'pasta local',
  'quadrinhos locais',
  'quadrinhos',
  'hqs',
  'hq',
  'comics',
  'mangas',
  'manga',
  'downloads',
  'download',
  'documentos',
  'documents',
  'alexandria',
  'desconhecida',
  'desconhecido',
  'editora desconhecida',
  'independente',
  'independent',
  'indie',
  'editora independente',
  'auto publicado',
  'autopublicado',
  'self published',
  'nao identificada',
  'nao identificado',
  'outros',
  'outra',
  'outras',
  'varios',
  'diversos',
  'n/a',
  'sem editora',
]);

function normalizeName(input: string): string {
  return input
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[_-]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

export function isGenericPublisherName(name?: string | null): boolean {
  if (!name) return true;
  return GENERIC_FOLDER_NAMES.has(normalizeName(name));
}

export function normalizeCanonicalPublisherName(name: string): string {
  const rule = matchBuiltinRule(name);
  return rule ? rule.canonicalName : name.trim();
}

function matchBuiltinRule(input?: string | null): PublisherRule | null {
  if (!input) return null;
  const normalized = normalizeName(input);
  if (!normalized) return null;

  // 1. Match exato
  for (const rule of PUBLISHER_RULES) {
    if (rule.patterns.includes(normalized)) {
      return rule;
    }
  }

  // 2. Match parcial (evita falso positivo com strings muito curtas)
  for (const rule of PUBLISHER_RULES) {
    if (
      rule.patterns.some((p) =>
        p.length <= 2
          ? new RegExp(`(^|\\s)${p}(\\s|$)`).test(normalized)
          : normalized.includes(p)
      )
    ) {
      return rule;
    }
  }

  return null;
}

function buildFallbackShortCode(publisherName: string): string {
  const words = publisherName
    .replace(/[^a-zA-Z0-9À-ÿ\s&!]/g, ' ')
    .split(/\s+/)
    .filter(Boolean);

  if (words.length === 1) {
    return words[0].slice(0, 4).toUpperCase();
  }

  const initials = words
    .map((w) => w[0])
    .join('')
    .slice(0, 3)
    .toUpperCase();

  return initials || 'HQ';
}

function sanitizeHexColor(color?: string | null): string | undefined {
  if (!color) return undefined;
  const trimmed = color.trim();
  return /^#[0-9a-fA-F]{6}$/.test(trimmed) ? trimmed : undefined;
}

function sanitizeDomain(domain?: string | null): string | undefined {
  if (!domain) return undefined;
  const cleaned = domain
    .trim()
    .replace(/^https?:\/\//i, '')
    .replace(/^www\./i, '')
    .split('/')[0]
    .toLowerCase();
  return /^[a-z0-9.-]+\.[a-z]{2,}$/.test(cleaned) ? cleaned : undefined;
}

/**
 * Resolve sincronamente o logo SVG embutido, sigla e cor de destaque
 * a partir do nome da editora (e opcionais retornados pela IA).
 */
export function resolvePublisherBrand(
  publisherName: string,
  hints?: {
    imprintBadge?: string;
    logoUrl?: string;
    shortCode?: string;
    accentColor?: string;
  }
): PublisherBrand {
  const rule =
    matchBuiltinRule(publisherName) ?? matchBuiltinRule(hints?.imprintBadge);

  if (rule) {
    return {
      shortCode: rule.shortCode,
      accentColor: rule.accentColor,
      logoUrl: rule.logoUrl,
    };
  }

  return {
    shortCode: hints?.shortCode?.trim().slice(0, 6).toUpperCase() || buildFallbackShortCode(publisherName),
    accentColor: sanitizeHexColor(hints?.accentColor) || '#38BDF8',
    logoUrl: hints?.logoUrl || undefined,
  };
}

// Evita requisições duplicadas simultâneas para a mesma editora
const inflightLogoLookups = new Map<string, Promise<string | undefined>>();

interface WikimediaQueryResponse {
  query?: {
    pages?: Record<
      string,
      {
        title?: string;
        imageinfo?: Array<{
          url?: string;
          thumburl?: string;
          mime?: string;
        }>;
      }
    >;
  };
}

/**
 * Busca automaticamente o logo oficial da editora no Wikimedia Commons (API pública com CORS).
 */
async function searchWikimediaPublisherLogo(
  publisherName: string
): Promise<string | undefined> {
  try {
    const query = `${publisherName} logo`;
    const params = new URLSearchParams({
      action: 'query',
      generator: 'search',
      gsrnamespace: '6',
      gsrsearch: query,
      gsrlimit: '6',
      prop: 'imageinfo',
      iiprop: 'url|mime',
      iiurlwidth: '240',
      format: 'json',
      origin: '*',
    });

    const res = await fetch(
      `https://commons.wikimedia.org/w/api.php?${params.toString()}`
    );
    if (!res.ok) return undefined;

    const json = (await res.json()) as WikimediaQueryResponse;
    const pages = Object.values(json.query?.pages ?? {});
    if (pages.length === 0) return undefined;

    const normalizedPub = normalizeName(publisherName);
    const pubTokens = normalizedPub.split(' ').filter((t) => t.length >= 2);

    const scored = pages
      .map((page) => {
        const title = normalizeName(page.title ?? '');
        const info = page.imageinfo?.[0];
        const url = info?.thumburl || info?.url;
        const mime = (info?.mime ?? '').toLowerCase();
        if (!url) return null;
        if (
          !mime.includes('svg') &&
          !mime.includes('png') &&
          !mime.includes('webp') &&
          !mime.includes('jpeg')
        ) {
          return null;
        }

        let score = 0;
        if (title.includes('logo')) score += 5;
        if (mime.includes('svg') || title.endsWith('.svg')) score += 4;
        else if (mime.includes('png')) score += 3;

        for (const token of pubTokens) {
          if (title.includes(token)) score += 3;
        }

        // Penaliza imagens que não contenham nenhum token do nome da editora
        const matchedTokens = pubTokens.filter((t) => title.includes(t)).length;
        if (pubTokens.length > 0 && matchedTokens === 0) {
          return null;
        }

        return { url, score };
      })
      .filter((item): item is { url: string; score: number } => item !== null)
      .sort((a, b) => b.score - a.score);

    return scored[0]?.url;
  } catch {
    return undefined;
  }
}

/**
 * Resolve o logo da editora de forma assíncrona e automática:
 * 1. Usa SVG embutido local quando existir (instantâneo e offline).
 * 2. Usa cache local (IndexedDB) quando já buscado anteriormente.
 * 3. Busca automaticamente no Wikimedia Commons pelo nome da editora identificado pela IA.
 * 4. Fallback para o favicon de alta resolução do domínio oficial retornado pela IA.
 */
export async function resolvePublisherLogoAsync(params: {
  publisherName: string;
  imprintBadge?: string;
  publisherDomain?: string;
  existingLogoUrl?: string;
  shortCode?: string;
  accentColor?: string;
}): Promise<PublisherBrand> {
  const {
    publisherName,
    imprintBadge,
    publisherDomain,
    existingLogoUrl,
    shortCode,
    accentColor,
  } = params;

  const baseBrand = resolvePublisherBrand(publisherName, {
    imprintBadge,
    logoUrl: existingLogoUrl,
    shortCode,
    accentColor,
  });

  // Se já tem logo embutido (/logos/publishers/...) ou logo pré-resolvido
  if (baseBrand.logoUrl) {
    return baseBrand;
  }

  if (isGenericPublisherName(publisherName)) {
    return baseBrand;
  }

  const pubSlug = normalizeSeriesSlug(publisherName);
  const cachedLogo = await offlineStorage.getPublisherLogoCache(pubSlug);
  if (cachedLogo) {
    return {
      ...baseBrand,
      logoUrl: cachedLogo,
    };
  }

  let lookup = inflightLogoLookups.get(pubSlug);
  if (!lookup) {
    lookup = (async () => {
      const wikimediaLogo = await searchWikimediaPublisherLogo(publisherName);
      if (wikimediaLogo) {
        await offlineStorage.savePublisherLogoCache(pubSlug, wikimediaLogo);
        return wikimediaLogo;
      }

      const cleanDomain = sanitizeDomain(publisherDomain);
      if (cleanDomain) {
        const faviconUrl = `https://www.google.com/s2/favicons?domain=${encodeURIComponent(cleanDomain)}&sz=128`;
        await offlineStorage.savePublisherLogoCache(pubSlug, faviconUrl);
        return faviconUrl;
      }

      return undefined;
    })().finally(() => {
      inflightLogoLookups.delete(pubSlug);
    });

    inflightLogoLookups.set(pubSlug, lookup);
  }

  const resolvedUrl = await lookup;
  return {
    ...baseBrand,
    logoUrl: resolvedUrl,
  };
}
