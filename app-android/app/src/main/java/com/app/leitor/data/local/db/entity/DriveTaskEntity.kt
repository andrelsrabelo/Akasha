package com.app.leitor.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index

/** Tipos de tarefa da fila de capas/Drive (Plano §2.1). SCAN_FOLDER e FETCH_AI_METADATA continuam fora desta fila. */
object DriveTaskType {
    const val EXTRACT_COVER = "EXTRACT_COVER"   // capa a partir do arquivo (1ª página), HQs e livros locais/Drive
    const val FETCH_BOOK_COVER = "FETCH_BOOK_COVER" // capa de livro pela internet (PT-BR primeiro)
}

/** Estados da tarefa. Tarefas concluídas são removidas da fila. */
object DriveTaskStatus {
    const val PENDING = "PENDING"
    const val RUNNING = "RUNNING"
    const val RETRY_WAIT = "RETRY_WAIT"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val FAILED = "FAILED"

    /** Estados que o motor ainda vai executar (FAILED só volta quando a biblioteca é rebuscada). */
    val ACTIVE: List<String> = listOf(PENDING, RUNNING, RETRY_WAIT, RATE_LIMITED)
}

/**
 * Fila persistente de trabalho em segundo plano (Room). Uma linha por (tipo, série).
 * Prioridade: 0 = P0 (aberta pelo usuário), 1 = P1 (visível), 2 = P2 (restante da biblioteca).
 */
@Entity(
    tableName = "drive_task_queue",
    primaryKeys = ["taskType", "targetId"],
    indices = [Index(value = ["status", "priority", "nextRunAt"])],
)
data class DriveTaskEntity(
    val taskType: String,
    /** seriesSlug. */
    val targetId: String,
    val priority: Int,
    val status: String = DriveTaskStatus.PENDING,
    /** Falhas comuns (rede/erro) desde a última tentativa bem-sucedida. */
    val attemptCount: Int = 0,
    /** Epoch millis: a tarefa só é executada a partir deste instante (backoff / pausa do Drive). */
    val nextRunAt: Long = 0L,
    val lastError: String? = null,
    val createdAt: Long,
)
