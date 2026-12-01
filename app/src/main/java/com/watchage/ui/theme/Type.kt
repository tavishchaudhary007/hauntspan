package com.watchage.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.watchage.R

/**
 * Spooky typography (spec spooky-typography). Both fonts are bundled in res/font; nothing is
 * downloaded.
 *
 * - [MonsterDisplay] (Metal Mania, SIL OFL 1.1): screen titles only, 28 sp or more, never below 22 sp,
 *   title case as written, never capitalised by code.
 * - [LabNotes] (Special Elite, Apache 2.0): section headers, card titles, chart labels, the Ghost
 *   Doctor's name and bubbles, short captions.
 * - Everything else (body, numbers, buttons, settings, long text) stays on the default font.
 */
val MonsterDisplay = FontFamily(Font(R.font.metalmania_regular, FontWeight.Normal))
val LabNotes = FontFamily(Font(R.font.specialelite_regular, FontWeight.Normal))

/** Smallest size a MonsterDisplay title may have. */
const val MONSTER_DISPLAY_MIN_SP = 22

private val base = Typography()

/**
 * The Material typography with the two roles mapped in. Display and large headline roles use
 * MonsterDisplay; the small headline and title roles use LabNotes; body, label and the rest keep the
 * default font. Line heights leave room for the tall Metal Mania descenders.
 */
val WatchAgeTypography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = MonsterDisplay, fontWeight = FontWeight.Normal, letterSpacing = 0.5.sp, lineHeight = 72.sp),
    displayMedium = base.displayMedium.copy(fontFamily = MonsterDisplay, fontWeight = FontWeight.Normal, letterSpacing = 0.5.sp, lineHeight = 58.sp),
    headlineLarge = base.headlineLarge.copy(fontFamily = MonsterDisplay, fontWeight = FontWeight.Normal, letterSpacing = 0.5.sp, lineHeight = 44.sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = MonsterDisplay, fontWeight = FontWeight.Normal, letterSpacing = 0.5.sp, lineHeight = 38.sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = LabNotes, fontWeight = FontWeight.Normal, letterSpacing = 0.sp, lineHeight = 34.sp),
    titleLarge = base.titleLarge.copy(fontFamily = LabNotes, fontWeight = FontWeight.Normal, letterSpacing = 0.sp, lineHeight = 30.sp),
    titleMedium = base.titleMedium.copy(fontFamily = LabNotes, fontWeight = FontWeight.Normal, letterSpacing = 0.sp, lineHeight = 24.sp)
)
