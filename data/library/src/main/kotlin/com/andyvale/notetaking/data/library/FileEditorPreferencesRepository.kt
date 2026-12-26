package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import com.andyvale.notetaking.core.contracts.WritingOptions
import android.content.Context
import android.util.AtomicFile
import com.andyvale.notetaking.core.contracts.EditorPreferencesRepository
import com.andyvale.notetaking.core.contracts.PenColorPreferences
import com.andyvale.notetaking.core.contracts.PenColorState
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal class FileEditorPreferencesRepository(
    sourceFile: File,
    private val scope: CoroutineScope,
) : EditorPreferencesRepository {
    @Inject constructor(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope) :
        this(File(context.filesDir, "editor-colors-v1.json"), scope)

    private val file = AtomicFile(sourceFile)
    private val writes = Mutex()
    private val mutable = MutableStateFlow(PenColorState(isLoading = true))
    override val penColors = mutable.asStateFlow()
    private val sizes = FileToolSizePreferences(File(sourceFile.parentFile, "editor-tool-sizes-v1"), scope)
    override fun toolSizes(documentId: String) = sizes.state(documentId)
    override fun selectPenSize(documentId: String, value: Int) = sizes.selectPenSize(documentId, value)
    override fun selectEraserSize(documentId: String, value: Int, regular: Boolean) =
        sizes.selectEraserSize(documentId, value, regular)
    override fun retryToolSizes(documentId: String) = sizes.retry(documentId)

    init {
        // The injected application scope uses Dispatchers.IO; no storage access runs in Compose.
        scope.launch {
            var needsUpgrade = false
            writes.withLock {
                try {
                    val record = if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
                        val bytes = file.openRead().use { input -> input.readNBytes(MAX_BYTES + 1) }
                        if (bytes.size > MAX_BYTES) throw IOException("Preferences too large")
                        Json.decodeFromString<Record>(bytes.decodeToString())
                    } else null
                    val colors = record?.colors() ?: PenColorPreferences()
                    needsUpgrade = record == null || record.version == 1
                    val initialized = if (needsUpgrade && colors.favorites.isEmpty()) colors.copy(
                        favorites = PenColorPreferences.INITIAL_FAVORITES,
                        recent = colors.recent.filterNot { it in PenColorPreferences.INITIAL_FAVORITES },
                    ) else colors
                    mutable.value = PenColorState(initialized, writing = record?.writing() ?: WritingOptions(), penMode = record?.penMode ?: com.andyvale.notetaking.core.document.PenMode.REGULAR, lineStyle = record?.lineStyle ?: com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS)
                } catch (_: IOException) {
                    mutable.value = PenColorState(saveFailed = true)
                } catch (_: SerializationException) {
                    mutable.value = PenColorState(saveFailed = true)
                } catch (_: IllegalArgumentException) {
                    mutable.value = PenColorState(saveFailed = true)
                }
            }
            // Persist the one-time decision even without a color click, including an empty
            // legacy profile. Subsequent unpin-all must never trigger seeding again.
            if (needsUpgrade) persist()
        }
    }

    override fun selectWritingOptions(options: WritingOptions) {
        if (mutable.value.isLoading) return
        mutable.update { it.copy(writing = options) }
        persist()
    }

    override fun selectPenMode(mode: com.andyvale.notetaking.core.document.PenMode) {
        if(mutable.value.isLoading)return
        mutable.update { it.copy(penMode=mode) };persist()
    }
    override fun selectLineStyle(style: com.andyvale.notetaking.core.document.LineStyle) {
        if(mutable.value.isLoading)return
        mutable.update { it.copy(lineStyle=style) };persist()
    }
    override fun selectPenColor(argb: Int, target: DrawingColorTarget) {
        if (mutable.value.isLoading) return
        mutable.update { it.selectColor(target, argb) }
        persist()
    }
    override fun toggleFavoriteColor(argb: Int) = change { it.toggleFavorite(argb) }
    override fun retrySave() = persist()

    private fun change(update: (PenColorPreferences) -> PenColorPreferences) {
        if (mutable.value.isLoading) return
        mutable.update { it.copy(colors = update(it.colors)) }
        persist()
    }

    private fun persist() {
        scope.launch {
            writes.withLock {
                val state = mutable.value
                val colors = state.colors
                try {
                    val bytes = Json.encodeToString(Record(version = 6, penMode=state.penMode, lineStyle = state.lineStyle, selected = colors.selectedArgb,
                        fixedWidth = state.writing.fixedWidth, highlighterSize = state.writing.highlighterSize,
                        highlighterArgb = state.writing.highlighterArgb,
                        highlighterFixed = state.writing.highlighterFixed, highlighterMode = state.writing.highlighterMode,
                        favorites = colors.favorites, recent = colors.recent)).encodeToByteArray()
                    if (bytes.size > MAX_BYTES) throw IOException("Preferences too large")
                    val output = file.startWrite()
                    try {
                        output.write(bytes)
                        file.finishWrite(output)
                    } catch (error: IOException) {
                        file.failWrite(output)
                        throw error
                    }
                    mutable.update { it.copy(saveFailed = false) }
                } catch (_: IOException) {
                    mutable.update { it.copy(saveFailed = true) }
                }
            }
        }
    }

    @Serializable private data class Record(val version: Int = 1, val selected: Int,
        val favorites: List<Int>, val recent: List<Int>,
        val fixedWidth: Boolean = false,
        val highlighterSize: Int = WritingOptions().highlighterSize,
        val highlighterFixed: Boolean = true,
        val highlighterMode: com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
        val highlighterArgb: Int = WritingOptions().highlighterArgb,
        val penMode: com.andyvale.notetaking.core.document.PenMode = com.andyvale.notetaking.core.document.PenMode.REGULAR,
        val lineStyle: com.andyvale.notetaking.core.document.LineStyle = com.andyvale.notetaking.core.document.LineStyle.CONTINUOUS) {
        fun writing() = WritingOptions(fixedWidth, highlighterSize, highlighterFixed, highlighterMode, highlighterArgb)
        fun colors(): PenColorPreferences {
            require(version in 1..6 && recent.size <= 8)
            val all = favorites + recent + selected
            require(all.all { it ushr 24 == 255 })
            require(favorites.distinct() == favorites && recent.distinct() == recent)
            require(favorites.none { it in recent })
            // Older profiles contained eight recents. Preserve all pinned choices on upgrade.
            return PenColorPreferences(selected, favorites, recent.take(PenColorPreferences.MAX_RECENT_COLORS))
        }
    }

    private companion object { const val MAX_BYTES = 64 * 1024 }
}
