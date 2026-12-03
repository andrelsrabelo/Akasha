import { useCallback, useEffect, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { ScreenOrientation } from '@capacitor/screen-orientation';
import { StatusBar } from '@capacitor/status-bar';
import {
  ArrowLeft,
  ArrowUpDown,
  Bookmark,
  BookOpen,
  ChevronLeft,
  ChevronRight,
  Clock,
  Focus,
  Images,
  Loader2,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Square,
  Sun,
} from 'lucide-react';
import { openComicBlob, type ParsedComicBook } from '../services/cbzParser';
import { googleDriveService } from '../services/googleDriveService';
import { localLibraryService } from '../services/localLibraryService';
import { offlineStorage } from '../services/offlineStorage';
import type {
  ComicIssue,
  DownloadProgress,
  ReaderMode,
  Series,
} from '../types/comic';

interface ReaderScreenProps {
  series: Series;
  issue: ComicIssue;
  initialPage: number;
  onClose: () => void;
  onProgressChange: (currentPage: number, totalPages: number) => void;
}

export function ReaderScreen({
  series,
  issue,
  initialPage,
  onClose,
  onProgressChange,
}: ReaderScreenProps) {
  const [book, setBook] = useState<ParsedComicBook | null>(null);
  const [totalPages, setTotalPages] = useState<number>(issue.pageCount ?? 1);
  const [currentPage, setCurrentPage] = useState<number>(Math.max(1, initialPage));
  const [pageUrls, setPageUrls] = useState<Record<number, string>>({});
  const [loading, setLoading] = useState(true);
  const [downloadState, setDownloadState] = useState<DownloadProgress | null>(null);
  const [error, setError] = useState<string | null>(null);

  // Controles do Leitor (fiéis ao print 4)
  const [showHud, setShowHud] = useState(true);
  const [readerMode, setReaderMode] = useState<ReaderMode>('single');
  const [brightness, setBrightness] = useState(100);
  const [showBrightnessSlider, setShowBrightnessSlider] = useState(false);
  const [orientation, setOrientation] = useState<'portrait' | 'landscape'>('portrait');
  const [immersive, setImmersive] = useState(false);
  const [zoom, setZoom] = useState(1);
  const [bookmarked, setBookmarked] = useState(false);
  const [clockText, setClockText] = useState(() =>
    new Date().toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })
  );

  const touchStartXRef = useRef<number | null>(null);
  const lastTapRef = useRef<number>(0);
  const webtoonRefs = useRef<Record<number, HTMLDivElement | null>>({});

  const seriesTitle = series.metadata?.clean_title ?? series.folderName;

  // Relógio na barra inferior
  useEffect(() => {
    const id = window.setInterval(() => {
      setClockText(
        new Date().toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })
      );
    }, 30000);
    return () => window.clearInterval(id);
  }, []);

  // Carrega o arquivo .cbz/.zip/.pdf (do cache offline ou baixa com ReadableStream)
  useEffect(() => {
    let cancelled = false;
    let activeBook: ParsedComicBook | null = null;

    async function loadComic() {
      setLoading(true);
      setError(null);
      try {
        const blob =
          issue.sourceType === 'local'
            ? await localLibraryService.readIssueBlob(issue)
            : await googleDriveService.downloadIssue(
                issue,
                seriesTitle,
                (progress) => {
                  if (!cancelled) setDownloadState(progress);
                }
              );

        if (cancelled) return;
        const comicFileType =
          issue.fileType === 'pdf'
            ? 'pdf'
            : issue.fileType === 'zip'
              ? 'zip'
              : 'cbz';
        const parsed = await openComicBlob(blob, comicFileType);
        if (cancelled) {
          parsed.dispose();
          return;
        }
        activeBook = parsed;
        setBook(parsed);
        setTotalPages(parsed.totalPages);
        setCurrentPage((prev) => Math.max(1, Math.min(prev, parsed.totalPages)));
      } catch (err) {
        if (!cancelled) {
          setError(
            err instanceof Error ? err.message : 'Erro ao abrir arquivo da edição.'
          );
        }
      } finally {
        if (!cancelled) setLoading(false);
      }
    }

    void loadComic();

    return () => {
      cancelled = true;
      activeBook?.dispose();
    };
  }, [issue, seriesTitle]);

  // Carrega página atual + pré-carrega anterior e próxima
  useEffect(() => {
    if (!book) return;
    let cancelled = false;

    const indicesToLoad =
      readerMode === 'webtoon'
        ? Array.from({ length: Math.min(book.totalPages, currentPage + 3) }, (_, i) => i)
        : readerMode === 'double'
          ? [currentPage - 1, currentPage]
          : [currentPage - 1];

    book.preloadAround(currentPage - 1);

    async function ensurePages() {
      const updates: Record<number, string> = {};
      for (const idx of indicesToLoad) {
        if (idx >= 0 && idx < book!.totalPages && !pageUrls[idx]) {
          try {
            updates[idx] = await book!.getPageUrl(idx);
          } catch {
            // Ignora falha pontual
          }
        }
      }
      if (!cancelled && Object.keys(updates).length > 0) {
        setPageUrls((prev) => ({ ...prev, ...updates }));
      }
    }

    void ensurePages();
    return () => {
      cancelled = true;
    };
  }, [book, currentPage, readerMode, pageUrls]);

  // Sincroniza progresso e registra páginas lidas na semana
  useEffect(() => {
    if (!book || totalPages <= 0) return;
    onProgressChange(currentPage, totalPages);
    void offlineStorage.recordPageRead(1);
  }, [book, currentPage, totalPages, onProgressChange]);

  // Limpa modo imersivo / orientação ao sair
  useEffect(() => {
    return () => {
      if (Capacitor.isNativePlatform()) {
        void StatusBar.show().catch(() => {});
        void ScreenOrientation.unlock().catch(() => {});
      }
      if (document.fullscreenElement) {
        void document.exitFullscreen().catch(() => {});
      }
    };
  }, []);

  const goToPage = useCallback(
    (next: number) => {
      const clamped = Math.max(1, Math.min(next, totalPages));
      setCurrentPage(clamped);
      setZoom(1);
      if (readerMode === 'webtoon') {
        webtoonRefs.current[clamped - 1]?.scrollIntoView({ behavior: 'smooth' });
      }
    },
    [totalPages, readerMode]
  );

  const stepPage = useCallback(
    (delta: number) => {
      const step = readerMode === 'double' ? delta * 2 : delta;
      goToPage(currentPage + step);
    },
    [currentPage, goToPage, readerMode]
  );

  // Atalhos de teclado (desktop)
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'ArrowRight' || e.key === ' ') stepPage(1);
      else if (e.key === 'ArrowLeft') stepPage(-1);
      else if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [stepPage, onClose]);

  const toggleOrientation = async () => {
    const next = orientation === 'portrait' ? 'landscape' : 'portrait';
    setOrientation(next);
    if (Capacitor.isNativePlatform()) {
      try {
        await ScreenOrientation.lock({
          orientation: next === 'portrait' ? 'portrait' : 'landscape',
        });
      } catch {
        // Ignora se dispositivo não suportar lock
      }
    }
  };

  const toggleImmersive = async () => {
    const next = !immersive;
    setImmersive(next);
    if (next) setShowHud(false);

    if (Capacitor.isNativePlatform()) {
      try {
        if (next) await StatusBar.hide();
        else await StatusBar.show();
      } catch {
        // Ignora
      }
    } else {
      try {
        if (next && !document.fullscreenElement) {
          await document.documentElement.requestFullscreen();
        } else if (!next && document.fullscreenElement) {
          await document.exitFullscreen();
        }
      } catch {
        // Ignora
      }
    }
  };

  // Gestos touch: toque nas bordas muda página, toque no centro alterna HUD, duplo toque faz zoom
  const handleCanvasClick = (e: React.MouseEvent<HTMLDivElement>) => {
    const now = Date.now();
    if (now - lastTapRef.current < 260) {
      setZoom((prev) => (prev > 1 ? 1 : 1.75));
      lastTapRef.current = 0;
      return;
    }
    lastTapRef.current = now;

    if (readerMode === 'webtoon') {
      setShowHud((prev) => !prev);
      return;
    }

    const rect = e.currentTarget.getBoundingClientRect();
    const relX = (e.clientX - rect.left) / rect.width;
    if (relX < 0.25) {
      stepPage(-1);
    } else if (relX > 0.75) {
      stepPage(1);
    } else {
      setShowHud((prev) => !prev);
    }
  };

  const handleTouchStart = (e: React.TouchEvent<HTMLDivElement>) => {
    if (e.touches.length === 1) {
      touchStartXRef.current = e.touches[0].clientX;
    }
  };

  const handleTouchEnd = (e: React.TouchEvent<HTMLDivElement>) => {
    if (readerMode === 'webtoon' || zoom > 1 || touchStartXRef.current === null) {
      touchStartXRef.current = null;
      return;
    }
    const endX = e.changedTouches[0]?.clientX ?? touchStartXRef.current;
    const diff = touchStartXRef.current - endX;
    touchStartXRef.current = null;

    if (Math.abs(diff) > 55) {
      stepPage(diff > 0 ? 1 : -1);
    }
  };

  const percentRead = Math.round((currentPage / Math.max(1, totalPages)) * 100);
  const currentUrl = pageUrls[currentPage - 1];
  const secondUrl = readerMode === 'double' ? pageUrls[currentPage] : undefined;

  return (
    <div className="fixed inset-0 z-50 flex flex-col bg-[#08090B] text-white select-none">
      {/* Área principal de leitura */}
      <div
        onClick={handleCanvasClick}
        onTouchStart={handleTouchStart}
        onTouchEnd={handleTouchEnd}
        className={`relative flex-1 overflow-auto ${
          readerMode === 'webtoon'
            ? 'bg-[#08090B]'
            : 'flex items-center justify-center'
        }`}
        style={{ filter: `brightness(${brightness}%)` }}
      >
        {loading ? (
          <div className="flex h-full flex-col items-center justify-center gap-3 px-6 text-center">
            <Loader2 className="h-8 w-8 animate-spin text-[#FACC15]" />
            <p className="text-sm font-bold text-white">
              Preparando {issue.title}...
            </p>
            {downloadState && downloadState.status === 'downloading' && (
              <div className="w-56 space-y-1.5">
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-[#23272F]">
                  <div
                    className="h-full rounded-full bg-[#FACC15] transition-all"
                    style={{ width: `${downloadState.percentage}%` }}
                  />
                </div>
                <p className="text-[11px] text-[#9CA3AF]">
                  Baixando edição ({downloadState.percentage}%)
                </p>
              </div>
            )}
          </div>
        ) : error ? (
          <div className="flex h-full flex-col items-center justify-center gap-3 px-6 text-center">
            <p className="text-sm font-bold text-[#EC4899]">{error}</p>
            <button
              type="button"
              onClick={onClose}
              className="rounded-xl bg-[#FACC15] px-4 py-2 text-xs font-extrabold text-[#0E1013]"
            >
              Voltar para a obra
            </button>
          </div>
        ) : readerMode === 'webtoon' ? (
          <div className="mx-auto flex max-w-2xl flex-col items-center gap-1 pb-24 pt-16">
            {Array.from({ length: totalPages }, (_, idx) => {
              const url = pageUrls[idx];
              return (
                <div
                  key={idx}
                  ref={(el) => {
                    webtoonRefs.current[idx] = el;
                  }}
                  onMouseEnter={() => setCurrentPage(idx + 1)}
                  className="w-full"
                >
                  {url ? (
                    <img
                      src={url}
                      alt={`Página ${idx + 1}`}
                      loading="lazy"
                      className="w-full object-contain"
                    />
                  ) : (
                    <div className="flex h-[520px] w-full items-center justify-center bg-[#181B20] text-xs text-[#9CA3AF]">
                      Carregando página {idx + 1}...
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        ) : (
          <div
            className="flex h-full w-full items-center justify-center p-2 transition-transform duration-200"
            style={{
              transform: `scale(${readerMode === 'panel' ? Math.max(zoom, 1.18) : zoom})`,
              transformOrigin: 'center center',
            }}
          >
            {currentUrl ? (
              <div
                className={`flex max-h-full max-w-full items-center justify-center ${
                  readerMode === 'double' ? 'gap-1' : ''
                }`}
              >
                <img
                  src={currentUrl}
                  alt={`Página ${currentPage}`}
                  className={`max-h-[94vh] rounded-sm object-contain shadow-2xl ${
                    readerMode === 'double' ? 'max-w-[49vw]' : 'max-w-full'
                  }`}
                />
                {readerMode === 'double' && secondUrl && (
                  <img
                    src={secondUrl}
                    alt={`Página ${currentPage + 1}`}
                    className="max-h-[94vh] max-w-[49vw] rounded-sm object-contain shadow-2xl"
                  />
                )}
              </div>
            ) : (
              <Loader2 className="h-7 w-7 animate-spin text-[#FACC15]" />
            )}
          </div>
        )}
      </div>

      {/* BARRA SUPERIOR FLUTUANTE */}
      <div
        className={`pointer-events-none fixed left-0 right-0 top-0 z-50 px-3 pt-3 transition-all duration-200 pt-safe ${
          showHud ? 'translate-y-0 opacity-100' : '-translate-y-6 opacity-0'
        }`}
      >
        <div className="pointer-events-auto mx-auto flex max-w-md items-center justify-between gap-2 rounded-2xl border border-[#23272F] bg-[#181B20]/95 px-3 py-2.5 shadow-2xl backdrop-blur-xl">
          <div className="flex min-w-0 items-center gap-2.5">
            <button
              type="button"
              onClick={onClose}
              aria-label="Fechar leitor"
              className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl text-white hover:bg-[#23272F]"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
            <div className="min-w-0">
              <h2 className="truncate text-sm font-extrabold text-white">
                {seriesTitle}
              </h2>
              <p className="flex items-center gap-1.5 text-[11px] font-medium text-[#9CA3AF]">
                <span className="h-1.5 w-1.5 rounded-full bg-[#FACC15]" />
                Página {currentPage} de {totalPages}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => setBookmarked((b) => !b)}
              aria-label="Marcar página"
              className={`flex h-9 w-9 items-center justify-center rounded-xl border transition ${
                bookmarked
                  ? 'border-[#FACC15]/50 bg-[#FACC15]/15 text-[#FACC15]'
                  : 'border-[#23272F] bg-[#0E1013] text-white'
              }`}
            >
              <Bookmark className={`h-4 w-4 ${bookmarked ? 'fill-[#FACC15]' : ''}`} />
            </button>
            <button
              type="button"
              onClick={() => setShowBrightnessSlider((s) => !s)}
              aria-label="Ajustar brilho"
              className={`flex h-9 w-9 items-center justify-center rounded-xl border transition ${
                showBrightnessSlider
                  ? 'border-[#FACC15]/50 bg-[#FACC15]/15 text-[#FACC15]'
                  : 'border-[#23272F] bg-[#0E1013] text-white'
              }`}
            >
              <Sun className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={() => setZoom((z) => (z > 1 ? 1 : 1.5))}
              aria-label="Ajustes de visualização"
              className="flex h-9 w-9 items-center justify-center rounded-xl border border-[#23272F] bg-[#0E1013] text-white"
            >
              <SlidersHorizontal className="h-4 w-4" />
            </button>
          </div>
        </div>
      </div>

      {/* PAINEL INFERIOR FLUTUANTE */}
      <div
        className={`pointer-events-none fixed bottom-0 left-0 right-0 z-50 px-3 pb-3 transition-all duration-200 pb-safe ${
          showHud ? 'translate-y-0 opacity-100' : 'translate-y-8 opacity-0'
        }`}
      >
        <div className="pointer-events-auto mx-auto max-w-md space-y-2.5">
          {/* Pílula do capítulo atual */}
          <div className="flex justify-center">
            <div className="inline-flex items-center gap-2 rounded-full border border-[#23272F] bg-[#0E1013]/90 px-3.5 py-1.5 text-[11px] font-bold text-white shadow-lg backdrop-blur-md">
              <Images className="h-3.5 w-3.5 text-[#FACC15]" />
              <span className="text-[#FACC15]">
                PG {String(currentPage).padStart(2, '0')}
              </span>
              <span className="text-[#9CA3AF]">•</span>
              <span className="max-w-[210px] truncate text-[#E5E7EB]">
                Capítulo: {issue.title}
              </span>
            </div>
          </div>

          {/* Controle de brilho inline quando aberto */}
          {showBrightnessSlider && (
            <div className="flex items-center gap-3 rounded-2xl border border-[#23272F] bg-[#181B20]/95 px-4 py-2.5 backdrop-blur-xl">
              <Sun className="h-4 w-4 text-[#FACC15]" />
              <input
                type="range"
                min={35}
                max={120}
                value={brightness}
                onChange={(e) => setBrightness(Number(e.target.value))}
                className="alexandria-slider flex-1"
                style={{
                  background: `linear-gradient(to right, #FACC15 ${((brightness - 35) / 85) * 100}%, #23272F ${((brightness - 35) / 85) * 100}%)`,
                }}
              />
              <span className="w-10 text-right text-xs font-bold text-white">
                {brightness}%
              </span>
            </div>
          )}

          {/* Card principal de controles do Leitor */}
          <div className="space-y-3.5 rounded-3xl border border-[#23272F] bg-[#181B20]/95 p-4 shadow-2xl backdrop-blur-xl">
            {/* Slider de páginas */}
            <div className="space-y-1.5">
              <div className="flex items-center gap-3">
                <button
                  type="button"
                  onClick={() => stepPage(-1)}
                  disabled={currentPage <= 1}
                  aria-label="Página anterior"
                  className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-[#23272F] text-white disabled:opacity-40"
                >
                  <ChevronLeft className="h-4 w-4" />
                </button>

                <input
                  type="range"
                  min={1}
                  max={Math.max(1, totalPages)}
                  value={currentPage}
                  onChange={(e) => goToPage(Number(e.target.value))}
                  aria-label="Selecionar página"
                  className="alexandria-slider flex-1"
                  style={{
                    background: `linear-gradient(to right, #FACC15 ${percentRead}%, #23272F ${percentRead}%)`,
                  }}
                />

                <button
                  type="button"
                  onClick={() => stepPage(1)}
                  disabled={currentPage >= totalPages}
                  aria-label="Próxima página"
                  className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-[#23272F] text-white disabled:opacity-40"
                >
                  <ChevronRight className="h-4 w-4" />
                </button>
              </div>

              <div className="flex items-center justify-between px-12 text-[11px] font-semibold">
                <span className="text-[#9CA3AF]">Pg 01</span>
                <span className="font-extrabold text-white">
                  {currentPage} / {totalPages}
                </span>
                <span className="text-[#9CA3AF]">
                  Pg {String(totalPages).padStart(2, '0')}
                </span>
              </div>
            </div>

            {/* Seletor de Modo de Leitura */}
            <div className="grid grid-cols-4 gap-1.5 rounded-2xl bg-[#0E1013] p-1">
              {(
                [
                  { id: 'panel', label: 'Painel', icon: Focus },
                  { id: 'single', label: 'Única', icon: Square },
                  { id: 'webtoon', label: 'Webtoon', icon: ArrowUpDown },
                  { id: 'double', label: 'Dupla', icon: BookOpen },
                ] as const
              ).map((m) => {
                const Icon = m.icon;
                const active = readerMode === m.id;
                return (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => setReaderMode(m.id)}
                    className={`flex flex-col items-center justify-center gap-1 rounded-xl py-2 text-[11px] font-bold transition ${
                      active
                        ? 'bg-[#FACC15] text-[#0E1013] shadow'
                        : 'text-[#9CA3AF] hover:text-white'
                    }`}
                  >
                    <Icon className="h-4 w-4" />
                    <span>{m.label}</span>
                  </button>
                );
              })}
            </div>

            {/* Ações rápidas: Brilho %, Retrato/Paisagem, Modo Imersivo */}
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setShowBrightnessSlider((s) => !s)}
                className="flex items-center justify-center gap-1.5 rounded-xl border border-[#23272F] bg-[#0E1013] px-3 py-2.5 text-xs font-bold text-white hover:border-[#FACC15]/40"
              >
                <Sun className="h-4 w-4 text-[#FACC15]" />
                <span>{brightness}%</span>
              </button>

              <button
                type="button"
                onClick={() => void toggleOrientation()}
                className="flex flex-1 items-center justify-center gap-1.5 rounded-xl border border-[#23272F] bg-[#0E1013] px-3 py-2.5 text-xs font-bold text-white hover:border-[#38BDF8]/40"
              >
                <Smartphone className="h-4 w-4 text-[#9CA3AF]" />
                <span>{orientation === 'portrait' ? 'Retrato' : 'Paisagem'}</span>
              </button>

              <button
                type="button"
                onClick={() => void toggleImmersive()}
                className={`flex flex-1 items-center justify-center gap-1.5 rounded-xl border px-3 py-2.5 text-xs font-extrabold transition ${
                  immersive
                    ? 'border-[#EC4899] bg-[#EC4899] text-white'
                    : 'border-[#EC4899]/40 bg-[#EC4899]/20 text-[#F9A8D4] hover:bg-[#EC4899]/30'
                }`}
              >
                <Sparkles className="h-4 w-4" />
                <span>Modo Imersivo</span>
              </button>
            </div>
          </div>

          {/* Barra inferior de status */}
          <div className="flex items-center justify-between rounded-xl bg-[#0E1013]/85 px-3.5 py-1.5 text-[10px] font-bold text-[#9CA3AF] backdrop-blur-md">
            <span className="flex items-center gap-1">
              <Clock className="h-3 w-3" />
              {clockText}
            </span>
            <span className="tracking-wider text-white">{percentRead}% LIDO</span>
            <span>{brightness}%</span>
          </div>
        </div>
      </div>
    </div>
  );
}
