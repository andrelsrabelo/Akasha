import JSZip from 'jszip';
import { resolvePublisherBrand } from './publisherLogos';
import type { ComicIssue, Publisher, ReadingProgress, Series } from '../types/comic';

function makePosterSvg(
  title: string,
  subtitle: string,
  bgFrom: string,
  bgTo: string,
  accent: string,
  badge: string
): string {
  const safeTitle = title.replace(/&/g, '&amp;').replace(/</g, '&lt;');
  const safeSub = subtitle.replace(/&/g, '&amp;').replace(/</g, '&lt;');
  const safeBadge = badge.replace(/&/g, '&amp;');
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="420" height="600" viewBox="0 0 420 600">
    <defs>
      <linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
        <stop offset="0%" stop-color="${bgFrom}"/>
        <stop offset="100%" stop-color="${bgTo}"/>
      </linearGradient>
      <radialGradient id="r" cx="50%" cy="32%" r="60%">
        <stop offset="0%" stop-color="${accent}" stop-opacity="0.45"/>
        <stop offset="100%" stop-color="#0E1013" stop-opacity="0"/>
      </radialGradient>
    </defs>
    <rect width="420" height="600" fill="url(#g)"/>
    <rect width="420" height="600" fill="url(#r)"/>
    <g opacity="0.12" stroke="#FFFFFF" stroke-width="1">
      <line x1="0" y1="120" x2="420" y2="120"/>
      <line x1="0" y1="260" x2="420" y2="260"/>
      <line x1="0" y1="400" x2="420" y2="400"/>
      <line x1="140" y1="0" x2="140" y2="600"/>
      <line x1="280" y1="0" x2="280" y2="600"/>
    </g>
    <rect x="24" y="24" width="136" height="30" rx="8" fill="${accent}"/>
    <text x="92" y="44" font-family="sans-serif" font-size="13" font-weight="800" fill="#0E1013" text-anchor="middle">${safeBadge}</text>
    <rect x="0" y="370" width="420" height="230" fill="#0E1013" fill-opacity="0.72"/>
    <text x="28" y="448" font-family="sans-serif" font-size="30" font-weight="800" fill="#FFFFFF">${safeTitle}</text>
    <text x="28" y="486" font-family="sans-serif" font-size="16" font-weight="600" fill="${accent}">${safeSub}</text>
    <text x="28" y="556" font-family="sans-serif" font-size="12" font-weight="600" fill="#9CA3AF" letter-spacing="2">AKASHA EDITION</text>
  </svg>`;
  return `data:image/svg+xml;charset=UTF-8,${encodeURIComponent(svg)}`;
}

export const DEMO_PUBLISHERS: Publisher[] = [
  {
    id: 'pub-marvel',
    name: 'Marvel',
    ...resolvePublisherBrand('Marvel'),
    seriesCount: 14,
    issuesCount: 1240,
    description: 'Universo 616, X-Men, Vingadores e grandes sagas cósmicas.',
  },
  {
    id: 'pub-dc',
    name: 'DC Comics',
    ...resolvePublisherBrand('DC Comics'),
    seriesCount: 12,
    issuesCount: 980,
    description: 'Gotham City, Liga da Justiça e clássicos definitivos.',
  },
  {
    id: 'pub-dc-black-label',
    name: 'DC Black Label',
    ...resolvePublisherBrand('DC Black Label'),
    seriesCount: 8,
    issuesCount: 215,
    description: 'Histórias adultas, sombrias e autorais do universo DC.',
  },
  {
    id: 'pub-image',
    name: 'Image',
    ...resolvePublisherBrand('Image'),
    seriesCount: 9,
    issuesCount: 450,
    description: 'Quadrinhos autorais, ficção científica e fantasia moderna.',
  },
  {
    id: 'pub-dark-horse',
    name: 'Dark Horse',
    ...resolvePublisherBrand('Dark Horse'),
    seriesCount: 7,
    issuesCount: 340,
    description: 'Hellboy, Sin City e grandes títulos independentes.',
  },
  {
    id: 'pub-idw',
    name: 'IDW Publishing',
    ...resolvePublisherBrand('IDW Publishing'),
    seriesCount: 6,
    issuesCount: 290,
    description: 'Tartarugas Ninja, Locke & Key e séries licenciadas.',
  },
  {
    id: 'pub-shonen-jump',
    name: 'Shonen Jump',
    ...resolvePublisherBrand('Shonen Jump'),
    seriesCount: 11,
    issuesCount: 1580,
    description: 'Os maiores mangás shonen de ação e aventura.',
  },
  {
    id: 'pub-pipoca',
    name: 'Pipoca & Nanquim',
    ...resolvePublisherBrand('Pipoca & Nanquim'),
    seriesCount: 10,
    issuesCount: 185,
    description: 'Edições de luxo, clássicos europeus, mangás e HQs autorais.',
  },
  {
    id: 'pub-boom',
    name: 'BOOM! Studios',
    ...resolvePublisherBrand('BOOM! Studios'),
    seriesCount: 5,
    issuesCount: 210,
    description: 'Something Is Killing the Children, Power Rangers e originais.',
  },
  {
    id: 'pub-dynamite',
    name: 'Dynamite',
    ...resolvePublisherBrand('Dynamite'),
    seriesCount: 5,
    issuesCount: 195,
    description: 'The Boys, Vampirella, Red Sonja e quadrinhos pulp.',
  },
  {
    id: 'pub-archie',
    name: 'Archie Comics',
    ...resolvePublisherBrand('Archie Comics'),
    seriesCount: 4,
    issuesCount: 160,
    description: 'Riverdale, Sabrina e clássicos atemporais.',
  },
];

const BATMAN_COVER = makePosterSvg(
  'BATMAN',
  'Detective Comics',
  '#0F172A',
  '#1E293B',
  '#FACC15',
  'DC COMICS'
);

const XMEN_COVER = makePosterSvg(
  'X-MEN',
  'Era do Apocalipse',
  '#1E1B4B',
  '#3B0764',
  '#EC4899',
  'MARVEL'
);

const SAGA_COVER = makePosterSvg(
  'SAGA',
  'Brian K. Vaughan',
  '#0C4A6E',
  '#1E1B4B',
  '#38BDF8',
  'IMAGE'
);

const SANDMAN_COVER = makePosterSvg(
  'SANDMAN',
  'Prelúdios & Noturnos',
  '#111827',
  '#312E81',
  '#A78BFA',
  'VERTIGO'
);

const AKIRA_COVER = makePosterSvg(
  'AKIRA',
  'Coleção Integral',
  '#450A0A',
  '#18181B',
  '#F59E0B',
  'CYBERPUNK'
);

const DARK_KNIGHT_COVER = makePosterSvg(
  'CAVALEIRO',
  'Das Trevas',
  '#0B1120',
  '#1E293B',
  '#38BDF8',
  'CLÁSSICO'
);

export const DEMO_SERIES: Series[] = [
  {
    id: 'series-batman-detective',
    slug: 'batman-detective-comics',
    publisherId: 'pub-dc',
    publisherName: 'DC Comics',
    folderName: 'Batman - Detective Comics',
    coverUrl: BATMAN_COVER,
    issuesCount: 5,
    rating: 4.9,
    reviewsCount: '14.2k avaliações',
    volumeLabel: 'Ed. Especial',
    metadata: {
      series_slug: 'batman-detective-comics',
      publisher_name: 'DC Comics',
      clean_title: 'Batman: Detective Comics',
      authors: 'Scott Snyder & Greg Capullo',
      synopsis:
        'Após uma série de assassinatos brutais abalar as fundações de Gotham City, o Cavaleiro das Trevas descobre pistas que apontam para uma sociedade secreta ancestral conhecida como a Corte das Corujas. Entre enigmas sombrios e armadilhas psicológicas, Bruce Wayne precisa questionar tudo o que acreditava saber sobre sua cidade.',
      release_period: '2011 - 2016',
      status: 'COMPLETO',
      genres: ['Investigação', 'Sombrio', 'Super-Heróis'],
      imprint_badge: 'BLACK LABEL • CANON OFICIAL',
    },
    issues: [
      {
        id: 'issue-batman-01',
        seriesFolderId: 'series-batman-detective',
        seriesSlug: 'batman-detective-comics',
        name: 'Batman Detective Comics #01 - A Cidade das Corujas.cbz',
        title: 'A Cidade das Corujas • Parte 1',
        issueNumber: 1,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 36,
        coverUrl: BATMAN_COVER,
        category: 'issue',
      },
      {
        id: 'issue-batman-02',
        seriesFolderId: 'series-batman-detective',
        seriesSlug: 'batman-detective-comics',
        name: 'Batman Detective Comics #02 - Sombras no Asfalto.cbz',
        title: 'A Cidade das Corujas • Parte 2',
        issueNumber: 2,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 36,
        coverUrl: BATMAN_COVER,
        category: 'issue',
      },
      {
        id: 'issue-batman-03',
        seriesFolderId: 'series-batman-detective',
        seriesSlug: 'batman-detective-comics',
        name: 'Batman Detective Comics #03 - Morte da Família Prólogo.cbz',
        title: 'Morte da Família • Prólogo',
        issueNumber: 3,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 32,
        coverUrl: BATMAN_COVER,
        category: 'issue',
        badge: 'NOVO ARCO',
      },
      {
        id: 'issue-batman-04',
        seriesFolderId: 'series-batman-detective',
        seriesSlug: 'batman-detective-comics',
        name: 'Batman Detective Comics #04 - O Retorno do Coringa.cbz',
        title: 'Morte da Família • O Retorno',
        issueNumber: 4,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 40,
        coverUrl: BATMAN_COVER,
        category: 'issue',
      },
      {
        id: 'issue-batman-05',
        seriesFolderId: 'series-batman-detective',
        seriesSlug: 'batman-detective-comics',
        name: 'Batman Detective Comics #05 - Ano Zero Cidade Secreta.cbz',
        title: 'Ano Zero • Cidade Secreta',
        issueNumber: 5,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 44,
        coverUrl: BATMAN_COVER,
        category: 'collected',
      },
    ],
  },
  {
    id: 'series-xmen-apocalypse',
    slug: 'x-men-era-do-apocalipse',
    publisherId: 'pub-marvel',
    publisherName: 'Marvel',
    folderName: 'X-Men - Era do Apocalipse',
    coverUrl: XMEN_COVER,
    issuesCount: 38,
    rating: 4.9,
    reviewsCount: '9.8k avaliações',
    volumeLabel: 'Deluxe',
    metadata: {
      series_slug: 'x-men-era-do-apocalipse',
      publisher_name: 'Marvel',
      clean_title: 'X-Men: Era do Apocalipse',
      authors: 'Scott Lobdell, Fabian Nicieza & Joe Madureira',
      synopsis:
        'Em uma linha temporal distorcida onde o Professor X morreu antes de formar os X-Men, o tirano ancestral Apocalipse domina a América do Norte. Cabe a Magneto liderar um grupo improvável de mutantes rebeldes para restaurar a realidade.',
      release_period: '1995 - 1996',
      status: 'COMPLETO',
      genres: ['Ficção Científica', 'Mutantes', 'Ação'],
      imprint_badge: 'EDIÇÃO DELUXE COMPLETA',
    },
    issues: [
      {
        id: 'issue-xmen-01',
        seriesFolderId: 'series-xmen-apocalypse',
        seriesSlug: 'x-men-era-do-apocalipse',
        name: 'X-Men Era do Apocalipse #01 - Alfa.cbz',
        title: 'X-Men Alfa • O Mundo Quebrado',
        issueNumber: 1,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 48,
        coverUrl: XMEN_COVER,
        category: 'issue',
      },
      {
        id: 'issue-xmen-02',
        seriesFolderId: 'series-xmen-apocalypse',
        seriesSlug: 'x-men-era-do-apocalipse',
        name: 'X-Men Era do Apocalipse #02 - Espetaculares X-Men.cbz',
        title: 'Espetaculares X-Men • A Resistência',
        issueNumber: 2,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 32,
        coverUrl: XMEN_COVER,
        category: 'issue',
      },
    ],
  },
  {
    id: 'series-batman-dkr',
    slug: 'batman-o-cavaleiro-das-trevas',
    publisherId: 'pub-dc',
    publisherName: 'DC Comics',
    folderName: 'Batman - O Cavaleiro das Trevas',
    coverUrl: DARK_KNIGHT_COVER,
    issuesCount: 4,
    rating: 4.95,
    reviewsCount: '22.1k avaliações',
    volumeLabel: 'Graphic Novel',
    metadata: {
      series_slug: 'batman-o-cavaleiro-das-trevas',
      publisher_name: 'DC Comics',
      clean_title: 'Batman: O Cavaleiro das Trevas',
      authors: 'Frank Miller & Klaus Janson',
      synopsis:
        'Dez anos após pendurar o manto, um Bruce Wayne envelhecido retorna às ruas caóticas de Gotham para enfrentar uma nova onda de crimes, antigos inimigos e o próprio governo.',
      release_period: '1986',
      status: 'CLÁSSICO',
      genres: ['Graphic Novel', 'Noir', 'Clássico'],
      imprint_badge: 'GRAPHIC NOVEL',
    },
    issues: [
      {
        id: 'issue-dkr-01',
        seriesFolderId: 'series-batman-dkr',
        seriesSlug: 'batman-o-cavaleiro-das-trevas',
        name: 'Batman O Cavaleiro das Trevas #01.cbz',
        title: 'O Retorno do Cavaleiro das Trevas',
        issueNumber: 1,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 64,
        coverUrl: DARK_KNIGHT_COVER,
        category: 'collected',
      },
    ],
  },
  {
    id: 'series-saga',
    slug: 'saga',
    publisherId: 'pub-image',
    publisherName: 'Image',
    folderName: 'Saga',
    coverUrl: SAGA_COVER,
    issuesCount: 66,
    rating: 4.96,
    reviewsCount: '18.4k avaliações',
    volumeLabel: 'Vol. 1-11',
    metadata: {
      series_slug: 'saga',
      publisher_name: 'Image',
      clean_title: 'Saga',
      authors: 'Brian K. Vaughan & Fiona Staples',
      synopsis:
        'Em meio a uma guerra galáctica interminável, dois soldados de lados opostos se apaixonam e arriscam tudo para proteger sua filha recém-nascida enquanto fogem de caçadores de recompensa por todo o universo.',
      release_period: '2012 - Presente',
      status: 'EM ANDAMENTO',
      genres: ['Sci-Fi', 'Space Opera', 'Drama'],
      imprint_badge: 'SCI-FI • IMAGE COMICS',
    },
    issues: [
      {
        id: 'issue-saga-01',
        seriesFolderId: 'series-saga',
        seriesSlug: 'saga',
        name: 'Saga #01.cbz',
        title: 'Capítulo Um • Nascimento em Cleave',
        issueNumber: 1,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 44,
        coverUrl: SAGA_COVER,
        category: 'issue',
      },
    ],
  },
  {
    id: 'series-sandman',
    slug: 'sandman-preludios-e-noturnos',
    publisherId: 'pub-dc',
    publisherName: 'DC Comics',
    folderName: 'Sandman - Preludios e Noturnos',
    coverUrl: SANDMAN_COVER,
    issuesCount: 75,
    rating: 4.98,
    reviewsCount: '31.0k avaliações',
    volumeLabel: 'Ed. Definitiva',
    metadata: {
      series_slug: 'sandman-preludios-e-noturnos',
      publisher_name: 'DC Comics',
      clean_title: 'Sandman: Prelúdios & Noturnos',
      authors: 'Neil Gaiman & Sam Kieth',
      synopsis:
        'Após passar sete décadas aprisionado por um culto ocultista, Morfeus — o Senhor dos Sonhos — escapa e parte em uma jornada mítica para recuperar seus artefatos de poder e reconstruir o Sonhar.',
      release_period: '1989 - 1996',
      status: 'COMPLETO',
      genres: ['Fantasia Sombria', 'Mitologia', 'Horror'],
      imprint_badge: 'VERTIGO • ED. DEFINITIVA',
    },
    issues: [
      {
        id: 'issue-sandman-01',
        seriesFolderId: 'series-sandman',
        seriesSlug: 'sandman-preludios-e-noturnos',
        name: 'Sandman #01 - O Sono dos Justos.cbz',
        title: 'O Sono dos Justos',
        issueNumber: 1,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 40,
        coverUrl: SANDMAN_COVER,
        category: 'issue',
      },
    ],
  },
  {
    id: 'series-akira',
    slug: 'akira-colecao-integral',
    publisherId: 'pub-shonen-jump',
    publisherName: 'Shonen Jump',
    folderName: 'Akira - Colecao Integral',
    coverUrl: AKIRA_COVER,
    issuesCount: 6,
    rating: 4.92,
    reviewsCount: '19.5k avaliações',
    volumeLabel: 'Vol. 1-6',
    metadata: {
      series_slug: 'akira-colecao-integral',
      publisher_name: 'Kodansha',
      clean_title: 'Akira: Coleção Integral',
      authors: 'Katsuhiro Otomo',
      synopsis:
        'Em Neo-Tóquio, 2019, o líder de gangue Kaneda tenta resgatar seu amigo Tetsuo após um encontro misterioso despertar poderes psíquicos incontroláveis ligados ao projeto secreto Akira.',
      release_period: '1982 - 1990',
      status: 'CLÁSSICO',
      genres: ['Cyberpunk', 'Mangá', 'Sci-Fi'],
      imprint_badge: 'EDIÇÃO REMASTERIZADA',
    },
    issues: [
      {
        id: 'issue-akira-01',
        seriesFolderId: 'series-akira',
        seriesSlug: 'akira-colecao-integral',
        name: 'Akira Vol. 01.cbz',
        title: 'Volume 01 • Neo-Tóquio 2019',
        issueNumber: 1,
        mimeType: 'application/vnd.comicbook+zip',
        fileType: 'cbz',
        pageCount: 36,
        coverUrl: AKIRA_COVER,
        category: 'collected',
      },
    ],
  },
];

export const DEMO_INITIAL_PROGRESS: ReadingProgress[] = [
  {
    item_key: 'issue-dkr-01',
    series_slug: 'batman-o-cavaleiro-das-trevas',
    series_title: 'Batman: O Cavaleiro das Trevas',
    issue_title: 'O Retorno do Cavaleiro das Trevas',
    current_page: 42,
    total_pages: 64,
    percentage: 68,
    is_completed: false,
    updated_at: new Date(Date.now() - 1000 * 60 * 15).toISOString(),
    cover_url: DARK_KNIGHT_COVER,
    publisher_name: 'DC Comics',
  },
  {
    item_key: 'issue-batman-02',
    series_slug: 'batman-detective-comics',
    series_title: 'Batman: Detective Comics',
    issue_title: 'A Cidade das Corujas • Parte 2',
    current_page: 24,
    total_pages: 36,
    percentage: 68,
    is_completed: false,
    updated_at: new Date(Date.now() - 1000 * 60 * 60 * 2).toISOString(),
    cover_url: BATMAN_COVER,
    publisher_name: 'DC Comics',
  },
  {
    item_key: 'issue-batman-01',
    series_slug: 'batman-detective-comics',
    series_title: 'Batman: Detective Comics',
    issue_title: 'A Cidade das Corujas • Parte 1',
    current_page: 36,
    total_pages: 36,
    percentage: 100,
    is_completed: true,
    updated_at: new Date(Date.now() - 1000 * 60 * 60 * 24).toISOString(),
    cover_url: BATMAN_COVER,
    publisher_name: 'DC Comics',
  },
];

/**
 * Gera um arquivo .cbz real em memória (via JSZip) com páginas estilizadas de HQ
 * para demonstração imediata do leitor (zoom, modos Painel/Única/Webtoon/Dupla, pré-carregamento)
 * quando o Google Drive ainda não foi configurado no .env.
 */
export async function generateDemoCbzBlob(
  issue: ComicIssue,
  seriesTitle: string
): Promise<Blob> {
  const zip = new JSZip();
  const totalPages = Math.min(issue.pageCount ?? 12, 16);

  const palettes = [
    ['#0F172A', '#1E293B', '#FACC15', 'WOOSH!'],
    ['#18181B', '#27272A', '#38BDF8', 'SPLASH!'],
    ['#1E1B4B', '#312E81', '#EC4899', 'KRAAAK!'],
    ['#064E3B', '#0F172A', '#10B981', 'WHOA!'],
  ];

  for (let i = 1; i <= totalPages; i++) {
    const [bg1, bg2, accent, sfx] = palettes[(i - 1) % palettes.length];
    const canvas = document.createElement('canvas');
    canvas.width = 900;
    canvas.height = 1350;
    const ctx = canvas.getContext('2d');

    if (ctx) {
      // Fundo papel escuro / moldura de HQ
      ctx.fillStyle = '#EAE4D3';
      ctx.fillRect(0, 0, canvas.width, canvas.height);

      // Painel superior
      const grad1 = ctx.createLinearGradient(0, 0, 900, 560);
      grad1.addColorStop(0, bg1);
      grad1.addColorStop(1, bg2);
      ctx.fillStyle = grad1;
      ctx.fillRect(36, 36, 828, 520);
      ctx.strokeStyle = '#09090B';
      ctx.lineWidth = 8;
      ctx.strokeRect(36, 36, 828, 520);

      // SFX estilizado
      ctx.fillStyle = accent;
      ctx.font = 'italic 900 72px sans-serif';
      ctx.fillText(sfx, 78, 155);

      // Balão de diálogo
      ctx.fillStyle = '#FFFFFF';
      ctx.beginPath();
      ctx.roundRect(450, 380, 370, 120, 18);
      ctx.fill();
      ctx.lineWidth = 4;
      ctx.stroke();

      ctx.fillStyle = '#0E1013';
      ctx.font = '700 22px sans-serif';
      ctx.fillText(`"${seriesTitle}"`, 476, 428);
      ctx.font = '500 19px sans-serif';
      ctx.fillText(`Página ${String(i).padStart(2, '0')} de ${String(totalPages).padStart(2, '0')} — Leitura fluida`, 476, 466);

      // Dois painéis inferiores
      ctx.fillStyle = bg2;
      ctx.fillRect(36, 584, 398, 720);
      ctx.strokeRect(36, 584, 398, 720);

      ctx.fillStyle = bg1;
      ctx.fillRect(466, 584, 398, 720);
      ctx.strokeRect(466, 584, 398, 720);

      // Silhueta / linhas de ação nos painéis inferiores
      ctx.strokeStyle = accent;
      ctx.globalAlpha = 0.25;
      ctx.lineWidth = 3;
      for (let line = 0; line < 14; line++) {
        ctx.beginPath();
        ctx.moveTo(50 + line * 28, 600);
        ctx.lineTo(190 + line * 16, 1280);
        ctx.stroke();
      }
      ctx.globalAlpha = 1;

      // Legenda narrativa
      ctx.fillStyle = '#FEF08A';
      ctx.fillRect(64, 624, 336, 84);
      ctx.strokeStyle = '#09090B';
      ctx.lineWidth = 4;
      ctx.strokeRect(64, 624, 336, 84);

      ctx.fillStyle = '#0E1013';
      ctx.font = '700 20px sans-serif';
      ctx.fillText(issue.title.slice(0, 28), 80, 660);
      ctx.font = '600 16px sans-serif';
      ctx.fillText(`Edição #${String(issue.issueNumber).padStart(2, '0')} • Akasha CBZ`, 80, 690);

      // Número da página
      ctx.fillStyle = '#FFFFFF';
      ctx.font = '800 44px sans-serif';
      ctx.fillText(`PG ${String(i).padStart(2, '0')}`, 600, 960);
    }

    const blob = await new Promise<Blob>((resolve) =>
      canvas.toBlob((b) => resolve(b ?? new Blob()), 'image/jpeg', 0.86)
    );
    zip.file(`page_${String(i).padStart(3, '0')}.jpg`, blob);
  }

  return zip.generateAsync({ type: 'blob' });
}
