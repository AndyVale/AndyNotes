package com.andyvale.notetaking.engine.ink

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import com.andyvale.notetaking.core.document.XoppPaperStyle

/** Worker-built paths share the editor's page budget; no pattern construction runs during pen rendering. */
class NativePaperGeometry private constructor(
    private val width:Float,private val height:Float,private val source:PageBackground.XoppPaper,
    private val pattern:Path,private val margin:Path,private val paint:Paint,private val marginPaint:Paint,
    val estimatedBytes:Long,
) {
    private val background=Paint().apply { color=source.colorArgb.toInt() }
    fun matches(page:NotePage)=page.widthPoints==width && page.heightPoints==height && page.background==source
    fun draw(canvas:Canvas) {
        canvas.drawRect(0f,0f,width,height,background)
        canvas.drawPath(pattern,paint);canvas.drawPath(margin,marginPaint)
    }
    companion object {
        fun prepare(width:Float,height:Float,source:PageBackground.XoppPaper):NativePaperGeometry {
            check(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())
            val rgb=source.colorArgb
            val light=((rgb shr 16) and 255)+((rgb shr 8) and 255)+(rgb and 255)>384
            val path=Path();val margin=Path()
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeWidth=.5f;color=if(light)0xff40a0ff.toInt() else 0xff434343.toInt() }
            val marginPaint=Paint(paint).apply { color=if(light)0xffff0080.toInt() else 0xff220080.toInt() }
            var units=0L
            when(source.style) {
                XoppPaperStyle.PLAIN -> Unit
                XoppPaperStyle.LINED,XoppPaperStyle.RULED -> {
                    var y=80f
                    while(y<=height-60f) { path.moveTo(0f,y);path.lineTo(width,y);y+=24f;units++ }
                    if(source.style==XoppPaperStyle.LINED) { margin.moveTo(72f,0f);margin.lineTo(72f,height) }
                }
                XoppPaperStyle.GRAPH -> {
                    paint.color=if(light)0xffbdbdbd.toInt() else 0xff434343.toInt();paint.strokeCap=Paint.Cap.SQUARE
                    for(i in 1..(width/14.17f).toInt()) { val x=i*14.17f;if(x<=width-.25f) { path.moveTo(x,0f);path.lineTo(x,height);units++ } }
                    for(i in 1..(height/14.17f).toInt()) { val y=i*14.17f;if(y<=height-.25f) { path.moveTo(0f,y);path.lineTo(width,y);units++ } }
                }
                XoppPaperStyle.DOTTED -> {
                    paint.style=Paint.Style.FILL;paint.color=if(light)0xffbdbdbd.toInt() else 0xff434343.toInt()
                    require((width/14.17)*(height/14.17)<=200000) { "The imported dot pattern exceeds the supported size." }
                    for(i in 1..(width/14.17f).toInt()) {
                        if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
                        val x=i*14.17f;if(x>width-.75f)continue
                        for(j in 1..(height/14.17f).toInt()) { val y=j*14.17f;if(y<=height-.75f) { path.addCircle(x,y,.75f,Path.Direction.CW);units++ } }
                    }
                }
            }
            return NativePaperGeometry(width,height,source,path,margin,paint,marginPaint,2048L+units*256)
        }
    }
}

/** Export adapter uses the identical physical paths, prepared off the input thread. */
fun drawNativePaper(canvas:Canvas,width:Float,height:Float,background:PageBackground.XoppPaper)=NativePaperGeometry.prepare(width,height,background).draw(canvas)
