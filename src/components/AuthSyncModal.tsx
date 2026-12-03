import { useState } from 'react';
import { Loader2, X } from 'lucide-react';
import { isSupabaseConfigured } from '../lib/supabase';
import { metadataAiService } from '../services/metadataAiService';
import type { DownloadNetworkMode } from '../services/networkPolicy';
import { syncService, type SyncUser } from '../services/syncService';
import type { AppModule, UserLibrarySettings } from '../types/comic';

interface AuthSyncModalProps {
  open: boolean;
  activeModule: AppModule;
  user: SyncUser | null;
  librarySettings: UserLibrarySettings | null;
  sourceMode: 'gdrive' | 'local' | 'demo';
  resyncing: boolean;
  batchRefreshProgress: {
    completed: number;
    total: number;
    currentTitle?: string;
  } | null;
  downloadNetworkMode: DownloadNetworkMode;
  onChangeDownloadNetworkMode: (mode: DownloadNetworkMode) => Promise<void>;
  onClose: () => void;
  onAuthChange: () => Promise<void>;
  onOpenLibrarySetup: () => void;
  onForceResync: () => Promise<void>;
  onRefreshAllMetadata: () => Promise<void>;
}

export function AuthSyncModal({
  open,
  activeModule,
  user,
  librarySettings,
  sourceMode,
  resyncing,
  batchRefreshProgress,
  downloadNetworkMode,
  onChangeDownloadNetworkMode,
  onClose,
  onAuthChange,
  onOpenLibrarySetup,
  onForceResync,
  onRefreshAllMetadata,
}: AuthSyncModalProps) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  if (!open) return null;

  const groqOk = metadataAiService.isConfigured();

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setMessage(null);
    const result = await syncService.signInWithEmail(email, password);

    if (result.error) {
      setMessage(result.error);
    } else {
      await onAuthChange();
      setMessage('Conectado! Biblioteca e progresso sincronizados.');
      onClose();
    }
    setBusy(false);
  };

  const handleSignOut = async () => {
    setBusy(true);
    await syncService.signOut();
    onClose();
    await onAuthChange();
    setBusy(false);
  };

  const handleResync = async () => {
    await onForceResync();
    onClose();
  };

  const isEbooks = activeModule === 'ebooks';
  const moduleDriveId = isEbooks
    ? librarySettings?.ebooks_gdrive_root_folder_id
    : librarySettings?.gdrive_root_folder_id;
  const moduleLocalUri = isEbooks
    ? librarySettings?.ebooks_local_directory_uri
    : librarySettings?.local_directory_uri;

  const sourceLabel =
    sourceMode === 'gdrive'
      ? isEbooks
        ? 'Livros · Google Drive'
        : 'HQs · Google Drive'
      : sourceMode === 'local'
        ? isEbooks
          ? 'Livros · Pasta Local'
          : 'HQs · Pasta Local'
        : 'Biblioteca não configurada';

  const sourceDetail =
    sourceMode === 'gdrive'
      ? moduleDriveId
        ? `Pasta ID: ${moduleDriveId.slice(0, 22)}…`
        : 'Nenhuma pasta vinculada'
      : sourceMode === 'local'
        ? moduleLocalUri || 'Diretório local ativo'
        : 'Conecte o Drive ou uma pasta local';

  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-black/75 p-4 backdrop-blur-sm sm:items-center">
      <div className="max-h-[90vh] w-full max-w-md overflow-y-auto rounded-2xl border border-white/[0.08] bg-[#13151A] p-5 shadow-2xl">
        <div className="mb-5 flex items-center justify-between">
          <h2 className="text-base font-semibold text-[#F4F4F6]">
            Conta e Biblioteca
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label="Fechar"
            className="flex h-8 w-8 items-center justify-center rounded-full bg-white/[0.06] text-[#8E939E] transition hover:text-white"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Fonte da Biblioteca */}
        <div className="mb-4 rounded-xl border border-white/[0.07] bg-[#0A0B0E] p-4">
          <p className="text-[11px] font-medium uppercase tracking-wider text-[#6E737E]">
            Fonte ativa
          </p>
          <p className="mt-1 text-sm font-semibold text-[#F4F4F6]">
            {sourceLabel}
          </p>
          <p className="mt-0.5 truncate text-xs text-[#8E939E]">
            {sourceDetail}
          </p>

          <div className="mt-3.5 grid grid-cols-2 gap-2">
            <button
              type="button"
              onClick={() => {
                onClose();
                onOpenLibrarySetup();
              }}
              className="rounded-xl border border-white/10 bg-[#13151A] px-3 py-2 text-xs font-medium text-[#F4F4F6] transition hover:border-white/25"
            >
              Trocar Fonte
            </button>

            <button
              type="button"
              disabled={resyncing || Boolean(batchRefreshProgress)}
              onClick={() => void handleResync()}
              className="rounded-xl border border-white/10 bg-[#13151A] px-3 py-2 text-xs font-medium text-[#F4F4F6] transition hover:border-white/25 disabled:opacity-50"
            >
              {resyncing ? 'Sincronizando...' : 'Re-sincronizar'}
            </button>
          </div>

          {batchRefreshProgress ? (
            <div className="mt-3 rounded-xl border border-white/[0.08] bg-[#13151A] p-3">
              <div className="flex items-center justify-between gap-2 text-xs">
                <div className="flex min-w-0 items-center gap-2">
                  <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-[#E5A93C]" />
                  <span className="truncate font-medium text-[#F4F4F6]">
                    {batchRefreshProgress.currentTitle || 'Atualizando metadados...'}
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
              <div className="mt-2 h-1.5 w-full overflow-hidden rounded-full bg-white/[0.08]">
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
              <p className="mt-1.5 text-[10px] text-[#6E737E]">
                {batchRefreshProgress.completed} de {batchRefreshProgress.total} processados
              </p>
            </div>
          ) : (
            <button
              type="button"
              disabled={resyncing}
              onClick={() => void onRefreshAllMetadata()}
              className="mt-2 w-full rounded-xl border border-white/10 bg-[#13151A] px-3 py-2 text-xs font-medium text-[#D1D5DB] transition hover:border-white/25 hover:text-white disabled:opacity-50"
            >
              Atualizar metadados de todos os {isEbooks ? 'livros' : 'quadrinhos'}
            </button>
          )}
        </div>

        {/* Preferência de Rede para Downloads */}
        <div className="mb-4 rounded-xl border border-white/[0.07] bg-[#0A0B0E] p-4">
          <div className="mb-2.5 flex items-center justify-between">
            <p className="text-xs font-semibold text-[#F4F4F6]">
              Rede para Downloads
            </p>
            <span className="text-[11px] text-[#8E939E]">
              {downloadNetworkMode === 'wifi_only'
                ? 'Somente Wi-Fi'
                : 'Wi-Fi e Móvel'}
            </span>
          </div>

          <div className="grid grid-cols-2 gap-1 rounded-xl border border-white/[0.06] bg-[#13151A] p-1">
            <button
              type="button"
              onClick={() => void onChangeDownloadNetworkMode('wifi_only')}
              className={`rounded-lg py-2 text-[11px] font-medium transition ${
                downloadNetworkMode === 'wifi_only'
                  ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                  : 'text-[#8E939E] hover:text-[#F4F4F6]'
              }`}
            >
              Somente Wi-Fi
            </button>
            <button
              type="button"
              onClick={() => void onChangeDownloadNetworkMode('any')}
              className={`rounded-lg py-2 text-[11px] font-medium transition ${
                downloadNetworkMode === 'any'
                  ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                  : 'text-[#8E939E] hover:text-[#F4F4F6]'
              }`}
            >
              Wi-Fi e Móvel
            </button>
          </div>

          <p className="mt-2 text-[11px] text-[#6E737E]">
            {downloadNetworkMode === 'wifi_only'
              ? 'Bloqueia downloads em 4G/5G para economizar dados móveis.'
              : 'Permite baixar arquivos no Wi-Fi e em rede móvel.'}
          </p>
        </div>

        {/* Status */}
        <div className="mb-5 space-y-2 rounded-xl border border-white/[0.07] bg-[#0A0B0E] p-3.5 text-xs">
          <div className="flex items-center justify-between">
            <span className="text-[#8E939E]">Metadados</span>
            <span className={groqOk ? 'font-medium text-emerald-400' : 'text-[#8E939E]'}>
              {groqOk ? 'Ativo' : 'Cache local'}
            </span>
          </div>
          <div className="flex items-center justify-between">
            <span className="text-[#8E939E]">Downloads offline</span>
            <span className="font-medium text-emerald-400">
              Criptografados (AES-256)
            </span>
          </div>
          <div className="flex items-center justify-between">
            <span className="text-[#8E939E]">Sincronização</span>
            <span
              className={
                isSupabaseConfigured ? 'font-medium text-emerald-400' : 'text-[#8E939E]'
              }
            >
              {isSupabaseConfigured ? 'Ativa' : 'Local'}
            </span>
          </div>
        </div>

        {/* Conta */}
        {user ? (
          <div className="space-y-3">
            <div className="rounded-xl border border-white/[0.07] bg-[#0A0B0E] p-3.5 text-sm text-[#F4F4F6]">
              <p className="text-[11px] text-[#8E939E]">Conectado como</p>
              <p className="mt-0.5 font-medium">{user.email ?? user.id}</p>
            </div>
            <button
              type="button"
              onClick={handleSignOut}
              disabled={busy}
              className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] py-2.5 text-xs font-medium text-[#F4F4F6] transition hover:border-white/20 hover:bg-white/[0.04]"
            >
              Sair da Conta
            </button>
          </div>
        ) : (
          <form onSubmit={handleSubmit} className="space-y-3">
            <input
              type="email"
              required
              placeholder="seu@email.com"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
            />
            <input
              type="password"
              required
              minLength={6}
              placeholder="Senha"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              className="w-full rounded-xl border border-white/10 bg-[#0A0B0E] px-3.5 py-2.5 text-sm text-[#F4F4F6] placeholder-[#6E737E] focus:border-white/25 focus:outline-none"
            />

            {message && (
              <p className="text-xs font-medium text-red-400">{message}</p>
            )}

            <button
              type="submit"
              disabled={busy || !isSupabaseConfigured}
              className="w-full rounded-xl bg-[#F4F4F6] py-2.5 text-xs font-semibold text-[#0A0B0E] transition hover:bg-white disabled:opacity-50"
            >
              {busy ? 'Entrando...' : 'Entrar'}
            </button>
          </form>
        )}
      </div>
    </div>
  );
}
