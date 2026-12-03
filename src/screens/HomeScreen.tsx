import { useMemo, useState } from 'react';
import { Bookmark, ChevronDown, ChevronRight, ChevronUp, Play } from 'lucide-react';
import type {
  AppModule,
  Publisher,
  ReadingProgress,
  Series,
  WeeklyReadingStats,
} from '../types/comic';
import { PublisherLogo } from '../components/PublisherLogo';
import { normalizeSeriesSlug } from '../utils/slug';

interface HomeScreenProps {
  activeModule: AppModule;
  publishers: Publisher[];
  allSeries: Series[];
  continueReading: ReadingProgress[];
  collectionIds: Set<string>;
  weeklyStats: WeeklyReadingStats;
  onContinueIssue: (progress: ReadingProgress) => void;
  onOpenSeries: (series: Series) => void;
  onSelectPublisher: (publisher: Publisher) => void;
  onSelectGenre: (genre: string) => void;
  onToggleCollection: (seriesFolderId: string) => void;
  onOpenExploreAll: () => void;
  onOpenBookSeriesMenu: () => void;
}

export function HomeScreen({
  activeModule,
  publishers,
  allSeries,
  continueReading,
  collectionIds,
  onContinueIssue,
  onOpenSeries,
  onSelectPublisher,
  onSelectGenre,
  onToggleCollection,
  onOpenExploreAll,
  onOpenBookSeriesMenu,
}: HomeScreenProps) {
  const isEbooks = activeModule === 'ebooks';
  const [collapsedSeries, setCollapsedSeries] = useState<Set<string>>(new Set());

  const toggleSeriesCollapse = (name: string) => {
    setCollapsedSeries((prev) => {
      const next = new Set(prev);
      if (next.has(name)) next.delete(name);
      else next.add(name);
      return next;
    });
  };
  const featuredSeries =
    allSeries.find((s) => Boolean(s.coverUrl && s.metadata?.synopsis)) ??
    allSeries[0];

  const { bookSeriesGroups, standaloneBooks } = useMemo(() => {
    if (!isEbooks) {
      return { bookSeriesGroups: [], standaloneBooks: [] as Series[] };
    }

    const groups = new Map<string, { name: string; books: Series[] }>();
    const standalone: Series[] = [];

    for (const book of allSeries) {
      const seriesName = book.metadata?.book_series?.trim();
      if (seriesName) {
        const slug = normalizeSeriesSlug(seriesName);
        const existing = groups.get(slug);
        if (existing) {
          existing.books.push(book);
        } else {
          groups.set(slug, { name: seriesName, books: [book] });
        }
      } else {
        standalone.push(book);
      }
    }

    const sortedGroups = Array.from(groups.values())
      .map((g) => ({
        ...g,
        books: [...g.books].sort((a, b) => {
          const orderA = a.metadata?.book_series_order ?? 999;
          const orderB = b.metadata?.book_series_order ?? 999;
          if (orderA !== orderB) return orderA - orderB;
          return (a.metadata?.clean_title ?? a.folderName).localeCompare(
            b.metadata?.clean_title ?? b.folderName,
            'pt-BR'
          );
        }),
      }))
      .sort((a, b) => a.name.localeCompare(b.name, 'pt-BR'));

    return { bookSeriesGroups: sortedGroups, standaloneBooks: standalone };
  }, [allSeries, isEbooks]);

  const bookGenres = useMemo(() => {
    if (!isEbooks) return [];
    const map = new Map<string, { name: string; count: number }>();
    for (const book of allSeries) {
      const genres = book.metadata?.genres ?? [];
      for (const raw of genres) {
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

  const librarySeries = isEbooks && bookSeriesGroups.length > 0
    ? standaloneBooks
    : allSeries.slice(0, 10);
  const inProgressItems = continueReading.filter((item) => !item.is_completed);

  return (
    <div className="mx-auto max-w-5xl space-y-10 px-4 pb-28 pt-6 sm:px-6">
      {/* 1. CONTINUE LENDO */}
      {inProgressItems.length > 0 && (
        <section>
          <div className="mb-4 flex items-center justify-between">
            <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
              Continue lendo
            </h2>
            <button
              type="button"
              onClick={onOpenExploreAll}
              className="flex items-center gap-0.5 text-xs font-medium text-[#8E939E] transition hover:text-[#F4F4F6]"
            >
              Ver catálogo
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>

          <div className="no-scrollbar -mx-4 flex gap-3.5 overflow-x-auto px-4 pb-1 sm:-mx-6 sm:px-6">
            {inProgressItems.map((item) => {
              const matchedSeries = allSeries.find(
                (s) => s.slug === item.series_slug
              );
              const cover = item.cover_url || matchedSeries?.coverUrl;
              const pct = Math.min(100, Math.round(item.percentage));

              return (
                <button
                  key={item.item_key}
                  type="button"
                  onClick={() => onContinueIssue(item)}
                  className="group flex w-[290px] shrink-0 items-center gap-3.5 rounded-2xl border border-white/[0.07] bg-[#13151A] p-3 text-left transition hover:border-white/15 hover:bg-[#171A21] sm:w-[320px]"
                >
                  <div className="relative h-[96px] w-[66px] shrink-0 overflow-hidden rounded-lg bg-[#0A0B0E] ring-1 ring-white/[0.08]">
                    {cover ? (
                      <img
                        src={cover}
                        alt={item.series_title}
                        className="h-full w-full object-cover transition duration-300 group-hover:scale-105"
                      />
                    ) : (
                      <div className="flex h-full w-full items-center justify-center text-[11px] text-[#6E737E]">
                        HQ
                      </div>
                    )}
                  </div>

                  <div className="flex min-w-0 flex-1 flex-col justify-between self-stretch py-0.5">
                    <div>
                      <p className="truncate text-[11px] font-medium text-[#8E939E]">
                        {item.publisher_name || matchedSeries?.publisherName}
                      </p>
                      <h3 className="mt-0.5 truncate text-sm font-semibold text-[#F4F4F6]">
                        {item.series_title}
                      </h3>
                      <p className="mt-1 text-[11px] text-[#6E737E]">
                        Página {item.current_page} de {item.total_pages}
                      </p>
                    </div>

                    <div className="mt-2 space-y-1.5">
                      <div className="flex items-center justify-between text-[10px] font-medium text-[#8E939E]">
                        <span>{pct}% lido</span>
                        <span className="inline-flex items-center gap-1 text-[#F4F4F6] opacity-80 transition group-hover:opacity-100">
                          <Play className="h-2.5 w-2.5 fill-current" />
                          Retomar
                        </span>
                      </div>
                      <div className="h-1 w-full overflow-hidden rounded-full bg-white/[0.08]">
                        <div
                          className="h-full rounded-full bg-[#E5A93C] transition-all"
                          style={{ width: `${pct}%` }}
                        />
                      </div>
                    </div>
                  </div>
                </button>
              );
            })}
          </div>
        </section>
      )}

      {/* 2. DESTAQUE EDITORIAL */}
      {featuredSeries && (
        <section>
          <div className="relative overflow-hidden rounded-2xl border border-white/[0.08] bg-[#13151A]">
            {featuredSeries.coverUrl && (
              <div className="pointer-events-none absolute inset-0 overflow-hidden">
                <img
                  src={featuredSeries.coverUrl}
                  alt=""
                  aria-hidden="true"
                  className="h-full w-full scale-125 object-cover opacity-20 blur-3xl saturate-125"
                />
                <div className="absolute inset-0 bg-gradient-to-r from-[#0E1015]/95 via-[#13151A]/85 to-[#13151A]/75" />
              </div>
            )}

            <div className="relative flex flex-col gap-5 p-5 sm:flex-row sm:items-center sm:gap-7 sm:p-7">
              <button
                type="button"
                onClick={() => onOpenSeries(featuredSeries)}
                className="group relative mx-auto h-[210px] w-[142px] shrink-0 overflow-hidden rounded-xl bg-[#0A0B0E] shadow-2xl ring-1 ring-white/15 sm:mx-0 sm:h-[224px] sm:w-[152px]"
              >
                {featuredSeries.coverUrl ? (
                  <img
                    src={featuredSeries.coverUrl}
                    alt={featuredSeries.metadata?.clean_title ?? featuredSeries.folderName}
                    className="h-full w-full object-cover transition duration-500 group-hover:scale-[1.03]"
                  />
                ) : (
                  <div className="flex h-full w-full items-center justify-center text-xs text-[#6E737E]">
                    Sem capa
                  </div>
                )}
              </button>

              <div className="flex min-w-0 flex-1 flex-col text-center sm:text-left">
                <div className="flex flex-wrap items-center justify-center gap-x-2 gap-y-1 text-[11px] font-medium text-[#8E939E] sm:justify-start">
                  <span className="text-[#E5A93C]">
                    {featuredSeries.publisherName}
                  </span>
                  <span>·</span>
                  <span>
                    {featuredSeries.metadata?.release_period || 'Série Regular'}
                  </span>
                  <span>·</span>
                  <span>{featuredSeries.issuesCount} edições</span>
                </div>

                <h2
                  className="mt-2 text-2xl font-semibold tracking-tight text-[#F4F4F6] sm:text-3xl"
                  style={{ fontFamily: 'var(--font-serif)' }}
                >
                  {featuredSeries.metadata?.clean_title ?? featuredSeries.folderName}
                </h2>

                {featuredSeries.metadata?.authors && (
                  <p className="mt-1 text-xs font-medium text-[#9CA3AF]">
                    {featuredSeries.metadata.authors}
                  </p>
                )}

                <p className="mt-3 line-clamp-3 max-w-2xl text-[13px] leading-relaxed text-[#A1A6B2]">
                  {featuredSeries.metadata?.synopsis ||
                    'Abra a obra para explorar todas as edições disponíveis na sua biblioteca.'}
                </p>

                <div className="mt-5 flex items-center justify-center gap-2.5 sm:justify-start">
                  <button
                    type="button"
                    onClick={() => onOpenSeries(featuredSeries)}
                    className="inline-flex items-center gap-2 rounded-xl bg-[#F4F4F6] px-5 py-2.5 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white active:scale-[0.98]"
                  >
                    <Play className="h-3.5 w-3.5 fill-current" />
                    Abrir série
                  </button>

                  <button
                    type="button"
                    onClick={() => onToggleCollection(featuredSeries.slug)}
                    aria-label="Salvar na coleção"
                    className={`inline-flex items-center gap-1.5 rounded-xl border px-3.5 py-2.5 text-xs font-medium transition ${
                      collectionIds.has(featuredSeries.slug)
                        ? 'border-[#E5A93C]/40 bg-[#E5A93C]/10 text-[#E5A93C]'
                        : 'border-white/10 bg-white/[0.04] text-[#D1D5DB] hover:border-white/20 hover:bg-white/[0.08]'
                    }`}
                  >
                    <Bookmark
                      className={`h-3.5 w-3.5 ${
                        collectionIds.has(featuredSeries.slug)
                          ? 'fill-[#E5A93C]'
                          : ''
                      }`}
                    />
                    {collectionIds.has(featuredSeries.slug)
                      ? 'Na coleção'
                      : 'Salvar'}
                  </button>
                </div>
              </div>
            </div>
          </div>
        </section>
      )}

      {/* 3. GÊNEROS (Livros) ou EDITORAS (HQs) */}
      {isEbooks ? (
        bookGenres.length > 0 && (
          <section>
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
                Gêneros
              </h2>
              <span className="text-xs text-[#6E737E]">
                {bookGenres.length}{' '}
                {bookGenres.length === 1 ? 'estilo' : 'estilos'}
              </span>
            </div>

            <div className="no-scrollbar -mx-4 flex gap-3 overflow-x-auto px-4 pb-1 sm:-mx-6 sm:px-6">
              {bookGenres.map((genre) => (
                <button
                  key={genre.name}
                  type="button"
                  onClick={() => onSelectGenre(genre.name)}
                  className="flex min-w-[144px] shrink-0 flex-col justify-between rounded-xl border border-white/[0.07] bg-[#13151A] px-4 py-3 text-left transition hover:border-white/20 hover:bg-[#171A21]"
                >
                  <p className="truncate text-xs font-semibold text-[#F4F4F6]">
                    {genre.name}
                  </p>
                  <p className="mt-1 text-[11px] text-[#6E737E]">
                    {genre.count} {genre.count === 1 ? 'livro' : 'livros'}
                  </p>
                </button>
              ))}
            </div>
          </section>
        )
      ) : (
        publishers.length > 0 && (
          <section>
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
                Editoras
              </h2>
              <span className="text-xs text-[#6E737E]">
                {publishers.length}{' '}
                {publishers.length === 1 ? 'editora' : 'editoras'}
              </span>
            </div>

            <div className="no-scrollbar -mx-4 flex gap-3 overflow-x-auto px-4 pb-1 sm:-mx-6 sm:px-6">
              {publishers.map((pub) => (
                <button
                  key={pub.id}
                  type="button"
                  onClick={() => onSelectPublisher(pub)}
                  className="group flex w-[164px] shrink-0 items-center gap-3 rounded-xl border border-white/[0.07] bg-[#13151A] p-3 text-left transition hover:border-white/15 hover:bg-[#171A21]"
                >
                  <PublisherLogo
                    logoUrl={pub.logoUrl}
                    name={pub.name}
                    shortCode={pub.shortCode}
                    accentColor={pub.accentColor}
                    size="sm"
                  />
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-xs font-semibold text-[#F4F4F6]">
                      {pub.name}
                    </p>
                    <p className="mt-0.5 text-[11px] text-[#6E737E]">
                      {pub.issuesCount.toLocaleString('pt-BR')} eds.
                    </p>
                  </div>
                </button>
              ))}
            </div>
          </section>
        )
      )}

      {/* 4. SÉRIES DE LIVROS RECOLHÍVEIS (Módulo Livros) */}
      {isEbooks && bookSeriesGroups.length > 0 && (
        <section className="space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
              Séries de livros
            </h2>
            <button
              type="button"
              onClick={onOpenBookSeriesMenu}
              className="flex items-center gap-0.5 text-xs font-medium text-[#8E939E] transition hover:text-[#F4F4F6]"
            >
              Ver todas ({bookSeriesGroups.length})
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>

          <div className="space-y-3">
            {bookSeriesGroups.map((group) => {
              const isCollapsed = collapsedSeries.has(group.name);
              return (
                <div
                  key={group.name}
                  className="overflow-hidden rounded-2xl border border-white/[0.08] bg-[#13151A]"
                >
                  <button
                    type="button"
                    onClick={() => toggleSeriesCollapse(group.name)}
                    className="flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition hover:bg-white/[0.025]"
                  >
                    <div className="min-w-0">
                      <h3
                        className="truncate text-base font-semibold tracking-tight text-[#F4F4F6]"
                        style={{ fontFamily: 'var(--font-serif)' }}
                      >
                        {group.name}
                      </h3>
                      <p className="mt-0.5 text-[11px] text-[#8E939E]">
                        {group.books.length}{' '}
                        {group.books.length === 1 ? 'livro' : 'livros'}
                      </p>
                    </div>
                    <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full border border-white/[0.08] bg-[#0A0B0E] text-[#8E939E]">
                      {isCollapsed ? (
                        <ChevronDown className="h-3.5 w-3.5" />
                      ) : (
                        <ChevronUp className="h-3.5 w-3.5" />
                      )}
                    </span>
                  </button>

                  {!isCollapsed && (
                    <div className="border-t border-white/[0.06] px-4 pb-4 pt-3.5">
                      <div className="no-scrollbar -mx-4 flex gap-3.5 overflow-x-auto px-4 pb-1">
                        {group.books.map((book) => {
                          const title = book.metadata?.clean_title ?? book.folderName;
                          const order = book.metadata?.book_series_order;

                          return (
                            <button
                              key={book.id}
                              type="button"
                              onClick={() => onOpenSeries(book)}
                              className="group flex w-[132px] shrink-0 flex-col text-left sm:w-[146px]"
                            >
                              <div className="relative aspect-[2/3] w-full overflow-hidden rounded-xl bg-[#0A0B0E] ring-1 ring-white/[0.08] transition duration-300 group-hover:ring-white/25">
                                {book.coverUrl ? (
                                  <img
                                    src={book.coverUrl}
                                    alt={title}
                                    loading="lazy"
                                    className="h-full w-full object-cover transition duration-500 group-hover:scale-[1.03]"
                                  />
                                ) : (
                                  <div className="flex h-full w-full items-center justify-center p-3 text-center text-xs text-[#6E737E]">
                                    {title}
                                  </div>
                                )}

                                {order && (
                                  <span className="absolute left-2 top-2 rounded-md bg-[#0A0B0E]/85 px-1.5 py-0.5 text-[10px] font-medium text-[#E5A93C] backdrop-blur-md">
                                    Livro {order}
                                  </span>
                                )}
                              </div>

                              <h4 className="mt-2 line-clamp-1 text-[13px] font-semibold text-[#F4F4F6] transition group-hover:text-white">
                                {title}
                              </h4>
                              <p className="mt-0.5 truncate text-[11px] text-[#8E939E]">
                                {book.metadata?.authors || book.publisherName}
                              </p>
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </section>
      )}

      {/* 5. CATÁLOGO EM GRADE DE CAPAS */}
      {librarySeries.length > 0 && (
        <section>
          <div className="mb-4 flex items-center justify-between">
            <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
              {isEbooks && bookSeriesGroups.length > 0
                ? 'Volumes únicos'
                : 'Sua biblioteca'}
            </h2>
            <button
              type="button"
              onClick={onOpenExploreAll}
              className="flex items-center gap-0.5 text-xs font-medium text-[#8E939E] transition hover:text-[#F4F4F6]"
            >
              Ver todas ({allSeries.length})
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>

          <div className="grid grid-cols-2 gap-x-4 gap-y-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
            {librarySeries.map((series) => {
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
                      <div className="flex h-full w-full items-center justify-center p-3 text-center text-xs text-[#6E737E]">
                        {title}
                      </div>
                    )}

                    {!isEbooks && (
                      <span className="absolute bottom-2 right-2 rounded-md bg-[#0A0B0E]/80 px-1.5 py-0.5 text-[10px] font-medium text-[#E5E7EB] backdrop-blur-md">
                        {series.issuesCount} {series.issuesCount === 1 ? 'ed.' : 'eds.'}
                      </span>
                    )}
                  </div>

                  <h3 className="mt-2.5 line-clamp-1 text-[13px] font-semibold text-[#F4F4F6] transition group-hover:text-white">
                    {title}
                  </h3>
                  <p className="mt-0.5 truncate text-[11px] text-[#8E939E]">
                    {isEbooks
                      ? series.metadata?.authors || series.publisherName
                      : series.publisherName}
                  </p>
                </button>
              );
            })}
          </div>
        </section>
      )}
    </div>
  );
}
