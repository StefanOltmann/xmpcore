package de.stefan_oltmann.xmp

import de.stefan_oltmann.xmp.internal.XMPErrorConst
import de.stefan_oltmann.xmp.options.IteratorOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the remaining [XMPIterator] features: subtree skipping, property filters,
 * leaf names and error handling.
 */
class XMPIteratorFeaturesTest {

    private val testXmp = """
        <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
          <rdf:Description rdf:about=""
              xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:subject>
              <rdf:Bag>
                <rdf:li>fox</rdf:li>
                <rdf:li>swiper</rdf:li>
              </rdf:Bag>
            </dc:subject>
            <dc:title>
              <rdf:Alt>
                <rdf:li xml:lang="x-default">Titel</rdf:li>
              </rdf:Alt>
            </dc:title>
          </rdf:Description>
        </rdf:RDF>
    """.trimIndent()

    /**
     * Skipping the siblings after the current node ends the iteration.
     */
    @Test
    fun testSkipSiblings() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator()

        /* Consume the schema node. */
        iterator.next()

        /* dc:subject is the first child; skip it and all following siblings. */
        iterator.next()
        iterator.skipSiblings()

        assertEquals(
            expected = emptyList(),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Skipping the subtree below a property continues the iteration with the next sibling.
     */
    @Test
    fun testSkipSubtree() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator()

        /* Consume the schema node and dc:subject. */
        iterator.next()
        iterator.next()

        iterator.skipSubtree()

        assertEquals(
            expected = listOf(
                "dc:title",
                "dc:title[1]",
                "dc:title[1]/xml:lang"
            ),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Skipping the subtree below the schema node ends the iteration.
     */
    @Test
    fun testSkipSubtreeOnSchemaNode() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator()

        iterator.next()

        iterator.skipSubtree()

        assertFalse(iterator.hasNext())
    }

    /**
     * Skipping the subtree below a leaf node continues the iteration with its next sibling.
     */
    @Test
    fun testSkipSubtreeOnLeafNode() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "subject", null)

        /* Consume dc:subject and its first array item. */
        iterator.next()
        iterator.next()

        iterator.skipSubtree()

        assertEquals(
            expected = listOf("dc:subject[2]"),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Skipping the subtree of the root property of a property path iteration ends the iteration.
     */
    @Test
    fun testSkipSubtreeEndsIteration() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "title", null)

        iterator.next()

        iterator.skipSubtree()

        assertFalse(iterator.hasNext())
    }

    /**
     * The iterator reports null for the path and the value of the schema node itself, like
     * the Adobe original, so a caller can distinguish container entries from leaves with
     * empty values.
     */
    @Test
    fun testSchemaNodeIteratorEntryKeepsNullPathAndValue() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator()

        val schemaInfo = iterator.next()

        assertEquals(XMPConst.NS_DC, schemaInfo.getNamespace())

        assertNull(schemaInfo.getPath())

        assertNull(schemaInfo.getValue())
    }

    /**
     * The skip also works when a look-ahead hasNext() call has already prepared the next
     * property: the prepared field of the struct is not delivered, and the skip does not
     * leak onto a later sibling whose subtree must stay intact.
     */
    @Test
    fun testSkipSubtreeAfterLookaheadHasNext() {

        /* language=XML */
        val structXmp = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                  xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:subject>
                  <rdf:Bag>
                    <rdf:li rdf:parseType="Resource">
                      <dc:first>a</dc:first>
                      <dc:second>b</dc:second>
                    </rdf:li>
                    <rdf:li rdf:parseType="Resource">
                      <dc:first>c</dc:first>
                    </rdf:li>
                  </rdf:Bag>
                </dc:subject>
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()

        val xmpMeta = XMPMetaFactory.parseFromString(structXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "subject", null)

        /* Consume dc:subject and the first struct item. */
        iterator.next()

        assertEquals("dc:subject[1]", iterator.next().getPath())

        /* The look-ahead prepares the first field of the struct before the skip. */
        assertTrue(iterator.hasNext())

        iterator.skipSubtree()

        assertEquals(
            expected = listOf(
                "dc:subject[2]",
                "dc:subject[2]/dc:first"
            ),
            actual = collectPaths(iterator)
        )
    }

    /**
     * The option `JUST_LEAFNAME` returns only the last path component. The namespace prefix
     * is only stripped from qualifiers, array items are reduced to their index.
     */
    @Test
    fun testJustLeafnameOption() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        assertEquals(
            expected = listOf<String?>(
                null,
                "dc:subject",
                "[1]",
                "[2]",
                "dc:title",
                "[1]",
                "xml:lang"
            ),
            actual = collectPaths(
                xmpMeta.iterator(IteratorOptions().setJustLeafname(true))
            )
        )
    }

    /**
     * The option `OMIT_QUALIFIERS` skips the qualifier nodes.
     */
    @Test
    fun testOmitQualifiersOption() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        assertEquals(
            expected = listOf<String?>(
                null,
                "dc:subject",
                "dc:subject[1]",
                "dc:subject[2]",
                "dc:title",
                "dc:title[1]"
            ),
            actual = collectPaths(
                xmpMeta.iterator(IteratorOptions().setOmitQualifiers(true))
            )
        )
    }

    /**
     * Iterating a subtree starting at a specific property path visits that property first.
     */
    @Test
    fun testPropertyPathIterator() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        assertEquals(
            expected = listOf(
                "dc:title",
                "dc:title[1]",
                "dc:title[1]/xml:lang"
            ),
            actual = collectPaths(
                xmpMeta.iterator(XMPConst.NS_DC, "title", null)
            )
        )
    }

    /**
     * A property path without a schema namespace is rejected.
     */
    @Test
    fun testPropertyPathWithoutSchemaThrows() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val ex = assertFailsWith<XMPException> {
            xmpMeta.iterator(null, "title", null)
        }

        assertEquals(XMPErrorConst.BADSCHEMA, ex.errorCode)
    }

    /**
     * Iterating a non-existent property path yields an empty iteration.
     */
    @Test
    fun testNonExistentPropertyPathYieldsNothing() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "doesNotExist", null)

        assertFalse(iterator.hasNext())
    }

    /**
     * `next()` throws when the iteration is exhausted.
     */
    @Test
    fun testNextOnExhaustedIteratorThrows() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "doesNotExist", null)

        assertFailsWith<NoSuchElementException> {
            iterator.next()
        }
    }

    /**
     * The option `JUST_CHILDREN` combined with `JUST_LEAFNODES` skips the composite
     * children, so nothing is left to report.
     */
    @Test
    fun testJustChildrenAndLeafnodesCombination() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        assertEquals(
            expected = emptyList(),
            actual = collectPaths(
                xmpMeta.iterator(
                    XMPConst.NS_DC,
                    null,
                    IteratorOptions().setJustChildren(true).setJustLeafnodes(true)
                )
            )
        )
    }

    /**
     * The iterator over an empty XMP object reports nothing.
     */
    @Test
    fun testEmptyXmpIteration() {

        val xmpMeta = XMPMetaFactory.create()

        val iterator = xmpMeta.iterator()

        assertFalse(iterator.hasNext())
    }

    /**
     * The schema of a property with an unknown prefix falls back to the base schema.
     */
    @Test
    fun testNamespaceFallbackForUnprefixedLeaves() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "title[1]", null)

        assertTrue(iterator.hasNext())

        assertEquals(XMPConst.NS_DC, iterator.next().getNamespace())
    }

    /**
     * `next()` after the full iteration is exhausted throws.
     */
    @Test
    fun testNextAfterFullIterationThrows() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "title", null)

        while (iterator.hasNext())
            iterator.next()

        assertFailsWith<NoSuchElementException> {
            iterator.next()
        }
    }

    /**
     * The language of iterated properties is not reported.
     */
    @Test
    fun testLanguageIsNotReported() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(XMPConst.NS_DC, "title", null)

        while (iterator.hasNext()) {
            val propertyInfo = iterator.next()
            assertEquals(null, propertyInfo.getLanguage())
        }
    }

    /**
     * Skipping the siblings also works with the `JUST_CHILDREN` iterator.
     */
    @Test
    fun testSkipSiblingsWithJustChildren() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val iterator = xmpMeta.iterator(
            XMPConst.NS_DC,
            null,
            IteratorOptions().setJustChildren(true)
        )

        iterator.next()
        iterator.skipSiblings()

        assertFalse(iterator.hasNext())
    }

    /**
     * Skipping the siblings of a property drops the whole current schema
     * subtree and continues with the next schema.
     */
    @Test
    fun testSkipSiblingsContinuesWithNextSchema() {

        /* language=XML */
        val twoSchemaXmp = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                  xmlns:dc="http://purl.org/dc/elements/1.1/"
                  xmlns:xmp="http://ns.adobe.com/xap/1.0/">
                <dc:subject>
                  <rdf:Bag>
                    <rdf:li>fox</rdf:li>
                  </rdf:Bag>
                </dc:subject>
                <dc:title>
                  <rdf:Alt>
                    <rdf:li xml:lang="x-default">Titel</rdf:li>
                  </rdf:Alt>
                </dc:title>
                <xmp:Rating>3</xmp:Rating>
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()

        val xmpMeta = XMPMetaFactory.parseFromString(twoSchemaXmp)

        val iterator = xmpMeta.iterator()

        /* Consume the dc schema and the first dc property. */
        iterator.next()
        iterator.next()
        iterator.skipSiblings()

        assertEquals(
            expected = listOf<String?>(null, "xmp:Rating"),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Skipping the siblings of a nested property skips only that property's siblings at its
     * own level, then continues with the parent's next sibling and the following schemas.
     */
    @Test
    fun testSkipSiblingsOnNestedPropertyStaysAtItsLevel() {

        /* language=XML */
        val nestedXmp = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                  xmlns:xmp="http://ns.adobe.com/xap/1.0/"
                  xmlns:dc="http://purl.org/dc/elements/1.1/">
                <xmp:s rdf:parseType="Resource">
                  <xmp:f1>one</xmp:f1>
                  <xmp:f2>two</xmp:f2>
                </xmp:s>
                <xmp:p>three</xmp:p>
                <dc:subject>four</dc:subject>
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()

        val xmpMeta = XMPMetaFactory.parseFromString(nestedXmp)

        val iterator = xmpMeta.iterator()

        /* Consume the xmp schema, the struct and its first field. */
        val schema = iterator.next()
        val struct = iterator.next()
        val firstField = iterator.next()
        assertEquals(null, schema.getPath())
        assertEquals("xmp:s", struct.getPath())
        assertEquals("xmp:s/xmp:f1", firstField.getPath())
        iterator.skipSiblings()

        assertEquals(
            expected = listOf<String?>("xmp:p", null, "dc:subject", "dc:subject[1]"),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Calling hasNext() before skipSiblings() on a leaf may already have prepared the next
     * sibling struct; skipSiblings() must still drop both that sibling and its subtree.
     */
    @Test
    fun testSkipSiblingsAfterLookAheadSkipsCompositeSiblingSubtree() {

        /* language=XML */
        val xml = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                  xmlns:xmp="http://ns.adobe.com/xap/1.0/"
                  xmlns:dc="http://purl.org/dc/elements/1.1/">
                <xmp:a>one</xmp:a>
                <xmp:b rdf:parseType="Resource">
                  <xmp:child>two</xmp:child>
                </xmp:b>
                <dc:subject>three</dc:subject>
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()

        val xmpMeta = XMPMetaFactory.parseFromString(xml)
        val iterator = xmpMeta.iterator()

        assertEquals(null, iterator.next().getPath())
        assertEquals("xmp:a", iterator.next().getPath())
        assertTrue(iterator.hasNext())
        iterator.skipSiblings()

        assertEquals(
            expected = listOf<String?>(null, "dc:subject", "dc:subject[1]"),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Calling hasNext() before skipSiblings() on the last child of a schema has already
     * prepared the next schema; skipSiblings() must not drop that following schema.
     */
    @Test
    fun testSkipSiblingsAfterLookAheadAtLastChildKeepsNextSchema() {

        /* language=XML */
        val xml = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                  xmlns:xmp="http://ns.adobe.com/xap/1.0/"
                  xmlns:dc="http://purl.org/dc/elements/1.1/">
                <xmp:a>one</xmp:a>
                <dc:subject>two</dc:subject>
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()

        val xmpMeta = XMPMetaFactory.parseFromString(xml)
        val iterator = xmpMeta.iterator()

        assertEquals(null, iterator.next().getPath())
        assertEquals("xmp:a", iterator.next().getPath())
        assertTrue(iterator.hasNext())
        iterator.skipSiblings()

        assertEquals(
            expected = listOf<String?>(null, "dc:subject", "dc:subject[1]"),
            actual = collectPaths(iterator)
        )
    }

    /**
     * Calling hasNext() before skipSubtree() on a leaf prepares the next sibling; skipping
     * the empty subtree of the leaf must keep that sibling intact.
     */
    @Test
    fun testSkipSubtreeAfterLookAheadOnLeafKeepsNextSibling() {

        /* language=XML */
        val xml = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                  xmlns:xmp="http://ns.adobe.com/xap/1.0/">
                <xmp:a>one</xmp:a>
                <xmp:b>two</xmp:b>
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()

        val xmpMeta = XMPMetaFactory.parseFromString(xml)
        val iterator = xmpMeta.iterator()

        assertEquals(null, iterator.next().getPath())
        assertEquals("xmp:a", iterator.next().getPath())
        assertTrue(iterator.hasNext())
        iterator.skipSubtree()

        assertEquals(
            expected = listOf<String?>("xmp:b"),
            actual = collectPaths(iterator)
        )
    }

    /**
     * In JUST_CHILDREN mode, a look-ahead hasNext() prepares the next sibling: skipSubtree()
     * keeps it while skipSiblings() drops it.
     */
    @Test
    fun testSkipAfterLookAheadWithJustChildren() {

        val xmpMeta = XMPMetaFactory.parseFromString(testXmp)

        val subtreeIterator = xmpMeta.iterator(
            XMPConst.NS_DC,
            null,
            IteratorOptions().setJustChildren(true)
        )
        val firstProp = subtreeIterator.next()
        assertTrue(subtreeIterator.hasNext())
        subtreeIterator.skipSubtree()
        val remaining = collectPaths(subtreeIterator)
        assertTrue(remaining.isNotEmpty())
        assertTrue(firstProp.getPath() !in remaining)

        val siblingsIterator = xmpMeta.iterator(
            XMPConst.NS_DC,
            null,
            IteratorOptions().setJustChildren(true)
        )
        assertEquals(firstProp.getPath(), siblingsIterator.next().getPath())
        assertTrue(siblingsIterator.hasNext())
        siblingsIterator.skipSiblings()
        assertFalse(siblingsIterator.hasNext())
    }

    private fun collectPaths(iterator: XMPIterator): List<String?> {

        val paths = mutableListOf<String?>()

        while (iterator.hasNext()) {
            val propertyInfo = iterator.next()
            paths.add(propertyInfo.getPath())
        }

        return paths
    }
}
