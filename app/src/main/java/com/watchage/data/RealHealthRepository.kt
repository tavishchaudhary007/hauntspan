package com.watchage.data

import com.watchage.data.db.HealthSnapshot
import com.watchage.data.db.HealthSnapshotDao
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class RealHealthRepository @Inject constructor(
    private val dao: HealthSnapshotDao
) : HealthRepository {

    override fun observeAll(): Flow<List<HealthSnapshot>> = dao.observeAll()

    override fun observeRecent(n: Int): Flow<List<HealthSnapshot>> = dao.observeRecent(n)

    override suspend fun computeAgeResult(chronologicalAge: Double): AgeResult {
        val snapshots = dao.getLast21()
        return AgeModel.compute(snapshots, chronologicalAge)
    }

    override suspend fun snapshotCount(): Int = dao.count()
}
