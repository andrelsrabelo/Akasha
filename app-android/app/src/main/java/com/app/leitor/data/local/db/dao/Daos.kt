package com.app.leitor.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.app.leitor.data.local.db.entity.AnnotationEntity
import com.app.leitor.data.local.db.entity.DownloadEntity
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.local.db.entity.SeriesMetadataEntity
import kotlinx.coroutines.flow.Flow

data class RecentRead(
    @androidx.room.Embedded val progress: ReadingProgressEntity,
    val editionTitle: String,
    val seriesTitle: String?,
    val coverPath: String?,
    val publisher: String? = null,
)

/** Editora agrupada a partir da pasta `Editora > Série` (Início > Editoras & Selos). */
data class PublisherSummary(val name: String, val seriesCount: Int, val editionCount: Int)

/** Próxima edição a ler de uma série (primeira não concluída). */
data class NextEdition(val fileId: String, val title: String, val hasProgress: Boolean)

/** Atividade recente (últimos 7 dias) para o card de ritmo do Início. */
data class ActivityStats(val opened: Int, val completed: Int)

/** Série com contagens + sinopse/gêneros em cache (Explorar). */
data class SeriesOverview(
    @androidx.room.Embedded val series: SeriesEntity,
    val editionCount: Int,
    val downloadedCount: Int = 0,
    val completedCount: Int = 0,
    val synopsis: String? = null,
    val genresJson: String? = null,
    val lastReadAt: Long? = null,
)

/** Linha da tela Downloads: download + edição + série + progresso. */
data class DownloadItem(
    @androidx.room.Embedded val download: DownloadEntity,
    val editionTitle: String,
    val format: String,
    val sizeBytes: Long,
    val seriesSlug: String?,
    val seriesTitle: String?,
    val coverPath: String?,
    val libraryKind: String?,
    val currentPage: Int?,
    val totalPages: Int?,
    val isCompleted: Boolean?,
)

data class KindCount(val kind: String, val n: Int)

/** Contagens por série: edições, baixadas (offline) e concluídas (para os badges). */
private const val SERIES_COUNTS =
    "(SELECT COUNT(*) FROM editions e WHERE e.seriesSlug = s.slug) AS editionCount, " +
        "(SELECT COUNT(*) FROM downloads d JOIN editions e ON e.fileId = d.fileId WHERE e.seriesSlug = s.slug AND d.status = 'done') AS downloadedCount, " +
        "(SELECT COUNT(*) FROM reading_progress p JOIN editions e ON e.fileId = p.fileId WHERE e.seriesSlug = s.slug AND p.isCompleted = 1) AS completedCount"

data class SeriesWithCount(
    @androidx.room.Embedded val series: SeriesEntity,
    val editionCount: Int,
    val downloadedCount: Int = 0,
    val completedCount: Int = 0,
)

@Dao
interface SeriesDao {
    @Query("SELECT * FROM series WHERE libraryKind = :kind ORDER BY title COLLATE NOCASE")
    fun observeByKind(kind: String): Flow<List<SeriesEntity>>

    @Query("SELECT * FROM series WHERE slug = :slug")
    fun observe(slug: String): Flow<SeriesEntity?>

    @Query(
        "SELECT s.*, " + SERIES_COUNTS + " " +
            "FROM series s WHERE s.libraryKind = :kind ORDER BY s.title COLLATE NOCASE",
    )
    fun observeWithCount(kind: String): Flow<List<SeriesWithCount>>

    @Query("SELECT s.*, " + SERIES_COUNTS + " FROM series s WHERE s.slug = :slug")
    fun observeWithCountBySlug(slug: String): Flow<SeriesWithCount?>

    /** Mais lidas primeiro (nº de edições com progresso, depois leitura mais recente); completa com o resto da biblioteca. */
    @Query(
        "SELECT s.*, " + SERIES_COUNTS + " FROM series s LEFT JOIN reading_progress p ON p.seriesSlug = s.slug " +
            "WHERE s.libraryKind = :kind " +
            "GROUP BY s.slug ORDER BY COUNT(p.fileId) DESC, MAX(p.updatedAt) DESC, s.title COLLATE NOCASE LIMIT :limit",
    )
    fun observeMostRead(kind: String, limit: Int): Flow<List<SeriesWithCount>>

    /** Candidatas ao destaque da semana: só séries com capa salva. */
    @Query("SELECT slug FROM series WHERE coverPath IS NOT NULL AND libraryKind = :kind ORDER BY slug")
    fun observeFeaturedCandidates(kind: String): Flow<List<String>>

    @Query(
        "SELECT s.publisher AS name, COUNT(DISTINCT s.slug) AS seriesCount, COUNT(e.fileId) AS editionCount " +
            "FROM series s LEFT JOIN editions e ON e.seriesSlug = s.slug WHERE s.publisher != '' AND s.libraryKind = :kind " +
            "GROUP BY s.publisher ORDER BY editionCount DESC, s.publisher COLLATE NOCASE",
    )
    fun observePublishers(kind: String): Flow<List<PublisherSummary>>

    /** `publisher` vazio = biblioteca inteira (do módulo). */
    @Query(
        "SELECT s.*, " + SERIES_COUNTS + ", m.synopsis AS synopsis, m.genresJson AS genresJson, " +
            "(SELECT MAX(p.updatedAt) FROM reading_progress p WHERE p.seriesSlug = s.slug) AS lastReadAt " +
            "FROM series s LEFT JOIN series_metadata m ON m.seriesSlug = s.slug " +
            "WHERE s.libraryKind = :kind AND (:publisher = '' OR s.publisher = :publisher) ORDER BY s.title COLLATE NOCASE",
    )
    fun observeOverview(kind: String, publisher: String): Flow<List<SeriesOverview>>

    @Query("SELECT s.libraryKind AS kind, COUNT(e.fileId) AS n FROM editions e JOIN series s ON s.slug = e.seriesSlug GROUP BY s.libraryKind")
    fun observeEditionCountByKind(): Flow<List<KindCount>>

    @Query(
        "SELECT s.libraryKind AS kind, COUNT(*) AS n FROM reading_progress p JOIN series s ON s.slug = p.seriesSlug " +
            "WHERE p.isCompleted = 1 GROUP BY s.libraryKind",
    )
    fun observeCompletedByKind(): Flow<List<KindCount>>

    @Query("SELECT COUNT(*) FROM series")
    suspend fun count(): Int

    @Query("SELECT slug FROM series WHERE libraryKind = :kind")
    suspend fun slugsByKind(kind: String): List<String>

    /** Não sobrescreve favorito/coleção/capa de séries já existentes. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<SeriesEntity>)

    /**
     * Sync da biblioteca. A saga dos livros vem só dos metadados (1) ou da edição manual (2); o que
     * sobrou da versão antiga que lia o nome do arquivo (0) é apagado aqui.
     */
    @Query(
        "UPDATE series SET title = :title, publisher = :publisher, loose = :loose, " +
            "sagaName = CASE WHEN sagaSource >= 1 THEN sagaName ELSE NULL END, " +
            "sagaIndex = CASE WHEN sagaSource >= 1 THEN sagaIndex ELSE NULL END WHERE slug = :slug",
    )
    suspend fun updateInfo(slug: String, title: String, publisher: String, loose: Boolean)

    /**
     * Saga vinda dos metadados do arquivo (OPF) ou da IA. Não mexe em edição manual e só marca
     * para enviar ao Supabase quando algo mudou (abrir o livro de novo não gera envio).
     */
    @Query(
        "UPDATE series SET sagaName = :name, sagaIndex = :index, sagaSource = 1, sagaDirty = 1, sagaUpdatedAt = :now " +
            "WHERE slug = :slug AND sagaSource < 2 AND (sagaName IS NOT :name OR sagaIndex IS NOT :index OR sagaSource != 1)",
    )
    suspend fun setSagaFromMetadata(slug: String, name: String, index: Float?, now: Long)

    /**
     * Livros (série com um único arquivo) cuja saga ainda não foi conferida nos metadados.
     * Saga do nome do arquivo (0) também entra: os metadados têm prioridade sobre ela.
     */
    @Query(
        "SELECT s.* FROM series s WHERE s.libraryKind = :kind AND s.sagaSource = 0 AND s.sagaCheckedAt = 0 " +
            "AND (SELECT COUNT(*) FROM editions e WHERE e.seriesSlug = s.slug) = 1 ORDER BY s.title COLLATE NOCASE",
    )
    suspend fun sagaUnchecked(kind: String): List<SeriesEntity>

    @Query("UPDATE series SET sagaCheckedAt = :now WHERE slug IN (:slugs)")
    suspend fun markSagaChecked(slugs: List<String>, now: Long)

    /** "Atualizar metadados": consulta de novo os livros que não foram editados à mão nem resolvidos. */
    @Query("UPDATE series SET sagaCheckedAt = 0 WHERE libraryKind = :kind AND sagaSource = 0")
    suspend fun resetSagaChecked(kind: String)

    /** Nomes de saga já em uso (a IA reaproveita o nome exato, para não separar a mesma coleção). */
    @Query("SELECT DISTINCT sagaName FROM series WHERE libraryKind = :kind AND sagaSource >= 1 AND sagaName IS NOT NULL")
    suspend fun knownSagaNames(kind: String): List<String>

    /** Edição manual (nome vazio = volta ao nome do arquivo). Sempre sincroniza. */
    @Query(
        "UPDATE series SET sagaName = :name, sagaIndex = :index, sagaSource = :source, sagaDirty = 1, sagaUpdatedAt = :now " +
            "WHERE slug = :slug",
    )
    suspend fun setSagaManual(slug: String, name: String?, index: Float?, source: Int, now: Long)

    /** Sagas pendentes de envio (`book_series_overrides`). */
    @Query("SELECT * FROM series WHERE sagaDirty = 1")
    suspend fun sagaDirty(): List<SeriesEntity>

    @Query("UPDATE series SET sagaDirty = 0 WHERE slug = :slug AND sagaUpdatedAt = :ts")
    suspend fun markSagaClean(slug: String, ts: Long)

    /** Saga vinda de outro aparelho: só aplica se for mais nova e não houver mudança local pendente (LWW). */
    @Query(
        "UPDATE series SET sagaName = :name, sagaIndex = :index, sagaSource = :source, sagaUpdatedAt = :ts " +
            "WHERE slug = :slug AND sagaDirty = 0 AND sagaUpdatedAt < :ts",
    )
    suspend fun applyRemoteSaga(slug: String, name: String?, index: Float?, source: Int, ts: Long)

    /** Remove séries sem nenhuma edição (arquivos removidos da origem). */
    @Query("DELETE FROM series WHERE libraryKind = :kind AND NOT EXISTS (SELECT 1 FROM editions e WHERE e.seriesSlug = series.slug)")
    suspend fun deleteEmpty(kind: String)

    /** Capa da série = capa da primeira edição que já tenha capa salva. */
    @Query(
        "UPDATE series SET coverPath = (SELECT e.coverPath FROM editions e WHERE e.seriesSlug = series.slug " +
            "AND e.coverPath IS NOT NULL ORDER BY e.sortOrder LIMIT 1) WHERE coverPath IS NULL",
    )
    suspend fun fillMissingCovers()

    @Query("SELECT * FROM series ORDER BY title COLLATE NOCASE")
    suspend fun listAll(): List<SeriesEntity>

    @Query("UPDATE series SET coverPath = :path WHERE slug = :slug")
    suspend fun setCover(slug: String, path: String?)

    @Query("UPDATE series SET coverPath = NULL WHERE coverPath = :path")
    suspend fun clearCoverByPath(path: String)

    @Query("DELETE FROM series WHERE libraryKind = :kind")
    suspend fun deleteByKind(kind: String)

    @Query("SELECT * FROM series WHERE isDirty = 1")
    suspend fun dirty(): List<SeriesEntity>

    @Query("SELECT * FROM series WHERE slug = :slug")
    suspend fun get(slug: String): SeriesEntity?

    // ---- Coleção/favoritos (espelha `user_collection` do Supabase) ----
    @Query(
        "SELECT s.*, " + SERIES_COUNTS + " " +
            "FROM series s WHERE s.inCollection = 1 ORDER BY s.title COLLATE NOCASE",
    )
    fun observeCollection(): Flow<List<SeriesWithCount>>

    @Query(
        "SELECT s.*, " + SERIES_COUNTS + " " +
            "FROM series s WHERE s.inCollection = 1 AND s.libraryKind = :kind ORDER BY s.title COLLATE NOCASE",
    )
    fun observeCollectionByKind(kind: String): Flow<List<SeriesWithCount>>

    @Query("UPDATE series SET inCollection = :value, isDirty = 1, updatedAt = :ts WHERE slug = :slug")
    suspend fun setCollection(slug: String, value: Boolean, ts: Long)

    @Query("UPDATE series SET isDirty = 0 WHERE slug = :slug AND updatedAt = :ts")
    suspend fun markClean(slug: String, ts: Long)

    @Query("SELECT slug FROM series WHERE inCollection = 1 AND isDirty = 0")
    suspend fun cleanCollectionSlugs(): List<String>

    /** Aplica o estado remoto apenas em séries sem mudança local pendente. */
    @Query("UPDATE series SET inCollection = :value WHERE slug IN (:slugs) AND isDirty = 0")
    suspend fun applyRemoteCollection(slugs: List<String>, value: Boolean)
}

@Dao
interface EditionDao {
    @Query(
        "SELECT e.fileId AS fileId, e.title AS title, (p.fileId IS NOT NULL) AS hasProgress FROM editions e " +
            "LEFT JOIN reading_progress p ON p.fileId = e.fileId WHERE e.seriesSlug = :slug " +
            "AND (p.isCompleted IS NULL OR p.isCompleted = 0) ORDER BY e.sortOrder, e.title COLLATE NOCASE LIMIT 1",
    )
    fun observeNextToRead(slug: String): Flow<NextEdition?>

    @Query("SELECT * FROM editions WHERE seriesSlug = :slug ORDER BY sortOrder, title COLLATE NOCASE")
    fun observeBySeries(slug: String): Flow<List<EditionEntity>>

    @Query("SELECT * FROM editions WHERE fileId = :fileId")
    suspend fun get(fileId: String): EditionEntity?

    @Query("SELECT * FROM editions WHERE seriesSlug = :slug ORDER BY sortOrder, title COLLATE NOCASE")
    suspend fun listBySeries(slug: String): List<EditionEntity>

    @Query(
        "SELECT e.* FROM editions e JOIN series s ON s.slug = e.seriesSlug WHERE s.libraryKind = :kind",
    )
    suspend fun listByKind(kind: String): List<EditionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<EditionEntity>)

    @Query("UPDATE editions SET title = :title, sortOrder = :sortOrder, sizeBytes = :size, sourceUri = :uri, seriesSlug = :slug WHERE fileId = :fileId")
    suspend fun updateInfo(fileId: String, title: String, sortOrder: Int, size: Long, uri: String, slug: String)

    @Query("DELETE FROM editions WHERE fileId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("UPDATE editions SET coverPath = :path WHERE fileId = :fileId")
    suspend fun setCover(fileId: String, path: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<EditionEntity>)
}

/** Percentual lido por série (0 = não iniciado ou resetado; 100 = concluído). */
data class SeriesPercent(val slug: String, val percent: Int)

@Dao
interface ProgressDao {
    /** Maior percentual entre as edições de cada série (para "Continuar Livro 2 (64%)"). */
    @Query(
        "SELECT e.seriesSlug AS slug, MAX(CASE WHEN p.isCompleted = 1 THEN 100 WHEN p.currentPage <= 1 THEN 0 " +
            "ELSE p.currentPage * 100 / MAX(p.totalPages, 1) END) AS percent " +
            "FROM reading_progress p JOIN editions e ON e.fileId = p.fileId GROUP BY e.seriesSlug",
    )
    fun observePercentBySeries(): Flow<List<SeriesPercent>>

    /** Edições com leitura desde `since` (o Room guarda só a posição atual, não o histórico de sessões). */
    @Query(
        "SELECT COUNT(*) AS opened, COALESCE(SUM(p.isCompleted), 0) AS completed " +
            "FROM reading_progress p JOIN series s ON s.slug = p.seriesSlug WHERE p.updatedAt >= :since AND s.libraryKind = :kind",
    )
    fun observeActivitySince(kind: String, since: Long): Flow<ActivityStats>

    @Query("SELECT * FROM reading_progress WHERE fileId = :fileId")
    fun observe(fileId: String): Flow<ReadingProgressEntity?>

    @Query("SELECT * FROM reading_progress ORDER BY updatedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ReadingProgressEntity>>

    @Query("SELECT * FROM reading_progress WHERE isDirty = 1")
    suspend fun dirty(): List<ReadingProgressEntity>

    @Query("SELECT * FROM reading_progress WHERE fileId = :fileId")
    suspend fun get(fileId: String): ReadingProgressEntity?

    @Query("SELECT * FROM reading_progress WHERE seriesSlug = :slug")
    fun observeBySeries(slug: String): Flow<List<ReadingProgressEntity>>

    /** Só limpa o dirty se a linha não mudou desde o snapshot enviado (evita perder virada de página). */
    @Query("UPDATE reading_progress SET isDirty = 0 WHERE fileId = :fileId AND updatedAt = :ts")
    suspend fun markClean(fileId: String, ts: Long)

    @Query(
        "SELECT p.*, e.title AS editionTitle, s.title AS seriesTitle, s.coverPath AS coverPath, s.publisher AS publisher " +
            "FROM reading_progress p JOIN editions e ON e.fileId = p.fileId " +
            "JOIN series s ON s.slug = e.seriesSlug WHERE s.libraryKind = :kind AND (p.isCompleted = 1 OR p.currentPage > 1) ORDER BY p.updatedAt DESC LIMIT :limit",
    )
    fun observeRecentReads(kind: String, limit: Int): Flow<List<RecentRead>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ReadingProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ReadingProgressEntity>)
}

@Dao
interface AnnotationDao {
    @Query("SELECT * FROM annotations WHERE fileId = :fileId AND isDeleted = 0 ORDER BY page")
    fun observeByFile(fileId: String): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotations WHERE isDirty = 1")
    suspend fun dirty(): List<AnnotationEntity>

    @Query("SELECT * FROM annotations WHERE id = :id")
    suspend fun get(id: String): AnnotationEntity?

    @Query("UPDATE annotations SET isDirty = 0 WHERE id = :id AND updatedAt = :ts")
    suspend fun markClean(id: String, ts: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AnnotationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<AnnotationEntity>)
}

@Dao
interface MetadataDao {
    @Query("SELECT * FROM series_metadata WHERE seriesSlug = :slug")
    suspend fun get(slug: String): SeriesMetadataEntity?

    @Query("SELECT * FROM series_metadata WHERE seriesSlug = :slug")
    fun observe(slug: String): Flow<SeriesMetadataEntity?>

    @Query("SELECT * FROM series_metadata WHERE isDirty = 1")
    suspend fun dirty(): List<SeriesMetadataEntity>

    @Query("UPDATE series_metadata SET isDirty = 0 WHERE seriesSlug = :slug AND updatedAt = :ts")
    suspend fun markClean(slug: String, ts: Long)

    @Query("SELECT seriesSlug FROM series_metadata WHERE synopsis != '' AND seriesSlug IN (:slugs)")
    suspend fun existingSlugs(slugs: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SeriesMetadataEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<SeriesMetadataEntity>)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query(
        "SELECT d.*, e.title AS editionTitle, e.format AS format, e.sizeBytes AS sizeBytes, s.slug AS seriesSlug, " +
            "s.title AS seriesTitle, COALESCE(e.coverPath, s.coverPath) AS coverPath, s.libraryKind AS libraryKind, " +
            "p.currentPage AS currentPage, p.totalPages AS totalPages, p.isCompleted AS isCompleted " +
            "FROM downloads d JOIN editions e ON e.fileId = d.fileId LEFT JOIN series s ON s.slug = e.seriesSlug " +
            "LEFT JOIN reading_progress p ON p.fileId = d.fileId ORDER BY d.updatedAt DESC",
    )
    fun observeItems(): Flow<List<DownloadItem>>

    @Query("SELECT * FROM downloads WHERE fileId = :fileId")
    fun observe(fileId: String): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads WHERE status = :status ORDER BY updatedAt")
    suspend fun byStatus(status: String): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE fileId = :fileId")
    suspend fun get(fileId: String): DownloadEntity?

    /** Próximo da fila (FIFO). */
    @Query("SELECT * FROM downloads WHERE status = 'queued' ORDER BY updatedAt LIMIT 1")
    suspend fun nextQueued(): DownloadEntity?

    /** Após morte do processo: o que estava "running" volta para a fila. */
    @Query("UPDATE downloads SET status = 'queued' WHERE status = 'running'")
    suspend fun requeueRunning()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: DownloadEntity)

    @Query("DELETE FROM downloads WHERE fileId = :fileId")
    suspend fun delete(fileId: String)
}

/** Leitura do histórico com capa (edição ou série). */
data class HistoryRow(
    @androidx.room.Embedded val entry: com.app.leitor.data.local.db.entity.ReadingHistoryEntity,
    val coverPath: String?,
)

@Dao
interface HistoryDao {
    @Query(
        "SELECT h.*, COALESCE(e.coverPath, s.coverPath) AS coverPath FROM reading_history h " +
            "LEFT JOIN editions e ON e.fileId = h.fileId LEFT JOIN series s ON s.slug = h.seriesSlug " +
            "WHERE h.isDeleted = 0 AND h.libraryKind = :kind ORDER BY COALESCE(h.finishedAt, h.startedAt) DESC",
    )
    fun observeByKind(kind: String): Flow<List<HistoryRow>>

    /** Leitura em andamento desta edição. */
    @Query("SELECT * FROM reading_history WHERE fileId = :fileId AND finishedAt IS NULL AND isDeleted = 0 ORDER BY startedAt DESC LIMIT 1")
    suspend fun active(fileId: String): com.app.leitor.data.local.db.entity.ReadingHistoryEntity?

    @Query("SELECT * FROM reading_history WHERE fileId IN (:fileIds) AND finishedAt IS NULL AND isDeleted = 0")
    suspend fun activeFor(fileIds: List<String>): List<com.app.leitor.data.local.db.entity.ReadingHistoryEntity>

    @Query("SELECT * FROM reading_history WHERE id = :id")
    suspend fun get(id: String): com.app.leitor.data.local.db.entity.ReadingHistoryEntity?

    @Query("SELECT * FROM reading_history WHERE isDirty = 1")
    suspend fun dirty(): List<com.app.leitor.data.local.db.entity.ReadingHistoryEntity>

    @Query("UPDATE reading_history SET isDirty = 0 WHERE id = :id AND updatedAt = :ts")
    suspend fun markClean(id: String, ts: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: com.app.leitor.data.local.db.entity.ReadingHistoryEntity)
}

@Dao
interface ReadingDayDao {
    @Query("SELECT * FROM reading_days WHERE libraryKind = :kind")
    fun observeByKind(kind: String): Flow<List<com.app.leitor.data.local.db.entity.ReadingDayEntity>>

    @Query("SELECT * FROM reading_days WHERE id = :id")
    suspend fun get(id: String): com.app.leitor.data.local.db.entity.ReadingDayEntity?

    @Query("SELECT * FROM reading_days WHERE isDirty = 1")
    suspend fun dirty(): List<com.app.leitor.data.local.db.entity.ReadingDayEntity>

    @Query("UPDATE reading_days SET isDirty = 0 WHERE id = :id AND updatedAt = :ts")
    suspend fun markClean(id: String, ts: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: com.app.leitor.data.local.db.entity.ReadingDayEntity)
}
