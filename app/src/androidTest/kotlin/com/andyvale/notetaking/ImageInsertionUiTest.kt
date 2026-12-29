package com.andyvale.notetaking

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.NativeGraphicKind
import com.andyvale.notetaking.engine.ink.InkEditorView
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt in on a tablet with a Test folder. Never open an existing user note by title. */
@HiltAndroidTest
class ImageInsertionUiTest {
    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    @Inject lateinit var repository: DocumentRepository
    @Inject lateinit var xopp: XoppTransfer
    @Inject lateinit var pdf: PdfTransfer
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext
    private val title = "Image frames"

    private fun View.findInk(): InkEditorView? = when (this) {
        is InkEditorView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findInk() }
        else -> null
    }

    private fun click(tag: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tag).performClick()
    }

    private fun drawFrame() {
        compose.runOnIdle {
            val ink = checkNotNull(compose.activity.window.decorView.findInk())
            val start = SystemClock.uptimeMillis()
            val size = minOf(ink.width, ink.height)
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1,
                    arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }),
                    arrayOf(MotionEvent.PointerCoords().apply {
                        x = ink.width / 2f + size * (if (action == MotionEvent.ACTION_DOWN) -.21f else .21f)
                        y = ink.height / 2f + size * (if (action == MotionEvent.ACTION_DOWN) -.16f else .16f)
                        pressure = .5f
                    }), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
                try { check(ink.dispatchTouchEvent(event)) } finally { event.recycle() }
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("image_gallery").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun choose(result: Instrumentation.ActivityResult) {
        val filter = IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("*/*")
        }
        val monitor = runner.addMonitor(filter, result, true)
        try {
            click("image_files")
            compose.waitUntil(5000) { monitor.hits > 0 }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("image_cancel").fetchSemanticsNodes().isEmpty() }
        } finally { runner.removeMonitor(monitor) }
    }

    @Test fun insertAndReopen(): Unit = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("imageFrames")
        assumeTrue(phase == "create" || phase == "reopen")
        hilt.inject()
        repository.refresh()
        val state = repository.libraryState.value
        val folder = state.folders.single { it.name == "Test" && it.parentId == null }
        val marker = File(context.cacheDir, "image-insertion-fixture")
        if (phase == "create" && !marker.exists()) {
            check(state.documents.none { it.summary.title == title })
            val created = repository.createBlankDocument(title, folder.id) as CreateDocumentOutcome.Created
            marker.writeText(created.documentId)
        }
        val id = marker.readText()
        val entry = repository.libraryState.value.documents.single { it.summary.title == title && it.folderId == folder.id }
        check(id == entry.summary.id)
        val session = (repository.openDocument(id) as OpenDocumentOutcome.Opened).session
        fun pictures() = session.state.value.document.pages.single().layers.single().elements
        if (phase == "create" && pictures().isEmpty()) {
            val grid = compose.onNodeWithTag("library_grid")
            fun open(label: String) {
                val matcher = hasContentDescription(label)
                grid.performScrollToNode(matcher)
                compose.onNode(matcher).performClick()
                compose.waitForIdle()
            }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            open("Open folder Test with contents")
            open("Open note $title")
            click("image_tool")
            compose.waitUntil(10000) { compose.runOnIdle { compose.activity.window.decorView.findInk()?.editingPageId != null } }
            drawFrame()
            choose(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
            check(pictures().isEmpty() && !session.state.value.canUndo)
            drawFrame()
            val resolver = context.contentResolver
            val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "Image frame test.png")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
            try {
                val bitmap = Bitmap.createBitmap(480, 720, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.rgb(27, 46, 83))
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.color = Color.rgb(255, 195, 86)
                canvas.drawCircle(240f, 260f, 142f, paint)
                paint.color = Color.rgb(100, 206, 185)
                canvas.drawRect(0f, 480f, 480f, 720f, paint)
                checkNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                choose(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri)))
                compose.waitUntil(10000) { pictures().size == 1 && session.state.value.saveStatus == SaveStatus.SAVED }
                click("undo")
                compose.waitUntil(5000) { pictures().isEmpty() }
                click("redo")
                compose.waitUntil(5000) { pictures().size == 1 }
            } finally { resolver.delete(uri, null, null) }
        }
        val note = checkNotNull(repository.durableSnapshot(id))
        val image = note.pages.single().layers.single().elements.single() as DocumentElement.NativeGraphic
        check(image.kind == NativeGraphicKind.STILL_IMAGE && image.widthPoints > image.heightPoints)
        check(File(context.filesDir, "note-library-v1/$id/images").listFiles()?.single()?.name == image.asset.sha256)
        val failure = runCatching { xopp.prepare(id) {}.close() }.exceptionOrNull()
        check(failure?.message?.contains("device images") == true)
        val export = pdf.exportPdf(id, "content://invalid.example/unused", PdfExportMode.VIEWING_PRINTING) {}
        check(export is PdfExportOutcome.Failed && export.message.contains("device images"))
    }
}
