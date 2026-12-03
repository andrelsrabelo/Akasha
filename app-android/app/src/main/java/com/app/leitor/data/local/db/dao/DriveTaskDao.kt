package com.app.leitor.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.app.leitor.data.local.db.entity.DriveTaskEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DriveTaskDao {
    /** Enfileira sem sobrescrever: tarefa já existente (ex.: em backoff) mantém o estado atual. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(tasks: List<DriveTaskEntity>): List<Long>

    /** Próxima tarefa executável: P0 antes de P1/P2, depois a que esperou mais. */
    @Query(
        "SELECT * FROM drive_task_queue WHERE status IN (:statuses) AND nextRunAt <= :now " +
            "ORDER BY priority ASC, nextRunAt ASC LIMIT 1",
    )
    suspend fun nextDue(statuses: List<String>, now: Long): DriveTaskEntity?

    @Query("UPDATE drive_task_queue SET status = :status, nextRunAt = :nextRunAt, lastError = :error WHERE taskType = :type AND targetId = :target")
    suspend fun setState(type: String, target: String, status: String, nextRunAt: Long, error: String?)

    @Query("UPDATE drive_task_queue SET attemptCount = :attempts, status = :status, nextRunAt = :nextRunAt, lastError = :error WHERE taskType = :type AND targetId = :target")
    suspend fun setAttempt(type: String, target: String, attempts: Int, status: String, nextRunAt: Long, error: String?)

    @Query("DELETE FROM drive_task_queue WHERE taskType = :type AND targetId = :target")
    suspend fun remove(type: String, target: String)

    /** Pausa do circuito: tarefas de Drive param até [until] com status RATE_LIMITED. */
    @Query("UPDATE drive_task_queue SET status = 'RATE_LIMITED', nextRunAt = :until WHERE status IN (:statuses)")
    suspend fun rateLimitActive(statuses: List<String>, until: Long)

    /** Após queda do processo: tarefa que estava RUNNING volta para a fila. */
    @Query("UPDATE drive_task_queue SET status = 'PENDING' WHERE status = 'RUNNING'")
    suspend fun recoverInterrupted()

    /** Rebusca da biblioteca: recoloca as falhadas para nova tentativa (pausas do Drive continuam valendo). */
    @Query("UPDATE drive_task_queue SET status = 'PENDING', nextRunAt = 0, attemptCount = 0 WHERE status = 'FAILED'")
    suspend fun resetFailed()

    /** "Tentar agora": libera já as tarefas em espera ou pausadas. */
    @Query("UPDATE drive_task_queue SET status = 'PENDING', nextRunAt = 0 WHERE status IN ('RATE_LIMITED', 'RETRY_WAIT')")
    suspend fun retryNow()

    @Query("SELECT MIN(nextRunAt) FROM drive_task_queue WHERE status = 'RATE_LIMITED'")
    fun observeRateLimitedUntil(): Flow<Long?>

    /** Próxima tarefa agendada no futuro (backoff/pausa): quando o WorkManager deve voltar. */
    @Query("SELECT MIN(nextRunAt) FROM drive_task_queue WHERE status IN (:statuses) AND nextRunAt > :now")
    suspend fun nextScheduledAt(statuses: List<String>, now: Long): Long?

    @Query("SELECT COUNT(*) FROM drive_task_queue WHERE status IN (:statuses)")
    suspend fun count(statuses: List<String>): Int

    @Query("SELECT * FROM drive_task_queue WHERE taskType = :type AND targetId = :target")
    suspend fun get(type: String, target: String): DriveTaskEntity?

    /** Tarefa aberta pelo usuário passa a P0 e roda já. */
    @Query("UPDATE drive_task_queue SET priority = 0, nextRunAt = 0 WHERE targetId = :target AND status IN ('PENDING', 'RETRY_WAIT', 'RATE_LIMITED')")
    suspend fun prioritize(target: String)
}
