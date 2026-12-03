package com.app.leitor.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Tipo de biblioteca: HQs & Mangás ou Livros. */
object LibraryKind {
    const val COMICS = "comics"
    const val BOOKS = "books"
}

@Entity(tableName = "series")
data class SeriesEntity(
    @PrimaryKey val slug: String,
    val title: String,
    val publisher: String = "",
    val libraryKind: String = LibraryKind.COMICS,
    val coverPath: String? = null,
    val isFavorite: Boolean = false,
    val inCollection: Boolean = false,
    val updatedAt: Long = 0L,
    val isDirty: Boolean = false,
    /** Arquivos soltos na raiz da pasta (sem pasta de série): filtro "Avulsos". */
    @ColumnInfo(defaultValue = "0")
    val loose: Boolean = false,
    /** Série de livro (saga) detectada no nome do arquivo; agrupa livros soltos. */
    val sagaName: String? = null,
    /** Número de ordem na saga (1, 2, 2.5…). */
    val sagaIndex: Float? = null,
    /** Origem da saga: 0 = nome do arquivo (sync reescreve), 1 = metadados (OPF/IA), 2 = editado à mão (intocável). */
    @ColumnInfo(defaultValue = "0")
    val sagaSource: Int = 0,
    /** Saga (OPF/IA/manual) ainda não enviada ao Supabase (`book_series_overrides`). */
    @ColumnInfo(defaultValue = "0")
    val sagaDirty: Boolean = false,
    /** Epoch millis UTC da última mudança da saga (LWW entre aparelhos). */
    @ColumnInfo(defaultValue = "0")
    val sagaUpdatedAt: Long = 0L,
    /** Quando os metadados (OPF/IA) já foram consultados para a saga; 0 = falta consultar. */
    @ColumnInfo(defaultValue = "0")
    val sagaCheckedAt: Long = 0L,
)

@Entity(
    tableName = "editions",
    foreignKeys = [ForeignKey(SeriesEntity::class, ["slug"], ["seriesSlug"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("seriesSlug")],
)
data class EditionEntity(
    /** Drive file id ou `local:{slug}:{arquivo}` (mesmo item_key do app Web); chave do Supabase. */
    @PrimaryKey val fileId: String,
    /** URI SAF (pasta local) ou vazio para Drive. */
    val sourceUri: String = "",
    val seriesSlug: String,
    val title: String,
    val format: String, // cbz | zip | pdf | epub
    val sortOrder: Int = 0,
    val sizeBytes: Long = 0L,
    val coverPath: String? = null,
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "reading_progress",
    indices = [Index("seriesSlug"), Index("isDirty")],
)
data class ReadingProgressEntity(
    @PrimaryKey val fileId: String,
    val seriesSlug: String,
    val currentPage: Int = 1,
    val totalPages: Int = 1,
    val isCompleted: Boolean = false,
    /** Epoch millis em UTC; Last-Write-Wins. */
    val updatedAt: Long = 0L,
    val isDirty: Boolean = false,
    /** Posição exata no EPUB (JSON `BookLocator`), só local. Pull remoto zera e o leitor usa a proporção da página. */
    val locator: String? = null,
)

@Entity(tableName = "annotations", indices = [Index("fileId"), Index("isDirty")])
data class AnnotationEntity(
    @PrimaryKey val id: String,
    val fileId: String,
    val page: Int,
    val note: String = "",
    val isBookmark: Boolean = false,
    val isFavorite: Boolean = false,
    val updatedAt: Long = 0L,
    val isDeleted: Boolean = false,
    val isDirty: Boolean = false,
    /** "" = anotação por página (HQs/PDF); [AnnotationKind] nos livros EPUB. */
    val kind: String = "",
    /** Posição no EPUB (JSON `BookLocator`: capítulo + intervalo de caracteres). */
    val locator: String = "",
    /** Trecho destacado. */
    val quote: String = "",
    /** Cor do destaque (yellow, green, blue, pink, purple). */
    val color: String = "",
)

object AnnotationKind {
    const val BOOKMARK = "bookmark"
    const val HIGHLIGHT = "highlight"
}

@Entity(tableName = "series_metadata")
data class SeriesMetadataEntity(
    @PrimaryKey val seriesSlug: String,
    val cleanTitle: String,
    val authors: String = "",
    val synopsis: String = "",
    val releasePeriod: String = "",
    val status: String = "",
    val genresJson: String = "[]",
    val updatedAt: Long = 0L,
    val isDirty: Boolean = false,
)

object DownloadStatus {
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val DONE = "done"
    const val FAILED = "failed"
}

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val fileId: String,
    val status: String = DownloadStatus.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val totalChunks: Int = 0,
    val updatedAt: Long = 0L,
)

/** "Página 1 e não concluída" = não iniciada (é como a leitura fica depois de "Resetar leitura"). */
val ReadingProgressEntity.isStarted: Boolean get() = isCompleted || currentPage > 1

/**
 * Uma leitura completa de uma edição (calendário de leituras): começo, fim e tempo ativo.
 * Reler cria outra linha. Sincroniza com `reading_history` (LWW por `updatedAt`, tombstone em `isDeleted`).
 */
@Entity(tableName = "reading_history", indices = [Index("fileId"), Index("isDirty"), Index("finishedAt")])
data class ReadingHistoryEntity(
    @PrimaryKey val id: String,
    val fileId: String,
    val seriesSlug: String,
    val title: String,
    val seriesTitle: String,
    val libraryKind: String,
    /** Epoch millis UTC. */
    val startedAt: Long,
    /** null = em andamento. */
    val finishedAt: Long? = null,
    /** Tempo com o leitor aberto e em uso. */
    val activeMs: Long = 0L,
    val updatedAt: Long = 0L,
    val isDeleted: Boolean = false,
    val isDirty: Boolean = false,
)

/**
 * Tempo e páginas lidos num dia (fuso do aparelho), por edição e por aparelho
 * (`id = dia|fileId|aparelho`): dois aparelhos somam em vez de sobrescrever.
 */
@Entity(tableName = "reading_days", indices = [Index("day"), Index("isDirty")])
data class ReadingDayEntity(
    @PrimaryKey val id: String,
    /** yyyy-MM-dd. */
    val day: String,
    val fileId: String,
    val libraryKind: String,
    val activeMs: Long = 0L,
    val pages: Int = 0,
    val updatedAt: Long = 0L,
    val isDirty: Boolean = false,
)
