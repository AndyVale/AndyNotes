package com.andyvale.notetaking.engine.image

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class StillImageTest {
    @Test fun platformCodecsReadTheStillFormats() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        // SMPTE color bars encoded as GIF, BMP, HEIF (HEVC) and AVIF.
        for (type in listOf("gif", "bmp", "heic", "avif")) {
            val bytes = assets.open("pattern.$type").use { it.readBytes() }
            val decoded = try { StillImage.decode(bytes, 48) }
            catch (e: Exception) { throw AssertionError(type, e) }
            assertEquals(type, 48, decoded.width)
            assertEquals(type, 32, decoded.height)
            assertNotEquals(type, decoded.getPixel(2, 2), decoded.getPixel(44, 2))
        }
        val image = Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.RED)
        for (format in listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP_LOSSLESS)) {
            val output = ByteArrayOutputStream()
            check(image.compress(format, 95, output))
            val decoded = StillImage.decode(output.toByteArray(), 1024)
            assertEquals(64, decoded.width)
            assertEquals(96, decoded.height)
            assertTrue(Color.red(decoded.getPixel(0, 0)) > 240)
        }
    }

    @Test fun fitCentersBothOrientationsInOriginalFrame() {
        val tall = RectF(10f, 20f, 110f, 220f)
        assertEquals(RectF(10f, 95f, 110f, 145f), StillImage.fit(tall, 600, 300))
        assertEquals(RectF(75f, 0f, 125f, 100f), StillImage.fit(RectF(0f, 0f, 200f, 100f), 300, 600))
        assertEquals(RectF(10f, 20f, 110f, 220f), tall)
        assertTrue(runCatching { StillImage.decode(byteArrayOf(1, 2, 3), 100) }.isFailure)
    }
}
