package com.watchage.futureself

/**
 * The real call's switch labels (spec real-call-fixes RC-4). When the body is older than the person ("equivalent age"
 * above the real age), the two futures are staying as you are or changing; when the body is at or below the real age,
 * they are keeping it up or letting it slip.
 */
data class SwitchLabels(val asIs: String, val fixed: String, val asIsSpoken: String, val fixedSpoken: String) {
    fun short(t: Timeline) = if (t == Timeline.AS_IS) asIs else fixed
    fun spoken(t: Timeline) = if (t == Timeline.AS_IS) asIsSpoken else fixedSpoken

    companion object {
        const val KEEP = "Future if you keep your habits"
        const val CHANGE = "Future if you change your habits"
        const val SLIP = "Future if you let it slip"

        /** Stay / Change when [equivalentAge] is above [realAge] (or either is unknown), else Keep / Slip. */
        fun of(equivalentAge: Double?, realAge: Double?): SwitchLabels =
            if (equivalentAge != null && realAge != null && equivalentAge <= realAge) SwitchLabels("Keep", "Slip", KEEP, SLIP)
            else SwitchLabels("Stay", "Change", KEEP, CHANGE)
    }
}

/** RC-1.4: exactly one future's player is heard; every other one is silent. */
object LabVolumes {
    fun <T> of(players: Collection<T>, audible: T): Map<T, Float> = players.associateWith { if (it == audible) 1f else 0f }
}
