package com.andyvale.notetaking.core.document

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GraphicAssetTest {
    @Test fun placementsShareImmutableBytesAndCompanionJsonKeepsItsStringField() {
        val bytes = byteArrayOf(1, 2, 3)
        val asset = GraphicAsset.fromBytes(bytes)
        val image = DocumentElement.NativeGraphic("photo", 1f, 2f, 3f, 4f, NativeGraphicKind.PNG_IMAGE, asset)
        bytes.fill(0)
        asset.copyBytes().fill(0)
        assertSame(asset, image.copy(id = "copy").asset)
        assertEquals("AQID", asset.base64())
        val wire = Json.encodeToString(DocumentElement.serializer(), image)
        assertTrue(wire.contains("\"encodedAsset\":\"AQID\""))
        assertFalse(wire.contains("sha256"))
        assertEquals(image, Json.decodeFromString(DocumentElement.serializer(), wire))
    }
}
