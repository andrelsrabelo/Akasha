import { useMemo, useState } from 'react';
import { ChevronDown, ChevronUp, Search } from 'lucide-react';
import type { Series } from '../types/comic';
import { normalizeSeriesSlug } from '../utils/slug';

interface BookSeriesScreenProps {
  allBooks: Series[];
  onOpenBook: (book: Series) => void;
}

export function BookSeriesScreen({
  allBooks,
  onOpenBook,
}: BookSeriesScreenProps) {
  const [searchQuery, setSearchQuery] = useState('');
  const [collapsedSlugs, setCollapsedSlugs] = useState<Set<string>>(new Set());

  const { seriesGroups, standaloneBooks } = useMemo(() => {
    const groups = new Map<string, { slug: string; name: string; books: Series[] }>();
    const standalone: Series[] = [];

    for (const book of allBooks) {
      const seriesName = book.metadata?.book_series?.trim();
      if (seriesName) {
        const slug = normalizeSeriesSlug(seriesName);
        const existing = groups.get(slug);
        if (existing) existing.books.push(book);
        else groups.set(slug, { slug, name: seriesName, books: [book] });
      } else {
        standalone.push(book);
      }
    }

    const q = searchQuery.trim().toLowerCase();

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
      .filter((g) => {
        if (!q) return true;
        if (g.name.toLowerCase().includes(q)) return true;
        return g.books.some(
          (b) =>
            (b.metadata?.clean_title ?? b.folderName).toLowerCase().includes(q) ||
            (b.metadata?.authors ?? '').toLowerCase().includes(q)
        );
      })
      .sort((a, b) => a.name.localeCompare(b.name, 'pt-BR'));

    const filteredStandalone = standalone.filter((b) => {
      if (!q) return true;
      return (
        (b.metadata?.clean_title ?? b.folderName).toLowerCase().includes(q) ||
        (b.metadata?.authors ?? '').toLowerCase().includes(q)
      );
    });

    return { seriesGroups: sortedGroups, standaloneBooks: filteredStandalone };
  }, [allBooks, searchQuery]);

  const allCollapsed =
    seriesGroups.length > 0 &&
    seriesGroups.every((g) => collapsedSlugs.has(g.slug));

  const toggleGroup = (slug: string) => {
    setCollapsedSlugs((prev) => {
      const next = new Set(prev);
      if (next.has(slug)) next.delete(slug);
      else next.add(slug);
      return next;
    });
  };

  const toggleAllGroups = () => {
    if (allCollapsed) {
      setCollapsedSlugs(new Set());
    } else {
      setCollapsedSlugs(new Set(seriesGroups.map((g) => g.slug)));
    }
  };

  return (
    <div className="mx-auto max-w-5xl space-y-6 px-4 pb-28 pt-6 sm:px-6">
      <div className="flex flex-col gap-4 border-b border-white/[0.07] pb-5">
        <div className="flex items-end justify-between gap-3">
          <div>
            <h2
              className="text-2xl font-semibold tracking-tight text-[#F4F4F6]"
              style={{ fontFamily: 'var(--font-serif)' }}
            >
              Séries de Livros
            </h2>
            <p className="mt-0.5 text-xs text-[#8E939E]">
              {seriesGroups.length}{' '}
              {seriesGroups.length === 1 ? 'série identificada' : 'séries identificadas'}
              {standaloneBooks.length > 0
                ? ` · ${standaloneBooks.length} ${
                    standaloneBooks.length === 1 ? 'volume único' : 'volumes únicos'
                  }`
                : ''}
            </p>
          </div>

          {seriesGroups.length > 0 && (
            <button
              type="button"
              onClick={toggleAllGroups}
              className="shrink-0 rounded-full border border-white/[0.08] bg-[#13151A] px-3.5 py-1.5 text-xs font-medium text-[#8E939E] transition hover:border-white/20 hover:text-[#F4F4F6]"
            >
              {allCollapsed ? 'Expandir todas' : 'Recolher todas'}
            </button>
          )}
        </div>

        <div className="relative">
          <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[#6E737E]" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Filtrar séries, títulos ou autores..."
            className="w-full rounded-xl border border-white/10 bg-[#13151A] py-2.5 pl-10 pr-4 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
          />
        </div>
      </div>

      {seriesGroups.length === 0 ? (
        <div className="rounded-2xl border border-white/[0.07] bg-[#13151A] p-10 text-center">
          <p className="text-sm font-medium text-[#F4F4F6]">
            Nenhuma série encontrada
          </p>
          <p className="mt-1 text-xs text-[#8E939E]">
            Os livros que pertencem a séries ou sagas aparecem agrupados aqui automaticamente.
          </p>
        </div>
      ) : (
        <div className="space-y-4">
          {seriesGroups.map((group) => {
            const isCollapsed = collapsedSlugs.has(group.slug);
            const primaryAuthor = group.books[0]?.metadata?.authors;

            return (
              <section
                key={group.slug}
                className="overflow-hidden rounded-2xl border border-white/[0.08] bg-[#13151A]"
              >
                <button
                  type="button"
                  onClick={() => toggleGroup(group.slug)}
                  className="flex w-full items-center justify-between gap-4 px-5 py-4 text-left transition hover:bg-white/[0.025]"
                >
                  <div className="flex min-w-0 items-center gap-3.5">
                    {isCollapsed && (
                      <div className="flex -space-x-2.5">
                        {group.books.slice(0, 3).map((b) => (
                          <div
                            key={b.id}
                            className="h-11 w-8 overflow-hidden rounded-md bg-[#0A0B0E] ring-1 ring-white/15"
                          >
                            {b.coverUrl && (
                              <img
                                src={b.coverUrl}
                                alt=""
                                className="h-full w-full object-cover"
                              />
                            )}
                          </div>
                        ))}
                      </div>
                    )}

                    <div className="min-w-0">
                      <h3
                        className="truncate text-lg font-semibold tracking-tight text-[#F4F4F6]"
                        style={{ fontFamily: 'var(--font-serif)' }}
                      >
                        {group.name}
                      </h3>
                      <p className="mt-0.5 truncate text-xs text-[#8E939E]">
                        {group.books.length}{' '}
                        {group.books.length === 1 ? 'livro' : 'livros'}
                        {primaryAuthor ? ` · ${primaryAuthor}` : ''}
                      </p>
                    </div>
                  </div>

                  <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full border border-white/[0.08] bg-[#0A0B0E] text-[#8E939E]">
                    {isCollapsed ? (
                      <ChevronDown className="h-4 w-4" />
                    ) : (
                      <ChevronUp className="h-4 w-4" />
                    )}
                  </span>
                </button>

                {!isCollapsed && (
                  <div className="border-t border-white/[0.06] px-5 pb-5 pt-4">
                    <div className="grid grid-cols-2 gap-x-4 gap-y-5 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
                      {group.books.map((book) => {
                        const title = book.metadata?.clean_title ?? book.folderName;
                        const order = book.metadata?.book_series_order;

                        return (
                          <button
                            key={book.id}
                            type="button"
                            onClick={() => onOpenBook(book)}
                            className="group flex flex-col text-left"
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

                            <h4 className="mt-2 line-clamp-1 text-[13px] font-semibold text-[#F4F4F6] group-hover:text-white">
                              {title}
                            </h4>
                            <p className="mt-0.5 truncate text-[11px] text-[#8E939E]">
                              {book.metadata?.release_period || book.publisherName}
                            </p>
                          </button>
                        );
                      })}
                    </div>
                  </div>
                )}
              </section>
            );
          })}
        </div>
      )}

      {/* Volumes únicos recolhíveis */}
      {standaloneBooks.length > 0 && (
        <section className="overflow-hidden rounded-2xl border border-white/[0.08] bg-[#13151A]">
          <button
            type="button"
            onClick={() => toggleGroup('__standalone__')}
            className="flex w-full items-center justify-between gap-4 px-5 py-4 text-left transition hover:bg-white/[0.025]"
          >
            <div>
              <h3 className="text-sm font-semibold text-[#F4F4F6]">
                Volumes únicos
              </h3>
              <p className="mt-0.5 text-xs text-[#8E939E]">
                {standaloneBooks.length}{' '}
                {standaloneBooks.length === 1 ? 'livro avulso' : 'livros avulsos'}
              </p>
            </div>
            <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full border border-white/[0.08] bg-[#0A0B0E] text-[#8E939E]">
              {collapsedSlugs.has('__standalone__') ? (
                <ChevronDown className="h-4 w-4" />
              ) : (
                <ChevronUp className="h-4 w-4" />
              )}
            </span>
          </button>

          {!collapsedSlugs.has('__standalone__') && (
            <div className="border-t border-white/[0.06] px-5 pb-5 pt-4">
              <div className="grid grid-cols-2 gap-x-4 gap-y-5 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
                {standaloneBooks.map((book) => {
                  const title = book.metadata?.clean_title ?? book.folderName;
                  return (
                    <button
                      key={book.id}
                      type="button"
                      onClick={() => onOpenBook(book)}
                      className="group flex flex-col text-left"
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
                      </div>
                      <h4 className="mt-2 line-clamp-1 text-[13px] font-semibold text-[#F4F4F6]">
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
        </section>
      )}
    </div>
  );
}
