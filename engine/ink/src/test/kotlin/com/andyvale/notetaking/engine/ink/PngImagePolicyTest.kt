package com.andyvale.notetaking.engine.ink

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class PngImagePolicyTest {
    private fun image(width:Int=160,height:Int=90,extra:String?=null):ByteArray {
        val result=ByteArrayOutputStream();val out=DataOutputStream(result)
        out.write(byteArrayOf(137.toByte(),80,78,71,13,10,26,10))
        fun chunk(tag:String,bytes:ByteArray) {
            val name=tag.toByteArray(Charsets.US_ASCII);out.writeInt(bytes.size);out.write(name);out.write(bytes)
            val crc=java.util.zip.CRC32();crc.update(name);crc.update(bytes);out.writeInt(crc.value.toInt())
        }
        val header=ByteArrayOutputStream();DataOutputStream(header).use { it.writeInt(width);it.writeInt(height);it.write(byteArrayOf(8,6,0,0,0)) }
        chunk("IHDR",header.toByteArray());if(extra!=null)chunk(extra,ByteArray(32))
        chunk("IDAT",byteArrayOf(1));chunk("IEND",byteArrayOf());return result.toByteArray()
    }
    @Test fun boundsCanBeCheckedWithoutDecodingPixelData() {
        assertEquals(PngImagePolicy.Bounds(160,90),PngImagePolicy.inspect(image()))
    }
    @Test fun oversizedImagesCompressedProfilesUnknownChunksAndBadChecksumsAreRefused() {
        val inputs=listOf(image(8192,8192),image(100000,1),image(extra="iCCP"),image(extra="zTXt"),image(extra="iTXt"),image(extra="ABCD"),image().also { it[29]=(it[29]+1).toByte() },image()+byteArrayOf(0))
        inputs.forEach { bytes -> try { PngImagePolicy.inspect(bytes);fail("Unsafe PNG accepted") } catch (_:IllegalArgumentException) { } }
    }
}
