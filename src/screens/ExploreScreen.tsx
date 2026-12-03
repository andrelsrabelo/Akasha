import { useMemo, useState } from 'react';
import { ArrowLeft, Layers, Search, X } from 'lucide-react';
import type { AppModule, Publisher, Series } from '../types/comic';
import { PublisherLogo } from '../components/PublisherLogo';
import { normalizeSeriesSlug } from '../utils/slug';

interface ExploreScreenProps {
  activeModule: AppModule;
  publishers: Publisher[];
  allSeries: Series[];
  selectedPublisher: Publisher | null;
  selectedGenre: string | null;
  onSelectPublisher: (publisher: Publisher | null) => void;
  onSelectGenre: (genre: string | null) => void;
  onOpenSeries: (series: Series) => void;
  initialSearchOpen?: boolean;
}

type StatusFilter = 'all' | 'complete' | 'ongoing';

export function ExploreScreen({
  activeModule,
  publishers,
  allSeries,
  selectedPublisher,
  selectedGenre,
  onSelectPublisher,
  onSelectGenre,
  onOpenSeries,
  initialSearchOpen = false,
}: ExploreScreenProps) {
  const isEbooks = activeModule === 'ebooks';
  const [filter, setFilter] = useState<StatusFilter>('all');
  const [selectedBookSeries, setSelectedBookSeries] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState('');
  const [showSearch, setShowSearch] = useState(initialSearchOpen);

  const detectedGenres = useMemo(() => {
    if (!isEbooks) return [];
    const map = new Map<string, { name: string; count: number }>();
    for (const book of allSeries) {
      for (const raw of book.metadata?.genres ?? []) {
        const name = raw.trim();
        if (!name) continue;
        const slug = normalizeSeriesSlug(name);
        const existing = map.get(slug);
        if (existing) existing.count += 1;
        else map.set(slug, { name, count: 1 });
      }
    }
    return Array.from(map.values()).sort(
      (a, b) => b.count - a.count || a.name.localeCompare(b.name, 'pt-BR')
    );
  }, [allSeries, isEbooks]);

  const detectedBookSeries = useMemo(() => {
    if (!isEbooks) return [];
    const map = new Map<string, { slug: string; name: string; count: number }>();
    for (const book of allSeries) {
      const name = book.metadata?.book_series?.trim();
      if (!name) continue;
      const slug = normalizeSeriesSlug(name);
      const existing = map.get(slug);
      if (existing) existing.count += 1;
      else map.set(slug, { slug, name, count: 1 });
    }
    return Array.from(map.values()).sort((a, b) =>
      a.name.localeCompare(b.name, 'pt-BR')
    );
  }, [allSeries, isEbooks]);

  const filteredSeries = useMemo(() => {
    const list = allSeries.filter((series) => {
      if (!isEbooks && selectedPublisher && series.publisherId !== selectedPublisher.id) {
        return false;
      }

      if (isEbooks && selectedGenre) {
        const targetSlug = normalizeSeriesSlug(selectedGenre);
        const hasGenre = (series.metadata?.genres ?? []).some(
          (g) => normalizeSeriesSlug(g) === targetSlug
        );
        if (!hasGenre) return false;
      }

      if (isEbooks && selectedBookSeries) {
        if (selectedBookSeries === '__standalone__') {
          if (series.metadata?.book_series?.trim()) return false;
        } else {
          const slug = series.metadata?.book_series
            ? normalizeSeriesSlug(series.metadata.book_series)
            : '';
          if (slug !== selectedBookSeries) return false;
        }
      }

      if (filter === 'complete') {
        if (
          series.metadata?.status !== 'COMPLETO' &&
          series.metadata?.status !== 'CLÁSSICO'
        ) {
          return false;
        }
      } else if (filter === 'ongoing') {
        if (series.metadata?.status !== 'EM ANDAMENTO') {
          return false;
        }
      }

      if (searchQuery.trim()) {
        const q = searchQuery.toLowerCase();
        const title = (series.metadata?.clean_title ?? series.folderName).toLowerCase();
        const authors = (series.metadata?.authors ?? '').toLowerCase();
        const genres = (series.metadata?.genres ?? []).join(' ').toLowerCase();
        const bookSeries = (series.metadata?.book_series ?? '').toLowerCase();
        return (
          title.includes(q) ||
          authors.includes(q) ||
          genres.includes(q) ||
          bookSeries.includes(q) ||
          series.publisherName.toLowerCase().includes(q)
        );
      }

      return true;
    });

    if (isEbooks && selectedBookSeries && selectedBookSeries !== '__standalone__') {
      return [...list].sort(
        (a, b) =>
          (a.metadata?.book_series_order ?? 999) -
          (b.metadata?.book_series_order ?? 999)
      );
    }

    return list;
  }, [allSeries, selectedPublisher, selectedGenre, isEbooks, selectedBookSeries, filter, searchQuery]);

  const publisherSeriesCount = selectedPublisher
    ? allSeries.filter((s) => s.publisherId === selectedPublisher.id).length
    : allSeries.length;

  const publisherIssuesCount = selectedPublisher
    ? selectedPublisher.issuesCount
    : publishers.reduce((acc, p) => acc + p.issuesCount, 0);

  return (
    <div className="mx-auto max-w-5xl space-y-6 px-4 pb-28 pt-6 sm:px-6">
      {/* Cabeçalho da editora / catálogo */}
      <div className="flex flex-col gap-4 border-b border-white/[0.07] pb-5">
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-3.5">
            {!isEbooks && selectedPublisher && (
              <button
                type="button"
                onClick={() => onSelectPublisher(null)}
                aria-label="Voltar para todas as editoras"
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-white/10 bg-white/[0.04] text-[#D1D5DB] transition hover:bg-white/[0.08] hover:text-white"
              >
                <ArrowLeft className="h-4 w-4" />
              </button>
            )}

            {isEbooks && selectedGenre && (
              <button
                type="button"
                onClick={() => onSelectGenre(null)}
                aria-label="Voltar para todos os gêneros"
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-white/10 bg-white/[0.04] text-[#D1D5DB] transition hover:bg-white/[0.08] hover:text-white"
              >
                <ArrowLeft className="h-4 w-4" />
              </button>
            )}

            {!isEbooks && selectedPublisher && (
              <PublisherLogo
                logoUrl={selectedPublisher.logoUrl}
                name={selectedPublisher.name}
                shortCode={selectedPublisher.shortCode}
                accentColor={selectedPublisher.accentColor}
                size="md"
              />
            )}

            <div>
              <h2
                className="text-2xl font-semibold tracking-tight text-[#F4F4F6]"
                style={{ fontFamily: 'var(--font-serif)' }}
              >
                {isEbooks
                  ? (selectedGenre ?? 'Catálogo de Livros')
                  : (selectedPublisher?.name ?? 'Catálogo Completo')}
              </h2>
              <p className="mt-0.5 text-xs text-[#8E939E]">
                {isEbooks ? (
                  <>
                    {filteredSeries.length}{' '}
                    {filteredSeries.length === 1 ? 'livro' : 'livros'}
                  </>
                ) : (
                  <>
                    {publisherSeriesCount}{' '}
                    {publisherSeriesCount === 1 ? 'série' : 'séries'} ·{' '}
                    {publisherIssuesCount.toLocaleString('pt-BR')} edições
                  </>
                )}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={() => setShowSearch((prev) => !prev)}
            aria-label="Pesquisar"
            className={`flex h-9 w-9 items-center justify-center rounded-full border transition ${
              showSearch
                ? 'border-white/20 bg-white/[0.08] text-white'
                : 'border-white/[0.08] bg-white/[0.03] text-[#8E939E] hover:text-white'
            }`}
          >
            {showSearch ? <X className="h-4 w-4" /> : <Search className="h-4 w-4" />}
          </button>
        </div>

        {showSearch && (
          <div className="relative">
            <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[#6E737E]" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Buscar por título, autor, gênero ou editora..."
              autoFocus
              className="w-full rounded-xl border border-white/10 bg-[#13151A] py-2.5 pl-10 pr-4 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
            />
          </div>
        )}

        {/* Seletor de Gêneros (Livros) ou Editoras (HQs) + filtros de status */}
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          {isEbooks ? (
            <div className="no-scrollbar -mx-4 flex gap-2 overflow-x-auto px-4 sm:mx-0 sm:px-0">
              <button
                type="button"
                onClick={() => onSelectGenre(null)}
                className={`shrink-0 rounded-full px-3.5 py-1.5 text-xs font-medium transition ${
                  !selectedGenre
                    ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                    : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:border-white/15 hover:text-[#F4F4F6]'
                }`}
              >
                Todos os gêneros ({detectedGenres.length})
              </button>
              {detectedGenres.map((genre) => {
                const active =
                  selectedGenre !== null &&
                  normalizeSeriesSlug(selectedGenre) ===
                    normalizeSeriesSlug(genre.name);
                return (
                  <button
                    key={genre.name}
                    type="button"
                    onClick={() => onSelectGenre(genre.name)}
                    className={`shrink-0 rounded-full px-3.5 py-1.5 text-xs font-medium transition ${
                      active
                        ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                        : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:border-white/15 hover:text-[#F4F4F6]'
                    }`}
                  >
                    {genre.name} ({genre.count})
                  </button>
                );
              })}
            </div>
          ) : (
            <div className="no-scrollbar -mx-4 flex gap-2 overflow-x-auto px-4 sm:mx-0 sm:px-0">
              <button
                type="button"
                onClick={() => onSelectPublisher(null)}
                className={`shrink-0 rounded-full px-3.5 py-1.5 text-xs font-medium transition ${
                  !selectedPublisher
                    ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                    : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:border-white/15 hover:text-[#F4F4F6]'
                }`}
              >
                Todas ({publishers.length})
              </button>
              {publishers.map((pub) => {
                const active = selectedPublisher?.id === pub.id;
                return (
                  <button
                    key={pub.id}
                    type="button"
                    onClick={() => onSelectPublisher(pub)}
                    className={`shrink-0 rounded-full px-3.5 py-1.5 text-xs font-medium transition ${
                      active
                        ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                        : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:border-white/15 hover:text-[#F4F4F6]'
                    }`}
                  >
                    {pub.name}
                  </button>
                );
              })}
            </div>
          )}

          <div className="flex shrink-0 items-center gap-1 rounded-full border border-white/[0.08] bg-[#13151A] p-0.5 self-start">
            {(
              [
                { id: 'all', label: 'Todas' },
                { id: 'complete', label: 'Completas' },
                { id: 'ongoing', label: 'Em andamento' },
              ] as const
            ).map((pill) => {
              const isActive = filter === pill.id;
              return (
                <button
                  key={pill.id}
                  type="button"
                  onClick={() => setFilter(pill.id)}
                  className={`rounded-full px-3 py-1 text-[11px] font-medium transition ${
                    isActive
                      ? 'bg-white/[0.12] text-[#F4F4F6]'
                      : 'text-[#8E939E] hover:text-[#F4F4F6]'
                  }`}
                >
                  {pill.label}
                </button>
              );
            })}
          </div>
        </div>

        {/* Filtro automático de Séries de Livros (Módulo Livros) */}
        {isEbooks && detectedBookSeries.length > 0 && (
          <div className="no-scrollbar -mx-4 flex items-center gap-2 overflow-x-auto px-4 sm:mx-0 sm:px-0">
            <span className="shrink-0 text-[11px] font-medium text-[#6E737E]">
              Séries:
            </span>
            <button
              type="button"
              onClick={() => setSelectedBookSeries(null)}
              className={`shrink-0 rounded-full px-3 py-1 text-[11px] font-medium transition ${
                selectedBookSeries === null
                  ? 'bg-[#E5A93C]/20 text-[#E5A93C]'
                  : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:text-[#F4F4F6]'
              }`}
            >
              Todas
            </button>
            {detectedBookSeries.map((s) => (
              <button
                key={s.slug}
                type="button"
                onClick={() => setSelectedBookSeries(s.slug)}
                className={`shrink-0 rounded-full px-3 py-1 text-[11px] font-medium transition ${
                  selectedBookSeries === s.slug
                    ? 'bg-[#E5A93C]/20 text-[#E5A93C]'
                    : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:text-[#F4F4F6]'
                }`}
              >
                {s.name} ({s.count})
              </button>
            ))}
            <button
              type="button"
              onClick={() => setSelectedBookSeries('__standalone__')}
              className={`shrink-0 rounded-full px-3 py-1 text-[11px] font-medium transition ${
                selectedBookSeries === '__standalone__'
                  ? 'bg-[#E5A93C]/20 text-[#E5A93C]'
                  : 'border border-white/[0.08] bg-[#13151A] text-[#8E939E] hover:text-[#F4F4F6]'
              }`}
            >
              Volumes únicos
            </button>
          </div>
        )}
      </div>

      {/* Grade de capas */}
      {filteredSeries.length === 0 ? (
        <div className="rounded-2xl border border-white/[0.07] bg-[#13151A] p-12 text-center">
          <Layers className="mx-auto mb-3 h-7 w-7 text-[#6E737E]" />
          <p className="text-sm font-medium text-[#F4F4F6]">
            Nenhuma série encontrada
          </p>
          <p className="mt-1 text-xs text-[#8E939E]">
            Tente alterar os filtros ou buscar por outro termo.
          </p>
        </div>
      ) : (
        <div className="grid grid-cols-2 gap-x-4 gap-y-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
          {filteredSeries.map((series) => {
            const title = series.metadata?.clean_title ?? series.folderName;

            return (
              <button
                key={series.id}
                type="button"
                onClick={() => onOpenSeries(series)}
                className="group flex flex-col text-left"
              >
                <div className="relative aspect-[2/3] w-full overflow-hidden rounded-xl bg-[#13151A] ring-1 ring-white/[0.08] transition duration-300 group-hover:ring-white/25">
                  {series.coverUrl ? (
                    <img
                      src={series.coverUrl}
                      alt={title}
                      loading="lazy"
                      className="h-full w-full object-cover transition duration-500 group-hover:scale-[1.03]"
                    />
                  ) : (
                    <div className="flex h-full w-full items-center justify-center text-xs text-[#6E737E]">
                      Sem capa
                    </div>
                  )}

                  <span className="absolute bottom-2 right-2 rounded-md bg-[#0A0B0E]/80 px-1.5 py-0.5 text-[10px] font-medium text-[#E5E7EB] backdrop-blur-md">
                    {series.issuesCount} {series.issuesCount === 1 ? 'ed.' : 'eds.'}
                  </span>
                </div>

                <h3 className="mt-2.5 line-clamp-1 text-[13px] font-semibold text-[#F4F4F6] transition group-hover:text-white">
                  {title}
                </h3>
                <p className="mt-0.5 truncate text-[11px] text-[#8E939E]">
                  {series.metadata?.authors || series.publisherName}
                </p>
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
