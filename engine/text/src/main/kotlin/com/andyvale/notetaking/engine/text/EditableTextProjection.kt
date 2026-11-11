package com.andyvale.notetaking.engine.text

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Spanned
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import com.andyvale.notetaking.core.document.*
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.min

/** Platform-owned layout is converted off-thread into app-owned editable runs, not a page bitmap. */
sealed interface EditableTextPart {
    data class Run(val text:String,val font:String,val size:Float,val x:Float,val y:Float,val colorArgb:Long):EditableTextPart
    data class Underline(val x:Float,val y:Float,val endX:Float,val width:Float,val colorArgb:Long):EditableTextPart
    data class Formula(val source:String,val x:Float,val y:Float,val width:Float,val height:Float,val pdf:ByteArray):EditableTextPart
}

fun TextTypesetter.editableProjection(element:DocumentElement.TextElement,active:()->Unit = {}):List<EditableTextPart> {
    val prepared=prepare(element);val layout=prepared.layout;val text=layout.text;val styled=text as? Spanned
    val result=ArrayList<EditableTextPart>()
    fun face(paint:TextPaint):Pair<String,TextStyle> {
        for(font in TextFont.entries)for(bold in listOf(false,true))for(italic in listOf(false,true)) {
            val style=element.style.copy(font=font,bold=bold,italic=italic,sizePoints=paint.textSize/TEXT_LAYOUT_SCALE)
            if(typeface(style)==paint.typeface) {
                val family=when(font) { TextFont.SANS->"DejaVu Sans";TextFont.SERIF->"DejaVu Serif";TextFont.MONO->"DejaVu Sans Mono" }
                return family+(if(bold)" Bold" else "")+(if(italic)" Italic" else "") to style
            }
        }
        error("This field uses a font outside the supported Xournal++ projection.")
    }
    for(line in 0 until layout.lineCount) {
        var at=layout.getLineStart(line);val end=layout.getLineEnd(line)
        while(at<end) {
            active();require(result.size<10000) { "The field exceeds the editable text fragment limit." }
            if(text[at]=='\n' || text[at]=='\r') { at++;continue }
            val paint=TextPaint(layout.paint)
            styled?.getSpans(at,at+1,MetricAffectingSpan::class.java)?.forEach { it.updateDrawState(paint) }
            val formula=styled?.getSpans(at,at+1,FormulaSpan::class.java)?.firstOrNull()
            val next=if(formula!=null)styled.getSpanEnd(formula) else min(end,styled?.nextSpanTransition(at,end,MetricAffectingSpan::class.java) ?: end)
            var stop=next
            while(stop>at && (text[stop-1]=='\n' || text[stop-1]=='\r'))stop--
            if(stop<=at) { at=next.coerceAtLeast(at+1);continue }
            // At a soft wrap, getPrimaryHorizontal(end) belongs to the next line.
            // Resolve that boundary against this line before positioning its final run.
            val startX=layout.getPrimaryHorizontal(at)
            val endX=if(stop==end && line+1<layout.lineCount && layout.getLineStart(line+1)==stop) {
                if(layout.getParagraphDirection(line)>0)layout.getLineRight(line) else layout.getLineLeft(line)
            } else layout.getPrimaryHorizontal(stop)
            val x=element.xPoints+min(startX,endX)/TEXT_LAYOUT_SCALE
            val baseline=element.yPoints+layout.getLineBaseline(line)/TEXT_LAYOUT_SCALE
            if(formula!=null) {
                val size=formula.size/TEXT_LAYOUT_SCALE;val w=formula.formula.widthEm*size;val h=formula.formula.heightEm*size
                require(w>0 && h>0)
                val output=ByteArrayOutputStream();val pdf=PdfDocument()
                try {
                    val pw=ceil(w.toDouble()).toInt().coerceAtLeast(1);val ph=ceil(h.toDouble()).toInt().coerceAtLeast(1)
                    val page=pdf.startPage(PdfDocument.PageInfo.Builder(pw,ph,1).create())
                    page.canvas.scale(pw/w,ph/h)
                    formula.formula.draw(page.canvas,0f,0f,size,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=paint.color })
                    pdf.finishPage(page);pdf.writeTo(output)
                } finally { pdf.close() }
                result+=EditableTextPart.Formula(formula.source,x,baseline-formula.formula.baselineEm*size,w,h,output.toByteArray())
            } else {
                val value=text.subSequence(at,stop).toString();val (font,style)=face(paint)
                val native=prepare(value,style,nativeLayout=true)
                val y=baseline-native.layout.getLineBaseline(0)/TEXT_LAYOUT_SCALE
                result+=EditableTextPart.Run(value,font,style.sizePoints,x,y,paint.color.toLong() and 0xffffffffL)
                if(paint.isUnderlineText)result+=EditableTextPart.Underline(x,baseline+paint.underlinePosition/TEXT_LAYOUT_SCALE,
                    x+(endX-startX).let { kotlin.math.abs(it) }/TEXT_LAYOUT_SCALE,
                    (paint.underlineThickness/TEXT_LAYOUT_SCALE).coerceAtLeast(.05f),paint.color.toLong() and 0xffffffffL)
            }
            at=next.coerceAtLeast(at+1)
        }
    }
    return result
}
