package com.watchage.wear

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.watchage.wear.shared.WatchSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Receives the summary from the phone, caches it, and refreshes the Tile and the complication. */
class SummaryListenerService : WearableListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDataChanged(events: DataEventBuffer) {
        val maps = events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == WatchSummary.PATH }
            .map { DataMapItem.fromDataItem(it.dataItem).dataMap }
        events.release()
        maps.lastOrNull()?.let { map -> scope.launch { apply(applicationContext, map) } }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SummaryListener"

        /** Also used by the app on start, in case the listener missed an update. */
        suspend fun apply(context: Context, map: DataMap) {
            val summary = WatchSummary.fromMap(map.keySet().associateWith { map.get<Any?>(it) }) ?: return
            val pumpkin = readAsset(context, map.getAsset(WatchSummary.ASSET_PUMPKIN))
            val ambient = readAsset(context, map.getAsset(WatchSummary.ASSET_AMBIENT))
            SummaryStore.save(context, summary, pumpkin, ambient)
            refreshSurfaces(context)
        }

        suspend fun pullLatest(context: Context) {
            runCatching {
                val items = Wearable.getDataClient(context).dataItems.await()
                val map = items.firstOrNull { it.uri.path == WatchSummary.PATH }?.let { DataMapItem.fromDataItem(it).dataMap }
                items.release()
                map?.let { apply(context, it) }
            }.onFailure { Log.w(TAG, "pull failed: ${it.javaClass.simpleName}") }
        }

        fun refreshSurfaces(context: Context) {
            runCatching { TileService.getUpdater(context).requestUpdate(PumpkinTileService::class.java) }
            runCatching {
                ComplicationDataSourceUpdateRequester
                    .create(context, ComponentName(context, PumpkinComplicationService::class.java))
                    .requestUpdateAll()
            }
        }

        private suspend fun readAsset(context: Context, asset: Asset?): ByteArray? = asset?.let {
            runCatching {
                Wearable.getDataClient(context).getFdForAsset(it).await().inputStream.use { s -> s.readBytes() }
            }.getOrNull()
        }
    }
}
