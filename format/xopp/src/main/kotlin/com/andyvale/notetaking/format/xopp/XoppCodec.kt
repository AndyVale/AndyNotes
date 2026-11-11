package com.andyvale.notetaking.format.xopp

import java.io.FilterInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import com.andyvale.notetaking.format.xopp.XoppRejected.Reason

/**
 * Ordinary gzip/XML reader. Owns no paths, providers, threads, or document publication.
 * Caller runs off the input thread and supplies cancellation; input is always closed.
 * Unknown content is refused as a whole, never silently flattened or discarded.
 */
class XoppCodec(private val limits: XoppLimits = XoppLimits(), private val nanoTime: () -> Long = System::nanoTime) {
    fun write(document:XoppDocument,output:java.io.OutputStream,checkCancellation:()->Unit = {}) = XoppWriter(limits).write(document,output,checkCancellation)

    fun read(input: InputStream, checkCancellation: () -> Unit = {}): XoppDocument {
        val started = nanoTime()
        fun active() {
            checkCancellation()
            if (nanoTime() - started > limits.milliseconds * 1000000L) reject(Reason.LIMIT)
        }
        try {
            input.use { raw ->
                val compressed = bounded(raw, limits.compressedBytes, ::active)
                val signature = PushbackInputStream(compressed, 2)
                val first = signature.read(); val second = signature.read()
                if (first != 0x1f || second != 0x8b) reject(Reason.FORMAT)
                signature.unread(byteArrayOf(first.toByte(), second.toByte()))
                GZIPInputStream(signature, 16384).use { gzip ->
                    val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true; isValidating = false }
                        .newSAXParser().xmlReader
                    // Fail closed if a parser cannot establish the external-entity boundary.
                    reader.setFeature("http://xml.org/sax/features/external-general-entities", false)
                    reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                    val handler = Handler(limits, ::active)
                    reader.contentHandler = handler
                    reader.errorHandler = handler
                    reader.entityResolver = handler
                    reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
                    reader.parse(InputSource(bounded(gzip, limits.decompressedBytes, ::active)))
                    active()
                    return handler.result()
                }
            }
        } catch (error: XoppRejected) { throw error }
        catch (error: java.util.concurrent.CancellationException) { throw error }
        catch (error: SAXException) {
            var cause: Throwable? = error
            while (cause != null) {
                if (cause is XoppRejected) throw cause
                if (cause is java.util.concurrent.CancellationException) throw cause
                cause = cause.cause
            }
            throw XoppRejected(Reason.INVALID)
        } catch (_: IllegalArgumentException) { throw XoppRejected(Reason.INVALID) }
        catch (_: java.io.IOException) { throw XoppRejected(Reason.INVALID) }
    }

    private class Handler(val limits: XoppLimits, val active: () -> Unit) : DefaultHandler2() {
        private val stack = ArrayList<String>()
        private val pages = ArrayList<XoppPage>()
        private var layers = ArrayList<XoppLayer>()
        private var elements = ArrayList<XoppElement>()
        private var background: XoppBackground? = null
        private var pageAttributes = emptyMap<String,String>()
        private var attributes = emptyMap<String,String>()
        private var layerName: String? = null
        private var body = StringBuilder()
        private var pdf: Pair<String,Boolean>? = null
        private var layerCount = 0
        private var objectCount = 0
        private var sampleCount = 0
        private var assetBytes = 0L
        private var rootFinished = false
        override fun startDTD(name: String?, publicId: String?, systemId: String?) = reject(Reason.UNSUPPORTED)
        override fun startPrefixMapping(prefix: String?, uri: String?) = reject(Reason.UNSUPPORTED)
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = reject(Reason.REFERENCE)
        override fun skippedEntity(name: String?) = reject(Reason.UNSUPPORTED)
        override fun processingInstruction(target: String?, data: String?) = reject(Reason.UNSUPPORTED)
        override fun error(exception: org.xml.sax.SAXParseException) { throw exception }
        override fun fatalError(exception: org.xml.sax.SAXParseException) { throw exception }
        override fun startElement(uri: String, localName: String, qName: String, values: Attributes) {
            active()
            if (uri.isNotEmpty() || localName != qName || stack.size >= 4 || values.length > 12) reject(Reason.UNSUPPORTED)
            val parent = stack.lastOrNull()
            val allowed = when (qName) {
                "xournal" -> { if (parent != null || rootFinished) reject(Reason.INVALID); setOf("creator", "fileversion") }
                "title", "preview" -> { if (parent != "xournal") reject(Reason.UNSUPPORTED); emptySet() }
                "page" -> { if (parent != "xournal") reject(Reason.INVALID); setOf("width", "height") }
                "background" -> { if (parent != "page") reject(Reason.INVALID); setOf("type", "color", "style", "domain", "filename", "pageno") }
                "layer" -> { if (parent != "page") reject(Reason.INVALID); setOf("name") }
                "stroke" -> { if (parent != "layer") reject(Reason.INVALID); setOf("tool", "color", "width", "capStyle", "style", "fill") }
                "text" -> { if (parent != "layer") reject(Reason.INVALID); setOf("font", "size", "x", "y", "color") }
                "image" -> { if (parent != "layer") reject(Reason.INVALID); setOf("left", "top", "right", "bottom") }
                "teximage" -> { if (parent != "layer") reject(Reason.INVALID); setOf("left", "top", "right", "bottom", "text") }
                else -> reject(Reason.UNSUPPORTED)
            }
            val attrs = (0 until values.length).associate { i ->
                if (values.getURI(i).isNotEmpty() || values.getQName(i) !in allowed) reject(Reason.UNSUPPORTED)
                if (values.getValue(i).length > if (qName == "stroke" && values.getQName(i) == "width") limits.objectCharacters else 65536) reject(Reason.LIMIT)
                values.getQName(i) to values.getValue(i)
            }
            when (qName) {
                "xournal" -> if (attrs["fileversion"] != "4") reject(Reason.UNSUPPORTED)
                "page" -> {
                    if (pages.size >= limits.pages) reject(Reason.LIMIT)
                    pageAttributes = attrs; positive(attrs.required("width")); positive(attrs.required("height"))
                    layers = ArrayList(); background = null
                }
                "background" -> {
                    if (background != null || layers.isNotEmpty()) reject(Reason.INVALID)
                    background = background(attrs)
                }
                "layer" -> {
                    if (++layerCount > limits.layers) reject(Reason.LIMIT)
                    layerName = attrs["name"]; elements = ArrayList()
                }
                "stroke", "text", "image", "teximage" -> {
                    if (++objectCount > limits.objects) reject(Reason.LIMIT)
                    attributes = attrs
                }
            }
            body = StringBuilder(); stack.add(qName)
        }
        override fun characters(ch: CharArray, start: Int, length: Int) {
            active()
            if (body.length.toLong() + length > limits.objectCharacters) reject(Reason.LIMIT)
            if (stack.lastOrNull() in setOf("stroke", "text", "image", "teximage")) body.append(ch,start,length)
            else if (stack.lastOrNull() in setOf("preview", "title")) body.append(ch,start,length)
            else for (i in start until start + length) if (!ch[i].isWhitespace()) reject(Reason.INVALID)
        }
        override fun endElement(uri: String, localName: String, qName: String) {
            active()
            if (stack.lastOrNull() != qName) reject(Reason.INVALID)
            when (qName) {
                "stroke" -> elements.add(stroke(attributes,body.toString()))
                "text" -> {
                    val font = attributes.required("font")
                    if (font !in FONTS) reject(Reason.FONT)
                    val text = body.toString()
                    if (text.isEmpty() || text.length > 65536) reject(Reason.LIMIT)
                    val rgba=color(attributes.required("color"))
                    if(rgba.takeLast(2)!="ff")reject(Reason.UNSUPPORTED)
                    elements.add(XoppElement.Text(text,font,positive(attributes.required("size")),number(attributes.required("x")),number(attributes.required("y")),rgba))
                }
                "image", "teximage" -> {
                    val bounds = bounds(attributes)
                    val bytes = decode(body.toString())
                    if (qName == "image") {
                        if (!bytes.startsWith(PNG)) reject(Reason.INVALID)
                        elements.add(XoppElement.Image(bounds,bytes))
                    } else {
                        // PNG cache support awaits an actual desktop fixture. Refuse instead of pretending validation.
                        if (!bytes.startsWith(PDF)) reject(Reason.UNSUPPORTED)
                        elements.add(XoppElement.Formula(attributes.required("text"),bounds,bytes))
                    }
                }
                "layer" -> layers.add(XoppLayer(layerName,elements.toList()))
                "page" -> {
                    if (layers.isEmpty()) reject(Reason.INVALID)
                    pages.add(XoppPage(positive(pageAttributes.required("width")),positive(pageAttributes.required("height")),background ?: reject(Reason.INVALID),layers.toList()))
                }
                "xournal" -> rootFinished = true
            }
            stack.removeAt(stack.lastIndex); body = StringBuilder()
        }
        private fun background(a: Map<String,String>): XoppBackground = when (a.required("type")) {
            "solid" -> {
                if (a.keys.any { it !in setOf("type","color","style") }) reject(Reason.UNSUPPORTED)
                val style = a.required("style")
                if (style !in setOf("plain","lined","ruled","graph","dotted")) reject(Reason.UNSUPPORTED)
                val rgba=color(a.required("color"))
                if(rgba.takeLast(2)!="ff")reject(Reason.UNSUPPORTED)
                XoppBackground.Paper(rgba,style)
            }
            "pdf" -> {
                if (a.keys.any { it !in setOf("type","domain","filename","pageno") }) reject(Reason.UNSUPPORTED)
                val name = a["filename"]
                if (name != null) {
                    if (pdf != null || a["domain"] !in setOf("absolute","attach")) reject(Reason.REFERENCE)
                    safeName(name); pdf = name to (a["domain"] == "attach")
                } else if (a.containsKey("domain")) reject(Reason.REFERENCE)
                val source = pdf ?: reject(Reason.REFERENCE)
                val page = a.required("pageno").toIntOrNull() ?: reject(Reason.INVALID)
                if (page !in 1..limits.pages) reject(Reason.LIMIT)
                XoppBackground.Pdf(source.first,source.second,page-1)
            }
            else -> reject(Reason.UNSUPPORTED)
        }
        private fun stroke(a: Map<String,String>, content: String): XoppElement {
            if(a["fill"]!=null) {
                if(a["tool"]!="pen" || a["style"]!=null || (a["capStyle"] ?: "round")!="round")reject(Reason.UNSUPPORTED)
                val fill=a.required("fill").toIntOrNull() ?: reject(Reason.INVALID);if(fill !in 0..255)reject(Reason.INVALID)
                val width=a.required("width").toFloatOrNull() ?: reject(Reason.INVALID);if(!width.isFinite() || width !in 0f..100000f)reject(Reason.INVALID)
                val p=numbers(content,false);if(p.size!=10 || p[0]!=p[8] || p[1]!=p[9])reject(Reason.UNSUPPORTED)
                val xs=p.filterIndexed { i,_->i%2==0 }.distinct();val ys=p.filterIndexed { i,_->i%2==1 }.distinct()
                if(xs.size!=2 || ys.size!=2 || p.chunked(2).take(4).distinct().size!=4 || (0..3).any { i->val j=(i+1)%4;p[i*2]!=p[j*2] && p[i*2+1]!=p[j*2+1] })reject(Reason.UNSUPPORTED)
                sampleCount+=5;if(sampleCount>limits.samples)reject(Reason.LIMIT)
                val rgba=color(a.required("color"));if(!rgba.endsWith("ff"))reject(Reason.UNSUPPORTED)
                return XoppElement.Rectangle(XoppBounds(xs.min(),ys.min(),xs.max(),ys.max()),rgba,fill,width)
            }
            val tool = a.required("tool")
            if (tool !in setOf("pen","highlighter") || (a["capStyle"] ?: "round") != "round") reject(Reason.UNSUPPORTED)
            val dashes=when(val style=a["style"]) {
                null -> emptyList()
                "dash" -> listOf(6f,3f)
                "dot" -> listOf(0.5f,3f)
                else -> {
                    if(!style.startsWith("cust: ") || style.length>128)reject(Reason.UNSUPPORTED)
                    val values=numbers(style.removePrefix("cust: "),true)
                    if(values.size!=2 || values.any { it>100000f } ||
                        // The native writer rounds both custom intervals to two decimals.
                        (kotlin.math.abs(values[0]-2f*values[1])>0.0151f && kotlin.math.abs(values[0]-values[1]/6f)>0.00585f))reject(Reason.UNSUPPORTED)
                    values
                }
            }
            if(tool=="highlighter" && dashes.isNotEmpty())reject(Reason.UNSUPPORTED)
            val rgba = color(a.required("color"))
            if (rgba.takeLast(2) != if (tool == "highlighter") "7f" else "ff") reject(Reason.UNSUPPORTED)
            val widths = numbers(a.required("width"),true)
            val coordinates = numbers(content,false)
            if (coordinates.size < 4 || coordinates.size % 2 != 0) reject(Reason.INVALID)
            val count = coordinates.size / 2
            sampleCount += count
            if (sampleCount > limits.samples) reject(Reason.LIMIT)
            if (widths.size != 1 && widths.size != count) reject(Reason.INVALID)
            return XoppElement.Stroke(tool == "highlighter",rgba,widths.first(),widths.drop(1),coordinates.chunked(2).map { XoppPoint(it[0],it[1]) },dashes)
        }
        private fun numbers(content: String, positive: Boolean): List<Float> {
            val result = ArrayList<Float>()
            // Scan without allocating a potentially huge split/token array.
            var start = -1
            for (i in 0..content.length) {
                if (i < content.length && !content[i].isWhitespace()) { if (start < 0) start = i }
                else if (start >= 0) {
                    if (i-start > 64 || result.size >= limits.samples * 2) reject(Reason.LIMIT)
                    active(); val n = number(content.substring(start,i)); if (positive && n <= 0) reject(Reason.INVALID)
                    result.add(n); start = -1
                }
            }
            if (result.isEmpty()) reject(Reason.INVALID)
            return result
        }
        private fun decode(content: String): ByteArray {
            if (content.length.toLong() * 3 / 4 > limits.decodedAssetBytes) reject(Reason.LIMIT)
            // Only base64 whitespace is permitted; MIME decoder would silently skip arbitrary characters.
            val encoded = content.filterNot { it == ' ' || it == '\n' || it == '\r' || it == '\t' }
            val bytes = try { Base64.getDecoder().decode(encoded) } catch (_: IllegalArgumentException) { reject(Reason.INVALID) }
            assetBytes += bytes.size
            if (bytes.isEmpty() || bytes.size > limits.decodedAssetBytes || assetBytes > limits.totalDecodedAssetBytes) reject(Reason.LIMIT)
            return bytes
        }
        fun result(): XoppDocument {
            if (!rootFinished || pages.isEmpty() || stack.isNotEmpty()) reject(Reason.INVALID)
            return XoppDocument(pages.toList())
        }
    }
    companion object {
        private val PNG = byteArrayOf(137.toByte(),80,78,71,13,10,26,10)
        private val PDF = "%PDF-".toByteArray(Charsets.US_ASCII)
        private val FONTS = listOf("DejaVu Sans","DejaVu Serif","DejaVu Sans Mono").flatMap { family -> listOf(""," Italic"," Bold"," Bold Italic").map { family+it } }.toSet()
        private fun reject(reason: Reason): Nothing = throw XoppRejected(reason)
        private fun Map<String,String>.required(key: String) = get(key) ?: reject(Reason.INVALID)
        private fun number(s: String): Float = s.toFloatOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 100000f } ?: reject(Reason.INVALID)
        private fun positive(s: String): Float = number(s).takeIf { it > 0 } ?: reject(Reason.INVALID)
        private fun color(s: String): String = s.lowercase().takeIf { it.matches(Regex("#[0-9a-f]{8}")) } ?: reject(Reason.UNSUPPORTED)
        private fun bounds(a: Map<String,String>): XoppBounds {
            val l=number(a.required("left")); val t=number(a.required("top")); val r=number(a.required("right")); val b=number(a.required("bottom"))
            if (r<=l || b<=t) reject(Reason.INVALID)
            return XoppBounds(l,t,r,b)
        }
        private fun safeName(s: String) {
            if (s.length !in 1..255 || s in setOf(".","..") || s.any { it=='/' || it=='\\' || it==':' || it=='\u0000' || it.isISOControl() }) reject(Reason.REFERENCE)
        }
        private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
        private fun bounded(input: InputStream, maximum: Long, active: () -> Unit): InputStream = object: FilterInputStream(input) {
            var count = 0L
            fun account(n: Int): Int { active(); if (n>0) { count+=n; if (count>maximum) reject(Reason.LIMIT) }; return n }
            override fun read(): Int { active(); val n=super.read(); if (n>=0) account(1); return n }
            override fun read(b: ByteArray, off: Int, len: Int): Int { active(); return account(`in`.read(b,off,len)) }
            override fun skip(n: Long): Long { val b=ByteArray(8192); var total=0L; while(total<n) { val c=read(b,0,minOf(b.size.toLong(),n-total).toInt()); if(c<0) break; total+=c }; return total }
        }
    }
}
