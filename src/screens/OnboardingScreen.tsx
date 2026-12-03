import { useMemo, useRef, useState } from 'react';
import { Directory } from '@capacitor/filesystem';
import { Loader2, X } from 'lucide-react';
import { googleDriveService, type LoadedCatalog } from '../services/googleDriveService';
import { localLibraryService } from '../services/localLibraryService';
import { syncService } from '../services/syncService';
import { extractGoogleDriveFolderId } from '../utils/slug';
import type { AppModule, UserLibrarySettings } from '../types/comic';

interface OnboardingScreenProps {
  module?: AppModule;
  initialSettings?: UserLibrarySettings | null;
  canDismiss?: boolean;
  userEmail?: string;
  onDismiss?: () => void;
  onConfigured: (
    settings: UserLibrarySettings,
    preloadedCatalog?: LoadedCatalog
  ) => Promise<void> | void;
}

export function OnboardingScreen({
  module = 'comics',
  initialSettings,
  canDismiss = false,
  userEmail,
  onDismiss,
  onConfigured,
}: OnboardingScreenProps) {
  const isEbooks = module === 'ebooks';
  const [selectedMode, setSelectedMode] = useState<'gdrive' | 'local'>(
    isEbooks
      ? (initialSettings?.ebooks_source_type ?? 'gdrive')
      : (initialSettings?.source_type ?? 'gdrive')
  );
  const [driveUrl, setDriveUrl] = useState(
    isEbooks
      ? (initialSettings?.ebooks_gdrive_folder_url ??
          initialSettings?.ebooks_gdrive_root_folder_id ??
          '')
      : (initialSettings?.gdrive_folder_url ??
          initialSettings?.gdrive_root_folder_id ??
          '')
  );

  const buildMergedSettings = (update: {
    sourceType: 'gdrive' | 'local';
    driveUrl?: string | null;
    driveRootId?: string | null;
    localUri?: string | null;
  }): Omit<UserLibrarySettings, 'user_id' | 'updated_at'> => {
    if (isEbooks) {
      return {
        source_type: initialSettings?.source_type ?? 'gdrive',
        gdrive_folder_url: initialSettings?.gdrive_folder_url ?? null,
        gdrive_root_folder_id: initialSettings?.gdrive_root_folder_id ?? null,
        local_directory_uri: initialSettings?.local_directory_uri ?? null,
        ebooks_source_type: update.sourceType,
        ebooks_gdrive_folder_url:
          update.driveUrl !== undefined
            ? update.driveUrl
            : (initialSettings?.ebooks_gdrive_folder_url ?? null),
        ebooks_gdrive_root_folder_id:
          update.driveRootId !== undefined
            ? update.driveRootId
            : (initialSettings?.ebooks_gdrive_root_folder_id ?? null),
        ebooks_local_directory_uri:
          update.localUri !== undefined
            ? update.localUri
            : (initialSettings?.ebooks_local_directory_uri ?? null),
      };
    }

    return {
      source_type: update.sourceType,
      gdrive_folder_url:
        update.driveUrl !== undefined
          ? update.driveUrl
          : (initialSettings?.gdrive_folder_url ?? null),
      gdrive_root_folder_id:
        update.driveRootId !== undefined
          ? update.driveRootId
          : (initialSettings?.gdrive_root_folder_id ?? null),
      local_directory_uri:
        update.localUri !== undefined
          ? update.localUri
          : (initialSettings?.local_directory_uri ?? null),
      ebooks_source_type: initialSettings?.ebooks_source_type ?? null,
      ebooks_gdrive_folder_url: initialSettings?.ebooks_gdrive_folder_url ?? null,
      ebooks_gdrive_root_folder_id:
        initialSettings?.ebooks_gdrive_root_folder_id ?? null,
      ebooks_local_directory_uri:
        initialSettings?.ebooks_local_directory_uri ?? null,
    };
  };
  const [androidBaseDir, setAndroidBaseDir] = useState<'DOCUMENTS' | 'EXTERNAL_STORAGE'>(
    'DOCUMENTS'
  );
  const [androidSubPath, setAndroidSubPath] = useState('Alexandria');

  const [testing, setTesting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const extractedFolderId = useMemo(
    () => extractGoogleDriveFolderId(driveUrl),
    [driveUrl]
  );
  const isNativeAndroid = localLibraryService.isNativeAndroid();
  const supportsPicker = localLibraryService.supportsDirectoryPicker();

  const handleConnectDrive = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSuccessMsg(null);
    setTesting(true);

    try {
      const testResult = await googleDriveService.testFolderAccess(driveUrl);
      setSuccessMsg(
        `Pasta "${testResult.folderName}" validada (${testResult.childrenCount} itens encontrados).`
      );

      googleDriveService.setActiveRootFolderId(testResult.folderId);

      const saved = await syncService.saveUserSettings(
        buildMergedSettings({
          sourceType: 'gdrive',
          driveUrl: driveUrl.trim(),
          driveRootId: testResult.folderId,
        })
      );

      await onConfigured(saved);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Não foi possível validar o acesso à pasta do Google Drive.'
      );
    } finally {
      setTesting(false);
    }
  };

  const handlePickBrowserDirectory = async () => {
    setError(null);
    setSuccessMsg(null);

    if (!supportsPicker) {
      fileInputRef.current?.click();
      return;
    }

    setTesting(true);
    try {
      const { directoryUri, catalog } = await localLibraryService.pickBrowserDirectory();
      setSuccessMsg(
        `${catalog.series.length} série(s) detectada(s) na pasta local.`
      );

      const saved = await syncService.saveUserSettings(
        buildMergedSettings({
          sourceType: 'local',
          localUri: directoryUri,
        })
      );

      await onConfigured(saved, catalog);
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        setTesting(false);
        return;
      }
      setError(
        err instanceof Error
          ? err.message
          : 'Erro ao ler a pasta local selecionada.'
      );
    } finally {
      setTesting(false);
    }
  };

  const handleFallbackFileInput = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const files = e.target.files;
    if (!files || files.length === 0) return;

    setError(null);
    setSuccessMsg(null);
    setTesting(true);

    try {
      const { directoryUri, catalog } = await localLibraryService.loadFromFileList(files);
      setSuccessMsg(
        `${catalog.series.length} série(s) carregada(s) da pasta selecionada.`
      );

      const saved = await syncService.saveUserSettings(
        buildMergedSettings({
          sourceType: 'local',
          localUri: directoryUri,
        })
      );

      await onConfigured(saved, catalog);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Não foi possível ler os quadrinhos da pasta escolhida.'
      );
    } finally {
      setTesting(false);
      e.target.value = '';
    }
  };

  const handleConnectAndroidDir = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSuccessMsg(null);
    setTesting(true);

    try {
      const dirEnum =
        androidBaseDir === 'EXTERNAL_STORAGE'
          ? Directory.ExternalStorage
          : Directory.Documents;

      const { directoryUri, catalog } =
        await localLibraryService.loadFromCapacitorDirectory(androidSubPath, dirEnum);

      setSuccessMsg(
        `${catalog.series.length} série(s) encontrada(s) no armazenamento do aparelho.`
      );

      const saved = await syncService.saveUserSettings(
        buildMergedSettings({
          sourceType: 'local',
          localUri: directoryUri,
        })
      );

      await onConfigured(saved, catalog);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : 'Erro ao acessar o diretório no Android.'
      );
    } finally {
      setTesting(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 overflow-y-auto bg-[#0A0B0E] text-[#F4F4F6]">
      <div className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-5 py-8">
        {/* Topo */}
        <div className="mb-6 flex items-start justify-between">
          <div className="flex items-center gap-3">
            <img
              src="/logo.png"
              alt="Akasha"
              className="h-10 w-10 rounded-xl border border-white/10 object-cover"
            />
            <div>
              <p className="text-[11px] font-medium uppercase tracking-[0.14em] text-[#E5A93C]">
                {isEbooks ? 'Livros & E-books' : 'HQs & Mangás'}
              </p>
              <h1
                className="text-2xl font-semibold tracking-tight text-[#F4F4F6]"
                style={{ fontFamily: 'var(--font-serif)' }}
              >
                {isEbooks ? 'Configure seus Livros' : 'Configure suas HQs'}
              </h1>
            </div>
          </div>

          {canDismiss && onDismiss && (
            <button
              type="button"
              onClick={onDismiss}
              aria-label="Voltar"
              className="flex h-8 w-8 items-center justify-center rounded-full bg-white/[0.06] text-[#8E939E] transition hover:text-white"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>

        <p className="mb-5 text-xs leading-relaxed text-[#8E939E]">
          {userEmail ? (
            <>
              <span className="font-medium text-[#D1D5DB]">{userEmail}</span> ·{' '}
            </>
          ) : null}
          {isEbooks ? (
            <>
              Informe o link da pasta de{' '}
              <span className="font-medium text-[#F4F4F6]">Livros &amp; E-books</span>{' '}
              (independente da pasta de HQs). Formatos: EPUB, MOBI, AZW3, AZW, FB2, TXT e PDF.
            </>
          ) : (
            <>
              Informe o link da pasta de{' '}
              <span className="font-medium text-[#F4F4F6]">HQs &amp; Mangás</span>{' '}
              (independente da pasta de Livros). Formatos: CBZ, ZIP e PDF.
            </>
          )}
        </p>

        {/* Seletor de Fonte: Google Drive vs Local */}
        <div className="mb-5 grid grid-cols-2 gap-2.5">
          <button
            type="button"
            onClick={() => {
              setSelectedMode('gdrive');
              setError(null);
              setSuccessMsg(null);
            }}
            className={`rounded-xl border p-3.5 text-left transition ${
              selectedMode === 'gdrive'
                ? 'border-white/30 bg-[#171A21]'
                : 'border-white/[0.07] bg-[#13151A] hover:border-white/15'
            }`}
          >
            <p className="text-xs font-semibold text-[#F4F4F6]">Google Drive</p>
            <p className="mt-1 text-[11px] leading-snug text-[#8E939E]">
              Sincroniza entre dispositivos
            </p>
          </button>

          <button
            type="button"
            onClick={() => {
              setSelectedMode('local');
              setError(null);
              setSuccessMsg(null);
            }}
            className={`rounded-xl border p-3.5 text-left transition ${
              selectedMode === 'local'
                ? 'border-white/30 bg-[#171A21]'
                : 'border-white/[0.07] bg-[#13151A] hover:border-white/15'
            }`}
          >
            <p className="text-xs font-semibold text-[#F4F4F6]">Pasta Local</p>
            <p className="mt-1 text-[11px] leading-snug text-[#8E939E]">
              Armazenamento do dispositivo
            </p>
          </button>
        </div>

        {/* Painel da opção selecionada */}
        <div className="rounded-2xl border border-white/[0.08] bg-[#13151A] p-5">
          {selectedMode === 'gdrive' ? (
            <form onSubmit={handleConnectDrive} className="space-y-4">
              <div>
                <label className="mb-1.5 block text-xs font-medium text-[#D1D5DB]">
                  Link da pasta compartilhada do Google Drive
                </label>
                <input
                  type="text"
                  required
                  value={driveUrl}
                  onChange={(e) => {
                    setDriveUrl(e.target.value);
                    setError(null);
                  }}
                  placeholder="https://drive.google.com/drive/folders/..."
                  className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
                />

                {driveUrl.trim().length > 0 && (
                  <p className="mt-2 truncate text-[11px]">
                    {extractedFolderId ? (
                      <span className="text-[#8E939E]">
                        ID detectado:{' '}
                        <code className="font-mono text-emerald-400">
                          {extractedFolderId}
                        </code>
                      </span>
                    ) : (
                      <span className="text-amber-400">
                        Cole um link completo de pasta do Google Drive
                      </span>
                    )}
                  </p>
                )}
              </div>

              <div className="rounded-xl border border-white/[0.06] bg-[#0A0B0E] p-3 text-[11px] leading-relaxed text-[#8E939E]">
                <p className="font-medium text-[#D1D5DB]">Estrutura aceita:</p>
                <p className="mt-1">
                  {isEbooks
                    ? 'Arquivos soltos na pasta raiz ou organizados em subpastas (Autor / Coleção / Livros).'
                    : 'Editora > Série > Edições ou pastas diretas Série > Edições.'}
                </p>
                <p className="mt-1.5 text-[10px] text-[#6E737E]">
                  Compartilhe a pasta como &ldquo;Qualquer pessoa com o link (Leitor)&rdquo;.
                </p>
              </div>

              {!googleDriveService.hasApiKey() && (
                <p className="rounded-xl border border-amber-500/25 bg-amber-500/10 p-3 text-xs text-amber-300">
                  Configure <code className="font-mono">VITE_GDRIVE_API_KEY</code> no arquivo{' '}
                  <code className="font-mono">.env</code> para acessar pastas do Drive.
                </p>
              )}

              <button
                type="submit"
                disabled={testing || !extractedFolderId}
                className="flex w-full items-center justify-center gap-2 rounded-xl bg-[#F4F4F6] py-3 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white disabled:opacity-50"
              >
                {testing && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                {testing ? 'Testando acesso...' : 'Conectar pasta'}
              </button>
            </form>
          ) : isNativeAndroid ? (
            <form onSubmit={handleConnectAndroidDir} className="space-y-4">
              <p className="text-xs font-medium text-[#D1D5DB]">
                Diretório no Android
              </p>

              <div className="grid grid-cols-2 gap-2">
                <button
                  type="button"
                  onClick={() => setAndroidBaseDir('DOCUMENTS')}
                  className={`rounded-xl border px-3 py-2 text-xs font-medium ${
                    androidBaseDir === 'DOCUMENTS'
                      ? 'border-white/30 bg-white/[0.08] text-[#F4F4F6]'
                      : 'border-white/[0.07] bg-[#0A0B0E] text-[#8E939E]'
                  }`}
                >
                  Documentos
                </button>
                <button
                  type="button"
                  onClick={() => setAndroidBaseDir('EXTERNAL_STORAGE')}
                  className={`rounded-xl border px-3 py-2 text-xs font-medium ${
                    androidBaseDir === 'EXTERNAL_STORAGE'
                      ? 'border-white/30 bg-white/[0.08] text-[#F4F4F6]'
                      : 'border-white/[0.07] bg-[#0A0B0E] text-[#8E939E]'
                  }`}
                >
                  Armazenamento Interno
                </button>
              </div>

              <div>
                <label className="mb-1.5 block text-xs font-medium text-[#8E939E]">
                  Subpasta (ex: Alexandria ou Download/{isEbooks ? 'Livros' : 'HQs'})
                </label>
                <input
                  type="text"
                  value={androidSubPath}
                  onChange={(e) => setAndroidSubPath(e.target.value)}
                  placeholder="Alexandria"
                  className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
                />
              </div>

              <button
                type="submit"
                disabled={testing}
                className="flex w-full items-center justify-center gap-2 rounded-xl bg-[#F4F4F6] py-3 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white disabled:opacity-50"
              >
                {testing && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                {testing ? 'Escaneando pasta...' : 'Escanear pasta no dispositivo'}
              </button>
            </form>
          ) : (
            <div className="space-y-4">
              <div className="rounded-xl border border-white/[0.06] bg-[#0A0B0E] p-3 text-xs leading-relaxed text-[#8E939E]">
                <p className="font-medium text-[#D1D5DB]">Pasta local do computador</p>
                <p className="mt-1">
                  {isEbooks
                    ? 'Escolha a pasta com seus arquivos .epub, .mobi, .azw3, .azw, .fb2, .txt ou .pdf.'
                    : 'Escolha a pasta com suas HQs em .cbz, .zip ou .pdf.'}
                </p>
              </div>

              <input
                ref={fileInputRef}
                type="file"
                webkitdirectory=""
                multiple
                onChange={handleFallbackFileInput}
                className="hidden"
              />

              <button
                type="button"
                disabled={testing}
                onClick={() => void handlePickBrowserDirectory()}
                className="flex w-full items-center justify-center gap-2 rounded-xl bg-[#F4F4F6] py-3 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white disabled:opacity-50"
              >
                {testing && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                {testing ? 'Lendo pasta...' : 'Escolher pasta local'}
              </button>
            </div>
          )}

          {error && (
            <p className="mt-4 rounded-xl border border-red-500/25 bg-red-500/10 p-3 text-xs text-red-400">
              {error}
            </p>
          )}

          {successMsg && (
            <p className="mt-4 rounded-xl border border-emerald-500/25 bg-emerald-500/10 p-3 text-xs text-emerald-400">
              {successMsg}
            </p>
          )}
        </div>

        {canDismiss && onDismiss && (
          <button
            type="button"
            onClick={onDismiss}
            className="mt-5 w-full py-2 text-center text-xs font-medium text-[#6E737E] transition hover:text-[#F4F4F6]"
          >
            Voltar
          </button>
        )}
      </div>
    </div>
  );
}
