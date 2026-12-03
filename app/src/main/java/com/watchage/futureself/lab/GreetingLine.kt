package com.watchage.futureself.lab

import com.watchage.futureself.Timeline

/**
 * Spec lab-call-speed SP-8: the one opening line of the lab call, fixed for the day so it can be rendered before the call. Same shape
 * as the live opening the prompt asks Gemini for ("So... you finally called. Sit down, we need to talk about your sleep."), built
 * from the engine's best next step (the habit that costs the most), with no network. Gemini-written lines can replace it later
 * (the `/script` route of task 11); the cache key carries the text's hash, so a new text is a new clip.
 */
object GreetingLine {
    private const val OPEN = "So... you finally called."

    /** [habit]: the label of the best next step ("sleep", "steps"...), or null when there is none (a fit user). */
    fun text(timeline: Timeline, habit: String?): String = when {
        timeline == Timeline.FIXED -> "$OPEN Sit down, I want to thank you for the change you made."
        habit.isNullOrBlank() -> "$OPEN Sit down, we should talk about how we are doing."
        else -> "$OPEN Sit down, we need to talk about your ${habit.trim().lowercase()}."
    }

    /** A short stable id of the text: part of the cache key, so a different line is never played from an older render. */
    fun hash(text: String): String = LabCache.sha256(text.toByteArray()).take(8)

    /** One future's greeting for today: the text and its sentences (what the lab renders), the exact age and the bucket it is cached under. */
    data class Job(val timeline: Timeline, val age: Double, val bucket: Int, val text: String, val sentences: List<String>, val hash: String)

    fun job(timeline: Timeline, looksAge: Double, chronological: Double, habit: String?): Job {
        val age = LabCache.exactAge(looksAge, chronological)
        val text = text(timeline, habit)
        return Job(timeline, age, LabCache.bucket(age), text, LabSentences.split(text).take(4), hash(text))
    }

    /** The greeting of every future in [looks] (the same exact ages the setup upload uses). */
    fun jobs(looks: Map<Timeline, com.watchage.futureself.TimelineLook>, habit: String?, chronological: Double): List<Job> =
        Timeline.entries.mapNotNull { tl -> looks[tl]?.let { job(tl, it.looksAge, chronological, habit) } }
}
