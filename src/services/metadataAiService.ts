import { supabase } from '../lib/supabase';
import { offlineStorage } from './offlineStorage';
import { normalizeSeriesSlug } from '../utils/slug';
import {
  isGenericPublisherName,
  normalizeCanonicalPublisherName,
  resolvePublisherLogoAsync,
} from '../data/publisherLogos';
import type {
  AppModule,
  ComicFileMetadata,
  SeriesMetadata,
  SeriesStatus,
} from '../types/comic';

const GROQ_API_URL = 'https://api.groq.com/openai/v1/chat/completions';
const GROQ_MODELS_URL = 'https://api.groq.com/openai/v1/models';
const PREFERRED_GROQ_MODELS = [
  'openai/gpt-oss-120b',
  'meta-llama/llama-4-maverick-17b-128e-instruct',
  'meta-llama/llama-4-scout-17b-16e-instruct',
  'qwen/qwen3-32b',
  'llama-3.3-70b-versatile',
  'openai/gpt-oss-20b',
  'llama-3.1-8b-instant',
];
const NON_CHAT_MODEL_PATTERN =
  /(whisper|tts|playai|orpheus|guard|safeguard|embed|moderation|distil-whisper|allam)/i;

let cachedResolvedGroqModels: string[] | null = null;

async function resolveAvailableGroqModels(apiKey: string): Promise<string[]> {
  const envModel = (import.meta.env.VITE_GROQ_MODEL as string | undefined)?.trim();
  if (envModel) {
    return [envModel];
  }

  if (cachedResolvedGroqModels && cachedResolvedGroqModels.length > 0) {
    return cachedResolvedGroqModels;
  }

  try {
    const res = await fetch(GROQ_MODELS_URL, {
      headers: { Authorization: `Bearer ${apiKey}` },
    });
    if (res.ok) {
      const json = (await res.json()) as {
        data?: Array<{ id?: string; active?: boolean }>;
      };
      const available = (json.data ?? [])
        .filter((m) => m.id && m.active !== false && !NON_CHAT_MODEL_PATTERN.test(m.id))
        .map((m) => m.id as string);

      if (available.length > 0) {
        const prioritized = PREFERRED_GROQ_MODELS.filter((id) =>
          available.includes(id)
        );
        const remaining = available.filter((id) => !prioritized.includes(id));
        cachedResolvedGroqModels = [...prioritized, ...remaining];
        return cachedResolvedGroqModels;
      }
    }
  } catch (err) {
    console.warn('[metadataAiService] Não foi possível listar modelos Groq:', err);
  }

  return PREFERRED_GROQ_MODELS;
}

function parseJsonPayload(raw: string): GroqMetadataPayload {
  const trimmed = raw
    .trim()
    .replace(/^```(?:json)?\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();

  try {
    return JSON.parse(trimmed) as GroqMetadataPayload;
  } catch {
    const firstBrace = trimmed.indexOf('{');
    const lastBrace = trimmed.lastIndexOf('}');
    if (firstBrace !== -1 && lastBrace > firstBrace) {
      return JSON.parse(trimmed.slice(firstBrace, lastBrace + 1)) as GroqMetadataPayload;
    }
    throw new Error('Resposta da Groq não contém JSON válido.');
  }
}

const VALID_STATUSES: SeriesStatus[] = [
  'EM ANDAMENTO',
  'COMPLETO',
  'BLACK LABEL',
  'CLÁSSICO',
];

interface GroqMetadataPayload {
  clean_title?: string;
  publisher_name?: string;
  publisher_domain?: string;
  publisher_short_code?: string;
  publisher_accent_color?: string;
  authors?: string;
  synopsis?: string;
  release_period?: string;
  status?: string;
  genres?: string[];
  imprint_badge?: string;
  book_series?: string | null;
  book_series_order?: number | null;
  original_title?: string | null;
}

interface GroqEnrichInput {
  seriesName: string;
  folderPublisherHint?: string;
  sampleFileNames?: string[];
  fileMetadata?: ComicFileMetadata | null;
  module?: AppModule;
}

function isGenericFallbackSynopsis(synopsis?: string): boolean {
  const text = (synopsis ?? '').trim().toLowerCase();
  if (!text || text.length < 40) return true;
  return (
    text.startsWith('acompanhe os capítulos e arcos de ') ||
    text.startsWith('série publicada por ')
  );
}

function parseBookSeriesFromBadge(badge?: string): {
  series: string | null;
  order: number | null;
} {
  const raw = (badge ?? '').trim();
  if (!raw || /volume\s*[uú]nico/i.test(raw)) {
    return { series: null, order: null };
  }
  const match = raw.match(
    /^(?:s[eé]rie\s+|saga\s+|trilogia\s+)?(.+?)(?:\s*[·•-]\s*(?:livro|vol(?:ume)?\.?|parte|#)\s*(\d+))?$/i
  );
  if (!match) return { series: null, order: null };
  const name = match[1].trim();
  const order = match[2] ? parseInt(match[2], 10) : null;
  if (!name || name.length < 2) return { series: null, order: null };
  return {
    series: name,
    order: order && !Number.isNaN(order) ? order : null,
  };
}

function normalizeStatus(raw?: string): SeriesStatus {
  const upper = (raw ?? '').toUpperCase().trim();
  if (VALID_STATUSES.includes(upper as SeriesStatus)) {
    return upper as SeriesStatus;
  }
  if (upper.includes('CONCLU') || upper.includes('COMPLET')) return 'COMPLETO';
  if (upper.includes('BLACK')) return 'BLACK LABEL';
  if (upper.includes('CLÁSSIC') || upper.includes('CLASSIC')) return 'CLÁSSICO';
  return 'EM ANDAMENTO';
}

function buildFallbackMetadata(
  seriesSlug: string,
  seriesName: string,
  publisherHint: string,
  fileMetadata?: ComicFileMetadata | null
): SeriesMetadata {
  const cleanTitle = (fileMetadata?.series || fileMetadata?.title || seriesName)
    .replace(/[_-]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();

  const resolvedPublisher =
    fileMetadata?.publisher?.trim() ||
    fileMetadata?.imprint?.trim() ||
    publisherHint;

  const authors =
    [fileMetadata?.writer, fileMetadata?.penciller]
      .filter(Boolean)
      .join(' & ') || 'Equipe Criativa';

  return {
    series_slug: seriesSlug,
    publisher_name: resolvedPublisher,
    clean_title: cleanTitle || seriesName,
    authors,
    synopsis:
      fileMetadata?.summary?.trim() ||
      `Acompanhe os capítulos e arcos de ${cleanTitle || seriesName}, publicados sob o selo ${resolvedPublisher}.`,
    release_period: fileMetadata?.year || 'Série Regular',
    status: 'EM ANDAMENTO',
    genres: fileMetadata?.genre
      ? fileMetadata.genre
          .split(/[,;/]+/)
          .map((g) => g.trim())
          .filter(Boolean)
          .slice(0, 4)
      : ['Ação', 'Quadrinhos'],
    imprint_badge: (fileMetadata?.imprint || resolvedPublisher).toUpperCase(),
    updated_at: new Date().toISOString(),
  };
}

async function fetchFromSupabase(seriesSlug: string): Promise<SeriesMetadata | null> {
  if (!supabase) return null;

  const { data, error } = await supabase
    .from('series_metadata')
    .select('*')
    .eq('series_slug', seriesSlug)
    .maybeSingle();

  if (error || !data) return null;

  const parsedBadge = parseBookSeriesFromBadge(data.imprint_badge);

  return {
    series_slug: data.series_slug,
    publisher_name: data.publisher_name,
    clean_title: data.clean_title,
    authors: data.authors,
    synopsis: data.synopsis,
    release_period: data.release_period,
    status: normalizeStatus(data.status),
    genres: Array.isArray(data.genres) ? data.genres : [],
    imprint_badge: data.imprint_badge ?? data.publisher_name,
    book_series: parsedBadge.series,
    book_series_order: parsedBadge.order,
    updated_at: data.updated_at,
  };
}

async function saveToSupabase(metadata: SeriesMetadata): Promise<void> {
  if (!supabase) return;

  await supabase.from('series_metadata').upsert(
    {
      series_slug: metadata.series_slug,
      publisher_name: metadata.publisher_name,
      clean_title: metadata.clean_title,
      authors: metadata.authors,
      synopsis: metadata.synopsis,
      release_period: metadata.release_period,
      status: metadata.status,
      genres: metadata.genres,
      imprint_badge: metadata.imprint_badge,
      updated_at: new Date().toISOString(),
    },
    { onConflict: 'series_slug' }
  );
}

function formatFileMetadataForPrompt(meta?: ComicFileMetadata | null): string {
  if (!meta) return 'Nenhum metadado embutido extraído do arquivo.';

  const lines: string[] = [];
  if (meta.series) lines.push(`- ComicInfo/Series: "${meta.series}"`);
  if (meta.title) lines.push(`- Título embutido: "${meta.title}"`);
  if (meta.publisher) lines.push(`- Editora embutida (Publisher): "${meta.publisher}"`);
  if (meta.imprint) lines.push(`- Selo/Criador embutido (Imprint/Creator): "${meta.imprint}"`);
  if (meta.writer) lines.push(`- Roteirista/Autor embutido: "${meta.writer}"`);
  if (meta.penciller) lines.push(`- Desenhista embutido: "${meta.penciller}"`);
  if (meta.year) lines.push(`- Ano embutido: "${meta.year}"`);
  if (meta.genre) lines.push(`- Gênero embutido: "${meta.genre}"`);
  if (meta.keywords) lines.push(`- Palavras-chave: "${meta.keywords}"`);
  if (meta.summary) lines.push(`- Resumo embutido: "${meta.summary}"`);
  if (meta.internalPaths && meta.internalPaths.length > 0) {
    lines.push(`- Caminhos internos do arquivo: ${meta.internalPaths.join(', ')}`);
  }
  if (meta.textSnippet) {
    lines.push(`- Texto extraído das primeiras páginas (indicia/capa): "${meta.textSnippet}"`);
  }

  return lines.length > 0
    ? lines.join('\n')
    : 'Nenhum metadado embutido extraído do arquivo.';
}

async function generateWithGroq(
  input: GroqEnrichInput
): Promise<GroqMetadataPayload | null> {
  const edgeUrl = import.meta.env.VITE_GROQ_EDGE_FUNCTION_URL as string | undefined;
  const apiKey = import.meta.env.VITE_GROQ_API_KEY as string | undefined;

  if (edgeUrl) {
    const res = await fetch(edgeUrl, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        series_name: input.seriesName,
        publisher_name: input.folderPublisherHint ?? '',
        sample_file_names: input.sampleFileNames ?? [],
        file_metadata: input.fileMetadata ?? null,
      }),
    });
    if (!res.ok) {
      throw new Error(`Groq Edge Function error: ${res.status}`);
    }
    return (await res.json()) as GroqMetadataPayload;
  }

  if (!apiKey) {
    return null;
  }

  const isEbooks = input.module === 'ebooks';

  const ebookSystemPrompt = `Você é um editor-chefe literário e bibliotecário enciclopédico especialista em livros, literatura mundial, ficção científica, fantasia, não-ficção e clássicos.

Sua tarefa é identificar com precisão o LIVRO a partir do nome do arquivo (.epub, .mobi, .azw3, .azw, .fb2, .txt, .pdf) e dos metadados embutidos, mesmo que o arquivo esteja solto fora de pastas:
A) IDENTIFICAÇÃO BIBLIOGRÁFICA:
- Identifique o título oficial em Português do Brasil ("clean_title"), o autor ou autora ("authors"), o ano de publicação original ("release_period", ex: "1965" ou "2007"), a editora oficial no Brasil ou original ("publisher_name", ex: "Aleph", "Companhia das Letras", "Intrínseca", "Arqueiro", "Rocco", "HarperCollins", "DarkSide", "Suma", "Record", "Sextante", "Zahar", "Penguin").
- NUNCA use "Biblioteca Local", "Meus Livros", "Downloads", "Independente" ou "Desconhecida" se o livro tiver uma editora conhecida!
- Em "imprint_badge", informe a SÉRIE / SAGA / TRILOGIA a que o livro pertence e o número do volume (ex: "SÉRIE DUNA · LIVRO 1", "AS CRÔNICAS DE GELO E FOGO · LIVRO 1", "TRILOGIA FUNDAÇÃO · LIVRO 1"), ou "VOLUME ÚNICO" caso seja um livro avulso.
- GÊNERO OFICIAL DA EDITORA ("genres"):
  - Retorne EXATAMENTE 1 gênero principal (ou no máximo 2 se a editora classificar explicitamente com dois), seguindo estritamente a classificação oficial de livraria/editora (ex: "Romance", "Fantasia", "Ficção Científica", "Suspense", "Thriller Psicológico", "Terror", "Policial", "Distopia", "Ficção Histórica", "Biografia", "História", "Filosofia", "Psicologia", "Negócios", "Autoajuda", "Poesia", "Crônicas", "Contos").
  - Se houver gênero/assunto embutido nos metadados do arquivo (dc:subject / BISAC), traduza e normalize a classificação exata da editora para PT-BR.
  - PROIBIDO usar rótulos genéricos ou amplos demais como "Literatura", "Literatura Estrangeira", "Literatura Brasileira", "Ficção", "Não-ficção", "Livros", "Best-seller" ou "Clássico" no campo "genres" — sempre informe o gênero editorial específico designado pela editora (ex: para 1984 use ["Distopia"]; para Orgulho e Preconceito use ["Romance"]; para Duna use ["Ficção Científica"]; para O Iluminado use ["Terror"]).

B) SINOPSE EDITORIAL ("synopsis"):
- Escreva de 3 a 5 frases (60 a 110 palavras) em PT-BR envolvente, estilo orelha/quarta capa literária.
- Foque na premissa concreta, ambientação, conflito central e o que está em jogo neste livro específico, SEM spoilers do final e SEM clichês genéricos ("Uma obra imperdível...", "Acompanhe a jornada...").
- Se o livro for raro/obscuro e você não tiver certeza da trama, não invente personagens ou acontecimentos falsos.

Retorne EXCLUSIVAMENTE um objeto JSON válido em Português do Brasil (PT-BR), sem markdown, seguindo exatamente o schema:
{
  "clean_title": "Título oficial do livro em PT-BR",
  "original_title": "Título original do livro (ex: em inglês, se traduzido; ou igual ao clean_title)",
  "publisher_name": "Nome oficial da editora (ex: Aleph, Companhia das Letras, Intrínseca, Arqueiro, Rocco, DarkSide, HarperCollins, Suma, Record)",
  "publisher_domain": "Domínio oficial do site da editora (ex: editoraaleph.com.br, companhiadasletras.com.br, intrinseca.com.br, editoraarqueiro.com.br)",
  "publisher_short_code": "Sigla curta da editora em até 6 caracteres maiúsculos (ex: ALEPH, CIALET, INTRIN, ROCCO)",
  "publisher_accent_color": "Cor discreta da marca em hexadecimal #RRGGBB",
  "authors": "Nome completo do autor ou autora (ex: Frank Herbert)",
  "synopsis": "Sinopse editorial rica em PT-BR (3 a 5 frases), sem clichês e sem spoilers",
  "release_period": "Ano de publicação (ex: 1965)",
  "status": "COMPLETO" | "CLÁSSICO" | "EM ANDAMENTO",
  "genres": ["Gênero editorial específico da editora (1 ou no máximo 2)"],
  "book_series": "Nome oficial da série/saga/trilogia em PT-BR (ex: Duna, Fundação, Harry Potter, O Senhor dos Anéis) ou null se for volume único",
  "book_series_order": 1,
  "imprint_badge": "NOME DA SÉRIE · LIVRO X ou VOLUME ÚNICO"
}`;

  const comicsSystemPrompt = `Você é um editor-chefe e especialista enciclopédico em histórias em quadrinhos (HQs ocidentais, mangás, BD europeia e graphic novels), responsável por catalogar obras e redigir textos de quarta capa dignos de edições de luxo.

Sua tarefa tem duas frentes igualmente importantes:
A) IDENTIFICAÇÃO PRECISA DA OBRA E EDITORA OFICIAL:
1. Analise os nomes dos arquivos (.cbz, .zip, .pdf) buscando pistas de título, subtítulo, arco, ano, numeração e autores.
2. Analise os metadados embutidos (ComicInfo.xml, metadados PDF, caminhos internos e texto da capa/indicia).
3. Use o nome da pasta apenas como pista secundária (NUNCA use "Biblioteca Local", "Minha Biblioteca", "Downloads", "HQs" etc. como editora se puder identificar a editora real).
4. PROIBIDO classificar como "Independente", "Editora Independente", "Indie", "Desconhecida" ou "Outros" qualquer HQ/mangá publicado por uma editora real! Identifique sempre a EDITORA ORIGINAL DA OBRA (e não apenas a licenciadora brasileira como Panini, a menos que seja uma produção original dela). Reconheça títulos em português de personagens e franquias:
   - Marvel: Homem-Aranha, Vingadores, X-Men, Demolidor, Justiceiro, Cavaleiro da Lua, Quarteto Fantástico, Hulk, Thor, Capitão América, Wolverine, Motoqueiro Fantasma, Surfista Prateado, Homem de Ferro, Doutor Estranho, Pantera Negra, Deadpool, Venom, Guardiões da Galáxia, Guerra Civil, Guerras Secretas, etc. -> use "Marvel".
   - DC Comics / DC Black Label / Vertigo: Batman, Cavaleiro das Trevas, Superman, Mulher-Maravilha, Liga da Justiça, Lanterna Verde, Flash, Aquaman, Arqueiro Verde, Asa Noturna, Novos Titãs, Esquadrão Suicida, Watchmen, Sandman, Monstro do Pântano, Hellblazer, Preacher, etc. -> use "DC Comics", "DC Black Label" ou "Vertigo".
   - Image Comics: Invencível, Spawn, Saga, The Walking Dead / Os Mortos-Vivos, Kick-Ass, Chew, Descender, Radiant Black, etc. -> use "Image Comics".
   - Dark Horse: Hellboy, Sin City, B.P.D.P., Umbrella Academy, Black Hammer, etc. -> use "Dark Horse".
   - Também reconheça IDW Publishing, BOOM! Studios, Dynamite Entertainment, Valiant, Archie Comics, Shonen Jump (Shueisha), Kodansha, JBC, NewPOP, Pipoca & Nanquim, DarkSide, Devir, Mythos, etc.

B) REDAÇÃO EDITORIAL DA SINOPSE ("synopsis"):
- Escreva de 3 a 5 frases (aprox. 60 a 110 palavras) em Português do Brasil fluido, cinematográfico e envolvente — no nível de quarta capa de editoras como Panini, Pipoca & Nanquim ou Comix Zone.
- FOQUE NA PREMISSA REAL DESTA FASE, ARCO, MINISSÉRIE OU VOLUME ESPECÍFICO: se o título/arquivo indicar um arco ou fase (ex: "Batman: A Corte das Corujas", "Homem-Aranha: A Última Caçada de Kraven", "Absolute Batman", "Saga", "Berserk"), descreva a premissa e o conflito daquela fase/obra específica — NUNCA faça uma biografia genérica do personagem ou da franquia.
- Estrutura recomendada:
  1. Gancho situacional e ambientação concreta (quem, onde e o evento detonador).
  2. O conflito central, ameaça, mistério ou dilema que move a narrativa.
  3. O que está em jogo e a atmosfera/tom marcante da obra — SEM spoilers de reviravoltas ou do final.
- PROIBIDO usar clichês vazios ou texto genérico de catálogo, tais como: "Acompanhe as aventuras de...", "Acompanhe os capítulos...", "Publicado pela editora...", "Uma obra imperdível...", "Prepare-se para...", "Nesta emocionante jornada...", "Descubra os segredos..." ou elogios genéricos sem contar a história.
- Se houver um resumo embutido nos metadados do arquivo, use-o como base factual do arco exato e reescreva-o com qualidade editorial em PT-BR (sem tradução literal robótica).
- Se for uma obra independente ou rara cujos detalhes exatos da trama você não conhece com segurança, NÃO invente personagens, vilões ou acontecimentos falsos; construa uma sinopse fiel apenas às informações confirmadas pelo título, gênero e metadados do arquivo.

Retorne EXCLUSIVAMENTE um objeto JSON válido em Português do Brasil (PT-BR), sem markdown, seguindo exatamente o schema:
{
  "clean_title": "Título oficial limpo em português ou nome consagrado no Brasil (preservando subtítulo/arco quando relevante)",
  "publisher_name": "Nome oficial da editora ou selo principal (ex: DC Comics, DC Black Label, Marvel, Image Comics, Dark Horse, IDW Publishing, Shonen Jump, Archie Comics, BOOM! Studios, Dynamite Entertainment, Pipoca & Nanquim, Panini Comics, Vertigo, JBC, NewPOP, Kodansha, Valiant)",
  "publisher_domain": "Domínio oficial do site da editora para busca de logo (ex: dc.com, marvel.com, imagecomics.com, darkhorse.com, pipocaenanquim.com.br, panini.com.br, viz.com)",
  "publisher_short_code": "Sigla curta da editora em até 6 caracteres maiúsculos (ex: DC, MARVEL, IMG, P&N, PANINI)",
  "publisher_accent_color": "Cor oficial da marca da editora em hexadecimal #RRGGBB (ex: #0476F2, #ED1D24)",
  "authors": "Principais roteiristas e desenhistas desta fase/obra específica (ex: Scott Snyder & Greg Capullo)",
  "synopsis": "Sinopse editorial rica em PT-BR (3 a 5 frases), focada na premissa concreta desta fase/arco específico, sem clichês genéricos e sem spoilers",
  "release_period": "Período de publicação desta fase/série (ex: 2011 - 2016 ou 2024 - Presente)",
  "status": "EM ANDAMENTO" | "COMPLETO" | "BLACK LABEL" | "CLÁSSICO",
  "genres": ["Gênero 1", "Gênero 2", "Gênero 3"],
  "imprint_badge": "Selo ou destaque editorial curto em maiúsculas (ex: BLACK LABEL • CANON OFICIAL)"
}`;

  const systemPrompt = isEbooks ? ebookSystemPrompt : comicsSystemPrompt;

  const fileListText =
    input.sampleFileNames && input.sampleFileNames.length > 0
      ? input.sampleFileNames.map((f) => `"${f}"`).join(', ')
      : 'Não informado';

  const folderHintText =
    input.folderPublisherHint && !isGenericPublisherName(input.folderPublisherHint)
      ? `"${input.folderPublisherHint}" (apenas pista do nome da pasta — valide contra o arquivo)`
      : 'Pasta genérica/sem editora (identifique a editora pelos arquivos e pela obra)';

  const userPrompt = `Analise cuidadosamente os dados abaixo para identificar a obra/fase exata, a editora oficial e redigir uma sinopse editorial forte e específica em PT-BR:
- Nome da pasta da série: "${input.seriesName}"
- Nomes dos arquivos encontrados (observe subtítulos, arcos, anos e edições): ${fileListText}
- Pista da pasta pai: ${folderHintText}
- Metadados lidos de dentro do arquivo:
${formatFileMetadataForPrompt(input.fileMetadata)}`;

  const candidateModels = await resolveAvailableGroqModels(apiKey);
  let lastError: Error | null = null;

  for (const model of candidateModels.slice(0, 4)) {
    const requestPayload = {
      model,
      temperature: 0.35,
      response_format: { type: 'json_object' as const },
      messages: [
        { role: 'system', content: systemPrompt },
        { role: 'user', content: userPrompt },
      ],
    };

    let response = await fetch(GROQ_API_URL, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${apiKey}`,
      },
      body: JSON.stringify(requestPayload),
    });

    if (response.status === 400) {
      const firstErr = await response.text().catch(() => '');
      if (firstErr.toLowerCase().includes('response_format') || firstErr.toLowerCase().includes('json')) {
        response = await fetch(GROQ_API_URL, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${apiKey}`,
          },
          body: JSON.stringify({
            model,
            temperature: 0.35,
            messages: [
              { role: 'system', content: systemPrompt },
              { role: 'user', content: userPrompt },
            ],
          }),
        });
      } else {
        lastError = new Error(`Erro na Groq API (${response.status}, modelo ${model}): ${firstErr}`);
        continue;
      }
    }

    if (!response.ok) {
      const errText = await response.text().catch(() => '');
      lastError = new Error(`Erro na Groq API (${response.status}, modelo ${model}): ${errText}`);
      if (response.status === 404 || errText.includes('model_not_found') || errText.includes('decommissioned')) {
        cachedResolvedGroqModels = null;
        continue;
      }
      throw lastError;
    }

    const data = (await response.json()) as {
      choices?: Array<{ message?: { content?: string } }>;
    };
    const content = data.choices?.[0]?.message?.content;
    if (!content) {
      lastError = new Error(`Resposta vazia do modelo ${model}.`);
      continue;
    }

    return parseJsonPayload(content);
  }

  throw lastError ?? new Error('Nenhum modelo compatível disponível na Groq API.');
}

async function attachResolvedBrand(
  metadata: SeriesMetadata
): Promise<SeriesMetadata> {
  const canonicalPublisher = normalizeCanonicalPublisherName(
    metadata.publisher_name
  );
  const brand = await resolvePublisherLogoAsync({
    publisherName: canonicalPublisher,
    imprintBadge: metadata.imprint_badge,
    publisherDomain: metadata.publisher_domain,
    existingLogoUrl: metadata.publisher_logo_url,
    shortCode: metadata.publisher_short_code,
    accentColor: metadata.publisher_accent_color,
  });

  return {
    ...metadata,
    publisher_name: canonicalPublisher,
    publisher_logo_url: brand.logoUrl,
    publisher_short_code: brand.shortCode,
    publisher_accent_color: brand.accentColor,
  };
}

const TITLE_STOPWORDS = new Set([
  'o',
  'a',
  'os',
  'as',
  'um',
  'uma',
  'de',
  'da',
  'do',
  'das',
  'dos',
  'e',
  'em',
  'no',
  'na',
  'para',
  'por',
  'com',
  'the',
  'of',
  'and',
  'in',
  'to',
  'for',
  'on',
  'volume',
  'vol',
  'livro',
  'parte',
]);

function normalizeBookTitleTokens(input: string): string[] {
  return input
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .split(/\s+/)
    .filter((w) => w.length >= 2 && !TITLE_STOPWORDS.has(w));
}

function doesCandidateMatchBook(
  candidateTitle: string | undefined,
  expectedTitles: string[],
  candidateAuthor?: string,
  expectedAuthor?: string
): boolean {
  if (!candidateTitle?.trim()) return false;
  const candTokens = normalizeBookTitleTokens(candidateTitle);
  if (candTokens.length === 0) return false;
  const candSet = new Set(candTokens);

  let titleMatches = false;
  for (const expected of expectedTitles) {
    const expTokens = normalizeBookTitleTokens(expected);
    if (expTokens.length === 0) continue;

    const overlap = expTokens.filter((t) => candSet.has(t)).length;
    const ratio = overlap / expTokens.length;

    // Exige pelo menos 65% das palavras significativas do título (ou 100% se título de 1-2 palavras)
    const minRatio = expTokens.length <= 2 ? 1 : 0.65;
    if (ratio >= minRatio) {
      titleMatches = true;
      break;
    }
  }

  if (!titleMatches) return false;

  // Se temos autor esperado e autor candidato, evita livros homônimos de autores totalmente diferentes
  if (expectedAuthor && candidateAuthor) {
    const expAuthorTokens = normalizeBookTitleTokens(expectedAuthor);
    const candAuthorTokens = new Set(normalizeBookTitleTokens(candidateAuthor));
    if (expAuthorTokens.length > 0 && candAuthorTokens.size > 0) {
      const authorOverlap = expAuthorTokens.some((t) => candAuthorTokens.has(t));
      if (!authorOverlap) {
        return false;
      }
    }
  }

  return true;
}

async function searchAppleBooksCover(
  term: string,
  country: 'BR' | 'US',
  expectedTitles: string[],
  expectedAuthor?: string
): Promise<string | null> {
  try {
    const params = new URLSearchParams({
      term,
      media: 'ebook',
      entity: 'ebook',
      country,
      limit: '8',
    });
    const res = await fetch(`https://itunes.apple.com/search?${params.toString()}`);
    if (!res.ok) return null;
    const json = (await res.json()) as {
      results?: Array<{
        trackName?: string;
        artistName?: string;
        artworkUrl100?: string;
        artworkUrl60?: string;
      }>;
    };
    for (const item of json.results ?? []) {
      if (
        !doesCandidateMatchBook(
          item.trackName,
          expectedTitles,
          item.artistName,
          expectedAuthor
        )
      ) {
        continue;
      }
      const raw = item.artworkUrl100 || item.artworkUrl60;
      if (raw) {
        return raw.replace(/\/\d+x\d+bb\./i, '/600x600bb.');
      }
    }
  } catch {
    // Segue para próxima fonte
  }
  return null;
}

async function searchGoogleBooksCover(
  query: string,
  expectedTitles: string[],
  expectedAuthor?: string
): Promise<string | null> {
  try {
    const url = `https://www.googleapis.com/books/v1/volumes?q=${encodeURIComponent(
      query
    )}&maxResults=8&printType=books`;
    const res = await fetch(url);
    if (!res.ok) return null;
    const json = (await res.json()) as {
      items?: Array<{
        volumeInfo?: {
          title?: string;
          subtitle?: string;
          authors?: string[];
          imageLinks?: {
            extraLarge?: string;
            large?: string;
            medium?: string;
            thumbnail?: string;
            smallThumbnail?: string;
          };
        };
      }>;
    };

    for (const item of json.items ?? []) {
      const info = item.volumeInfo;
      const fullCandTitle = [info?.title, info?.subtitle].filter(Boolean).join(' ');
      const candAuthor = info?.authors?.join(' ');
      if (
        !doesCandidateMatchBook(
          fullCandTitle,
          expectedTitles,
          candAuthor,
          expectedAuthor
        )
      ) {
        continue;
      }
      const links = info?.imageLinks;
      const raw =
        links?.large ||
        links?.medium ||
        links?.thumbnail ||
        links?.smallThumbnail;
      if (raw) {
        return raw
          .replace(/^http:\/\//i, 'https://')
          .replace(/&edge=curl/gi, '');
      }
    }
  } catch {
    // Segue para próxima fonte
  }
  return null;
}

async function searchOpenLibraryCover(
  title: string,
  expectedTitles: string[],
  author?: string
): Promise<string | null> {
  try {
    const params = new URLSearchParams({
      q: author ? `${title} ${author}` : title,
      limit: '8',
      fields: 'title,author_name,cover_i',
    });
    const res = await fetch(
      `https://openlibrary.org/search.json?${params.toString()}`
    );
    if (!res.ok) return null;
    const json = (await res.json()) as {
      docs?: Array<{ title?: string; author_name?: string[]; cover_i?: number }>;
    };
    for (const doc of json.docs ?? []) {
      if (typeof doc.cover_i !== 'number') continue;
      if (
        !doesCandidateMatchBook(
          doc.title,
          expectedTitles,
          doc.author_name?.join(' '),
          author
        )
      ) {
        continue;
      }
      return `https://covers.openlibrary.org/b/id/${doc.cover_i}-L.jpg`;
    }
  } catch {
    // Sem capa externa disponível
  }
  return null;
}

/**
 * Busca automaticamente a capa oficial de um livro em cascata com validação de título/autor:
 * 1. Apple Books / iTunes (BR)
 * 2. Google Books API
 * 3. Open Library Covers
 * 4. Apple Books / iTunes (US) com título original
 */
async function fetchBookCoverUrl(
  title: string,
  author?: string,
  originalTitle?: string | null
): Promise<string | null> {
  const cleanTitle = title.trim();
  if (!cleanTitle) return null;

  const shortTitle = cleanTitle.split(/[:\-–—]/)[0].trim() || cleanTitle;
  const cleanOriginal =
    originalTitle &&
    originalTitle.trim().toLowerCase() !== cleanTitle.toLowerCase()
      ? originalTitle.trim()
      : '';

  const cleanAuthor =
    author &&
    author !== 'Equipe Criativa' &&
    author !== 'Autor Desconhecido'
      ? author.split(/[,&]/)[0].trim()
      : '';

  const expectedTitles = [cleanTitle, shortTitle, cleanOriginal].filter(Boolean);

  // 1. Apple Books Brasil
  const appleBr =
    (await searchAppleBooksCover(
      cleanAuthor ? `${cleanTitle} ${cleanAuthor}` : cleanTitle,
      'BR',
      expectedTitles,
      cleanAuthor
    )) ||
    (cleanAuthor
      ? await searchAppleBooksCover(cleanTitle, 'BR', expectedTitles, cleanAuthor)
      : null) ||
    (shortTitle !== cleanTitle
      ? await searchAppleBooksCover(
          cleanAuthor ? `${shortTitle} ${cleanAuthor}` : shortTitle,
          'BR',
          expectedTitles,
          cleanAuthor
        )
      : null);
  if (appleBr) return appleBr;

  // 2. Google Books
  const gbooks =
    (await searchGoogleBooksCover(
      cleanAuthor ? `${cleanTitle} ${cleanAuthor}` : cleanTitle,
      expectedTitles,
      cleanAuthor
    )) ||
    (cleanAuthor
      ? await searchGoogleBooksCover(cleanTitle, expectedTitles, cleanAuthor)
      : null) ||
    (cleanOriginal
      ? await searchGoogleBooksCover(
          cleanAuthor ? `${cleanOriginal} ${cleanAuthor}` : cleanOriginal,
          expectedTitles,
          cleanAuthor
        )
      : null);
  if (gbooks) return gbooks;

  // 3. Open Library
  const ol =
    (await searchOpenLibraryCover(shortTitle, expectedTitles, cleanAuthor)) ||
    (cleanOriginal
      ? await searchOpenLibraryCover(cleanOriginal, expectedTitles, cleanAuthor)
      : null);
  if (ol) return ol;

  // 4. Apple Books US com título original
  if (cleanOriginal) {
    const appleUs = await searchAppleBooksCover(
      cleanAuthor ? `${cleanOriginal} ${cleanAuthor}` : cleanOriginal,
      'US',
      expectedTitles,
      cleanAuthor
    );
    if (appleUs) return appleUs;
  }

  return null;
}

export const metadataAiService = {
  isConfigured(): boolean {
    return Boolean(
      import.meta.env.VITE_GROQ_API_KEY || import.meta.env.VITE_GROQ_EDGE_FUNCTION_URL
    );
  },

  fetchBookCoverUrl,

  /**
   * Fluxo Cache Global Inteligente (Cache-First por `series_slug`) com leitura de arquivo:
   */
  async getOrEnrichSeriesMetadata(params: {
    seriesSlug?: string;
    seriesName: string;
    publisherName: string;
    sampleFileNames?: string[];
    fileMetadata?: ComicFileMetadata | null;
    module?: AppModule;
    forceRefresh?: boolean;
  }): Promise<SeriesMetadata> {
    const {
      seriesName,
      publisherName,
      sampleFileNames,
      fileMetadata,
      module = 'comics',
      forceRefresh = false,
    } = params;
    const seriesSlug = params.seriesSlug || normalizeSeriesSlug(seriesName);

    if (!forceRefresh) {
      // 1a. Cache local (instantâneo)
      const localCached = await offlineStorage.getCachedMetadata(seriesSlug);
      if (
        localCached &&
        ((!isGenericPublisherName(localCached.publisher_name) &&
          !isGenericFallbackSynopsis(localCached.synopsis)) ||
          !this.isConfigured())
      ) {
        if (!isGenericPublisherName(localCached.publisher_name)) {
          const withLogo = await attachResolvedBrand(localCached);
          if (
            withLogo.publisher_logo_url !== localCached.publisher_logo_url ||
            withLogo.publisher_name !== localCached.publisher_name
          ) {
            await offlineStorage.saveCachedMetadata(withLogo);
          }
          return withLogo;
        }
        return localCached;
      }

      // 1b. Cache global compartilhado no Supabase
      const remoteCached = await fetchFromSupabase(seriesSlug);
      if (
        remoteCached &&
        ((!isGenericPublisherName(remoteCached.publisher_name) &&
          !isGenericFallbackSynopsis(remoteCached.synopsis)) ||
          !this.isConfigured())
      ) {
        const withLogo = await attachResolvedBrand(remoteCached);
        await offlineStorage.saveCachedMetadata(withLogo);
        return withLogo;
      }
    }

    // 2. Enriquecimento via Groq AI analisando arquivo, nomes de arquivo e metadados
    if (forceRefresh && !this.isConfigured()) {
      throw new Error('Groq AI não configurada (VITE_GROQ_API_KEY ausente).');
    }

    try {
      const generated = await generateWithGroq({
        seriesName,
        folderPublisherHint: publisherName,
        sampleFileNames,
        fileMetadata,
        module,
      });

      if (generated) {
        const aiPublisher = generated.publisher_name?.trim();
        const filePublisher = fileMetadata?.publisher?.trim();
        const resolvedPublisher =
          aiPublisher && !isGenericPublisherName(aiPublisher)
            ? aiPublisher
            : filePublisher && !isGenericPublisherName(filePublisher)
              ? filePublisher
              : publisherName;

        const rawBookSeries =
          typeof generated.book_series === 'string' &&
          generated.book_series.trim().length > 0 &&
          !/^(null|none|volume\s*[uú]nico|avulso|n\/a)$/i.test(
            generated.book_series.trim()
          )
            ? generated.book_series.trim()
            : null;

        const rawBookOrder =
          typeof generated.book_series_order === 'number' &&
          Number.isFinite(generated.book_series_order) &&
          generated.book_series_order > 0
            ? Math.round(generated.book_series_order)
            : null;

        const parsedFromBadge = !rawBookSeries && module === 'ebooks'
          ? parseBookSeriesFromBadge(generated.imprint_badge)
          : { series: null, order: null };

        const finalBookSeries = rawBookSeries ?? parsedFromBadge.series;
        const finalBookOrder = rawBookOrder ?? parsedFromBadge.order;

        const resolvedBadge =
          module === 'ebooks' && finalBookSeries
            ? finalBookOrder
              ? `${finalBookSeries.toUpperCase()} · LIVRO ${finalBookOrder}`
              : finalBookSeries.toUpperCase()
            : generated.imprint_badge?.trim().toUpperCase() ||
              resolvedPublisher.toUpperCase();

        const baseEnriched: SeriesMetadata = {
          series_slug: seriesSlug,
          publisher_name: resolvedPublisher,
          clean_title: generated.clean_title?.trim() || seriesName,
          authors: generated.authors?.trim() || 'Equipe Criativa',
          synopsis:
            generated.synopsis?.trim() ||
            `Série publicada por ${resolvedPublisher}.`,
          release_period: generated.release_period?.trim() || 'Série Regular',
          status: normalizeStatus(generated.status),
          genres:
            Array.isArray(generated.genres) && generated.genres.length > 0
              ? generated.genres.slice(0, module === 'ebooks' ? 2 : 4)
              : [module === 'ebooks' ? 'Romance' : 'Quadrinhos'],
          imprint_badge: resolvedBadge,
          book_series: finalBookSeries,
          book_series_order: finalBookOrder,
          original_title: generated.original_title?.trim() || null,
          publisher_domain: generated.publisher_domain?.trim(),
          publisher_short_code: generated.publisher_short_code?.trim(),
          publisher_accent_color: generated.publisher_accent_color?.trim(),
          updated_at: new Date().toISOString(),
        };

        const enriched = await attachResolvedBrand(baseEnriched);

        // 3. Salva no Supabase (cache global) e no cache local (com logo resolvido)
        await Promise.allSettled([
          saveToSupabase(enriched),
          offlineStorage.saveCachedMetadata(enriched),
        ]);

        return enriched;
      }

      if (forceRefresh) {
        throw new Error('A Groq AI retornou uma resposta vazia.');
      }
    } catch (error) {
      console.warn('[metadataAiService] Falha ao enriquecer com Groq:', error);
      if (forceRefresh) {
        throw error;
      }
    }

    const fallback = await attachResolvedBrand(
      buildFallbackMetadata(seriesSlug, seriesName, publisherName, fileMetadata)
    );
    await offlineStorage.saveCachedMetadata(fallback);
    return fallback;
  },
};
