import { supabase } from '../lib/supabase';
import { offlineStorage } from './offlineStorage';
import type { ReadingProgress, UserLibrarySettings } from '../types/comic';

export interface SyncUser {
  id: string;
  email?: string;
  mustChangePassword?: boolean;
}

export const syncService = {
  async getCurrentUser(): Promise<SyncUser | null> {
    if (!supabase) return null;
    const { data } = await supabase.auth.getUser();
    if (!data.user) return null;
    return {
      id: data.user.id,
      email: data.user.email,
      mustChangePassword: Boolean(data.user.user_metadata?.must_change_password),
    };
  },

  async signInWithEmail(email: string, password: string): Promise<{ error?: string }> {
    if (!supabase) {
      return { error: 'Supabase não configurado no .env.' };
    }
    const { error } = await supabase.auth.signInWithPassword({ email, password });
    return error ? { error: error.message } : {};
  },

  async updatePasswordAndClearTempFlag(newPassword: string): Promise<{ error?: string }> {
    if (!supabase) {
      return { error: 'Supabase não configurado no .env.' };
    }
    const { error } = await supabase.auth.updateUser({
      password: newPassword,
      data: { must_change_password: false },
    });
    return error ? { error: error.message } : {};
  },

  async signOut(): Promise<void> {
    if (supabase) {
      await supabase.auth.signOut();
    }
    await offlineStorage.clearLocalLibrarySettings();
  },

  /**
   * Busca as configurações de biblioteca do usuário autenticado (`user_settings`) no Supabase
   * (com cache local vinculado ao `user_id` caso esteja offline).
   */
  async getUserSettings(): Promise<UserLibrarySettings | null> {
    if (!supabase) return null;

    const user = await this.getCurrentUser();
    if (!user) return null;

    const { data, error } = await supabase
      .from('user_settings')
      .select('*')
      .eq('user_id', user.id)
      .maybeSingle();

    if (!error && data) {
      const settings: UserLibrarySettings = {
        user_id: data.user_id,
        source_type: data.source_type === 'local' ? 'local' : 'gdrive',
        gdrive_folder_url: data.gdrive_folder_url ?? null,
        gdrive_root_folder_id: data.gdrive_root_folder_id ?? null,
        local_directory_uri: data.local_directory_uri ?? null,
        ebooks_source_type:
          data.ebooks_source_type === 'local'
            ? 'local'
            : data.ebooks_source_type === 'gdrive'
              ? 'gdrive'
              : null,
        ebooks_gdrive_folder_url: data.ebooks_gdrive_folder_url ?? null,
        ebooks_gdrive_root_folder_id: data.ebooks_gdrive_root_folder_id ?? null,
        ebooks_local_directory_uri: data.ebooks_local_directory_uri ?? null,
        updated_at: data.updated_at,
      };
      await offlineStorage.saveLocalLibrarySettings(settings);
      return settings;
    }

    // Usuário logado sem registro na tabela `user_settings` -> dispara Onboarding!
    if (!error && !data) {
      return null;
    }

    // Fallback offline apenas se o cache local pertencer ao mesmo usuário
    const cached = await offlineStorage.getLocalLibrarySettings();
    return cached && cached.user_id === user.id ? cached : null;
  },

  /**
   * Salva a configuração de biblioteca (`gdrive` ou `local`) localmente e na tabela
   * `user_settings` do Supabase para sincronizar automaticamente entre dispositivos.
   */
  async saveUserSettings(
    settings: Omit<UserLibrarySettings, 'user_id' | 'updated_at'>
  ): Promise<UserLibrarySettings> {
    const now = new Date().toISOString();
    const record: UserLibrarySettings = {
      ...settings,
      updated_at: now,
    };

    if (supabase) {
      const user = await this.getCurrentUser();
      if (user) {
        record.user_id = user.id;
        const { error } = await supabase.from('user_settings').upsert(
          {
            user_id: user.id,
            source_type: record.source_type,
            gdrive_folder_url: record.gdrive_folder_url ?? null,
            gdrive_root_folder_id: record.gdrive_root_folder_id ?? null,
            local_directory_uri: record.local_directory_uri ?? null,
            ebooks_source_type: record.ebooks_source_type ?? null,
            ebooks_gdrive_folder_url: record.ebooks_gdrive_folder_url ?? null,
            ebooks_gdrive_root_folder_id: record.ebooks_gdrive_root_folder_id ?? null,
            ebooks_local_directory_uri: record.ebooks_local_directory_uri ?? null,
            updated_at: now,
          },
          { onConflict: 'user_id' }
        );
        if (error) {
          console.error('[syncService] Erro ao salvar user_settings:', error);
          throw new Error(`Erro ao salvar configurações no Supabase: ${error.message}`);
        }
      }
    }

    await offlineStorage.saveLocalLibrarySettings(record);
    return record;
  },

  /**
   * Salva progresso localmente (imediato / offline-first) e sincroniza no Supabase
   * via upsert na constraint única (user_id, item_key).
   */
  async saveReadingProgress(
    progress: Omit<ReadingProgress, 'percentage' | 'is_completed' | 'updated_at'>
  ): Promise<ReadingProgress> {
    const safeTotal = Math.max(1, progress.total_pages);
    const safePage = Math.max(1, Math.min(progress.current_page, safeTotal));
    const percentage = Math.round((safePage / safeTotal) * 100);
    const isCompleted = safePage >= safeTotal || percentage >= 98;
    const now = new Date().toISOString();

    const record: ReadingProgress = {
      ...progress,
      current_page: safePage,
      total_pages: safeTotal,
      percentage,
      is_completed: isCompleted,
      updated_at: now,
    };

    await offlineStorage.saveReadingProgressLocal(record);

    if (supabase) {
      const user = await this.getCurrentUser();
      if (user) {
        await supabase.from('reading_progress').upsert(
          {
            user_id: user.id,
            item_key: record.item_key,
            series_slug: record.series_slug,
            series_title: record.series_title,
            issue_title: record.issue_title,
            current_page: record.current_page,
            total_pages: record.total_pages,
            percentage: record.percentage,
            is_completed: record.is_completed,
            updated_at: record.updated_at,
          },
          { onConflict: 'user_id,item_key' }
        );
      }
    }

    return record;
  },

  /**
   * Puxa progresso remoto do Supabase e mescla com o IndexedDB (last-write-wins por updated_at).
   */
  async syncAllProgress(): Promise<ReadingProgress[]> {
    const localList = await offlineStorage.getAllReadingProgress();
    const merged = new Map<string, ReadingProgress>(
      localList.map((item) => [item.item_key, item])
    );

    if (supabase) {
      const user = await this.getCurrentUser();
      if (user) {
        const { data } = await supabase
          .from('reading_progress')
          .select('*')
          .eq('user_id', user.id)
          .order('updated_at', { ascending: false });

        if (data) {
          for (const row of data) {
            const local = merged.get(row.item_key);
            const remoteTime = new Date(row.updated_at).getTime();
            const localTime = local ? new Date(local.updated_at).getTime() : 0;

            if (!local || remoteTime >= localTime) {
              const remoteRecord: ReadingProgress = {
                id: row.id,
                user_id: row.user_id,
                item_key: row.item_key,
                series_slug: row.series_slug,
                series_title: row.series_title,
                issue_title: row.issue_title,
                current_page: row.current_page,
                total_pages: row.total_pages,
                percentage: Number(row.percentage),
                is_completed: Boolean(row.is_completed),
                updated_at: row.updated_at,
                cover_url: local?.cover_url,
                publisher_name: local?.publisher_name,
              };
              merged.set(row.item_key, remoteRecord);
              await offlineStorage.saveReadingProgressLocal(remoteRecord);
            }
          }
        }
      }
    }

    return Array.from(merged.values()).sort(
      (a, b) => new Date(b.updated_at).getTime() - new Date(a.updated_at).getTime()
    );
  },

  /**
   * Alterna série na coleção do usuário (local + Supabase) usando `series_slug`.
   */
  async toggleCollection(seriesSlug: string, currentlyIn: boolean): Promise<boolean> {
    const nextState = !currentlyIn;
    await offlineStorage.setCollectionLocal(seriesSlug, nextState);

    if (supabase) {
      const user = await this.getCurrentUser();
      if (user) {
        // Remoção vira tombstone (deleted_at), igual ao Android: a remoção chega aos outros aparelhos via LWW.
        const now = new Date().toISOString();
        const { error } = await supabase.from('user_collection').upsert(
          {
            user_id: user.id,
            series_slug: seriesSlug,
            updated_at: now,
            deleted_at: nextState ? null : now,
          },
          { onConflict: 'user_id,series_slug' }
        );
        // Banco ainda sem as colunas novas (migração não aplicada): comportamento antigo.
        if (error) {
          if (nextState) {
            await supabase
              .from('user_collection')
              .upsert({ user_id: user.id, series_slug: seriesSlug }, { onConflict: 'user_id,series_slug' });
          } else {
            await supabase
              .from('user_collection')
              .delete()
              .eq('user_id', user.id)
              .eq('series_slug', seriesSlug);
          }
        }
      }
    }

    return nextState;
  },

  async syncCollection(): Promise<Set<string>> {
    const localSlugs = await offlineStorage.getCollectionSlugs();

    if (supabase) {
      const user = await this.getCurrentUser();
      if (user) {
        let rows: { series_slug: string; deleted_at?: string | null }[] | null = null;
        const withTombstone = await supabase
          .from('user_collection')
          .select('series_slug, deleted_at')
          .eq('user_id', user.id);
        if (!withTombstone.error) {
          rows = withTombstone.data;
        } else {
          // Banco sem a coluna deleted_at: só a lista de favoritos ativos.
          const legacy = await supabase
            .from('user_collection')
            .select('series_slug')
            .eq('user_id', user.id);
          rows = legacy.data;
        }

        for (const row of rows ?? []) {
          if (row.deleted_at) {
            // Removido em outro aparelho (tombstone).
            localSlugs.delete(row.series_slug);
            await offlineStorage.setCollectionLocal(row.series_slug, false);
          } else {
            localSlugs.add(row.series_slug);
            await offlineStorage.setCollectionLocal(row.series_slug, true);
          }
        }
      }
    }

    return localSlugs;
  },
};
