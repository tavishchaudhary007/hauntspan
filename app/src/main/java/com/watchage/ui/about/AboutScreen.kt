package com.watchage.ui.about

import com.watchage.ui.components.LocalBottomBarPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.watchage.Evidence
import com.watchage.ui.AppControls
import com.watchage.ui.components.GlassCard
import com.watchage.ui.components.rayBackdrop
import com.watchage.ui.portrait.PortraitSettings
import com.watchage.ui.theme.Premium
import com.watchage.ui.theme.PremiumType
import com.watchage.dataStore
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Same key as PulseStore's haptic tick setting. */
private val PULSE_HAPTICS = booleanPreferencesKey("pulse_haptics")

private val SOURCES = listOf(
    "Kodama 2009, JAMA: fitness and mortality",
    "Mandsager 2018, JAMA Network Open: fitness groups",
    "Zhang 2016, CMAJ: resting heart rate",
    "Paluch 2022, Lancet Public Health: daily steps",
    "Lee 2022, Circulation: moderate and vigorous activity",
    "Momma 2022, British Journal of Sports Medicine: muscle-strengthening",
    "Windred 2024, SLEEP: Sleep Regularity Index",
    "Cappuccio 2010, SLEEP: sleep duration",
    "Jayedi 2022, International Journal of Obesity: body fat",
    "Jurca 2005, American Journal of Preventive Medicine: estimating fitness without a run",
    "Tanaka 2001, JACC: maximum heart rate",
    "WHOOP Healthspan white paper, September 2025: the targets-based approach (method only)"
)

/** The Fonts line of the credits. */
const val FONT_CREDITS = "Metal Mania by Open Window (SIL OFL 1.1). Special Elite by Astigmatic (Apache 2.0)."

/** AI art disclosure (spec collage-monster-backdrop CB-12). */
const val AI_ART_CREDIT = "Trends background collage generated with AI. Future Self call backdrop generated with AI."

/** AI voice disclosure (spec real-call-realism RR-4). */
const val AI_VOICE_CREDIT = "Future Self voice is your own voice, cloned and aged with AI."

/** Third-party pieces shipped in the app, with their licences. */
private val LICENCES = listOf(
    "Haze 0.7.3 by Chris Banes (frosted glass navigation bar)" to "Apache License 2.0",
    "Inter by The Inter Project Authors (the stage digits, baked in Blender)" to "SIL Open Font License 1.1",
    "Android Jetpack: Compose, Room, WorkManager, Hilt, DataStore" to "Apache License 2.0",
    "OkHttp, Retrofit, Gson" to "Apache License 2.0",
    "Samsung Health Data SDK 1.1.0" to "Samsung Health SDK licence agreement"
)

/** Calm, settings-page style. Plain words, no clutter. */
@Composable
fun AboutScreen(controls: AppControls, onOpenProbe: () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Premium.Void)
            // Light-ray backdrop (spec ray-backdrop), before the scroll so it stays fixed.
            .rayBackdrop()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            // Room for the floating glass bar
            .padding(LocalBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("About", style = PremiumType.Title)

        GlassCard(Modifier.fillMaxWidth()) {
            Text("SETTINGS", style = PremiumType.Section)
            Spacer(Modifier.height(8.dp))
            SettingRow("Demo mode", "Sample data, no watch needed.") {
                Switch(
                    checked = controls.isDemoMode,
                    onCheckedChange = controls.onSetDemoMode,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Premium.Void,
                        checkedTrackColor = Premium.Lamp,
                        uncheckedThumbColor = Premium.TextSecondary,
                        uncheckedTrackColor = Premium.CardEdge
                    )
                )
            }
            SettingRow(
                "Watch access",
                if (controls.watchConnected) "Connected through Samsung Health." else "Not connected yet."
            ) {
                if (!controls.watchConnected) {
                    TextButton(onClick = controls.onGrantAccess) { Text("Grant Access", color = Premium.Lamp) }
                }
            }
            SettingRow("Sensor probe", "Raw readings and a JSON export, for checking the data.") {
                TextButton(onClick = onOpenProbe) { Text("Open", color = Premium.Lamp) }
            }
            // Heart in a Jar's haptic tick (HJ-7.2), moved here from its screen. Same stored setting.
            val context = androidx.compose.ui.platform.LocalContext.current
            val pulseHaptics by androidx.compose.runtime.remember {
                context.dataStore.data.map { it[PULSE_HAPTICS] ?: true }
            }.collectAsState(initial = true)
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            SettingRow("Heart in a Jar haptics", "A haptic tick on each beat while it measures.") {
                Switch(
                    checked = pulseHaptics,
                    onCheckedChange = { on -> scope.launch { context.dataStore.edit { it[PULSE_HAPTICS] = on } } },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Premium.Void,
                        checkedTrackColor = Premium.Lamp,
                        uncheckedThumbColor = Premium.TextSecondary,
                        uncheckedTrackColor = Premium.CardEdge
                    )
                )
            }
            SettingRow("Version", controls.versionName.ifEmpty { "\u2014" }) {}
            if (controls.dataSource.isNotEmpty()) SettingRow("Data from", controls.dataSource) {}
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Text("GHOST DOCTOR", style = PremiumType.Section)
            Spacer(Modifier.height(4.dp))
            com.watchage.ui.chat.ChatSettings()
        }

        Block(
            "CALCULATED IN THE LAB",
            "When you ask the Ghost Doctor about your numbers, it does not guess them. It asks Hauntspan's age engine on this " +
                "phone, the same one behind the pumpkin. The engine can give your current age, try a what-if change, compare two " +
                "weeks, find the best next step, read each body part, look at a habit's history and check last night. " +
                "The ghost only puts those results into words. Replies marked \"From the lab (offline)\" came straight from the " +
                "engine, with no AI, when the ghost could not be reached. Only the results are sent, never your raw data."
        )

        PortraitSettings()

        Block(
            "WHAT HAUNTSPAN IS",
            "Hauntspan turns the sleep, heart rate, steps and workouts your Galaxy Watch records into one " +
                "number: an equivalent age. It is shown as a haunted house. Each habit is a room."
        )
        Block(
            "HOW THE AGE IS WORKED OUT",
            "Nine habits are each compared with a health target, such as 7 to 9 hours of sleep or 8,000 steps a day. " +
                "Meeting a target adds nothing. Falling short adds years. Beating it takes years off. " +
                "The size of each step comes from large studies of how these habits relate to long-term health risk. " +
                "Habits that overlap, like fitness and resting heart rate, are counted at half weight, so nothing is counted twice. " +
                "The total is limited to ten years either way. " +
                "The likely range comes from 1,000 simulated recalculations that allow for study uncertainty and sensor error. " +
                "The first age appears after ${Evidence.MIN_DATA_DAYS} days of data, and it counts as fully calibrated after 90."
        )
        Block(
            "NOT A MEDICAL TEST",
            "This is an estimate of the risk profile your habits would carry. It is not a diagnosis and it is not your " +
                "biological age. For anything about your health, see a doctor."
        )
        Block(
            "FOR YOUNGER PEOPLE",
            "Most of the research comes from middle-aged and older adults. For people under 30 the number is rough. " +
                "Read it as the profile your habits would carry later, not as your biology today."
        )
        Block(
            "WHAT LEAVES THIS PHONE",
            "Your raw sleep, heart rate and workout data stay on this phone. Only summary numbers are sent to the ghost doctor: " +
                "your age, its range, your pace, the years from each habit, a few notable events, and the question you type in the chat. " +
                "They go through a small server that holds the key, so the key is never in the app."
        )
        Block(
            "DEMO DATA",
            "Demo mode uses sample data. The older days in it are synthetic."
        )

        GlassCard(Modifier.fillMaxWidth()) {
            Text("SOURCES", style = PremiumType.Section)
            Spacer(Modifier.height(8.dp))
            SOURCES.forEach {
                Text(it, style = PremiumType.Body, modifier = Modifier.padding(bottom = 6.dp))
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Text("OPEN-SOURCE LICENCES", style = PremiumType.Section)
            Spacer(Modifier.height(8.dp))
            LICENCES.forEach { (name, licence) ->
                Text(name, style = PremiumType.Body.copy(color = Premium.TextPrimary))
                Text(licence, style = PremiumType.Small, modifier = Modifier.padding(bottom = 8.dp))
            }
            // Fonts credit (spec spooky-typography); licence files are in third_party/fonts.
            Text("Fonts", style = PremiumType.Body.copy(color = Premium.TextPrimary))
            Text(FONT_CREDITS, style = PremiumType.Small)
        Text(AI_ART_CREDIT, style = PremiumType.Small)
        Text(AI_VOICE_CREDIT, style = PremiumType.Small)
        }
    }
}

@Composable
private fun Block(title: String, body: String) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text(title, style = PremiumType.Section)
        Spacer(Modifier.height(6.dp))
        Text(body, style = PremiumType.Body)
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = PremiumType.Body.copy(color = Premium.TextPrimary))
            Text(subtitle, style = PremiumType.Small)
        }
        trailing()
    }
}
