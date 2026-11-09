package com.andyvale.notetaking.data.library

import android.content.Context
import android.util.AtomicFile
import com.andyvale.notetaking.core.contracts.*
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

internal class FilePageVisualizationPreferences(
    sourceFile: File,
    private val scope: CoroutineScope,
) : PageVisualizationPreferences {
    @Inject constructor(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope) :
        this(File(context.filesDir, "page-visualization-v1.txt"), scope)

    private val file = AtomicFile(sourceFile)
    private val writes = Mutex()
    private val mutable = MutableStateFlow(PageVisualizationState(isLoading = true))
    override val state = mutable.asStateFlow()

    init {
        scope.launch {
            writes.withLock {
                try {
                    val mode = if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
                        val record = file.openRead().use { it.readNBytes(129) }.decodeToString()
                        when (record) {
                            "1\nsingle\n" -> PageVisualizationMode.SINGLE_PAGE
                            "1\nscroll\n" -> PageVisualizationMode.SCROLL_PAGES
                            else -> throw IOException("Invalid visualization preference")
                        }
                    } else PageVisualizationMode.SINGLE_PAGE
                    mutable.value = PageVisualizationState(mode)
                } catch (_: IOException) {
                    mutable.value = PageVisualizationState(saveFailed = true)
                }
            }
        }
    }

    override fun select(mode: PageVisualizationMode) {
        if (state.value.isLoading) return
        mutable.update { it.copy(mode = mode) }
        persist()
    }

    override fun retrySave() = persist()

    private fun persist() {
        scope.launch {
            writes.withLock {
                val mode = state.value.mode
                try {
                    val output = file.startWrite()
                    try {
                        output.write((if (mode == PageVisualizationMode.SINGLE_PAGE) "1\nsingle\n" else "1\nscroll\n").encodeToByteArray())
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
}
