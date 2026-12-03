package com.app.leitor.data.repository

import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.db.dao.AnnotationDao
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.AnnotationEntity
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

// ---- DTOs (compatíveis com o schema do app Web) ----

@Serializable
private data class ProgressWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("item_key") val itemKey: String,
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("series_title") val seriesTitle: String,
    @SerialName("issue_title") val issueTitle: String,
    @SerialName("current_page") val currentPage: Int,
    @SerialName("total_pages") val totalPages: Int,
    val percentage: Double,
    @SerialName("is_completed") val isCompleted: Boolean,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
private data class ProgressRow(
    @SerialName("item_key") val itemKey: String,
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("current_page") val currentPage: Int,
    @SerialName("total_pages") val totalPages: Int,
    @SerialName("is_completed") val isCompleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
private data class AnnotationRow(
    val id: String,
    @SerialName("item_key") val itemKey: String,
    val page: Int,
    val note: String = "",
    @SerialName("is_bookmark") val isBookmark: Boolean = false,
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: String,
    val kind: String? = null,
    val locator: String? = null,
    val quote: String? = null,
    val color: String? = null,
)

@Serializable
private data class AnnotationWrite(
    @SerialName("user_id") val userId: String,
    val id: String,
    @SerialName("item_key") val itemKey: String,
    val page: Int,
    val note: String,
    @SerialName("is_bookmark") val isBookmark: Boolean,
    @SerialName("is_deleted") val isDeleted: Boolean,
    @SerialName("updated_at") val updatedAt: String,
    val kind: String,
    val locator: String,
    val quote: String,
    val color: String,
)

@Serializable
private data class CollectionWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("updated_at") val updatedAt: String,
    /** Tombstone: preenchido ao remover dos favoritos (null = favorito ativo). Enviado sempre, para limpar o tombstone ao re-adicionar. */
    @SerialName("deleted_at") val deletedAt: String?,
)

@Serializable
private data class CollectionRow(
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

/** Série/ordem de um livro (OPF, IA ou edição manual), igual em todos os aparelhos. */
@Serializable
private data class SagaRow(
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("saga_name") val sagaName: String? = null,
    @SerialName("saga_index") val sagaIndex: Float? = null,
    @SerialName("saga_source") val sagaSource: Int = 0,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
private data class SagaWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("saga_name") val sagaName: String?,
    @SerialName("saga_index") val sagaIndex: Float?,
    @SerialName("saga_source") val sagaSource: Int,
    @SerialName("updated_at") val updatedAt: String,
)

/** Janela de empate de relógio entre aparelhos: dentro dela, o progresso mais avançado vence. */
internal const val PROGRESS_TIE_WINDOW_MS = 60_000L

/** Página 1 e não concluído = leitura zerada (reset). Reset nunca entra no desempate por página. */
internal fun isResetProgress(page: Int, completed: Boolean): Boolean = page <= 1 && !completed

internal enum class ProgressWinner { REMOTE, LOCAL, NONE }

/**
 * Resolve o conflito de progresso entre o local e o remoto (LWW com desempate).
 * - Relógios distantes (> 60 s): LWW puro pelo `updated_at` (UTC).
 * - Empate (<= 60 s) sem reset em nenhum lado: vence a leitura mais avançada (página / concluído).
 * - Reset (página 1 não concluída) não é desempatado: o timestamp mais novo vence, para respeitar "Resetar leitura".
 */
internal fun resolveProgressConflict(
    localPage: Int,
    localCompleted: Boolean,
    localTs: Long,
    remotePage: Int,
    remoteCompleted: Boolean,
    remoteTs: Long,
): ProgressWinner {
    val tie = kotlin.math.abs(remoteTs - localTs) <= PROGRESS_TIE_WINDOW_MS
    val reset = isResetProgress(localPage, localCompleted) || isResetProgress(remotePage, remoteCompleted)
    if (tie && !reset) {
        val remoteAhead = remotePage > localPage || (remotePage == localPage && remoteCompleted && !localCompleted)
        val localAhead = localPage > remotePage || (localPage == remotePage && localCompleted && !remoteCompleted)
        if (remoteAhead) return ProgressWinner.REMOTE
        if (localAhead) return ProgressWinner.LOCAL
    }
    return when {
        remoteTs > localTs -> ProgressWinner.REMOTE
        localTs > remoteTs -> ProgressWinner.LOCAL
        else -> ProgressWinner.NONE
    }
}

/**
 * Sync Local-First de progresso, anotações e favoritos (coleção) com o Supabase.
 * Push: linhas `isDirty` -> upsert. Pull: incremental por `updated_at` (cursor). Conflito: Last-Write-Wins (UTC).
 * Cada etapa é independente: uma tabela ausente (ex.: migração pendente) não bloqueia as demais.
 */
@Singleton
class SyncRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val prefs: AppPreferences,
    private val progressDao: ProgressDao,
    private val annotationDao: AnnotationDao,
    private val seriesDao: SeriesDao,
    private val editionDao: EditionDao,
    private val metadata: MetadataRepository,
    private val history: HistorySync,
) {
    /** @return true se tudo sincronizou (ou não há usuário); false => o WorkManager tenta de novo. */
    suspend fun syncAll(): Boolean {
        val uid = supabase.auth.currentUserOrNull()?.id ?: return true
        val failures = mutableListOf<String>()
        // Pull antes de push: se outro aparelho (ex.: PC/Web) avançou mais recentemente,
        // o pull atualiza o Room e limpa o isDirty obsoleto antes de enviarmos para o servidor.
        step(failures, "pullProgress") { pullProgress(uid) }
        step(failures, "pushProgress") { pushProgress(uid) }
        step(failures, "pullAnnotations") { pullAnnotations(uid) }
        step(failures, "pushAnnotations") { pushAnnotations(uid) }
        step(failures, "pushCollection") { pushCollection(uid) }
        step(failures, "pullCollection") { pullCollection(uid) }
        step(failures, "pullSagas") { pullSagas(uid) }
        step(failures, "pushSagas") { pushSagas(uid) }
        step(failures, "pushMetadata") { metadata.pushDirty() }
        step(failures, "pullHistory") { history.pullHistory(uid) }
        step(failures, "pushHistory") { history.pushHistory(uid) }
        step(failures, "pullDays") { history.pullDays(uid) }
        step(failures, "pushDays") { history.pushDays(uid) }
        // Estado visível na tela de Perfil ("Última sincronização: há 5 min" / "Falha ao sincronizar").
        prefs.setReadingSyncResult(failed = failures.isNotEmpty())
        return failures.isEmpty()
    }

    /** Executa uma etapa isolada: a falha de uma tabela (ex.: migração pendente) não derruba as outras. */
    private suspend fun step(failures: MutableList<String>, name: String, block: suspend () -> Unit) {
        runCatching { block() }.onFailure {
            android.util.Log.w("SyncRepo", "Falha em $name: ${it.message}")
            failures += name
        }
    }

    // ---------------- Progresso (reading_progress) ----------------

    private suspend fun pushProgress(uid: String) {
        val dirty = progressDao.dirty()
        if (dirty.isEmpty()) return
        val rows = dirty.map { p ->
            val edition = editionDao.get(p.fileId)
            val series = seriesDao.get(p.seriesSlug)
            val total = p.totalPages.coerceAtLeast(1)
            ProgressWrite(
                userId = uid,
                itemKey = p.fileId,
                seriesSlug = p.seriesSlug,
                seriesTitle = series?.title ?: p.seriesSlug,
                issueTitle = edition?.title?.substringBeforeLast('.') ?: p.fileId,
                currentPage = p.currentPage.coerceIn(1, total),
                totalPages = total,
                percentage = (p.currentPage.coerceIn(1, total) * 100.0 / total).roundToInt().toDouble(),
                isCompleted = p.isCompleted,
                updatedAt = Instant.ofEpochMilli(p.updatedAt).toString(),
            )
        }
        rows.chunked(100).forEach { chunk ->
            supabase.from("reading_progress").upsert(chunk) { onConflict = "user_id,item_key" }
        }
        // Só limpa se a linha não mudou durante o envio.
        dirty.forEach { progressDao.markClean(it.fileId, it.updatedAt) }
    }

    private suspend fun pullProgress(uid: String) {
        var cursor = prefs.cursor("progress")
        while (true) {
            val rows = supabase.from("reading_progress").select {
                filter {
                    eq("user_id", uid)
                    if (cursor != null) gt("updated_at", cursor!!)
                }
                order("updated_at", Order.ASCENDING)
                limit(500)
            }.decodeList<ProgressRow>()
            if (rows.isEmpty()) break
            for (r in rows) {
                val remoteTs = parseMillis(r.updatedAt)
                val local = progressDao.get(r.itemKey)
                val remoteEntity = ReadingProgressEntity(
                    fileId = r.itemKey,
                    seriesSlug = r.seriesSlug,
                    currentPage = r.currentPage,
                    totalPages = r.totalPages,
                    isCompleted = r.isCompleted,
                    updatedAt = remoteTs,
                    isDirty = false,
                )
                if (local == null) {
                    progressDao.upsert(remoteEntity)
                    continue
                }
                when (
                    resolveProgressConflict(
                        localPage = local.currentPage,
                        localCompleted = local.isCompleted,
                        localTs = local.updatedAt,
                        remotePage = r.currentPage,
                        remoteCompleted = r.isCompleted,
                        remoteTs = remoteTs,
                    )
                ) {
                    ProgressWinner.REMOTE -> progressDao.upsert(remoteEntity)
                    ProgressWinner.LOCAL -> if (local.updatedAt <= remoteTs) {
                        // Local venceu pelo desempate (relógio igual/anterior): regrava com timestamp
                        // maior que o remoto, senão o trigger LWW do servidor descartaria o envio.
                        progressDao.upsert(local.copy(isDirty = true, updatedAt = remoteTs + 1))
                    }
                    ProgressWinner.NONE -> Unit
                }
            }
            cursor = parseInstant(rows.last().updatedAt).toString()
            prefs.setCursor("progress", cursor!!)
            if (rows.size < 500) break
        }
    }

    // ---------------- Anotações (reading_annotations) ----------------

    private suspend fun pushAnnotations(uid: String) {
        val dirty = annotationDao.dirty()
        if (dirty.isEmpty()) return
        val rows = dirty.map {
            AnnotationWrite(
                uid, it.id, it.fileId, it.page.coerceAtLeast(1), it.note, it.isBookmark, it.isDeleted,
                Instant.ofEpochMilli(it.updatedAt).toString(), it.kind, it.locator, it.quote, it.color,
            )
        }
        rows.chunked(100).forEach { chunk ->
            supabase.from("reading_annotations").upsert(chunk) { onConflict = "user_id,id" }
        }
        dirty.forEach { annotationDao.markClean(it.id, it.updatedAt) }
    }

    private suspend fun pullAnnotations(uid: String) {
        var cursor = prefs.cursor("annotations")
        while (true) {
            val rows = supabase.from("reading_annotations").select {
                filter {
                    eq("user_id", uid)
                    if (cursor != null) gt("updated_at", cursor!!)
                }
                order("updated_at", Order.ASCENDING)
                limit(500)
            }.decodeList<AnnotationRow>()
            if (rows.isEmpty()) break
            for (r in rows) {
                val remoteTs = parseMillis(r.updatedAt)
                val local = annotationDao.get(r.id)
                if (local == null || remoteTs > local.updatedAt) {
                    annotationDao.upsert(
                        AnnotationEntity(
                            id = r.id,
                            fileId = r.itemKey,
                            page = r.page,
                            note = r.note,
                            isBookmark = r.isBookmark,
                            updatedAt = remoteTs,
                            isDeleted = r.isDeleted,
                            isDirty = false,
                            kind = r.kind.orEmpty(),
                            locator = r.locator.orEmpty(),
                            quote = r.quote.orEmpty(),
                            color = r.color.orEmpty(),
                        ),
                    )
                }
            }
            cursor = parseInstant(rows.last().updatedAt).toString()
            prefs.setCursor("annotations", cursor!!)
            if (rows.size < 500) break
        }
    }

    // ---------------- Favoritos / coleção (user_collection) ----------------

    /** Remoção vira tombstone (`deleted_at`), não DELETE: outro aparelho recebe a remoção feita offline via LWW. */
    private suspend fun pushCollection(uid: String) {
        for (s in seriesDao.dirty()) {
            val updatedAt = Instant.ofEpochMilli(s.updatedAt).toString()
            supabase.from("user_collection").upsert(
                CollectionWrite(
                    userId = uid,
                    seriesSlug = s.slug,
                    updatedAt = updatedAt,
                    deletedAt = if (s.inCollection) null else updatedAt,
                ),
            ) { onConflict = "user_id,series_slug" }
            seriesDao.markClean(s.slug, s.updatedAt)
        }
    }

    /** Coleção é pequena: pull completo; só toca em séries sem alteração local pendente. */
    private suspend fun pullCollection(uid: String) {
        val remote = supabase.from("user_collection").select { filter { eq("user_id", uid) } }
            .decodeList<CollectionRow>().filter { it.deletedAt == null }.map { it.seriesSlug }.toSet()
        val localClean = seriesDao.cleanCollectionSlugs().toSet()
        (remote - localClean).toList().chunked(500).forEach { seriesDao.applyRemoteCollection(it, true) }
        (localClean - remote).toList().chunked(500).forEach { seriesDao.applyRemoteCollection(it, false) }
    }

    // ---------------- Sagas de livros (book_series_overrides) ----------------

    private suspend fun pushSagas(uid: String) {
        val dirty = seriesDao.sagaDirty()
        if (dirty.isEmpty()) return
        val rows = dirty.map {
            SagaWrite(uid, it.slug, it.sagaName, it.sagaIndex, it.sagaSource, Instant.ofEpochMilli(it.sagaUpdatedAt).toString())
        }
        rows.chunked(100).forEach { chunk ->
            supabase.from("book_series_overrides").upsert(chunk) { onConflict = "user_id,series_slug" }
        }
        dirty.forEach { seriesDao.markSagaClean(it.slug, it.sagaUpdatedAt) }
    }

    /**
     * Pull completo (são poucas linhas: só livros com série vinda de OPF/IA/edição manual).
     * Sem cursor: um livro que só aparece no aparelho depois ainda recebe a série.
     */
    private suspend fun pullSagas(uid: String) {
        val rows = supabase.from("book_series_overrides").select { filter { eq("user_id", uid) } }
            .decodeList<SagaRow>()
        for (r in rows) {
            seriesDao.applyRemoteSaga(r.seriesSlug, r.sagaName, r.sagaIndex, r.sagaSource, parseMillis(r.updatedAt))
        }
    }

    private fun parseInstant(s: String): Instant = OffsetDateTime.parse(s).toInstant()
    private fun parseMillis(s: String): Long = parseInstant(s).toEpochMilli()
}
