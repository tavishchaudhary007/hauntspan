package com.watchage.wear.shared

/**
 * What the phone sends to the watch (spec .kiro/specs/wear, WR-2). Only this summary: no raw health
 * data, no history. Compiled into both the phone app and the :wear module (shared source folder),
 * so the two always agree on the keys.
 */
data class WatchSummary(
    val age: Int,
    val rangeLow: Int,
    val rangeHigh: Int,
    val pace: Double,
    val ghostCount: Int,
    val badNight: Boolean,
    val demo: Boolean,
    val updatedAtMs: Long
) {
    /** Plain values for a DataMap (both sides copy these into and out of the Data Layer). */
    fun toMap(): Map<String, Any> = mapOf(
        KEY_AGE to age,
        KEY_RANGE_LOW to rangeLow,
        KEY_RANGE_HIGH to rangeHigh,
        KEY_PACE to pace,
        KEY_GHOSTS to ghostCount,
        KEY_BAD_NIGHT to badNight,
        KEY_DEMO to demo,
        KEY_UPDATED_AT to updatedAtMs
    )

    /** Same summary, ignoring the time: used so the phone only sends when something changed. */
    fun sameAs(other: WatchSummary?): Boolean = other != null && copy(updatedAtMs = 0) == other.copy(updatedAtMs = 0)

    fun rangeText(): String = "likely $rangeLow to $rangeHigh"

    fun ghostText(): String = when (ghostCount) {
        0 -> "no ghosts this week"
        1 -> "1 ghost this week"
        else -> "$ghostCount ghosts this week"
    }

    /** True when the last data is older than [STALE_AFTER_MS] (the phone has not been near). */
    fun isStale(nowMs: Long): Boolean = nowMs - updatedAtMs > STALE_AFTER_MS

    companion object {
        const val PATH = "/hauntspan/summary"
        const val ASSET_PUMPKIN = "pumpkin"          // round pumpkin with the age, for the app, Tile and face
        const val ASSET_AMBIENT = "ambient_age"      // the glowing age alone on black, for always-on
        const val IMAGE_SIZE_PX = 454                 // Galaxy Watch8 Classic screen

        const val KEY_AGE = "age"
        const val KEY_RANGE_LOW = "rangeLow"
        const val KEY_RANGE_HIGH = "rangeHigh"
        const val KEY_PACE = "pace"
        const val KEY_GHOSTS = "ghosts"
        const val KEY_BAD_NIGHT = "badNight"
        const val KEY_DEMO = "demo"
        const val KEY_UPDATED_AT = "updatedAt"

        const val STALE_AFTER_MS = 2L * 24 * 60 * 60 * 1000
        const val STALE_TEXT = "The spirits haven't visited lately"

        /** Reads a summary back; null if a key is missing or has the wrong type. */
        fun fromMap(m: Map<String, Any?>): WatchSummary? = runCatching {
            WatchSummary(
                age = m[KEY_AGE] as Int,
                rangeLow = m[KEY_RANGE_LOW] as Int,
                rangeHigh = m[KEY_RANGE_HIGH] as Int,
                pace = m[KEY_PACE] as Double,
                ghostCount = m[KEY_GHOSTS] as Int,
                badNight = m[KEY_BAD_NIGHT] as Boolean,
                demo = m[KEY_DEMO] as Boolean,
                updatedAtMs = m[KEY_UPDATED_AT] as Long
            )
        }.getOrNull()
    }
}
