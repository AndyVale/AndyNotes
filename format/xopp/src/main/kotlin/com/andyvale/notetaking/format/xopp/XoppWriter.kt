package com.andyvale.notetaking.format.xopp

import java.io.OutputStream
import java.io.FilterOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import java.math.BigDecimal

/** Bounded native gzip/XML serialization. Caller owns the destination; no paths or provider access. */
internal class XoppWriter(private val limits:XoppLimits) {
    fun write(document:XoppDocument,output:OutputStream,active:()->Unit) {
        require(document.pages.size in 1..limits.pages)
        var objects=0;var samples=0L;var layers=0;var assets=0L
        val compressed=object:FilterOutputStream(output) {
            var bytes=0L
            override fun write(b:Int) { check(++bytes<=limits.compressedBytes);out.write(b) }
            override fun write(b:ByteArray,off:Int,len:Int) { bytes+=len;check(bytes<=limits.compressedBytes);out.write(b,off,len) }
            override fun close() { flush() }
        }
        val gzip=GZIPOutputStream(compressed)
        var xmlBytes=0L
        fun raw(text:String) { active();val bytes=text.toByteArray(Charsets.UTF_8);xmlBytes+=bytes.size;require(xmlBytes<=limits.decompressedBytes);gzip.write(bytes) }
        fun escape(text:String):String {
            require(text.length<=limits.objectCharacters)
            var i=0
            while(i<text.length) {
                val c=text[i]
                require(c=='\t' || c=='\n' || c=='\r' || c.code in 0x20..0xd7ff || c.code in 0xe000..0xfffd ||
                    (c.isHighSurrogate() && i+1<text.length && text[++i].isLowSurrogate())) { "Invalid XML text." }
                i++
            }
            return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("\r","&#13;").replace("\n","&#10;").replace("\t","&#9;")
        }
        fun number(value:Float):String { require(value.isFinite() && kotlin.math.abs(value)<=100000);return BigDecimal(value.toString()).stripTrailingZeros().toPlainString() }
        fun positive(value:Float):String { require(value>0);return number(value) }
        fun color(value:String):String { require(value.matches(Regex("#[0-9a-fA-F]{8}")));return value.lowercase() }
        fun attr(name:String,value:String) { raw(" $name=\"${escape(value)}\"") }
        fun bounds(b:XoppBounds) { require(b.right>b.left && b.bottom>b.top);attr("left",number(b.left));attr("top",number(b.top));attr("right",number(b.right));attr("bottom",number(b.bottom)) }
        try {
            raw("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<xournal creator=\"NoteTaking\" fileversion=\"4\">\n")
            var pdfReference:Pair<String,Boolean>?=null
            for(page in document.pages) {
                raw("<page");attr("width",positive(page.width));attr("height",positive(page.height));raw(">\n<background")
                when(val b=page.background) {
                    is XoppBackground.Paper -> { require(b.style in setOf("plain","lined","ruled","graph","dotted"));attr("type","solid");attr("color",color(b.rgba));attr("style",b.style) }
                    is XoppBackground.Pdf -> { require(b.page>=0 && b.filename.matches(Regex("[A-Za-z0-9_.-]+")) && b.filename!="..")
                        attr("type","pdf")
                        val reference=b.filename to b.attached
                        if(pdfReference==null) {
                            pdfReference=reference;attr("domain",if(b.attached)"attach" else "absolute");attr("filename",b.filename)
                        } else require(pdfReference==reference) { "Xournal++ supports one shared PDF background dependency." }
                        attr("pageno",(b.page+1).toString()) }
                }
                raw("/>\n")
                require(page.layers.isNotEmpty())
                for(layer in page.layers) {
                    require(++layers<=limits.layers);raw("<layer");layer.name?.let { require(it.length<=1024);attr("name",it) };raw(">\n")
                    for(element in layer.elements) {
                        require(++objects<=limits.objects);active()
                        when(element) {
                            is XoppElement.Rectangle -> {
                                require(element.fillOpacity in 0..255 && element.strokeWidth>=0)
                                val b=element.bounds;require(b.right>b.left && b.bottom>b.top)
                                raw("<stroke");attr("tool","pen");attr("color",color(element.rgba));attr("width",number(element.strokeWidth));attr("fill",element.fillOpacity.toString())
                                raw(">");raw(listOf(b.left,b.top,b.right,b.top,b.right,b.bottom,b.left,b.bottom,b.left,b.top).joinToString(" ") { number(it) });raw("</stroke>\n")
                            }
                            is XoppElement.Stroke -> {
                                require(element.points.size>=2);samples+=element.points.size;require(samples<=limits.samples)
                                require(element.segmentWidths.isEmpty() || element.segmentWidths.size==element.points.size-1)
                                raw("<stroke");attr("tool",if(element.highlighter)"highlighter" else "pen");attr("color",color(element.rgba));attr("capStyle","round")
                                attr("width",(listOf(element.baseWidth)+element.segmentWidths).joinToString(" ") { positive(it) })
                                if(element.dashes.isNotEmpty()) {
                                    require(element.dashes.size==2 && element.dashes.all { it>0 && it.isFinite() })
                                    attr("style",when(element.dashes) { listOf(6f,3f)->"dash";listOf(.5f,3f)->"dot";else->"cust: ${number(element.dashes[0])} ${number(element.dashes[1])}" })
                                }
                                raw(">");element.points.forEachIndexed { i,p->if(i>0)raw(" ");raw(number(p.x)+" "+number(p.y)) };raw("</stroke>\n")
                            }
                            is XoppElement.Text -> { raw("<text");attr("font",element.font);attr("size",positive(element.size));attr("x",number(element.x));attr("y",number(element.y));attr("color",color(element.rgba));raw(">${escape(element.text)}</text>\n") }
                            is XoppElement.Image -> { assets+=element.encoded.size;require(element.encoded.size<=limits.decodedAssetBytes && assets<=limits.totalDecodedAssetBytes);raw("<image");bounds(element.bounds);raw(">${Base64.getEncoder().encodeToString(element.encoded)}</image>\n") }
                            is XoppElement.Formula -> { assets+=element.encoded.size;require(element.encoded.size<=limits.decodedAssetBytes && assets<=limits.totalDecodedAssetBytes);raw("<teximage");bounds(element.bounds);attr("text",element.source);raw(">${Base64.getEncoder().encodeToString(element.encoded)}</teximage>\n") }
                        }
                    }
                    raw("</layer>\n")
                }
                raw("</page>\n")
            }
            raw("</xournal>\n");gzip.finish();gzip.flush()
        } finally { gzip.close() }
    }
}
