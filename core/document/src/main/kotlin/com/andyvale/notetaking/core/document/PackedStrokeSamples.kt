package com.andyvale.notetaking.core.document

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Immutable, fixed-width sample view. The owner must keep the backing bytes immutable,
 * including other aliases. Allows private storage to map samples without allocating
 * every point on every page. No Android or vendor types enter the document model.
 */
class PackedStrokeSamples private constructor(
    private val bytes: ByteBuffer,
    private val offset: Int,
    override val size: Int,
) : AbstractList<StrokeSample>(), RandomAccess {
    override fun get(index: Int): StrokeSample {
        if(index !in 0 until size)throw IndexOutOfBoundsException("Sample index out of range")
        val at=offset+index*BYTES_PER_SAMPLE
        val flags=bytes.getInt(at+28)
        return StrokeSample(bytes.getFloat(at),bytes.getFloat(at+4),bytes.getLong(at+8),
            if(flags and 1!=0) bytes.getFloat(at+16) else null,
            if(flags and 2!=0) bytes.getFloat(at+20) else null,
            if(flags and 4!=0) bytes.getFloat(at+24) else null,flags and 8!=0)
    }

    /** Validated once at the storage boundary; subsequent model validation is constant time. */
    fun requireValid() = this

    fun copyEncodedTo(output: java.io.OutputStream) {
        val source=bytes.duplicate().order(ByteOrder.BIG_ENDIAN)
        source.position(offset);source.limit(offset+size*BYTES_PER_SAMPLE)
        val buffer=ByteArray(minOf(65536,source.remaining()))
        while(source.hasRemaining()) {
            val count=minOf(buffer.size,source.remaining());source.get(buffer,0,count);output.write(buffer,0,count)
        }
    }

    companion object {
        const val BYTES_PER_SAMPLE=32
        fun fromImmutableBuffer(source:ByteBuffer,offset:Int,count:Int):PackedStrokeSamples {
            require(count>0 && offset>=0 && offset.toLong()+count.toLong()*BYTES_PER_SAMPLE<=source.limit())
            val bytes=source.asReadOnlyBuffer().order(ByteOrder.BIG_ENDIAN)
            for(i in 0 until count) {
                val at=offset+i*BYTES_PER_SAMPLE;val flags=bytes.getInt(at+28)
                require(flags and 15==flags)
                require(bytes.getFloat(at).isFinite() && bytes.getFloat(at+4).isFinite() && bytes.getLong(at+8)>=0)
                if(flags and 1!=0)require(bytes.getFloat(at+16).let { it.isFinite() && it>=0 })
                if(flags and 2!=0)require(bytes.getFloat(at+20).isFinite())
                if(flags and 4!=0)require(bytes.getFloat(at+24).isFinite())
            }
            return PackedStrokeSamples(bytes,offset,count)
        }
    }
}
