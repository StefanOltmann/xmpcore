package de.stefan_oltmann.xmp

import de.stefan_oltmann.xmp.internal.Md5
import de.stefan_oltmann.xmp.internal.XMPErrorConst
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests the resolution and validation of the `xmpNote:HasExtendedXMP` reference that links a
 * main packet to its extended data. The reference is namespace-aware, must resolve to exactly
 * one GUID and must decode to valid UTF-8.
 */
class XMPMetaExtendedXmpReferenceTest {

    /**
     * The reference is resolved through the namespace of its prefix, so a packet that binds
     * the extended XMP namespace to another prefix still merges its extended data instead of
     * silently dropping it.
     */
    @Test
    fun testAssembleFindsReferenceUnderAnotherPrefix() {

        val partition = createOversizedPartition()

        val rePrefixed = partition.mainPacket
            .replace("xmlns:xmpNote=", "xmlns:note=")
            .replace("xmpNote:HasExtendedXMP", "note:HasExtendedXMP")

        assertTrue(rePrefixed.contains("note:HasExtendedXMP"))

        val merged = XMPMetaFactory.assemblePacket(rePrefixed, partition.extendedChunks)

        assertFalse(merged.contains("HasExtendedXMP"))

        ExtendedXmpTestPackets.assertAllPropertiesPresent(
            XMPMetaFactory.parseFromString(merged),
            ExtendedXmpTestPackets.schemaNamespaces.size,
            5
        )
    }

    /**
     * A packet that references two different extended XMP GUIDs is contradictory: merging
     * only one of them would silently lose the other data, so it must fail loudly.
     */
    @Test
    fun testAssembleWithMultipleReferencedGuidsThrows() {

        val partition = createOversizedPartition()

        val originalGuid = ExtendedXmpTestPackets.findReferenceGuid(partition.mainPacket)

        val secondGuid = if (originalGuid.equals("F".repeat(32), ignoreCase = true))
            "E".repeat(32) else "F".repeat(32)

        val secondReference = """<rdf:Description rdf:about="" """ +
            """xmlns:xmpNote="${XMPConst.NS_XMP_NOTE}">""" +
            "<xmpNote:HasExtendedXMP>$secondGuid</xmpNote:HasExtendedXMP>" +
            "</rdf:Description>"

        val withSecondReference = partition.mainPacket.replace(
            "</rdf:RDF>",
            secondReference + "</rdf:RDF>"
        )

        val exception = assertFailsWith<XMPException> {
            XMPMetaFactory.assemblePacket(withSecondReference, partition.extendedChunks)
        }

        assertEquals(XMPErrorConst.BADXMP, exception.errorCode)
    }

    /**
     * A chunk of a foreign GUID belongs to another packet and is ignored even when its own
     * header is corrupt, because validating foreign data would reject a file that is fine.
     */
    @Test
    fun testAssembleIgnoresCorruptedChunksOfForeignGuid() {

        val partition = createOversizedPartition()

        val foreignPartition = createOversizedPartition(propertiesPerSchema = 4)

        val foreignChunk = foreignPartition.extendedChunks.first().copyOf()

        /* Damage the signature, which is not needed to identify the chunk's GUID. */
        foreignChunk[0] = 'x'.code.toByte()

        val merged = XMPMetaFactory.assemblePacket(
            partition.mainPacket,
            listOf(foreignChunk) + partition.extendedChunks
        )

        ExtendedXmpTestPackets.assertAllPropertiesPresent(
            XMPMetaFactory.parseFromString(merged),
            ExtendedXmpTestPackets.schemaNamespaces.size,
            5
        )
    }

    /**
     * Extended data is UTF-8 by specification. Replacing invalid sequences with U+FFFD would
     * silently corrupt property values, so the merge must reject them.
     */
    @Test
    fun testAssembleWithInvalidUtf8ExtendedDataThrows() {

        val invalidData = createExtendedDataWithInvalidUtf8()

        val guid = Md5.toHexString(Md5.digest(invalidData)).uppercase()

        val mainPacket = ExtendedXmpTestPackets.createMainPacketWithReference(guid)

        val exception = assertFailsWith<XMPException> {
            XMPMetaFactory.assemblePacket(mainPacket, listOf(createChunk(guid, invalidData)))
        }

        assertEquals(XMPErrorConst.BADXMP, exception.errorCode)
    }

    /**
     * Builds an oversized packet that is partitioned into a main packet and chunks.
     */
    private fun createOversizedPartition(propertiesPerSchema: Int = 5): XmpPacketPartition =
        XMPMetaFactory.partitionPacket(
            ExtendedXmpTestPackets.createPacket(
                ExtendedXmpTestPackets.schemaNamespaces.size,
                propertiesPerSchema
            ),
            ExtendedXmpTestPackets.MAX_MAIN_PACKET_BYTES,
            ExtendedXmpTestPackets.MAX_EXTENDED_CHUNK_BYTES
        )

    /**
     * Builds a valid extended packet whose `dc:source` value contains an invalid UTF-8
     * sequence, so the failure is caused by the decoding and not by the XML structure.
     */
    private fun createExtendedDataWithInvalidUtf8(): ByteArray {

        val prefix = """<x:xmpmeta xmlns:x="adobe:ns:meta/">""" +
            """<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">""" +
            """<rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/">""" +
            "<dc:source>"

        val suffix = "</dc:source></rdf:Description></rdf:RDF></x:xmpmeta>"

        return prefix.encodeToByteArray() +
            byteArrayOf('a'.code.toByte(), 0xC3.toByte(), '('.code.toByte(), 'b'.code.toByte()) +
            suffix.encodeToByteArray()
    }

    /**
     * Builds one extended XMP chunk that carries the given data as a single slice.
     */
    private fun createChunk(guid: String, data: ByteArray): ByteArray {

        val signature = "http://ns.adobe.com/xmp/extension/\u0000".encodeToByteArray()

        val chunk = ByteArray(signature.size + 32 + 4 + 4 + data.size)

        signature.copyInto(chunk)
        guid.encodeToByteArray().copyInto(chunk, signature.size)

        writeIntBE(data.size, chunk, signature.size + 32)
        writeIntBE(0, chunk, signature.size + 32 + 4)

        data.copyInto(chunk, signature.size + 32 + 4 + 4)

        return chunk
    }

    /**
     * Writes a big-endian int at the given offset.
     */
    private fun writeIntBE(value: Int, target: ByteArray, offset: Int) {

        target[offset] = (value shr 24).toByte()
        target[offset + 1] = (value shr 16).toByte()
        target[offset + 2] = (value shr 8).toByte()
        target[offset + 3] = value.toByte()
    }
}
