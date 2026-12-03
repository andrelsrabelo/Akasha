import type { AppModule, UserLibrarySettings } from '../types/comic';

interface ModuleSelectScreenProps {
  userEmail?: string;
  librarySettings: UserLibrarySettings | null;
  onSelectModule: (module: AppModule) => void;
  onSignOut: () => Promise<void>;
}

export function ModuleSelectScreen({
  userEmail,
  librarySettings,
  onSelectModule,
  onSignOut,
}: ModuleSelectScreenProps) {
  const hasComicsConfigured = Boolean(
    librarySettings &&
      (librarySettings.source_type === 'local'
        ? librarySettings.local_directory_uri
        : librarySettings.gdrive_root_folder_id)
  );

  const hasEbooksConfigured = Boolean(
    librarySettings &&
      (librarySettings.ebooks_source_type === 'local'
        ? librarySettings.ebooks_local_directory_uri
        : librarySettings.ebooks_gdrive_root_folder_id)
  );

  return (
    <div className="flex min-h-screen flex-col items-center justify-center bg-[#0A0B0E] px-4 py-10 text-[#F4F4F6]">
      <div className="w-full max-w-2xl">
        <div className="mb-10 flex flex-col items-center text-center">
          <img
            src="/logo.png"
            alt="Akasha"
            className="h-10 w-10 rounded-xl border border-white/10 object-cover"
          />
          <h1
            className="mt-4 text-3xl font-semibold tracking-tight text-[#F4F4F6] sm:text-4xl"
            style={{ fontFamily: 'var(--font-serif)' }}
          >
            Qual biblioteca deseja abrir?
          </h1>
          <p className="mt-2 text-xs text-[#8E939E]">
            {userEmail ? userEmail : 'Escolha um módulo para continuar'}
          </p>
        </div>

        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {/* Módulo HQs & Mangás */}
          <button
            type="button"
            onClick={() => onSelectModule('comics')}
            className="group flex flex-col justify-between rounded-2xl border border-white/[0.08] bg-[#13151A] p-6 text-left transition hover:border-white/25 hover:bg-[#171A21] active:scale-[0.99]"
          >
            <div>
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-medium uppercase tracking-[0.14em] text-[#E5A93C]">
                  01 · Quadrinhos
                </span>
                <span
                  className={`text-[11px] font-medium ${
                    hasComicsConfigured ? 'text-emerald-400' : 'text-[#6E737E]'
                  }`}
                >
                  {hasComicsConfigured ? 'Configurada' : 'Configurar'}
                </span>
              </div>

              <h2
                className="mt-4 text-2xl font-semibold tracking-tight text-[#F4F4F6]"
                style={{ fontFamily: 'var(--font-serif)' }}
              >
                Biblioteca de HQs
              </h2>
              <p className="mt-2 text-xs leading-relaxed text-[#8E939E]">
                Quadrinhos, graphic novels e mangás organizados por editoras, séries e arcos.
              </p>

              <p className="mt-4 text-[11px] font-medium tracking-wide text-[#6E737E]">
                CBZ · ZIP · PDF
              </p>
            </div>

            <div className="mt-6 flex items-center justify-between border-t border-white/[0.06] pt-4 text-xs font-medium text-[#F4F4F6]">
              <span>Abrir HQs</span>
              <span className="text-[#8E939E] transition group-hover:translate-x-0.5 group-hover:text-white">
                →
              </span>
            </div>
          </button>

          {/* Módulo Livros & E-books */}
          <button
            type="button"
            onClick={() => onSelectModule('ebooks')}
            className="group flex flex-col justify-between rounded-2xl border border-white/[0.08] bg-[#13151A] p-6 text-left transition hover:border-white/25 hover:bg-[#171A21] active:scale-[0.99]"
          >
            <div>
              <div className="flex items-center justify-between">
                <span className="text-[11px] font-medium uppercase tracking-[0.14em] text-[#E5A93C]">
                  02 · Livros
                </span>
                <span
                  className={`text-[11px] font-medium ${
                    hasEbooksConfigured ? 'text-emerald-400' : 'text-[#6E737E]'
                  }`}
                >
                  {hasEbooksConfigured ? 'Configurada' : 'Configurar'}
                </span>
              </div>

              <h2
                className="mt-4 text-2xl font-semibold tracking-tight text-[#F4F4F6]"
                style={{ fontFamily: 'var(--font-serif)' }}
              >
                Biblioteca de Livros
              </h2>
              <p className="mt-2 text-xs leading-relaxed text-[#8E939E]">
                Leitor editorial para e-books com temas escuro, sépia e claro, sumário e ajuste de fonte.
              </p>

              <p className="mt-4 text-[11px] font-medium tracking-wide text-[#6E737E]">
                EPUB · MOBI · AZW3 · AZW · FB2 · TXT · PDF
              </p>
            </div>

            <div className="mt-6 flex items-center justify-between border-t border-white/[0.06] pt-4 text-xs font-medium text-[#F4F4F6]">
              <span>Abrir Livros</span>
              <span className="text-[#8E939E] transition group-hover:translate-x-0.5 group-hover:text-white">
                →
              </span>
            </div>
          </button>
        </div>

        <button
          type="button"
          onClick={() => void onSignOut()}
          className="mx-auto mt-8 block text-xs font-medium text-[#6E737E] transition hover:text-[#F4F4F6]"
        >
          Sair da conta
        </button>
      </div>
    </div>
  );
}
