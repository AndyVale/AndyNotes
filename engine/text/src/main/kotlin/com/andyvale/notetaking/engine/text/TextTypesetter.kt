package com.andyvale.notetaking.engine.text

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.andyvale.notetaking.core.document.TextFont
import com.andyvale.notetaking.core.document.TextLimits
import com.andyvale.notetaking.core.document.TextStyle
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

private const val TEXT_LAYOUT_SCALE = 64f

/** Immutable after publication. Layout and PDF share identical font, line metrics and origins. */
class PreparedText internal constructor(internal val layout: StaticLayout, val style: TextStyle) {
    val widthPoints: Float = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) / TEXT_LAYOUT_SCALE }.coerceAtLeast(1f)
    val heightPoints: Float = (layout.height / TEXT_LAYOUT_SCALE).coerceAtLeast(1f)
    val estimatedBytes: Long = 2048L + layout.text.length * 16L + layout.lineCount * 64L
    val typeface: Typeface get() = layout.paint.typeface
    fun draw(canvas: Canvas) { val save=canvas.save(); canvas.scale(1f/TEXT_LAYOUT_SCALE,1f/TEXT_LAYOUT_SCALE);layout.draw(canvas);canvas.restoreToCount(save) }
}

/** Platform adapter; no note, View or storage ownership. No network or system-font substitution. */
class TextTypesetter(context: Context) {
    private val assets = context.applicationContext.assets
    private val fonts = ConcurrentHashMap<String, Typeface>()
    private val coverage by lazy { org.json.JSONObject(assets.open("fonts/coverage.json").bufferedReader().use { it.readText() }) }
    private val glyphRanges=ConcurrentHashMap<String,IntArray>()
    private fun fontName(style:TextStyle):String {
        val base = when (style.font) { TextFont.SANS -> "DejaVuSans"; TextFont.SERIF -> "DejaVuSerif"; TextFont.MONO -> "DejaVuSansMono" }
        val italic = if (style.font == TextFont.SERIF) "Italic" else "Oblique"
        val suffix = when { style.bold && style.italic -> "-Bold$italic"; style.bold -> "-Bold"; style.italic -> "-$italic"; else -> "" }
        return "$base$suffix.ttf"
    }
    fun typeface(style:TextStyle):Typeface = fonts.getOrPut(fontName(style)) { Typeface.createFromAsset(assets,"fonts/${fontName(style)}") }
    private fun requireGlyphs(body:String,style:TextStyle) {
        val ranges=glyphRanges.getOrPut(fontName(style)) { coverage.getJSONArray(fontName(style)).let { array -> IntArray(array.length()) { array.getInt(it) } } }
        body.codePoints().forEach { cp ->
            if(cp==10 || cp==13 || cp==9 || Character.getType(cp)==Character.FORMAT.toInt())return@forEach
            var low=0;var high=ranges.size/2-1;var found=false
            while(low<=high) { val mid=(low+high).ushr(1)
                if(cp<ranges[mid*2])high=mid-1 else if(cp>ranges[mid*2+1])low=mid+1 else { found=true;break }
            }
            require(found) { "The selected font does not contain U+${cp.toString(16).uppercase()}. Choose another font or edit the draft." }
        }
    }
    fun prepare(body: String, style: TextStyle): PreparedText {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Prepare text outside the input thread." }
        TextLimits.requireValid(body); style.requireValid();requireGlyphs(body,style)
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(style); textSize = style.sizePoints * TEXT_LAYOUT_SCALE; color = style.colorArgb.toInt()
            // Optional Latin ligatures must not obscure original characters in PDF extraction.
            fontFeatureSettings = "'liga' 0, 'clig' 0"
        }
        val width = body.split('\n').maxOf { Layout.getDesiredWidth(it, paint) }.coerceAtLeast(1f)
        require(width.isFinite() && width <= TextLimits.MAX_EXTENT_POINTS * TEXT_LAYOUT_SCALE) { "This text line is too wide." }
        val layout = StaticLayout.Builder.obtain(body, 0, body.length, paint, ceil(width.toDouble()).toInt() + 1)
            .setIncludePad(false).setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build()
        require(layout.height <= TextLimits.MAX_EXTENT_POINTS * TEXT_LAYOUT_SCALE) { "This text box is too tall." }
        return PreparedText(layout, style)
    }
    /** Text is PDF text, not a bitmap or converted outlines. Caller owns [output]. */
    fun writePdf(text: PreparedText, output: OutputStream, pageWidth: Int = ceil(text.widthPoints.toDouble()).toInt(),
        pageHeight: Int = ceil(text.heightPoints.toDouble()).toInt(), x: Float = 0f, y: Float = 0f) {
        check(Looper.myLooper() != Looper.getMainLooper())
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
            page.canvas.translate(x, y); text.draw(page.canvas)
            pdf.finishPage(page); pdf.writeTo(output)
        } finally { pdf.close() }
    }
}
