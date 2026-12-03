package com.app.leitor.di

import android.content.Context
import androidx.room.Room
import com.app.leitor.BuildConfig
import com.app.leitor.data.local.db.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "alexandria.db")
            .addMigrations(com.app.leitor.data.local.db.MIGRATION_1_2, com.app.leitor.data.local.db.MIGRATION_2_3, com.app.leitor.data.local.db.MIGRATION_3_4, com.app.leitor.data.local.db.MIGRATION_4_5, com.app.leitor.data.local.db.MIGRATION_5_6, com.app.leitor.data.local.db.MIGRATION_6_7, com.app.leitor.data.local.db.MIGRATION_7_8, com.app.leitor.data.local.db.MIGRATION_8_9, com.app.leitor.data.local.db.MIGRATION_9_10)
            .build()

    @Provides
    @Singleton
    fun provideOkHttp(): okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    @Provides fun provideSeriesDao(db: AppDatabase) = db.seriesDao()
    @Provides fun provideEditionDao(db: AppDatabase) = db.editionDao()
    @Provides fun provideProgressDao(db: AppDatabase) = db.progressDao()
    @Provides fun provideAnnotationDao(db: AppDatabase) = db.annotationDao()
    @Provides fun provideMetadataDao(db: AppDatabase) = db.metadataDao()
    @Provides fun provideDownloadDao(db: AppDatabase) = db.downloadDao()
    @Provides fun provideHistoryDao(db: AppDatabase) = db.historyDao()
    @Provides fun provideReadingDayDao(db: AppDatabase) = db.readingDayDao()
    @Provides fun provideDriveTaskDao(db: AppDatabase) = db.driveTaskDao()
    @Provides fun provideReaderAiCacheDao(db: AppDatabase) = db.readerAiCacheDao()

    /**
     * Auth com sessão persistida (SharedPreferences, padrão do supabase-kt) e
     * renovação automática do token (autoLoadFromStorage + alwaysAutoRefresh).
     */
    @Provides
    @Singleton
    fun provideSupabase(): SupabaseClient = createSupabaseClient(
        supabaseUrl = BuildConfig.SUPABASE_URL,
        supabaseKey = BuildConfig.SUPABASE_ANON_KEY,
    ) {
        install(Auth) {
            autoLoadFromStorage = true
            alwaysAutoRefresh = true
        }
        install(Postgrest)
    }
}
