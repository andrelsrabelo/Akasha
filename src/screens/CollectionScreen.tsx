import { useState } from 'react';
import { Bookmark, HardDriveDownload, Lock, Trash2 } from 'lucide-react';
import type { Series } from '../types/comic';

interface CollectionScreenProps {
  allSeries: Series[];
  collectionIds: Set<string>;
  offlineIssueIds: Set<string>;
  onOpenSeries: (series: Series) => void;
  onRemoveOfflineIssue: (fileId: string) => Promise<void>;
}

export function CollectionScreen({
  allSeries,
  collectionIds,
  offlineIssueIds,
  onOpenSeries,
  onRemoveOfflineIssue,
}: CollectionScreenProps) {
  const [tab, setTab] = useState<'saved' | 'offline'>('saved');

  const savedSeries = allSeries.filter((s) => collectionIds.has(s.slug));
  const offlineEntries = allSeries.flatMap((series) =>
    (series.issues ?? [])
      .filter((issue) => offlineIssueIds.has(issue.id))
      .map((issue) => ({ series, issue }))
  );

  return (
    <div className="mx-auto max-w-5xl space-y-6 px-4 pb-28 pt-6 sm:px-6">
      <div className="flex flex-col gap-4 border-b border-white/[0.07] pb-5 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h2
            className="text-2xl font-semibold tracking-tight text-[#F4F4F6]"
            style={{ fontFamily: 'var(--font-serif)' }}
          >
            Minha Coleção
          </h2>
          <p className="mt-0.5 text-xs text-[#8E939E]">
            Séries salvas e edições baixadas com criptografia local
          </p>
        </div>

        <div className="inline-flex rounded-full border border-white/[0.08] bg-[#13151A] p-0.5 self-start">
          <button
            type="button"
            onClick={() => setTab('saved')}
            className={`inline-flex items-center gap-1.5 rounded-full px-4 py-1.5 text-xs font-medium transition ${
              tab === 'saved'
                ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                : 'text-[#8E939E] hover:text-[#F4F4F6]'
            }`}
          >
            <Bookmark className="h-3.5 w-3.5" />
            Salvas ({savedSeries.length})
          </button>
          <button
            type="button"
            onClick={() => setTab('offline')}
            className={`inline-flex items-center gap-1.5 rounded-full px-4 py-1.5 text-xs font-medium transition ${
              tab === 'offline'
                ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                : 'text-[#8E939E] hover:text-[#F4F4F6]'
            }`}
          >
            <HardDriveDownload className="h-3.5 w-3.5" />
            Offline ({offlineEntries.length})
          </button>
        </div>
      </div>

      {tab === 'saved' ? (
        savedSeries.length === 0 ? (
          <div className="rounded-2xl border border-white/[0.07] bg-[#13151A] p-12 text-center">
            <Bookmark className="mx-auto mb-3 h-7 w-7 text-[#6E737E]" />
            <p className="text-sm font-medium text-[#F4F4F6]">
              Sua coleção está vazia
            </p>
            <p className="mt-1 text-xs text-[#8E939E]">
              Toque em &ldquo;Salvar&rdquo; em qualquer obra para mantê-la aqui.
            </p>
          </div>
        ) : (
          <div className="grid grid-cols-2 gap-x-4 gap-y-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
            {savedSeries.map((series) => {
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
                  </div>
                  <h3 className="mt-2.5 line-clamp-1 text-[13px] font-semibold text-[#F4F4F6]">
                    {title}
                  </h3>
                  <p className="mt-0.5 truncate text-[11px] text-[#8E939E]">
                    {series.publisherName} · {series.issuesCount} eds.
                  </p>
                </button>
              );
            })}
          </div>
        )
      ) : offlineEntries.length === 0 ? (
        <div className="rounded-2xl border border-white/[0.07] bg-[#13151A] p-12 text-center">
          <HardDriveDownload className="mx-auto mb-3 h-7 w-7 text-[#6E737E]" />
          <p className="text-sm font-medium text-[#F4F4F6]">
            Nenhuma edição baixada
          </p>
          <p className="mt-1 text-xs text-[#8E939E]">
            Os downloads ficam salvos com criptografia AES-256-GCM para leitura offline.
          </p>
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          {offlineEntries.map(({ series, issue }) => (
            <div
              key={issue.id}
              className="flex items-center justify-between gap-3 rounded-xl border border-white/[0.07] bg-[#13151A] p-3 transition hover:border-white/15"
            >
              <button
                type="button"
                onClick={() => onOpenSeries(series)}
                className="flex min-w-0 flex-1 items-center gap-3 text-left"
              >
                <div className="h-14 w-10 shrink-0 overflow-hidden rounded-lg bg-[#0A0B0E] ring-1 ring-white/[0.08]">
                  {(issue.coverUrl || series.coverUrl) && (
                    <img
                      src={issue.coverUrl || series.coverUrl}
                      alt={issue.title}
                      className="h-full w-full object-cover"
                    />
                  )}
                </div>
                <div className="min-w-0 flex-1">
                  <p className="inline-flex items-center gap-1 text-[10px] font-medium text-emerald-400">
                    <Lock className="h-2.5 w-2.5" />
                    Offline criptografado
                  </p>
                  <p className="mt-0.5 truncate text-xs font-semibold text-[#F4F4F6]">
                    {series.metadata?.clean_title ?? series.folderName}
                  </p>
                  <p className="truncate text-[11px] text-[#8E939E]">
                    Edição #{String(issue.issueNumber).padStart(2, '0')} · {issue.title}
                  </p>
                </div>
              </button>

              <button
                type="button"
                onClick={() => void onRemoveOfflineIssue(issue.id)}
                aria-label="Remover download offline"
                className="flex h-8 w-8 items-center justify-center rounded-lg text-[#6E737E] transition hover:bg-white/[0.06] hover:text-red-400"
              >
                <Trash2 className="h-4 w-4" />
              </button>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
