package com.watchage.requiem

/** Every number of the Heartbeat Requiem music in one place (spec heartbeat-requiem HR-2). */
object RequiemConstants {
    const val SAMPLE_RATE = 44_100
    const val DURATION_S = 90
    const val TOTAL_SAMPLES = SAMPLE_RATE * DURATION_S
    /** Control values (heart rate, stages) are sampled this many times per output second. */
    const val CONTROL_HZ = 100

    // Key: D minor, drone rooted near D2
    const val ROOT_HZ = 73.416
    /** Semitone offsets from the root, one per chord, each lasting [CHORD_S]. */
    val CHORD_SEMITONES = intArrayOf(0, -4, -7, -2)
    const val CHORD_S = 22.5
    const val DETUNE = 1.004
    const val OCTAVE_GLIDE_S = 0.5

    // Drone filter and level, from how far the heart rate is above the night's median
    const val HR_FULL_RISE = 0.5          // 50% above the median is the brightest point
    const val BRIGHT_FLOOR = 0.15
    const val CUTOFF_MIN_HZ = 130.0
    const val CUTOFF_RANGE_HZ = 2300.0
    const val DRONE_LEVEL_MIN = 0.30
    const val DRONE_LEVEL_RANGE = 0.35
    const val HR_SMOOTH_S = 0.35

    // Heartbeat
    const val BEAT_MIN_BPM = 40.0
    const val BEAT_MAX_BPM = 120.0
    const val BEAT_LEVEL = 0.32
    const val DUB_DELAY_S = 0.16
    const val DUB_LEVEL = 0.6

    // Sleep stages
    const val STAGE_SMOOTH_S = 0.4
    const val BELL_HZ = 1174.66           // D6
    const val BELL_LEVEL = 0.06
    const val BELL_EVERY_S = 1.3
    const val BELL_DECAY_S = 2.4
    const val WIND_LEVEL = 0.16

    // Spike stab
    val STAB_HZ = doubleArrayOf(293.66, 311.13, 440.0, 466.16)   // D4 Eb4 A4 Bb4: two minor seconds
    const val STAB_ATTACK_S = 0.005
    const val STAB_DECAY_MIN_S = 1.0
    const val STAB_DECAY_MAX_S = 2.0
    const val STAB_LEVEL_MIN = 0.30
    const val STAB_LEVEL_RANGE = 0.50
    const val STAB_CUTOFF_START_HZ = 5000.0
    const val STAB_CUTOFF_END_HZ = 1200.0
    const val SWELL_S = 1.2
    const val SWELL_LEVEL = 0.35
    /** Samples around a stab that can differ from a render without it (swell + decay). */
    const val STAB_TAIL_S = 2.5

    // Ending
    const val FADE_S = 6.0
    const val FINAL_BEAT_AT_S = 87.6
    const val FINAL_BEAT_LEVEL = 0.5
}
