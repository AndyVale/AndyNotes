package com.andyvale.notetaking.data.transfer

import android.content.Context
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.text.*
import com.andyvale.notetaking.format.xopp.*
import kotlin.math.*

internal class XoppProjection(context:Context,private val active:()->Unit) {
    private val text=TextTypesetter(context)
    fun page(page:NotePage,pdf:XoppBackground.Pdf?):XoppPage {
        active()
        val nativePaper=when(val b=page.background) {
            PageBackground.Blank -> XoppBackground.Paper("#ffffffff","plain")
            is PageBackground.XoppPaper -> XoppBackground.Paper(rgba(b.colorArgb),b.style.name.lowercase())
            is PageBackground.Pdf -> requireNotNull(pdf)
            else -> XoppBackground.Paper("#ffffffff","plain")
        }
        val layers=ArrayList<XoppLayer>()
        when(val b=page.background) {
            is PageBackground.Ruled -> layers+=XoppLayer("Paper",paper(page,b.spacingPoints,b.lineColorArgb,false))
            is PageBackground.SquareGrid -> layers+=XoppLayer("Paper",paper(page,b.spacingPoints,b.lineColorArgb,true))
            else -> Unit
        }
        page.layers.forEach { layer -> layers+=XoppLayer(layer.name?.takeIf { it.isNotEmpty() },layer.elements.flatMap { element(it) }) }
        return XoppPage(page.widthPoints,page.heightPoints,nativePaper,layers)
    }
    private fun paper(page:NotePage,spacing:Float,color:Long,grid:Boolean):List<XoppElement> {
        val lines=ArrayList<XoppElement>();require(color ushr 24==255L)
        require(page.heightPoints/spacing+(if(grid)page.widthPoints/spacing else 0f)<10000) { "The paper pattern exceeds the editable export limit." }
        var y=spacing
        while(y<page.heightPoints) { active();lines+=stroke(listOf(NativePoint(0f,y),NativePoint(page.widthPoints,y)),.65f,color);y+=spacing }
        if(grid) { var x=spacing;while(x<page.widthPoints) { active();lines+=stroke(listOf(NativePoint(x,0f),NativePoint(x,page.heightPoints)),.65f,color);x+=spacing } }
        return lines
    }
    private fun stroke(points:List<NativePoint>,width:Float,color:Long)=XoppElement.Stroke(false,rgba(color),width,emptyList(),points.map { XoppPoint(it.x,it.y) })
    fun element(value:DocumentElement):List<XoppElement> {
        active();value.requireValidElement()
        return when(value) {
            is DocumentElement.InkStroke -> {
                // Captured AndroidX source remains in companion metadata. Native widths use the
                // same pressure mapping as Regular patterned ink; no sensor history is invented.
                val p=value.samples.map { NativePoint(it.xPoints,it.yPoints) }.let { if(it.size==1)it+it else it }
                element(DocumentElement.NativeStroke(value.id,p,value.brush.sizePoints,List(p.size-1) { i->pressurePenWidth(value.brush.sizePoints,value.samples[min(i,value.samples.lastIndex)].pressure) },value.brush.colorArgb and 0xffffffffL,false))
            }
            is DocumentElement.NativeStroke -> value.xoppStrokeProjection().mapNotNull { part ->
                if(part.points.all { it==part.points.first() }) {
                    if(part.pattern.style!=LineStyle.CONTINUOUS && part.pattern.phasePoints>=part.pattern.markPoints)return@mapNotNull null
                    return@mapNotNull XoppElement.Stroke(part.highlighter,rgba(part.colorArgb),part.segmentWidths.maxOrNull() ?: part.baseWidth,emptyList(),
                        listOf(part.points.first(),part.points.first()).map { XoppPoint(it.x,it.y) })
                }
                require(!part.highlighter || part.pattern.style==LineStyle.CONTINUOUS)
                XoppElement.Stroke(part.highlighter,rgba(part.colorArgb),part.baseWidth,part.segmentWidths,part.points.map { XoppPoint(it.x,it.y) },
                    if(part.pattern.style==LineStyle.CONTINUOUS)emptyList() else listOf(part.pattern.markPoints,part.pattern.gapPoints))
            }
            is DocumentElement.NativeGraphic -> {
                val b=XoppBounds(value.xPoints,value.yPoints,value.xPoints+value.widthPoints,value.yPoints+value.heightPoints)
                listOf(when(value.kind) {
                    NativeGraphicKind.STILL_IMAGE -> error(DEVICE_IMAGE_EXPORT_NOTICE)
                    NativeGraphicKind.PNG_IMAGE->XoppElement.Image(b,value.asset.copyBytes())
                    NativeGraphicKind.PDF_FORMULA->XoppElement.Formula(requireNotNull(value.source),b,value.asset.copyBytes())
                    NativeGraphicKind.FILLED_RECTANGLE->requireNotNull(value.rectangle).let { XoppElement.Rectangle(b,rgba(it.colorArgb),it.fillOpacity,it.strokeWidthPoints) }
                })
            }
            is DocumentElement.TextElement -> {
                val result=ArrayList<XoppElement>()
                if(value.backgroundArgb ushr 24!=0L)result+=XoppElement.Rectangle(XoppBounds(value.xPoints,value.yPoints,value.xPoints+value.widthPoints,value.yPoints+value.heightPoints),rgba(value.backgroundArgb or 0xff000000L),(value.backgroundArgb ushr 24).toInt(),0f)
                if(value.nativeLayout && value.contentType==TextContentType.PLAIN && value.fontSizes.isEmpty()) {
                    if(value.text.isNotEmpty())result+=XoppElement.Text(value.text,font(value.style),value.style.sizePoints,value.xPoints,value.yPoints,rgba(value.style.colorArgb))
                } else for(part in text.editableProjection(value,active))result+=when(part) {
                    is EditableTextPart.Run->XoppElement.Text(part.text,part.font,part.size,part.x,part.y,rgba(part.colorArgb))
                    is EditableTextPart.Underline->stroke(listOf(NativePoint(part.x,part.y),NativePoint(part.endX,part.y)),part.width,part.colorArgb)
                    is EditableTextPart.Formula->XoppElement.Formula(part.source,XoppBounds(part.x,part.y,part.x+part.width,part.y+part.height),part.pdf)
                }
                result
            }
        }
    }
    private fun font(style:TextStyle)=when(style.font) { TextFont.SANS->"DejaVu Sans";TextFont.SERIF->"DejaVu Serif";TextFont.MONO->"DejaVu Sans Mono" }+(if(style.bold)" Bold" else "")+(if(style.italic)" Italic" else "")
}
internal fun rgba(argb:Long)="#%06x%02x".format(argb and 0xffffffL,(argb ushr 24) and 255L)
