package de.stefan_oltmann.xmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests [XmpGps]: parsing of the DDM and DMS values the XMP specification and broken tools
 * write, rendering back into DDM with byte-identical output on every platform, and the
 * `XMPMeta` convenience accessors.
 */
class XmpGpsTest {

    /**
     * Typical DDM values, like the ones ExifTool and this library write, parse into decimal
     * degrees.
     */
    @Test
    fun testParsesDdmValues() {

        val gps = XmpGps.parse("53,13.1635N", "8,14.3797E")!!

        assertEquals(53.219391666666666, gps.latitude, absoluteTolerance = 1.0E-12)

        assertEquals(8.239661666666666, gps.longitude, absoluteTolerance = 1.0E-12)
    }

    /**
     * The hemisphere letters determine the sign, in upper and lower case.
     */
    @Test
    fun testParsesHemispheresAndLetterCase() {

        val gps = XmpGps.parse("53,30.0s", "8,30.0w")!!

        assertEquals(-53.5, gps.latitude, absoluteTolerance = 1.0E-12)

        assertEquals(-8.5, gps.longitude, absoluteTolerance = 1.0E-12)
    }

    /**
     * The DMS form with seconds is accepted too.
     */
    @Test
    fun testParsesDmsWithSeconds() {

        val gps = XmpGps.parse("53,13,30N", "8,14,30E")!!

        assertEquals(53.225, gps.latitude, absoluteTolerance = 1.0E-12)

        assertEquals(8.241666666666667, gps.longitude, absoluteTolerance = 1.0E-12)
    }

    /**
     * Corrupted values are rejected instead of producing a bogus position.
     */
    @Test
    fun testParsesRejectsInvalidValues() {

        assertNull(XmpGps.parse(null, "8,14.3797E"))

        assertNull(XmpGps.parse("53,13.1635N", ""))

        assertNull(XmpGps.parse("  ", "8,14.3797E"))

        assertNull(XmpGps.parse("53,13.1635", "8,14.3797E"))

        assertNull(XmpGps.parse("53,60.0N", "8,14.3797E"))

        assertNull(XmpGps.parse("53,13.1635N", "8,60.0E"))

        assertNull(XmpGps.parse("53,13,60N", "8,14.3797E"))

        assertNull(XmpGps.parse("not-a-coordinate", "8,14.3797E"))

        assertNull(XmpGps.parse("-53,13.1635S", "8,14.3797E"))

        assertNull(XmpGps.parse("53,-13.1635N", "8,14.3797E"))

        assertNull(XmpGps.parse("53,13,abcN", "8,14.3797E"))

        assertNull(XmpGps.parse("5.3E1,13N", "8,14.3797E"))

        assertNull(XmpGps.parse("53,13,-0.5N", "8,14.3797E"))

        assertNull(XmpGps.parse("53,13,30,1N", "8,14.3797E"))
    }

    /**
     * Coordinates outside the valid sphere range are rejected, because corrupt XMP must not
     * flow into the position.
     */
    @Test
    fun testParsesRejectsOutOfRangeCoordinates() {

        assertNull(XmpGps.parse("90,0.1N", "8,14.3797E"))

        assertNull(XmpGps.parse("53,13.1635N", "180,0.1E"))
    }

    /**
     * The constructor rejects out-of-range coordinates as a programming error.
     */
    @Test
    fun testConstructorRejectsOutOfRangeCoordinates() {

        assertThrowsIllegalArgument(90.5, 0.0)

        assertThrowsIllegalArgument(0.0, -180.5)

        assertThrowsIllegalArgument(Double.NaN, 0.0)
    }

    /**
     * Rendering produces the DDM form with four minute fraction digits and the hemisphere
     * letter, mirroring the golden values of the real-world test data.
     */
    @Test
    fun testRendersDdmValues() {

        assertEquals(
            "53,13.1635N",
            XmpGps(53.219392, 8.239662).toLatitudeDdm()
        )

        assertEquals(
            "8,14.3797E",
            XmpGps(53.219392, 8.239662).toLongitudeDdm()
        )
    }

    /**
     * Whole degrees, the poles and the date line render without fraction noise, and a minute
     * carry of a rounding step must round over into the degrees instead of writing an invalid
     * minute of 60.0000.
     */
    @Test
    fun testRendersEdgeValues() {

        assertEquals("0,0.0N", XmpGps(0.0, 0.0).toLatitudeDdm())

        assertEquals("0,0.0E", XmpGps(0.0, 0.0).toLongitudeDdm())

        assertEquals("90,0.0N", XmpGps(90.0, 0.0).toLatitudeDdm())

        assertEquals("90,0.0S", XmpGps(-90.0, 0.0).toLatitudeDdm())

        assertEquals("180,0.0E", XmpGps(0.0, 180.0).toLongitudeDdm())

        assertEquals("180,0.0W", XmpGps(0.0, -180.0).toLongitudeDdm())

        /* 53.9999995 degrees: the minutes round to 60.0000 and carry into the degrees. */
        assertEquals("54,0.0N", XmpGps(53.9999995, 0.0).toLatitudeDdm())
    }

    /**
     * Minute values below 0.001 render as plain fractions, so the library's own parser reads
     * them back without mistaking the exponent letter for a hemisphere.
     */
    @Test
    fun testRendersSmallMinutesAsPlainFraction() {

        assertEquals("0,0.0005N", XmpGps(0.0005 / 60.0, 0.0).toLatitudeDdm())

        assertEquals("53,0.0001N", XmpGps(53.000001, 10.0).toLatitudeDdm())
    }

    /**
     * A position just above a whole degree survives the DDM write-read round-trip. The tiny
     * minute fraction must not change the position by reading the exponent as seconds.
     */
    @Test
    fun testRoundTripOfSmallMinuteOffsets() {

        for (degree in -89..89) {

            val gps = XmpGps(degree + 1.0E-6, -degree - 1.0E-6)

            val parsed = checkNotNull(
                XmpGps.parse(gps.toLatitudeDdm(), gps.toLongitudeDdm())
            )

            assertTrue(XmpGps.equivalent(gps, parsed), "Round trip failed at degree $degree")
        }
    }

    /**
     * Parsing the rendered values returns the same position within the DDM precision of four
     * minute fraction digits.
     */
    @Test
    fun testRenderParseRoundTrip() {

        val positions = listOf(
            XmpGps(53.219392, 8.239662),
            XmpGps(-33.868820, 151.209290),
            XmpGps(0.0, 0.0),
            XmpGps(90.0, -180.0),
            XmpGps(-90.0, 180.0)
        )

        for (position in positions) {

            val parsed = XmpGps.parse(position.toLatitudeDdm(), position.toLongitudeDdm())!!

            /* The DDM precision of four minute fraction digits is about 0.2 m. */
            assertEquals(position.latitude, parsed.latitude, absoluteTolerance = 2.0E-6)

            assertEquals(position.longitude, parsed.longitude, absoluteTolerance = 2.0E-6)
        }
    }

    /**
     * The convenience accessor parses and range validates the property values.
     */
    @Test
    fun testXmpMetaGpsCoordinatesRoundTrip() {

        val xmpMeta = XMPMetaFactory.create()

        assertNull(xmpMeta.getGpsCoordinates())

        xmpMeta.setGpsCoordinates(XmpGps(53.219392, 8.239662))

        assertEquals("53,13.1635N", xmpMeta.getPropertyString(XMPConst.NS_EXIF, "GPSLatitude"))

        assertEquals("8,14.3797E", xmpMeta.getPropertyString(XMPConst.NS_EXIF, "GPSLongitude"))

        assertEquals(
            "2.3.0.0",
            xmpMeta.getPropertyString(XMPConst.NS_EXIF, "GPSVersionID")
        )

        val gps = xmpMeta.getGpsCoordinates()!!

        assertEquals(53.219391666666666, gps.latitude, absoluteTolerance = 1.0E-9)

        assertEquals(8.239661666666666, gps.longitude, absoluteTolerance = 1.0E-9)
    }

    /**
     * Corrupted or out-of-range property values read back as null.
     */
    @Test
    fun testXmpMetaGpsCoordinatesWithCorruptValues() {

        val xmpMeta = XMPMetaFactory.create()

        xmpMeta.setProperty(XMPConst.NS_EXIF, "GPSLatitude", "53,75.0N")

        xmpMeta.setProperty(XMPConst.NS_EXIF, "GPSLongitude", "8,14.3797E")

        assertNull(xmpMeta.getGpsCoordinates())

        xmpMeta.setProperty(XMPConst.NS_EXIF, "GPSLatitude", "91,0.0N")

        assertNull(xmpMeta.getGpsCoordinates())
    }

    /**
     * The range check mirrors the constructor and accepts the closed sphere boundaries.
     */
    @Test
    fun testIsValidAcceptsSphereBoundaries() {

        assertTrue(XmpGps.isValid(90.0, 180.0))

        assertTrue(XmpGps.isValid(-90.0, -180.0))

        assertTrue(XmpGps.isValid(53.219392, 8.239662))
    }

    /**
     * The range check rejects out-of-sphere and non-numeric values.
     */
    @Test
    fun testIsValidRejectsInvalidCoordinates() {

        assertTrue(!XmpGps.isValid(90.0001, 0.0))

        assertTrue(!XmpGps.isValid(0.0, -180.0001))

        assertTrue(!XmpGps.isValid(Double.NaN, 0.0))
    }

    /**
     * Two positions that render to the same DDM values cannot be distinguished by a
     * write-read round-trip.
     */
    @Test
    fun testEquivalentAcceptsValuesWithinRenderPrecision() {

        assertTrue(
            XmpGps.equivalent(
                XmpGps(53.2193916, 8.2396620),
                XmpGps(53.2193920, 8.2396615)
            )
        )
    }

    /**
     * Positions that render to different DDM values are not equivalent.
     */
    @Test
    fun testEquivalentRejectsDifferentValues() {

        assertTrue(
            !XmpGps.equivalent(
                XmpGps(53.2193916, 8.0),
                XmpGps(53.22, 8.0)
            )
        )
    }

    private fun assertThrowsIllegalArgument(latitude: Double, longitude: Double) {

        assertFailsWith<IllegalArgumentException> {
            XmpGps(latitude, longitude)
        }
    }
}
