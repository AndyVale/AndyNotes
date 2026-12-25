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
    private const val VERSION=10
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
                output.writeUTF(layer.id);output.writeBoolean(layer.name!=null);layer.name?.let(output::writeUTF);output.writeInt(layer.elements.size)
                layer.elements.forEach { element -> when(element) {
                    is DocumentElement.NativeGraphic -> {
                        element.requireValid()
                        output.writeUTF(element.id);output.writeInt(3)
                        output.writeFloat(element.xPoints);output.writeFloat(element.yPoints)
                        output.writeFloat(element.widthPoints);output.writeFloat(element.heightPoints)
                        output.writeInt(element.kind.ordinal)
                        val asset=(element.rectangle?.let { kotlinx.serialization.json.Json.encodeToString(it) } ?: element.encodedAsset).encodeToByteArray();output.writeInt(asset.size);output.write(asset)
                        output.writeBoolean(element.source!=null)
                        element.source?.let { val text=it.encodeToByteArray();output.writeInt(text.size);output.write(text) }
                    }
                    is DocumentElement.NativeStroke -> {
                        element.requireValid()
                        output.writeUTF(element.id);output.writeInt(2)
                        output.writeLong(element.colorArgb);output.writeBoolean(element.highlighter)
                        output.writeFloat(element.baseWidth);output.writeInt(element.segmentWidths.size)
                        element.segmentWidths.forEach(output::writeFloat)
                        output.writeInt(element.points.size)
                        element.points.forEach { output.writeFloat(it.x);output.writeFloat(it.y) }
                        output.writeInt(element.pattern.style.ordinal)
                        output.writeFloat(element.pattern.markPoints);output.writeFloat(element.pattern.gapPoints);output.writeFloat(element.pattern.phasePoints)
                        output.writeBoolean(element.sourceInk!=null)
                        element.sourceInk?.let {
                            val source=kotlinx.serialization.json.Json.encodeToString(it).encodeToByteArray()
                            output.writeInt(source.size);output.write(source)
                        }
                        output.writeInt(element.pathBreaks.size);element.pathBreaks.forEach(output::writeInt)
                        output.writeBoolean(element.recognition!=null)
                        element.recognition?.let {
                            val record=kotlinx.serialization.json.Json.encodeToString(it).encodeToByteArray()
                            output.writeInt(record.size);output.write(record)
                        }
                    }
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
                        output.writeFloat(element.minimumHeightPoints);output.writeLong(element.backgroundArgb)
                        output.writeInt(element.contentType.ordinal);output.writeInt(element.rendererVersion)
                        output.writeInt(element.fontSizes.size)
                        element.fontSizes.forEach { output.writeInt(it.start);output.writeInt(it.end);output.writeFloat(it.sizePoints) }
                        output.writeBoolean(element.paintedBounds!=null)
                        element.paintedBounds?.let { output.writeFloat(it.left);output.writeFloat(it.top);output.writeFloat(it.right);output.writeFloat(it.bottom) }
                        output.writeBoolean(element.nativeLayout)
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
            val id=text();val name=if(version>=5 && buffer.get().toInt()!=0)text() else null
            val elements=buffer.int;check(elements>=0 && elements<=buffer.remaining()/32)
            val strokes=ArrayList<DocumentElement>(elements)
            repeat(elements) {
                val strokeId=text(); val tag=buffer.int
                if(tag==3 && version>=5) {
                    val x=buffer.float;val y=buffer.float;val width=buffer.float;val height=buffer.float
                    val kind=buffer.int;check(kind in NativeGraphicKind.entries.indices)
                    fun field(max:Int):String {
                        val length=buffer.int;check(length in 0..max && length<=buffer.remaining())
                        val bytes=ByteArray(length);buffer.get(bytes);return bytes.decodeToString(throwOnInvalidSequence=true)
                    }
                    val asset=field(16*1024*1024)
                    val source=if(buffer.get().toInt()!=0)field(65536*4) else null
                    val rectangle=if(NativeGraphicKind.entries[kind]==NativeGraphicKind.FILLED_RECTANGLE) {
                        check(version>=9);kotlinx.serialization.json.Json.decodeFromString<NativeRectangleStyle>(asset)
                    } else null
                    strokes+=DocumentElement.NativeGraphic(strokeId,x,y,width,height,NativeGraphicKind.entries[kind],if(rectangle==null)asset else "",source,rectangle).requireValid()
                    return@repeat
                }
                if(tag==2 && version>=5) {
                    val color=buffer.long;val highlighter=buffer.get().toInt()!=0;val base=buffer.float
                    val count=buffer.int;check(count in 0..999999 && count<=buffer.remaining()/4)
                    val widths=List(count) { buffer.float }
                    val points=buffer.int;check(points in 2..1000000 && points<=buffer.remaining()/8)
                    val positions=List(points) { NativePoint(buffer.float,buffer.float) }
                    val pattern=if(version>=6) {
                        val style=buffer.int;check(style in LineStyle.entries.indices)
                        StrokePattern(LineStyle.entries[style],buffer.float,buffer.float,buffer.float)
                    } else StrokePattern()
                    val source=if(version>=6 && buffer.get().toInt()!=0) {
                        val bytes=buffer.int;check(bytes in 1..MAX_PAGE_BYTES && bytes<=buffer.remaining())
                        val encoded=ByteArray(bytes);buffer.get(encoded)
                        kotlinx.serialization.json.Json.decodeFromString<DocumentElement.InkStroke>(encoded.decodeToString())
                    } else null
                    val pathBreaks=if(version>=7) {
                        val count=buffer.int;check(count in 0..points/2 && count<=buffer.remaining()/4)
                        List(count) { buffer.int }
                    } else emptyList()
                    val recognition=if(version>=7 && buffer.get().toInt()!=0) {
                        val bytes=buffer.int;check(bytes in 1..MAX_PAGE_BYTES && bytes<=buffer.remaining())
                        val encoded=ByteArray(bytes);buffer.get(encoded)
                        kotlinx.serialization.json.Json.decodeFromString<RecognizedInk>(encoded.decodeToString())
                    } else null
                    strokes+=DocumentElement.NativeStroke(strokeId,positions,base,widths,color,highlighter,pattern,source,recognition,pathBreaks).requireValid()
                    return@repeat
                }
                if(tag==1 && version>=2) {
                    val length=buffer.int; check(length in 1..TextLimits.MAX_CHARACTERS*4 && length<=buffer.remaining())
                    val bytes=ByteArray(length);buffer.get(bytes)
                    val font=buffer.int; check(font in TextFont.entries.indices)
                    val style=TextStyle(TextFont.entries[font],buffer.float,buffer.long,buffer.get().toInt()!=0,buffer.get().toInt()!=0)
                    val x=buffer.float;val y=buffer.float;val width=buffer.float;val height=buffer.float;val layout=buffer.int
                    val minimum=if(version>=3)buffer.float else height
                    val background=if(version>=3)buffer.long else 0L
                    var type=TextContentType.PLAIN;var renderer=1;var sizes=emptyList<TextSizeRange>();var painted:TextPaintedBounds?=null
                    if(version>=4) {
                        val code=buffer.int
                        if(code !in TextContentType.entries.indices)throw UnsupportedStorageVersionException("Unsupported text content type.")
                        type=TextContentType.entries[code];renderer=buffer.int
                        if(renderer!=1)throw UnsupportedStorageVersionException("Unsupported text renderer version.")
                        val ranges=buffer.int;check(ranges in 0..4096 && ranges<=buffer.remaining()/12)
                        sizes=List(ranges) { TextSizeRange(buffer.int,buffer.int,buffer.float) }
                        if(buffer.get().toInt()!=0)painted=TextPaintedBounds(buffer.float,buffer.float,buffer.float,buffer.float)
                    }
                    val native=version>=5 && buffer.get().toInt()!=0
                    strokes+=DocumentElement.TextElement(strokeId,bytes.decodeToString(throwOnInvalidSequence=true),style,
                        x,y,width,height,layout,minimum,background,type,renderer,sizes,painted,native).requireValid()
                    return@repeat
                }
                if(tag!=0)throw UnsupportedStorageVersionException("Unsupported saved element record.")
                val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,buffer.long,buffer.float,buffer.float)
                val captureOrder=buffer.long;val points=buffer.int;val start=buffer.position()
                val samples=PackedStrokeSamples.fromImmutableBuffer(buffer,start,points)
                buffer.position(start+points*PackedStrokeSamples.BYTES_PER_SAMPLE)
                strokes+=DocumentElement.InkStroke(strokeId,brush,samples,captureOrder).requireValid()
            }
            layers+=NoteLayer(id,strokes,name)
        }
        check(!buffer.hasRemaining())
        return layers
    }
    private fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
}

internal class StorageLimitException(message:String):java.io.IOException(message)
