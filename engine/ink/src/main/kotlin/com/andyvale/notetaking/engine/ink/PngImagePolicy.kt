package com.andyvale.notetaking.engine.ink

/** Validate source chunks before invoking a native decoder; compressed ancillary profiles are refused. */
internal object PngImagePolicy {
    data class Bounds(val width:Int,val height:Int)
    fun inspect(bytes:ByteArray):Bounds {
        val signature=byteArrayOf(137.toByte(),80,78,71,13,10,26,10)
        require(bytes.size in 33..12*1024*1024 && signature.indices.all { bytes[it]==signature[it] }) { "The imported PNG is invalid." }
        fun integer(at:Int):Long = ((bytes[at].toLong() and 255) shl 24) or ((bytes[at+1].toLong() and 255) shl 16) or ((bytes[at+2].toLong() and 255) shl 8) or (bytes[at+3].toLong() and 255)
        var offset=8;var count=0;var imageData=false;var dataFinished=false;var ended=false
        var bounds:Bounds?=null;var colorType=-1
        val singleton=HashSet<String>()
        while(offset<bytes.size) {
            require(++count<=10000 && bytes.size-offset>=12) { "The imported PNG exceeds its chunk limit." }
            val length=integer(offset);require(length<=bytes.size-offset-12) { "The imported PNG is truncated." }
            val size=length.toInt();val tag=String(bytes,offset+4,4,Charsets.US_ASCII)
            val crc=java.util.zip.CRC32();crc.update(bytes,offset+4,size+4)
            require(crc.value==integer(offset+8+size)) { "The imported PNG checksum is invalid." }
            if(tag!="IDAT" && imageData)dataFinished=true
            when(tag) {
                "IHDR" -> {
                    require(offset==8 && size==13)
                    val width=integer(offset+8);val height=integer(offset+12)
                    require(width in 1..8192 && height in 1..8192 && width*height<=4L*1024*1024) { "Image dimensions exceed the supported limit." }
                    colorType=bytes[offset+17].toInt() and 255
                    require(bytes[offset+16].toInt()==8 && colorType in setOf(2,6) && bytes[offset+18].toInt()==0 && bytes[offset+19].toInt()==0 && bytes[offset+20].toInt() in 0..1) { "Only 8-bit RGB/RGBA PNG images are supported." }
                    bounds=Bounds(width.toInt(),height.toInt())
                }
                "IDAT" -> { require(bounds!=null && !dataFinished);imageData=true }
                "IEND" -> { require(size==0 && imageData && offset+12==bytes.size);ended=true }
                "bKGD" -> require(!imageData && size==6 && singleton.add(tag))
                "pHYs" -> require(!imageData && size==9 && singleton.add(tag))
                "sRGB" -> require(!imageData && size==1 && singleton.add(tag) && bytes[offset+8].toInt() in 0..3)
                "gAMA" -> require(!imageData && size==4 && singleton.add(tag) && integer(offset+8)>0)
                "cHRM" -> require(!imageData && size==32 && singleton.add(tag))
                "sBIT" -> {
                    require(!imageData && size==(if(colorType==6)4 else 3) && singleton.add(tag))
                    require((0 until size).all { bytes[offset+8+it].toInt() in 1..8 })
                }
                else -> throw IllegalArgumentException("This PNG uses unsupported chunks or compressed profiles. No content was imported.")
            }
            offset+=size+12
        }
        require(ended)
        return requireNotNull(bounds)
    }
}
