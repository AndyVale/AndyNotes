package com.andyvale.notetaking.engine.text

import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import com.andyvale.notetaking.core.document.*

/** Only these app-owned spans are rebound. IME composition and selection spans stay owned by Android. */
class SourceSizeSpan(val sizePoints:Float):MetricAffectingSpan() {
    override fun updateMeasureState(paint:TextPaint) { paint.textSize=sizePoints*TEXT_LAYOUT_SCALE }
    override fun updateDrawState(paint:TextPaint)=updateMeasureState(paint)
}
object SourceSizeSpans {
    fun read(text:Spanned,base:Float):List<TextSizeRange> = normalizeTextSizes(
        text.getSpans(0,text.length,SourceSizeSpan::class.java).mapNotNull {
            val start=text.getSpanStart(it);val end=text.getSpanEnd(it)
            if(start>=0 && end>start)TextSizeRange(start,end,it.sizePoints) else null
        }.sortedBy { it.start },base)
    fun bind(text:Spannable,ranges:List<TextSizeRange>,base:Float) {
        if(read(text,base)==ranges)return
        text.getSpans(0,text.length,SourceSizeSpan::class.java).forEach(text::removeSpan)
        ranges.forEach { text.setSpan(SourceSizeSpan(it.sizePoints),it.start,it.end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}
