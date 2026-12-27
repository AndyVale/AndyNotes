package com.andyvale.notetaking.engine.pdf

import android.graphics.Bitmap
import com.andyvale.notetaking.core.contracts.PdfTextPage
import com.andyvale.notetaking.core.document.PageBackground

/** Decoding/descriptor adapter. The editor owns returned immutable bitmap/text references and their shared cache budget. */
interface PdfPageProvider {
    /** Drop idle native state when the editor leaves the foreground. */
    fun releaseReader() {}
    /** Optional read-only background for progressive display. Never used for export. */
    suspend fun preview(background: PageBackground.Pdf): Bitmap? = null
    suspend fun render(background: PageBackground.Pdf): Bitmap
    suspend fun text(background: PageBackground.Pdf): PdfTextPage
}
