package com.watchage.ui.trends.monster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** RQ-4.6: spark origins sit on the base layer's opaque pixels, so the body hides where every spark starts. */
class MonsterSparksTest {
    private fun file(rel: String): File = listOf(File(rel), File("app/$rel")).first { it.exists() }

    private val anchors = MonsterAnchors.parse(file("src/main/assets/monster_anchors.json").readText())

    @Test fun originsAreFiveAPixelsBehindTheTipsTowardTheNeck() {
        val o = MonsterSparks.origins(anchors)
        val l = anchors.boltLeftTip; val r = anchors.boltRightTip
        assertEquals(MonsterSparks.BEHIND_PX, kotlin.math.abs(o[0] - l[0]), 1e-4f)
        assertEquals(MonsterSparks.BEHIND_PX, kotlin.math.abs(o[2] - r[0]), 1e-4f)
        val cx = (l[0] + r[0]) / 2f
        assertTrue(kotlin.math.abs(o[0] - cx) < kotlin.math.abs(l[0] - cx))
        assertTrue(kotlin.math.abs(o[2] - cx) < kotlin.math.abs(r[0] - cx))
        assertTrue(MonsterSparks.outward(anchors, true) != MonsterSparks.outward(anchors, false))
    }

    @Test fun originsAreInsideTheOpaqueBody() {
        val img = Png.read(file("src/main/res/drawable-nodpi/monster_base.png"))
        val sx = img.width / anchors.width.toFloat(); val sy = img.height / anchors.height.toFloat()
        val o = MonsterSparks.origins(anchors)
        for (i in 0..1) {
            val x = (o[2 * i] * sx).toInt().coerceIn(0, img.width - 1)
            val y = (o[2 * i + 1] * sy).toInt().coerceIn(0, img.height - 1)
            val alpha = img.alpha(x, y)
            assertTrue("origin $i at ($x, $y) has alpha $alpha", alpha >= 250)
        }
    }

    /** A tiny PNG reader for 8-bit RGBA (javax.imageio is not on the Android unit-test classpath). */
    private class Png(val width: Int, val height: Int, private val rows: Array<ByteArray>) {
        fun alpha(x: Int, y: Int): Int = rows[y][x * 4 + 3].toInt() and 0xFF
        companion object {
            fun read(f: File): Png {
                val inp = java.io.DataInputStream(f.inputStream().buffered())
                inp.skipBytes(8)
                var w = 0; var h = 0; var depth = 0; var type = 0
                val idat = java.io.ByteArrayOutputStream()
                while (true) {
                    val len = inp.readInt()
                    val kind = String(ByteArray(4).also { inp.readFully(it) }, Charsets.US_ASCII)
                    val data = ByteArray(len).also { inp.readFully(it) }
                    inp.readInt()
                    when (kind) {
                        "IHDR" -> { val b = java.nio.ByteBuffer.wrap(data); w = b.int; h = b.int; depth = data[8].toInt(); type = data[9].toInt() }
                        "IDAT" -> idat.write(data)
                        "IEND" -> break
                    }
                }
                check(depth == 8 && type == 6) { "expected 8-bit RGBA, got depth $depth type $type" }
                val raw = java.util.zip.InflaterInputStream(idat.toByteArray().inputStream()).readBytes()
                val bpp = 4; val stride = w * bpp
                val rows = Array(h) { ByteArray(stride) }
                var p = 0
                for (y in 0 until h) {
                    val filter = raw[p++].toInt()
                    val cur = rows[y]; val prev = if (y > 0) rows[y - 1] else ByteArray(stride)
                    for (i in 0 until stride) {
                        val x = raw[p++].toInt() and 0xFF
                        val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
                        val b = prev[i].toInt() and 0xFF
                        val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                        val v = when (filter) {
                            0 -> x; 1 -> x + a; 2 -> x + b; 3 -> x + (a + b) / 2
                            else -> { val pp = a + b - c; val pa = kotlin.math.abs(pp - a); val pb = kotlin.math.abs(pp - b); val pc = kotlin.math.abs(pp - c)
                                x + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c }
                        }
                        cur[i] = v.toByte()
                    }
                }
                return Png(w, h, rows)
            }
        }
    }
}
