package com.andyvale.notetaking

import android.content.pm.ActivityInfo
import android.view.View
import android.view.MotionEvent
import android.os.SystemClock
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Real editor + keyboard; only the uniquely named synthetic note is removed. */
@HiltAndroidTest
class TypedTextWorkflowTest {
    @get:Rule(order=0) val hilt=HiltAndroidRule(this)
    @get:Rule(order=1) val compose=createAndroidComposeRule<MainActivity>()
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @javax.inject.Inject lateinit var drafts:TextDraftRepository
    @javax.inject.Inject lateinit var textPreferences:TextPreferencesRepository
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private var previousRotation:String?=null
    private fun shell(command:String):String = android.os.ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun orient(orientation:Int) {
        if(android.os.Build.VERSION.SDK_INT>=36 && compose.activity.resources.configuration.smallestScreenWidthDp>=600) {
            // Android 16 large screens intentionally ignore Activity orientation requests.
            if(previousRotation==null)previousRotation=shell("wm user-rotation").also { check(it.matches(Regex("(free|lock)( [0-3])?"))) }
            shell("wm user-rotation lock ${if(orientation==ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)0 else 1}")
        } else instrumentation.runOnMainSync { compose.activity.requestedOrientation=orientation }
    }
    @org.junit.After fun restoreDisplayRotation() { previousRotation?.let { shell("wm user-rotation $it") } }
    private fun View.field():EditText? = when(this) {
        is EditText -> takeIf { isShown && contentDescription=="Write text" }
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).field() }
        else -> null
    }
    private fun field():EditText = checkNotNull(compose.activity.window.decorView.field())
    private fun imeVisible():Boolean = androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
        ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true
    private fun penTapScreen(x:Float,y:Float) {
        val down=android.os.SystemClock.uptimeMillis()
        for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
            val properties=arrayOf(android.view.MotionEvent.PointerProperties().apply { id=0;toolType=android.view.MotionEvent.TOOL_TYPE_STYLUS })
            val coordinates=arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.5f })
            val event=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,1,properties,coordinates,
                0,0,1f,1f,android.view.InputDevice.getDeviceIds().firstOrNull {
                    android.view.InputDevice.getDevice(it)?.supportsSource(android.view.InputDevice.SOURCE_STYLUS)==true
                } ?: 0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
            try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
        }
    }
    private fun twoFingerPanOutsideField() {
        val box=compose.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInRoot
        val origin=IntArray(2);instrumentation.runOnMainSync { compose.activity.window.decorView.getLocationOnScreen(origin) }
        val x=box.left+box.width*.12f+origin[0];val y=box.top+box.height*.8f+origin[1]
        val span=box.width*.2f;val down=android.os.SystemClock.uptimeMillis()
        fun send(action:Int,count:Int,dx:Float=0f,dy:Float=0f) {
            val event=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,count,
                Array(count) { android.view.MotionEvent.PointerProperties().apply { id=it;toolType=android.view.MotionEvent.TOOL_TYPE_FINGER } },
                Array(count) { i -> android.view.MotionEvent.PointerCoords().apply { this.x=x+i*span+dx;this.y=y+dy;pressure=.5f } },
                0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
            try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
        }
        send(android.view.MotionEvent.ACTION_DOWN,1)
        send(android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT),2)
        send(android.view.MotionEvent.ACTION_MOVE,2,50f,-40f);send(android.view.MotionEvent.ACTION_MOVE,2,100f,-80f)
        send(android.view.MotionEvent.ACTION_POINTER_UP or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,100f,-80f)
        send(android.view.MotionEvent.ACTION_UP,1,100f,-80f)
    }
    private suspend fun holdIncreaseSize() {
        capture("held-size-before")
        val box=android.graphics.Rect()
        var beforeSize=0f
        instrumentation.runOnMainSync {
            beforeSize=field().textSize
            val overlay=field().parent as ViewGroup
            val button=(0 until overlay.childCount).map { overlay.getChildAt(it) }.single { it.contentDescription?.toString()=="Increase text size by five percent" }
            assertTrue(button.getGlobalVisibleRect(box))
        }
        val down=android.os.SystemClock.uptimeMillis()
        for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)) {
            val event=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,1,
                arrayOf(android.view.MotionEvent.PointerProperties().apply { id=0;toolType=android.view.MotionEvent.TOOL_TYPE_STYLUS }),
                arrayOf(android.view.MotionEvent.PointerCoords().apply { x=box.exactCenterX();y=box.exactCenterY();pressure=.5f }),
                0,0,1f,1f,android.view.InputDevice.getDeviceIds().firstOrNull {
                    android.view.InputDevice.getDevice(it)?.supportsSource(android.view.InputDevice.SOURCE_STYLUS)==true
                } ?: 0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
            try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
            if(action==android.view.MotionEvent.ACTION_DOWN) {
                delay(android.view.ViewConfiguration.getLongPressTimeout().toLong())
                val deadline=android.os.SystemClock.elapsedRealtime()+5000
                while(android.os.SystemClock.elapsedRealtime()<deadline) {
                    var repeated=false
                    instrumentation.runOnMainSync { repeated=field().textSize>beforeSize*1.10f }
                    if(repeated)break
                    delay(50)
                }
            }
        }
        capture("held-size-after")
    }
    private fun createTextRectangle(lower:Boolean=false) {
        val box=compose.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInRoot
        val origin=IntArray(2);instrumentation.runOnMainSync { compose.activity.window.decorView.getLocationOnScreen(origin) }
        val down=android.os.SystemClock.uptimeMillis()
        val x=box.center.x-box.width*.08f+origin[0];val y=box.top+box.height*(if(lower).60f else .12f)+origin[1]
        for((action,point) in listOf(android.view.MotionEvent.ACTION_DOWN to (x to y),
            android.view.MotionEvent.ACTION_MOVE to (x+box.width*.16f to y+box.height*.15f),
            android.view.MotionEvent.ACTION_UP to (x+box.width*.16f to y+box.height*.15f))) {
            val e=android.view.MotionEvent.obtain(down,android.os.SystemClock.uptimeMillis(),action,1,
                arrayOf(android.view.MotionEvent.PointerProperties().apply { id=0;toolType=android.view.MotionEvent.TOOL_TYPE_STYLUS }),
                arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x=point.first;this.y=point.second;pressure=.5f }),
                0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
            try { assertTrue(instrumentation.uiAutomation.injectInputEvent(e,true)) } finally { e.recycle() }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun finishText() {
        compose.onNodeWithTag("ink_surface").performTouchInput { click(androidx.compose.ui.geometry.Offset(4f,4f)) }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isEmpty() }
    }
    private fun capture(name:String) {
        instrumentation.uiAutomation.waitForIdle(500,5000)
        val image=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val directory=java.io.File(instrumentation.targetContext.cacheDir,"typed-ui").apply { mkdirs() }
            java.io.File(directory,"$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        } finally { image.recycle() }
    }
    @Test fun cleanupAbortedTypingFixtures():Unit = runBlocking(Dispatchers.IO) {
        hilt.inject();repository.refresh()
        val fixtures=repository.libraryState.value.documents.filter {
            it.summary.title.matches(Regex("Synthetic typed text [0-9]{10,}"))
        }
        for(entry in fixtures) {
            val opened=repository.openDocument(entry.summary.id) as? OpenDocumentOutcome.Opened ?: continue
            val page=opened.session.state.value.document.pages.singleOrNull() ?: continue
            if(page.background!=PageBackground.Blank || page.layers.size!=1)continue
            val elements=page.layers.single().elements
            // Never remove ink, PDF assets or non-fixture text, even with a matching title.
            if(elements.all { it is DocumentElement.TextElement && it.text=="Multiline café αβ\nSecond line" })
                repository.deleteDocument(entry.summary.id)
        }
    }
    @Test fun fingerDragMovesActiveTextAndTapStillPositionsCaret():Unit=runBlocking {
        check(instrumentation.targetContext.packageName.endsWith(".xoppproof"))
        hilt.inject()
        val title="Text drag ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        try {
            val open=hasContentDescription("Open note $title")
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("writing_tool").performClick()
            createTextRectangle()
            compose.waitUntil(5000) { imeVisible() }
            instrumentation.sendStringSync("sample")
            instrumentation.uiAutomation.waitForIdle(300,5000)
            fun position()=compose.runOnIdle {
                val edit=field()
                val origin=IntArray(2)
                edit.getLocationOnScreen(origin)
                (origin[0]+edit.layout.getPrimaryHorizontal(3)*edit.scaleX) to
                    (origin[1]+edit.layout.getLineBottom(0)*edit.scaleY/2)
            }
            fun touch(point:Pair<Float,Float>,distance:Float) {
                val down=SystemClock.uptimeMillis()
                fun send(action:Int,dx:Float) {
                    val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,1,
                        arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_FINGER }),
                        arrayOf(MotionEvent.PointerCoords().apply { x=point.first+dx;y=point.second;pressure=.5f;size=.01f }),
                        0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event,true)) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN,0f)
                if(distance!=0f)for(i in 1..5) {
                    SystemClock.sleep(24)
                    send(MotionEvent.ACTION_MOVE,distance*i/5)
                }
                send(MotionEvent.ACTION_UP,distance)
            }
            val start=position()
            touch(start,120f)
            val moved=position()
            assertEquals(start.first+120,moved.first,2f)
            compose.runOnIdle { assertEquals(6,field().selectionStart);assertTrue(imeVisible()) }
            touch(moved,0f)
            compose.runOnIdle { assertEquals(3,field().selectionStart);assertTrue(imeVisible()) }
            assertEquals(moved,position())
            instrumentation.sendStringSync("x")
            compose.runOnIdle { assertEquals("samxple",field().text.toString()) }
            finishText()
        } finally { repository.deleteDocument(created.documentId) }
    }

    @Test fun coldDraftShowsKeyboardBeforeAnyTypingAndKeepsToolbar():Unit = runBlocking {
        hilt.inject()
        val title="Synthetic keyboard review ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        try {
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("writing_tool").performClick()
            val canvas=compose.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInRoot
            val origin=IntArray(2)
            instrumentation.runOnMainSync { compose.activity.window.decorView.getLocationOnScreen(origin) }
            // Settings cannot swallow the first navigation gesture, even before creation.
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            twoFingerPanOutsideField()
            compose.onNodeWithTag("tool_menu").assertDoesNotExist()
            createTextRectangle()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(5000) { imeVisible() }
            compose.onNodeWithTag("pen_tool").assertIsDisplayed()
            compose.onNodeWithTag("eraser_tool").assertIsDisplayed()
            compose.onNodeWithTag("text_draft_bar").assertIsDisplayed()
            instrumentation.sendStringSync("Keyboard review")
            var editScale=0f;val beforePan=IntArray(2)
            instrumentation.runOnMainSync { editScale=field().scaleX;field().getLocationOnScreen(beforePan) }
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            twoFingerPanOutsideField()
            compose.onNodeWithTag("tool_menu").assertDoesNotExist()
            compose.onNodeWithTag("text_draft_bar").assertExists()
            instrumentation.runOnMainSync {
                val afterPan=IntArray(2);field().getLocationOnScreen(afterPan)
                assertFalse("The same outside drag must pan the field",beforePan.contentEquals(afterPan))
                assertEquals("Panning and menu dismissal must preserve scale",editScale,field().scaleX,0f)
            }
            compose.onNodeWithTag("writing_tool").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) { it() }
            compose.onNodeWithTag("writing_font_serif").performClick()
            compose.onNodeWithTag("writing_tool").performClick()
            assertTrue("Writing settings must keep the keyboard visible",imeVisible())
            lateinit var sameField:EditText
            lateinit var sameEditable:android.text.Editable
            var sameCursor=0
            instrumentation.runOnMainSync { sameField=field();sameEditable=field().text;sameCursor=field().selectionStart }
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("writing_size_input").performClick().performTextReplacement("18.5")
            compose.onNodeWithTag("writing_size_plus").performClick()
            capture("anchored-writing-menu")
            compose.onNodeWithTag("writing_tool").performClick()
            compose.waitUntil(5000) { imeVisible() && sameField.hasFocus() }
            instrumentation.runOnMainSync { assertSame(sameField,field());assertSame(sameEditable,field().text);assertEquals(sameCursor,field().selectionStart) }
            instrumentation.runOnMainSync {
                val overlay=sameField.parent as android.view.ViewGroup
                val background=(0 until overlay.childCount).map { overlay.getChildAt(it) }
                    .single { it.contentDescription?.toString()=="Text box background" }
                background.performClick()
            }
            compose.onNodeWithTag("text_background_transparent").assertIsDisplayed()
            capture("text-background-checkerboard")
            compose.onNodeWithTag("text_background_transparent").performClick()
            compose.waitUntil(5000) { imeVisible() && sameField.hasFocus() }
            instrumentation.runOnMainSync { assertSame(sameEditable,field().text);assertEquals(sameCursor,field().selectionStart) }
            instrumentation.runOnMainSync {
                androidx.core.view.WindowCompat.getInsetsController(compose.activity.window,field())
                    .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
            compose.waitUntil(5000) { !imeVisible() }
            instrumentation.uiAutomation.waitForIdle(500,5000)
            val bounds=android.graphics.Rect()
            instrumentation.runOnMainSync { assertTrue(field().getGlobalVisibleRect(bounds)) }
            penTapScreen(bounds.centerX().toFloat(),bounds.centerY().toFloat())
            compose.waitUntil(5000) { imeVisible() }
            capture("cold-draft-keyboard-toolbar")
            finishText()
        } finally { repository.deleteDocument(created.documentId) }
    }
    @Test fun recoveredUntrustedFormulaKeepsSourceAndCanEscapeToPlain():Unit = runBlocking {
        hilt.inject()
        withTimeout(10000) { while(textPreferences.state.value.loading)delay(10) }
        val previousType=textPreferences.state.value.type
        val title="Synthetic Markdown recovery ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        val session=(repository.openDocument(created.documentId) as OpenDocumentOutcome.Opened).session
        val source="<script>globalThis.__noteInjection=true</script>\n\n\$\\require{html}x\$\n\n[link](javascript:alert%281%29)"
        val draft=TextDraft(created.documentId,session.state.value.document.pages.single().id,"synthetic-recovered",source,TextStyle(),50f,100f,
            widthPoints=220f,minimumHeightPoints=80f,heightPoints=80f,contentType=TextContentType.MARKDOWN)
        try {
            drafts.save(draft)
            withTimeout(10000) { while(drafts.writes.value[created.documentId]?.pending!=false)delay(25) }
            assertEquals(draft,(drafts.read(created.documentId) as DraftReadResult.Ready).draft)
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open);compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("Restore draft").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Restore draft").performClick()
            compose.waitUntil(5000) { imeVisible() }
            lateinit var editable:android.text.Editable
            instrumentation.runOnMainSync { editable=field().text;assertEquals(source,editable.toString()) }
            compose.onNodeWithTag("ink_surface").performTouchInput { click(androidx.compose.ui.geometry.Offset(4f,4f)) }
            compose.waitUntil(10000) { compose.onAllNodesWithText("The formula is invalid, unsupported, or exceeds a safe limit. Edit its source or use Plain text.").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0,session.state.value.document.revision)
            assertEquals(source,(drafts.read(created.documentId) as DraftReadResult.Ready).draft!!.text)
            instrumentation.runOnMainSync { assertSame(editable,field().text);assertEquals(source,field().text.toString()) }
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("writing_type_plain").performClick();compose.onNodeWithTag("writing_tool").performClick()
            finishText()
            val saved=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
            assertEquals(source,saved.text);assertEquals(TextContentType.PLAIN,saved.contentType)
            val info=instrumentation.targetContext.packageManager.getServiceInfo(android.content.ComponentName(instrumentation.targetContext,com.andyvale.notetaking.engine.text.OfflineMathService::class.java),0)
            assertFalse(info.exported);assertTrue(info.processName.endsWith(":math"))
        } finally { textPreferences.setType(previousType);repository.deleteDocument(created.documentId) }
    }
    @Test fun markdownSourcePreviewSelectedSizingAndReopenKeepExactSource():Unit = runBlocking {
        hilt.inject()
        withTimeout(10000) { while(textPreferences.state.value.loading)delay(10) }
        val previousType=textPreferences.state.value.type
        val title="Synthetic Markdown review ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        val source="# Heading\n\nExact **bold** source with \$x^2+1\$ and [label](javascript:alert%281%29)."
        try {
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open);compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("writing_type_markdown").performClick()
            compose.onNodeWithTag("writing_tool").performClick();createTextRectangle()
            compose.waitUntil(5000) { imeVisible() }
            lateinit var original:EditText
            lateinit var editable:android.text.Editable
            instrumentation.runOnMainSync {
                original=field();editable=original.text
                requireNotNull(original.onCreateInputConnection(EditorInfo())).commitText(source,1)
                original.setSelection(source.indexOf("bold"),source.indexOf("bold")+4)
            }
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("writing_size_input").performClick().performTextReplacement("23.25")
            compose.onNodeWithTag("writing_tool").performClick()
            compose.waitUntil(5000) { original.hasFocus() && imeVisible() }
            instrumentation.runOnMainSync {
                assertSame(editable,original.text);assertEquals(source,original.text.toString())
                val overlay=original.parent as ViewGroup
                (0 until overlay.childCount).map { overlay.getChildAt(it) }.single { it.contentDescription?.toString()=="Show formatted Markdown preview" }.performClick()
            }
            compose.waitUntil(10000) { original.visibility==View.INVISIBLE && !imeVisible() }
            capture("markdown-preview")
            instrumentation.runOnMainSync {
                val overlay=original.parent as ViewGroup
                (0 until overlay.childCount).map { overlay.getChildAt(it) }.single { it.contentDescription?.toString()=="Edit Markdown source" }.performClick()
            }
            compose.waitUntil(5000) { original.hasFocus() && imeVisible() }
            instrumentation.runOnMainSync { assertSame(editable,field().text);assertEquals(source,field().text.toString()) }
            capture("markdown-source")
            instrumentation.runOnMainSync {
                original.setSelection(source.indexOf("bold"),source.indexOf("bold")+4)
                val overlay=original.parent as ViewGroup
                (0 until overlay.childCount).map { overlay.getChildAt(it) }.single { it.contentDescription?.toString()=="Increase text size by five percent" }.performClick()
            }
            compose.onNodeWithText("Back").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val session=(repository.openDocument(created.documentId) as OpenDocumentOutcome.Opened).session
            val saved=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
            assertEquals(source,saved.text);assertEquals(TextContentType.MARKDOWN,saved.contentType)
            assertEquals(listOf(TextSizeRange(source.indexOf("bold"),source.indexOf("bold")+4,24.41f)),saved.fontSizes)
            compose.onNodeWithTag("library_grid").performScrollToNode(open);compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(source,((repository.openDocument(created.documentId) as OpenDocumentOutcome.Opened).session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement).text)
        } finally { textPreferences.setType(previousType);repository.deleteDocument(created.documentId) }
    }
    @Test fun keyboardRemainsOpenThroughoutTypingAndDraftRecomposition():Unit = runBlocking { sustainedKeyboard(false) }
    @Test fun markdownKeyboardRemainsOpenThroughoutTypingAndDraftRecomposition():Unit = runBlocking { sustainedKeyboard(true) }
    private suspend fun sustainedKeyboard(markdown:Boolean) {
        hilt.inject()
        withTimeout(10000) { while(textPreferences.state.value.loading)delay(10) }
        val previousType=textPreferences.state.value.type
        textPreferences.setType(if(markdown)TextContentType.MARKDOWN else TextContentType.PLAIN)
        val title="Synthetic continuous keyboard ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        var observer:android.view.Choreographer.FrameCallback?=null
        var watching=false
        var frames=0
        val automation=instrumentation.uiAutomation
        val originalFlags=automation.serviceInfo.flags
        automation.serviceInfo=automation.serviceInfo.apply { flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val failures=java.util.concurrent.CopyOnWriteArrayList<String>()
        try {
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("writing_tool").performClick()
            val canvas=compose.onNodeWithTag("ink_surface").fetchSemanticsNode().boundsInRoot
            val origin=IntArray(2)
            instrumentation.runOnMainSync { compose.activity.window.decorView.getLocationOnScreen(origin) }
            createTextRectangle()
            // A stylus companion toolbar also reports IME visible. Require the docked
            // keyboard's height, then retain it through every monitored frame.
            val minimumKeyboardHeight=150*compose.activity.resources.displayMetrics.density
            fun dockedKeyboardVisible():Boolean {
                val insets=androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                return insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())==true &&
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom>minimumKeyboardHeight
            }
            compose.waitUntil(5000) { dockedKeyboardVisible() }
            lateinit var original:EditText
            lateinit var editable:android.text.Editable
            instrumentation.runOnMainSync {
                original=field();editable=original.text
                val root=compose.activity.window.decorView
                watching=true
                observer=object:android.view.Choreographer.FrameCallback {
                    override fun doFrame(frameTimeNanos:Long) {
                        if(!watching)return
                        frames++
                        if((!dockedKeyboardVisible() || !original.hasFocus() || !original.hasWindowFocus() || !original.isShown ||
                            !original.isAttachedToWindow || root.field()!==original) && failures.size<8)
                            failures.add("keyboard=${dockedKeyboardVisible()} focus=${original.hasFocus()} window=${original.hasWindowFocus()} shown=${original.isShown} attached=${original.isAttachedToWindow} sameField=${root.field()===original}")
                        android.view.Choreographer.getInstance().postFrameCallback(this)
                    }
                }
                android.view.Choreographer.getInstance().postFrameCallback(observer)
            }
            delay(1500) // Opening must remain stable even before the first character.
            // Each edit crosses draft persistence's 200 ms debounce and its state publications.
            // Observe every display frame, rather than accepting a later keyboard reopening.
            repeat(12) { index ->
                val event=android.view.MotionEvent.obtain(0,android.os.SystemClock.uptimeMillis(),
                    android.view.MotionEvent.ACTION_HOVER_MOVE,1,
                    arrayOf(android.view.MotionEvent.PointerProperties().apply { id=0;toolType=android.view.MotionEvent.TOOL_TYPE_STYLUS }),
                    arrayOf(android.view.MotionEvent.PointerCoords().apply { x=canvas.center.x+origin[0];y=canvas.top+origin[1]+40f }),
                    0,0,1f,1f,android.view.InputDevice.getDeviceIds().firstOrNull {
                    android.view.InputDevice.getDevice(it)?.supportsSource(android.view.InputDevice.SOURCE_STYLUS)==true
                } ?: 0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                try { instrumentation.uiAutomation.injectInputEvent(event,true) } finally { event.recycle() }
                fun findKey(node:android.view.accessibility.AccessibilityNodeInfo):android.graphics.Rect? {
                    val own=if(node.isClickable && node.contentDescription?.toString()?.equals("a",ignoreCase=true)==true)
                        android.graphics.Rect().also(node::getBoundsInScreen) else null
                    // A suggestion can also be labeled "a"; the key is below the candidate strip.
                    return ((0 until node.childCount).mapNotNull { child -> node.getChild(child)?.let(::findKey) }+listOfNotNull(own))
                        .maxByOrNull { it.bottom }
                }
                val key=automation.windows.firstOrNull { it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    ?.root?.let(::findKey)
                assertNotNull("Docked keyboard must expose its A key before every pen tap",key)
                val keyBounds=checkNotNull(key)
                penTapScreen(keyBounds.exactCenterX(),keyBounds.exactCenterY())
                compose.waitForIdle()
                delay(250)
                instrumentation.runOnMainSync {
                    assertSame(original,field());assertSame(editable,field().text)
                    assertEquals(index+1,field().selectionStart)
                    assertEquals("a".repeat(index+1),field().text.toString().lowercase(java.util.Locale.ROOT))
                }
            }
            assertTrue("Keyboard/focus interrupted during typing: ${failures.take(8)}",failures.isEmpty())
            assertTrue("Frame monitor must run throughout typing",frames>60)
            compose.onNodeWithTag("writing_tool").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick) { it() }
            compose.onNodeWithTag("writing_font_serif").performClick()
            compose.onNodeWithTag("writing_tool").performClick()
            compose.waitForIdle()
            instrumentation.runOnMainSync {
                assertSame(original,field());assertSame(editable,field().text)
                assertEquals(12,field().selectionStart)
            }
            var beforeSize=0f
            instrumentation.runOnMainSync { beforeSize=original.textSize }
            holdIncreaseSize();compose.waitForIdle()
            instrumentation.runOnMainSync {
                assertTrue("Holding A+ must perform repeated size changes: $beforeSize -> ${original.textSize}",original.textSize>beforeSize*1.10f)
                assertSame(editable,original.text);assertEquals(12,original.selectionStart)
            }
            assertTrue("Keyboard/focus interrupted during held formatting: ${failures.take(8)}",failures.isEmpty())
        } finally {
            instrumentation.runOnMainSync {
                watching=false
                observer?.let { android.view.Choreographer.getInstance().removeFrameCallback(it) }
            }
            automation.serviceInfo=automation.serviceInfo.apply { flags=originalFlags }
            try {
                if(compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNodeWithTag("pen_tool").performClick()
                    compose.waitUntil(5000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isEmpty() && !imeVisible() }
                }
            } finally { textPreferences.setType(previousType);repository.deleteDocument(created.documentId) }
        }
    }
    @Test fun onPageTypingRotationAutomaticApplyUndoAndEmptyDiscard()=typingWorkflow(true)
    @Test fun onPageTypingAutomaticApplyUndoAndEmptyDiscard()=typingWorkflow(false)
    private fun typingWorkflow(rotate:Boolean):Unit = runBlocking {
        hilt.inject()
        orient(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        compose.waitUntil(10000) { compose.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT }
        val title="Synthetic typed text ${System.nanoTime()}"
        val created=repository.createBlankDocument(title) as CreateDocumentOutcome.Created
        val session=(repository.openDocument(created.documentId) as OpenDocumentOutcome.Opened).session
        try {
            compose.waitUntil(10000) { compose.onAllNodesWithTag("library_grid").fetchSemanticsNodes().isNotEmpty() }
            val open=hasContentDescription("Open note $title")
            compose.onNodeWithTag("library_grid").performScrollToNode(open)
            compose.onNode(open).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("writing_tool").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("text_tool").assertDoesNotExist()
            compose.onNodeWithTag("writing_tool").performTouchInput { longClick() }
            compose.onNodeWithTag("writing_font_mono").performClick()
            compose.onNodeWithTag("writing_bold").performClick()
            compose.onNodeWithTag("writing_size_input").performTextReplacement("18.5")
            compose.onNodeWithTag("writing_tool").performClick()
            createTextRectangle()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isNotEmpty() }
            val before=session.state.value.document.revision
            instrumentation.runOnMainSync {
                val edit=field();assertTrue(edit.hasFocus())
                checkNotNull(edit.onCreateInputConnection(EditorInfo())).commitText("Multiline café αβ\nSecond line",1)
                edit.setSelection(5)
                checkNotNull(edit.onCreateInputConnection(EditorInfo())).setComposingRegion(0,5)
            }
            compose.waitForIdle()
            assertEquals(before,session.state.value.document.revision)
            capture("portrait-keyboard")
            if(rotate) {
            orient(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            compose.waitUntil(10000) { compose.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                compose.activity.window.decorView.field()?.text?.toString()=="Multiline café αβ\nSecond line" }
            instrumentation.runOnMainSync {
                assertEquals(5,field().selectionStart)
                val start=android.view.inputmethod.BaseInputConnection.getComposingSpanStart(field().text)
                val end=android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(field().text)
                // A keyboard may explicitly finish composition on Activity recreation.
                assertTrue((start==0 && end==5) || (start == -1 && end == -1))
            }
            compose.waitUntil(10000) { compose.onNodeWithTag("editor_canvas").fetchSemanticsNode().boundsInRoot.height>80f }
            capture("landscape-keyboard")
            }
            finishText()
            try {
                compose.waitUntil(10000) { session.state.value.document.pages.single().layers.single().elements.any { it is DocumentElement.TextElement } }
            } catch(error:androidx.compose.ui.test.ComposeTimeoutException) {
                capture("apply-failed")
                val errors=compose.onAllNodesWithTag("text_error").fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }
                throw AssertionError("Typed-text apply failed: $errors",error)
            }
            val text=session.state.value.document.pages.single().layers.single().elements.single() as DocumentElement.TextElement
            assertEquals("Multiline café αβ\nSecond line",text.text)
            assertEquals(TextFont.MONO,text.style.font);assertTrue(text.style.bold);assertEquals(18.5f,text.style.sizePoints,0f)
            compose.onNodeWithTag("undo").performClick()
            compose.waitUntil(5000) { session.state.value.document.pages.single().layers.single().elements.isEmpty() }
            compose.onNodeWithTag("redo").performClick()
            compose.waitUntil(5000) { session.state.value.document.pages.single().layers.single().elements.size==1 }
            compose.onNodeWithTag("writing_tool").performClick()
            createTextRectangle(lower=true)
            compose.onNodeWithTag("pen_tool").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("text_draft_bar").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(text),session.state.value.document.pages.single().layers.single().elements)
            compose.waitUntil(10000) { session.state.value.durableRevision==session.state.value.document.revision }
        } finally {
            instrumentation.runOnMainSync { compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            repository.deleteDocument(created.documentId)
        }
    }
}
