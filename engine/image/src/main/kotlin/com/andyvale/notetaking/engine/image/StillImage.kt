package com.andyvale.notetaking.engine.image

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.RectF
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Decode from a bounded private copy on a worker. ImageDecoder applies EXIF orientation. */
object StillImage {
    private val types = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif",
        "image/avif", "image/bmp", "image/x-ms-bmp", "image/gif")

    class Unsupported : IllegalArgumentException()
    class TooLarge : IllegalArgumentException()

    /** Retain the oriented dimensions so preview rounding cannot change the placement. */
    data class Preview(val bitmap: Bitmap, val originalWidth: Int, val originalHeight: Int)

    fun decode(bytes: ByteArray, maxEdge: Int): Bitmap = preview(bytes, maxEdge).bitmap

    fun preview(bytes: ByteArray, maxEdge: Int): Preview {
        require(maxEdge in 1..2048)
        lateinit var size: android.util.Size
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            if (info.mimeType !in types) throw Unsupported()
            size = info.size
            val w = size.width
            val h = size.height
            if (w !in 1..32768 || h !in 1..32768 || w.toLong() * h > 64_000_000L) throw TooLarge()
            val factor = minOf(1f, maxEdge.toFloat() / maxOf(w, h))
            decoder.setTargetSize((w * factor).roundToInt().coerceAtLeast(1),
                (h * factor).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return Preview(bitmap, size.width, size.height)
    }

    /** The entire frame stays selectable. Only the centered picture paints pixels. */
    fun fit(frame: RectF, width: Int, height: Int): RectF {
        val scale = minOf(frame.width() / width, frame.height() / height)
        val dx = (frame.width() - width * scale) / 2
        val dy = (frame.height() - height * scale) / 2
        return RectF(frame).apply { inset(dx, dy) }
    }
}
