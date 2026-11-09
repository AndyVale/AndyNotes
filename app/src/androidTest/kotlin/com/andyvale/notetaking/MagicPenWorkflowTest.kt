package com.andyvale.notetaking

import android.content.ContentValues
import android.provider.MediaStore
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.CapturedStroke
import com.andyvale.notetaking.feature.editor.EditorViewModel
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.math.*

/** Synthetic shapes in the separate proof identity; never opens the production library. */
@HiltAndroidTest
class MagicPenWorkflowTest {
    @get:Rule val hilt=HiltAndroidRule(this)
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @javax.inject.Inject lateinit var preferences:EditorPreferencesRepository
    @javax.inject.Inject lateinit var identities:IdentityGenerator
    @javax.inject.Inject lateinit var recognizer:ShapeRecognizer
    @javax.inject.Inject lateinit var pdf:PdfTransfer
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Before fun inject() { check(context.packageName.endsWith(".xoppproof"));hilt.inject() }
    private fun path(vararg p:Pair<Float,Float>)=p.toList().zipWithNext().flatMap { (a,b)->
        List(20) { i -> val t=i/20f;NativePoint(a.first+(b.first-a.first)*t,a.second+(b.second-a.second)*t) }
    }+NativePoint(p.last().first,p.last().second)
    @Test fun recognitionUndoRedoDurabilityAndBothVectorPdfOutputs():Unit=runBlocking {
        val id=(repository.createBlankDocument("Synthetic Magic pen proof") as CreateDocumentOutcome.Created).documentId
        val owner=ViewModelStore();val calls=AtomicInteger()
        val vm=withContext(Dispatchers.Main) {
            EditorViewModel(id,repository,identities,preferences,shapeRecognizer=object:ShapeRecognizer { override val version get()=recognizer.version;override fun recognize(source:DocumentElement.InkStroke):ShapeGeometry? { calls.incrementAndGet();return recognizer.recognize(source) } }).also { owner.put("proof",it) }
        }
        try {
            await { vm.uiState.value.document!=null }
            val pageId=withContext(Dispatchers.Main) { vm.uiState.value.document!!.pages.single().id }
            val fixtures=listOf(
                ShapeKind.LINE to path(0f to 0f,150f to 1f),
                ShapeKind.CIRCLE to List(121) { i -> val a=2*PI*i/120;NativePoint((60+60*cos(a)).toFloat(),(60+60*sin(a)).toFloat()) },
                ShapeKind.ELLIPSE to List(121) { i -> val a=2*PI*i/120;NativePoint((75+75*cos(a)).toFloat(),(40+40*sin(a)).toFloat()) },
                ShapeKind.RECTANGLE to path(0f to 0f,140f to 0f,140f to 80f,0f to 80f,0f to 0f),
                ShapeKind.TRIANGLE to path(0f to 90f,65f to 0f,140f to 90f,0f to 90f),
                ShapeKind.ARROW to path(0f to 40f,150f to 40f,110f to 10f,150f to 40f,110f to 70f),
                ShapeKind.ARROW to (List(35) { i -> val t=i/34.0;NativePoint((200*t).toFloat(),(65*sin(PI*t)).toFloat()) }+
                    path(200f to 0f,185f to 37f,200f to 0f,160f to 5f).drop(1)),
                ShapeKind.ARROW to listOf(NativePoint(0f,40f),NativePoint(150f,40f),NativePoint(125f,60f)),
            )
            val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1.4f,.01f)
            for((index,fixture) in fixtures.withIndex()) {
                val points=fixture.second
                val samples=points.mapIndexed { n,p -> StrokeSample(45+p.x+(index%2)*270,70+p.y+(index/2)*220,n*10L,.2f+(n%7)/10f) }
                withContext(Dispatchers.Main) {
                    assertTrue(vm.addStroke(CapturedStroke(brush,samples,pageId,StrokePattern(LineStyle.entries[index%3]),PenMode.MAGIC)))
                }
                await { vm.uiState.value.document!!.pages.single().layers.single().elements.size==index+1 &&
                    (vm.uiState.value.document!!.pages.single().layers.single().elements.last() as? DocumentElement.NativeStroke)?.recognition!=null }
                val shape=withContext(Dispatchers.Main) { vm.uiState.value.document!!.pages.single().layers.single().elements.last() as DocumentElement.NativeStroke }
                assertEquals(fixture.first,shape.recognition!!.geometry.kind)
                assertEquals(samples,shape.recognition!!.original.samples)
                assertEquals(2,shape.recognition!!.recognitionVersion)
                if(index==6)assertTrue(shape.recognition!!.geometry.arrowShaft.isNotEmpty())
                if(index==0 || index==6) {
                    val count=calls.get()
                    withContext(Dispatchers.Main) { vm.setVisiblePages(setOf(pageId));vm.undo() }
                    await { vm.uiState.value.document!!.pages.single().layers.single().elements.last() is DocumentElement.InkStroke }
                    withContext(Dispatchers.Main) { vm.undo() }
                    await { vm.uiState.value.document!!.pages.single().layers.single().elements.size==index }
                    withContext(Dispatchers.Main) { vm.redo();vm.redo() }
                    await { (vm.uiState.value.document!!.pages.single().layers.single().elements.last() as? DocumentElement.NativeStroke)?.recognition!=null }
                    assertEquals(count,calls.get())
                    assertEquals(shape,withContext(Dispatchers.Main) { vm.uiState.value.document!!.pages.single().layers.single().elements.last() })
                }
            }
            val durable=checkNotNull(repository.durableSnapshot(id))
            assertEquals(8,durable.pages.single().layers.single().elements.size)
            for(mode in PdfExportMode.entries) {
                val uri=destination("magic-v2-${mode.name}.pdf","application/pdf")
                assertEquals(PdfExportOutcome.Exported,pdf.exportPdf(id,uri.toString(),mode) {})
            }
            // Test-only exchange fixture, built from the same durable geometry. Production export is milestone 3.
            val uri=destination("magic-v2-projections.xopp","application/x-xopp")
            context.contentResolver.openOutputStream(uri)!!.use { raw -> GZIPOutputStream(raw).use { gzip ->
                val xml=android.util.Xml.newSerializer();xml.setOutput(gzip,"UTF-8");xml.startDocument("UTF-8",true)
                xml.startTag(null,"xournal").attribute(null,"fileversion","4")
                for(page in durable.pages) {
                    xml.startTag(null,"page").attribute(null,"width",page.widthPoints.toString()).attribute(null,"height",page.heightPoints.toString())
                    xml.startTag(null,"background").attribute(null,"type","solid").attribute(null,"color","#ffffffff").attribute(null,"style","plain").endTag(null,"background")
                    for(layer in page.layers) {
                        xml.startTag(null,"layer")
                        for(element in layer.elements)for(stroke in (element as DocumentElement.NativeStroke).xoppStrokeProjection()) {
                            xml.startTag(null,"stroke").attribute(null,"tool","pen").attribute(null,"color","#123456ff").attribute(null,"width",stroke.baseWidth.toString())
                            if(stroke.pattern.style!=LineStyle.CONTINUOUS)xml.attribute(null,"style",if(stroke.pattern.style==LineStyle.DASHED)"dash" else "dot")
                            xml.text(stroke.points.joinToString(" ") { "${it.x} ${it.y}" });xml.endTag(null,"stroke")
                        }
                        xml.endTag(null,"layer")
                    }
                    xml.endTag(null,"page")
                }
                xml.endTag(null,"xournal");xml.endDocument();xml.flush()
            } }
        } finally { withContext(Dispatchers.Main) { owner.clear() } }
    }
    @Test fun lateRecognitionCannotReplaceAStrokeRestoredByUndoRedo():Unit=runBlocking {
        val id=(repository.createBlankDocument("Synthetic recognition race") as CreateDocumentOutcome.Created).documentId
        val started=java.util.concurrent.CountDownLatch(1);val release=java.util.concurrent.CountDownLatch(1)
        val calls=AtomicInteger();val owner=ViewModelStore()
        val vm=withContext(Dispatchers.Main) {
            EditorViewModel(id,repository,identities,preferences,shapeRecognizer=ShapeRecognizer { value ->
                if(calls.incrementAndGet()==1) { started.countDown();check(release.await(10,java.util.concurrent.TimeUnit.SECONDS)) }
                recognizer.recognize(value)
            }).also { owner.put("race",it) }
        }
        try {
            await { vm.uiState.value.document!=null }
            val page=withContext(Dispatchers.Main) { vm.uiState.value.document!!.pages.single().id }
            val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,.01f)
            fun capture(y:Float)=CapturedStroke(brush,List(30) { i -> StrokeSample(40f+i*4,y,i*10L,.5f) },page,penMode=PenMode.MAGIC)
            withContext(Dispatchers.Main) { assertTrue(vm.addStroke(capture(100f))) }
            assertTrue(withContext(Dispatchers.IO) { started.await(10,java.util.concurrent.TimeUnit.SECONDS) })
            withContext(Dispatchers.Main) {
                vm.setVisiblePages(setOf(page));vm.undo();vm.redo()
                assertTrue(vm.addStroke(capture(200f)))
            }
            release.countDown()
            await { vm.uiState.value.document!!.pages.single().layers.single().elements.let {
                it.size==2 && (it.last() as? DocumentElement.NativeStroke)?.recognition!=null
            } }
            withContext(Dispatchers.Main) {
                val elements=vm.uiState.value.document!!.pages.single().layers.single().elements
                assertTrue("The first job was invalidated even though Redo restored its exact source",elements.first() is DocumentElement.InkStroke)
                assertEquals(2,calls.get())
            }
        } finally { release.countDown();withContext(Dispatchers.Main) { owner.clear() } }
    }
    private fun destination(name:String,mime:String):android.net.Uri {
        val values=ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,mime);put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/NoteTaking Magic proof") }
        return checkNotNull(context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
    }
    private suspend fun await(predicate:()->Boolean)=withTimeout(15000) {
        while(!withContext(Dispatchers.Main) { predicate() })delay(20)
    }
}
