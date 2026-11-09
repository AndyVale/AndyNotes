package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

@Serializable enum class TextContentType { PLAIN, MARKDOWN }
/** UTF-16 source offsets, including Markdown syntax. Formula tokens are atomic formatting targets. */
@Serializable data class TextSizeRange(val start:Int,val end:Int,val sizePoints:Float)
@Serializable data class TextSourceRange(val start:Int,val end:Int)
/** Relative painted extents; they may exceed the requested frame or the finite page. */
@Serializable data class TextPaintedBounds(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    fun requireValid()=apply {
        require(listOf(left,top,right,bottom).all { it.isFinite() && kotlin.math.abs(it)<=TextLimits.MAX_EXTENT_POINTS })
        require(left<=right && top<=bottom)
    }
    fun scaled(factor:Float)=TextPaintedBounds(left*factor,top*factor,right*factor,bottom*factor)
}
fun validateTextSizes(text:String,ranges:List<TextSizeRange>) {
    require(ranges.size<=4096) { "Too many font-size ranges. Apply one size to the whole field to simplify formatting." }
    var previous=0
    fun boundary(at:Int)=at==0 || at==text.length || !(text[at-1].isHighSurrogate() && text[at].isLowSurrogate())
    for(range in ranges) {
        require(range.start>=previous && range.end>range.start && range.end<=text.length && boundary(range.start) && boundary(range.end)) { "Invalid text formatting range." }
        require(range.sizePoints.isFinite() && range.sizePoints in 1f..512f) { "Text size must be between 1 and 512 pt." }
        previous=range.end
    }
}
fun fontSizeAt(base:Float,ranges:List<TextSizeRange>,offset:Int):Float {
    var low=0;var high=ranges.lastIndex
    while(low<=high) { val mid=(low+high).ushr(1);val range=ranges[mid]
        if(offset<range.start)high=mid-1 else if(offset>=range.end)low=mid+1 else return range.sizePoints
    }
    return base
}
fun normalizeTextSizes(ranges:List<TextSizeRange>,base:Float):List<TextSizeRange> {
    val result=ArrayList<TextSizeRange>()
    for(range in ranges) {
        if(range.start>=range.end || range.sizePoints==base)continue
        val previous=result.lastOrNull()
        if(previous?.end==range.start && previous.sizePoints==range.sizePoints)result[result.lastIndex]=previous.copy(end=range.end)
        else result+=range
    }
    return result
}
/** Absolute entry replaces selected sizes; steps preserve differences between selected runs. */
fun TextDraft.changeFontSize(absolute:Float?=null,proportional:Boolean=false,increase:Boolean=true,
    start:Int=selectionStart,end:Int=selectionEnd,atomic:List<TextSourceRange> = emptyList()):TextDraft {
    absolute?.let { require(it.isFinite() && it in 1f..512f) { "Text size must be between 1 and 512 pt." } }
    fun changed(size:Float)=absolute ?: style.copy(sizePoints=size).stepFont(proportional,increase).sizePoints
    if(start==end) {
        val base=changed(style.sizePoints)
        val runs=if(absolute!=null)emptyList() else normalizeTextSizes(fontSizes.map { it.copy(sizePoints=changed(it.sizePoints)) },base)
        return copy(style=style.copy(sizePoints=base),fontSizes=runs)
    }
    var left=minOf(start,end).coerceIn(0,text.length);var right=maxOf(start,end).coerceIn(0,text.length)
    for(token in atomic)if(left<token.end && right>token.start) { left=minOf(left,token.start);right=maxOf(right,token.end) }
    val boundaries=(listOf(0,text.length,left,right)+fontSizes.flatMap { listOf(it.start,it.end) }).distinct().sorted()
    val runs=ArrayList<TextSizeRange>();var index=0
    for(i in 0 until boundaries.lastIndex) {
        val a=boundaries[i];val b=boundaries[i+1]
        while(index<fontSizes.size && fontSizes[index].end<=a)index++
        val old=fontSizes.getOrNull(index)?.takeIf { a>=it.start && a<it.end }?.sizePoints ?: style.sizePoints
        runs+=TextSizeRange(a,b,if(a>=left && b<=right)changed(old) else old)
    }
    val normalized=normalizeTextSizes(runs,style.sizePoints);validateTextSizes(text,normalized)
    return copy(fontSizes=normalized)
}

/** Rebase a menu's frozen source selection across an IME replacement without changing its live caret. */
fun rebaseTextSelection(before:String,after:String,start:Int,end:Int):Pair<Int,Int> {
    var prefix=0
    while(prefix<minOf(before.length,after.length) && before[prefix]==after[prefix])prefix++
    if(prefix>0 && prefix<before.length && before[prefix-1].isHighSurrogate() && before[prefix].isLowSurrogate())prefix--
    var oldEnd=before.length;var newEnd=after.length
    while(oldEnd>prefix && newEnd>prefix && before[oldEnd-1]==after[newEnd-1]) { oldEnd--;newEnd-- }
    if(oldEnd>prefix && oldEnd<before.length && before[oldEnd-1].isHighSurrogate() && before[oldEnd].isLowSurrogate()) { oldEnd++;newEnd++ }
    fun position(value:Int,trailing:Boolean):Int=when {
        value<prefix -> value
        value>oldEnd -> value+newEnd-oldEnd
        value==prefix && !trailing -> prefix
        else -> newEnd
    }.coerceIn(0,after.length)
    val reversed=start>end
    val left=position(minOf(start,end),false);val right=position(maxOf(start,end),true)
    return if(start==end)position(start,true).let { it to it } else if(reversed)right to left else left to right
}
