import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { StatusBar, Style } from '@capacitor/status-bar';
import { FolderOpen, Loader2 } from 'lucide-react';
import { AuthSyncModal } from './components/AuthSyncModal';
import { BottomTabBar } from './components/BottomTabBar';
import { TopBar } from './components/TopBar';
import {
  isGenericPublisherName,
  resolvePublisherLogoAsync,
} from './data/publisherLogos';
import { BookSeriesScreen } from './screens/BookSeriesScreen';
import { ChangePasswordScreen } from './screens/ChangePasswordScreen';
import { CollectionScreen } from './screens/CollectionScreen';
import { EbookReaderScreen } from './screens/EbookReaderScreen';
import { ExploreScreen } from './screens/ExploreScreen';
import { HomeScreen } from './screens/HomeScreen';
import { LoginScreen } from './screens/LoginScreen';
import { ModuleSelectScreen } from './screens/ModuleSelectScreen';
import { OnboardingScreen } from './screens/OnboardingScreen';
import { ReaderScreen } from './screens/ReaderScreen';
import { SeriesDetailScreen } from './screens/SeriesDetailScreen';
import {
  extractMetadataFromCbz,
  extractMetadataFromPdf,
} from './services/cbzParser';
import { isEbookFileType } from './services/ebookParser';
import { googleDriveService, type LoadedCatalog } from './services/googleDriveService';
import { localLibraryService } from './services/localLibraryService';
import { metadataAiService } from './services/metadataAiService';
import {
  canDownloadOnCurrentNetwork,
  type DownloadNetworkMode,
} from './services/networkPolicy';
import { offlineStorage } from './services/offlineStorage';
import { syncService, type SyncUser } from './services/syncService';
import { normalizeSeriesSlug } from './utils/slug';
import type {
  AppModule,
  AppTab,
  ComicIssue,
  DownloadProgress,
  Publisher,
  ReadingProgress,
  Series,
  UserLibrarySettings,
  WeeklyReadingStats,
} from './types/comic';

interface ActiveReaderState {
  series: Series;
  issue: ComicIssue;
  initialPage: number;
}

export function App() {
  const [activeTab, setActiveTab] = useState<AppTab>('home');
  const [selectedPublisher, setSelectedPublisher] = useState<Publisher | null>(null);
  const [selectedGenre, setSelectedGenre] = useState<string | null>(null);
  const [selectedSeries, setSelectedSeries] = useState<Series | null>(null);
  const [seriesIssues, setSeriesIssues] = useState<ComicIssue[]>([]);
  const [loadingIssues, setLoadingIssues] = useState(false);
  const [exploreSearchOpen, setExploreSearchOpen] = useState(false);

  const [publishers, setPublishers] = useState<Publisher[]>([]);
  const [allSeries, setAllSeries] = useState<Series[]>([]);
  const [loadingCatalog, setLoadingCatalog] = useState(true);
  const [resyncingCatalog, setResyncingCatalog] = useState(false);

  const [librarySettings, setLibrarySettings] = useState<UserLibrarySettings | null>(null);
  const [sourceMode, setSourceMode] = useState<'gdrive' | 'local' | 'demo'>('demo');
  const [showOnboarding, setShowOnboarding] = useState(false);
  const [onboardingRequired, setOnboardingRequired] = useState(false);
  const [needsLocalReconnect, setNeedsLocalReconnect] = useState(false);

  const [readingProgress, setReadingProgress] = useState<ReadingProgress[]>([]);
  const [collectionSlugs, setCollectionSlugs] = useState<Set<string>>(new Set());
  const [offlineIssueIds, setOfflineIssueIds] = useState<Set<string>>(new Set());
  const [downloads, setDownloads] = useState<Record<string, DownloadProgress>>({});
  const [weeklyStats, setWeeklyStats] = useState<WeeklyReadingStats>({
    streakDays: 5,
    pagesThisWeek: 112,
  });

  const [activeReader, setActiveReader] = useState<ActiveReaderState | null>(null);
  const [lastReaderSession, setLastReaderSession] =
    useState<ActiveReaderState | null>(null);
  const [refreshingAi, setRefreshingAi] = useState(false);
  const [batchRefreshProgress, setBatchRefreshProgress] = useState<{
    completed: number;
    total: number;
    currentTitle?: string;
  } | null>(null);
  const [catalogProgress, setCatalogProgress] = useState<{
    completed: number;
    total: number;
    stage: string;
    currentTitle?: string;
  } | null>(null);

  const [user, setUser] = useState<SyncUser | null>(null);
  const [authChecked, setAuthChecked] = useState(false);
  const [activeModule, setActiveModule] = useState<AppModule | null>(null);
  const [authModalOpen, setAuthModalOpen] = useState(false);
  const [downloadNetworkMode, setDownloadNetworkMode] =
    useState<DownloadNetworkMode>('wifi_only');

  const saveTimerRef = useRef<number | null>(null);

  // Configura StatusBar nativa no Android (Capacitor)
  useEffect(() => {
    if (Capacitor.isNativePlatform()) {
      void StatusBar.setStyle({ style: Style.Dark }).catch(() => {});
      void StatusBar.setBackgroundColor({ color: '#0E1013' }).catch(() => {});
    }
  }, []);

  /**
   * Reconstrói a lista de Editoras & Selos dinamicamente a partir das editoras
   * identificadas pela Groq AI (independentemente dos nomes das pastas do Drive ou dispositivo).
   */
  const rebuildPublishersFromSeries = useCallback(
    async (seriesList: Series[]): Promise<Publisher[]> => {
      const groups = new Map<
        string,
        {
          id: string;
          name: string;
          seriesCount: number;
          issuesCount: number;
          imprintBadge?: string;
          publisherDomain?: string;
          existingLogoUrl?: string;
          shortCode?: string;
          accentColor?: string;
        }
      >();

      for (const s of seriesList) {
        const pubName = s.publisherName?.trim() || 'Minha Biblioteca';
        const pubSlug = normalizeSeriesSlug(pubName);
        const pubId = `pub-${pubSlug}`;

        const existing = groups.get(pubId);
        if (existing) {
          existing.seriesCount += 1;
          existing.issuesCount += s.issuesCount;
          if (!existing.existingLogoUrl && s.metadata?.publisher_logo_url) {
            existing.existingLogoUrl = s.metadata.publisher_logo_url;
          }
          if (!existing.publisherDomain && s.metadata?.publisher_domain) {
            existing.publisherDomain = s.metadata.publisher_domain;
          }
          if (!existing.imprintBadge && s.metadata?.imprint_badge) {
            existing.imprintBadge = s.metadata.imprint_badge;
          }
        } else {
          groups.set(pubId, {
            id: pubId,
            name: pubName,
            seriesCount: 1,
            issuesCount: s.issuesCount,
            imprintBadge: s.metadata?.imprint_badge,
            publisherDomain: s.metadata?.publisher_domain,
            existingLogoUrl: s.metadata?.publisher_logo_url,
            shortCode: s.metadata?.publisher_short_code,
            accentColor: s.metadata?.publisher_accent_color,
          });
        }
      }

      const resolved = await Promise.all(
        Array.from(groups.values()).map(async (g) => {
          const brand = await resolvePublisherLogoAsync({
            publisherName: g.name,
            imprintBadge: g.imprintBadge,
            publisherDomain: g.publisherDomain,
            existingLogoUrl: g.existingLogoUrl,
            shortCode: g.shortCode,
            accentColor: g.accentColor,
          });

          return {
            id: g.id,
            name: g.name,
            shortCode: brand.shortCode,
            accentColor: brand.accentColor,
            logoUrl: brand.logoUrl,
            seriesCount: g.seriesCount,
            issuesCount: g.issuesCount,
          } satisfies Publisher;
        })
      );

      return resolved.sort((a, b) => a.name.localeCompare(b.name, 'pt-BR'));
    },
    []
  );

  /**
   * Enriquece séries detectadas via cache global Supabase (`series_metadata` por `series_slug`)
   * ou Groq AI (`llama-3.3-70b-versatile`) lendo nomes dos arquivos e metadados embutidos,
   * e reconstrói as editoras + logos automaticamente sem depender dos nomes das pastas.
   */
  const enrichCatalogSeries = useCallback(
    async (catalog: LoadedCatalog, module: AppModule): Promise<LoadedCatalog> => {
      if (catalog.sourceMode === 'demo') {
        return catalog;
      }

      const total = catalog.series.length;
      let completed = 0;

      if (total > 0) {
        setCatalogProgress({
          completed: 0,
          total,
          stage: 'Atualizando metadados',
        });
      }

      const enrichedSeries = await Promise.all(
        catalog.series.map(async (s) => {
          const metadata =
            s.metadata ??
            (await metadataAiService.getOrEnrichSeriesMetadata({
              seriesSlug: s.slug,
              seriesName: s.folderName,
              publisherName: s.publisherName,
              sampleFileNames: s.sampleFileNames,
              fileMetadata: s.fileMetadata,
              module,
            }));

          let coverUrl = s.coverUrl;
          if (module === 'ebooks' && !coverUrl) {
            const fetchedCover = await metadataAiService.fetchBookCoverUrl(
              metadata.clean_title,
              metadata.authors,
              metadata.original_title
            );
            if (fetchedCover) {
              coverUrl = fetchedCover;
              await offlineStorage.saveCover(s.id, fetchedCover);
            }
          }

          const aiPublisher = metadata.publisher_name?.trim();
          const resolvedPublisher =
            aiPublisher && !isGenericPublisherName(aiPublisher)
              ? aiPublisher
              : s.publisherName;
          const resolvedPublisherId = `pub-${normalizeSeriesSlug(resolvedPublisher)}`;

          completed += 1;
          setCatalogProgress({
            completed,
            total,
            stage: 'Atualizando metadados',
            currentTitle: metadata.clean_title || s.folderName,
          });

          return {
            ...s,
            coverUrl,
            metadata,
            publisherId: resolvedPublisherId,
            publisherName: resolvedPublisher,
          };
        })
      );

      const rebuiltPublishers = await rebuildPublishersFromSeries(enrichedSeries);
      setCatalogProgress(null);

      return {
        ...catalog,
        publishers: rebuiltPublishers,
        series: enrichedSeries,
      };
    },
    [rebuildPublishersFromSeries]
  );

  const hasModuleConfigured = useCallback(
    (settings: UserLibrarySettings | null, module: AppModule): boolean => {
      if (!settings) return false;
      if (module === 'ebooks') {
        if (!settings.ebooks_source_type) return false;
        return settings.ebooks_source_type === 'local'
          ? Boolean(settings.ebooks_local_directory_uri)
          : Boolean(settings.ebooks_gdrive_root_folder_id);
      }
      return settings.source_type === 'local'
        ? Boolean(settings.local_directory_uri)
        : Boolean(settings.gdrive_root_folder_id);
    },
    []
  );

  /**
   * Carrega o catálogo do módulo selecionado (`comics` ou `ebooks`).
   */
  const loadLibraryCatalog = useCallback(
    async (
      settings: UserLibrarySettings | null,
      module: AppModule,
      preloadedCatalog?: LoadedCatalog
    ): Promise<'gdrive' | 'local' | 'demo'> => {
      setNeedsLocalReconnect(false);

      const modSourceType =
        module === 'ebooks' ? settings?.ebooks_source_type : settings?.source_type;
      const modDriveId =
        module === 'ebooks'
          ? settings?.ebooks_gdrive_root_folder_id
          : settings?.gdrive_root_folder_id;
      const modLocalUri =
        module === 'ebooks'
          ? settings?.ebooks_local_directory_uri
          : settings?.local_directory_uri;

      let rawCatalog: LoadedCatalog;

      if (preloadedCatalog) {
        rawCatalog = preloadedCatalog;
      } else if (modSourceType === 'local') {
        const restored = await localLibraryService.restoreSavedLocalCatalog(
          modLocalUri
        );
        if (restored) {
          rawCatalog = restored;
        } else {
          setNeedsLocalReconnect(true);
          rawCatalog = {
            publishers: [],
            series: [],
            sourceMode: 'local',
          };
        }
      } else if (modSourceType === 'gdrive' && modDriveId) {
        googleDriveService.setActiveRootFolderId(modDriveId);
        rawCatalog = await googleDriveService.loadCatalog(modDriveId, module);
      } else {
        googleDriveService.setActiveRootFolderId(null);
        rawCatalog = {
          publishers: [],
          series: [],
          sourceMode: 'gdrive',
        };
      }

      const enriched = await enrichCatalogSeries(rawCatalog, module);
      setPublishers(enriched.publishers);
      setAllSeries(enriched.series);
      setSourceMode(enriched.sourceMode);
      return enriched.sourceMode;
    },
    [enrichCatalogSeries]
  );

  /**
   * Sincroniza conta Supabase, `user_settings`, progresso de leitura e coleção.
   */
  const bootstrapApp = useCallback(
    async (options?: { forceReloadCatalog?: boolean; targetModule?: AppModule | null }) => {
      if (options?.forceReloadCatalog) {
        setResyncingCatalog(true);
      } else {
        setLoadingCatalog(true);
      }

      try {
        const currentUser = await syncService.getCurrentUser();
        setUser(currentUser);
        setAuthChecked(true);

        if (!currentUser) {
          googleDriveService.setActiveRootFolderId(null);
          setActiveModule(null);
          setLibrarySettings(null);
          setPublishers([]);
          setAllSeries([]);
          setSelectedSeries(null);
          setSelectedPublisher(null);
          setActiveReader(null);
          setLastReaderSession(null);
          setShowOnboarding(false);
          setOnboardingRequired(false);
          return;
        }

        const [
          settings,
          syncedProgress,
          syncedCollection,
          offlineIds,
          stats,
          savedNetworkMode,
        ] = await Promise.all([
          syncService.getUserSettings(),
          syncService.syncAllProgress(),
          syncService.syncCollection(),
          offlineStorage.getOfflineIssueIds(),
          offlineStorage.getWeeklyStats(),
          offlineStorage.getDownloadNetworkMode(),
        ]);

        setLibrarySettings(settings);
        setOfflineIssueIds(offlineIds);
        setWeeklyStats(stats);
        setDownloadNetworkMode(savedNetworkMode);
        setReadingProgress(syncedProgress);
        setCollectionSlugs(syncedCollection);

        const effectiveModule =
          options?.targetModule !== undefined ? options.targetModule : activeModule;

        if (!effectiveModule) {
          return;
        }

        if (!hasModuleConfigured(settings, effectiveModule)) {
          setOnboardingRequired(true);
          setShowOnboarding(true);
          setPublishers([]);
          setAllSeries([]);
          return;
        }

        setOnboardingRequired(false);
        await loadLibraryCatalog(settings, effectiveModule);
      } catch (err) {
        console.error('[Akasha] Erro ao sincronizar biblioteca:', err);
      } finally {
        setLoadingCatalog(false);
        setResyncingCatalog(false);
      }
    },
    [activeModule, hasModuleConfigured, loadLibraryCatalog]
  );

  const handleSelectModule = useCallback(
    async (module: AppModule) => {
      setActiveModule(module);
      setActiveTab('home');
      setSelectedSeries(null);
      setSelectedPublisher(null);
      setSelectedGenre(null);
      setActiveReader(null);
      setLastReaderSession(null);

      if (!hasModuleConfigured(librarySettings, module)) {
        setOnboardingRequired(true);
        setShowOnboarding(true);
        setPublishers([]);
        setAllSeries([]);
        return;
      }

      setOnboardingRequired(false);
      setShowOnboarding(false);
      setLoadingCatalog(true);
      try {
        await loadLibraryCatalog(librarySettings, module);
      } finally {
        setLoadingCatalog(false);
      }
    },
    [hasModuleConfigured, librarySettings, loadLibraryCatalog]
  );

  useEffect(() => {
    void bootstrapApp();
  }, [bootstrapApp]);

  const progressMap = useMemo(() => {
    const map = new Map<string, ReadingProgress>();
    for (const p of readingProgress) {
      map.set(p.item_key, p);
    }
    return map;
  }, [readingProgress]);

  // Isola o progresso exibido ao módulo ativo (leituras de HQ só aparecem em HQs, e de Livros só em Livros)
  const moduleReadingProgress = useMemo(() => {
    const activeSlugs = new Set(allSeries.map((s) => s.slug));
    return readingProgress.filter((p) => activeSlugs.has(p.series_slug));
  }, [allSeries, readingProgress]);

  const handleOnboardingConfigured = useCallback(
    async (
      savedSettings: UserLibrarySettings,
      preloadedCatalog?: LoadedCatalog
    ) => {
      const mod = activeModule ?? 'comics';
      setLibrarySettings(savedSettings);
      setShowOnboarding(false);
      setOnboardingRequired(false);
      setSelectedSeries(null);
      setSelectedPublisher(null);
      setLoadingCatalog(true);
      try {
        await loadLibraryCatalog(savedSettings, mod, preloadedCatalog);
      } finally {
        setLoadingCatalog(false);
      }
    },
    [activeModule, loadLibraryCatalog]
  );

  const handleReconnectLocalFolder = useCallback(async () => {
    try {
      setLoadingCatalog(true);
      const catalog = await localLibraryService.requestSavedHandlePermission();
      if (catalog) {
        await loadLibraryCatalog(librarySettings, activeModule ?? 'comics', catalog);
      } else {
        setShowOnboarding(true);
      }
    } catch {
      setShowOnboarding(true);
    } finally {
      setLoadingCatalog(false);
    }
  }, [activeModule, librarySettings, loadLibraryCatalog]);

  const handleOpenSeries = useCallback(
    async (series: Series) => {
      setSelectedSeries(series);
      setLoadingIssues(true);
      try {
        const issues =
          series.sourceType === 'local'
            ? localLibraryService.listIssuesBySeries(series)
            : await googleDriveService.listIssuesBySeries(
                series,
                activeModule ?? 'comics'
              );
        setSeriesIssues(issues);
        setAllSeries((prev) =>
          prev.map((s) => (s.id === series.id ? { ...s, issues } : s))
        );
      } finally {
        setLoadingIssues(false);
      }
    },
    [activeModule]
  );

  const handleOpenIssue = useCallback(
    (series: Series, issue: ComicIssue) => {
      const existing = progressMap.get(issue.id);
      const startPage =
        existing && !existing.is_completed ? existing.current_page : 1;
      const session: ActiveReaderState = {
        series,
        issue,
        initialPage: startPage,
      };
      setActiveReader(session);
      setLastReaderSession(session);
    },
    [progressMap]
  );

  const handleContinueIssue = useCallback(
    async (progress: ReadingProgress) => {
      const matchedSeries = allSeries.find(
        (s) => s.slug === progress.series_slug
      );
      if (!matchedSeries) return;

      const issues =
        matchedSeries.issues && matchedSeries.issues.length > 0
          ? matchedSeries.issues
          : matchedSeries.sourceType === 'local'
            ? localLibraryService.listIssuesBySeries(matchedSeries)
            : await googleDriveService.listIssuesBySeries(
                matchedSeries,
                activeModule ?? 'comics'
              );

      const targetIssue =
        issues.find((i) => i.id === progress.item_key) ?? issues[0];
      if (!targetIssue) return;

      const session: ActiveReaderState = {
        series: matchedSeries,
        issue: targetIssue,
        initialPage: progress.current_page,
      };
      setActiveReader(session);
      setLastReaderSession(session);
    },
    [allSeries]
  );

  const handleChangeDownloadNetworkMode = useCallback(
    async (mode: DownloadNetworkMode) => {
      setDownloadNetworkMode(mode);
      await offlineStorage.saveDownloadNetworkMode(mode);
    },
    []
  );

  const handleDownloadIssue = useCallback(
    async (series: Series, issue: ComicIssue) => {
      if (issue.sourceType === 'local') return;

      const networkCheck = canDownloadOnCurrentNetwork(downloadNetworkMode);
      if (!networkCheck.allowed) {
        setDownloads((prev) => ({
          ...prev,
          [issue.id]: {
            fileId: issue.id,
            loadedBytes: 0,
            totalBytes: issue.sizeBytes ?? 0,
            percentage: 0,
            status: 'error',
            errorMessage: networkCheck.reason,
          },
        }));
        return;
      }

      const seriesTitle = series.metadata?.clean_title ?? series.folderName;
      setDownloads((prev) => ({
        ...prev,
        [issue.id]: {
          fileId: issue.id,
          loadedBytes: 0,
          totalBytes: issue.sizeBytes ?? 0,
          percentage: 1,
          status: 'downloading',
        },
      }));

      try {
        await googleDriveService.downloadIssue(issue, seriesTitle, (p) => {
          setDownloads((prev) => ({ ...prev, [issue.id]: p }));
        });
        setOfflineIssueIds((prev) => new Set(prev).add(issue.id));
      } catch (err) {
        setDownloads((prev) => ({
          ...prev,
          [issue.id]: {
            fileId: issue.id,
            loadedBytes: 0,
            totalBytes: 0,
            percentage: 0,
            status: 'error',
            errorMessage:
              err instanceof Error ? err.message : 'Erro no download',
          },
        }));
      }
    },
    [downloadNetworkMode]
  );

  const handleDownloadAll = useCallback(async () => {
    if (!selectedSeries) return;
    for (const issue of seriesIssues) {
      if (!offlineIssueIds.has(issue.id) && issue.sourceType !== 'local') {
        const check = canDownloadOnCurrentNetwork(downloadNetworkMode);
        if (!check.allowed) {
          await handleDownloadIssue(selectedSeries, issue);
          break;
        }
        await handleDownloadIssue(selectedSeries, issue);
      }
    }
  }, [selectedSeries, seriesIssues, offlineIssueIds, downloadNetworkMode, handleDownloadIssue]);

  const handleRefreshAiMetadata = useCallback(async () => {
    if (!selectedSeries) return;
    setRefreshingAi(true);
    try {
      let fileMetadata = selectedSeries.fileMetadata ?? null;
      const sampleFileNames =
        selectedSeries.sampleFileNames && selectedSeries.sampleFileNames.length > 0
          ? selectedSeries.sampleFileNames
          : seriesIssues.slice(0, 5).map((i) => i.name);

      // Se ainda não lemos os metadados embutidos do arquivo, tenta ler do arquivo local ou cache offline
      if (!fileMetadata && seriesIssues.length > 0) {
        const firstIssue = seriesIssues[0];
        try {
          const blob =
            firstIssue.sourceType === 'local'
              ? await localLibraryService.readIssueBlob(firstIssue)
              : await offlineStorage.getOfflineIssueBlob(firstIssue.id);
          if (blob) {
            fileMetadata =
              firstIssue.fileType === 'pdf'
                ? await extractMetadataFromPdf(blob)
                : await extractMetadataFromCbz(blob);
            if (fileMetadata) {
              await offlineStorage.saveFileMetadataCache(selectedSeries.id, fileMetadata);
            }
          }
        } catch {
          // Segue usando os nomes dos arquivos se o blob não estiver disponível
        }
      }

      const currentModule = activeModule ?? 'comics';
      const fresh = await metadataAiService.getOrEnrichSeriesMetadata({
        seriesSlug: selectedSeries.slug,
        seriesName: selectedSeries.folderName,
        publisherName: selectedSeries.publisherName,
        sampleFileNames,
        fileMetadata,
        module: currentModule,
        forceRefresh: true,
      });

      let coverUrl = selectedSeries.coverUrl;
      const isEmbeddedCover = Boolean(coverUrl?.startsWith('data:'));
      if (currentModule === 'ebooks' && !isEmbeddedCover) {
        const fetchedCover = await metadataAiService.fetchBookCoverUrl(
          fresh.clean_title,
          fresh.authors,
          fresh.original_title
        );
        coverUrl = fetchedCover ?? undefined;
        if (fetchedCover) {
          await offlineStorage.saveCover(selectedSeries.id, fetchedCover);
        } else {
          await offlineStorage.saveCover(selectedSeries.id, '');
        }
      }

      const resolvedPublisher =
        fresh.publisher_name && !isGenericPublisherName(fresh.publisher_name)
          ? fresh.publisher_name
          : selectedSeries.publisherName;
      const resolvedPublisherId = `pub-${normalizeSeriesSlug(resolvedPublisher)}`;

      const updated: Series = {
        ...selectedSeries,
        coverUrl,
        publisherId: resolvedPublisherId,
        publisherName: resolvedPublisher,
        sampleFileNames,
        fileMetadata: fileMetadata ?? selectedSeries.fileMetadata,
        metadata: fresh,
      };

      const nextSeriesList = allSeries.map((s) =>
        s.id === updated.id ? updated : s
      );
      setSelectedSeries(updated);
      setAllSeries(nextSeriesList);

      if (sourceMode !== 'demo') {
        const rebuilt = await rebuildPublishersFromSeries(nextSeriesList);
        setPublishers(rebuilt);
      }
    } finally {
      setRefreshingAi(false);
    }
  }, [selectedSeries, seriesIssues, allSeries, sourceMode, rebuildPublishersFromSeries]);

  const handleRefreshAllMetadata = useCallback(async () => {
    if (allSeries.length === 0) return;
    const currentModule = activeModule ?? 'comics';
    const total = allSeries.length;
    setBatchRefreshProgress({
      completed: 0,
      total,
      currentTitle: allSeries[0]?.metadata?.clean_title ?? allSeries[0]?.folderName,
    });

    const updatedList: Series[] = [...allSeries];
    try {
      for (let i = 0; i < updatedList.length; i++) {
        const s = updatedList[i];
        setBatchRefreshProgress({
          completed: i,
          total,
          currentTitle: s.metadata?.clean_title ?? s.folderName,
        });
        try {
          const fresh = await metadataAiService.getOrEnrichSeriesMetadata({
            seriesSlug: s.slug,
            seriesName: s.folderName,
            publisherName: s.publisherName,
            sampleFileNames: s.sampleFileNames,
            fileMetadata: s.fileMetadata,
            module: currentModule,
            forceRefresh: true,
          });

          let coverUrl = s.coverUrl;
          if (currentModule === 'ebooks' && !coverUrl) {
            const fetchedCover = await metadataAiService.fetchBookCoverUrl(
              fresh.clean_title,
              fresh.authors,
              fresh.original_title
            );
            if (fetchedCover) {
              coverUrl = fetchedCover;
              await offlineStorage.saveCover(s.id, fetchedCover);
            }
          }

          const resolvedPublisher =
            fresh.publisher_name && !isGenericPublisherName(fresh.publisher_name)
              ? fresh.publisher_name
              : s.publisherName;
          const resolvedPublisherId = `pub-${normalizeSeriesSlug(resolvedPublisher)}`;

          updatedList[i] = {
            ...s,
            coverUrl,
            publisherId: resolvedPublisherId,
            publisherName: resolvedPublisher,
            metadata: fresh,
          };
          setAllSeries([...updatedList]);
        } catch (err) {
          console.warn(
            `[Akasha] Falha ao atualizar metadados de ${s.folderName}:`,
            err
          );
        }

        setBatchRefreshProgress({
          completed: i + 1,
          total,
          currentTitle: updatedList[i].metadata?.clean_title ?? s.folderName,
        });
      }

      if (sourceMode !== 'demo') {
        const rebuilt = await rebuildPublishersFromSeries(updatedList);
        setPublishers(rebuilt);
      }
    } finally {
      window.setTimeout(() => setBatchRefreshProgress(null), 500);
    }
  }, [activeModule, allSeries, sourceMode, rebuildPublishersFromSeries]);

  const handleUploadCustomCover = useCallback(
    async (file: File): Promise<{ message: string; uploadedToDrive?: boolean }> => {
      if (!selectedSeries) {
        return { message: 'Nenhuma obra selecionada.' };
      }

      const dataUrl = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onloadend = () => resolve(reader.result as string);
        reader.onerror = () => reject(new Error('Falha ao ler imagem selecionada.'));
        reader.readAsDataURL(file);
      });

      await offlineStorage.saveCover(selectedSeries.id, dataUrl);

      const updated: Series = {
        ...selectedSeries,
        coverUrl: dataUrl,
      };
      setSelectedSeries(updated);
      setAllSeries((prev) =>
        prev.map((s) => (s.id === updated.id ? updated : s))
      );

      if (selectedSeries.sourceType === 'gdrive') {
        const activeDriveRootId =
          activeModule === 'ebooks'
            ? librarySettings?.ebooks_gdrive_root_folder_id
            : librarySettings?.gdrive_root_folder_id;
        const uploadRes = await googleDriveService.uploadCoverToDrive(
          selectedSeries,
          file,
          activeDriveRootId
        );
        return {
          uploadedToDrive: uploadRes.uploadedToDrive,
          message: uploadRes.message || 'Capa atualizada.',
        };
      }

      return { message: 'Capa salva localmente no dispositivo.' };
    },
    [activeModule, librarySettings, selectedSeries]
  );

  const handleToggleCollection = useCallback(
    async (seriesSlug: string) => {
      const currentlyIn = collectionSlugs.has(seriesSlug);
      const next = await syncService.toggleCollection(seriesSlug, currentlyIn);
      setCollectionSlugs((prev) => {
        const copy = new Set(prev);
        if (next) copy.add(seriesSlug);
        else copy.delete(seriesSlug);
        return copy;
      });
    },
    [collectionSlugs]
  );

  const handleRemoveOfflineIssue = useCallback(async (fileId: string) => {
    await offlineStorage.removeOfflineIssue(fileId);
    setOfflineIssueIds((prev) => {
      const copy = new Set(prev);
      copy.delete(fileId);
      return copy;
    });
  }, []);

  const handleReaderProgressChange = useCallback(
    (currentPage: number, totalPages: number) => {
      if (!activeReader) return;
      const { series, issue } = activeReader;
      const seriesTitle = series.metadata?.clean_title ?? series.folderName;

      if (saveTimerRef.current) {
        window.clearTimeout(saveTimerRef.current);
      }

      saveTimerRef.current = window.setTimeout(() => {
        void syncService
          .saveReadingProgress({
            item_key: issue.id,
            series_slug: series.slug,
            series_title: seriesTitle,
            issue_title: issue.title,
            current_page: currentPage,
            total_pages: totalPages,
            cover_url: issue.coverUrl || series.coverUrl,
            publisher_name: series.publisherName,
          })
          .then((saved) => {
            setReadingProgress((prev) => {
              const filtered = prev.filter(
                (p) => p.item_key !== saved.item_key
              );
              return [saved, ...filtered];
            });
          });
      }, 350);
    },
    [activeReader]
  );

  const handleSelectTab = (tab: AppTab) => {
    setSelectedSeries(null);
    setExploreSearchOpen(false);

    if (tab === 'reader') {
      if (lastReaderSession) {
        setActiveReader(lastReaderSession);
        return;
      }
      if (moduleReadingProgress.length > 0) {
        void handleContinueIssue(moduleReadingProgress[0]);
        return;
      }
      if (allSeries.length > 0) {
        void handleOpenSeries(allSeries[0]);
      }
      return;
    }

    setActiveTab(tab);
  };

  // VERIFICAÇÃO INICIAL DE SESSÃO / TELA DE LOGIN OBRIGATÓRIA
  if (!authChecked) {
    return (
      <div className="flex min-h-screen flex-col items-center justify-center gap-3 bg-[#0A0B0E] text-[#F4F4F6]">
        <Loader2 className="h-6 w-6 animate-spin text-[#8E939E]" />
        <p className="text-xs text-[#8E939E]">Verificando sessão...</p>
      </div>
    );
  }

  if (!user) {
    return <LoginScreen onAuthenticated={() => bootstrapApp()} />;
  }

  if (user.mustChangePassword) {
    return (
      <ChangePasswordScreen
        userEmail={user.email}
        onPasswordUpdated={() => bootstrapApp()}
        onSignOut={async () => {
          await syncService.signOut();
          await bootstrapApp();
        }}
      />
    );
  }

  // ESCOLHA DO MÓDULO (HQs vs LIVROS) APÓS LOGIN
  if (!activeModule) {
    return (
      <ModuleSelectScreen
        userEmail={user.email}
        librarySettings={librarySettings}
        onSelectModule={(mod) => void handleSelectModule(mod)}
        onSignOut={async () => {
          await syncService.signOut();
          await bootstrapApp();
        }}
      />
    );
  }

  // TELA DE ONBOARDING (após login sem biblioteca configurada ou ao trocar fonte)
  if (showOnboarding) {
    return (
      <OnboardingScreen
        key={activeModule}
        module={activeModule}
        initialSettings={librarySettings}
        canDismiss
        userEmail={user?.email}
        onDismiss={() => {
          setShowOnboarding(false);
          if (onboardingRequired) {
            setActiveModule(null);
          }
        }}
        onConfigured={handleOnboardingConfigured}
      />
    );
  }

  // TELA LEITOR IMERSIVO (E-book ou HQ)
  if (activeReader) {
    if (isEbookFileType(activeReader.issue.fileType)) {
      return (
        <EbookReaderScreen
          series={activeReader.series}
          issue={activeReader.issue}
          initialChapter={activeReader.initialPage}
          onClose={() => {
            setActiveReader(null);
            void offlineStorage.getWeeklyStats().then(setWeeklyStats);
          }}
          onProgressChange={handleReaderProgressChange}
        />
      );
    }

    return (
      <ReaderScreen
        series={activeReader.series}
        issue={activeReader.issue}
        initialPage={activeReader.initialPage}
        onClose={() => {
          setActiveReader(null);
          void offlineStorage.getWeeklyStats().then(setWeeklyStats);
        }}
        onProgressChange={handleReaderProgressChange}
      />
    );
  }

  return (
    <div className="min-h-screen bg-[#0A0B0E] text-[#F4F4F6]">
      {selectedSeries ? (
        <SeriesDetailScreen
          series={selectedSeries}
          issues={seriesIssues}
          loadingIssues={loadingIssues}
          progressMap={progressMap}
          offlineIssueIds={offlineIssueIds}
          downloads={downloads}
          inCollection={collectionSlugs.has(selectedSeries.slug)}
          refreshingAi={refreshingAi}
          onBack={() => setSelectedSeries(null)}
          onToggleCollection={() => void handleToggleCollection(selectedSeries.slug)}
          onOpenIssue={(issue) => handleOpenIssue(selectedSeries, issue)}
          onDownloadIssue={(issue) => handleDownloadIssue(selectedSeries, issue)}
          onDownloadAll={handleDownloadAll}
          onRefreshAiMetadata={handleRefreshAiMetadata}
          onUploadCustomCover={handleUploadCustomCover}
          onOpenProfile={() => setAuthModalOpen(true)}
        />
      ) : (
        <>
          <TopBar
            title={
              activeTab === 'home'
                ? 'Início'
                : activeTab === 'series'
                  ? 'Séries'
                  : activeTab === 'explore'
                    ? activeModule === 'ebooks'
                      ? (selectedGenre ?? 'Explorar')
                      : (selectedPublisher?.name ?? 'Explorar')
                    : 'Coleção'
            }
            activeModule={activeModule}
            onSwitchModule={(mod) => void handleSelectModule(mod)}
            onOpenSearch={() => {
              setExploreSearchOpen(true);
              setActiveTab('explore');
            }}
            onOpenProfile={() => setAuthModalOpen(true)}
            isSignedIn={Boolean(user)}
            sourceMode={sourceMode}
          />

          {needsLocalReconnect && (
            <div className="mx-auto max-w-5xl px-4 pt-3 sm:px-6">
              <div className="flex items-center justify-between gap-3 rounded-xl border border-[#E5A93C]/30 bg-[#E5A93C]/10 px-4 py-2.5 text-xs">
                <span className="text-[#F4F4F6]">
                  Sua pasta local precisa ser reautorizada nesta sessão.
                </span>
                <button
                  type="button"
                  onClick={() => void handleReconnectLocalFolder()}
                  className="flex shrink-0 items-center gap-1.5 rounded-lg bg-[#F4F4F6] px-3 py-1.5 font-semibold text-[#0A0B0E] transition hover:bg-white"
                >
                  <FolderOpen className="h-3.5 w-3.5" />
                  Reabrir
                </button>
              </div>
            </div>
          )}

          {batchRefreshProgress && !authModalOpen && (
            <div className="mx-auto max-w-5xl px-4 pt-3 sm:px-6">
              <div className="rounded-xl border border-white/[0.08] bg-[#13151A] px-4 py-3">
                <div className="flex items-center justify-between gap-3 text-xs">
                  <div className="flex min-w-0 items-center gap-2">
                    <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-[#E5A93C]" />
                    <span className="truncate font-medium text-[#F4F4F6]">
                      Atualizando metadados
                      {batchRefreshProgress.currentTitle
                        ? ` · ${batchRefreshProgress.currentTitle}`
                        : ''}
                    </span>
                  </div>
                  <span className="shrink-0 font-semibold tabular-nums text-[#E5A93C]">
                    {Math.round(
                      (batchRefreshProgress.completed /
                        Math.max(1, batchRefreshProgress.total)) *
                        100
                    )}
                    %
                  </span>
                </div>
                <div className="mt-2 h-1 w-full overflow-hidden rounded-full bg-white/[0.08]">
                  <div
                    className="h-full rounded-full bg-[#E5A93C] transition-all duration-300"
                    style={{
                      width: `${Math.round(
                        (batchRefreshProgress.completed /
                          Math.max(1, batchRefreshProgress.total)) *
                          100
                      )}%`,
                    }}
                  />
                </div>
                <p className="mt-1.5 text-[11px] text-[#6E737E]">
                  {batchRefreshProgress.completed} de {batchRefreshProgress.total} processados
                </p>
              </div>
            </div>
          )}

          {loadingCatalog ? (
            <div className="mx-auto flex min-h-[65vh] max-w-sm flex-col items-center justify-center px-6 text-center">
              <Loader2 className="h-6 w-6 animate-spin text-[#E5A93C]" />
              <p className="mt-3 text-sm font-medium text-[#F4F4F6]">
                {catalogProgress ? catalogProgress.stage : 'Carregando biblioteca...'}
              </p>

              {catalogProgress && catalogProgress.total > 0 ? (
                <div className="mt-4 w-full">
                  <div className="mb-1.5 flex items-center justify-between text-xs">
                    <span className="truncate text-[#8E939E]">
                      {catalogProgress.currentTitle ||
                        `${catalogProgress.completed} de ${catalogProgress.total}`}
                    </span>
                    <span className="ml-2 shrink-0 font-semibold tabular-nums text-[#E5A93C]">
                      {Math.round(
                        (catalogProgress.completed / catalogProgress.total) * 100
                      )}
                      %
                    </span>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden rounded-full bg-white/[0.08]">
                    <div
                      className="h-full rounded-full bg-[#E5A93C] transition-all duration-300"
                      style={{
                        width: `${Math.round(
                          (catalogProgress.completed / catalogProgress.total) * 100
                        )}%`,
                      }}
                    />
                  </div>
                  <p className="mt-2 text-[11px] text-[#6E737E]">
                    {catalogProgress.completed} de {catalogProgress.total} itens
                  </p>
                </div>
              ) : (
                <p className="mt-1 text-xs text-[#6E737E]">
                  Lendo arquivos e capas da sua pasta
                </p>
              )}
            </div>
          ) : activeTab === 'home' ? (
            <HomeScreen
              activeModule={activeModule}
              publishers={publishers}
              allSeries={allSeries}
              continueReading={moduleReadingProgress}
              collectionIds={collectionSlugs}
              weeklyStats={weeklyStats}
              onContinueIssue={(p) => void handleContinueIssue(p)}
              onOpenSeries={(s) => void handleOpenSeries(s)}
              onSelectPublisher={(pub) => {
                setSelectedPublisher(pub);
                setActiveTab('explore');
              }}
              onSelectGenre={(genre) => {
                setSelectedGenre(genre);
                setActiveTab('explore');
              }}
              onToggleCollection={(slug) => void handleToggleCollection(slug)}
              onOpenExploreAll={() => {
                setSelectedPublisher(null);
                setSelectedGenre(null);
                setActiveTab('explore');
              }}
              onOpenBookSeriesMenu={() => setActiveTab('series')}
            />
          ) : activeTab === 'series' && activeModule === 'ebooks' ? (
            <BookSeriesScreen
              allBooks={allSeries}
              onOpenBook={(book) => void handleOpenSeries(book)}
            />
          ) : activeTab === 'explore' ? (
            <ExploreScreen
              activeModule={activeModule}
              publishers={publishers}
              allSeries={allSeries}
              selectedPublisher={selectedPublisher}
              selectedGenre={selectedGenre}
              onSelectPublisher={setSelectedPublisher}
              onSelectGenre={setSelectedGenre}
              onOpenSeries={(s) => void handleOpenSeries(s)}
              initialSearchOpen={exploreSearchOpen}
            />
          ) : (
            <CollectionScreen
              allSeries={allSeries}
              collectionIds={collectionSlugs}
              offlineIssueIds={offlineIssueIds}
              onOpenSeries={(s) => void handleOpenSeries(s)}
              onRemoveOfflineIssue={handleRemoveOfflineIssue}
            />
          )}
        </>
      )}

      <BottomTabBar
        activeTab={activeTab}
        activeModule={activeModule}
        onSelectTab={handleSelectTab}
        hasActiveReader={Boolean(lastReaderSession || moduleReadingProgress.length > 0)}
      />

      <AuthSyncModal
        open={authModalOpen}
        activeModule={activeModule}
        user={user}
        librarySettings={librarySettings}
        sourceMode={sourceMode}
        resyncing={resyncingCatalog}
        batchRefreshProgress={batchRefreshProgress}
        downloadNetworkMode={downloadNetworkMode}
        onChangeDownloadNetworkMode={handleChangeDownloadNetworkMode}
        onClose={() => setAuthModalOpen(false)}
        onAuthChange={() => bootstrapApp()}
        onOpenLibrarySetup={() => {
          setOnboardingRequired(false);
          setShowOnboarding(true);
        }}
        onForceResync={() => bootstrapApp({ forceReloadCatalog: true })}
        onRefreshAllMetadata={handleRefreshAllMetadata}
      />
    </div>
  );
}

export default App;
