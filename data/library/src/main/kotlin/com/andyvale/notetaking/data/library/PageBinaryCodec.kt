package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlinx.serialization.Serializable

@Serializable
internal data class PageBlob(val sha256:String,val bytes:Long)

/** Versioned application-owned page records; sample fields retain their original bits. */
internal object PageBinaryCodec {
    private const val MAGIC=0x4E544950 // NTIP
    private const val VERSION=2
    const val MAX_PAGE_BYTES=256L*1024*1024

    fun write(file:File,layers:List<NoteLayer>):PageBlob {
        val digest=MessageDigest.getInstance("SHA-256")
        FileOutputStream(file).use { raw ->
            val bounded=object:FilterOutputStream(raw) {
                var written=0L
                override fun write(b:Int) { if(++written>MAX_PAGE_BYTES)throw StorageLimitException("A single page exceeds the supported 256 MiB size. Use Undo or remove ink to reduce it.");out.write(b) }
                override fun write(b:ByteArray,off:Int,len:Int) { written+=len;if(written>MAX_PAGE_BYTES)throw StorageLimitException("A single page exceeds the supported 256 MiB size. Use Undo or remove ink to reduce it.");out.write(b,off,len) }
            }
            val output=DataOutputStream(BufferedOutputStream(java.security.DigestOutputStream(bounded,digest)))
            output.writeInt(MAGIC);output.writeInt(VERSION);output.writeInt(layers.size)
            layers.forEach { layer ->
                output.writeUTF(layer.id);output.writeInt(layer.elements.size)
                layer.elements.forEach { element -> when(element) {
                    is DocumentElement.InkStroke -> {
                        element.requireValid()
                        output.writeUTF(element.id);output.writeInt(0) // pressure pen, format v1
                        output.writeLong(element.brush.colorArgb);output.writeFloat(element.brush.sizePoints)
                        output.writeFloat(element.brush.epsilonPoints);output.writeLong(element.captureOrder)
                        output.writeInt(element.samples.size)
                        val samples=element.samples
                        if(samples is PackedStrokeSamples) samples.copyEncodedTo(output)
                        else samples.forEach { sample ->
                            output.writeFloat(sample.xPoints);output.writeFloat(sample.yPoints);output.writeLong(sample.elapsedTimeMillis)
                            output.writeFloat(sample.pressure ?: 0f);output.writeFloat(sample.tiltRadians ?: 0f);output.writeFloat(sample.orientationRadians ?: 0f)
                            output.writeInt((if(sample.pressure!=null)1 else 0) or (if(sample.tiltRadians!=null)2 else 0) or
                                (if(sample.orientationRadians!=null)4 else 0) or (if(sample.isInterpolated)8 else 0))
                        }
                    }
                    is DocumentElement.TextElement -> {
                        element.requireValid()
                        output.writeUTF(element.id); output.writeInt(1)
                        val body=element.text.encodeToByteArray()
                        output.writeInt(body.size); output.write(body)
                        output.writeInt(element.style.font.ordinal); output.writeFloat(element.style.sizePoints)
                        output.writeLong(element.style.colorArgb); output.writeBoolean(element.style.bold); output.writeBoolean(element.style.italic)
                        output.writeFloat(element.xPoints); output.writeFloat(element.yPoints)
                        output.writeFloat(element.widthPoints); output.writeFloat(element.heightPoints); output.writeInt(element.layoutVersion)
                    }
                } }
            }
            output.flush();raw.fd.sync()
        }
        return PageBlob(digest.digest().hex(),file.length())
    }

    fun verify(file:File,blob:PageBlob) {
        require(blob.sha256.matches(Regex("[a-f0-9]{64}")))
        check(blob.bytes in 12..MAX_PAGE_BYTES && file.length()==blob.bytes) { "Saved page size is invalid." }
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer=ByteArray(65536)
            while(true) { val count=stream.read(buffer);if(count<0)break;digest.update(buffer,0,count) }
        }
        check(digest.digest().hex()==blob.sha256) { "Saved page checksum is invalid." }
    }

    fun read(file:File,blob:PageBlob):List<NoteLayer> {
        verify(file,blob)
        val buffer=FileInputStream(file).use { it.channel.map(FileChannel.MapMode.READ_ONLY,0,blob.bytes).order(ByteOrder.BIG_ENDIAN) }
        check(buffer.int==MAGIC) { "Invalid saved page record." }
        val version=buffer.int
        if(version !in 1..VERSION)throw UnsupportedStorageVersionException("Unsupported saved page record.")
        fun text():String {
            val length=buffer.short.toInt() and 65535
            check(length<=buffer.remaining())
            val encoded=ByteArray(length+2);encoded[0]=(length ushr 8).toByte();encoded[1]=length.toByte();buffer.get(encoded,2,length)
            return DataInputStream(ByteArrayInputStream(encoded)).readUTF()
        }
        val count=buffer.int;check(count in 1..10000 && count<=buffer.remaining()/6)
        val layers=ArrayList<NoteLayer>(count)
        repeat(count) {
            val id=text();val elements=buffer.int;check(elements>=0 && elements<=buffer.remaining()/40)
            val strokes=ArrayList<DocumentElement>(elements)
            repeat(elements) {
                val strokeId=text(); val tag=buffer.int
                if(tag==1 && version>=2) {
                    val length=buffer.int; check(length in 1..TextLimits.MAX_CHARACTERS*4 && length<=buffer.remaining())
                    val bytes=ByteArray(length);buffer.get(bytes)
                    val font=buffer.int; check(font in TextFont.entries.indices)
                    val style=TextStyle(TextFont.entries[font],buffer.float,buffer.long,buffer.get().toInt()!=0,buffer.get().toInt()!=0)
                    strokes+=DocumentElement.TextElement(strokeId,bytes.decodeToString(throwOnInvalidSequence=true),style,
                        buffer.float,buffer.float,buffer.float,buffer.float,buffer.int).requireValid()
                    return@repeat
                }
                if(tag!=0)throw UnsupportedStorageVersionException("Unsupported saved element record.")
                val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,buffer.long,buffer.float,buffer.float)
                val captureOrder=buffer.long;val points=buffer.int;val start=buffer.position()
                val samples=PackedStrokeSamples.fromImmutableBuffer(buffer,start,points)
                buffer.position(start+points*PackedStrokeSamples.BYTES_PER_SAMPLE)
                strokes+=DocumentElement.InkStroke(strokeId,brush,samples,captureOrder).requireValid()
            }
            layers+=NoteLayer(id,strokes)
        }
        check(!buffer.hasRemaining())
        return layers
    }
    private fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
}

internal class StorageLimitException(message:String):java.io.IOException(message)
