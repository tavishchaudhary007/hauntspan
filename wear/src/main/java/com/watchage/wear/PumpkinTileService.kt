package com.watchage.wear

import android.graphics.Bitmap
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.watchage.wear.shared.WatchSummary
import java.io.ByteArrayOutputStream

/** Tile (spec wear WR-5.1): small pumpkin, age, range and ghost count. Tap opens the watch app. */
class PumpkinTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val snap = SummaryStore.current(this)
        val s = snap.summary
        val open = ModifiersBuilders.Clickable.Builder()
            .setId("open")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(packageName)
                            .setClassName(MainActivity::class.java.name)
                            .build()
                    ).build()
            ).build()

        val column = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open).build())
        if (snap.pumpkin != null) {
            column.addContent(
                LayoutElementBuilders.Image.Builder().setResourceId(RES_PUMPKIN).setWidth(dp(96f)).setHeight(dp(96f)).build()
            )
        }
        fun text(t: String, size: Float, color: Int) = LayoutElementBuilders.Text.Builder()
            .setText(t)
            .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).build())
            .build()
        if (s == null) {
            column.addContent(text("Open Hauntspan on your phone", 12f, DIM))
        } else {
            column.addContent(text("age ${s.age}", 18f, WARM))
            column.addContent(text(if (s.isStale(System.currentTimeMillis())) WatchSummary.STALE_TEXT else s.rangeText(), 12f, DIM))
            column.addContent(text(s.ghostText(), 12f, DIM))
        }

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(version(s))
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(column.build()))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> {
        val snap = SummaryStore.current(this)
        val res = ResourceBuilders.Resources.Builder().setVersion(version(snap.summary))
        snap.pumpkin?.let { full ->
            val small = Bitmap.createScaledBitmap(full, TILE_IMAGE_PX, TILE_IMAGE_PX, true)
            val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            res.addIdToImageMapping(
                RES_PUMPKIN,
                ResourceBuilders.ImageResource.Builder().setInlineResource(
                    ResourceBuilders.InlineImageResource.Builder()
                        .setData(bytes)
                        .setWidthPx(TILE_IMAGE_PX)
                        .setHeightPx(TILE_IMAGE_PX)
                        .setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED)   // compressed PNG
                        .build()
                ).build()
            )
        }
        return Futures.immediateFuture(res.build())
    }

    private fun version(s: WatchSummary?) = (s?.updatedAtMs ?: 0L).toString()

    private companion object {
        const val RES_PUMPKIN = "pumpkin"
        const val TILE_IMAGE_PX = 192
        const val WARM = 0xFFFFC870.toInt()
        const val DIM = 0xFFB9A9C9.toInt()
    }
}
