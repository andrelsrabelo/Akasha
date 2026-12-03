import { BookOpen, Bookmark, Compass, Home, Layers } from 'lucide-react';
import type { AppModule, AppTab } from '../types/comic';

interface BottomTabBarProps {
  activeTab: AppTab;
  activeModule: AppModule;
  onSelectTab: (tab: AppTab) => void;
  hasActiveReader: boolean;
}

const COMICS_TABS: Array<{ id: AppTab; label: string; icon: typeof Home }> = [
  { id: 'home', label: 'Início', icon: Home },
  { id: 'explore', label: 'Explorar', icon: Compass },
  { id: 'collection', label: 'Coleção', icon: Bookmark },
  { id: 'reader', label: 'Leitor', icon: BookOpen },
];

const EBOOKS_TABS: Array<{ id: AppTab; label: string; icon: typeof Home }> = [
  { id: 'home', label: 'Início', icon: Home },
  { id: 'series', label: 'Séries', icon: Layers },
  { id: 'explore', label: 'Explorar', icon: Compass },
  { id: 'collection', label: 'Coleção', icon: Bookmark },
  { id: 'reader', label: 'Leitor', icon: BookOpen },
];

export function BottomTabBar({
  activeTab,
  activeModule,
  onSelectTab,
  hasActiveReader,
}: BottomTabBarProps) {
  const tabs = activeModule === 'ebooks' ? EBOOKS_TABS : COMICS_TABS;

  return (
    <nav
      aria-label="Navegação principal"
      className="fixed bottom-0 left-0 right-0 z-40 border-t border-white/[0.07] bg-[#0A0B0E]/90 backdrop-blur-2xl pb-safe"
    >
      <div className="mx-auto flex max-w-md items-center justify-around px-2 py-2">
        {tabs.map((tab) => {
          const Icon = tab.icon;
          const isActive = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              onClick={() => onSelectTab(tab.id)}
              className={`relative flex flex-1 flex-col items-center justify-center gap-1 rounded-xl py-1.5 transition-colors ${
                isActive
                  ? 'text-[#F4F4F6]'
                  : 'text-[#6E737E] hover:text-[#B4B9C4]'
              }`}
            >
              <div className="relative">
                <Icon className="h-[19px] w-[19px]" strokeWidth={isActive ? 2.2 : 1.7} />
                {tab.id === 'reader' && hasActiveReader && !isActive && (
                  <span className="absolute -right-1 -top-0.5 h-1.5 w-1.5 rounded-full bg-[#E5A93C]" />
                )}
              </div>
              <span
                className={`text-[10px] tracking-tight ${
                  isActive ? 'font-semibold text-[#F4F4F6]' : 'font-medium'
                }`}
              >
                {tab.label}
              </span>
              {isActive && (
                <span className="absolute bottom-0 h-[2px] w-4 rounded-full bg-[#E5A93C]" />
              )}
            </button>
          );
        })}
      </div>
    </nav>
  );
}
