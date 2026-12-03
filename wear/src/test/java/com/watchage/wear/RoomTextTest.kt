package com.watchage.wear

import com.watchage.wear.shared.WatchRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Spec wear round-rooms: the words the round rooms show; every one of the five fields is in the card's description. */
class RoomTextTest {
    private val r = WatchRoom("Bed Chamber", "Sleep", "6.1 h", "+1.2 yrs", 2)

    @Test fun state_words_are_the_same_three() {
        assertEquals("On target", RoomText.state(0))
        assertEquals("Watch it", RoomText.state(1))
        assertEquals("Costing years", RoomText.state(2))
    }

    @Test fun the_card_description_carries_all_five_fields() {
        val d = RoomText.describe(r)
        listOf("Bed Chamber", "Sleep", "6.1 h", "+1.2 yrs", "Costing years").forEach { assertTrue(it, it in d) }
    }

    @Test fun header_and_value_line() {
        assertEquals("Equivalent age 38", RoomText.header(38))
        assertNull(RoomText.header(null))
        assertEquals("6.1 h  \u00B7  +1.2 yrs", RoomText.valueLine(r))
        assertEquals("6.1 h", RoomText.valueLine(r.copy(change = "")))
    }

    @Test fun updated_is_labelled_as_the_summary() {
        assertTrue(RoomText.updated(1_764_780_000_000L, TimeZone.getTimeZone("UTC")).startsWith("Summary updated "))
        assertEquals("Summary not updated yet", RoomText.updated(0L))
    }
}
