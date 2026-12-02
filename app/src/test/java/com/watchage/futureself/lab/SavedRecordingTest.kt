package com.watchage.futureself.lab

import com.watchage.ui.futureself.LabStep
import com.watchage.ui.futureself.SetupEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Spec future-self-reuse-recording RU-5. */
class SavedRecordingTest {
    private lateinit var dir: File
    private lateinit var rec: SavedRecording

    @Before fun setUp() {
        dir = Files.createTempDirectory("saved_take").toFile()
        rec = SavedRecording(dir)
        rec.consent.writeBytes(ByteArray((SavedRecording.MIN_CONSENT_BYTES + 100).toInt()) { (it % 251).toByte() })
        rec.video.writeBytes(ByteArray((SavedRecording.MIN_VIDEO_BYTES + 1).toInt()))
        rec.photo.writeBytes(ByteArray(2048) { 7 })
        rec.save("Raj", LabConstants.consentLine("Raj"), 1_000L)
    }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun entry() = SetupEntry.firstStep(rec.valid())

    @Test fun saved_recording_skips_the_consent_and_recording_screens() {
        assertTrue(rec.valid())
        assertEquals(LabStep.UPLOAD, entry())
        val r = rec.load()!!
        assertEquals(LabConstants.CONSENT_VERSION, r.version)
        assertEquals("Raj", r.name)
        assertEquals(LabConstants.consentLine("Raj"), r.line)
    }

    @Test fun delete_forces_a_re_record() {
        rec.delete()
        assertFalse(rec.valid())
        assertEquals(LabStep.CONSENT_LINE, entry())
        assertTrue(listOf(rec.consent, rec.video, rec.photo, rec.record).none { it.exists() })
    }

    @Test fun record_again_forces_a_re_record() {
        rec.forget()
        assertFalse(rec.valid())
        assertEquals(LabStep.CONSENT_LINE, entry())
        // The take itself stays until the new one overwrites it.
        assertTrue(rec.video.exists())
    }

    @Test fun missing_file_forces_a_re_record() {
        for (f in listOf(rec.consent, rec.video, rec.photo, rec.record)) {
            val bytes = f.readBytes()
            f.delete()
            assertEquals("without ${f.name}", LabStep.CONSENT_LINE, entry())
            f.writeBytes(bytes)
            assertEquals(LabStep.UPLOAD, entry())
        }
    }

    @Test fun too_short_or_damaged_files_force_a_re_record() {
        rec.video.writeBytes(ByteArray(1000))
        assertFalse(rec.valid())
        setUp()
        rec.consent.appendBytes(byteArrayOf(1, 2, 3))      // changed since consent was given
        assertFalse(rec.valid())
        setUp()
        rec.record.writeText("{not json")
        assertFalse(rec.valid())
    }

    @Test fun changed_consent_version_forces_a_re_record() {
        assertTrue(rec.valid(LabConstants.CONSENT_VERSION))
        assertFalse(rec.valid(LabConstants.CONSENT_VERSION + 1))
    }
}
