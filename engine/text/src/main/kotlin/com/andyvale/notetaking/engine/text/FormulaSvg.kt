package com.andyvale.notetaking.engine.text

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.PathParser
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import kotlin.math.abs

/** Validated, immutable vector appearance. No SVG/HTML is ever handed to a browser or image loader. */
class PreparedFormula internal constructor(
    val widthEm:Float,val heightEm:Float,val baselineEm:Float,val estimatedBytes:Long,
    private val shapes:List<FormulaShape>,
) {
    fun draw(canvas:Canvas,x:Float,y:Float,sizePoints:Float,paint:Paint) {
        val save=canvas.save()
        try {
            canvas.translate(x,y);canvas.scale(sizePoints/1000f,sizePoints/1000f)
            for(shape in shapes) {
                val clipped=canvas.save()
                if(canvas.clipRect(shape.clip))canvas.drawPath(shape.path,paint)
                canvas.restoreToCount(clipped)
            }
        } finally { canvas.restoreToCount(save) }
    }
}
internal data class FormulaShape(val path:Path,val clip:RectF)

/** Closed SVG subset emitted by our pinned MathJax SVG renderer with fontCache=none. */
internal object FormulaSvg {
    const val MAX_BYTES=1_048_576
    @Volatile internal var lastRejection="none"
    private const val NS="http://www.w3.org/2000/svg"
    private val number=Regex("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?")
    private val command=Regex("[MmZzLlHhVvCcSsQqTtAa]")
    private val transform=Regex("(translate|scale)\\(([^)]*)\\)")
    private data class State(val world:Matrix,val clip:RectF,val tag:String)
    private fun invalid():Nothing=throw IllegalArgumentException("The formula contains unsupported vector content or exceeds a safe limit.")
    private fun scalar(raw:String):Float=raw.toFloatOrNull()?.takeIf { it.isFinite() && abs(it)<=1_000_000f } ?: invalid()
    private fun numbers(raw:String):List<Float> {
        if(raw.replace(number,"").any { !it.isWhitespace() && it!=',' })invalid()
        return number.findAll(raw).map { scalar(it.value) }.toList()
    }
    private fun multiply(a:Matrix,b:Matrix)=Matrix().apply { setConcat(a,b) }
    private fun translate(x:Float,y:Float)=Matrix().apply { setTranslate(x,y) }
    private fun scale(x:Float,y:Float)=Matrix().apply { setScale(x,y) }
    private fun matrix(raw:String?):Matrix {
        if(raw==null)return Matrix()
        if(raw.length>1024)invalid()
        val matches=transform.findAll(raw).toList()
        if(matches.size>16 || raw.replace(transform,"").any { !it.isWhitespace() && it!=',' })invalid()
        var result=Matrix()
        for(match in matches) {
            val values=numbers(match.groupValues[2]);if(values.size !in 1..2)invalid()
            val next=if(match.groupValues[1]=="translate")translate(values[0],values.getOrElse(1){0f})
                else scale(values[0],values.getOrElse(1){values[0]})
            result=multiply(result,next)
        }
        return result
    }
    fun parse(svg:String):PreparedFormula {
        require(svg.length<=MAX_BYTES && !svg.contains("<!",true) && !svg.contains("<?")) { "Formula vector limit or prohibited XML declaration." }
        val parser=XmlPullParserFactory.newInstance().apply { isNamespaceAware=true }.newPullParser()
        parser.setInput(StringReader(svg))
        val stack=ArrayList<State>();val shapes=ArrayList<FormulaShape>()
        var width=0f;var height=0f;var baseline=0f;var nodes=0;var commands=0;var roots=0
        try {
            var event=parser.eventType
            while(event!=XmlPullParser.END_DOCUMENT) {
                when(event) {
                    XmlPullParser.START_TAG -> {
                        if(++nodes>16384 || stack.size>=64 || parser.namespace!=NS)invalid()
                        val tag=parser.name
                        val allowed=when(tag) {
                            "svg"->setOf("viewBox","width","height","x","y","role","focusable","style")
                            "g"->setOf("transform","fill","stroke","stroke-width")
                            "path"->setOf("d","transform","fill","stroke","stroke-width")
                            "rect"->setOf("x","y","width","height","transform","fill","stroke","stroke-width")
                            else->invalid()
                        }
                        val attrs=HashMap<String,String>()
                        for(i in 0 until parser.attributeCount) {
                            val name=parser.getAttributeName(i);val value=parser.getAttributeValue(i)
                            if(!parser.getAttributeNamespace(i).isNullOrEmpty() || value.length>MAX_BYTES)invalid()
                            if(name !in allowed && !(tag!="svg" && name.matches(Regex("data-[a-z-]+")) && value.length<=8192))invalid()
                            attrs[name]=value
                        }
                        if(attrs["data-mml-node"] in setOf("merror","mglyph"))invalid()
                        if(attrs["fill"]?.let { it!="currentColor" }==true || attrs["stroke"]?.let { it!="currentColor" && it!="none" }==true || attrs["stroke-width"]?.let { scalar(it)!=0f }==true)invalid()
                        val parent=stack.lastOrNull()
                        val world:Matrix;val clip:RectF
                        if(tag=="svg") {
                            val box=numbers(attrs["viewBox"] ?: invalid())
                            if(box.size!=4 || box[2]<=0 || box[3]<=0 || box[2]>128000f || box[3]>128000f)invalid()
                            attrs["role"]?.let { if(it!="img")invalid() };attrs["focusable"]?.let { if(it!="false")invalid() }
                            attrs["style"]?.let { if(!it.matches(Regex("vertical-align:\\s*(?:-?[0-9.]+ex|0);")))invalid() }
                            if(parent==null) {
                                if(++roots!=1)invalid()
                                if(attrs["width"]?.matches(Regex("[0-9.]+ex"))!=true || attrs["height"]?.matches(Regex("[0-9.]+ex"))!=true)invalid()
                                width=box[2];height=box[3];baseline=-box[1]
                                if(baseline<0 || baseline>height)invalid()
                                world=translate(-box[0],-box[1]);clip=RectF(0f,0f,width,height)
                            } else {
                                val x=scalar(attrs["x"] ?: "0");val y=scalar(attrs["y"] ?: "0")
                                val w=scalar(attrs["width"] ?: invalid());val h=scalar(attrs["height"] ?: invalid())
                                if(w<=0 || h<=0)invalid()
                                val factor=minOf(w/box[2],h/box[3])
                                world=multiply(parent.world,multiply(translate(x+(w-box[2]*factor)/2,y+(h-box[3]*factor)/2),multiply(scale(factor,factor),translate(-box[0],-box[1]))))
                                clip=RectF(x,y,x+w,y+h);parent.world.mapRect(clip)
                                if(!clip.intersect(parent.clip))clip.setEmpty()
                            }
                        } else {
                            if(parent==null)invalid()
                            world=multiply(parent.world,matrix(attrs["transform"]));clip=RectF(parent.clip)
                        }
                        val transformValues=FloatArray(9);world.getValues(transformValues)
                        if(transformValues.any { !it.isFinite() || abs(it)>1_000_000f })invalid()
                        if(tag=="path" || tag=="rect") {
                            val path=if(tag=="path") {
                                val data=attrs["d"] ?: invalid()
                                if(data.length>262144 || data.replace(number,"").replace(command,"").any { !it.isWhitespace() && it!=',' })invalid()
                                var coordinates=0
                                for(n in number.findAll(data)) { scalar(n.value);coordinates++ }
                                // Repeated coordinate pairs imply commands even without another SVG command letter.
                                commands+=maxOf(command.findAll(data).count(),(coordinates+1)/2);if(commands>65536)invalid()
                                PathParser.createPathFromPathData(data)
                            } else {
                                val x=scalar(attrs["x"] ?: "0");val y=scalar(attrs["y"] ?: "0")
                                val w=scalar(attrs["width"] ?: invalid());val h=scalar(attrs["height"] ?: invalid());if(w<0 || h<0)invalid()
                                Path().apply { addRect(x,y,x+w,y+h,Path.Direction.CW) }
                            }
                            path.transform(world)
                            val bounds=RectF();path.computeBounds(bounds,true)
                            if(listOf(bounds.left,bounds.top,bounds.right,bounds.bottom).any { !it.isFinite() || abs(it)>1_000_000f } || shapes.size>=8192)invalid()
                            shapes+=FormulaShape(path,clip)
                        }
                        stack+=State(world,clip,tag)
                    }
                    XmlPullParser.END_TAG -> { if(stack.isEmpty() || stack.removeAt(stack.lastIndex).tag!=parser.name)invalid() }
                    XmlPullParser.TEXT -> if(!parser.text.isNullOrBlank())invalid()
                    XmlPullParser.DOCDECL,XmlPullParser.ENTITY_REF,XmlPullParser.PROCESSING_INSTRUCTION -> invalid()
                }
                event=parser.nextToken()
            }
            if(roots!=1 || stack.isNotEmpty())invalid()
            return PreparedFormula(width/1000,height/1000,baseline/1000,svg.length*2L+shapes.size*128L,shapes.toList())
        } catch(error:Exception) {
            lastRejection=error.javaClass.simpleName+":"+(error.stackTrace.firstOrNull { it.fileName=="FormulaSvg.kt" && it.methodName!="invalid" }?.lineNumber ?: -1)
            invalid()
        }
    }
}
