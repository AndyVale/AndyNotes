package com.andyvale.notetaking.core.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertSame
import org.junit.Test

class DocumentFactoryTest {
    @Test
    fun blankA4_createsOneBlankPageWithOneEditableLayer() {
        val document = DocumentFactory.blankA4(
            documentId = "document",
            pageId = "page",
            layerId = "layer",
            createdAtEpochMillis = 10,
        )

        assertEquals(0, document.revision)
        assertEquals(1, document.pages.size)
        assertEquals(PaperSizes.A4_WIDTH_POINTS, document.pages.single().widthPoints)
        assertEquals(PaperSizes.A4_HEIGHT_POINTS, document.pages.single().heightPoints)
        assertSame(PageBackground.Blank, document.pages.single().background)
        assertEquals(1, document.pages.single().layers.size)
        assertEquals(emptyList<DocumentElement>(), document.pages.single().layers.single().elements)
    }

    @Test
    fun requireValid_rejectsBlankPageAndLayerIdentities() {
        val document = DocumentFactory.blankA4(
            documentId = "document",
            pageId = "page",
            layerId = "layer",
            createdAtEpochMillis = 1,
        )

        assertThrows(IllegalArgumentException::class.java) {
            document.copy(pages = listOf(document.pages.single().copy(id = ""))).requireValid()
        }
        assertThrows(IllegalArgumentException::class.java) {
            val page = document.pages.single()
            document.copy(
                pages = listOf(page.copy(layers = listOf(page.layers.single().copy(id = "")))),
            ).requireValid()
        }
    }
}
