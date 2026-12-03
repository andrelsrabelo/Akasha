import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ArrowLeft,
  Bookmark,
  ChevronLeft,
  ChevronRight,
  List,
  Loader2,
  Type,
  X,
} from 'lucide-react';
import { googleDriveService } from '../services/googleDriveService';
import { localLibraryService } from '../services/localLibraryService';
import { offlineStorage } from '../services/offlineStorage';
import { parseEbookBlob, type ParsedEbook } from '../services/ebookParser';
import type {
  ComicIssue,
  EbookAnnotation,
  HighlightColor,
  Series,
} from '../types/comic';

interface EbookReaderScreenProps {
  series: Series;
  issue: ComicIssue;
  initialChapter: number; // 1-indexed
  onClose: () => void;
  onProgressChange: (currentChapter: number, totalChapters: number) => void;
}

type EbookTheme = 'dark' | 'sepia' | 'light';
type EbookFont = 'serif' | 'sans';

interface PendingSelection {
  paragraphIndex: number;
  startOffset: number;
  endOffset: number;
  selectedText: string;
}

const THEME_STYLES: Record<
  EbookTheme,
  { bg: string; text: string; muted: string; surface: string; border: string }
> = {
  dark: {
    bg: 'bg-[#0A0B0E]',
    text: 'text-[#E5E7EB]',
    muted: 'text-[#8E939E]',
    surface: 'bg-[#13151A]',
    border: 'border-white/[0.08]',
  },
  sepia: {
    bg: 'bg-[#F5EEDB]',
    text: 'text-[#2B2419]',
    muted: 'text-[#6D5F49]',
    surface: 'bg-[#EAE0C8]',
    border: 'border-[#D4C6A8]',
  },
  light: {
    bg: 'bg-[#FAFAFA]',
    text: 'text-[#18181B]',
    muted: 'text-[#71717A]',
    surface: 'bg-[#F1F1F4]',
    border: 'border-black/10',
  },
};

const HIGHLIGHT_OPTIONS: Array<{
  id: HighlightColor;
  label: string;
  swatch: string;
  markDark: string;
  markLight: string;
  bar: string;
}> = [
  {
    id: 'amber',
    label: 'Âmbar',
    swatch: 'bg-[#E5A93C]',
    markDark: 'bg-[#E5A93C]/28 text-[#FEF3C7]',
    markLight: 'bg-[#FDE68A]/75 text-inherit',
    bar: 'bg-[#E5A93C]',
  },
  {
    id: 'emerald',
    label: 'Verde',
    swatch: 'bg-emerald-400',
    markDark: 'bg-emerald-500/25 text-emerald-100',
    markLight: 'bg-emerald-200/80 text-inherit',
    bar: 'bg-emerald-400',
  },
  {
    id: 'sky',
    label: 'Azul',
    swatch: 'bg-sky-400',
    markDark: 'bg-sky-500/25 text-sky-100',
    markLight: 'bg-sky-200/80 text-inherit',
    bar: 'bg-sky-400',
  },
  {
    id: 'rose',
    label: 'Rosa',
    swatch: 'bg-rose-400',
    markDark: 'bg-rose-500/25 text-rose-100',
    markLight: 'bg-rose-200/80 text-inherit',
    bar: 'bg-rose-400',
  },
];

function getHighlightStyle(color: HighlightColor, theme: EbookTheme): string {
  const opt =
    HIGHLIGHT_OPTIONS.find((o) => o.id === color) ?? HIGHLIGHT_OPTIONS[0];
  return theme === 'dark' ? opt.markDark : opt.markLight;
}

function getHighlightBar(color: HighlightColor): string {
  return (
    HIGHLIGHT_OPTIONS.find((o) => o.id === color)?.bar ??
    HIGHLIGHT_OPTIONS[0].bar
  );
}

/**
 * Calcula o offset de caracteres dentro de um parágrafo `<p>` mesmo quando
 * já existem elementos `<mark>` dentro dele.
 */
function getTextOffsetInElement(
  container: HTMLElement,
  targetNode: Node,
  targetOffset: number
): number {
  const range = document.createRange();
  range.setStart(container, 0);
  try {
    range.setEnd(targetNode, targetOffset);
  } catch {
    return 0;
  }
  return range.toString().length;
}

export function EbookReaderScreen({
  series,
  issue,
  initialChapter,
  onClose,
  onProgressChange,
}: EbookReaderScreenProps) {
  const [ebook, setEbook] = useState<ParsedEbook | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadNonce, setReloadNonce] = useState(0);
  const [chapterIndex, setChapterIndex] = useState(
    Math.max(0, initialChapter - 1)
  );
  const [theme, setTheme] = useState<EbookTheme>('dark');
  const [fontFamily, setFontFamily] = useState<EbookFont>('serif');
  const [fontSize, setFontSize] = useState(18);
  const [tocOpen, setTocOpen] = useState(false);
  const [settingsOpen, setSettingsOpen] = useState(false);

  // Marcações, anotações e marcadores
  const [annotations, setAnnotations] = useState<EbookAnnotation[]>([]);
  const [bookmarks, setBookmarks] = useState<number[]>([]);
  const [notesDrawerOpen, setNotesDrawerOpen] = useState(false);
  const [notesTab, setNotesTab] = useState<'highlights' | 'bookmarks'>('highlights');
  const [pendingSelection, setPendingSelection] = useState<PendingSelection | null>(null);
  const [copiedNotice, setCopiedNotice] = useState(false);

  // Modal de criar/editar anotação
  const [editingAnnotation, setEditingAnnotation] = useState<{
    existingId?: string;
    paragraphIndex: number;
    startOffset: number;
    endOffset: number;
    selectedText: string;
    color: HighlightColor;
    note: string;
  } | null>(null);

  const seriesTitle = series.metadata?.clean_title ?? series.folderName;

  useEffect(() => {
    let cancelled = false;

    const load = async () => {
      setLoading(true);
      setError(null);
      try {
        const [blob, savedAnnotations, savedBookmarks] = await Promise.all([
          issue.sourceType === 'local'
            ? localLibraryService.readIssueBlob(issue)
            : googleDriveService.downloadIssue(issue, seriesTitle),
          offlineStorage.getEbookAnnotations(issue.id),
          offlineStorage.getEbookBookmarks(issue.id),
        ]);

        const parsed = await parseEbookBlob(blob, issue.fileType, issue.title);
        if (cancelled) return;

        setAnnotations(savedAnnotations);
        setBookmarks(savedBookmarks);

        if (parsed.chapters.length === 0) {
          setError('Não foi possível extrair texto legível deste arquivo.');
        } else {
          setEbook(parsed);
          const safeIndex = Math.min(
            Math.max(0, initialChapter - 1),
            parsed.chapters.length - 1
          );
          setChapterIndex(safeIndex);
          onProgressChange(safeIndex + 1, parsed.chapters.length);
        }
      } catch (err) {
        if (!cancelled) {
          setError(
            err instanceof Error
              ? err.message
              : 'Erro ao abrir o arquivo do e-book.'
          );
        }
      } finally {
        if (!cancelled) setLoading(false);
      }
    };

    void load();
    return () => {
      cancelled = true;
    };
  }, [issue, seriesTitle, reloadNonce]);

  const handleForceRedownload = async () => {
    await offlineStorage.removeOfflineIssue(issue.id);
    setReloadNonce((n) => n + 1);
  };

  const totalChapters = ebook?.chapters.length ?? 0;
  const currentChapter = ebook?.chapters[chapterIndex];
  const styles = THEME_STYLES[theme];
  const isChapterBookmarked = bookmarks.includes(chapterIndex);

  const persistAnnotations = useCallback(
    async (next: EbookAnnotation[]) => {
      setAnnotations(next);
      await offlineStorage.saveEbookAnnotations(issue.id, next);
    },
    [issue.id]
  );

  const toggleChapterBookmark = async () => {
    const next = isChapterBookmarked
      ? bookmarks.filter((idx) => idx !== chapterIndex)
      : [...bookmarks, chapterIndex].sort((a, b) => a - b);
    setBookmarks(next);
    await offlineStorage.saveEbookBookmarks(issue.id, next);
  };

  const goToChapter = (nextIndex: number) => {
    if (!ebook) return;
    const clamped = Math.min(Math.max(0, nextIndex), ebook.chapters.length - 1);
    setChapterIndex(clamped);
    setTocOpen(false);
    setNotesDrawerOpen(false);
    setPendingSelection(null);
    window.scrollTo({ top: 0, behavior: 'smooth' });
    onProgressChange(clamped + 1, ebook.chapters.length);
  };

  // Detecta seleção de texto dentro de um parágrafo
  const handleTextSelection = () => {
    const sel = window.getSelection();
    if (!sel || sel.isCollapsed || sel.rangeCount === 0) {
      setPendingSelection(null);
      return;
    }

    const selectedText = sel.toString().replace(/\s+/g, ' ').trim();
    if (selectedText.length < 2) {
      setPendingSelection(null);
      return;
    }

    const range = sel.getRangeAt(0);
    const startEl =
      range.startContainer instanceof HTMLElement
        ? range.startContainer
        : range.startContainer.parentElement;
    const endEl =
      range.endContainer instanceof HTMLElement
        ? range.endContainer
        : range.endContainer.parentElement;

    const startPara = startEl?.closest<HTMLElement>('[data-paragraph-index]');
    const endPara = endEl?.closest<HTMLElement>('[data-paragraph-index]');

    if (!startPara || !endPara || startPara !== endPara) {
      setPendingSelection(null);
      return;
    }

    const paragraphIndex = Number(startPara.dataset.paragraphIndex);
    if (Number.isNaN(paragraphIndex)) {
      setPendingSelection(null);
      return;
    }

    const startOffset = getTextOffsetInElement(
      startPara,
      range.startContainer,
      range.startOffset
    );
    const endOffset = getTextOffsetInElement(
      startPara,
      range.endContainer,
      range.endOffset
    );

    if (endOffset <= startOffset) {
      setPendingSelection(null);
      return;
    }

    setPendingSelection({
      paragraphIndex,
      startOffset,
      endOffset,
      selectedText,
    });
  };

  const clearSelection = () => {
    setPendingSelection(null);
    window.getSelection()?.removeAllRanges();
  };

  const handleQuickHighlight = async (color: HighlightColor) => {
    if (!pendingSelection || !currentChapter) return;
    const now = new Date().toISOString();
    const record: EbookAnnotation = {
      id: `ann-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
      itemKey: issue.id,
      chapterIndex,
      chapterTitle: currentChapter.title,
      paragraphIndex: pendingSelection.paragraphIndex,
      selectedText: pendingSelection.selectedText,
      startOffset: pendingSelection.startOffset,
      endOffset: pendingSelection.endOffset,
      color,
      createdAt: now,
      updatedAt: now,
    };
    await persistAnnotations([record, ...annotations]);
    clearSelection();
  };

  const handleOpenNoteComposer = () => {
    if (!pendingSelection) return;
    setEditingAnnotation({
      paragraphIndex: pendingSelection.paragraphIndex,
      startOffset: pendingSelection.startOffset,
      endOffset: pendingSelection.endOffset,
      selectedText: pendingSelection.selectedText,
      color: 'amber',
      note: '',
    });
    clearSelection();
  };

  const handleSaveEditingAnnotation = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!editingAnnotation || !currentChapter) return;
    const now = new Date().toISOString();

    if (editingAnnotation.existingId) {
      const next = annotations.map((ann) =>
        ann.id === editingAnnotation.existingId
          ? {
              ...ann,
              color: editingAnnotation.color,
              note: editingAnnotation.note.trim() || undefined,
              updatedAt: now,
            }
          : ann
      );
      await persistAnnotations(next);
    } else {
      const record: EbookAnnotation = {
        id: `ann-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
        itemKey: issue.id,
        chapterIndex,
        chapterTitle: currentChapter.title,
        paragraphIndex: editingAnnotation.paragraphIndex,
        selectedText: editingAnnotation.selectedText,
        startOffset: editingAnnotation.startOffset,
        endOffset: editingAnnotation.endOffset,
        color: editingAnnotation.color,
        note: editingAnnotation.note.trim() || undefined,
        createdAt: now,
        updatedAt: now,
      };
      await persistAnnotations([record, ...annotations]);
    }

    setEditingAnnotation(null);
  };

  const handleDeleteAnnotation = async (id: string) => {
    const next = annotations.filter((ann) => ann.id !== id);
    await persistAnnotations(next);
    if (editingAnnotation?.existingId === id) {
      setEditingAnnotation(null);
    }
  };

  const handleCopyText = async (text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiedNotice(true);
      window.setTimeout(() => setCopiedNotice(false), 1800);
    } catch {
      // Ignora se clipboard não permitido
    }
    clearSelection();
  };

  const handleExportNotesMarkdown = () => {
    if (!ebook) return;
    const lines: string[] = [
      `# ${ebook.title || issue.title}`,
      ebook.author ? `*${ebook.author}*` : '',
      '',
    ];

    const sorted = [...annotations].sort(
      (a, b) =>
        a.chapterIndex - b.chapterIndex ||
        a.paragraphIndex - b.paragraphIndex ||
        a.startOffset - b.startOffset
    );

    for (const ann of sorted) {
      lines.push(`### ${ann.chapterTitle}`);
      lines.push(`> ${ann.selectedText}`);
      if (ann.note) {
        lines.push('');
        lines.push(ann.note);
      }
      lines.push('');
    }

    const mdBlob = new Blob([lines.join('\n')], {
      type: 'text/markdown;charset=utf-8',
    });
    const url = URL.createObjectURL(mdBlob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${(ebook.title || issue.title).replace(/[^a-zA-Z0-9À-ÿ _-]/g, '').trim() || 'notas'}.md`;
    a.click();
    URL.revokeObjectURL(url);
  };

  // Agrupa marcações do capítulo atual por parágrafo
  const chapterAnnotationsByParagraph = useMemo(() => {
    const map = new Map<number, EbookAnnotation[]>();
    for (const ann of annotations) {
      if (ann.chapterIndex !== chapterIndex) continue;
      const list = map.get(ann.paragraphIndex) ?? [];
      list.push(ann);
      map.set(ann.paragraphIndex, list);
    }
    for (const list of map.values()) {
      list.sort((a, b) => a.startOffset - b.startOffset);
    }
    return map;
  }, [annotations, chapterIndex]);

  const renderParagraphWithHighlights = (text: string, paraIdx: number) => {
    const list = chapterAnnotationsByParagraph.get(paraIdx);
    if (!list || list.length === 0) return text;

    const nodes: React.ReactNode[] = [];
    let cursor = 0;

    for (const ann of list) {
      const start = Math.max(cursor, Math.min(ann.startOffset, text.length));
      const end = Math.max(start, Math.min(ann.endOffset, text.length));
      if (end <= start) continue;

      if (start > cursor) {
        nodes.push(text.slice(cursor, start));
      }

      nodes.push(
        <mark
          key={ann.id}
          onClick={(e) => {
            e.stopPropagation();
            setEditingAnnotation({
              existingId: ann.id,
              paragraphIndex: ann.paragraphIndex,
              startOffset: ann.startOffset,
              endOffset: ann.endOffset,
              selectedText: ann.selectedText,
              color: ann.color,
              note: ann.note ?? '',
            });
          }}
          title={ann.note ? `Nota: ${ann.note}` : 'Clique para editar marcação ou adicionar nota'}
          className={`cursor-pointer rounded px-0.5 transition ${getHighlightStyle(
            ann.color,
            theme
          )} ${ann.note ? 'underline decoration-dotted underline-offset-4' : ''}`}
        >
          {text.slice(start, end)}
        </mark>
      );

      cursor = end;
    }

    if (cursor < text.length) {
      nodes.push(text.slice(cursor));
    }

    return nodes;
  };

  return (
    <div
      className={`min-h-screen transition-colors duration-200 ${styles.bg} ${styles.text}`}
    >
      {/* Barra superior */}
      <header
        className={`sticky top-0 z-30 border-b backdrop-blur-xl pt-safe ${styles.border} ${styles.bg}/90`}
      >
        <div className="mx-auto flex max-w-3xl items-center justify-between gap-2 px-4 py-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <button
              type="button"
              onClick={onClose}
              aria-label="Fechar leitor"
              className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-full transition hover:opacity-80 ${styles.surface}`}
            >
              <ArrowLeft className="h-4 w-4" />
            </button>
            <div className="min-w-0">
              <p className="truncate text-xs font-semibold">
                {ebook?.title || issue.title}
              </p>
              <p className={`truncate text-[11px] ${styles.muted}`}>
                {ebook?.author || series.publisherName} ·{' '}
                {issue.fileType.toUpperCase()}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => void toggleChapterBookmark()}
              aria-label={
                isChapterBookmarked ? 'Remover marcador' : 'Marcar capítulo'
              }
              className={`flex h-9 w-9 items-center justify-center rounded-full border transition ${
                isChapterBookmarked
                  ? 'border-[#E5A93C]/50 bg-[#E5A93C]/15 text-[#E5A93C]'
                  : `${styles.border} ${styles.surface}`
              }`}
            >
              <Bookmark
                className={`h-4 w-4 ${isChapterBookmarked ? 'fill-[#E5A93C]' : ''}`}
              />
            </button>

            <button
              type="button"
              onClick={() => {
                setNotesDrawerOpen((prev) => !prev);
                setTocOpen(false);
                setSettingsOpen(false);
              }}
              className={`flex h-9 items-center gap-1.5 rounded-full border px-3 text-xs font-medium transition ${styles.border} ${styles.surface}`}
            >
              <span>Notas</span>
              {annotations.length > 0 && (
                <span className="rounded-full bg-[#E5A93C]/20 px-1.5 py-0.2 text-[10px] font-semibold text-[#E5A93C]">
                  {annotations.length}
                </span>
              )}
            </button>

            <button
              type="button"
              onClick={() => {
                setSettingsOpen((prev) => !prev);
                setTocOpen(false);
                setNotesDrawerOpen(false);
              }}
              aria-label="Aparência do texto"
              className={`flex h-9 w-9 items-center justify-center rounded-full border ${styles.border} ${styles.surface}`}
            >
              <Type className="h-4 w-4" />
            </button>

            <button
              type="button"
              onClick={() => {
                setTocOpen((prev) => !prev);
                setSettingsOpen(false);
                setNotesDrawerOpen(false);
              }}
              aria-label="Sumário"
              className={`flex h-9 w-9 items-center justify-center rounded-full border ${styles.border} ${styles.surface}`}
            >
              <List className="h-4 w-4" />
            </button>
          </div>
        </div>

        {/* Painel de tipografia e tema */}
        {settingsOpen && (
          <div
            className={`border-t px-4 py-3.5 ${styles.border} ${styles.surface}`}
          >
            <div className="mx-auto flex max-w-3xl flex-wrap items-center justify-between gap-4">
              <div className="flex items-center gap-2">
                <span className={`text-[11px] font-medium ${styles.muted}`}>
                  Tema
                </span>
                {(
                  [
                    { id: 'dark', label: 'Escuro' },
                    { id: 'sepia', label: 'Sépia' },
                    { id: 'light', label: 'Claro' },
                  ] as const
                ).map((t) => (
                  <button
                    key={t.id}
                    type="button"
                    onClick={() => setTheme(t.id)}
                    className={`rounded-lg border px-2.5 py-1 text-xs font-medium ${
                      theme === t.id
                        ? 'border-[#E5A93C] bg-[#E5A93C]/15 text-[#E5A93C]'
                        : `${styles.border} ${styles.muted}`
                    }`}
                  >
                    {t.label}
                  </button>
                ))}
              </div>

              <div className="flex items-center gap-2">
                <span className={`text-[11px] font-medium ${styles.muted}`}>
                  Fonte
                </span>
                <button
                  type="button"
                  onClick={() => setFontFamily('serif')}
                  className={`rounded-lg border px-2.5 py-1 text-xs font-medium ${
                    fontFamily === 'serif'
                      ? 'border-[#E5A93C] bg-[#E5A93C]/15 text-[#E5A93C]'
                      : `${styles.border} ${styles.muted}`
                  }`}
                >
                  Serifa
                </button>
                <button
                  type="button"
                  onClick={() => setFontFamily('sans')}
                  className={`rounded-lg border px-2.5 py-1 text-xs font-medium ${
                    fontFamily === 'sans'
                      ? 'border-[#E5A93C] bg-[#E5A93C]/15 text-[#E5A93C]'
                      : `${styles.border} ${styles.muted}`
                  }`}
                >
                  Sem serifa
                </button>
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setFontSize((s) => Math.max(14, s - 2))}
                  className={`rounded-lg border px-2.5 py-1 text-xs font-semibold ${styles.border}`}
                >
                  A-
                </button>
                <span className="w-8 text-center text-xs font-medium">
                  {fontSize}
                </span>
                <button
                  type="button"
                  onClick={() => setFontSize((s) => Math.min(28, s + 2))}
                  className={`rounded-lg border px-2.5 py-1 text-xs font-semibold ${styles.border}`}
                >
                  A+
                </button>
              </div>
            </div>
          </div>
        )}
      </header>

      {/* Drawer de Sumário */}
      {tocOpen && ebook && (
        <div className="fixed inset-0 z-40 flex justify-end bg-black/60 backdrop-blur-sm">
          <div
            className={`flex h-full w-full max-w-xs flex-col border-l p-5 ${styles.border} ${styles.bg}`}
          >
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-sm font-semibold">
                Sumário ({totalChapters})
              </h2>
              <button
                type="button"
                onClick={() => setTocOpen(false)}
                className="rounded-full p-1 opacity-70 hover:opacity-100"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="flex-1 space-y-1 overflow-y-auto">
              {ebook.chapters.map((ch, idx) => (
                <button
                  key={ch.id}
                  type="button"
                  onClick={() => goToChapter(idx)}
                  className={`block w-full truncate rounded-lg px-3 py-2 text-left text-xs transition ${
                    idx === chapterIndex
                      ? 'bg-[#E5A93C]/15 font-semibold text-[#E5A93C]'
                      : `${styles.muted} hover:bg-white/5`
                  }`}
                >
                  {idx + 1}. {ch.title}
                </button>
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Drawer de Marcações, Anotações e Marcadores */}
      {notesDrawerOpen && ebook && (
        <div className="fixed inset-0 z-40 flex justify-end bg-black/60 backdrop-blur-sm">
          <div
            className={`flex h-full w-full max-w-sm flex-col border-l p-5 ${styles.border} ${styles.bg}`}
          >
            <div className="mb-4 flex items-center justify-between">
              <h2 className="text-sm font-semibold">Notas e Marcadores</h2>
              <button
                type="button"
                onClick={() => setNotesDrawerOpen(false)}
                className="rounded-full p-1 opacity-70 hover:opacity-100"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div
              className={`mb-4 grid grid-cols-2 rounded-xl border p-1 ${styles.border} ${styles.surface}`}
            >
              <button
                type="button"
                onClick={() => setNotesTab('highlights')}
                className={`rounded-lg py-1.5 text-xs font-medium transition ${
                  notesTab === 'highlights'
                    ? 'bg-[#E5A93C]/20 text-[#E5A93C]'
                    : styles.muted
                }`}
              >
                Marcações ({annotations.length})
              </button>
              <button
                type="button"
                onClick={() => setNotesTab('bookmarks')}
                className={`rounded-lg py-1.5 text-xs font-medium transition ${
                  notesTab === 'bookmarks'
                    ? 'bg-[#E5A93C]/20 text-[#E5A93C]'
                    : styles.muted
                }`}
              >
                Marcadores ({bookmarks.length})
              </button>
            </div>

            {notesTab === 'highlights' ? (
              <>
                <div className="flex-1 space-y-3 overflow-y-auto pr-1">
                  {annotations.length === 0 ? (
                    <p className={`py-10 text-center text-xs ${styles.muted}`}>
                      Selecione qualquer trecho do texto durante a leitura para marcar ou criar uma anotação.
                    </p>
                  ) : (
                    annotations.map((ann) => (
                      <div
                        key={ann.id}
                        className={`rounded-xl border p-3.5 ${styles.border} ${styles.surface}`}
                      >
                        <div className="flex items-start gap-2.5">
                          <span
                            className={`mt-1 h-full min-h-[36px] w-1 shrink-0 rounded-full ${getHighlightBar(
                              ann.color
                            )}`}
                          />
                          <div className="min-w-0 flex-1">
                            <button
                              type="button"
                              onClick={() => goToChapter(ann.chapterIndex)}
                              className={`block truncate text-[11px] font-medium hover:underline ${styles.muted}`}
                            >
                              {ann.chapterTitle}
                            </button>
                            <p className="mt-1 text-xs italic leading-relaxed">
                              &ldquo;{ann.selectedText}&rdquo;
                            </p>
                            {ann.note && (
                              <p className="mt-2 rounded-lg bg-black/15 px-2.5 py-2 text-xs leading-relaxed">
                                {ann.note}
                              </p>
                            )}
                            <div className="mt-2.5 flex items-center gap-3 text-[11px]">
                              <button
                                type="button"
                                onClick={() => {
                                  setNotesDrawerOpen(false);
                                  setEditingAnnotation({
                                    existingId: ann.id,
                                    paragraphIndex: ann.paragraphIndex,
                                    startOffset: ann.startOffset,
                                    endOffset: ann.endOffset,
                                    selectedText: ann.selectedText,
                                    color: ann.color,
                                    note: ann.note ?? '',
                                  });
                                }}
                                className="font-medium text-[#E5A93C] hover:underline"
                              >
                                {ann.note ? 'Editar nota' : 'Adicionar nota'}
                              </button>
                              <button
                                type="button"
                                onClick={() => void handleDeleteAnnotation(ann.id)}
                                className="text-red-400 hover:underline"
                              >
                                Remover
                              </button>
                            </div>
                          </div>
                        </div>
                      </div>
                    ))
                  )}
                </div>

                {annotations.length > 0 && (
                  <button
                    type="button"
                    onClick={handleExportNotesMarkdown}
                    className={`mt-4 w-full rounded-xl border py-2.5 text-xs font-medium transition hover:opacity-85 ${styles.border} ${styles.surface}`}
                  >
                    Exportar notas (.md)
                  </button>
                )}
              </>
            ) : (
              <div className="flex-1 space-y-1.5 overflow-y-auto">
                {bookmarks.length === 0 ? (
                  <p className={`py-10 text-center text-xs ${styles.muted}`}>
                    Toque no ícone de marcador no topo para salvar capítulos importantes.
                  </p>
                ) : (
                  bookmarks.map((idx) => {
                    const ch = ebook.chapters[idx];
                    if (!ch) return null;
                    return (
                      <button
                        key={idx}
                        type="button"
                        onClick={() => goToChapter(idx)}
                        className={`flex w-full items-center justify-between rounded-xl border px-3.5 py-2.5 text-left text-xs transition ${styles.border} ${styles.surface}`}
                      >
                        <span className="truncate font-medium">
                          {idx + 1}. {ch.title}
                        </span>
                        <span className={`ml-2 shrink-0 text-[10px] ${styles.muted}`}>
                          Abrir
                        </span>
                      </button>
                    );
                  })
                )}
              </div>
            )}
          </div>
        </div>
      )}

      {/* Conteúdo principal do capítulo */}
      <main className="mx-auto max-w-2xl px-5 pb-32 pt-8 sm:px-8">
        {loading ? (
          <div className="flex min-h-[60vh] flex-col items-center justify-center gap-3">
            <Loader2 className="h-6 w-6 animate-spin opacity-60" />
            <p className={`text-xs ${styles.muted}`}>
              Preparando e-book (.{issue.fileType})...
            </p>
          </div>
        ) : error ? (
          <div className="rounded-2xl border border-red-500/25 bg-red-500/10 p-6 text-center">
            <p className="text-sm font-medium text-red-400">{error}</p>
            <div className="mt-4 flex flex-wrap items-center justify-center gap-2.5">
              {issue.sourceType !== 'local' && (
                <button
                  type="button"
                  onClick={() => void handleForceRedownload()}
                  className="rounded-xl bg-[#F4F4F6] px-4 py-2 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white"
                >
                  Rebaixar do Drive (limpar cache)
                </button>
              )}
              <button
                type="button"
                onClick={onClose}
                className="rounded-xl bg-white/10 px-4 py-2 text-xs font-medium"
              >
                Voltar à biblioteca
              </button>
            </div>
          </div>
        ) : currentChapter ? (
          <article
            onMouseUp={handleTextSelection}
            onTouchEnd={handleTextSelection}
            style={{
              fontFamily:
                fontFamily === 'serif'
                  ? 'var(--font-serif)'
                  : 'var(--font-sans)',
              fontSize: `${fontSize}px`,
              lineHeight: 1.75,
            }}
          >
            <p
              className={`mb-2 text-xs font-medium uppercase tracking-widest ${styles.muted}`}
            >
              Capítulo {chapterIndex + 1} de {totalChapters}
            </p>
            <h1 className="mb-7 text-2xl font-semibold tracking-tight sm:text-3xl">
              {currentChapter.title}
            </h1>

            <div className="space-y-5">
              {currentChapter.paragraphs.map((paragraph, idx) => (
                <p
                  key={idx}
                  data-paragraph-index={idx}
                  className="break-words select-text"
                >
                  {renderParagraphWithHighlights(paragraph, idx)}
                </p>
              ))}
            </div>
          </article>
        ) : null}
      </main>

      {/* Barra flutuante de seleção de texto (Marcar / Anotar / Copiar) */}
      {pendingSelection && (
        <div className="fixed bottom-16 left-0 right-0 z-40 flex justify-center px-4">
          <div className="flex items-center gap-2 rounded-full border border-white/15 bg-[#13151A]/95 px-3.5 py-2 text-xs text-[#F4F4F6] shadow-2xl backdrop-blur-xl">
            <div className="flex items-center gap-1.5 pr-1">
              {HIGHLIGHT_OPTIONS.map((opt) => (
                <button
                  key={opt.id}
                  type="button"
                  aria-label={`Marcar em ${opt.label}`}
                  onClick={() => void handleQuickHighlight(opt.id)}
                  className={`h-5 w-5 rounded-full transition hover:scale-110 ${opt.swatch}`}
                />
              ))}
            </div>

            <span className="h-4 w-px bg-white/15" />

            <button
              type="button"
              onClick={handleOpenNoteComposer}
              className="rounded-full px-2.5 py-1 font-medium text-[#F4F4F6] transition hover:bg-white/10"
            >
              Anotar
            </button>

            <button
              type="button"
              onClick={() => void handleCopyText(pendingSelection.selectedText)}
              className="rounded-full px-2.5 py-1 font-medium text-[#8E939E] transition hover:bg-white/10 hover:text-white"
            >
              Copiar
            </button>

            <button
              type="button"
              onClick={clearSelection}
              aria-label="Cancelar seleção"
              className="rounded-full p-1 text-[#8E939E] hover:text-white"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      )}

      {copiedNotice && (
        <div className="fixed bottom-20 left-1/2 z-50 -translate-x-1/2 rounded-full bg-[#13151A] px-4 py-1.5 text-xs font-medium text-[#F4F4F6] shadow-xl ring-1 ring-white/15">
          Trecho copiado
        </div>
      )}

      {/* Modal de Criar / Editar Anotação */}
      {editingAnnotation && (
        <div className="fixed inset-0 z-50 flex items-end justify-center bg-black/70 p-4 backdrop-blur-sm sm:items-center">
          <div className="w-full max-w-md rounded-2xl border border-white/10 bg-[#13151A] p-5 text-[#F4F4F6] shadow-2xl">
            <div className="mb-3 flex items-center justify-between">
              <h3 className="text-sm font-semibold">
                {editingAnnotation.existingId
                  ? 'Editar marcação e nota'
                  : 'Nova anotação'}
              </h3>
              <button
                type="button"
                onClick={() => setEditingAnnotation(null)}
                className="rounded-full p-1 text-[#8E939E] hover:text-white"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <blockquote className="mb-4 max-h-28 overflow-y-auto rounded-xl border border-white/[0.07] bg-[#0A0B0E] p-3 text-xs italic leading-relaxed text-[#B4B9C4]">
              &ldquo;{editingAnnotation.selectedText}&rdquo;
            </blockquote>

            <form
              onSubmit={(e) => void handleSaveEditingAnnotation(e)}
              className="space-y-4"
            >
              <div className="flex items-center justify-between">
                <span className="text-xs text-[#8E939E]">Cor da marcação</span>
                <div className="flex items-center gap-2">
                  {HIGHLIGHT_OPTIONS.map((opt) => (
                    <button
                      key={opt.id}
                      type="button"
                      aria-label={opt.label}
                      onClick={() =>
                        setEditingAnnotation((prev) =>
                          prev ? { ...prev, color: opt.id } : null
                        )
                      }
                      className={`h-6 w-6 rounded-full transition ${opt.swatch} ${
                        editingAnnotation.color === opt.id
                          ? 'ring-2 ring-white ring-offset-2 ring-offset-[#13151A]'
                          : 'opacity-65 hover:opacity-100'
                      }`}
                    />
                  ))}
                </div>
              </div>

              <div>
                <label
                  htmlFor="ebook-note-input"
                  className="mb-1.5 block text-xs text-[#8E939E]"
                >
                  Anotação (opcional)
                </label>
                <textarea
                  id="ebook-note-input"
                  rows={4}
                  value={editingAnnotation.note}
                  onChange={(e) =>
                    setEditingAnnotation((prev) =>
                      prev ? { ...prev, note: e.target.value } : null
                    )
                  }
                  placeholder="Escreva sua observação sobre este trecho..."
                  className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
                />
              </div>

              <div className="flex items-center justify-between gap-2">
                {editingAnnotation.existingId ? (
                  <button
                    type="button"
                    onClick={() =>
                      void handleDeleteAnnotation(editingAnnotation.existingId!)
                    }
                    className="rounded-xl border border-red-500/25 bg-red-500/10 px-3.5 py-2 text-xs font-medium text-red-400 transition hover:bg-red-500/20"
                  >
                    Remover
                  </button>
                ) : (
                  <span />
                )}

                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setEditingAnnotation(null)}
                    className="rounded-xl border border-white/10 px-3.5 py-2 text-xs font-medium text-[#8E939E] hover:text-white"
                  >
                    Cancelar
                  </button>
                  <button
                    type="submit"
                    className="rounded-xl bg-[#F4F4F6] px-4 py-2 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white"
                  >
                    Salvar
                  </button>
                </div>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Navegação inferior de capítulos */}
      {!loading && !error && totalChapters > 0 && (
        <footer
          className={`fixed bottom-0 left-0 right-0 z-30 border-t backdrop-blur-xl pb-safe ${styles.border} ${styles.bg}/90`}
        >
          <div className="mx-auto flex max-w-2xl items-center justify-between px-4 py-3">
            <button
              type="button"
              disabled={chapterIndex === 0}
              onClick={() => goToChapter(chapterIndex - 1)}
              className={`inline-flex items-center gap-1 rounded-xl border px-3.5 py-2 text-xs font-medium transition disabled:opacity-35 ${styles.border} ${styles.surface}`}
            >
              <ChevronLeft className="h-4 w-4" />
              Anterior
            </button>

            <span className={`text-xs font-medium ${styles.muted}`}>
              {chapterIndex + 1} / {totalChapters}
            </span>

            <button
              type="button"
              disabled={chapterIndex >= totalChapters - 1}
              onClick={() => goToChapter(chapterIndex + 1)}
              className={`inline-flex items-center gap-1 rounded-xl border px-3.5 py-2 text-xs font-medium transition disabled:opacity-35 ${styles.border} ${styles.surface}`}
            >
              Próximo
              <ChevronRight className="h-4 w-4" />
            </button>
          </div>
        </footer>
      )}
    </div>
  );
}
