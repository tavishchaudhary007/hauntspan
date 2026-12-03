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
    val updatedAtMs: Long,
    /** The nine rooms for the watch's list (empty from an older phone app: the watch then shows no list). */
    val rooms: List<WatchRoom> = emptyList()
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
    ) + if (rooms.isEmpty()) emptyMap() else mapOf(KEY_ROOMS to WatchRoom.encode(rooms))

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
        const val KEY_ROOMS = "rooms"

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
                updatedAtMs = m[KEY_UPDATED_AT] as Long,
                // Optional: a missing list is an older phone app; a present one must be a well-formed string.
                rooms = if (m.containsKey(KEY_ROOMS)) WatchRoom.decode(m[KEY_ROOMS] as String) else emptyList()
            )
        }.getOrNull()
    }
}

/**
 * One room of the house for the watch's list: what the phone's room card shows, already formatted (the watch computes nothing).
 * [state] is 0 on target, 1 watch it, 2 costing years. No raw health data.
 */
data class WatchRoom(val room: String, val name: String, val value: String, val change: String, val state: Int) {
    companion object {
        const val MAX_ROOMS = 9
        private const val MAX_FIELD = 40
        private const val FIELD = '\t'
        private const val ROW = '\n'

        private fun clean(s: String) = s.map { if (it == FIELD || it == ROW || it == '\r') ' ' else it }.joinToString("").trim().take(MAX_FIELD)

        /** One string for the Data Layer: a row per room, fields split by a tab (tabs and line breaks in the text are replaced). */
        fun encode(rooms: List<WatchRoom>): String = rooms.take(MAX_ROOMS).joinToString(ROW.toString()) {
            listOf(clean(it.room), clean(it.name), clean(it.value), clean(it.change), it.state.coerceIn(0, 2).toString()).joinToString(FIELD.toString())
        }

        /** Throws when a row is malformed, so a bad list rejects the whole summary instead of showing half a house. */
        fun decode(s: String): List<WatchRoom> = if (s.isBlank()) emptyList() else s.split(ROW).also { require(it.size <= MAX_ROOMS) }.map { row ->
            val f = row.split(FIELD)
            require(f.size == 5)
            WatchRoom(f[0], f[1], f[2], f[3], f[4].toInt().also { require(it in 0..2) })
        }
    }
}
