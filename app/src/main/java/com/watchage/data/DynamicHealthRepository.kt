package com.watchage.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import com.watchage.DEMO_MODE_KEY
import com.watchage.data.db.HealthSnapshot
import com.watchage.dataStore
import com.watchage.engine.AgeResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DynamicHealthRepository — routes to RealHealthRepository or DemoHealthRepository
 * at runtime according to the DEMO_MODE toggle in DataStore.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class DynamicHealthRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val realRepo: RealHealthRepository,
    private val demoRepo: DemoHealthRepository
) : HealthRepository {

    private suspend fun isDemo(): Boolean =
        context.dataStore.data.map { it[DEMO_MODE_KEY] ?: false }.first()

    override fun observeAll(): Flow<List<HealthSnapshot>> =
        context.dataStore.data
            .map { it[DEMO_MODE_KEY] ?: false }
            .distinctUntilChanged()
            .flatMapLatest { isDemo ->
                if (isDemo) demoRepo.observeAll() else realRepo.observeAll()
            }

    override fun observeRecent(n: Int): Flow<List<HealthSnapshot>> =
        context.dataStore.data
            .map { it[DEMO_MODE_KEY] ?: false }
            .distinctUntilChanged()
            .flatMapLatest { isDemo ->
                if (isDemo) demoRepo.observeRecent(n) else realRepo.observeRecent(n)
            }

    override suspend fun computeAgeResult(chronologicalAge: Double): AgeResult =
        if (isDemo()) {
            demoRepo.computeAgeResult(chronologicalAge)
        } else {
            realRepo.computeAgeResult(chronologicalAge)
        }

    override suspend fun snapshotCount(): Int =
        if (isDemo()) demoRepo.snapshotCount() else realRepo.snapshotCount()

    override suspend fun syncFromHealth(windowDays: Int): Int =
        if (isDemo()) demoRepo.syncFromHealth(windowDays) else realRepo.syncFromHealth(windowDays)

    override suspend fun updateChronologicalAge(age: Double) {
        if (isDemo()) demoRepo.updateChronologicalAge(age) else realRepo.updateChronologicalAge(age)
    }
}
