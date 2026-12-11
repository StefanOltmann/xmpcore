package de.stefan_oltmann.xmp

import org.junit.Test
import kotlin.test.assertEquals

/**
 * Regression test for iterating deeply nested structures.
 *
 * The iterator used to poll an exhausted child iterator twice, so the work doubled with every
 * nesting level and a small hostile sidecar could freeze the calling thread for minutes.
 */
class XMPIteratorDeepNestingTest {

    /**
     * Iterating a 40 level deep struct must finish immediately and report every node once.
     */
    @Test(timeout = 10_000)
    fun testIteratingDeeplyNestedStructsStaysLinear() {

        val xmpMeta = XMPMetaFactory.parseFromString(buildNestedRdf(depth = 40))

        var propertyCount = 0

        for (property in xmpMeta.iterator())
            propertyCount++

        /* Schema node, 40 struct nodes and the leaf. */
        assertEquals(expected = 42, actual = propertyCount)
    }

    /**
     * Builds an RDF document with the given number of nested rdf:parseType="Resource" structs.
     */
    private fun buildNestedRdf(depth: Int): String {

        val open = StringBuilder()

        val close = StringBuilder()

        for (index in 1..depth) {

            open.append("<ns:p$index rdf:parseType=\"Resource\">")

            close.insert(0, "</ns:p$index>")
        }

        /* language=XML */
        return """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                     xmlns:ns="http://example.org/nesting/">
              <rdf:Description rdf:about="">
                $open<ns:leaf>x</ns:leaf>$close
              </rdf:Description>
            </rdf:RDF>
        """.trimIndent()
    }
}
