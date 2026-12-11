package de.stefan_oltmann.xmp

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Verifies that characters that XML forbids never reach a serialized packet. The repair
 * happens at set time, so even a strict parser like the JDK's accepts the output.
 */
class XMPIllegalCharacterTest {

    /**
     * U+FFFE, U+FFFF and lone surrogates are replaced with spaces, so the strict JDK parser
     * reads the packet instead of rejecting it.
     */
    @Test
    fun testIllegalCharactersAreNotWritten() {

        val xmpMeta = XMPMetaFactory.create()

        xmpMeta.setProperty(XMPConst.NS_XMP, "nonCharacterMark", "a\uFFFEb")
        xmpMeta.setProperty(XMPConst.NS_XMP, "lastNonCharacter", "a\uFFFFb")
        xmpMeta.setProperty(XMPConst.NS_XMP, "highSurrogate", "a\uD800b")
        xmpMeta.setProperty(XMPConst.NS_XMP, "lowSurrogate", "a\uDC00b")

        val serialized = XMPMetaFactory.serializeToString(xmpMeta)

        assertEquals("a b", xmpMeta.getPropertyString(XMPConst.NS_XMP, "nonCharacterMark"))
        assertEquals("a b", xmpMeta.getPropertyString(XMPConst.NS_XMP, "lastNonCharacter"))
        assertEquals("a b", xmpMeta.getPropertyString(XMPConst.NS_XMP, "highSurrogate"))
        assertEquals("a b", xmpMeta.getPropertyString(XMPConst.NS_XMP, "lowSurrogate"))

        assertFalse(serialized.contains('\uFFFE'))
        assertFalse(serialized.contains('\uFFFF'))
        assertFalse(serialized.contains('\uD800'))
        assertFalse(serialized.contains('\uDC00'))

        /*
         * The default DocumentBuilder rejects characters that XML 1.0 excludes, which
         * makes it the strict reference for the written packet.
         */
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(serialized.encodeToByteArray()))
    }
}
