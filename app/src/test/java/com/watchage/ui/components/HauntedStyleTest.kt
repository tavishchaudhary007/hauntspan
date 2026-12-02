package com.watchage.ui.components

import com.watchage.ui.theme.Premium
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HauntedStyleTest {
    @Test fun liquidRunsFromBadToGood() {
        assertEquals(Premium.Bad, HauntedStyle.liquidColor(0f))
        assertEquals(Premium.Okay, HauntedStyle.liquidColor(0.5f))
        assertEquals(Premium.Good, HauntedStyle.liquidColor(1f))
        assertEquals(Premium.Good, HauntedStyle.liquidColor(7f))
    }

    @Test fun crackIsTheSameEveryTimeAndDiffersPerBar() {
        assertEquals(HauntedStyle.crackPoints(42), HauntedStyle.crackPoints(42))
        assertNotEquals(HauntedStyle.crackPoints(42), HauntedStyle.crackPoints(43))
        assertTrue(HauntedStyle.crackPoints(42).all { it.first in 0f..1f && it.second in 0f..1f })
    }

    @Test fun bubblesAreStablePerBar() {
        assertEquals(HauntedStyle.bubble(5, 1), HauntedStyle.bubble(5, 1))
        assertTrue(HauntedStyle.bubble(5, 0).first in 0f..1f)
    }
}
