package com.andyvale.notetaking.engine.text

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.andyvale.notetaking.core.document.*
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import android.graphics.RectF
import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.TextFont
import com.andyvale.notetaking.core.document.TextLimits
import com.andyvale.notetaking.core.document.TextStyle
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

internal const val TEXT_LAYOUT_SCALE = 64f

/** Immutable after publication. Layout and PDF share identical font, line metrics and origins. */
class PreparedText internal constructor(internal val layout: StaticLayout, val style: TextStyle, private val wrapWidth: Float? = null, val formulaRanges:List<TextSourceRange> = emptyList(), private val vectorBytes:Long=0) {
    val contentWidthPoints: Float = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) / TEXT_LAYOUT_SCALE }.coerceAtLeast(1f)
    val widthPoints: Float = wrapWidth ?: contentWidthPoints
    val heightPoints: Float = (layout.height / TEXT_LAYOUT_SCALE).coerceAtLeast(1f)
    val paintedBounds:TextPaintedBounds = TextPaintedBounds(
        (0 until layout.lineCount).minOf { layout.getLineLeft(it)/TEXT_LAYOUT_SCALE }.coerceAtMost(0f),0f,
        (0 until layout.lineCount).maxOf { layout.getLineRight(it)/TEXT_LAYOUT_SCALE }.coerceAtLeast(1f),heightPoints).requireValid()
    /** Deliberately overwide equations may overflow without forcing a font change. */
    val fittingWidthPoints:Float = if(formulaRanges.isEmpty())contentWidthPoints else widthPoints
    val estimatedBytes: Long = vectorBytes + 2048L + layout.text.length * 16L + layout.lineCount * 64L
    fun drawBox(canvas: Canvas, width:Float, height:Float, backgroundArgb:Long, backgroundPaint:android.graphics.Paint=android.graphics.Paint()) {
        if(backgroundArgb ushr 24 != 0L) { backgroundPaint.color=backgroundArgb.toInt();canvas.drawRect(0f,0f,width,height,backgroundPaint) }
        draw(canvas)
    }
    val typeface: Typeface get() = layout.paint.typeface
    fun draw(canvas: Canvas) { val save=canvas.save(); canvas.scale(1f/TEXT_LAYOUT_SCALE,1f/TEXT_LAYOUT_SCALE);layout.draw(canvas);canvas.restoreToCount(save) }
}

/** Platform adapter; no note, View or storage ownership. No network or system-font substitution. */
class TextTypesetter(context: Context) {
    private val app=context.applicationContext
    private val assets = app.assets
    private val formulaCache=object:LinkedHashMap<Pair<String,Boolean>,PreparedFormula>(16,.75f,true) {}
    private var formulaCacheBytes=0L
    private fun formula(source:String,display:Boolean):PreparedFormula = synchronized(formulaCache) {
        val key=source to display
        formulaCache[key] ?: FormulaSvg.parse(OfflineMathBackend.render(app,source,display)).also { result ->
            while(formulaCache.isNotEmpty() && (formulaCache.size>=64 || formulaCacheBytes+result.estimatedBytes>8*1024*1024)) {
                val first=formulaCache.entries.iterator();formulaCacheBytes-=first.next().value.estimatedBytes;first.remove()
            }
            if(result.estimatedBytes<=8*1024*1024) { formulaCache[key]=result;formulaCacheBytes+=result.estimatedBytes }
        }
    }
    fun atomicRanges(source:String,type:TextContentType):List<TextSourceRange> =
        if(type==TextContentType.MARKDOWN)MarkdownReader.read(source).formulas else emptyList()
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
    fun prepare(element: DocumentElement.TextElement): PreparedText =
        prepare(element.text,element.style,element.widthPoints.takeIf { element.layoutVersion>=2 && !element.nativeLayout },element.contentType,element.fontSizes,element.nativeLayout)

    fun prepare(body: String, style: TextStyle, widthPoints: Float? = null,
        contentType:TextContentType=TextContentType.PLAIN,fontSizes:List<TextSizeRange> = emptyList(),nativeLayout:Boolean=false): PreparedText {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Prepare text outside the input thread." }
        TextLimits.requireValid(body); style.requireValid();validateTextSizes(body,fontSizes)
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(style); textSize = style.sizePoints * TEXT_LAYOUT_SCALE; color = style.colorArgb.toInt()
            // Optional Latin ligatures must not obscure original characters in PDF extraction.
            fontFeatureSettings = if(nativeLayout) "'liga' 1, 'clig' 1" else "'liga' 0, 'clig' 0"
        }
        widthPoints?.let { require(it.isFinite() && it>0 && it<=TextLimits.MAX_EXTENT_POINTS) }
        val text:CharSequence
        val mathRanges:List<TextSourceRange>
        var vectors=0L
        if(contentType==TextContentType.PLAIN && fontSizes.isEmpty()) {
            requireGlyphs(body,style);text=body;mathRanges=emptyList()
        } else {
            val content=if(contentType==TextContentType.MARKDOWN)MarkdownReader.read(body)
                else MarkdownContent(listOf(MarkdownRun(body,0,offsets=body.indices.toList())),emptyList())
            mathRanges=content.formulas
            val builder=SpannableStringBuilder()
            for(run in content.runs) {
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val runStyle=style.copy(font=if(run.mono)TextFont.MONO else style.font,bold=style.bold || run.bold,italic=style.italic || run.italic)
                if(run.formula) {
                    val prepared=formula(run.text,run.display);vectors+=prepared.estimatedBytes
                    require(vectors<=8*1024*1024) { "Formulas are too complex. Split this field into smaller fields." }
                    if(run.display && builder.isNotEmpty() && builder.last()!='\n')builder.append('\n')
                    val start=builder.length;builder.append('\uFFFC')
                    builder.setSpan(FormulaSpan(prepared,fontSizeAt(style.sizePoints,fontSizes,run.source)*TEXT_LAYOUT_SCALE,run.text),start,builder.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if(run.display)builder.append('\n')
                } else {
                    requireGlyphs(run.text,runStyle)
                    val start=builder.length;builder.append(run.text)
                    var at=0
                    while(at<run.text.length) {
                        val size=(fontSizeAt(style.sizePoints,fontSizes,run.offsets.getOrElse(at) { run.source+at })*run.scale)
                        var end=at+1
                        while(end<run.text.length && (fontSizeAt(style.sizePoints,fontSizes,run.offsets.getOrElse(end) { run.source+end })*run.scale)==size)end++
                        builder.setSpan(RichFontSpan(typeface(runStyle),size*TEXT_LAYOUT_SCALE,run.link),start+at,start+end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);at=end
                    }
                }
            }
            text=SpannedString(builder)
        }
        val width = widthPoints?.times(TEXT_LAYOUT_SCALE) ?: text.toString().split('\n').maxOf { Layout.getDesiredWidth(it, paint) }.coerceAtLeast(1f)
        require(width.isFinite() && width <= TextLimits.MAX_EXTENT_POINTS * TEXT_LAYOUT_SCALE) { "This text line is too wide." }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, ceil(width.toDouble()).toInt() + (if(widthPoints==null)1 else 0))
            .setIncludePad(false).setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build()
        require(layout.height <= TextLimits.MAX_EXTENT_POINTS * TEXT_LAYOUT_SCALE) { "This text box is too tall." }
        return PreparedText(layout, style, widthPoints,mathRanges,vectors)
    }
    /** Off-thread fitting never enlarges fonts. At the minimum size, constrain geometry. */
    fun fit(body:String,style:TextStyle,width:Float,height:Float,
        contentType:TextContentType=TextContentType.PLAIN,fontSizes:List<TextSizeRange> = emptyList(),checkActive:()->Unit = {}):FittedTextBox {
        val text=body.ifEmpty { "M" }
        val maximum=maxOf(style.sizePoints,fontSizes.maxOfOrNull { it.sizePoints } ?: 1f)
        fun scaled(size:Float):Pair<TextStyle,List<TextSizeRange>> {
            val ratio=size/maximum
            return style.copy(sizePoints=(style.sizePoints*ratio).coerceIn(1f,512f)) to
                fontSizes.map { it.copy(sizePoints=(it.sizePoints*ratio).coerceIn(1f,512f)) }
        }
        fun layout(size:Float):PreparedText {
            checkActive();val (font,ranges)=scaled(size);return prepare(text,font,width,contentType,ranges)
        }
        fun fits(value:PreparedText)=value.fittingWidthPoints<=width+.01f && value.heightPoints<=height+.01f
        val original=prepare(text,style,width,contentType,fontSizes)
        if(fits(original))return FittedTextBox(width,height,style,fontSizes)
        var low=100;var high=kotlin.math.floor(maximum*100).toInt();var best=100
        while(low<=high) {
            val mid=(low+high).ushr(1)
            if(fits(layout(mid/100f))) { best=mid;low=mid+1 } else high=mid-1
        }
        val (font,ranges)=scaled(best/100f)
        val minimum=layout(best/100f)
        val fittedWidth=maxOf(width,minimum.fittingWidthPoints)
        val fitted=prepare(text,font,fittedWidth,contentType,ranges)
        return FittedTextBox(fittedWidth,maxOf(height,fitted.heightPoints),font,ranges)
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

/** Dimensions and font accepted by one completed frame resize. */
data class FittedTextBox(val widthPoints:Float,val heightPoints:Float,val style:TextStyle,val fontSizes:List<TextSizeRange> = emptyList())
