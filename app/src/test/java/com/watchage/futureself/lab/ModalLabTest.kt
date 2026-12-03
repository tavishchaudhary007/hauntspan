package com.watchage.futureself.lab

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec modal-lab MODAL-5: the Modal button's lab, the warm-up ping, the fallback note, and the Colab path unchanged. */
class ModalLabTest {
    private val http = OkHttpClient()

    @Test fun the_modal_lab_goes_to_lab_modal_with_the_device_id() {
        val m = LabClient(http, "https://ghost.example.workers.dev/", "app-token", prefix = LabEndpoint.MODAL, deviceId = "dev-1")
        assertEquals("https://ghost.example.workers.dev/lab-modal/speak", m.url("/speak"))
        assertEquals("https://ghost.example.workers.dev/lab-modal/clips/abc/x.mp4", m.url("/clips/abc/x.mp4"))
        assertEquals("dev-1", m.headers[LabClient.DEVICE_HEADER])
        assertEquals("app-token", m.headers[LabClient.TOKEN_HEADER])
        assertTrue(m.isModal)
    }

    @Test fun the_colab_button_is_unchanged() {
        val c = LabClient(http, "https://ghost.example.workers.dev/", "app-token")
        assertEquals("https://ghost.example.workers.dev/lab/speak", c.url("/speak"))
        assertEquals(mapOf(LabClient.TOKEN_HEADER to "app-token"), c.headers)       // no device id, as before
        assertFalse(c.isModal)
        assertFalse(c.warm())                                                          // the warm-up ping is Modal only
    }

    @Test fun the_warm_up_goes_out_at_most_once_every_5_minutes() {
        val g = ModalWarmGate()
        assertTrue(g.take(1_000))
        assertFalse(g.take(1_000 + 60_000))
        assertFalse(g.take(1_000 + ModalWarmGate.EVERY_MS - 1))
        assertTrue(g.take(1_000 + ModalWarmGate.EVERY_MS))
        assertFalse(g.take(1_000 + ModalWarmGate.EVERY_MS + 1))
        assertEquals(5 * 60_000L, ModalWarmGate.EVERY_MS)
    }

    @Test fun a_modal_failure_falls_back_to_the_on_device_call_with_the_note() {
        // The Modal call runs the same LabController, so the same recovery applies: one retry, then the on-device call.
        assertEquals(LabAction.RETRY, LabRecovery.next(LabFailure.TIMEOUT, retriesUsed = 0, canResetup = true))
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(LabFailure.TIMEOUT, retriesUsed = 1, canResetup = true))
        assertEquals(LabAction.FALLBACK_TO_DEVICE, LabRecovery.next(LabFailure.SERVER, retriesUsed = 1, canResetup = true))
        assertEquals("Lab unavailable, using on-device call", com.watchage.ui.futureself.FutureSelfViewModel.MODAL_UNAVAILABLE)
        assertEquals(LabRecovery.LAB_UNAVAILABLE, com.watchage.ui.futureself.FutureSelfViewModel.MODAL_UNAVAILABLE)
        assertEquals(2, PlaybackPlanner.MAX_FILLERS)                                   // at most two fillers, then idle
    }
}
