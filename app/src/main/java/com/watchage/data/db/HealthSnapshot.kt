package com.watchage.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One row per calendar day. All nullable fields use the missing-metric rule
 * defined in Evidence.kt when absent.
 */
@Entity(tableName = "health_snapshots")
data class HealthSnapshot(
    /** ISO date string "YYYY-MM-DD" — primary key. */
    @PrimaryKey val date: String,

    // ── Sleep ──────────────────────────────────────────────────────────────
    /** Average sleep duration for this day, in hours. Null = no data. */
    val sleepDurationHours: Double?,
    /** Sleep Regularity Index [0–100]. Null = insufficient history. */
    val sleepRegularityIndex: Double?,

    // ── Activity ───────────────────────────────────────────────────────────
    /** Total step count for the day. Null = no data. */
    val stepsPerDay: Double?,
    /** Moderate aerobic minutes (HR zones 1–3) for the week containing this day. */
    val hrZonesLowMinPerWeek: Double?,
    /** Vigorous aerobic minutes (HR zones 4–5) for the week containing this day. */
    val hrZonesHighMinPerWeek: Double?,
    /** Muscle-strengthening minutes for the week containing this day. */
    val strengthMinPerWeek: Double?,

    // ── Cardio ─────────────────────────────────────────────────────────────
    /** VO2max (mL/kg/min) as reported by Samsung Health. Null triggers Jurca fallback. */
    val vo2MaxMlKgMin: Double?,
    /** Resting HR (bpm) for the day. Null = no data. */
    val restingHrBpm: Double?,

    // ── Body composition ───────────────────────────────────────────────────
    /** Lean body mass as a fraction of total weight [0–1]. Null triggers missing-metric rule. */
    val leanMassFraction: Double?,

    // ── Computed age result (cached from AgeModel) ────────────────────────
    /** Weekly biological age when this snapshot was the most-recent day. Null = not yet computed. */
    val computedWeeklyAge: Double?,

    // ── User profile ───────────────────────────────────────────────────────
    /** Chronological age in years at time of snapshot. Used by Jurca fallback. */
    val chronologicalAge: Double?,
    /** Resting HR used as Jurca fallback input (same as restingHrBpm, kept for clarity). */
    val jurcaInputRestingHr: Double?,

    // -- Night signals (added in DB v2, auto-migration) --
    /**
     * Local-time hours (0-23) at which heart-rate spikes started during the night that began
     * on this date's evening, comma separated (e.g. "2,4"). Empty string = night analysed, no spikes.
     * Null = no data for that night. Computed by the engine (NightSpikes), not the reader.
     */
    val nightSpikeHours: String? = null,
    /** Lowest rolling 5-min mean HR during that night's sleep session (bpm). Null = no data. */
    val sleepRhrBpm: Double? = null,

    // -- Per-day history for charts (added in DB v3, auto-migration). Null = no data that day. --
    /** Hours asleep that night (no fallback to an average). */
    val sleepNightHours: Double? = null,
    /** Rolling 14-day Sleep Regularity Index at the end of this day. */
    val sriRolling14: Double? = null,
    /** Minutes in HR zones 1-3 on this day. Charts add up a rolling 7 days. */
    val zonesLowMinDay: Double? = null,
    /** Minutes in HR zones 4-5 on this day. */
    val zonesHighMinDay: Double? = null,
    /** Strength minutes on this day. */
    val strengthMinDay: Double? = null,
    /** VO2max reading from this day's outdoor runs (sparse). */
    val vo2RunDay: Double? = null,
    /** Lean-mass fraction measured this day (sparse). */
    val leanMassDay: Double? = null
)
