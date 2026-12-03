package com.watchage.futureself.lab.prepare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrepareCoreTest {
    private fun building() = PrepareMachine.reduce(PrepareMachine.begin("j", false, 1000L), PrepareEvent.Uploaded("sid"))
    private fun poll(s: PrepareState, done: Boolean = false, error: String? = null, p: Double = 0.2) =
        PrepareMachine.reduce(s, PrepareEvent.Polled(done, error, p, "motion", "line"))

    // ---- state machine (BP-3, BP-5, BP-8, BP-17)

    @Test fun uploadThenBuildingKeepsTheSession() {
        val s = building()
        assertEquals(PreparePhase.BUILDING, s.phase); assertEquals("sid", s.sessionId)
    }

    @Test fun progressNeverGoesBackwards() {
        assertEquals(0.6, poll(poll(building(), p = 0.6), p = 0.3).progress, 0.0)
    }

    @Test fun doneMovesToDownloadingThenReadyOnlyWhenClipsAreChecked() {
        val d = poll(building(), done = true)
        assertEquals(PreparePhase.DOWNLOADING, d.phase)
        assertEquals(PreparePhase.READY, PrepareMachine.reduce(d, PrepareEvent.Downloaded(true, true, 5000L)).phase)
        assertEquals(PreparePhase.FAILED, PrepareMachine.reduce(d, PrepareEvent.Downloaded(false, true, 5000L)).phase)
        assertEquals(PreparePhase.FAILED, PrepareMachine.reduce(d, PrepareEvent.Downloaded(true, false, 5000L)).phase)
    }

    @Test fun labSideCancelAndLostSessionExpireWithoutRebuild() {
        assertEquals(PreparePhase.EXPIRED, poll(building(), error = "cancelled: grace").phase)
        assertEquals(PreparePhase.EXPIRED, poll(building(), error = "cancelled: deadline").phase)
        assertEquals(PreparePhase.EXPIRED, PrepareMachine.reduce(building(), PrepareEvent.SessionGone).phase)
        assertEquals(PreparePhase.EXPIRED, PrepareMachine.reduce(building(), PrepareEvent.NetworkGaveUp).phase)
    }

    @Test fun otherLabErrorFails() = assertEquals(PreparePhase.FAILED, poll(building(), error = "motion").phase)

    @Test fun under18EndsTheJobWithItsOwnCode() {
        val s = PrepareMachine.reduce(PrepareMachine.begin("j", false, 0L), PrepareEvent.UploadFailed(true))
        assertEquals(PreparePhase.FAILED, s.phase); assertEquals(PrepareMachine.UNDER_18, s.error)
    }

    @Test fun anEndedJobIgnoresEveryEvent() {
        for (end in listOf(PreparePhase.READY, PreparePhase.FAILED, PreparePhase.CANCELLED, PreparePhase.EXPIRED, PreparePhase.IDLE)) {
            val s = building().copy(phase = end)
            assertEquals(s, poll(s, done = true))
            assertEquals(s, PrepareMachine.reduce(s, PrepareEvent.Cancel))
            assertFalse(end.polls)
        }
    }

    @Test fun cancelEndsARunningJob() = assertEquals(PreparePhase.CANCELLED, PrepareMachine.reduce(building(), PrepareEvent.Cancel).phase)

    @Test fun onlyUploadingAndBuildingPoll() {
        assertTrue(PreparePhase.BUILDING.polls); assertTrue(PreparePhase.UPLOADING.polls)
        assertFalse(PreparePhase.DOWNLOADING.polls); assertTrue(PreparePhase.DOWNLOADING.running)
    }

    // ---- exit reason rule (BP-6.1)

    private val run = building().copy(startedAt = 1000L)

    @Test fun swipeWithoutTheButtonCancels() =
        assertTrue(ExitRule.cancelOnRestart(run, listOf(ExitRule.Exit(ExitRule.USER_REQUESTED, 2000L))))

    @Test fun forceStopWithoutTheButtonCancels() =
        assertTrue(ExitRule.cancelOnRestart(run, listOf(ExitRule.Exit(ExitRule.USER_STOPPED, 2000L))))

    @Test fun swipeAfterTheButtonContinues() =
        assertFalse(ExitRule.cancelOnRestart(run.copy(background = true), listOf(ExitRule.Exit(ExitRule.USER_REQUESTED, 2000L))))

    @Test fun systemKillsContinue() {
        // REASON_LOW_MEMORY 3, REASON_CRASH 4, REASON_SIGNALED 2, REASON_OTHER 13
        for (r in listOf(2, 3, 4, 13)) assertFalse(ExitRule.cancelOnRestart(run, listOf(ExitRule.Exit(r, 2000L))))
    }

    @Test fun anExitBeforeTheJobOrAlreadyHandledIsIgnored() {
        assertFalse(ExitRule.cancelOnRestart(run, listOf(ExitRule.Exit(ExitRule.USER_REQUESTED, 500L))))
        assertFalse(ExitRule.cancelOnRestart(run.copy(exitSeen = 2000L), listOf(ExitRule.Exit(ExitRule.USER_REQUESTED, 2000L))))
    }

    @Test fun theNewestExitDecides() {
        val exits = listOf(ExitRule.Exit(ExitRule.USER_REQUESTED, 2000L), ExitRule.Exit(3, 3000L))
        assertFalse(ExitRule.cancelOnRestart(run, exits))
    }

    @Test fun noReasonOrNoRunningJobDoesNothing() {
        assertFalse(ExitRule.cancelOnRestart(run, emptyList()))
        assertFalse(ExitRule.cancelOnRestart(run.copy(phase = PreparePhase.READY), listOf(ExitRule.Exit(ExitRule.USER_REQUESTED, 2000L))))
    }

    // ---- clip validation (BP-13)

    private val mp4 = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())

    @Test fun clipNeedsSizeAndFtyp() {
        assertTrue(ClipCheck.validHeader(100_000, mp4))
        assertFalse(ClipCheck.validHeader(100, mp4))
        assertFalse(ClipCheck.validHeader(100_000, ByteArray(8)))
        assertFalse(ClipCheck.validHeader(100_000, ByteArray(3)))
    }

    @Test fun everyListedClipMustBeValidAndCounted() {
        assertTrue(ClipCheck.allValid(3, listOf(true, true, true)))
        assertFalse(ClipCheck.allValid(3, listOf(true, false, true)))
        assertFalse(ClipCheck.allValid(3, listOf(true, true)))
        assertFalse(ClipCheck.allValid(0, emptyList()))
    }

    @Test fun readyNeedsACallableFuture() {
        assertTrue(ClipCheck.callable(setOf("idle_fixed", "filler_sigh_fixed"), listOf("as_is", "fixed")))
        assertFalse(ClipCheck.callable(setOf("filler_sigh_as_is"), listOf("as_is", "fixed")))
    }

    // ---- announce rule (BP-13, BP-20, BP-23)

    private val ready = building().copy(phase = PreparePhase.READY, readyAt = 5000L)
    private fun at(fg: Boolean = true, locked: Boolean = false, candle: Boolean = false, call: Boolean = false) = Presence(fg, locked, candle, call)

    @Test fun foregroundOnAnotherScreenGetsTheCapsule() = assertEquals(Announce.CAPSULE, AnnounceRule.decide(ready, true, at()))

    @Test fun backgroundOrLockedGetsTheNotification() {
        assertEquals(Announce.NOTIFICATION, AnnounceRule.decide(ready, true, at(fg = false)))
        assertEquals(Announce.NOTIFICATION, AnnounceRule.decide(ready, true, at(locked = true)))
    }

    @Test fun neverOnTheCandleScreenOrInACall() {
        assertEquals(Announce.NONE, AnnounceRule.decide(ready, true, at(candle = true)))
        assertEquals(Announce.NONE, AnnounceRule.decide(ready, true, at(call = true)))
    }

    @Test fun onlyOnceAndOnlyWhenReadyAndCallable() {
        for (a in listOf(Announced.CAPSULE, Announced.NOTIFICATION, Announced.SEEN)) assertEquals(Announce.NONE, AnnounceRule.decide(ready.copy(announced = a), true, at()))
        assertEquals(Announce.NONE, AnnounceRule.decide(ready, false, at()))
        assertEquals(Announce.NONE, AnnounceRule.decide(building(), true, at()))
        assertEquals(Announce.NONE, AnnounceRule.decide(ready.copy(phase = PreparePhase.FAILED), true, at(fg = false)))
    }

    @Test fun sessionKeepTimeDecidesWhetherATapCalls() {
        assertTrue(AnnounceRule.stillCallable(false, 0L + 1, 14 * 60_000L))
        assertFalse(AnnounceRule.stillCallable(false, 1, 16 * 60_000L))
        assertTrue(AnnounceRule.stillCallable(true, 1, 9 * 60_000L))
        assertFalse(AnnounceRule.stillCallable(true, 1, 11 * 60_000L))
        assertFalse(AnnounceRule.stillCallable(true, 0, 1000L))
    }
}
