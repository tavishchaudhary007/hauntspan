package com.watchage.core.memory

import com.watchage.network.SummaryParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DoctorMemoryTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun ms(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun visitBoundary() {
        assertTrue(VisitPolicy.shouldStartNew(null, ms(1, 9), zone))
        assertFalse(VisitPolicy.shouldStartNew(ms(1, 9), ms(1, 12), zone))              // 3 h, same day
        assertTrue(VisitPolicy.shouldStartNew(ms(1, 9), ms(1, 13), zone))               // 4 h idle
        assertTrue(VisitPolicy.shouldStartNew(ms(1, 23, 50), ms(2, 0, 10), zone))       // new day, 20 min
    }

    private fun rx(id: Long, habit: String, day: Long = id) = Prescription(id, habit, "t", "m", day)

    @Test fun replaceSameHabitRetiresOld() {
        val l = PrescriptionRules.add(listOf(rx(1, "sleep")), rx(2, "Sleep"))
        assertEquals(PrescriptionStatus.RETIRED, l.first { it.id == 1L }.status)
        assertEquals(PrescriptionStatus.ACTIVE, l.first { it.id == 2L }.status)
    }

    @Test fun atMostThreeActive() {
        var l = emptyList<Prescription>()
        listOf("a", "b", "c", "d").forEachIndexed { i, h -> l = PrescriptionRules.add(l, rx(i + 1L, h)) }
        assertEquals(3, l.count { it.status == PrescriptionStatus.ACTIVE })
        assertEquals(PrescriptionStatus.RETIRED, l.first { it.id == 1L }.status)
    }

    @Test fun keptAndBroken() {
        val p = rx(1, "sleep")
        assertEquals(PrescriptionStatus.KEPT, PrescriptionRules.review(p, Adherence(5, 7)).status)
        assertEquals(PrescriptionStatus.BROKEN, PrescriptionRules.review(p, Adherence(2, 7)).status)   // 28%
        assertEquals(PrescriptionStatus.ACTIVE, PrescriptionRules.review(p, Adherence(3, 7)).status)   // 43%
        assertEquals(PrescriptionStatus.ACTIVE, PrescriptionRules.review(p, Adherence(1, 3)).status)   // too early
    }

    @Test fun adherenceScoring() {
        val a = Adherence.score(listOf(23.0, 22.5, 24.0, 22.0, 23.5, 21.0, 23.0), 23.0, higherIsBetter = false)
        assertEquals(5, a.met); assertEquals(7, a.days)
        assertEquals(0.0, Adherence.score(emptyList(), 1.0).ratio, 0.0)
    }

    @Test fun targetParsing() {
        assertEquals(8000.0, TargetParser.numeric("8k steps")!!, 0.0)
        assertEquals(7.5, TargetParser.numeric("7.5 hours")!!, 0.0)
        assertNull(TargetParser.numeric("in bed by 23:00"))
        assertNull(TargetParser.numeric("sleep more"))
    }

    @Test fun memoryOffSendsNothing() {
        val s = listOf(VisitSummary("1 Dec", "talked sleep"))
        assertEquals("", DoctorMemoryBuilder.build(false, s, listOf(ScoredPrescription(rx(1, "sleep"), null)), listOf("night shifts")))
    }

    @Test fun memorySizeCap() {
        val long = "word ".repeat(60).trim()
        val s = (1..10).map { VisitSummary("d$it", long) }
        val p = (1..3).map { ScoredPrescription(rx(it.toLong(), "habit$it"), Adherence(4, 7)) }
        val out = DoctorMemoryBuilder.build(true, s, p, listOf("night shifts on Mondays"))
        assertTrue(out.length <= MemoryConstants.MAX_MEMORY_CHARS)
        assertTrue(out.contains("night shifts on Mondays"))          // goals trimmed last
        assertEquals(MemoryConstants.SUMMARIES_SENT, Regex("- d\\d+:").findAll(out).count().coerceAtMost(3))
    }

    @Test fun praiseOrNudge() {
        val hi = DoctorMemoryBuilder.build(true, emptyList(), listOf(ScoredPrescription(rx(1, "sleep"), Adherence(6, 7))), emptyList())
        val lo = DoctorMemoryBuilder.build(true, emptyList(), listOf(ScoredPrescription(rx(1, "sleep"), Adherence(2, 7))), emptyList())
        assertTrue(hi.contains("praise first")); assertTrue(lo.contains("nudge"))
    }

    @Test fun summaryJsonParse() {
        val ok = SummaryParser.parse("""{"summary":"Sleep talk.","prescriptions":[{"habit":"sleep","target":"in bed by 23:00","metric":"bedtime"},{"habit":"","target":"x"}],"goals":["night shifts on Mondays"]}""", 20000)
        assertNotNull(ok)
        assertEquals(1, ok!!.prescriptions.size)
        assertEquals(listOf("night shifts on Mondays"), ok.goals)
        assertNull(SummaryParser.parse("not json", 1))
        assertNull(SummaryParser.parse("""{"prescriptions":[]}""", 1))
    }

    @Test fun summaryWordCapAndFallback() {
        val d = SummaryParser.parse("""{"summary":"${"w ".repeat(100)}","prescriptions":[],"goals":[]}""", 1)!!
        assertEquals(60, d.summary.split(" ").size)
        val f = SummaryRules.fallback((1..9).map { "line$it" })
        assertTrue(f.contains("line9") && f.contains("line5") && !f.contains("line4"))
    }
}
