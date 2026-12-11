package de.stefan_oltmann.xmp

import de.stefan_oltmann.xmp.options.SerializeOptions
import kotlin.test.assertEquals

/**
 * Builds the packets and expected values shared by the extended XMP tests.
 */
internal object ExtendedXmpTestPackets {

    /**
     * Size limits far below the real JPEG segment limits, so a handful of properties is
     * enough to force a split.
     */
    const val MAX_MAIN_PACKET_BYTES = 600

    const val MAX_EXTENDED_CHUNK_BYTES = 200

    /**
     * The registered schema namespaces of the test packet.
     */
    val schemaNamespaces = listOf(
        XMPConst.NS_DC,
        XMPConst.NS_XMP,
        XMPConst.NS_EXIF,
        XMPConst.NS_TIFF,
        XMPConst.NS_PHOTOSHOP,
        XMPConst.NS_IPTC_CORE
    )

    /**
     * Builds a packet with the given number of schema blocks and properties per schema.
     */
    fun createPacket(schemaCount: Int, propertiesPerSchema: Int): String {

        val xmpMeta = XMPMetaFactory.create()

        for (schemaIndex in 0 until schemaCount)
            for (propertyIndex in 0 until propertiesPerSchema)
                xmpMeta.setProperty(
                    schemaNamespaces[schemaIndex],
                    "testProperty$propertyIndex",
                    "value-$schemaIndex-$propertyIndex-with-some-length"
                )

        return XMPMetaFactory.serializeToString(xmpMeta, SerializeOptions())
    }

    /**
     * Builds a main packet that references extended data through the element form.
     */
    fun createMainPacketWithReference(guid: String): String = """
        <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
          <rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title>Titel</dc:title>
          </rdf:Description>
          <rdf:Description rdf:about="" xmlns:xmpNote="http://ns.adobe.com/xmp/note/">
            <xmpNote:HasExtendedXMP>$guid</xmpNote:HasExtendedXMP>
          </rdf:Description>
        </rdf:RDF>
    """.trimIndent()

    /**
     * Extracts the GUID of the `xmpNote:HasExtendedXMP` reference of the main packet.
     */
    fun findReferenceGuid(mainPacket: String): String {

        val match = Regex("<xmpNote:HasExtendedXMP>([0-9A-Fa-f]{32})</xmpNote:HasExtendedXMP>")
            .find(mainPacket)

        return requireNotNull(match?.groupValues?.get(1)) { "No reference found in main packet" }
    }

    /**
     * Verifies that every property of the test packet is readable with its original value.
     */
    fun assertAllPropertiesPresent(xmpMeta: XMPMeta, schemaCount: Int, propertiesPerSchema: Int) {

        for (schemaIndex in 0 until schemaCount) {

            val namespace = schemaNamespaces[schemaIndex]

            for (propertyIndex in 0 until propertiesPerSchema) {

                assertEquals(
                    expected = "value-$schemaIndex-$propertyIndex-with-some-length",
                    actual = xmpMeta.getPropertyString(namespace, "testProperty$propertyIndex"),
                    message = "schema $schemaIndex, property $propertyIndex"
                )
            }
        }
    }
}
