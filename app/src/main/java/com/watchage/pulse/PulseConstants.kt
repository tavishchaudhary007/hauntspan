package com.watchage.pulse

/** Every Heart in a Jar threshold in one place (spec heart-in-a-jar HJ-3.8). */
object PulseConstants {
    // Capture (HJ-3.3, HJ-3.7)
    const val CAPTURE_MS = 25_000L
    const val WARMUP_MS = 3_000L
    const val HARD_CAP_MS = 40_000L
    const val AE_LOCK_AFTER_MS = 1_000L
    const val TARGET_FPS = 30
    const val MIN_ANALYSED_MS = 10_000L

    // Processing (HJ-3.3, HJ-3.4)
    const val RESAMPLE_HZ = 30.0
    const val DETREND_WINDOW_S = 1.5
    const val BAND_LOW_HZ = 0.7
    const val BAND_HIGH_HZ = 3.5
    const val MIN_BPM = 42.0
    const val MAX_BPM = 210.0
    const val AGREE_BPM = 8.0
    const val PEAK_REL_HEIGHT = 0.3
    const val INTERVAL_OUTLIER = 0.30
    const val MIN_SPECTRAL_SHARE = 0.5     // band power near the peak (+ harmonic); noise reaches ~0.46

    // Confidence (HJ-3.5)
    const val GOOD_VALID_SHARE = 0.70
    const val GOOD_SPREAD = 0.08
    const val FAIR_VALID_SHARE = 0.50
    const val FAIR_SPREAD = 0.15

    // Finger check, on 0-255 values (HJ-3.6)
    const val CENTRE_SHARE = 0.4f
    const val MIN_RED = 60.0              // darker: no finger
    const val RED_DOMINANCE = 1.6         // red / luma when a lit finger covers the lens
    const val MAX_SPREAD = 28.0           // std-dev across the region: uneven means not fully covered
    const val BRIGHT_LUMA = 200.0         // brighter and not red: light leaking around the finger
    const val SATURATED_RED = 250.0       // red pinned at the top...
    const val FLAT_RIPPLE = 0.3           // ...with under this much pulse ripple over 2 s: pressing too hard
    const val MOTION_JUMP = 18.0          // red change between two frames: the finger moved
    const val FINGER_LOST_MS = 1_000L

    // Live beats for the heart animation and haptics (design: Session)
    const val LIVE_WINDOW_MS = 4_000L
    const val LIVE_REFRACTORY_MS = 290L

    // Fallback (HJ-5.3)
    const val FALLBACK_DAYS = 7L
}
