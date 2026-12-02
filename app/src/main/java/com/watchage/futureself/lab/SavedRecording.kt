package com.watchage.futureself.lab

import com.google.gson.Gson
import java.io.File
import java.security.MessageDigest

/** What the user agreed to, and when (spec future-self-reuse-recording RU-1.2). */
data class ConsentRecord(val version: Int, val name: String, val line: String, val recordedAtMs: Long, val consentSha256: String)

/**
 * The one take the lab setup needs: consent line, script video and photo, kept in app-private storage next to its
 * consent record, so the next setup can skip the consent and recording screens (RU-1, RU-2). JVM-only, unit tested.
 */
class SavedRecording(dir: File) {
    val consent = File(dir, "consent.wav")
    val video = File(dir, "driving.mp4")
    val photo = File(dir, "photo.jpg")
    val record = File(dir, "consent.json")

    /** RU-1.2: written once the whole take is in. */
    fun save(name: String, line: String, nowMs: Long): ConsentRecord {
        val r = ConsentRecord(LabConstants.CONSENT_VERSION, name, line, nowMs, sha256(consent))
        record.parentFile?.mkdirs()
        record.writeText(gson.toJson(r))
        return r
    }

    fun load(): ConsentRecord? = runCatching { gson.fromJson(record.readText(), ConsentRecord::class.java) }.getOrNull()

    /**
     * RU-2.2: every file there, readable and big enough (consent line 3 s or more, script video over 200 KB, a photo),
     * the record readable, the same consent version, and the consent recording unchanged since it was given.
     */
    fun valid(version: Int = LabConstants.CONSENT_VERSION): Boolean = runCatching {
        val files = listOf(consent, video, photo, record)
        if (files.any { !it.isFile || !it.canRead() }) return false
        if (consent.length() < MIN_CONSENT_BYTES || video.length() <= MIN_VIDEO_BYTES || photo.length() <= 0L) return false
        val r = load() ?: return false
        r.version == version && r.consentSha256.isNotEmpty() && r.consentSha256 == sha256(consent)
    }.getOrDefault(false)

    /** RU-3.2 "Record again": the consent record goes at once; the new take overwrites the files. */
    fun forget() { record.delete() }

    /** RU-3.1 and RU-4.1: the take and its record. */
    fun delete() { listOf(record, consent, video, photo).forEach { it.delete() } }

    companion object {
        private val gson = Gson()
        /** 44-byte WAV header plus 3 s of 24 kHz mono PCM16 (the flow's own minimum for the consent line). */
        const val MIN_CONSENT_BYTES = 44L + 3L * 24_000L * 2L
        const val MIN_VIDEO_BYTES = 200_000L

        fun sha256(f: File): String = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }
}
