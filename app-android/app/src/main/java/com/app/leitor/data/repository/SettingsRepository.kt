package com.app.leitor.data.repository

import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.FolderConfig
import com.app.leitor.data.local.datastore.SourceType
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** Linha de `user_settings` (leitura). Suporta tanto `ebooks_*` (app Web) quanto `books_*` (Android). */
@Serializable
private data class UserSettingsRow(
    @SerialName("source_type") val sourceType: String? = null,
    @SerialName("gdrive_folder_url") val gdriveFolderUrl: String? = null,
    @SerialName("gdrive_root_folder_id") val gdriveRootFolderId: String? = null,
    @SerialName("local_directory_uri") val localDirectoryUri: String? = null,
    @SerialName("ebooks_source_type") val ebooksSourceType: String? = null,
    @SerialName("ebooks_gdrive_folder_url") val ebooksGdriveFolderUrl: String? = null,
    @SerialName("ebooks_gdrive_root_folder_id") val ebooksGdriveRootFolderId: String? = null,
    @SerialName("ebooks_local_directory_uri") val ebooksLocalDirectoryUri: String? = null,
    @SerialName("books_source_type") val booksSourceType: String? = null,
    @SerialName("books_gdrive_folder_url") val booksGdriveFolderUrl: String? = null,
    @SerialName("books_gdrive_root_folder_id") val booksGdriveRootFolderId: String? = null,
    @SerialName("books_local_directory_uri") val booksLocalDirectoryUri: String? = null,
)

/**
 * Escrita: `ebooks_*` é a fonte canônica da pasta de Livros (mesmas colunas do app Web).
 * `books_*` não é mais gravado; o trigger da migração 20261203 mantém o espelho para clientes antigos.
 */
@Serializable
private data class UserSettingsWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("source_type") val sourceType: String,
    @SerialName("gdrive_folder_url") val gdriveFolderUrl: String?,
    @SerialName("gdrive_root_folder_id") val gdriveRootFolderId: String?,
    @SerialName("local_directory_uri") val localDirectoryUri: String?,
    @SerialName("ebooks_source_type") val ebooksSourceType: String?,
    @SerialName("ebooks_gdrive_folder_url") val ebooksGdriveFolderUrl: String?,
    @SerialName("ebooks_gdrive_root_folder_id") val ebooksGdriveRootFolderId: String?,
    @SerialName("ebooks_local_directory_uri") val ebooksLocalDirectoryUri: String?,
)

/** Escrita legada (só HQs): usada se a migração dos campos de Livros ainda não foi aplicada. */
@Serializable
private data class UserSettingsLegacyWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("source_type") val sourceType: String,
    @SerialName("gdrive_folder_url") val gdriveFolderUrl: String?,
    @SerialName("gdrive_root_folder_id") val gdriveRootFolderId: String?,
    @SerialName("local_directory_uri") val localDirectoryUri: String?,
)

data class RemoteFolders(val comics: FolderConfig?, val books: FolderConfig?)

@Singleton
class SettingsRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val prefs: AppPreferences,
) {
    /**
     * Busca as pastas no perfil do Supabase (aparelho novo). Pastas do tipo "local" são
     * específicas do aparelho (URI SAF) e por isso ignoradas. Retorna null se nada utilizável.
     */
    suspend fun pullRemoteFolders(): RemoteFolders? = runCatching {
        val uid = supabase.auth.currentUserOrNull()?.id ?: return null
        val row = supabase.from("user_settings").select { filter { eq("user_id", uid) } }
            .decodeSingleOrNull<UserSettingsRow>() ?: return null

        val comics = FolderConfig(
            sourceType = row.sourceType ?: SourceType.GDRIVE,
            gdriveFolderUrl = row.gdriveFolderUrl,
            gdriveRootFolderId = row.gdriveRootFolderId,
            localDirectoryUri = row.localDirectoryUri,
        ).takeIf { it.isConfigured && it.sourceType == SourceType.GDRIVE }
        // Lê `ebooks_*` (canônico). `books_*` só entra como fallback enquanto a migração 20261204 não foi aplicada.
        val books = FolderConfig(
            sourceType = row.ebooksSourceType ?: row.booksSourceType ?: SourceType.GDRIVE,
            gdriveFolderUrl = row.ebooksGdriveFolderUrl ?: row.booksGdriveFolderUrl,
            gdriveRootFolderId = row.ebooksGdriveRootFolderId ?: row.booksGdriveRootFolderId,
            localDirectoryUri = row.ebooksLocalDirectoryUri ?: row.booksLocalDirectoryUri,
        ).takeIf { it.isConfigured && it.sourceType == SourceType.GDRIVE }

        if (comics == null && books == null) null else RemoteFolders(comics, books)
    }.getOrNull()

    /** Envia as pastas ao Supabase se houver mudança local pendente (`settingsDirty`). */
    suspend fun pushIfDirty(): Boolean {
        val s = prefs.settings.first()
        if (!s.settingsDirty) return true
        val uid = supabase.auth.currentUserOrNull()?.id ?: return false
        val c = s.comicsFolder
        val b = s.booksFolder
        val ok = runCatching {
            supabase.from("user_settings").upsert(
                UserSettingsWrite(
                    userId = uid,
                    sourceType = c?.sourceType ?: SourceType.GDRIVE,
                    gdriveFolderUrl = c?.gdriveFolderUrl,
                    gdriveRootFolderId = c?.gdriveRootFolderId,
                    localDirectoryUri = c?.localDirectoryUri,
                    ebooksSourceType = b?.sourceType,
                    ebooksGdriveFolderUrl = b?.gdriveFolderUrl,
                    ebooksGdriveRootFolderId = b?.gdriveRootFolderId,
                    ebooksLocalDirectoryUri = b?.localDirectoryUri,
                ),
            ) { onConflict = "user_id" }
        }.isSuccess || runCatching {
            supabase.from("user_settings").upsert(
                UserSettingsLegacyWrite(
                    userId = uid,
                    sourceType = c?.sourceType ?: SourceType.GDRIVE,
                    gdriveFolderUrl = c?.gdriveFolderUrl,
                    gdriveRootFolderId = c?.gdriveRootFolderId,
                    localDirectoryUri = c?.localDirectoryUri,
                ),
            ) { onConflict = "user_id" }
        }.isSuccess
        if (ok) prefs.setSettingsDirty(false)
        return ok
    }
}
