package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfDocument
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.prepareInkVectorOutlines
import com.andyvale.notetaking.engine.text.TextTypesetter
import java.io.OutputStream
import kotlin.math.ceil
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Ordered vector/text overlay only. Original PDFs remain in the isolated QPDF copy boundary. */
internal suspend fun writeAppOverlay(context: Context, document: NoteDocument, output: OutputStream) {
    if(document.pages.any { page -> page.layers.any { layer -> layer.elements.any { it is DocumentElement.NativeGraphic && it.kind==NativeGraphicKind.PDF_FORMULA } } }) {
        writeNativeFormulaOverlay(context,document,output)
        return
    }
    val typesetter=TextTypesetter(context)
    val nativeGraphics=com.andyvale.notetaking.engine.ink.NativeGraphicRenderer(context)
    val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.FILL }
    val pdf=PdfDocument()
    try {
        document.pages.forEachIndexed { index,source ->
            currentCoroutineContext().ensureActive()
            val width=ceil(source.widthPoints.toDouble()).toInt();val height=ceil(source.heightPoints.toDouble()).toInt()
            val page=pdf.startPage(PdfDocument.PageInfo.Builder(width,height,index+1).create())
            val canvas=page.canvas
            // Fractional source sizes survive the later form placement into the physical page.
            canvas.scale(width/source.widthPoints,height/source.heightPoints)
            canvas.clipRect(0f,0f,source.widthPoints,source.heightPoints)
            (source.background as? PageBackground.XoppPaper)?.let { com.andyvale.notetaking.engine.ink.drawNativePaper(canvas,source.widthPoints,source.heightPoints,it) }
            source.layers.forEach { layer -> layer.elements.forEach { element ->
                currentCoroutineContext().ensureActive()
                when(element) {
                    is DocumentElement.NativeGraphic -> {
                        check(element.kind!=NativeGraphicKind.PDF_FORMULA) { "Vector formula cache export is not available yet." }
                        nativeGraphics.prepare(element).draw(canvas)
                    }
                    is DocumentElement.NativeStroke -> com.andyvale.notetaking.engine.ink.NativeStrokeGeometry.prepare(element).draw(canvas)
                    is DocumentElement.TextElement -> {
                        val save=canvas.save();canvas.translate(element.xPoints,element.yPoints)
                        typesetter.prepare(element).drawBox(canvas,element.widthPoints,element.heightPoints,element.backgroundArgb,paint);canvas.restoreToCount(save)
                    }
                    is DocumentElement.InkStroke -> prepareInkVectorOutlines(listOf(element)).forEach { shape ->
                        val path=Path().apply { fillType=Path.FillType.WINDING
                            shape.contours.forEach { points -> moveTo(points.first().x,points.first().y)
                                points.drop(1).forEach { lineTo(it.x,it.y) };close() }
                        }
                        paint.color=shape.colorArgb;canvas.drawPath(path,paint)
                    }
                }
            } }
            pdf.finishPage(page)
        }
        pdf.writeTo(output)
    } finally { pdf.close() }
}
