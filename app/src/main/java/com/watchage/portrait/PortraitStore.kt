package com.watchage.portrait

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

enum class PortraitStyle { ROT, CRITTERS }

/** What the screens need to know about the saved portrait. [version] changes on every save. */
data class PortraitState(
    val hasOriginal: Boolean = false,
    val stagesReady: Boolean = false,
    /** The user's pick, or null to use the default. */
    val chosenStyle: PortraitStyle? = null,
    val noSpiders: Boolean = false,
    val lastShownStage: Int = -1,
    val version: Int = 0,
    /** v6: a person mask exists (PR-13). */
    val hasMask: Boolean = false,
    /** v6: segmentation ran and found no person; show as v5, don't retry (PR-13.5). */
    val noPerson: Boolean = false
) {
    /** Default: Rot when all 5 stages exist, else Critters (PR-1.2). */
    val style: PortraitStyle
        get() = when {
            !stagesReady -> PortraitStyle.CRITTERS
            else -> chosenStyle ?: PortraitStyle.ROT
        }
}

/**
 * The portrait's files and settings (spec portrait PR-10). Images live in
 * `noBackupFilesDir/portrait/`, which Android never puts in backups or device transfer. Settings
 * are in a private prefs file. Nothing here touches the network.
 */
class PortraitStore private constructor(context: Context) {

    private val app = context.applicationContext
    private val dir = File(app.noBackupFilesDir, DIR)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read(0))
    val state: StateFlow<PortraitState> = _state

    fun originalFile() = File(dir, "original.jpg")
    fun stageFile(stage: Int) = File(dir, "stage_$stage.jpg")

    fun maskFile() = File(dir, "mask.png")

    fun loadOriginal(): Bitmap? = decode(originalFile())
    fun loadStage(stage: Int): Bitmap? = decode(stageFile(stage))
    fun loadMask(): Bitmap? = decode(maskFile())

    /** Saves the original, the 5 stages and the person mask (null: none found), replacing any earlier portrait. */
    fun save(original: Bitmap, stages: List<Bitmap>, mask: Bitmap? = null) {
        dir.mkdirs()
        write(original, originalFile())
        stages.forEachIndexed { i, b -> write(b, stageFile(i)) }
        maskFile().delete()
        prefs.edit().remove(KEY_LAST).remove(KEY_NO_PERSON).apply()
        writeMask(mask)
    }

    /** Saves the mask made later for a pre-v6 portrait (PR-13.3); null marks "no person". */
    fun saveMask(mask: Bitmap?) = writeMask(mask)

    private fun writeMask(mask: Bitmap?) {
        if (mask != null) {
            dir.mkdirs()
            val tmp = File(dir, "mask.png.tmp")
            tmp.outputStream().use { mask.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!tmp.renameTo(maskFile())) { maskFile().delete(); tmp.renameTo(maskFile()) }
        } else {
            prefs.edit().putBoolean(KEY_NO_PERSON, true).apply()
        }
        refresh()
    }

    fun setStyle(style: PortraitStyle) {
        prefs.edit().putString(KEY_STYLE, style.name).apply()
        refresh()
    }

    fun setNoSpiders(on: Boolean) {
        prefs.edit().putBoolean(KEY_NO_SPIDERS, on).apply()
        refresh()
    }

    fun setLastShownStage(stage: Int) {
        if (prefs.getInt(KEY_LAST, -1) == stage) return
        prefs.edit().putInt(KEY_LAST, stage).apply()
        _state.value = _state.value.copy(lastShownStage = stage)
    }

    /** "Delete my portrait": wipes the images and the portrait settings (PR-10.2). */
    fun deleteAll() {
        dir.deleteRecursively()
        prefs.edit().clear().apply()
        refresh()
    }

    private fun refresh() {
        _state.value = read(_state.value.version + 1)
    }

    private fun read(version: Int): PortraitState {
        val stagesReady = (0 until PortraitStage.COUNT).all { stageFile(it).isFile }
        return PortraitState(
            hasOriginal = originalFile().isFile,
            stagesReady = stagesReady,
            chosenStyle = prefs.getString(KEY_STYLE, null)?.let { runCatching { PortraitStyle.valueOf(it) }.getOrNull() },
            noSpiders = prefs.getBoolean(KEY_NO_SPIDERS, false),
            lastShownStage = prefs.getInt(KEY_LAST, -1),
            version = version,
            hasMask = maskFile().isFile,
            noPerson = prefs.getBoolean(KEY_NO_PERSON, false)
        )
    }

    private fun write(bitmap: Bitmap, file: File) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun decode(file: File): Bitmap? =
        if (file.isFile) runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null

    companion object {
        private const val DIR = "portrait"
        private const val PREFS = "portrait_prefs"
        private const val KEY_STYLE = "style"
        private const val KEY_NO_SPIDERS = "no_spiders"
        private const val KEY_LAST = "last_shown_stage"
        private const val KEY_NO_PERSON = "no_person"
        private const val JPEG_QUALITY = 88

        @Volatile private var instance: PortraitStore? = null

        fun get(context: Context): PortraitStore =
            instance ?: synchronized(this) { instance ?: PortraitStore(context).also { instance = it } }
    }
}
