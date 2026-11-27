package com.watchage.ui.probe

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.GsonBuilder
import com.watchage.data.HealthRepository
import com.watchage.data.db.HealthSnapshot
import com.watchage.data.db.HealthSnapshotDao
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class ProbeViewModel @Inject constructor(
    private val dao: HealthSnapshotDao,
    private val repository: HealthRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    val latestSnapshot: StateFlow<HealthSnapshot?> = dao.observeRecent(1)
        .map { it.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val exportStatus: MutableStateFlow<String?> = MutableStateFlow(null)
    val isSyncing: MutableStateFlow<Boolean> = MutableStateFlow(false)

    fun syncNow() {
        viewModelScope.launch {
            isSyncing.value = true
            exportStatus.value = "Syncing from Samsung Health..."
            try {
                val count = repository.syncFromHealth(com.watchage.Evidence.TRENDS_MAX_DAYS)
                exportStatus.value = "Synced $count daily snapshots."
            } catch (e: Exception) {
                exportStatus.value = "Sync failed: ${e.message}"
            } finally {
                isSyncing.value = false
            }
        }
    }

    fun exportJson() {
        viewModelScope.launch {
            val snapshot = latestSnapshot.value
            if (snapshot == null) {
                exportStatus.value = "No data to export."
                return@launch
            }
            val gson = GsonBuilder().setPrettyPrinting().create()
            val json = gson.toJson(snapshot)
            val file = File(context.getExternalFilesDir(null), "watchage_probe_${snapshot.date}.json")
            file.writeText(json)
            exportStatus.value = "Exported to ${file.absolutePath}"
        }
    }
}
