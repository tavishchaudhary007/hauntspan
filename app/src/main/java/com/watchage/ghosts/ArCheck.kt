package com.watchage.ghosts

import android.content.Context
import com.google.ar.core.ArCoreApk
import kotlinx.coroutines.delay

/** Asks ARCore whether this phone can do AR (spec bedroom-ghosts BG-2.2). */
object ArCheck {
    private fun map(a: ArCoreApk.Availability): ArAvailability = when (a) {
        ArCoreApk.Availability.SUPPORTED_INSTALLED -> ArAvailability.SUPPORTED_INSTALLED
        ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD,
        ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> ArAvailability.SUPPORTED_NOT_INSTALLED
        ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE -> ArAvailability.UNSUPPORTED
        else -> ArAvailability.UNKNOWN
    }

    /** Waits a moment while ARCore is still checking (it can answer "checking" first). */
    suspend fun availability(context: Context): ArAvailability {
        var a = runCatching { ArCoreApk.getInstance().checkAvailability(context) }.getOrNull() ?: return ArAvailability.UNKNOWN
        var tries = 0
        while (a.isTransient && tries++ < 10) {
            delay(200)
            a = runCatching { ArCoreApk.getInstance().checkAvailability(context) }.getOrNull() ?: return ArAvailability.UNKNOWN
        }
        return map(a)
    }
}
