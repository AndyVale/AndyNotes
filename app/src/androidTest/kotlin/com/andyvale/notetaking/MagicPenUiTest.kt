package com.andyvale.notetaking

import android.content.ContentValues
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
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkEditorView
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.math.*

@HiltAndroidTest
class MagicPenUiTest {
    @get:Rule(order=0) val hilt=HiltAndroidRule(this)
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var repository:DocumentRepository
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    @Before fun inject() { check(instrumentation.targetContext.packageName.endsWith(".xoppproof") || instrumentation.targetContext.packageName.endsWith(".xoppexportproof"));hilt.inject() }
    @Test fun fixedWidthAndHighlighterCommitIndependentMarks():Unit=runBlocking {
        val title="Synthetic tools ${System.nanoTime()}"
        val id=(repository.createBlankDocument(title) as CreateDocumentOutcome.Created).documentId
        val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
        compose.waitUntil(15000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Open note $title").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty() }
        fun line(y:Float)=compose.runOnIdle {
            val ink=checkNotNull(findInk(compose.activity.window.decorView))
            draw(ink,List(31) { i -> ink.width*.4f+i*ink.width*.2f/30 to ink.height*y })
        }
        compose.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        compose.onNodeWithText("Regular").performScrollTo().performClick()
        compose.onNodeWithText("Fixed width").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Continuous line").performScrollTo().performClick()
        compose.onNodeWithTag("pen_tool").performClick()
        line(.4f)
        compose.waitUntil(15000) { session.state.value.document.pages.single().layers.single().elements.size==1 }
        compose.onNodeWithTag("highlighter_tool").performTouchInput { longClick() }
        compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        compose.onNodeWithText("Regular").performScrollTo().performClick()
        compose.onNodeWithText("Fixed width").performScrollTo().performClick()
        compose.onNodeWithTag("highlight_57ED89").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("highlighter_tool").performClick()
        line(.5f)
        compose.onNodeWithTag("pinned_color_1565C0").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("highlighter_tool").assertIsSelected()
        line(.6f)
        compose.waitUntil(15000) { session.state.value.document.pages.single().layers.single().elements.size==3 }
        val saved=checkNotNull(repository.durableSnapshot(id)).pages.single().layers.single().elements
        val marks=saved.map { it as DocumentElement.NativeStroke }
        assertFalse(marks.first().highlighter)
        assertTrue(marks.drop(1).all { it.highlighter && it.baseWidth>marks.first().baseWidth })
        assertEquals(listOf(0x7F57ED89L, 0x7F1565C0L),marks.drop(1).map { it.colorArgb })
        fun configureHighlight(mode: String) {
            compose.onNodeWithTag("highlighter_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Dashed line").assertDoesNotExist()
            compose.onNodeWithText(mode).performScrollTo().performClick()
            compose.onNodeWithText("Pressure").performScrollTo().performClick()
            compose.onNodeWithTag("highlighter_tool").performClick()
        }
        configureHighlight("Regular")
        line(.7f)
        compose.waitUntil(15000) { session.state.value.document.pages.single().layers.single().elements.size == 4 }
        configureHighlight("Magic")
        line(.3f)
        compose.waitUntil(15000) {
            val elements = session.state.value.document.pages.single().layers.single().elements
            elements.size == 5 && (elements.last() as? DocumentElement.NativeStroke)?.recognition != null
        }
        val highlights = checkNotNull(repository.durableSnapshot(id)).pages.single().layers.single().elements
            .takeLast(2).map { it as DocumentElement.NativeStroke }
        assertTrue(highlights.all { it.highlighter && it.colorArgb == 0x7F1565C0L && it.pattern.style == LineStyle.CONTINUOUS })
        assertTrue(highlights.first().segmentWidths.distinct().size > 1)
        assertEquals(ShapeKind.LINE, highlights.last().recognition?.geometry?.kind)
        assertTrue(marks.all { it.segmentWidths.isEmpty() && it.sourceInk!!.samples.map { s -> s.pressure }.distinct().size>1 })
    }

    @Test fun menuAndStylusCaptureRecognizeContinuousAndDottedShapes():Unit=runBlocking {
        val title="Synthetic Magic UI proof ${System.nanoTime()}"
        val id=(repository.createBlankDocument(title) as CreateDocumentOutcome.Created).documentId
        val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
        compose.waitUntil(15000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Open note $title").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        compose.onNodeWithText("Magic").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Continuous line").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("pen_tool").performClick()
        compose.runOnIdle {
            val ink=checkNotNull(findInk(compose.activity.window.decorView))
            draw(ink,List(31) { i -> ink.width*.4f+i*ink.width*.2f/30 to ink.height*.4f })
        }
        compose.waitUntil(15000) { (session.state.value.document.pages.single().layers.single().elements.singleOrNull() as? DocumentElement.NativeStroke)?.recognition?.geometry?.kind==ShapeKind.LINE }
        compose.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        compose.onNodeWithText("Magic").performScrollTo().assertIsSelected()
        compose.onNodeWithContentDescription("Dotted line").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("pen_tool").performClick()
        compose.runOnIdle {
            val ink=checkNotNull(findInk(compose.activity.window.decorView))
            draw(ink,List(97) { i -> val a=2*PI*i/96;(ink.width*.5+80*cos(a)).toFloat() to (ink.height*.6+80*sin(a)).toFloat() })
        }
        compose.waitUntil(15000) { session.state.value.document.pages.single().layers.single().elements.let {
            it.size==2 && (it.last() as? DocumentElement.NativeStroke)?.recognition?.geometry?.kind==ShapeKind.CIRCLE
        } }
        val durable=checkNotNull(repository.durableSnapshot(id))
        val shapes=durable.pages.single().layers.single().elements.map { it as DocumentElement.NativeStroke }
        assertEquals(listOf(LineStyle.CONTINUOUS,LineStyle.DOTTED),shapes.map { it.pattern.style })
        assertEquals(listOf(31,97),shapes.map { it.recognition!!.original.samples.size })
        compose.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        compose.onNodeWithText("Magic").performScrollTo().assertIsSelected()
        compose.onNodeWithContentDescription("Dotted line").performScrollTo().assertIsSelected()
        compose.waitForIdle()
        val screenshot=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val resolver=instrumentation.targetContext.contentResolver
            val values=ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME,"magic-menu.png");put(MediaStore.MediaColumns.MIME_TYPE,"image/png");put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/NoteTaking Magic proof") }
            val uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
            resolver.openOutputStream(uri)!!.use { assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) }
        } finally { screenshot.recycle() }
    }
    @Test fun legacySignedOrientationInkOpensAndReopensWithoutRewritingSamples():Unit=runBlocking {
        val title="Synthetic legacy orientation regression ${System.nanoTime()}"
        val id=(repository.createBlankDocument(title) as CreateDocumentOutcome.Created).documentId
        val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
        val page=session.state.value.document.pages.single()
        val original=DocumentElement.InkStroke("signed-angle",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,1f,.01f),
            List(30) { i -> StrokeSample(100f+i*4,150f+i%2,i*10L,.6f,.3f,-(PI/2).toFloat()) },0)
        assertTrue(session.submit(DocumentCommand.AddStroke("legacy-negative",page.id,page.layers.single().id,original)) is CommandSubmission.Accepted)
        assertEquals(original,repository.durableSnapshot(id)!!.pages.single().layers.single().elements.single())
        repeat(2) { visit ->
            compose.waitUntil(15000) { compose.onAllNodesWithContentDescription("Open note $title").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Open note $title").performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            compose.runOnIdle { assertNotNull(findInk(compose.activity.window.decorView)) }
            assertEquals(original,session.state.value.document.pages.single().layers.single().elements.single())
            if(visit==0)compose.onNodeWithText("Back").performClick()
        }
    }
    @Test fun sparseBackwardFlickAndCurvedArrowRecognizeThroughRealStylusInputAndReopen():Unit=runBlocking {
        val title="Synthetic natural Magic regression ${System.nanoTime()}"
        val id=(repository.createBlankDocument(title) as CreateDocumentOutcome.Created).documentId
        val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
        compose.waitUntil(15000) { compose.onAllNodesWithContentDescription("Open note $title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Open note $title").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("pen_tool").performTouchInput { longClick() }
        compose.onNodeWithTag("stroke_settings").performScrollTo().performClick()
        compose.onNodeWithText("Magic").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Dashed line").performScrollTo().performClick()
        compose.onNodeWithTag("pen_tool").performClick()
        var captured:com.andyvale.notetaking.engine.ink.CapturedStroke?=null
        var metrics=""
        compose.runOnIdle {
            val ink=checkNotNull(findInk(compose.activity.window.decorView))
            metrics="${ink.width}x${ink.height} page=${ink.editingPageId!=null} stack=${ink.continuousMode}"
            val complete=ink.onStrokeCompleted
            ink.onStrokeCompleted={ value->captured=value;complete(value) }
            draw(ink,listOf(.40f to .40f,.60f to .40f,.565f to .42f).map { it.first*ink.width to it.second*ink.height })
        }
        try {
            compose.waitUntil(15000) { (session.state.value.document.pages.single().layers.single().elements.singleOrNull() as? DocumentElement.NativeStroke)?.recognition?.geometry?.kind==ShapeKind.ARROW }
        } catch(error:ComposeTimeoutException) {
            throw AssertionError("Synthetic input: $metrics capturedSamples=${captured?.samples?.size} mode=${captured?.penMode} count=${session.state.value.document.pages.single().layers.single().elements.size}",error)
        }
        compose.runOnIdle {
            val ink=checkNotNull(findInk(compose.activity.window.decorView))
            val shaft=List(35) { i -> val t=i/34.0;(.40+ .2*t).toFloat()*ink.width to (.50+.05*sin(PI*t)).toFloat()*ink.height }
            val tip=shaft.last()
            draw(ink,shaft+listOf(tip.first-.015f*ink.width to tip.second+.035f*ink.height,tip,tip.first-.05f*ink.width to tip.second))
        }
        compose.waitUntil(15000) { (session.state.value.document.pages.single().layers.single().elements.lastOrNull() as? DocumentElement.NativeStroke)?.recognition?.geometry?.arrowShaft?.isNotEmpty()==true }
        val durable=checkNotNull(repository.durableSnapshot(id));val shapes=durable.pages.single().layers.single().elements.map { it as DocumentElement.NativeStroke }
        assertEquals(2,shapes.size)
        assertTrue(shapes.all { it.pattern.style==LineStyle.DASHED && it.recognition?.recognitionVersion==6 })
        assertEquals(3,shapes.first().recognition!!.original.samples.size)
        compose.onNodeWithText("Back").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithContentDescription("Open note $title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Open note $title").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertEquals(durable,repository.durableSnapshot(id))
    }
    @Test fun retracedWingAndSlightBowSaveAsAStraightArrow() = verifySavedArrow(
        listOf(0 to 0,50 to 6,100 to 8,150 to 6,200 to 0,168 to 18,199 to 2,170 to 15,197 to -1,169 to -19)
    )

    @Test fun overshotHeadSavesWithOneCenteredTip() = verifySavedArrow(
        listOf(0 to 0,95 to 7,200 to 0,165 to 19,232 to -6,190 to -22)
    )

    @Test fun deepBendSavesWithACurvedShaftAndSharedTip() {
        val shaft=List(51) { i ->
            val t=(i/50.0-1)*PI*4/3
            (140+90*sin(t)).roundToInt() to (90*(1-cos(t))).roundToInt()
        }
        verifySavedArrow(shaft+listOf(110 to 20,140 to 0,110 to -20),curved=true)
    }

    @Test fun triangleHeadSavesAsAClosedOutline() = verifySavedArrow(
        listOf(0 to 0,200 to 0,170 to 18,170 to -18,200 to 0),closed=true
    )

    private fun verifySavedArrow(points:List<Pair<Int,Int>>,curved:Boolean=false,closed:Boolean=false):Unit=runBlocking {
        val title="Arrow proof ${System.nanoTime()}"
        val id=(repository.createBlankDocument(title) as CreateDocumentOutcome.Created).documentId
        try {
            val session=(repository.openDocument(id) as OpenDocumentOutcome.Opened).session
            compose.waitUntil(15000) { compose.onAllNodesWithContentDescription("Open note $title").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Open note $title").performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("pen_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle {
                val ink=checkNotNull(findInk(compose.activity.window.decorView))
                val unit=min(ink.width,ink.height)/800f
                // Only change the live adapter for this gesture. Leave saved tool choices alone.
                val previous=ink.penMode
                ink.penMode=PenMode.MAGIC
                try {
                    draw(ink,points.map { (x,y) -> ink.width*.5f+(x-100)*unit to ink.height*.4f+y*unit })
                } finally { ink.penMode=previous }
            }
            compose.waitUntil(15000) {
                val state=session.state.value
                val result=state.document.pages.single().layers.single().elements.singleOrNull() as? DocumentElement.NativeStroke
                result?.recognition!=null && state.durableRevision==state.document.revision
            }
            val saved=checkNotNull(repository.durableSnapshot(id)).pages.single().layers.single().elements.single()
            val fit=checkNotNull((saved as DocumentElement.NativeStroke).recognition)
            assertEquals(ShapeKind.ARROW,fit.geometry.kind)
            assertEquals(curved,fit.geometry.arrowShaft.isNotEmpty())
            val (tail,tip,left,right)=fit.geometry.anchors
            assertEquals(closed,fit.geometry.closedArrowHead)
            if(closed) {
                val base=NativePoint(left.x,(left.y+right.y)/2)
                assertEquals(listOf(tail,base,left,tip,right,base),saved.points)
                assertTrue(saved.pathBreaks.isEmpty())
            } else assertEquals(listOf(tip,left,tip,right),fit.geometry.outline().takeLast(4))
            if(curved) {
                assertEquals(tail,fit.geometry.arrowShaft.first().start)
                assertEquals(tip,fit.geometry.arrowShaft.last().end)
            } else {
                assertEquals(left.x,right.x,.001f)
                assertEquals(tip.y,(left.y+right.y)/2,.001f)
            }
            assertEquals(6,fit.recognitionVersion)
            compose.onNodeWithText("Back").performClick()
        } finally {
            repository.deleteDocument(id)
        }
    }
    private fun findInk(view:View):InkEditorView? {
        if(view is InkEditorView)return view
        if(view is ViewGroup)for(i in 0 until view.childCount)findInk(view.getChildAt(i))?.let { return it }
        return null
    }
    private fun draw(view:InkEditorView,points:List<Pair<Float,Float>>) {
        val down=SystemClock.uptimeMillis()
        points.forEachIndexed { i,(x,y) ->
            val properties=MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS }
            val coords=MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.2f+.6f*i/points.lastIndex;orientation=-(PI/2).toFloat();setAxisValue(MotionEvent.AXIS_TILT,.3f);size=.01f }
            val action=when(i) { 0->MotionEvent.ACTION_DOWN;points.lastIndex->MotionEvent.ACTION_UP;else->MotionEvent.ACTION_MOVE }
            val event=MotionEvent.obtain(down,down+i*10L,action,1,arrayOf(properties),arrayOf(coords),0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }
}
