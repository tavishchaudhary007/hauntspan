package com.watchage.ghosts

/** Every number of the Bedroom Ghosts scene in one place (spec bedroom-ghosts). */
object GhostConstants {
    /** Most ghosts shown, the most severe first (BG-1.2). */
    const val MAX_GHOSTS = 7
    /** Nights looked at (same as the Requiem scan). */
    const val NIGHTS = 14

    // Layout and motion (BG-3.4, BG-3.5)
    const val LINE_M = 1.0f
    const val RISE_MS = 1500L
    const val STAGGER_MS = 300L
    const val BOB_M = 0.03f
    const val BOB_PERIOD_MIN_S = 3.0f
    const val BOB_PERIOD_MAX_S = 4.0f
    const val DRIFT_M = 0.02f
    const val OPACITY = 0.75f

    // Size and tint from severity (BG-3.5)
    const val SIZE_MIN_M = 0.25f
    const val SIZE_MAX_M = 0.55f
    /** Redness is 0 at or below this severity... */
    const val RED_FROM = 0.35
    /** ...and 1 at or above this one. */
    const val RED_FULL = 0.85
    /** Mild ghosts are fainter than the 75% opacity. */
    const val MILD_ALPHA_SCALE = 0.7f

    // Quip bands by severity (BG-3.7)
    const val QUIP_MILD_BELOW = 0.4
    const val QUIP_MID_BELOW = 0.75

    // Errors (BG-5)
    const val NO_SURFACE_MS = 8_000L
    /** Instant placement: how far in front of the phone the ghosts appear when no surface was found (metres). */
    const val INSTANT_DISTANCE_M = 1.0f
    /** Mean camera brightness (0..255) below this is "too dark". */
    const val TOO_DARK_LUMA = 40f
}
