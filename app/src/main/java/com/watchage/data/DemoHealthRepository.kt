package com.watchage.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

class DemoHealthRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : HealthRepository {

    private val snapshots: List<HealthSnapshot> by lazy {
        val json = context.assets.open("demo_data.json")
            .bufferedReader().use { it.readText() }
        val type = object : TypeToken<List<HealthSnapshot>>() {}.type
        Gson().fromJson<List<HealthSnapshot>>(json, type)
    }

    override fun observeAll(): Flow<List<HealthSnapshot>> = flow { emit(snapshots) }

    override fun observeRecent(n: Int): Flow<List<HealthSnapshot>> = flow {
        emit(snapshots.sortedByDescending { it.date }.take(n))
    }

    override suspend fun computeAgeResult(chronologicalAge: Double): AgeResult =
        AgeModel.compute(snapshots.sortedBy { it.date }, chronologicalAge)

    override suspend fun snapshotCount(): Int = snapshots.size

    override suspend fun syncFromHealth(windowDays: Int): Int = snapshots.size

    override suspend fun updateChronologicalAge(age: Double) {
        // In demo mode, snapshots are static
    }
}
