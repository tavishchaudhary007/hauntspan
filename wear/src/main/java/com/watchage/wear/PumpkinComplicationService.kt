package com.watchage.wear

import android.graphics.Bitmap
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PhotoImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/**
 * Complication data source (spec wear WR-5.2), so any watch face can show the age:
 *  - SHORT_TEXT: the age ("43")
 *  - SMALL_IMAGE: the glowing age alone on black (our face uses it for always-on)
 *  - PHOTO_IMAGE: the full pumpkin with the age (our face's background)
 */
class PumpkinComplicationService : SuspendingComplicationDataSourceService() {

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? =
        build(request.complicationType, SummaryStore.current(this))

    override fun getPreviewData(type: ComplicationType): ComplicationData? = when (type) {
        ComplicationType.SHORT_TEXT -> shortText("43")
        else -> null
    }

    private fun build(type: ComplicationType, snap: SummaryStore.Snapshot): ComplicationData {
        val s = snap.summary ?: return NoDataComplicationData()
        val describe = PlainComplicationText.Builder("Equivalent age ${s.age}").build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> shortText(s.age.toString())
            ComplicationType.SMALL_IMAGE -> snap.ambient?.let {
                SmallImageComplicationData.Builder(SmallImage.Builder(icon(it), SmallImageType.PHOTO).build(), describe).build()
            } ?: NoDataComplicationData()
            ComplicationType.PHOTO_IMAGE -> snap.pumpkin?.let {
                PhotoImageComplicationData.Builder(icon(it), describe).build()
            } ?: NoDataComplicationData()
            else -> NoDataComplicationData()
        }
    }

    private fun shortText(age: String) = ShortTextComplicationData.Builder(
        PlainComplicationText.Builder(age).build(),
        PlainComplicationText.Builder("Equivalent age $age").build()
    ).setTitle(PlainComplicationText.Builder("age").build()).build()

    private fun icon(b: Bitmap): Icon = Icon.createWithBitmap(b)
}
