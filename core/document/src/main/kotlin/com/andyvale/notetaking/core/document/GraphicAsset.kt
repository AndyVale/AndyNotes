package com.andyvale.notetaking.core.document

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Immutable compressed source shared by placements, undo states and export snapshots.
 * Construct on a worker. The digest identifies content, never a path supplied by a caller.
 */
@Serializable(with = GraphicAsset.Serializer::class)
class GraphicAsset private constructor(private val data: ByteArray) {
    val size: Int get() = data.size
    val sha256: String = MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    fun copyBytes(): ByteArray = data.copyOf()
    fun base64(): String = Base64.getEncoder().encodeToString(data)

    override fun equals(other: Any?): Boolean =
        this === other || (other is GraphicAsset && size == other.size && sha256 == other.sha256)

    override fun hashCode(): Int = sha256.hashCode()

    companion object {
        const val MAX_BYTES = 12 * 1024 * 1024
        val EMPTY = GraphicAsset(ByteArray(0))

        fun fromBytes(bytes: ByteArray): GraphicAsset {
            require(bytes.size in 1..MAX_BYTES)
            return GraphicAsset(bytes.copyOf())
        }

        fun fromBase64(encoded: String): GraphicAsset {
            if (encoded.isEmpty()) return EMPTY
            require(encoded.length <= MAX_BYTES / 3 * 4)
            return GraphicAsset(Base64.getDecoder().decode(encoded))
        }
    }

    /** Keep the existing string field on the Xournal++ companion interchange boundary. */
    object Serializer : KSerializer<GraphicAsset> {
        override val descriptor = PrimitiveSerialDescriptor("GraphicAsset", PrimitiveKind.STRING)
        override fun serialize(encoder: Encoder, value: GraphicAsset) = encoder.encodeString(value.base64())
        override fun deserialize(decoder: Decoder) = fromBase64(decoder.decodeString())
    }
}
