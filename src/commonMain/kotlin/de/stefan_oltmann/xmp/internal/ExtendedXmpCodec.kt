package de.stefan_oltmann.xmp.internal

import de.stefan_oltmann.xmp.XMPConst
import de.stefan_oltmann.xmp.XMPException
import de.stefan_oltmann.xmp.XmpPacketPartition
import nl.adaptivity.xmlutil.dom.NodeConsts
import nl.adaptivity.xmlutil.dom2.Element
import nl.adaptivity.xmlutil.dom2.Node
import nl.adaptivity.xmlutil.dom2.Text
import nl.adaptivity.xmlutil.dom2.attributes
import nl.adaptivity.xmlutil.dom2.childNodes
import nl.adaptivity.xmlutil.dom2.data
import nl.adaptivity.xmlutil.dom2.length
import nl.adaptivity.xmlutil.dom2.localName
import nl.adaptivity.xmlutil.dom2.namespaceURI
import nl.adaptivity.xmlutil.dom2.nodeType
import nl.adaptivity.xmlutil.dom2.prefix
import nl.adaptivity.xmlutil.dom2.value

/**
 * Implements the Adobe extended XMP scheme: oversized XMP packets are split into a main
 * packet that keeps as many whole `rdf:Description` blocks as fit into a size limit and
 * references the remaining data through `xmpNote:HasExtendedXMP`; the moved blocks are
 * serialized into chunks that carry the MD5 GUID of the extended data, its total length and
 * one slice of the data each. This is the mechanism specified by Adobe (XMP specification)
 * and is read by ExifTool, Photoshop and Lightroom.
 */
@Suppress("TooManyFunctions")
internal object ExtendedXmpCodec {

    /**
     * The signature every extended XMP chunk starts with.
     */
    private const val CHUNK_SIGNATURE = "http://ns.adobe.com/xmp/extension/\u0000"

    /**
     * The GUID of an extended XMP packet is a 32-character hexadecimal string.
     */
    private const val GUID_LENGTH = 32

    private const val TOTAL_LENGTH_BYTES = 4

    private const val OFFSET_BYTES = 4

    /**
     * Byte length of the chunk header: signature, GUID, total length and offset.
     */
    private val CHUNK_HEADER_BYTES =
        CHUNK_SIGNATURE.encodeToByteArray().size + GUID_LENGTH + TOTAL_LENGTH_BYTES + OFFSET_BYTES

    private const val RDF_OPEN_TAG = "<rdf:RDF"

    private const val RDF_CLOSE_TAG = "</rdf:RDF>"

    private const val DESCRIPTION_OPEN_TAG = "<rdf:Description"

    private const val DESCRIPTION_CLOSE_TAG = "</rdf:Description>"

    /**
     * Characters that may follow the `rdf:Description` tag name: the tag end and the
     * self-closing slash.
     */
    private val DESCRIPTION_TAG_NAME_END_CHARS = setOf('>', '/')

    /**
     * Minimal self-contained wrapper for the extended data. The moved `rdf:Description`
     * blocks declare their own namespaces, so no further declarations are required here.
     */
    private const val MINIMAL_HEADER =
        """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">"""

    private const val MINIMAL_FOOTER = "</rdf:RDF></x:xmpmeta>"

    private const val PACKET_END_MARKER = "<?xpacket end="

    /**
     * The local name of the property that references an extended XMP packet. The prefix is
     * resolved through the document's namespace declarations, because any prefix bound to
     * [XMPConst.NS_XMP_NOTE] may be used.
     */
    private const val HAS_EXTENDED_XMP = "HasExtendedXMP"

    /**
     * The GUID of an extended XMP packet is a 32-character hexadecimal string.
     */
    private val GUID_REGEX = Regex("[0-9A-Fa-f]{32}")

    /**
     * Splits the given packet when it exceeds [maxMainPacketBytes]. The packet terminator
     * always starts its own line in the returned main packet. Packets that fit are returned
     * without extended chunks and keep their original bytes, so a container rewrite stays
     * byte-identical apart from a removed stale reference, which would point at chunks that
     * are never emitted. Only a packet that exceeds the limit has its in-place editing
     * padding collapsed into the canonical line break, because the padding would distort
     * the size measurement.
     *
     * @param packet the serialized XMP packet to split.
     * @param maxMainPacketBytes the maximum UTF-8 byte size of the main packet.
     * @param maxExtendedChunkBytes the maximum number of extended data bytes per chunk; the
     * chunk header on top of it must fit into the container's storage unit as well.
     * @return Returns the main packet and the extended chunks, in order.
     * @throws XMPException if the packet exceeds the limit but uses RDF structures the
     * splitter cannot partition.
     */
    fun partition(
        packet: String,
        maxMainPacketBytes: Int,
        maxExtendedChunkBytes: Int
    ): XmpPacketPartition {

        /*
         * Checked as XMPException, not require(): the public entry point
         * promises that only XMPException escapes, and callers dispatch on
         * the error code.
         */
        if (maxMainPacketBytes <= 0)
            throw XMPException(
                "Max main packet bytes must be positive: $maxMainPacketBytes",
                XMPErrorConst.BADPARAM
            )

        if (maxExtendedChunkBytes <= 0)
            throw XMPException(
                "Max extended chunk bytes must be positive: $maxExtendedChunkBytes",
                XMPErrorConst.BADPARAM
            )

        val references = findExtendedXmpReferences(packet)

        val withoutStaleReference = removeStaleExtendedXmpReference(packet, references)

        val canonicalPacket = ensureTerminatorOnOwnLine(withoutStaleReference)

        if (canonicalPacket.encodeToByteArray().size <= maxMainPacketBytes)
            return XmpPacketPartition(canonicalPacket, emptyList())

        val strippedPacket = stripPadding(withoutStaleReference)

        if (strippedPacket.encodeToByteArray().size <= maxMainPacketBytes)
            return XmpPacketPartition(strippedPacket, emptyList())

        return splitPacket(strippedPacket, maxMainPacketBytes, maxExtendedChunkBytes)
    }

    /**
     * Merges a main packet that references extended XMP data with its chunks into one packet,
     * validating that the chunks are complete, contiguous and match the declared MD5 GUID.
     * The consumed reference is removed from the result, because it would point at extension
     * chunks that no longer exist after a rewrite of the merged packet.
     *
     * A packet without a reference is returned unchanged and the chunks are ignored.
     *
     * @param mainPacket the serialized main packet.
     * @param extendedChunks the raw extended XMP chunks in Adobe's chunk format, in any order.
     * @return Returns the merged packet text, ready for [XMPMetaFactory.parseFromString].
     * @throws XMPException if the reference cannot be satisfied or the chunks are corrupt.
     */
    fun merge(mainPacket: String, extendedChunks: List<ByteArray>): String {

        val references = findExtendedXmpReferences(mainPacket)

        val guid = resolveExtendedXmpGuid(references) ?: return mainPacket

        if (extendedChunks.isEmpty())
            throw XMPException(
                "The XMP packet references extended data (GUID $guid), but no extended XMP chunks exist.",
                XMPErrorConst.BADXMP
            )

        /* Chunks of a foreign GUID belong to another packet and are ignored. */
        val matchingFragments = extendedChunks.mapNotNull { chunk -> decodeChunk(chunk, guid) }

        if (matchingFragments.isEmpty())
            throw XMPException(
                "The XMP packet references extended data (GUID $guid), but no extended XMP chunk " +
                    "with this GUID exists.",
                XMPErrorConst.BADXMP
            )

        val extendedBytes = assembleChunks(guid, matchingFragments)

        val mergedPacket = injectExtendedDescriptions(
            mainPacket,
            decodeExtendedData(extendedBytes, guid),
            guid
        )

        return removeStaleExtendedXmpReference(mergedPacket, references)
    }

    /**
     * Splits an oversized packet into its `rdf:Description` blocks and returns the partition
     * with the reference description in the main packet and the chunked extended data.
     */
    private fun splitPacket(
        cleanedPacket: String,
        maxMainPacketBytes: Int,
        maxExtendedChunkBytes: Int
    ): XmpPacketPartition {

        val headerEnd = locateTagEnd(cleanedPacket, RDF_OPEN_TAG)

        val footerStart = cleanedPacket.indexOf(RDF_CLOSE_TAG)

        if (headerEnd == -1 || footerStart == -1 || headerEnd > footerStart)
            throw XMPException(
                "The XMP packet has an unexpected structure and cannot be split into main and " +
                    "extended data.",
                XMPErrorConst.BADXMP
            )

        val header = cleanedPacket.substring(0, headerEnd)
        val footer = cleanedPacket.substring(footerStart)
        val content = cleanedPacket.substring(headerEnd, footerStart)

        /*
         * The stale-reference pass above already removed the references this
         * library writes (attribute form inside start tags, element form with
         * a GUID value), context-checked. A blanket filter for the marker text
         * here would delete whole descriptions whose user data merely contains
         * the marker string, so the blocks pass through as they are.
         */
        val blocks = splitDescriptions(content)

        val (keptBlocks, movedBlocks) = selectBlocks(
            blocks,
            header,
            footer,
            maxMainPacketBytes
        )

        /*
         * Only the main packet must fit into the size limit. The extended data is chunked and
         * reassembled before parsing, so moving everything out is always possible. Readers
         * that ignore extended XMP see an almost empty main packet then, but they would
         * truncate or reject oversized metadata anyway.
         */
        if (movedBlocks.isEmpty())
            return XmpPacketPartition(header + blocks.joinToString("") + footer, emptyList())

        val extendedBytes = (MINIMAL_HEADER + movedBlocks.joinToString("") + MINIMAL_FOOTER)
            .encodeToByteArray()

        val guid = Md5.toHexString(Md5.digest(extendedBytes)).uppercase()

        val mainPacketXml = header + keptBlocks.joinToString("") +
            buildReferenceDescription(guid) + footer

        return XmpPacketPartition(
            mainPacketXml,
            createChunks(guid, extendedBytes, maxExtendedChunkBytes)
        )
    }

    /**
     * Selects the description blocks that stay in the main packet: like ExifTool, the
     * smallest blocks are kept first, so as much as possible remains readable by simple
     * tools. Returns the kept blocks and the blocks to move into the extended data.
     */
    private fun selectBlocks(
        blocks: List<String>,
        header: String,
        footer: String,
        maxMainPacketBytes: Int
    ): Pair<List<String>, List<String>> {

        val referenceDescriptionTemplate = buildReferenceDescription("0".repeat(GUID_LENGTH))

        val fixedMainBytes = (header + footer + referenceDescriptionTemplate).encodeToByteArray().size

        val sortedIndexes = blocks.withIndex()
            .sortedBy { (_, block) -> block.encodeToByteArray().size }

        var usedBytes = fixedMainBytes

        var keepCount = 0

        for ((_, block) in sortedIndexes) {

            val blockSize = block.encodeToByteArray().size

            if (usedBytes + blockSize > maxMainPacketBytes)
                break

            usedBytes += blockSize

            keepCount++
        }

        /* Selection works on indexes, so structurally identical blocks cannot alias. */
        val keptIndexes = sortedIndexes
            .take(keepCount)
            .map { (index, _) -> index }
            .toSet()

        val keptBlocks = sortedIndexes.take(keepCount).map { (_, block) -> block }

        val movedBlocks = blocks.filterIndexed { index, _ -> index !in keptIndexes }

        return keptBlocks to movedBlocks
    }

    /**
     * Builds the ready-to-embed chunks for the extended data: identifier, GUID, total length,
     * offset and one slice of the data each.
     */
    private fun createChunks(
        guid: String,
        extendedBytes: ByteArray,
        maxExtendedChunkBytes: Int
    ): List<ByteArray> {

        val signatureBytes = CHUNK_SIGNATURE.encodeToByteArray()
        val guidBytes = guid.encodeToByteArray()

        val chunks = mutableListOf<ByteArray>()

        var offset = 0

        do {

            val chunkEnd = minOf(offset + maxExtendedChunkBytes, extendedBytes.size)

            val dataSize = chunkEnd - offset

            val chunk = ByteArray(CHUNK_HEADER_BYTES + dataSize)

            signatureBytes.copyInto(chunk)
            guidBytes.copyInto(chunk, signatureBytes.size)

            writeIntBE(extendedBytes.size, chunk, signatureBytes.size + GUID_LENGTH)
            writeIntBE(offset, chunk, signatureBytes.size + GUID_LENGTH + TOTAL_LENGTH_BYTES)

            extendedBytes.copyInto(chunk, CHUNK_HEADER_BYTES, offset, chunkEnd)

            chunks.add(chunk)

            offset = chunkEnd
        } while (offset < extendedBytes.size)

        return chunks
    }

    /**
     * Decodes one chunk: signature, GUID, total length of the complete extended data, the
     * offset of this chunk inside that data and the data slice itself.
     *
     * The GUID sits at a fixed offset, so it is read before the rest of the header is
     * validated. Chunks of a foreign GUID are skipped without ever validating their data,
     * because they belong to another packet and cannot corrupt this one.
     *
     * @return Returns the decoded fragment, or null if the chunk belongs to another GUID.
     */
    private fun decodeChunk(chunk: ByteArray, expectedGuid: String): ExtendedXmpFragment? {

        val signatureBytes = CHUNK_SIGNATURE.encodeToByteArray()

        val guidEnd = signatureBytes.size + GUID_LENGTH

        if (chunk.size < guidEnd)
            throw XMPException(
                "Invalid extended XMP chunk: truncated header.",
                XMPErrorConst.BADXMP
            )

        val guid = chunk.decodeToString(signatureBytes.size, guidEnd)

        if (!guid.equals(expectedGuid, ignoreCase = true))
            return null

        if (chunk.size < CHUNK_HEADER_BYTES || !chunk.startsWith(signatureBytes))
            throw XMPException(
                "Invalid extended XMP chunk: wrong signature or truncated header.",
                XMPErrorConst.BADXMP
            )

        val totalLength = readIntBE(chunk, guidEnd)

        val offset = readIntBE(chunk, guidEnd + TOTAL_LENGTH_BYTES)

        return ExtendedXmpFragment(guid, totalLength, offset, chunk.copyOfRange(CHUNK_HEADER_BYTES, chunk.size))
    }

    /**
     * Decodes the assembled extended data, which is UTF-8 by specification. Invalid sequences
     * fail the merge instead of turning into U+FFFD and silently corrupting property values.
     */
    private fun decodeExtendedData(extendedBytes: ByteArray, guid: String): String =
        try {
            extendedBytes.decodeToString(throwOnInvalidSequence = true)
        } catch (ex: CharacterCodingException) {
            throw XMPException(
                "The extended XMP data referenced by GUID $guid is not valid UTF-8.",
                XMPErrorConst.BADXMP,
                ex
            )
        }

    /**
     * Sorts the fragments by offset and verifies that the assembly is contiguous, complete
     * and matches the declared MD5 GUID, so missing or corrupted chunks fail loudly instead
     * of producing silently shifted or truncated metadata.
     */
    private fun assembleChunks(guid: String, fragments: List<ExtendedXmpFragment>): ByteArray {

        val declaredLength = fragments.first().totalLength

        val mismatchedLength = fragments.firstOrNull { fragment ->
            fragment.totalLength != declaredLength
        }

        if (mismatchedLength != null)
            throw XMPException(
                "Inconsistent extended XMP total length: ${mismatchedLength.totalLength} " +
                    "(expected $declaredLength).",
                XMPErrorConst.BADXMP
            )

        val sortedFragments = fragments.sortedBy { fragment -> fragment.offset }

        var expectedOffset = 0

        for (fragment in sortedFragments) {

            if (fragment.offset != expectedOffset)
                throw XMPException(
                    "The extended XMP chunks are not contiguous: expected offset " +
                        "$expectedOffset, got ${fragment.offset}.",
                    XMPErrorConst.BADXMP
                )

            expectedOffset += fragment.data.size
        }

        /*
         * The chunks may be internally consistent yet collectively shorter
         * or longer than the declared total - accepting such an assembly
         * would pass truncated data off as a complete extended packet.
         */
        if (expectedOffset != declaredLength)
            throw XMPException(
                "The extended XMP chunks assemble to $expectedOffset bytes, " +
                    "but the declared total length is $declaredLength.",
                XMPErrorConst.BADXMP
            )

        val extendedBytes = ByteArray(expectedOffset)

        var position = 0

        for (fragment in sortedFragments) {

            fragment.data.copyInto(extendedBytes, position)

            position += fragment.data.size
        }

        val actualDigest = Md5.toHexString(Md5.digest(extendedBytes))

        if (!actualDigest.equals(guid, ignoreCase = true))
            throw XMPException(
                "The MD5 checksum of the extended XMP data does not match the GUID $guid " +
                    "declared by the main packet.",
                XMPErrorConst.BADXMP
            )

        return extendedBytes
    }

    /**
     * Inserts the `rdf:Description` elements of the extended data into the main packet, so
     * both parse as one metadata tree afterwards.
     */
    private fun injectExtendedDescriptions(
        mainPacket: String,
        extendedXml: String,
        guid: String
    ): String {

        val innerStart = locateTagEnd(extendedXml, RDF_OPEN_TAG)

        val innerEnd = extendedXml.indexOf(RDF_CLOSE_TAG, innerStart)

        if (innerStart == -1 || innerEnd == -1)
            throw XMPException(
                "The extended XMP data referenced by GUID $guid has no RDF content.",
                XMPErrorConst.BADXMP
            )

        val descriptions = extendedXml.substring(innerStart, innerEnd)

        val insertionPoint = mainPacket.lastIndexOf(RDF_CLOSE_TAG)

        if (insertionPoint == -1)
            throw XMPException(
                "The main XMP packet referencing extended data (GUID $guid) has no RDF content.",
                XMPErrorConst.BADXMP
            )

        return mainPacket.substring(0, insertionPoint) + descriptions +
            mainPacket.substring(insertionPoint)
    }

    /**
     * Removes the `HasExtendedXMP` references of the given namespaces from the packet. Empty
     * `rdf:Description` wrappers of a removed reference are legal RDF and remain. The
     * attribute-form pattern is only rewritten at an attribute-name position inside a start
     * tag; the same character sequence inside an element's text content or an attribute value
     * is user data, because quotes are not escaped there, and survives untouched.
     *
     * @param packet the serialized packet to clean.
     * @param references the references found in the packet; their prefixes select the
     * namespace-prefixed forms to remove.
     */
    private fun removeStaleExtendedXmpReference(
        packet: String,
        references: List<ExtendedXmpReference>
    ): String {

        if (references.isEmpty())
            return packet

        var result = packet

        for (prefix in references.mapNotNull { reference -> reference.prefix }.toSet()) {

            val referenceName = Regex.escape(prefix) + ":" + HAS_EXTENDED_XMP

            val attributeRegex = Regex("""$referenceName\s*=\s*["'][^"']*["']""")

            result = attributeRegex.replace(result) { match ->
                val position = match.range.first

                if (isInsideStartTag(result, position) && isAtAttributeNamePosition(result, position))
                    "" else match.value
            }
        }

        for (prefix in references.map { reference -> reference.prefix }.toSet()) {

            val referenceName = if (prefix == null) HAS_EXTENDED_XMP
            else Regex.escape(prefix) + ":" + HAS_EXTENDED_XMP

            result = Regex("<$referenceName(?:\\s[^>]*)?>[^<]*</$referenceName>").replace(result, "")
        }

        return result
    }

    /**
     * Checks whether a position sits inside a start tag, where an attribute can legally
     * appear. A closing bracket between the last opening bracket and the position means
     * the position is in text content.
     */
    private fun isInsideStartTag(packet: String, position: Int): Boolean {

        val tagStart = packet.lastIndexOf('<', position - 1)

        if (tagStart < 0)
            return false

        val closeIndex = packet.indexOf('>', tagStart + 1)

        return closeIndex == -1 || closeIndex >= position
    }

    /**
     * Checks whether a position sits at the name of an attribute. A match inside an attribute
     * value is user data: the value may not contain its surrounding quote character, but it
     * may contain the other one literally. The preceding non-space character must therefore
     * end the tag name or close the previous attribute's value, and no quote may be open at
     * the position.
     */
    private fun isAtAttributeNamePosition(packet: String, position: Int): Boolean {

        val tagStart = packet.lastIndexOf('<', position - 1)

        if (tagStart < 0)
            return false

        var openQuote: Char? = null
        var index = tagStart + 1

        while (index < position) {

            val character = packet[index]

            if (openQuote == null) {
                if (character == '"' || character == '\'')
                    openQuote = character
            } else if (character == openQuote) {
                openQuote = null
            }

            index++
        }

        if (openQuote != null)
            return false

        var previous = position - 1

        while (previous > tagStart && packet[previous].isWhitespace())
            previous--

        if (previous == tagStart)
            return false

        if (packet[previous] == '"' || packet[previous] == '\'')
            return true

        var tagNameEnd = tagStart + 1

        while (tagNameEnd < position) {

            val character = packet[tagNameEnd]

            if (character.isWhitespace() || character == '>' || character == '/')
                break

            tagNameEnd++
        }

        return previous == tagNameEnd - 1
    }

    /**
     * Adds the line break before the packet terminator processing instruction when the
     * terminator does not already start on its own line, so every returned packet keeps the
     * canonical layout. Whitespace that shares the content's line is replaced, while
     * in-place editing padding with line breaks of its own stays untouched.
     */
    private fun ensureTerminatorOnOwnLine(packet: String): String {

        val endIndex = packet.indexOf(PACKET_END_MARKER)

        if (endIndex == -1)
            return packet

        var runStart = endIndex

        while (runStart > 0 && packet[runStart - 1].isWhitespace())
            runStart--

        if (packet.indexOf('\n', runStart) in runStart until endIndex)
            return packet

        return packet.substring(0, runStart) + "\n" + packet.substring(endIndex)
    }

    /**
     * Collapses the in-place editing padding between the XMP content and the packet terminator
     * processing instruction into the single canonical line break, so `</x:xmpmeta>` and the
     * terminator keep sitting on their own lines. The padding itself carries no information
     * and must not distort the size measurement of the partitioning.
     */
    private fun stripPadding(packet: String): String {

        val endIndex = packet.indexOf(PACKET_END_MARKER)

        if (endIndex == -1)
            return packet

        var contentEnd = endIndex

        while (contentEnd > 0 && packet[contentEnd - 1].isWhitespace())
            contentEnd--

        return packet.substring(0, contentEnd) + "\n" + packet.substring(endIndex)
    }

    /**
     * Finds the `HasExtendedXMP` references of the packet in both serialization forms that
     * writers emit: the attribute form and the element form. The namespace is resolved by the
     * XML parser, so any prefix bound to [XMPConst.NS_XMP_NOTE] is recognized and marker text
     * inside a value is not.
     *
     * @return Returns the references in document order, empty if the packet has none.
     */
    private fun findExtendedXmpReferences(packet: String): List<ExtendedXmpReference> {

        if (!packet.contains(HAS_EXTENDED_XMP))
            return emptyList()

        val references = mutableListOf<ExtendedXmpReference>()

        collectExtendedXmpReferences(DomParser.parseDocumentFromString(packet), references)

        return references
    }

    /**
     * Collects the `HasExtendedXMP` elements and attributes of the given subtree.
     */
    private fun collectExtendedXmpReferences(
        node: Node,
        into: MutableList<ExtendedXmpReference>
    ) {

        if (node.nodeType == NodeConsts.ELEMENT_NODE) {

            val element = node as Element

            if (element.namespaceURI == XMPConst.NS_XMP_NOTE && element.localName == HAS_EXTENDED_XMP)
                into.add(ExtendedXmpReference(element.prefix, readText(element)))

            val attributes = element.attributes

            for (index in 0 until attributes.getLength()) {

                val attribute = attributes.item(index) ?: continue

                if (
                    attribute.namespaceURI == XMPConst.NS_XMP_NOTE &&
                    attribute.localName == HAS_EXTENDED_XMP
                )
                    into.add(ExtendedXmpReference(attribute.prefix, attribute.value))
            }
        }

        for (index in 0 until node.childNodes.length) {

            val child = requireNotNull(node.childNodes.item(index))

            collectExtendedXmpReferences(child, into)
        }
    }

    /**
     * Returns the text content of the element, which carries the GUID in the element form.
     */
    private fun readText(element: Element): String {

        val builder = StringBuilder()

        for (index in 0 until element.childNodes.length) {

            val child = requireNotNull(element.childNodes.item(index))

            if (child.nodeType == NodeConsts.TEXT_NODE)
                builder.append((child as Text).data)
        }

        return builder.toString()
    }

    /**
     * Resolves the one GUID referenced by the packet. A packet that references more than one
     * distinct GUID or an invalid GUID is contradictory and fails instead of merging only one
     * of the referenced datasets.
     *
     * @return Returns the GUID, or null if the packet does not reference extended data.
     */
    private fun resolveExtendedXmpGuid(references: List<ExtendedXmpReference>): String? {

        if (references.isEmpty())
            return null

        val guids = references
            .map { reference -> reference.guid.trim().uppercase() }
            .toSet()

        if (guids.size > 1)
            throw XMPException(
                "The XMP packet references more than one extended XMP GUID: " +
                    guids.sorted().joinToString(", "),
                XMPErrorConst.BADXMP
            )

        val guid = guids.single()

        if (!GUID_REGEX.matches(guid))
            throw XMPException(
                "The XMP packet has an invalid extended XMP GUID: $guid",
                XMPErrorConst.BADXMP
            )

        return guid
    }

    /**
     * Splits the content between the `rdf:RDF` tags into its top-level `rdf:Description`
     * blocks. A nested description inside a struct belongs to the surrounding block, so the
     * scan tracks the element depth instead of matching the opening tag as plain text.
     * Content outside a top-level description block would be dropped from the extended data
     * and therefore fails the split.
     */
    private fun splitDescriptions(content: String): List<String> {

        val blocks = mutableListOf<String>()

        var position = 0

        while (position < content.length) {

            val blockStart = findDescriptionStart(content, position)

            if (blockStart == -1) {

                if (content.substring(position).isNotBlank())
                    throw unrecognizedContentException()

                break
            }

            if (content.substring(position, blockStart).isNotBlank())
                throw unrecognizedContentException()

            val blockEnd = findDescriptionEnd(content, blockStart)

            blocks.add(content.substring(blockStart, blockEnd))

            position = blockEnd
        }

        return blocks
    }

    /**
     * Builds the exception for RDF content the splitter cannot assign to a top-level
     * description block.
     */
    private fun unrecognizedContentException(): XMPException =
        XMPException(
            "The XMP packet uses RDF structures this writer cannot split into main and " +
                "extended data.",
            XMPErrorConst.BADXMP
        )

    /**
     * Returns the index of the next `rdf:Description` start tag at or behind [from], or -1.
     * The character behind the tag name must end it, so longer names do not match.
     */
    private fun findDescriptionStart(content: String, from: Int): Int {

        var index = content.indexOf(DESCRIPTION_OPEN_TAG, from)

        while (index != -1) {

            val following = content.getOrNull(index + DESCRIPTION_OPEN_TAG.length)

            if (following == null || following in DESCRIPTION_TAG_NAME_END_CHARS || following.isWhitespace())
                return index

            index = content.indexOf(DESCRIPTION_OPEN_TAG, index + 1)
        }

        return -1
    }

    /**
     * Returns the index behind the tag that closes the top-level description starting at
     * [start]. Nested descriptions increase the depth; a self-closing top-level description
     * is its own block.
     */
    private fun findDescriptionEnd(content: String, start: Int): Int {

        var depth = 0

        var position = start

        while (position < content.length) {

            val nextStart = findDescriptionStart(content, position)

            val nextEnd = content.indexOf(DESCRIPTION_CLOSE_TAG, position)

            if (nextStart != -1 && (nextEnd == -1 || nextStart < nextEnd)) {

                val tagEnd = findTagEnd(content, nextStart)

                val tag = content.substring(nextStart, tagEnd)

                if (tag.trimEnd().endsWith("/>")) {

                    if (depth == 0)
                        return tagEnd
                } else {

                    depth++
                }

                position = tagEnd
            } else if (nextEnd != -1) {

                depth--

                if (depth < 0)
                    break

                position = nextEnd + DESCRIPTION_CLOSE_TAG.length

                if (depth == 0)
                    return position
            } else {

                break
            }
        }

        throw XMPException(
            "The XMP packet has an unterminated rdf:Description and cannot be split into " +
                "main and extended data.",
            XMPErrorConst.BADXMP
        )
    }

    /**
     * Returns the index behind the `>` that ends the tag starting at [tagStart], ignoring
     * brackets inside quoted attribute values.
     */
    private fun findTagEnd(content: String, tagStart: Int): Int {

        var quote = '\u0000'

        var position = tagStart + 1

        while (position < content.length) {

            val ch = content[position]

            if (quote != '\u0000') {

                if (ch == quote)
                    quote = '\u0000'
            } else if (ch == '"' || ch == '\'') {

                quote = ch
            } else if (ch == '>') {

                return position + 1
            }

            position++
        }

        throw XMPException(
            "The XMP packet has an unterminated tag and cannot be split into main and " +
                "extended data.",
            XMPErrorConst.BADXMP
        )
    }

    /**
     * Builds the `rdf:Description` element that links the main packet to its extended data
     * through the given GUID, using the same serialization form as ExifTool.
     */
    private fun buildReferenceDescription(guid: String): String =
        """<rdf:Description rdf:about="" xmlns:xmpNote="${XMPConst.NS_XMP_NOTE}">""" +
            "<xmpNote:HasExtendedXMP>$guid</xmpNote:HasExtendedXMP>" +
            "</rdf:Description>"

    /**
     * Returns the index behind the `>` of the given tag's first occurrence.
     */
    private fun locateTagEnd(xml: String, tagName: String): Int {

        val tagStart = xml.indexOf(tagName)

        if (tagStart == -1)
            return -1

        val tagEnd = xml.indexOf('>', tagStart)

        return if (tagEnd == -1) -1 else tagEnd + 1
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {

        if (size < prefix.size)
            return false

        for (index in prefix.indices)
            if (this[index] != prefix[index])
                return false

        return true
    }

    @Suppress("MagicNumber")
    private fun readIntBE(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    @Suppress("MagicNumber")
    private fun writeIntBE(value: Int, target: ByteArray, offset: Int) {

        target[offset] = (value shr 24).toByte()
        target[offset + 1] = (value shr 16).toByte()
        target[offset + 2] = (value shr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    /**
     * One `HasExtendedXMP` reference of a packet, with the prefix that serialized it.
     */
    private class ExtendedXmpReference(
        val prefix: String?,
        val guid: String
    )

    /**
     * One decoded slice of Adobe extended XMP data.
     */
    private class ExtendedXmpFragment(
        val guid: String,
        val totalLength: Int,
        val offset: Int,
        val data: ByteArray
    )
}
