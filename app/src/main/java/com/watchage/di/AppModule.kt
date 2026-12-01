package com.watchage.di

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.room.Room
import com.watchage.DEMO_MODE_KEY
import com.watchage.data.DemoHealthRepository
import com.watchage.data.DynamicHealthRepository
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
    fun provideChatDao(db: AppDatabase): com.watchage.data.chat.ChatDao = db.chatDao()

    @Provides @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    @Provides @Singleton
    fun provideHealthRepository(
        dynamicRepo: DynamicHealthRepository
    ): HealthRepository = dynamicRepo
}
