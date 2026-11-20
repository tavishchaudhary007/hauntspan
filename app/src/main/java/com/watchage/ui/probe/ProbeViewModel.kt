package com.watchage.ui.probe

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.GsonBuilder
import com.watchage.data.db.HealthSnapshot
import com.watchage.data.db.HealthSnapshotDao
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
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
    @ApplicationContext private val context: Context
) : ViewModel() {

    val latestSnapshot: StateFlow<HealthSnapshot?> = dao.observeRecent(1)
        .map { it.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val exportStatus: kotlinx.coroutines.flow.MutableStateFlow<String?> =
        kotlinx.coroutines.flow.MutableStateFlow(null)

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
