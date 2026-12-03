import { useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  Bookmark,
  Check,
  ChevronDown,
  ChevronUp,
  Download,
  Loader2,
  Lock,
  Play,
  RefreshCw,
  RotateCcw,
  Share2,
  User,
} from 'lucide-react';
import type {
  ComicIssue,
  DownloadProgress,
  ReadingProgress,
  Series,
} from '../types/comic';

interface SeriesDetailScreenProps {
  series: Series;
  issues: ComicIssue[];
  loadingIssues: boolean;
  progressMap: Map<string, ReadingProgress>;
  offlineIssueIds: Set<string>;
  downloads: Record<string, DownloadProgress>;
  inCollection: boolean;
  refreshingAi: boolean;
  onBack: () => void;
  onToggleCollection: () => void;
  onOpenIssue: (issue: ComicIssue) => void;
  onDownloadIssue: (issue: ComicIssue) => Promise<void>;
  onDownloadAll: () => Promise<void>;
  onRefreshAiMetadata: () => Promise<void>;
  onUploadCustomCover: (file: File) => Promise<{ message: string; uploadedToDrive?: boolean }>;
  onOpenProfile: () => void;
}

type IssueFilterTab = 'all' | 'collected' | 'extra';

export function SeriesDetailScreen({
  series,
  issues,
  loadingIssues,
  progressMap,
  offlineIssueIds,
  downloads,
  inCollection,
  refreshingAi,
  onBack,
  onToggleCollection,
  onOpenIssue,
  onDownloadIssue,
  onDownloadAll,
  onRefreshAiMetadata,
  onUploadCustomCover,
  onOpenProfile,
}: SeriesDetailScreenProps) {
  const [synopsisExpanded, setSynopsisExpanded] = useState(false);
  const [issueTab, setIssueTab] = useState<IssueFilterTab>('all');
  const [batchDownloading, setBatchDownloading] = useState(false);
  const [uploadingCover, setUploadingCover] = useState(false);
  const [coverFeedback, setCoverFeedback] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);
  const [aiFeedback, setAiFeedback] = useState<{
    type: 'success' | 'error';
    message: string;
  } | null>(null);
  const coverInputRef = useRef<HTMLInputElement | null>(null);

  const meta = series.metadata;
  const cleanTitle = meta?.clean_title ?? series.folderName;

  const primaryIssue = useMemo(() => {
    const inProgress = issues.find((issue) => {
      const p = progressMap.get(issue.id);
      return p && !p.is_completed && p.current_page > 1;
    });
    if (inProgress) return { issue: inProgress, isContinue: true };

    const firstUnread = issues.find((issue) => {
      const p = progressMap.get(issue.id);
      return !p || !p.is_completed;
    });
    if (firstUnread) return { issue: firstUnread, isContinue: false };

    return issues[0] ? { issue: issues[0], isContinue: false } : null;
  }, [issues, progressMap]);

  const filteredIssues = useMemo(() => {
    if (issueTab === 'all') return issues;
    return issues.filter((i) => i.category === issueTab);
  }, [issues, issueTab]);

  const handleRefreshAiClick = async () => {
    setAiFeedback(null);
    try {
      await onRefreshAiMetadata();
      setSynopsisExpanded(true);
      setAiFeedback({
        type: 'success',
        message: 'Sinopse e metadados atualizados.',
      });
    } catch (err) {
      setAiFeedback({
        type: 'error',
        message:
          err instanceof Error
            ? err.message
            : 'Falha ao atualizar metadados.',
      });
    }
  };

  const handleCoverFileSelected = async (
    e: React.ChangeEvent<HTMLInputElement>
  ) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;

    setUploadingCover(true);
    setCoverFeedback(null);
    try {
      const res = await onUploadCustomCover(file);
      setCoverFeedback({ type: 'success', message: res.message });
    } catch (err) {
      setCoverFeedback({
        type: 'error',
        message:
          err instanceof Error ? err.message : 'Erro ao salvar capa.',
      });
    } finally {
      setUploadingCover(false);
    }
  };

  const handleBatchDownload = async () => {
    setBatchDownloading(true);
    try {
      await onDownloadAll();
    } finally {
      setBatchDownloading(false);
    }
  };

  const handleShare = async () => {
    const shareData = {
      title: cleanTitle,
      text: `Lendo ${cleanTitle} no Akasha.`,
    };
    if (navigator.share) {
      try {
        await navigator.share(shareData);
      } catch {
        // Cancelado pelo usuário
      }
    }
  };

  const statusLabel =
    meta?.status === 'COMPLETO'
      ? 'Concluído'
      : meta?.status === 'CLÁSSICO'
        ? 'Clássico'
        : meta?.status === 'BLACK LABEL'
          ? 'Black Label'
          : 'Em andamento';

  return (
    <div className="min-h-screen bg-[#0A0B0E] pb-28">
      {/* Header minimalista */}
      <header className="sticky top-0 z-30 border-b border-white/[0.07] bg-[#0A0B0E]/85 backdrop-blur-xl pt-safe">
        <div className="mx-auto flex max-w-4xl items-center justify-between px-4 py-3 sm:px-6">
          <div className="flex min-w-0 items-center gap-2.5">
            <button
              type="button"
              onClick={onBack}
              aria-label="Voltar"
              className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-[#D1D5DB] transition hover:bg-white/[0.06] hover:text-white"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
            <span className="truncate text-sm font-medium text-[#8E939E]">
              {series.publisherName}
            </span>
          </div>

          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => void handleShare()}
              aria-label="Compartilhar"
              className="flex h-9 w-9 items-center justify-center rounded-full text-[#8E939E] transition hover:bg-white/[0.06] hover:text-white"
            >
              <Share2 className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={onOpenProfile}
              aria-label="Conta"
              className="flex h-9 w-9 items-center justify-center rounded-full border border-white/[0.08] bg-white/[0.03] text-[#8E939E] transition hover:border-white/15 hover:text-white"
            >
              <User className="h-4 w-4" />
            </button>
          </div>
        </div>
      </header>

      {/* Hero com backdrop atmosférico da própria capa */}
      <div className="relative overflow-hidden border-b border-white/[0.06]">
        {series.coverUrl && (
          <div className="pointer-events-none absolute inset-0 overflow-hidden">
            <img
              src={series.coverUrl}
              alt=""
              aria-hidden="true"
              className="h-full w-full scale-125 object-cover opacity-20 blur-3xl saturate-125"
            />
            <div className="absolute inset-0 bg-gradient-to-b from-[#0A0B0E]/60 via-[#0A0B0E]/85 to-[#0A0B0E]" />
          </div>
        )}

        <div className="relative mx-auto flex max-w-4xl flex-col items-center gap-6 px-4 pb-8 pt-7 text-center sm:flex-row sm:items-end sm:gap-8 sm:px-6 sm:pb-10 sm:pt-10 sm:text-left">
          <div className="flex flex-col items-center gap-2">
            <div className="h-[246px] w-[168px] shrink-0 overflow-hidden rounded-xl bg-[#13151A] shadow-2xl ring-1 ring-white/15 sm:h-[268px] sm:w-[182px]">
              {series.coverUrl ? (
                <img
                  src={series.coverUrl}
                  alt={cleanTitle}
                  className="h-full w-full object-cover"
                />
              ) : (
                <div className="flex h-full w-full items-center justify-center p-4 text-center text-xs text-[#6E737E]">
                  Sem capa
                </div>
              )}
            </div>

            <input
              ref={coverInputRef}
              type="file"
              accept="image/jpeg,image/png,image/webp"
              onChange={(e) => void handleCoverFileSelected(e)}
              className="hidden"
            />
            <button
              type="button"
              disabled={uploadingCover}
              onClick={() => coverInputRef.current?.click()}
              className="text-[11px] font-medium text-[#8E939E] transition hover:text-[#F4F4F6] disabled:opacity-50"
            >
              {uploadingCover ? 'Salvando capa...' : 'Alterar capa'}
            </button>
            {coverFeedback && (
              <p
                className={`max-w-[200px] text-center text-[10px] leading-snug ${
                  coverFeedback.type === 'success'
                    ? 'text-emerald-400'
                    : 'text-red-400'
                }`}
              >
                {coverFeedback.message}
              </p>
            )}
          </div>

          <div className="flex min-w-0 flex-1 flex-col items-center sm:items-start">
            <p className="text-[11px] font-medium uppercase tracking-[0.14em] text-[#E5A93C]">
              {series.publisherName}
              {meta?.imprint_badge &&
              meta.imprint_badge.toUpperCase() !==
                series.publisherName.toUpperCase()
                ? ` · ${meta.imprint_badge}`
                : ''}
            </p>

            <h1
              className="mt-1.5 text-2xl font-semibold leading-tight tracking-tight text-[#F4F4F6] sm:text-4xl"
              style={{ fontFamily: 'var(--font-serif)' }}
            >
              {cleanTitle}
            </h1>

            <p className="mt-1.5 text-xs font-medium text-[#A1A6B2] sm:text-sm">
              {meta?.authors || 'Equipe Criativa'}
            </p>

            {/* Metadados editoriais limpos */}
            <div className="mt-4 flex flex-wrap items-center justify-center gap-x-2.5 gap-y-1.5 text-xs text-[#8E939E] sm:justify-start">
              <span>{meta?.release_period || 'Série Regular'}</span>
              <span>·</span>
              <span>{issues.length || series.issuesCount} edições</span>
              <span>·</span>
              <span className="text-[#D1D5DB]">{statusLabel}</span>
            </div>

            {meta?.genres && meta.genres.length > 0 && (
              <div className="mt-3 flex flex-wrap items-center justify-center gap-1.5 sm:justify-start">
                {meta.genres.map((genre) => (
                  <span
                    key={genre}
                    className="rounded-md border border-white/[0.08] bg-white/[0.04] px-2.5 py-0.5 text-[11px] font-medium text-[#B4B9C4]"
                  >
                    {genre}
                  </span>
                ))}
              </div>
            )}

            {/* Ações principais */}
            <div className="mt-6 flex w-full flex-col gap-2.5 sm:w-auto sm:flex-row sm:items-center">
              <button
                type="button"
                disabled={!primaryIssue}
                onClick={() => primaryIssue && onOpenIssue(primaryIssue.issue)}
                className="flex items-center justify-center gap-2 rounded-xl bg-[#F4F4F6] px-6 py-3 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white active:scale-[0.98] disabled:opacity-40"
              >
                <Play className="h-3.5 w-3.5 fill-current" />
                {primaryIssue
                  ? primaryIssue.isContinue
                    ? `Continuar edição #${primaryIssue.issue.issueNumber}`
                    : `Começar leitura · #${primaryIssue.issue.issueNumber}`
                  : 'Nenhuma edição disponível'}
              </button>

              <div className="grid grid-cols-2 gap-2.5 sm:flex">
                <button
                  type="button"
                  onClick={onToggleCollection}
                  className={`flex items-center justify-center gap-1.5 rounded-xl border px-4 py-3 text-xs font-medium transition ${
                    inCollection
                      ? 'border-[#E5A93C]/40 bg-[#E5A93C]/10 text-[#E5A93C]'
                      : 'border-white/10 bg-white/[0.04] text-[#D1D5DB] hover:border-white/20 hover:bg-white/[0.08]'
                  }`}
                >
                  <Bookmark
                    className={`h-3.5 w-3.5 ${inCollection ? 'fill-[#E5A93C]' : ''}`}
                  />
                  {inCollection ? 'Na coleção' : 'Salvar'}
                </button>

                <button
                  type="button"
                  onClick={() => void handleBatchDownload()}
                  disabled={batchDownloading || issues.length === 0}
                  className="flex items-center justify-center gap-1.5 rounded-xl border border-white/10 bg-white/[0.04] px-4 py-3 text-xs font-medium text-[#D1D5DB] transition hover:border-white/20 hover:bg-white/[0.08] disabled:opacity-50"
                >
                  {batchDownloading ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <Download className="h-3.5 w-3.5" />
                  )}
                  {batchDownloading ? 'Baixando...' : 'Baixar tudo'}
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* Corpo: Sinopse + Lista de Edições */}
      <div className="mx-auto max-w-4xl space-y-9 px-4 pt-7 sm:px-6">
        {/* Sinopse */}
        <section className="border-b border-white/[0.07] pb-7">
          <div className="mb-3 flex items-center justify-between gap-2">
            <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
              Sinopse
            </h2>

            <button
              type="button"
              onClick={() => void handleRefreshAiClick()}
              disabled={refreshingAi}
              className="inline-flex items-center gap-1.5 rounded-lg border border-white/[0.08] bg-white/[0.03] px-2.5 py-1 text-[11px] font-medium text-[#8E939E] transition hover:border-white/15 hover:text-[#F4F4F6] disabled:opacity-50"
            >
              {refreshingAi ? (
                <Loader2 className="h-3 w-3 animate-spin" />
              ) : (
                <RefreshCw className="h-3 w-3" />
              )}
              {refreshingAi ? 'Atualizando...' : 'Atualizar'}
            </button>
          </div>

          <p
            className={`text-[13.5px] leading-[1.7] text-[#B4B9C4] ${
              synopsisExpanded ? '' : 'line-clamp-4'
            }`}
          >
            {meta?.synopsis ||
              'Sinopse indisponível. Clique em "Atualizar" para buscar os metadados desta obra.'}
          </p>

          <button
            type="button"
            onClick={() => setSynopsisExpanded((prev) => !prev)}
            className="mt-2.5 inline-flex items-center gap-1 text-xs font-medium text-[#8E939E] transition hover:text-[#F4F4F6]"
          >
            {synopsisExpanded ? 'Mostrar menos' : 'Ler mais'}
            {synopsisExpanded ? (
              <ChevronUp className="h-3.5 w-3.5" />
            ) : (
              <ChevronDown className="h-3.5 w-3.5" />
            )}
          </button>

          {aiFeedback && (
            <p
              className={`mt-3 rounded-xl px-3 py-2 text-xs font-medium ${
                aiFeedback.type === 'success'
                  ? 'border border-emerald-500/25 bg-emerald-500/10 text-emerald-400'
                  : 'border border-red-500/25 bg-red-500/10 text-red-400'
              }`}
            >
              {aiFeedback.message}
            </p>
          )}
        </section>

        {/* Capítulos & Edições */}
        <section className="space-y-4">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex items-baseline gap-2.5">
              <h2 className="text-[15px] font-semibold tracking-tight text-[#F4F4F6]">
                Edições
              </h2>
              <span className="text-xs text-[#6E737E]">
                {issues.length}{' '}
                {issues.length === 1 ? 'disponível' : 'disponíveis'}
              </span>
            </div>

            <div className="inline-flex rounded-full border border-white/[0.08] bg-[#13151A] p-0.5 self-start">
              {(
                [
                  { id: 'all', label: 'Todas' },
                  { id: 'collected', label: 'Encadernados' },
                  { id: 'extra', label: 'Extras' },
                ] as const
              ).map((t) => (
                <button
                  key={t.id}
                  type="button"
                  onClick={() => setIssueTab(t.id)}
                  className={`rounded-full px-3.5 py-1 text-[11px] font-medium transition ${
                    issueTab === t.id
                      ? 'bg-white/[0.12] text-[#F4F4F6]'
                      : 'text-[#8E939E] hover:text-[#F4F4F6]'
                  }`}
                >
                  {t.label}
                </button>
              ))}
            </div>
          </div>

          {loadingIssues ? (
            <div className="flex items-center justify-center py-12 text-xs text-[#8E939E]">
              <Loader2 className="mr-2 h-4 w-4 animate-spin" />
              Carregando edições...
            </div>
          ) : filteredIssues.length === 0 ? (
            <div className="rounded-xl border border-white/[0.07] bg-[#13151A] p-8 text-center text-xs text-[#8E939E]">
              Nenhuma edição nesta categoria.
            </div>
          ) : (
            <div className="divide-y divide-white/[0.06] overflow-hidden rounded-2xl border border-white/[0.07] bg-[#13151A]">
              {filteredIssues.map((issue) => {
                const progress = progressMap.get(issue.id);
                const isRead = Boolean(progress?.is_completed);
                const isInProgress = Boolean(
                  progress && !progress.is_completed && progress.percentage > 0
                );
                const isOffline = offlineIssueIds.has(issue.id);
                const dl = downloads[issue.id];
                const isDownloading = dl?.status === 'downloading';

                return (
                  <div
                    key={issue.id}
                    className="p-3.5 transition hover:bg-white/[0.025]"
                  >
                    <div className="flex items-center gap-3.5">
                      <button
                        type="button"
                        onClick={() => onOpenIssue(issue)}
                        className="relative h-[64px] w-[46px] shrink-0 overflow-hidden rounded-lg bg-[#0A0B0E] ring-1 ring-white/[0.08]"
                      >
                        {(issue.coverUrl || series.coverUrl) && (
                          <img
                            src={issue.coverUrl || series.coverUrl}
                            alt={issue.title}
                            className={`h-full w-full object-cover ${
                              isRead ? 'opacity-50' : ''
                            }`}
                          />
                        )}
                        {isRead && (
                          <span className="absolute inset-0 flex items-center justify-center bg-black/35">
                            <Check className="h-4 w-4 text-white stroke-[2.5]" />
                          </span>
                        )}
                      </button>

                      <button
                        type="button"
                        onClick={() => onOpenIssue(issue)}
                        className="min-w-0 flex-1 text-left"
                      >
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="text-[11px] font-medium text-[#8E939E]">
                            #{String(issue.issueNumber).padStart(2, '0')}
                          </span>

                          {isRead && (
                            <span className="text-[10px] font-medium text-[#6E737E]">
                              Lida
                            </span>
                          )}

                          {isInProgress && progress && (
                            <span className="text-[10px] font-semibold text-[#E5A93C]">
                              {Math.round(progress.percentage)}%
                            </span>
                          )}

                          {isOffline && (
                            <span className="inline-flex items-center gap-1 text-[10px] font-medium text-emerald-400">
                              <Lock className="h-2.5 w-2.5" />
                              Offline
                            </span>
                          )}
                        </div>

                        <p className="mt-0.5 truncate text-[13.5px] font-medium text-[#F4F4F6]">
                          {issue.title}
                        </p>

                        <p className="mt-0.5 text-[11px] text-[#6E737E]">
                          {progress?.total_pages || issue.pageCount || '—'} págs
                          {isInProgress ? ' · Em leitura' : ''}
                        </p>
                      </button>

                      <div className="flex items-center gap-1.5">
                        {isInProgress ? (
                          <button
                            type="button"
                            onClick={() => onOpenIssue(issue)}
                            aria-label="Continuar edição"
                            className="flex h-9 w-9 items-center justify-center rounded-full bg-[#F4F4F6] text-[#0A0B0E] transition hover:bg-white"
                          >
                            <Play className="h-3.5 w-3.5 fill-current" />
                          </button>
                        ) : isRead ? (
                          <button
                            type="button"
                            onClick={() => onOpenIssue(issue)}
                            aria-label="Reler edição"
                            className="flex h-9 w-9 items-center justify-center rounded-full border border-white/10 bg-white/[0.04] text-[#8E939E] transition hover:text-white"
                          >
                            <RotateCcw className="h-3.5 w-3.5" />
                          </button>
                        ) : (
                          <button
                            type="button"
                            disabled={isDownloading}
                            onClick={() =>
                              isOffline
                                ? onOpenIssue(issue)
                                : void onDownloadIssue(issue)
                            }
                            aria-label={
                              isOffline ? 'Abrir edição offline' : 'Baixar edição'
                            }
                            className={`flex h-9 w-9 items-center justify-center rounded-full border transition ${
                              isOffline
                                ? 'border-emerald-500/25 bg-emerald-500/10 text-emerald-400 hover:bg-emerald-500/20'
                                : 'border-white/10 bg-white/[0.04] text-[#B4B9C4] hover:border-white/20 hover:text-white'
                            }`}
                          >
                            {isDownloading ? (
                              <Loader2 className="h-3.5 w-3.5 animate-spin" />
                            ) : isOffline ? (
                              <Play className="h-3.5 w-3.5 fill-current" />
                            ) : (
                              <Download className="h-3.5 w-3.5" />
                            )}
                          </button>
                        )}
                      </div>
                    </div>

                    {isDownloading && dl && (
                      <div className="mt-2.5">
                        <div className="mb-1 flex justify-between text-[10px] font-medium text-[#8E939E]">
                          <span>Baixando e criptografando...</span>
                          <span>{dl.percentage}%</span>
                        </div>
                        <div className="h-1 w-full overflow-hidden rounded-full bg-white/[0.08]">
                          <div
                            className="h-full rounded-full bg-[#E5A93C] transition-all"
                            style={{ width: `${dl.percentage}%` }}
                          />
                        </div>
                      </div>
                    )}

                    {dl?.status === 'error' && dl.errorMessage && (
                      <p className="mt-2 rounded-lg border border-amber-500/25 bg-amber-500/10 px-2.5 py-1.5 text-[11px] text-amber-300">
                        {dl.errorMessage}
                      </p>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
