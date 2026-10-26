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
