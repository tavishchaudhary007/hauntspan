package com.watchage.ghosts

/** What ARCore says about this phone. Mirrors ArCoreApk.Availability without needing Android. */
enum class ArAvailability { SUPPORTED_INSTALLED, SUPPORTED_NOT_INSTALLED, UNSUPPORTED, UNKNOWN }

enum class GhostMode { AR, FLAT }

/** Why the flat scene is shown, in plain words (BG-4.1). */
enum class FlatReason(val message: String) {
    NO_AR("This phone can't do AR, so the ghosts came to you instead."),
    AR_NOT_INSTALLED("Google Play Services for AR is not installed, so the ghosts came to you instead."),
    CAMERA_DENIED("The camera is off limits, so the ghosts came to you instead.")
}

data class ModeChoice(val mode: GhostMode, val reason: FlatReason?)

/** Picks AR or the flat scene (BG-4). Pure logic, so it is unit-tested. */
object GhostModeChooser {
    fun choose(ar: ArAvailability, cameraGranted: Boolean): ModeChoice = when {
        ar == ArAvailability.UNSUPPORTED || ar == ArAvailability.UNKNOWN -> ModeChoice(GhostMode.FLAT, FlatReason.NO_AR)
        ar == ArAvailability.SUPPORTED_NOT_INSTALLED -> ModeChoice(GhostMode.FLAT, FlatReason.AR_NOT_INSTALLED)
        !cameraGranted -> ModeChoice(GhostMode.FLAT, FlatReason.CAMERA_DENIED)
        else -> ModeChoice(GhostMode.AR, null)
    }
}
