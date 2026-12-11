package de.stefan_oltmann.xmp

import de.stefan_oltmann.xmp.internal.XMPErrorConst
import de.stefan_oltmann.xmp.options.PropertyOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests the parameter validation of the [XMPMeta] API.
 */
class XMPMetaParamErrorsTest {

    private val xmpMeta = XMPMetaFactory.create()

    /**
     * The array operations reject empty schema and array names.
     */
    @Test
    fun testArrayOperationsWithEmptyParamsThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.getArrayItem("", "subject", 1)
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getArrayItem(XMPConst.NS_DC, "", 1)
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.countArrayItems("", "subject")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.countArrayItems(XMPConst.NS_DC, "")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.setArrayItem("", "subject", 1, "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.insertArrayItem("", "subject", 1, "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.appendArrayItem("", "subject", PropertyOptions().setArray(true), "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.deleteArrayItem(XMPConst.NS_DC, "", 1)
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesArrayItemExist(XMPConst.NS_DC, "", 1)
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The property deletion and existence checks reject empty names.
     */
    @Test
    fun testDeleteAndExistsWithEmptyParamsThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.deleteProperty("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.deleteProperty(XMPConst.NS_XMP, "")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesPropertyExist("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesPropertyExist(XMPConst.NS_XMP, "")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The struct field operations reject empty schema and struct names.
     */
    @Test
    fun testStructFieldOperationsWithEmptyParamsThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.setStructField("", "struct", XMPConst.NS_DC, "field", "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.setStructField(XMPConst.NS_XMP, "", XMPConst.NS_DC, "field", "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getStructField("", "struct", XMPConst.NS_DC, "field")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.deleteStructField(XMPConst.NS_XMP, "", XMPConst.NS_DC, "field")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesStructFieldExist(XMPConst.NS_XMP, "", XMPConst.NS_DC, "field")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The qualifier operations reject empty schema and property names.
     */
    @Test
    fun testQualifierOperationsWithEmptyParamsThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.setQualifier("", "prop", XMPConst.NS_XML, "lang", "x-default")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.setQualifier(XMPConst.NS_XMP, "", XMPConst.NS_XML, "lang", "x-default")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getQualifier("", "prop", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getQualifier(XMPConst.NS_XMP, "", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.deleteQualifier("", "prop", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesQualifierExist(XMPConst.NS_XMP, "", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The localized text operations reject empty schema and array names.
     */
    @Test
    fun testLocalizedTextWithEmptyParamsThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.getLocalizedText("", "title", null, "de")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getLocalizedText(XMPConst.NS_DC, "", null, "de")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.setLocalizedText("", "title", null, "de", "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.setLocalizedText(XMPConst.NS_DC, "", null, "de", "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The remaining empty parameter combinations are rejected too.
     */
    @Test
    fun testRemainingEmptyParamsThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.getProperty(XMPConst.NS_XMP, "")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getStructField(XMPConst.NS_XMP, "", XMPConst.NS_DC, "field")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.deleteArrayItem("", "subject", 1)
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesArrayItemExist("", "subject", 1)
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.deleteStructField("", "struct", XMPConst.NS_DC, "field")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesStructFieldExist("", "struct", XMPConst.NS_DC, "field")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesQualifierExist("", "prop", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The array item setters reject an empty array name.
     */
    @Test
    fun testArrayItemSettersWithEmptyArrayNameThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.setArrayItem(XMPConst.NS_DC, "", 1, "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.insertArrayItem(XMPConst.NS_DC, "", 1, "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.appendArrayItem(XMPConst.NS_DC, "", PropertyOptions().setArray(true), "value")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * The qualifier operations reject an empty property name.
     */
    @Test
    fun testQualifierOperationsWithEmptyPropertyNameThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.deleteQualifier(XMPConst.NS_XMP, "", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.doesQualifierExist(XMPConst.NS_XMP, "", XMPConst.NS_XML, "lang")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * A null `xml:lang` qualifier value cannot be normalized to a language tag and is rejected
     * with the API's own exception type.
     */
    @Test
    fun testNullXmlLangQualifierThrowsXmpException() {

        val exception = assertFailsWith<XMPException> {
            xmpMeta.setProperty(XMPConst.NS_XMP, "p/?xml:lang", null)
        }

        assertEquals(XMPErrorConst.BADVALUE, exception.errorCode)
    }

    /**
     * The typed getters reject an empty schema namespace.
     */
    @Test
    fun testTypedGettersWithEmptySchemaThrow() {

        assertFailsWith<XMPException> {
            xmpMeta.getPropertyString("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getPropertyBoolean("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getPropertyInteger("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getPropertyLong("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getPropertyDouble("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }

        assertFailsWith<XMPException> {
            xmpMeta.getPropertyBase64("", "prop")
        }.let { assertEquals(XMPErrorConst.BADPARAM, it.errorCode) }
    }

    /**
     * Setting a property with the internal SCHEMA_NODE flag is rejected so callers cannot turn
     * a property into a schema root.
     */
    @Test
    fun testSetPropertyRejectsSchemaNodeOption() {

        assertFailsWith<XMPException> {
            XMPMetaFactory.create().setProperty(
                XMPConst.NS_XMP,
                "q",
                "v",
                PropertyOptions().setSchemaNode(true)
            )
        }.let { assertEquals(XMPErrorConst.BADOPTIONS, it.errorCode) }
    }

    /**
     * Copying options returned by getProperty or getQualifier into another property or qualifier
     * succeeds without leaving phantom qualifier flags on nodes that have no qualifiers yet.
     */
    @Test
    fun testSetPropertyStripsToolkitManagedQualifierFlags() {

        val source = XMPMetaFactory.create()
        source.setLocalizedText(XMPConst.NS_DC, "title", "x-default", "x-default", "Hello")

        val sourceItem = checkNotNull(source.getLocalizedText(XMPConst.NS_DC, "title", null, "x-default"))
        assertTrue(sourceItem.getOptions().hasLanguage())
        assertTrue(sourceItem.getOptions().hasQualifiers())

        val target = XMPMetaFactory.create()
        target.setProperty(XMPConst.NS_XMP, "Label", sourceItem.getValue(), sourceItem.getOptions())

        val copiedOptions = checkNotNull(target.getProperty(XMPConst.NS_XMP, "Label")).getOptions()
        assertFalse(copiedOptions.hasQualifiers())
        assertFalse(copiedOptions.hasLanguage())
        assertFalse(copiedOptions.hasType())
        assertFalse(copiedOptions.isQualifier())

        /* Copying a qualifier's options into setQualifier also succeeds and preserves QUALIFIER. */
        val sourceQual = checkNotNull(source.getQualifier(XMPConst.NS_DC, "title[1]", XMPConst.NS_XML, "lang"))
        assertTrue(sourceQual.getOptions().isQualifier())

        target.setQualifier(
            XMPConst.NS_XMP,
            "Label",
            XMPConst.NS_XML,
            "lang",
            checkNotNull(sourceQual.getValue()),
            sourceQual.getOptions()
        )

        val copiedQual = checkNotNull(target.getQualifier(XMPConst.NS_XMP, "Label", XMPConst.NS_XML, "lang"))
        assertTrue(copiedQual.getOptions().isQualifier())
    }

    /**
     * Mutating the options returned by getProperty, getLocalizedText or XMPIterator does not
     * change the stored node in the XMP tree.
     */
    @Test
    fun testGetterOptionsAreDetached() {

        val xmp = XMPMetaFactory.create()
        xmp.setProperty(XMPConst.NS_XMP, "Label", "Red")
        xmp.setLocalizedText(XMPConst.NS_DC, "title", "x-default", "x-default", "Hello")

        val serializedBefore = XMPMetaFactory.serializeToString(xmp)

        checkNotNull(xmp.getProperty(XMPConst.NS_XMP, "Label")).getOptions().setArray(true)
        checkNotNull(xmp.getLocalizedText(XMPConst.NS_DC, "title", null, "x-default")).getOptions().setStruct(true)

        val iterator = xmp.iterator()
        while (iterator.hasNext()) {
            val info = iterator.next()
            if (info.getPath() == "xmp:Label")
                info.getOptions().setArray(true)
        }

        assertEquals(serializedBefore, XMPMetaFactory.serializeToString(xmp))
    }
}
