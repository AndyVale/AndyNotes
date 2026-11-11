package com.andyvale.notetaking.engine.text

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import kotlin.math.ceil
import kotlin.math.floor

/** Immutable spans contain trusted native drawing state, never URLs or executable markup. */
internal class RichFontSpan(private val face:Typeface,private val size:Float,private val underline:Boolean):MetricAffectingSpan() {
    override fun updateMeasureState(paint:TextPaint) { paint.typeface=face;paint.textSize=size }
    override fun updateDrawState(paint:TextPaint) { updateMeasureState(paint);paint.isUnderlineText=underline }
}
internal class FormulaSpan(val formula:PreparedFormula,val size:Float,val source:String=""):ReplacementSpan() {
    override fun getSize(paint:Paint,text:CharSequence,start:Int,end:Int,fm:Paint.FontMetricsInt?):Int {
        fm?.let { metrics ->
            metrics.ascent=minOf(metrics.ascent,floor(-formula.baselineEm*size).toInt())
            metrics.descent=maxOf(metrics.descent,ceil((formula.heightEm-formula.baselineEm)*size).toInt())
            metrics.top=metrics.ascent;metrics.bottom=metrics.descent
        }
        return ceil(formula.widthEm*size).toInt().coerceAtLeast(1)
    }
    override fun draw(canvas:Canvas,text:CharSequence,start:Int,end:Int,x:Float,top:Int,y:Int,bottom:Int,paint:Paint) {
        formula.draw(canvas,x,y-formula.baselineEm*size,size,paint)
    }
}
