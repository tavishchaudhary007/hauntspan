package com.watchage.network.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.watchage.core.night.HrPoint
import com.watchage.core.night.NightRecord
import com.watchage.core.night.NightResult
import com.watchage.core.night.NightSpikeDetector
import com.watchage.data.db.HealthSnapshot
import com.watchage.engine.AgeModel
import com.watchage.engine.AgeResult
import com.watchage.network.ChatTurn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import kotlin.random.Random

/** Spec ghost-doctor-tools GDT-5: each tool on fixed fixture data, properties, and the loop. */
class GhostToolsTest {
    private val today = LocalDate.of(2026, 11, 30)   // a Monday

    /** 60 days of fixed data, with a slightly better last week. */
    private fun fixture(rnd: Random = Random(7), days: Int = 60): List<HealthSnapshot> = (0 until days).map { i ->
        val d = today.minusDays((days - 1 - i).toLong())
        val good = i >= days - 7
        HealthSnapshot(
            date = d.toString(),
            sleepDurationHours = (if (good) 7.4 else 6.3) + rnd.nextDouble(-0.2, 0.2),
            sleepRegularityIndex = 66.0 + rnd.nextDouble(-3.0, 3.0),
            stepsPerDay = 6500.0 + rnd.nextDouble(-800.0, 800.0),
            hrZonesLowMinPerWeek = 80.0, hrZonesHighMinPerWeek = 6.0, strengthMinPerWeek = 20.0,
            vo2MaxMlKgMin = 41.0, restingHrBpm = 61.0 + rnd.nextDouble(-2.0, 2.0), leanMassFraction = 0.78,
            computedWeeklyAge = null, chronologicalAge = 33.0, jurcaInputRestingHr = null,
            sleepNightHours = (if (good) 7.4 else 6.3), sriRolling14 = 66.0, sleepRhrBpm = 61.0,
            zonesLowMinDay = if (i % 3 == 0) 30.0 else 0.0, zonesHighMinDay = if (i % 7 == 0) 6.0 else 0.0,
            strengthMinDay = if (i % 4 == 0) 20.0 else 0.0
        )
    }

    private fun ctx(s: List<HealthSnapshot> = fixture(), night: NightResult? = null) =
        ToolContext(s, 33.0, today, lastNight = { night })

    private fun run(reg: ToolRegistry, name: String, args: String = "{}") =
        runBlocking { reg.execute(name, JsonParser.parseString(args).asJsonObject) }

    private fun whatIfArgs(vararg c: Pair<String, Double>) = JsonObject().apply {
        add("changes", JsonArray().apply { c.forEach { (h, v) -> add(JsonObject().apply { addProperty("habit", h); addProperty("value", v) }) } })
    }

    // ---------------------------------------------------------------- each tool

    @Test fun currentAgeMatchesTheEngine() {
        val c = ctx()
        val r = run(ToolRegistry(c), ToolRegistry.GET_CURRENT_AGE).result
        val e = c.result as AgeResult.Computed
        assertEquals(ToolRegistry.r1(e.weeklyAge), r.get("equivalent_age").asDouble, 0.0)
        assertEquals(33.0, r.get("chronological_age").asDouble, 0.0)
        assertEquals(9, r.getAsJsonArray("habits").size())
        val sleep = r.getAsJsonArray("habits").first { it.asJsonObject.get("habit").asString == "sleep_duration" }.asJsonObject
        assertEquals(ToolRegistry.r2(e.perMetricYears["sleep_duration"]!!), sleep.get("years").asDouble, 0.0)
    }

    @Test fun pointEstimateEqualsComputeExactly() {
        val s = fixture()
        val e = AgeModel.compute(s, 33.0) as AgeResult.Computed
        val p = AgeModel.pointEstimate(AgeModel.windowAverages(s), 33.0)
        assertEquals(e.weeklyAge, p.equivalentAge, 0.0)
        assertEquals(e.perMetricYears, p.perMetricYears)
    }

    @Test fun whatIfSleepEightHoursMakesYouYounger() {
        val r = run(ToolRegistry(ctx()), ToolRegistry.WHAT_IF, whatIfArgs("sleep_duration" to 8.0).toString()).result
        assertTrue(r.get("difference_years").asDouble < 0)
        assertEquals(8.0, r.getAsJsonArray("habits")[0].asJsonObject.get("value_after").asDouble, 0.0)
        assertFalse(r.has("clamped"))
    }

    @Test fun whatIfClampsAndSaysSo() {
        val r = run(ToolRegistry(ctx()), ToolRegistry.WHAT_IF, whatIfArgs("steps" to 90000.0).toString()).result
        val c = r.getAsJsonArray("clamped")[0].asJsonObject
        assertEquals(40000.0, c.get("used").asDouble, 0.0)
        assertEquals(90000.0, c.get("requested").asDouble, 0.0)
    }

    @Test fun invalidArgumentsReturnErrorObjects() {
        val reg = ToolRegistry(ctx())
        for (args in listOf("{}", """{"changes":[]}""", """{"changes":[{"habit":"naps","value":2}]}""", """{"changes":[{"habit":"steps","value":"lots"}]}""",
            """{"changes":[{"habit":"steps","value":1},{"habit":"steps","value":2}]}""")) {
            assertEquals("invalid_argument", run(reg, ToolRegistry.WHAT_IF, args).result.get("error").asString)
        }
        assertEquals("invalid_argument", run(reg, ToolRegistry.COMPARE_WEEKS, """{"week_a_start":"2026-11-24","week_b_start":"2026-11-30"}""").result.get("error").asString) // Tuesday
        assertEquals("invalid_argument", run(reg, ToolRegistry.COMPARE_WEEKS, """{"week_a_start":"yesterday","week_b_start":"2026-11-30"}""").result.get("error").asString)
        assertEquals("invalid_argument", run(reg, ToolRegistry.GET_HABIT_HISTORY, """{"habit":"naps"}""").result.get("error").asString)
        assertEquals("unknown_tool", run(reg, "rm_rf").result.get("error").asString)
    }

    @Test fun compareWeeksSeesTheBetterLastWeek() {
        val r = run(ToolRegistry(ctx()), ToolRegistry.COMPARE_WEEKS, """{"week_a_start":"2026-11-16","week_b_start":"2026-11-23"}""").result
        val a = r.getAsJsonObject("week_a").getAsJsonArray("habits").first { it.asJsonObject.get("habit").asString == "sleep_duration" }.asJsonObject
        val b = r.getAsJsonObject("week_b").getAsJsonArray("habits").first { it.asJsonObject.get("habit").asString == "sleep_duration" }.asJsonObject
        assertEquals(6.3, a.get("value").asDouble, 1e-9)
        assertTrue(b.get("value").asDouble > 6.3)   // the last 7 days include part of that week
        assertNotNull(r.get("equivalent_age_difference"))
    }

    @Test fun compareWeeksReportsMissingDataPerHabit() {
        val s = fixture().map { it.copy(vo2MaxMlKgMin = null, vo2RunDay = null) }
        val r = run(ToolRegistry(ctx(s)), ToolRegistry.COMPARE_WEEKS, """{"week_a_start":"2026-11-16","week_b_start":"2026-11-23"}""").result
        val vo2 = r.getAsJsonObject("week_a").getAsJsonArray("habits").first { it.asJsonObject.get("habit").asString == "vo2max" }.asJsonObject
        assertTrue(vo2.get("missing").asBoolean)
        assertFalse(vo2.has("value"))
        // A week with no snapshots at all has no age and no difference.
        val empty = run(ToolRegistry(ctx()), ToolRegistry.COMPARE_WEEKS, """{"week_a_start":"2026-06-08","week_b_start":"2026-11-23"}""").result
        assertTrue(empty.get("equivalent_age_difference").isJsonNull)
    }

    @Test fun bestNextStepIsRankedWithSteps() {
        val r = run(ToolRegistry(ctx()), ToolRegistry.BEST_NEXT_STEP).result.getAsJsonArray("ranked")
        assertEquals(9, r.size())
        val saved = r.map { it.asJsonObject.get("years_saved").asDouble }
        assertEquals(saved.sortedDescending(), saved)
        val steps = r.first { it.asJsonObject.get("habit").asString == "steps" }.asJsonObject
        assertEquals(steps.get("value_now").asDouble + 2000.0, steps.get("value_after_step").asDouble, 0.01)
    }

    @Test fun partStatesListEveryPart() {
        val r = run(ToolRegistry(ctx()), ToolRegistry.GET_PART_STATES).result.getAsJsonArray("parts")
        assertEquals(9, r.size())
        val heart = r.first { it.asJsonObject.get("part").asString == "heart" }.asJsonObject
        assertEquals("resting_hr", heart.get("habit").asString)
        assertTrue(heart.get("state").asString in setOf("alive", "patched", "failing", "not enough data yet"))
    }

    @Test fun habitHistoryHasDailyValuesMeanAndTrend() {
        val reg = ToolRegistry(ctx())
        val r = run(reg, ToolRegistry.GET_HABIT_HISTORY, """{"habit":"sleep_duration","days":30}""").result
        assertEquals(30, r.getAsJsonArray("values").size())
        assertEquals("rising", r.get("trend").asString)
        val v = r.getAsJsonArray("values")[0].asJsonObject
        assertEquals(setOf("date", "value"), v.keySet())
        assertTrue(v.get("date").asString.matches(Regex("""\d{4}-\d{2}-\d{2}""")))   // a day, nothing finer
        val capped = run(reg, ToolRegistry.GET_HABIT_HISTORY, """{"habit":"steps","days":400}""").result
        assertEquals(90, capped.get("days").asInt)
    }

    @Test fun lastNightAggregatesOnlyAndNotAvailable() {
        val start = 1_796_000_000_000L
        val pts = (0..400).map { HrPoint(start + it * 60_000L, if (it in 100..110) 95.0 else 58.0) }
        val night = NightSpikeDetector.analyse(NightRecord(start, start + 400 * 60_000L, pts))
        val r = run(ToolRegistry(ctx(night = night)), ToolRegistry.GET_LAST_NIGHT).result
        assertEquals(1, r.get("spike_count").asInt)
        assertEquals(setOf("peak_bpm", "minutes", "severity"), r.getAsJsonArray("spikes")[0].asJsonObject.keySet())
        assertFalse(r.toString().contains(start.toString().take(8)))       // no epoch times
        assertEquals("not available", run(ToolRegistry(ctx()), ToolRegistry.GET_LAST_NIGHT).result.get("status").asString)
        assertEquals("no_sleep_session", run(ToolRegistry(ctx(night = NightResult.NoSleep)), ToolRegistry.GET_LAST_NIGHT).result.get("error").asString)
    }

    @Test fun calibratingUserGetsAnErrorObject() {
        val r = run(ToolRegistry(ctx(fixture(days = 10))), ToolRegistry.GET_CURRENT_AGE).result
        assertEquals("calibrating", r.get("error").asString)
        assertEquals(10, r.get("days_available").asInt)
    }

    @Test fun declarationsCoverEveryToolWithTheHabitEnum() {
        val d = ToolRegistry.declarations()
        assertEquals(ToolRegistry.NAMES, d.map { it.asJsonObject.get("name").asString })
        val habitEnum = d[1].asJsonObject.getAsJsonObject("parameters").getAsJsonObject("properties").getAsJsonObject("changes")
            .getAsJsonObject("items").getAsJsonObject("properties").getAsJsonObject("habit").getAsJsonArray("enum").map { it.asString }
        assertEquals(listOf("sleep_duration", "sleep_consistency", "resting_hr", "vo2max", "zone45_minutes", "zone13_minutes", "strength", "body_fat", "steps"), habitEnum)
    }

    // ---------------------------------------------------------------- properties

    @Test fun whatIfWithCurrentValuesReturnsTheCurrentAgeExactly() {
        val rnd = Random(11)
        repeat(30) {
            val c = ctx(fixture(Random(rnd.nextInt())))
            val reg = ToolRegistry(c)
            val subset = ToolHabit.entries.shuffled(rnd).take(rnd.nextInt(1, 10))
            val w = reg.runWhatIf(subset.map { it to it.read(c.averages)!! })
            assertEquals((c.result as AgeResult.Computed).weeklyAge, w.after, 0.0)
            assertEquals(0.0, w.difference, 0.0)
        }
    }

    @Test fun clampingAlwaysKeepsValuesInRange() {
        val rnd = Random(12)
        val reg = ToolRegistry(ctx())
        repeat(500) {
            val h = ToolHabit.entries.random(rnd)
            val v = rnd.nextDouble(-1e6, 1e6)
            val w = reg.runWhatIf(listOf(h to v))
            assertTrue(w.changes[0].used in h.min..h.max)
            assertEquals(v !in h.min..h.max, w.changes[0].clamped)
        }
    }

    @Test fun compareAWeekWithItselfIsZero() {
        val rnd = Random(13)
        repeat(20) {
            val reg = ToolRegistry(ctx(fixture(Random(rnd.nextInt()))))
            val monday = today.minusWeeks(rnd.nextLong(0, 8))
            val r = run(reg, ToolRegistry.COMPARE_WEEKS, """{"week_a_start":"$monday","week_b_start":"$monday"}""").result
            assertEquals(0.0, r.get("equivalent_age_difference").asDouble, 0.0)
        }
    }

    @Test fun bestNextStepNeverSavesNegativeYears() {
        val rnd = Random(14)
        repeat(40) {
            val s = fixture(Random(rnd.nextInt())).map {
                it.copy(
                    sleepDurationHours = rnd.nextDouble(3.0, 12.0), stepsPerDay = rnd.nextDouble(0.0, 40000.0),
                    restingHrBpm = rnd.nextDouble(35.0, 110.0), vo2MaxMlKgMin = rnd.nextDouble(15.0, 80.0),
                    leanMassFraction = rnd.nextDouble(0.45, 0.95), hrZonesHighMinPerWeek = rnd.nextDouble(0.0, 300.0)
                )
            }
            ToolRegistry(ctx(s)).steps().forEach { assertTrue(it.yearsSaved >= 0.0) }
        }
    }

    // ---------------------------------------------------------------- the loop, with a fake Gemini

    private fun text(t: String) = JsonObject().apply {
        addProperty("role", "model"); add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", t) }) })
    }

    private fun call(name: String, args: JsonObject = JsonObject(), sig: String? = null) = JsonObject().apply {
        addProperty("role", "model")
        add("parts", JsonArray().apply {
            add(JsonObject().apply {
                add("functionCall", JsonObject().apply { addProperty("name", name); add("args", args) })
                sig?.let { addProperty("thoughtSignature", it) }
            })
        })
    }

    private class Fake(val replies: (Int, JsonArray, String) -> JsonObject?) : GhostToolTransport {
        var n = 0
        val seen = ArrayList<JsonArray>()
        val modes = ArrayList<String>()
        override suspend fun generate(contents: JsonArray, declarations: JsonArray, mode: String): JsonObject? {
            seen += contents.deepCopy(); modes += mode
            return replies(n++, contents, mode)
        }
    }

    private fun loop(f: Fake) = GhostToolLoop(f, ToolRegistry(ctx()))

    @Test fun loopSingleCall() = runBlocking {
        val f = Fake { i, _, _ -> if (i == 0) call("what_if", whatIfArgs("sleep_duration" to 8.0), sig = "sig-1") else text("You'd be younger.") }
        val r = loop(f).run(listOf(ChatTurn(ChatTurn.ROLE_USER, "hi"), ChatTurn(ChatTurn.ROLE_GHOST, "Boo.")), "What if I slept 8 hours?") as LoopResult.Answer
        assertEquals("You'd be younger.", r.text)
        assertEquals(listOf("what_if"), r.traces.map { it.name })
        val second = f.seen[1]
        // The model's turn goes back unchanged (thought signature kept), then our functionResponse.
        assertEquals("sig-1", second[second.size() - 2].asJsonObject.getAsJsonArray("parts")[0].asJsonObject.get("thoughtSignature").asString)
        val resp = second[second.size() - 1].asJsonObject.getAsJsonArray("parts")[0].asJsonObject.getAsJsonObject("functionResponse")
        assertEquals("what_if", resp.get("name").asString)
        assertTrue(resp.getAsJsonObject("response").has("equivalent_age_after"))
    }

    @Test fun loopChainedCalls() = runBlocking {
        val f = Fake { i, _, _ ->
            when (i) { 0 -> call("get_current_age"); 1 -> call("best_next_step"); else -> text("Fix your steps.") }
        }
        val r = loop(f).run(emptyList(), "What should I fix first?") as LoopResult.Answer
        assertEquals(listOf("get_current_age", "best_next_step"), r.traces.map { it.name })
        assertEquals(3, f.n)
    }

    @Test fun loopCapsAtFiveCallsThenAsksForAnAnswer() = runBlocking {
        val f = Fake { _, _, mode -> if (mode == "NONE") text("With what I have: boo.") else call("get_current_age") }
        val r = loop(f).run(emptyList(), "Again and again") as LoopResult.Answer
        assertEquals(5, r.traces.size)
        assertEquals(listOf("AUTO", "AUTO", "AUTO", "AUTO", "AUTO", "NONE"), f.modes)
        assertEquals("With what I have: boo.", r.text)
    }

    @Test fun loopInvalidArgumentGoesBackAsAnErrorObject() = runBlocking {
        val f = Fake { i, _, _ -> if (i == 0) call("what_if", whatIfArgs("naps" to 3.0)) else text("No such habit.") }
        val r = loop(f).run(emptyList(), "naps?") as LoopResult.Answer
        assertTrue(r.traces[0].isError)
        val resp = f.seen[1].last().asJsonObject.getAsJsonArray("parts")[0].asJsonObject.getAsJsonObject("functionResponse").getAsJsonObject("response")
        assertEquals("invalid_argument", resp.get("error").asString)
    }

    @Test fun loopNetworkFailureFallsBackGracefully() = runBlocking {
        val thrown = GhostToolLoop({ _, _, _ -> throw IOException("offline") }, ToolRegistry(ctx())).run(emptyList(), "hi")
        assertTrue(thrown is LoopResult.Failed)
        val nulled = loop(Fake { i, _, _ -> if (i == 0) call("get_current_age") else null }).run(emptyList(), "hi") as LoopResult.Failed
        assertEquals(1, nulled.traces.size)
    }

    @Test fun offlineChipsRunTheirTool() = runBlocking {
        val reg = ToolRegistry(ctx())
        LabChips.ALL.forEach { chip ->
            val (name, args) = LabChips.toolFor(chip, today)!!
            val t = reg.execute(name, args)
            assertFalse("$chip -> ${t.result}", t.isError)
            assertTrue(LabChips.cardText(chip, t).isNotBlank())
        }
        assertEquals(null, LabChips.toolFor("Tell me a story", today))
        val (_, weeks) = LabChips.toolFor(LabChips.WEEKS, today)!!
        assertEquals("2026-11-23", weeks.get("week_a_start").asString)
        assertEquals("2026-11-30", weeks.get("week_b_start").asString)
    }
}
