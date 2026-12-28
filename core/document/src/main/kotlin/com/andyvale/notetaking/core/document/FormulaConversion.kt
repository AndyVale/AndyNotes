package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** A draft references the unchanged native object without copying a large PDF cache into recovery. */
@Serializable data class FormulaConversion(val elementId:String,val sha256:String)

/** Worker-only content agreement check; this is not authentication of imported metadata. */
fun DocumentElement.NativeGraphic.conversionFingerprint():String {
    val digest=java.security.MessageDigest.getInstance("SHA-256")
    val geometry=java.nio.ByteBuffer.allocate(20).putFloat(xPoints).putFloat(yPoints).putFloat(widthPoints).putFloat(heightPoints).putInt(kind.ordinal).array()
    digest.update(geometry)
    for(field in listOf(id,source.orEmpty(),asset.base64())) {
        val bytes=field.encodeToByteArray()
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array());digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
