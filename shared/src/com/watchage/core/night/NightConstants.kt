package com.watchage.core.night

/** Every night-spike threshold in one place (spec heartbeat-requiem HR-1.2). */
object NightConstants {
    /** A spike sits at least this many bpm above the night's median... */
    const val SPIKE_MIN_RISE_BPM = 15.0
    /** ...or this share of the median, whichever is larger. */
    const val SPIKE_MIN_RISE_SHARE = 0.25
    /** A spike lasts at least this long (first to last sample at or above the line). */
    const val SPIKE_MIN_DURATION_MS = 2 * 60_000L
    /** A gap between samples longer than this ends a run. */
    const val MAX_SAMPLE_GAP_MS = 3 * 60_000L
    /** Fewer heart-rate samples than this in the night is "too few". */
    const val MIN_SAMPLES = 30
    /** Severity 0.25 at the line, 1.0 this many bpm above it. */
    const val SEVERITY_FULL_BPM = 40.0
    const val SEVERITY_FLOOR = 0.25
    /** How many nights [NightSpikeDetector.scanNights] looks back. */
    const val SCAN_NIGHTS = 14
    /** A session at least this long counts as the night's main sleep (naps are skipped). */
    const val MIN_MAIN_SLEEP_MS = 2 * 3_600_000L
}
