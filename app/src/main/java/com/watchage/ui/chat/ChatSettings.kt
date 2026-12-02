package com.watchage.ui.chat

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watchage.dataStore
import com.watchage.data.chat.ChatMemory
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** The Ghost Doctor's memory settings, moved from the chat's menu to About (user request; spec GDM-5). */
@HiltViewModel
class ChatSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memory: ChatMemory
) : ViewModel() {
    val remembers: StateFlow<Boolean> = context.dataStore.data.map { it[DOCTOR_REMEMBERS_KEY] ?: true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setRemembers(on: Boolean) { viewModelScope.launch { context.dataStore.edit { it[DOCTOR_REMEMBERS_KEY] = on } } }

    /** Deletes every visit, message, summary and prescription (GDM-5.2). */
    fun burn(done: () -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.IO) { memory.burn() }; done() }
    }
}

@Composable
fun ChatSettings(vm: ChatSettingsViewModel = hiltViewModel()) {
    val remembers by vm.remembers.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var burned by remember { mutableStateOf(false) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Burn the records?") },
            text = { Text("This deletes every consultation, note and piece of advice on this phone. It cannot be undone.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.burn { burned = true } }) { Text("Burn them") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep them") } }
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Doctor remembers me", style = PremiumType.Body.copy(color = Premium.TextPrimary))
                Text("Short notes from past visits go with each question.", style = PremiumType.Small)
            }
            Switch(
                checked = remembers, onCheckedChange = vm::setRemembers,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Premium.Void, checkedTrackColor = Premium.Lamp,
                    uncheckedThumbColor = Premium.TextSecondary, uncheckedTrackColor = Premium.CardEdge
                )
            )
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Burn the records", style = PremiumType.Body.copy(color = Premium.TextPrimary))
                Text(if (burned) "Burned. The doctor remembers nothing." else "Delete every Ghost Doctor chat on this phone.", style = PremiumType.Small)
            }
            TextButton(onClick = { confirm = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Burn", color = Premium.Bad) }
        }
    }
}
