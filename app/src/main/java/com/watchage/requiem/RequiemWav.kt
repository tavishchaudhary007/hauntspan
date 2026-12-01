package com.watchage.requiem

import java.io.OutputStream

/** 16-bit PCM and WAV for the rendered piece (spec heartbeat-requiem HR-4). Pure, no Android. */
object RequiemWav {
    fun toPcm16(samples: FloatArray): ShortArray =
        ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }

    /** Writes a mono 16-bit WAV at [rate] Hz. */
    fun write(pcm: ShortArray, out: OutputStream, rate: Int = RequiemConstants.SAMPLE_RATE) {
        val dataBytes = pcm.size * 2
        val h = ByteArray(44)
        fun str(o: Int, s: String) { for (k in s.indices) h[o + k] = s[k].code.toByte() }
        fun int(o: Int, v: Int) { for (k in 0 until 4) h[o + k] = (v ushr (8 * k)).toByte() }
        fun short(o: Int, v: Int) { h[o] = v.toByte(); h[o + 1] = (v ushr 8).toByte() }
        str(0, "RIFF"); int(4, 36 + dataBytes); str(8, "WAVE")
        str(12, "fmt "); int(16, 16); short(20, 1); short(22, 1); int(24, rate); int(28, rate * 2); short(32, 2); short(34, 16)
        str(36, "data"); int(40, dataBytes)
        out.write(h)
        val chunk = ByteArray(8192)
        var i = 0
        while (i < pcm.size) {
            val n = minOf(chunk.size / 2, pcm.size - i)
            for (k in 0 until n) { val v = pcm[i + k].toInt(); chunk[2 * k] = v.toByte(); chunk[2 * k + 1] = (v shr 8).toByte() }
            out.write(chunk, 0, n * 2)
            i += n
        }
    }
}
