package com.app.leitor.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.app.leitor.data.local.db.dao.AnnotationDao
import com.app.leitor.data.local.db.dao.DownloadDao
import com.app.leitor.data.local.db.dao.DriveTaskDao
import com.app.leitor.data.local.db.entity.DriveTaskEntity
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.MetadataDao
import com.app.leitor.data.local.db.dao.ProgressDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.AnnotationEntity
import com.app.leitor.data.local.db.entity.DownloadEntity
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.ReadingProgressEntity
import com.app.leitor.data.local.db.entity.SeriesEntity
import com.app.leitor.data.local.db.entity.SeriesMetadataEntity

@Database(
    entities = [
        SeriesEntity::class,
        EditionEntity::class,
        ReadingProgressEntity::class,
        AnnotationEntity::class,
        SeriesMetadataEntity::class,
        DownloadEntity::class,
        com.app.leitor.data.local.db.entity.ReadingHistoryEntity::class,
        com.app.leitor.data.local.db.entity.ReadingDayEntity::class,
        DriveTaskEntity::class,
        com.app.leitor.data.local.db.entity.ReaderAiCacheEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun seriesDao(): SeriesDao
    abstract fun editionDao(): EditionDao
    abstract fun progressDao(): ProgressDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun metadataDao(): MetadataDao
    abstract fun downloadDao(): DownloadDao
    abstract fun historyDao(): com.app.leitor.data.local.db.dao.HistoryDao
    abstract fun readingDayDao(): com.app.leitor.data.local.db.dao.ReadingDayDao
    abstract fun driveTaskDao(): DriveTaskDao
    abstract fun readerAiCacheDao(): com.app.leitor.data.local.db.dao.ReaderAiCacheDao
}

/** v2: posição exata no EPUB (progresso) e destaques/marcadores por trecho (anotações). */
val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE reading_progress ADD COLUMN locator TEXT")
        db.execSQL("ALTER TABLE annotations ADD COLUMN kind TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE annotations ADD COLUMN locator TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE annotations ADD COLUMN quote TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE annotations ADD COLUMN color TEXT NOT NULL DEFAULT ''")
    }
}

/** v3: calendário de leituras (histórico de leituras e tempo por dia). */
val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reading_history` (`id` TEXT NOT NULL, `fileId` TEXT NOT NULL, " +
                "`seriesSlug` TEXT NOT NULL, `title` TEXT NOT NULL, `seriesTitle` TEXT NOT NULL, `libraryKind` TEXT NOT NULL, " +
                "`startedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `activeMs` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "`isDeleted` INTEGER NOT NULL, `isDirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_history_fileId` ON `reading_history` (`fileId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_history_isDirty` ON `reading_history` (`isDirty`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_history_finishedAt` ON `reading_history` (`finishedAt`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reading_days` (`id` TEXT NOT NULL, `day` TEXT NOT NULL, `fileId` TEXT NOT NULL, " +
                "`libraryKind` TEXT NOT NULL, `activeMs` INTEGER NOT NULL, `pages` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "`isDirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_days_day` ON `reading_days` (`day`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_days_isDirty` ON `reading_days` (`isDirty`)")
    }
}

/** v4: fila persistente de capas/Drive (`drive_task_queue`), retomada após fechar o app. */
val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `drive_task_queue` (`taskType` TEXT NOT NULL, `targetId` TEXT NOT NULL, " +
                "`priority` INTEGER NOT NULL, `status` TEXT NOT NULL, `attemptCount` INTEGER NOT NULL, " +
                "`nextRunAt` INTEGER NOT NULL, `lastError` TEXT, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`taskType`, `targetId`))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_drive_task_queue_status_priority_nextRunAt` " +
                "ON `drive_task_queue` (`status`, `priority`, `nextRunAt`)",
        )
    }
}

/** v5: série marcada como "avulsa" (arquivos soltos na raiz da pasta), para o filtro Avulsos. */
val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE series ADD COLUMN loose INTEGER NOT NULL DEFAULT 0")
    }
}

/** v6: série (saga) e número de ordem dos livros soltos (Módulo Livros → aba Séries). */
val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE series ADD COLUMN sagaName TEXT")
        db.execSQL("ALTER TABLE series ADD COLUMN sagaIndex REAL")
    }
}

/** v7: cache das explicações contextuais do dicionário (Groq) no leitor de livros. */
val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reader_ai_cache` (`cacheKey` TEXT NOT NULL, `payload` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `lastUsedAt` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_reader_ai_cache_lastUsedAt` ON `reader_ai_cache` (`lastUsedAt`)")
    }
}

/** v8: origem da saga (nome do arquivo, metadados ou edição manual). */
val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE series ADD COLUMN sagaSource INTEGER NOT NULL DEFAULT 0")
    }
}

/** v9: sincronização da saga (série/ordem) com o Supabase (`book_series_overrides`). */
val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE series ADD COLUMN sagaDirty INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE series ADD COLUMN sagaUpdatedAt INTEGER NOT NULL DEFAULT 0")
    }
}

/** v10: `series.sagaCheckedAt` — saga dos livros resolvida pelos metadados (OPF/IA), não só pelo nome do arquivo. */
val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE series ADD COLUMN sagaCheckedAt INTEGER NOT NULL DEFAULT 0")
    }
}
