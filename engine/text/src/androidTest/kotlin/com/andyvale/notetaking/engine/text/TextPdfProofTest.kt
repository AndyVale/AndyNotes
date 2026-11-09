package com.andyvale.notetaking.engine.text

import android.graphics.pdf.PdfDocument
import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.TextFont
import com.andyvale.notetaking.core.document.TextStyle
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Background-only proof in a separate package; never opens a View or the production library. */
class TextPdfProofTest {
    @Test fun wrappedLayoutAndShrinkFitKeepContentAndRenderBackground() {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val typesetter=TextTypesetter(context);val style=TextStyle(sizePoints=12f)
        val body="A wrapped paragraph with café and Greek αβ. ".repeat(6)
        val wide=typesetter.prepare(body,style,240f)
        val narrow=typesetter.prepare(body,style,80f)
        assertTrue(narrow.heightPoints>wide.heightPoints)
        assertEquals(80f,narrow.widthPoints,0f)
        val fits=typesetter.fit(body,style,80f,wide.heightPoints)
        assertTrue(fits.style.sizePoints<style.sizePoints)
        assertTrue(typesetter.prepare(body,fits.style,fits.widthPoints).heightPoints<=fits.heightPoints+.01f)
        val enlarged=typesetter.fit(body,style,480f,400f)
        assertEquals(style,enlarged.style)
        val minimal=typesetter.fit("W",TextStyle(sizePoints=1f),.01f,.01f)
        assertEquals(1f,minimal.style.sizePoints,0f);assertTrue(minimal.widthPoints>.01f)
        val bitmap=android.graphics.Bitmap.createBitmap(300,300,android.graphics.Bitmap.Config.ARGB_8888)
        narrow.drawBox(android.graphics.Canvas(bitmap),80f,250f,0xffffff00)
        assertEquals(0xffffff00.toInt(),bitmap.getPixel(79,249));bitmap.recycle()
        val pdf=PdfDocument()
        try {
            val page=pdf.startPage(PdfDocument.PageInfo.Builder(300,400,1).create())
            wide.drawBox(page.canvas,240f,300f,0xffffff00);pdf.finishPage(page)
            val root=File(context.cacheDir,"text-proof").apply { mkdirs() }
            File(root,"wrapped-background.pdf").outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
    }
    @Test fun writesSelectableUnicodeWithEveryBundledFontStyle() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val typesetter = TextTypesetter(context)
        val root = File(context.cacheDir, "text-proof").apply { mkdirs() }
        val body = "Typed text proof: café, naïve, città.\nGreek: α β γ Δ Ω. Symbols: ∑ ∞ ≠.\nExplicit lines: office fi fl ﬁ; e\u0301."
        val expected = mutableListOf<String>()
        val pdf = PdfDocument()
        try {
            for (font in TextFont.entries) for (bold in listOf(false, true)) for (italic in listOf(false, true)) {
                val label = "$font bold=$bold italic=$italic"
                val text = typesetter.prepare("$label\n$body", TextStyle(font, 14f, 0xff172554, bold, italic))
                assertTrue(text.widthPoints < 520f)
                assertEquals(4, text.layout.lineCount)
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, expected.size + 1).create())
                page.canvas.translate(36f, 48f); text.draw(page.canvas); pdf.finishPage(page)
                expected += "$label\n$body"
            }
            File(root, "text-layout-proof.pdf").outputStream().use(pdf::writeTo)
        } finally { pdf.close() }
        File(root, "expected.txt").writeText(expected.joinToString("\n---PAGE---\n"))
        // This is also the exact single-object appearance path used by later page composition.
        val text = typesetter.prepare("Fractional text placement\nαβ café", TextStyle(sizePoints = 12.5f))
        File(root, "text-appearance.pdf").outputStream().use { typesetter.writePdf(text, it) }
        assertTrue(File(root, "text-layout-proof.pdf").length() > 1000)
    }
}
