package com.watchage.wear

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.compose.ui.tooling.preview.WearPreviewDevices
import androidx.wear.compose.ui.tooling.preview.WearPreviewFontScales
import com.watchage.wear.shared.WatchRoom
import com.watchage.wear.shared.WatchSummary

// The haunted palette (the same colours the watch list used).
internal val RoomDim = Color(0xFFB9A9C9)
internal val RoomGood = Color(0xFF6FCF97)
internal val RoomOkay = Color(0xFFF2C94C)
internal val RoomBad = Color(0xFFEB5757)
private val CardTop = Color(0xFF22182E)
private val CardBottom = Color(0xFF130E1A)
private val CardEdge = Color(0xFF3A2C4A)
private val Lamp = Color(0xFFFFB04A)

internal fun stateColor(state: Int) = when (state) { 0 -> RoomGood; 2 -> RoomBad; else -> RoomOkay }

/** Side padding that keeps text inside the circle at the list's centre; square screens need less (spec RR-6). */
@Composable
internal fun sidePadding(): Dp {
    val c = LocalConfiguration.current
    return if (c.isScreenRound) (c.screenWidthDp * 0.052f).dp + 4.dp else 8.dp
}

/** The capsule card's look: a stadium shape with a warm-to-dark fill and a thin edge, like the phone's haunted cards. */
private fun Modifier.capsule(onClick: (() -> Unit)? = null): Modifier {
    val shape = RoundedCornerShape(percent = 50)
    val base = fillMaxWidth().heightIn(min = 52.dp)
        .background(Brush.verticalGradient(listOf(CardTop, CardBottom)), shape)
        .border(1.dp, CardEdge, shape)
    return if (onClick != null) base.then(Modifier.clickable(onClick = onClick)) else base
}

/**
 * The house list (spec wear round-rooms RR-1 to RR-3, RR-5): the pumpkin page, the header and the nine rooms in one ScalingLazyColumn,
 * so items narrow and shrink toward the round edge. [pumpkin] is the unchanged pumpkin page.
 *
 * User update 3 Dec: the pumpkin keeps exactly its old size. A list item is scaled and padded for the round edge, so the pumpkin is
 * not one: it is drawn full screen behind the list and moves with a see-through, full-screen first item (which takes the tap). The
 * time and the vignette appear only once the pumpkin has moved off its page, so the pumpkin page looks as it did.
 */
@Composable
fun HouseList(
    summary: WatchSummary?,
    nowMs: Long,
    state: ScalingLazyListState,
    onOpenRoom: (Int) -> Unit,
    onPumpkinTap: () -> Unit = {},
    pumpkin: @Composable () -> Unit
) {
    val pad = sidePadding()
    val viewH = with(androidx.compose.ui.platform.LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    // Where the pumpkin's top is, in px from the screen top (null when it has scrolled away). Measured on the phone 3 Dec: item
    // offsets are from the viewport centre to the item's centre. The pumpkin follows the header below it (its scaled place), so the two
    // never overlap; before the header shows, it follows the see-through first item.
    val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.toPx() }
    // User update 3 Dec: at rest the pumpkin sits exactly where it did before today (full screen, top at 0). It stays there until the
    // header below it comes on screen, then moves up with the header, so the two never overlap and nothing jumps.
    val pumpkinTop by androidx.compose.runtime.remember(state) {
        androidx.compose.runtime.derivedStateOf {
            val items = state.layoutInfo.visibleItemsInfo
            val vh = state.layoutInfo.viewportSize.height.toFloat()
            val header = items.firstOrNull { it.index == 1 }
            when {
                header != null -> minOf(0f, vh / 2f + header.offset - header.size / 2f - gapPx - vh).takeIf { it > -vh }
                items.any { it.index == 0 } -> 0f
                else -> null
            }
        }
    }
    val onPage = pumpkinTop?.let { kotlin.math.abs(it) < viewH * 0.15f } ?: false
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        pumpkinTop?.let { top -> Box(Modifier.fillMaxSize().graphicsLayer { translationY = top }) { pumpkin() } }
        Scaffold(
            timeText = { if (!onPage) TimeText() },
            vignette = { if (!onPage) Vignette(vignettePosition = VignettePosition.TopAndBottom) },
            positionIndicator = { PositionIndicator(scalingLazyListState = state) }
        ) {
            ScalingLazyColumn(
                state = state,
                autoCentering = AutoCenteringParams(itemIndex = 0),
                // Even top and bottom padding: the list then rests with the pumpkin item exactly on the screen (no shift, header hidden below).
                contentPadding = PaddingValues(start = pad, end = pad, top = 32.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "pumpkin") {
                    // Taller than the screen: list items shrink near the edges, and this one must still cover the whole screen at rest so
                    // the header stays hidden below the pumpkin, as before. No ripple: the pumpkin page had none to show over it.
                    Box(Modifier.fillParentMaxWidth().height((LocalConfiguration.current.screenHeightDp * 1.6f).dp)
                        .clickable(interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null, onClick = onPumpkinTap)
                        .semantics { contentDescription = summary?.let { "Equivalent age ${it.age}. Open on phone" } ?: "Hauntspan. Open on phone" })
                }
                houseRooms(summary, nowMs, onOpenRoom)
            }
        }
    }
}

internal fun ScalingLazyListScope.houseRooms(summary: WatchSummary?, nowMs: Long, onOpenRoom: (Int) -> Unit) {
    val rooms = summary?.rooms.orEmpty()
    item(key = "header") {
        ListHeader(Modifier.semantics { heading() }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Haunted House", style = MaterialTheme.typography.title3, color = Color.White, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                RoomText.header(summary?.age)?.let {
                    Text(it, style = MaterialTheme.typography.caption2, color = RoomDim, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    when {
        summary == null -> item(key = "empty") { NoteCard("Open Hauntspan on your phone", null) }
        summary.isStale(nowMs) -> item(key = "stale") { NoteCard(WatchSummary.STALE_TEXT, "last known age ${summary.age}") }
    }
    if (summary != null && rooms.isEmpty()) item(key = "no-rooms") { NoteCard("The rooms will appear after the next sync with your phone", null) }
    rooms.forEachIndexed { i, r -> item(key = "room-$i") { RoomCard(r) { onOpenRoom(i) } } }
}

/** A clear note in the list's capsule style: never a blank card (RR-5). */
@Composable
internal fun NoteCard(line: String, second: String?) {
    Column(Modifier.capsule().padding(horizontal = 18.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(line, style = MaterialTheme.typography.caption1, color = RoomDim, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (second != null) Text(second, style = MaterialTheme.typography.caption2, color = RoomDim, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One room (RR-3): all five fields, three lines, each with maxLines and an ellipsis. */
@Composable
internal fun RoomCard(r: WatchRoom, onClick: () -> Unit) {
    val color = stateColor(r.state)
    Column(
        Modifier.capsule(onClick).semantics(mergeDescendants = true) { contentDescription = RoomText.describe(r) }
            .padding(start = 22.dp, end = 22.dp, top = 9.dp, bottom = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(color, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(r.room.uppercase(), style = MaterialTheme.typography.caption3, color = RoomDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Text(RoomText.state(r.state), style = MaterialTheme.typography.caption3, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(r.name, style = MaterialTheme.typography.button, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(r.value, style = MaterialTheme.typography.caption1, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            if (r.change.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                // User update 3 Dec: the years sit at the right end of the card.
                Text(r.change, style = MaterialTheme.typography.caption1.copy(fontWeight = FontWeight.Bold), color = color, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
        }
    }
}

/**
 * A room in full (RR-4): every field wrapped, no ellipsis anywhere, then the house summary (summary-level, labelled so), and "Open on
 * phone". The list underneath keeps its own state, so swiping back returns to the same place.
 */
@Composable
fun RoomDetail(r: WatchRoom, summary: WatchSummary, nowMs: Long, onOpenPhone: () -> Unit) {
    val state = rememberScalingLazyListState()
    val color = stateColor(r.state)
    val pad = sidePadding()
    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = state) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.background(Color.Black),
            state = state,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            contentPadding = PaddingValues(start = pad, end = pad, top = 24.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item { ListHeader(Modifier.semantics { heading() }) { Text(r.room, style = MaterialTheme.typography.title3, color = Color.White, textAlign = TextAlign.Center) } }
            item { Field("Habit", r.name, Color.White) }
            item { Field("Value", r.value, Color.White) }
            item { Field("Years", r.change.ifBlank { "No change" }, color) }
            item { Field("State", RoomText.state(r.state), color) }
            if (summary.isStale(nowMs)) item { Field(null, WatchSummary.STALE_TEXT, RoomDim) }
            item { ListHeader { Text("House summary", style = MaterialTheme.typography.caption1, color = RoomDim, textAlign = TextAlign.Center) } }
            item { Field("Equivalent age", "${summary.age}", Color.White) }
            item { Field("Range", summary.rangeText(), Color.White) }
            item { Field("Ghosts", summary.ghostText(), Color.White) }
            item { Field(null, RoomText.updated(summary.updatedAtMs), RoomDim) }
            item {
                Chip(
                    onClick = onOpenPhone,
                    label = { Text("Open on phone", color = Color(0xFF1A1020), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                    colors = ChipDefaults.primaryChipColors(backgroundColor = Lamp),
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                )
            }
        }
    }
}

/** A label above its value, centred and wrapped in full (no maxLines, no ellipsis). */
@Composable
private fun Field(label: String?, value: String, color: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (label != null) Text(label.uppercase(), style = MaterialTheme.typography.caption3, color = RoomDim, textAlign = TextAlign.Center)
        Text(value, style = MaterialTheme.typography.body2, color = color, textAlign = TextAlign.Center, softWrap = true)
    }
}

// ---------------------------------------------------------------- previews (RR-7)

private val previewRooms = listOf(
    WatchRoom("Bed Chamber", "Sleep", "6.1 h", "+1.2 yrs", 2),
    WatchRoom("Clock Tower", "Sleep consistency", "41 min", "+0.4 yrs", 1),
    WatchRoom("Grounds", "Steps", "9,840 /day", "-0.6 yrs", 0),
    WatchRoom("Fire Spire", "Zone 4\u20135 minutes and a much longer name to wrap", "12 min/wk", "+0.9 yrs", 2)
)
private val previewSummary = WatchSummary(38, 35, 41, 1.02, 2, false, false, 1_764_780_000_000L, previewRooms)

@WearPreviewDevices
@WearPreviewFontScales
@Composable
private fun PreviewHouseList() = MaterialTheme {
    val s = rememberScalingLazyListState(initialCenterItemIndex = 2)
    HouseList(previewSummary, previewSummary.updatedAtMs, s, onOpenRoom = {}) { }
}

@WearPreviewDevices
@WearPreviewFontScales
@Composable
private fun PreviewRoomDetail() = MaterialTheme { RoomDetail(previewRooms[3], previewSummary, previewSummary.updatedAtMs, onOpenPhone = {}) }

@Preview(name = "Empty and stale", device = "id:wearos_small_round", showSystemUi = true)
@Composable
private fun PreviewStates() = MaterialTheme {
    val s = rememberScalingLazyListState(initialCenterItemIndex = 1)
    HouseList(previewSummary.copy(updatedAtMs = 0L), System.currentTimeMillis(), s, onOpenRoom = {}) { }
}
