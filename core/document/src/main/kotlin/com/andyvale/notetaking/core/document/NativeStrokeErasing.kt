package com.andyvale.notetaking.core.document

/** Geometric cuts retain each segment's physical width. No input sample history is synthesized. */
fun DocumentElement.NativeStroke.eraseNativePart(x:Float,y:Float,endX:Float,endY:Float,radius:Float):List<DocumentElement.NativeStroke> {
    require(radius.isFinite() && radius>0)
    val result=ArrayList<DocumentElement.NativeStroke>()
    var distance=0.0;var fragmentStart=0.0
    var points=ArrayList<NativePoint>();var widths=ArrayList<Float>()
    fun flush() {
        if(points.size>=2)result+=copy(points=points.toList(),segmentWidths=if(segmentWidths.isEmpty())emptyList() else widths.toList(),pattern=pattern.advanced(fragmentStart),
            recognition=recognition?.copy(geometry=ShapeGeometry(ShapeKind.FRAGMENT,points.toList())),pathBreaks=emptyList())
        points=ArrayList();widths=ArrayList()
    }
    var changed=false
    for(i in 0 until pointsCount()) {
        if(i+1 in pathBreaks) { flush();continue }
        val a=this.points[i];val b=this.points[i+1];val width=segmentWidths.getOrNull(i) ?: baseWidth
        val length=kotlin.math.hypot((b.x-a.x).toDouble(),(b.y-a.y).toDouble())
        val cuts=capsuleIntervals(a.x.toDouble(),a.y.toDouble(),b.x.toDouble(),b.y.toDouble(),x.toDouble(),y.toDouble(),endX.toDouble(),endY.toDouble(),radius+width/2.0)
        if(cuts.isNotEmpty())changed=true
        fun at(t:Double)=when(t) { 0.0->a;1.0->b;else->NativePoint((a.x+(b.x-a.x)*t).toFloat(),(a.y+(b.y-a.y)*t).toFloat()) }
        fun append(low:Double,high:Double) {
            if(low>=high)return
            val first=at(low);val last=at(high)
            if(points.isNotEmpty() && points.last()!=first)flush()
            if(points.isEmpty()) { fragmentStart=distance+length*low;points.add(first) }
            points.add(last);widths.add(width)
        }
        var start=0.0
        cuts.forEach { (low,high) -> append(start,low);flush();start=high }
        append(start,1.0)
        distance+=length
    }
    flush()
    if(!changed)return listOf(this)
    // Only a centerline hit needs the more expensive visible-mark check.
    if(pattern.style != LineStyle.CONTINUOUS && visibleMarks().all {
        it.eraseNativePart(x,y,endX,endY,radius).let { pieces -> pieces.size==1 && pieces[0]===it }
    }) return listOf(this)
    // Gaps carry no painted content and must not survive as phantom page elements.
    return if(pattern.style==LineStyle.CONTINUOUS)result else result.filter { it.visibleMarks().isNotEmpty() }
}
private fun DocumentElement.NativeStroke.pointsCount()=points.size-1
