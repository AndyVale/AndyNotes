package com.andyvale.notetaking.engine.text

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Synthetic shared-layout proof: native styles, selectable text, vectors, and retained overflow. */
class MarkdownLayoutProofTest {
    private val context get()=ApplicationProvider.getApplicationContext<android.content.Context>()
    @Test fun plainSelectedSizesWrapAndFitWithoutGrowingFonts() {
        val typesetter=TextTypesetter(context);val source="Small and larger selected words\nExplicit newline retained"
        val ranges=listOf(TextSizeRange(10,30,26.25f));val style=TextStyle(sizePoints=12.5f)
        val normal=typesetter.prepare(source,style,180f)
        val rich=typesetter.prepare(source,style,180f,TextContentType.PLAIN,ranges)
        assertTrue(rich.heightPoints>normal.heightPoints)
        val fitted=typesetter.fit(source,style,110f,30f,TextContentType.PLAIN,ranges)
        assertTrue(fitted.style.sizePoints<=style.sizePoints)
        assertTrue(fitted.fontSizes.single().sizePoints<=26.25f)
        assertTrue(typesetter.prepare(source,fitted.style,fitted.widthPoints,TextContentType.PLAIN,fitted.fontSizes).heightPoints<=fitted.heightPoints+.02f)
        val enlarged=typesetter.fit(source,style,500f,500f,TextContentType.PLAIN,ranges)
        assertEquals(style,enlarged.style);assertEquals(ranges,enlarged.fontSizes)
    }
    @Test fun markdownAndMathShareNativeCanvasAndSelectablePdf() {
        val typesetter=TextTypesetter(context)
        val source="# Native heading\n\nA **bold** and *italic* paragraph with [inert label](javascript:alert%281%29).\n\n- First item\n- Second item\n\n> Quoted text\n\n`code \$literal\$`\n\nInline \$x^2+1\$ and display:\n\n\$\$\\frac{a+b}{c}=\\sqrt{z}\$\$"
        val style=TextStyle(sizePoints=14f)
        val prepared=typesetter.prepare(source,style,280f,TextContentType.MARKDOWN)
        assertEquals(2,prepared.formulaRanges.size)
        assertFalse(prepared.layout.text.toString().contains("javascript"))
        assertTrue(prepared.layout.text.toString().contains("code \$literal\$"))
        val root=File(context.cacheDir,"markdown-proof").apply { mkdirs() }
        val bitmap=Bitmap.createBitmap(400,700,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE);canvas.translate(24f,24f)
        prepared.drawBox(canvas,280f,maxOf(500f,prepared.heightPoints),0xfff0e5cd)
        File(root,"preview.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        val pdf=PdfDocument()
        try {
            val page=pdf.startPage(PdfDocument.PageInfo.Builder(400,700,1).create())
            page.canvas.translate(24f,24f);prepared.drawBox(page.canvas,280f,maxOf(500f,prepared.heightPoints),0xfff0e5cd)
            pdf.finishPage(page);File(root,"markdown.pdf").outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        File(root,"source.txt").writeText(source)
    }
    @Test fun wideEquationRetainsWidthAndSizeAndHasPaintedOverflow() {
        val typesetter=TextTypesetter(context);val style=TextStyle(sizePoints=20f)
        val prepared=typesetter.prepare("\$\\underbrace{a+b+c+d+e+f+g+h+i+j}_{wide}\$",style,40f,TextContentType.MARKDOWN)
        assertEquals(40f,prepared.widthPoints,0f);assertEquals(style,prepared.style)
        assertTrue(prepared.paintedBounds.right-prepared.paintedBounds.left>40f)
        val fitted=typesetter.fit("\$a+b+c+d+e+f+g+h+i+j\$",style,40f,100f,TextContentType.MARKDOWN)
        assertEquals(40f,fitted.widthPoints,0f);assertEquals(style,fitted.style)
    }
    @Test fun semanticHeadingSizesScaleProportionallyWithAMixedFigure() {
        val typesetter=TextTypesetter(context)
        val before=DocumentElement.TextElement("heading","# H",TextStyle(sizePoints=300f),0f,0f,2000f,1000f,2,1000f,contentType=TextContentType.MARKDOWN)
        val after=StrokeTransform(scale=1.5f).applyElement(before) as DocumentElement.TextElement
        val a=typesetter.prepare(before);val b=typesetter.prepare(after)
        assertEquals(a.contentWidthPoints*1.5f,b.contentWidthPoints,.05f)
        assertEquals(a.heightPoints*1.5f,b.heightPoints,.05f)
    }
    @Test fun completeInlineFormulaPaintMatchesItsStandaloneVector() {
        val typesetter=TextTypesetter(context);val source="\$x^2+1\$"
        val prepared=typesetter.prepare(source,TextStyle(sizePoints=32f),300f,TextContentType.MARKDOWN)
        val spanned=prepared.layout.text as android.text.Spanned
        val span=spanned.getSpans(0,spanned.length,FormulaSpan::class.java).single()
        assertEquals(2.731f,span.formula.widthEm,.01f)
        val native=Bitmap.createBitmap(300,100,Bitmap.Config.ARGB_8888)
        prepared.draw(Canvas(native))
        val direct=Bitmap.createBitmap(300,100,Bitmap.Config.ARGB_8888)
        span.formula.draw(Canvas(direct),0f,prepared.layout.getLineBaseline(0)/TEXT_LAYOUT_SCALE-span.formula.baselineEm*32f,32f,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG))
        var difference=0;var nativeCount=0;var directCount=0
        for(y in 0 until 100)for(x in 0 until 300) {
            val a=native.getPixel(x,y) ushr 24;val b=direct.getPixel(x,y) ushr 24
            if(a>32)nativeCount++;if(b>32)directCount++;if(kotlin.math.abs(a-b)>64)difference++
        }
        val root=File(context.cacheDir,"markdown-proof").apply { mkdirs() }
        File(root,"inline.png").outputStream().use { native.compress(Bitmap.CompressFormat.PNG,100,it) }
        File(root,"standalone.png").outputStream().use { direct.compress(Bitmap.CompressFormat.PNG,100,it) }
        native.recycle();direct.recycle()
        assertTrue("Native formula loses paths: inline=$nativeCount standalone=$directCount different=$difference",difference<10)
    }
    @Test fun invalidFormulaFailsWithEscapeRouteAndSourceIntact() {
        val typesetter=TextTypesetter(context);val source="Source \$\\require{html}a\$ retained"
        assertThrows(IllegalArgumentException::class.java) { typesetter.prepare(source,TextStyle(),200f,TextContentType.MARKDOWN) }
        val plain=typesetter.prepare(source,TextStyle(),200f)
        assertEquals(source,plain.layout.text.toString())
    }
}
