import { Search, User } from 'lucide-react';
import type { AppModule } from '../types/comic';

interface TopBarProps {
  title: string;
  activeModule: AppModule;
  onSwitchModule: (module: AppModule) => void;
  onOpenSearch: () => void;
  onOpenProfile: () => void;
  isSignedIn: boolean;
  sourceMode: 'gdrive' | 'local' | 'demo';
}

export function TopBar({
  title,
  activeModule,
  onSwitchModule,
  onOpenSearch,
  onOpenProfile,
  isSignedIn,
  sourceMode,
}: TopBarProps) {
  const sourceLabel =
    sourceMode === 'gdrive'
      ? 'Drive'
      : sourceMode === 'local'
        ? 'Local'
        : 'Demo';

  const dotColor =
    sourceMode === 'gdrive'
      ? 'bg-emerald-400'
      : sourceMode === 'local'
        ? 'bg-amber-400'
        : 'bg-zinc-500';

  return (
    <header className="sticky top-0 z-30 border-b border-white/[0.07] bg-[#0A0B0E]/85 backdrop-blur-xl pt-safe">
      <div className="mx-auto flex max-w-5xl items-center justify-between gap-2 px-4 py-3 sm:px-6">
        <div className="flex min-w-0 items-center gap-2.5">
          <img
            src="/logo.png"
            alt="Akasha"
            className="h-8 w-8 shrink-0 rounded-lg border border-white/10 object-cover"
          />
          <div className="flex min-w-0 items-baseline gap-2">
            <h1 className="truncate text-[16px] font-semibold tracking-tight text-[#F4F4F6]">
              {title === 'Início' ? 'Akasha' : title}
            </h1>
            <span className="hidden items-center gap-1.5 rounded-full border border-white/[0.08] bg-white/[0.03] px-2 py-0.5 text-[10px] font-medium text-[#8E939E] md:inline-flex">
              <span className={`h-1.5 w-1.5 rounded-full ${dotColor}`} />
              {sourceLabel}
            </span>
          </div>
        </div>

        <div className="flex items-center gap-2">
          {/* Seletor rápido de módulo: HQs vs Livros */}
          <div className="inline-flex rounded-full border border-white/[0.08] bg-[#13151A] p-0.5">
            <button
              type="button"
              onClick={() => onSwitchModule('comics')}
              className={`rounded-full px-2.5 py-1 text-[11px] font-medium transition ${
                activeModule === 'comics'
                  ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                  : 'text-[#8E939E] hover:text-[#F4F4F6]'
              }`}
            >
              HQs
            </button>
            <button
              type="button"
              onClick={() => onSwitchModule('ebooks')}
              className={`rounded-full px-2.5 py-1 text-[11px] font-medium transition ${
                activeModule === 'ebooks'
                  ? 'bg-[#F4F4F6] text-[#0A0B0E]'
                  : 'text-[#8E939E] hover:text-[#F4F4F6]'
              }`}
            >
              Livros
            </button>
          </div>

          <button
            type="button"
            onClick={onOpenSearch}
            aria-label="Buscar na biblioteca"
            className="flex h-9 w-9 items-center justify-center rounded-full border border-white/[0.08] bg-white/[0.03] text-[#8E939E] transition hover:border-white/15 hover:bg-white/[0.06] hover:text-[#F4F4F6] sm:w-auto sm:gap-2 sm:px-3"
          >
            <Search className="h-3.5 w-3.5" />
            <span className="hidden text-xs font-medium sm:inline">Buscar</span>
          </button>

          <button
            type="button"
            onClick={onOpenProfile}
            aria-label="Conta e biblioteca"
            className={`flex h-9 w-9 items-center justify-center rounded-full border transition ${
              isSignedIn
                ? 'border-white/15 bg-white/[0.07] text-[#F4F4F6] hover:bg-white/[0.12]'
                : 'border-white/[0.08] bg-white/[0.03] text-[#8E939E] hover:border-white/15 hover:text-[#F4F4F6]'
            }`}
          >
            <User className="h-4 w-4" />
          </button>
        </div>
      </div>
    </header>
  );
}
