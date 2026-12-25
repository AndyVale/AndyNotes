package com.andyvale.notetaking.data.transfer

import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.format.xopp.*
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val CURRENT_COMPANION_VERSION=2

// Missing versions in the initial JSON records must always decode as version 1.
/** Exact normalized page projections are deliberately conservative: any page edit invalidates its source metadata. */
@Serializable internal data class XoppCompanion(val version:Int=1,val revision:Long,val pages:List<CompanionPage>)
@Serializable internal data class CompanionPage(val fingerprint:String,val source:NotePage)

internal fun projectionFingerprint(page:XoppPage,dependencyDigest:String?):String {
    // Fingerprint parsed typed values rather than XML spelling or gzip bytes. Native attributes use
    // eight significant digits, enough to round-trip the app's Float geometry. Image caches use digests.
    val digest=MessageDigest.getInstance("SHA-256")
    fun field(value:Any?) { val data=(value?.toString() ?: "null").toByteArray();digest.update(java.nio.ByteBuffer.allocate(4).putInt(data.size).array());digest.update(data) }
    fun bounds(b:XoppBounds) { field(b.left);field(b.top);field(b.right);field(b.bottom) }
    field(1);field(page.width);field(page.height)
    when(val b=page.background) {
        is XoppBackground.Paper->{field("paper");field(b.rgba.lowercase());field(b.style)}
        is XoppBackground.Pdf->{field("pdf");field(dependencyDigest);field(b.page)}
    }
    field(page.layers.size)
    for(layer in page.layers) {
        field(layer.name);field(layer.elements.size)
        for(e in layer.elements)when(e) {
            is XoppElement.Stroke->{field("stroke");field(e.highlighter);field(e.rgba.lowercase());field(e.baseWidth);field(e.segmentWidths.size);e.segmentWidths.forEach(::field);field(e.dashes.size);e.dashes.forEach(::field);field(e.points.size);e.points.forEach { field(it.x);field(it.y) }}
            is XoppElement.Text->{field("text");field(e.text);field(e.font);field(e.size);field(e.x);field(e.y);field(e.rgba.lowercase())}
            is XoppElement.Rectangle->{field("rectangle");bounds(e.bounds);field(e.rgba.lowercase());field(e.fillOpacity);field(e.strokeWidth)}
            is XoppElement.Image->{field("image");bounds(e.bounds);field(sha256(e.encoded))}
            is XoppElement.Formula->{field("formula");bounds(e.bounds);field(e.source);field(sha256(e.encoded))}
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
internal fun sha256(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
