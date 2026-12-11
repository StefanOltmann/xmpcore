/*
 * Copyright 2026 Stefan Oltmann
 */
package de.stefan_oltmann.xmp.options

import de.stefan_oltmann.xmp.XMPException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests for `SerializeOptions`.
 *
 * Cloning options with the canonical format used to throw an `XMPException` because
 * `USE_CANONICAL_FORMAT` was missing from the valid options mask.
 */
class SerializeOptionsTest {

    @Test
    fun testCloneWithCanonicalFormat() {

        val options = SerializeOptions().setUseCanonicalFormat(true)

        val clone = options.clone()

        assertTrue(clone.getUseCanonicalFormat())
    }

    /**
     * Rebuilding options from their bit mask through the internal constructor keeps
     * working, so internal callers can carry options across module boundaries.
     */
    @Test
    fun testBitMaskConstructorKeepsCanonicalFormat() {

        val options = SerializeOptions(SerializeOptions().setUseCanonicalFormat(true).getOptions())

        assertTrue(options.getUseCanonicalFormat())
    }

    /**
     * The inherited raw mutators throw, because the instances are immutable: a shared
     * instance must stay reusable from concurrent writers.
     */
    @Test
    fun testInheritedMutatorsThrow() {

        val options = SerializeOptions()

        val before = options.getOptions()

        assertFailsWith<XMPException> {
            options.setOption(SerializeOptions.SORT, true)
        }

        assertFailsWith<XMPException> {
            options.setOptions(0)
        }

        assertEquals(before, options.getOptions())
    }

    /**
     * A flag setter returns a modified copy and leaves the receiver unchanged, so a shared
     * instance can be reused from concurrent writers.
     */
    @Test
    fun testFlagSetterReturnsCopyLeavingOriginalUnchanged() {

        val original = SerializeOptions()

        val modified = original.setOmitPacketWrapper(true)

        assertTrue(modified.getOmitPacketWrapper())

        assertTrue(!original.getOmitPacketWrapper())
    }

    /**
     * A field setter returns a modified copy and leaves the receiver unchanged.
     */
    @Test
    fun testPaddingSetterReturnsCopyLeavingOriginalUnchanged() {

        val original = SerializeOptions()

        val modified = original.setPadding(100)

        assertEquals(100, modified.getPadding())

        assertEquals(0, original.getPadding())
    }

    /**
     * The fluent chaining keeps working across the copies.
     */
    @Test
    fun testChainingAcrossCopies() {

        val options = SerializeOptions()
            .setOmitPacketWrapper(true)
            .setNewline("\r\n")
            .setSort(true)

        assertTrue(options.getOmitPacketWrapper())

        assertEquals("\r\n", options.getNewline())

        assertTrue(options.getSort())
    }

    /**
     * The padding, newline, indent and base indent shape the written output, so they are part
     * of the value. Options that differ only in one of them must never compare equal.
     */
    @Test
    fun testEqualsIncludesNonBitFields() {

        val plain = SerializeOptions()

        assertFalse(plain == plain.setPadding(10))
        assertFalse(plain == plain.setNewline("\r\n"))
        assertFalse(plain == plain.setIndent("\t"))
        assertFalse(plain == plain.setBaseIndent(3))

        assertEquals(plain, SerializeOptions())
        assertEquals(plain.setPadding(10), SerializeOptions().setPadding(10))
        assertEquals(plain.setPadding(10).hashCode(), SerializeOptions().setPadding(10).hashCode())
    }

    /**
     * Different option classes never compare equal even when their bit masks are identical,
     * because their setters produce unrelated kinds of output.
     */
    @Test
    fun testDifferentOptionClassesAreNotEqual() {

        val serializeOptions = SerializeOptions()
        val propertyOptions = PropertyOptions()

        assertFalse(serializeOptions.equals(propertyOptions))
        assertFalse(propertyOptions.equals(serializeOptions))
    }
}
