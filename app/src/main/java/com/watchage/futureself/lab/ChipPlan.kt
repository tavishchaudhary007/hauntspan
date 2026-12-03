package com.watchage.futureself.lab

import android.content.Context
import com.google.gson.JsonObject
import com.watchage.futureself.LivePrompts

/**
 * Spec lab-call-speed task 11: which chip answers are rendered ahead and what the Worker's `/script` route is asked.
 * At most [MAX_PER_FUTURE] chips per future (the first three of the screen's chips). Pure, so it is unit-tested.
 */
object ChipPlan {
    const val MAX_PER_FUTURE = 3
    val QUESTIONS: List<String> = LivePrompts.CHIPS.take(MAX_PER_FUTURE)

    fun title(timeline: String): String = if (timeline == "fixed") "the future where you changed your habits" else "the future where nothing changes"

    /** The request body of `/script` (the Worker adds the action). Numbers are the engine's own, as the Worker's prompt requires. */
    fun request(device: String, timeline: String, age: Double, question: String, chron: Double, habit: String?, step: String?, yearsSaved: Double?): JsonObject =
        JsonObject().apply {
            addProperty("device", device)
            addProperty("future", if (timeline == "fixed") "B" else "A")
            addProperty("age", Math.round(chron).toInt())
            addProperty("looks", Math.round(age).toInt())
            addProperty("title", title(timeline))
            habit?.let { addProperty("habit", it) }
            step?.let { addProperty("step", it) }
            yearsSaved?.takeIf { it > 0.05 }?.let { addProperty("years_saved", Math.round(it * 10) / 10.0) }
            addProperty("question", question)
            add("summary", JsonObject().apply { addProperty("age", chron) })
        }
}

/** A random id of this install for the Worker's per-device rate limit. It holds no personal data and goes with "Delete my data". */
object LabDevice {
    private const val PREFS = "lab_device"

    fun id(context: Context): String {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString("id", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
    }

    fun wipe(context: Context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply() }

    /** Spec modal-lab: the lab the last call used, so the background build (greeting, chips) renders on the same one. */
    fun lastLabModal(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("last_modal", false)
    fun setLastLabModal(context: Context, modal: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("last_modal", modal).apply() }
}
