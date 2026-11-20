package com.watchage.di

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.room.Room
import com.watchage.DEMO_MODE_KEY
import com.watchage.data.DemoHealthRepository
import com.watchage.data.HealthRepository
import com.watchage.data.RealHealthRepository
import com.watchage.data.db.AppDatabase
import com.watchage.data.db.HealthSnapshotDao
import com.watchage.dataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "watchage.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides @Singleton
    fun provideHealthSnapshotDao(db: AppDatabase): HealthSnapshotDao = db.healthSnapshotDao()

    @Provides @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Selects the repository at startup based on the DataStore Demo Mode preference.
     * Note: runBlocking here is acceptable for a one-time DI init; kept minimal.
     */
    @Provides @Singleton
    fun provideHealthRepository(
        @ApplicationContext context: Context,
        realRepo: RealHealthRepository,
        demoRepo: DemoHealthRepository
    ): HealthRepository {
        val isDemoMode = runBlocking {
            context.dataStore.data.map { it[DEMO_MODE_KEY] ?: false }.first()
        }
        return if (isDemoMode) demoRepo else realRepo
    }
}
