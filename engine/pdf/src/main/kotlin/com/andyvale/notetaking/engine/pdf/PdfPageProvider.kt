package com.andyvale.notetaking.engine.pdf

import android.graphics.Bitmap
import com.andyvale.notetaking.core.contracts.PdfTextPage
import com.andyvale.notetaking.core.document.PageBackground

/** UI adapter; all decoding, descriptor and cache ownership stays behind this boundary. */
interface PdfPageProvider {
    suspend fun render(background: PageBackground.Pdf): Bitmap
    suspend fun text(background: PageBackground.Pdf): PdfTextPage
}
