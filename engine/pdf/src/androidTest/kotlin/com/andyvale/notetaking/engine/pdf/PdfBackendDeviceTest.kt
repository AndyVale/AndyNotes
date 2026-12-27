package com.andyvale.notetaking.engine.pdf

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.InkBrush
import com.andyvale.notetaking.core.document.InkBrushFamily
import com.andyvale.notetaking.core.document.StrokeSample
import com.andyvale.notetaking.engine.ink.prepareInkVectorOutlines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

class PdfBackendDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.cacheDir, "pdf-proof").apply { mkdirs() }

    private companion object { val measurements = Any() }

    private fun fixture(name: String): File = File(root, name).also { file ->
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use(input::copyTo) }
    }
    private fun numbers(file: File): DoubleArray = DataInputStream(file.inputStream()).use { input ->
        val count = input.readInt(); require(count in 0..100000)
        DoubleArray(count) { input.readDouble() }.also { assertEquals(-1,input.read()) }
    }
    private suspend fun call(
        backend: PdfBackend, op: PdfOperation, source: File, output: File,
        request: File? = null, page: Int = 0, width: Int = 1000, height: Int = 1000,
    ): PdfWorkerReport = withContext(Dispatchers.IO) {
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
            ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE).use { destination ->
                request?.let { ParcelFileDescriptor.open(it,ParcelFileDescriptor.MODE_READ_ONLY) }.use { overlay ->
                    val start = android.os.SystemClock.elapsedRealtime()
                    backend.run(op,input,destination,overlay,page,width,height).also { report ->
                        val measurement=org.json.JSONObject().put("operation",op.name)
                            .put("fixture",source.name).put("page",page).put("status",report.status)
                            .put("workerMillis",report.elapsedMillis)
                            .put("roundTripMillis",android.os.SystemClock.elapsedRealtime()-start)
                        synchronized(measurements) {
                            File(root,"timings.jsonl").appendText(measurement.toString()+"\n")
                        }
                    }
                }
            }
        }
    }

    private suspend fun direct(backend: PdfBackend, source: File, page: Int) =
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use {
            backend.renderPage(it, page, 1448, 2048)
        }

    @Test fun editorSharesImmutablePixelsAndReusesOnlyTheValidatedSource(): Unit = runBlocking {
        PdfBackend(context).use { backend ->
            val source = fixture("static.pdf")
            val png = File(root, "reference.png")
            assertEquals("OK", call(backend, PdfOperation.RENDER, source, png, page = 2,
                width = 1448, height = 2048).status)
            val first = direct(backend, source, 2)
            assertEquals("OK", first.status)
            assertNotEquals(Process.myUid(), first.uid)
            assertFalse(first.reused)
            val pixels = checkNotNull(first.bitmap)
            assertFalse(pixels.isMutable)
            assertTrue(pixels.sameAs(BitmapFactory.decodeFile(png.path)))
            val text = call(backend, PdfOperation.TEXT, source, File(root, "session-text.bin"))
            assertTrue(text.reused)
            val second = direct(backend, source, 3)
            assertTrue(second.reused)
            assertEquals(first.pid, second.pid)
            backend.releaseReader()
            instrumentation.waitForIdleSync()
            assertFalse(direct(backend, source, 0).reused)
            assertEquals("INVALID", direct(backend, source, 500).status)
            val other = direct(backend, fixture("scan.pdf"), 0)
            assertEquals("OK", other.status)
            assertFalse(other.reused)
            assertFalse(pixels.sameAs(other.bitmap))
            assertFalse(direct(backend, source, 0).reused)
            assertEquals("ENCRYPTED", direct(backend, fixture("encrypted.pdf"), 0).status)
        }
    }

    @Test fun compareLongDocumentNavigation(): Unit = runBlocking {
        val source = File(root, "navigation.pdf")
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            val paint = android.graphics.Paint().apply { textSize = 12f }
            repeat(200) { n ->
                val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, n + 1).create())
                repeat(40) { row ->
                    page.canvas.drawText("Page ${n + 1}   Line ${row + 1}   PDF navigation and rendering", 40f, 50f + row * 18, paint)
                }
                pdf.finishPage(page)
            }
            source.outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        val png = File(root, "baseline.png")
        val pages = listOf(0, 169, 170, 171, 120, 121, 199)
        val baseline = mutableListOf<Long>()
        val shared = mutableListOf<Long>()
        PdfBackend(context).use { backend ->
            for (page in pages) {
                val start = android.os.SystemClock.elapsedRealtime()
                ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
                    ParcelFileDescriptor.open(png, ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE).use { output ->
                        assertEquals("OK", backend.run(PdfOperation.RENDER, input, output,
                            page = page, width = 1448, height = 2048).status)
                    }
                }
                val image = checkNotNull(BitmapFactory.decodeFile(png.path))
                baseline += android.os.SystemClock.elapsedRealtime() - start
                image.recycle()
            }
            for (page in pages) {
                val start = android.os.SystemClock.elapsedRealtime()
                val report = direct(backend, source, page)
                val image = checkNotNull(report.bitmap) { report.status }
                shared += android.os.SystemClock.elapsedRealtime() - start
                assertEquals(page != 0, report.reused)
                if (page == pages.last()) assertTrue(image.sameAs(BitmapFactory.decodeFile(png.path)))
                image.recycle()
            }
        }
        instrumentation.sendStatus(2, android.os.Bundle().apply {
            putString("renderMillis", "PNG=$baseline shared=$shared")
        })
    }

    @Test fun exportedInkKeepsSelfIntersectionsFilledInBothModes():Unit = runBlocking {
        val source=fixture("static.pdf")
        val originalHash=MessageDigest.getInstance("SHA-256").digest(source.readBytes())
        val stroke=DocumentElement.InkStroke("figure-eight",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,20f,.1f),
            List(161) { i -> val t=i*2*kotlin.math.PI/160;StrokeSample((110+70*kotlin.math.sin(t)).toFloat(),(110+65*kotlin.math.sin(2*t)).toFloat(),i*8L,.8f) },0)
        val shapes=withContext(Dispatchers.Default) { prepareInkVectorOutlines(listOf(stroke)) }
        val expected=android.graphics.Bitmap.createBitmap(440,440,android.graphics.Bitmap.Config.ARGB_8888)
        instrumentation.runOnMainSync {
            val canvas=android.graphics.Canvas(expected);canvas.drawColor(android.graphics.Color.WHITE);canvas.scale(2f,2f)
            shapes.forEach { shape ->
                val path=android.graphics.Path()
                shape.contours.forEach { contour ->
                    path.moveTo(contour.first().x,contour.first().y)
                    contour.drop(1).forEach { path.lineTo(it.x,it.y) };path.close()
                }
                canvas.drawPath(path,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color=shape.colorArgb })
            }
        }
        File(root,"intersection-reference.png").outputStream().use { expected.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        PdfBackend(context).use { backend ->
            for(mode in 0..1) {
                val request=File(root,"intersection-$mode.request")
                DataOutputStream(request.outputStream()).use { data ->
                    data.writeInt(0x50444633);data.writeInt(mode);data.writeInt(1)
                    data.writeInt(-1);data.writeFloat(220f);data.writeFloat(220f)
                    data.writeInt(0);data.writeFloat(24f);data.writeInt(0xffd7dee8.toInt())
                    data.writeInt(shapes.size)
                    shapes.forEach { shape ->
                        data.writeInt(shape.colorArgb);data.writeInt(shape.contours.size)
                        shape.contours.forEach { contour ->
                            data.writeInt(contour.size);contour.forEach { point -> data.writeFloat(point.x);data.writeFloat(point.y) }
                        }
                    }
                }
                val pdf=File(root,"intersection-$mode.pdf")
                val png=File(root,"intersection-$mode.png")
                assertEquals("OK",call(backend,PdfOperation.EXPORT,source,pdf,request).status)
                assertEquals("OK",call(backend,PdfOperation.RENDER,pdf,png,width=440,height=440).status)
                val bitmap=checkNotNull(BitmapFactory.decodeFile(png.path))
                try {
                    val crossing=bitmap.getPixel(220,220)
                    assertTrue("Mode $mode must not erase the crossing",android.graphics.Color.red(crossing)<60 && android.graphics.Color.blue(crossing)>100)
                    fun blue(b:android.graphics.Bitmap,x:Int,y:Int):Boolean {
                        val c=b.getPixel(x,y);return android.graphics.Color.red(c)<60 && android.graphics.Color.green(c)<100 && android.graphics.Color.blue(c)>100
                    }
                    var missing=0
                    for(y in 2 until 438)for(x in 2 until 438) {
                        if(blue(expected,x,y) && (-1..1).all { dy -> (-1..1).all { dx -> blue(expected,x+dx,y+dy) } } && !blue(bitmap,x,y))missing++
                    }
                    assertEquals("Mode $mode must preserve every SDK interior at intersections",0,missing)
                } finally { bitmap.recycle() }
            }
        }
        expected.recycle()
        assertArrayEquals(originalHash,MessageDigest.getInstance("SHA-256").digest(source.readBytes()))
    }

    @Test fun metadataPreservesFractionsCropRotationAndUserUnitAndRejectsUnsafeInputs() = runBlocking {
        PdfBackend(context).use { backend ->
            val output=File(root,"metadata.bin")
            val source=fixture("static.pdf")
            val report=call(backend,PdfOperation.INSPECT,source,output)
            assertEquals("OK",report.status)
            assertNotEquals(Process.myPid(),report.pid)
            assertNotEquals(Process.myUid(),report.uid)
            val metadata=numbers(output)
            assertEquals(5*12,metadata.size)
            assertEquals(595.2756,metadata[2],0.0001)
            for ((index, rotation) in listOf(0,90,180,270).withIndex()) {
                val offset=(index+1)*12
                assertEquals(rotation.toDouble(),metadata[offset+8],0.0)
                assertEquals(12.5,metadata[offset+4],0.0)
            }
            assertEquals("OK",call(backend,PdfOperation.INSPECT,fixture("user-unit.pdf"),output).status)
            val units=numbers(output)
            assertEquals(2.5,units[9],0.0)
            assertEquals(676.25,units[10],0.00001)
            assertEquals(911.5625,units[11],0.00001)
            assertEquals(units[10],units[23],0.0)
            assertEquals(units[11],units[22],0.0)
            for ((name,status) in listOf("encrypted.pdf" to "ENCRYPTED",
                "encrypted-empty-password.pdf" to "ENCRYPTED", "form.pdf" to "FORMS",
                "malformed.pdf" to "INVALID", "truncated.pdf" to "INVALID", "oversized.pdf" to "LIMIT")) {
                assertEquals(name,status,call(backend,PdfOperation.INSPECT,fixture(name),output).status)
            }
        }
    }

    @Test fun textReturnsUnicodeScalarsAndDocumentBoundsWhileScansRemainTextless() = runBlocking {
        PdfBackend(context).use { backend ->
            val output=File(root,"text.bin")
            assertEquals("OK",call(backend,PdfOperation.TEXT,fixture("static.pdf"),output).status)
            val chars=numbers(output)
            val text=buildString { for (i in chars.indices step 5) appendCodePoint(chars[i].toInt()) }
            assertTrue(text,text.contains("Selectable PDF text remains text."))
            assertTrue(text,text.contains("Café Ελληνικά Кириллица"))
            assertTrue(text,text.contains("😀"))
            assertTrue(chars.asList().chunked(5).all { it[1]<=it[3] && it[2]<=it[4] })
            assertEquals("OK",call(backend,PdfOperation.TEXT,fixture("scan.pdf"),output).status)
            assertEquals(0,numbers(output).size)
        }
    }

    @Test fun copyOriginalPagesAndRealInkOutlinesKeepsTextAndSourceBytesAcrossRepeatedExports() = runBlocking {
        PdfBackend(context).use { backend ->
            for (name in listOf("static.pdf","annotation-overlap.pdf","user-unit.pdf","scan.pdf","crowded.pdf")) {
                val source=fixture(name)
                val hash=MessageDigest.getInstance("SHA-256").digest(source.readBytes())
                val metadataFile=File(root,"$name.metadata")
                assertEquals("OK",call(backend,PdfOperation.INSPECT,source,metadataFile).status)
                val metadata=numbers(metadataFile)
                val count=metadata.size/12
                val request=File(root,"$name.request")
                val sourceStroke=DocumentElement.InkStroke(
                    id="synthetic",brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0x804B32BAL,12f,0.1f),
                    samples=listOf(StrokeSample(70f,180f,0,0.1f),StrokeSample(120f,200f,20,0.7f),
                        StrokeSample(170f,180f,40,1f)),captureOrder=0,
                )
                val shapes=withContext(Dispatchers.Default) { prepareInkVectorOutlines(listOf(sourceStroke)) }
                assertTrue(shapes.isNotEmpty())
                DataOutputStream(request.outputStream()).use { data ->
                    data.writeInt(0x50444633);data.writeInt(0);data.writeInt(count)
                    repeat(count) { page ->
                        data.writeInt(page);data.writeFloat(metadata[page*12+10].toFloat());data.writeFloat(metadata[page*12+11].toFloat())
                        data.writeInt(0);data.writeFloat(24f);data.writeInt(0xffd7dee8.toInt())
                        data.writeInt(shapes.size)
                        shapes.forEach { shape ->
                            data.writeInt(shape.colorArgb); data.writeInt(shape.contours.size)
                            shape.contours.forEach { contour ->
                                data.writeInt(contour.size)
                                contour.forEach { point -> data.writeFloat(point.x); data.writeFloat(point.y) }
                            }
                        }
                    }
                }
                for (run in 1..2) {
                    val exported=File(root,"${name.removeSuffix(".pdf")}-export-$run.pdf")
                    val report=call(backend,PdfOperation.EXPORT,source,exported,request)
                    assertEquals("$name export", "OK",report.status)
                    val read=call(backend,PdfOperation.INSPECT,exported,metadataFile)
                    assertEquals("OK",read.status)
                    assertNotEquals(report.pid,read.pid)
                    assertArrayEquals(metadata,numbers(metadataFile),0.0001)
                    val before=File(root,"before.bin"); val after=File(root,"after.bin")
                    repeat(count) { page ->
                        assertEquals("OK",call(backend,PdfOperation.TEXT,source,before,page=page).status)
                        assertEquals("OK",call(backend,PdfOperation.TEXT,exported,after,page=page).status)
                        assertArrayEquals(numbers(before),numbers(after),0.001)
                        val width=metadata[page*12+10]; val height=metadata[page*12+11]
                        val scale=1000.0/maxOf(width,height)
                        val png=File(root,"${name.removeSuffix(".pdf")}-export-$run-$page.png")
                        assertEquals("OK",call(backend,PdfOperation.RENDER,exported,png,page=page,
                            width=(width*scale).roundToInt(),height=(height*scale).roundToInt()).status)
                    }
                }
                java.io.RandomAccessFile(request,"rw").use { it.seek(4);it.writeInt(1) }
                val annotated=File(root,"${name.removeSuffix(".pdf")}-annotations.pdf")
                assertEquals("OK",call(backend,PdfOperation.EXPORT,source,annotated,request).status)
                assertArrayEquals(hash,MessageDigest.getInstance("SHA-256").digest(source.readBytes()))
            }
        }
        // A real app window displays the native result, not a host-only renderer.
        val bitmap=BitmapFactory.decodeFile(File(root,"static-export-1-0.png").path)
        ActivityScenario.launch(PdfProofActivity::class.java).use { scenario ->
            val drawn = java.util.concurrent.CountDownLatch(1)
            scenario.onActivity { activity ->
                activity.preview.setImageBitmap(bitmap)
                activity.preview.postOnAnimation {
                    activity.preview.postOnAnimation {
                        activity.preview.postOnAnimation { drawn.countDown() }
                    }
                }
            }
            assertTrue("preview frame",drawn.await(5,java.util.concurrent.TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            // Starting-window/launch animations can outlive ActivityScenario's idle
            // signal. Wait for actual window quiescence before reviewing pixels.
            instrumentation.uiAutomation.waitForIdle(500,5000)
            val screenshot=instrumentation.uiAutomation.takeScreenshot()
            var colored=0
            for (y in 0 until screenshot.height step 5) for (x in 0 until screenshot.width step 5) {
                val color=screenshot.getPixel(x,y)
                if (android.graphics.Color.blue(color)-android.graphics.Color.red(color)>20 &&
                    android.graphics.Color.blue(color)-android.graphics.Color.green(color)>15) colored++
            }
            assertTrue("synthetic PDF must be visible in real window",colored>100)
            File(root,"proof-window.png").outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            screenshot.recycle()
        }
    }

    @Test fun exportAndRenderingUseSeparateIsolatedWorkers() = runBlocking {
        PdfBackend(context).use { backend ->
            val source=fixture("crowded.pdf")
            val request=File(root,"empty.request")
            DataOutputStream(request.outputStream()).use { it.writeInt(0x50444631); it.writeInt(1); it.writeInt(0) }
            val exporting=async { call(backend,PdfOperation.EXPORT,source,File(root,"concurrent.pdf"),request) }
            val rendering=async { call(backend,PdfOperation.RENDER,source,File(root,"concurrent.png"),width=707,height=1000) }
            val a=exporting.await(); val b=rendering.await()
            assertEquals("OK",a.status); assertEquals("OK",b.status)
            assertNotEquals(a.pid,b.pid); assertNotEquals(a.uid,b.uid)
        }
    }
}
