package com.example.mockgps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateParserTest {

    @Test
    fun parsesInternationalGoogleMapsPlaceUrl() {
        val url = "https://www.google.com/maps/place/Eiffel+Tower/@48.8583701,2.2922926,17z/data=!3m1!4b1!4m6!3m5!1s0x47e66e2964e34e2d:0x8ddca9ee380ef7e0!8m2!3d48.8583701!4d2.2944813"
        val coords = CoordinateParser.parseCoordinatesFromUrlOrHtml(url)
        assertNotNull(coords)
        assertEquals(48.8583701, coords!!.first, 0.0001)
        assertEquals(2.2944813, coords.second, 0.0001)
        assertEquals("Eiffel Tower", CoordinateParser.extractPlaceNameFromUrl(url))
    }

    @Test
    fun parsesNegativeLatLonNewYorkAndSydney() {
        val ny = CoordinateParser.parsePlainCoordinates("40.7128, -74.0060")
        assertNotNull(ny)
        assertEquals(40.7128, ny!!.first, 0.0001)
        assertEquals(-74.0060, ny.second, 0.0001)

        val sydney = CoordinateParser.parseCoordinatesFromUrlOrHtml("https://maps.google.com/?q=-33.8688,151.2093")
        assertNotNull(sydney)
        assertEquals(-33.8688, sydney!!.first, 0.0001)
        assertEquals(151.2093, sydney.second, 0.0001)
    }

    @Test
    fun parsesArabicDigitsAndDms() {
        val arabic = CoordinateParser.parsePlainCoordinates("٣٣.٨٩٣٨، ٣٥.٥٤١٨")
        assertNotNull(arabic)
        assertEquals(33.8938, arabic!!.first, 0.0001)
        assertEquals(35.5418, arabic.second, 0.0001)

        val dms = CoordinateParser.parsePlainCoordinates("33°53'37.7\"N 35°32'30.5\"E")
        assertNotNull(dms)
        assertEquals(33.8938, dms!!.first, 0.001)
        assertEquals(35.5418, dms.second, 0.001)
    }

    @Test
    fun parsesAppleMapsWazeAndOsmUrls() {
        val apple = CoordinateParser.parseCoordinatesFromUrlOrHtml("https://maps.apple.com/?ll=25.2048,55.2708&q=Dubai")
        assertNotNull(apple)
        assertEquals(25.2048, apple!!.first, 0.0001)
        assertEquals(55.2708, apple.second, 0.0001)

        val waze = CoordinateParser.parseCoordinatesFromUrlOrHtml("https://waze.com/ul?ll=51.5074,-0.1278&navigate=yes")
        assertNotNull(waze)
        assertEquals(51.5074, waze!!.first, 0.0001)
        assertEquals(-0.1278, waze.second, 0.0001)

        val osm = CoordinateParser.parseCoordinatesFromUrlOrHtml("https://www.openstreetmap.org/#map=16/30.0444/31.2357")
        assertNotNull(osm)
        assertEquals(30.0444, osm!!.first, 0.0001)
        assertEquals(31.2357, osm.second, 0.0001)
    }

    @Test
    fun comparesVersionsCorrectly() {
        assertTrue(CoordinateParser.compareVersions("v5.0.0", "4.0.1") > 0)
        assertEquals(0, CoordinateParser.compareVersions("v5.0.0", "5.0"))
        assertTrue(CoordinateParser.compareVersions("v3.9.0", "4.0") < 0)
    }

    @Test
    fun calculatesGlassAlphaMonotonically() {
        val opaqueAlpha = ThemeManager.transparencyPercentToCardAlpha(15)
        val mediumAlpha = ThemeManager.transparencyPercentToCardAlpha(55)
        val clearAlpha = ThemeManager.transparencyPercentToCardAlpha(90)
        assertTrue(opaqueAlpha > mediumAlpha)
        assertTrue(mediumAlpha > clearAlpha)
        assertTrue(clearAlpha >= 25)
    }

    @Test
    fun rejectsGenericGoogleMapsBidiTitleAndExtractsExactPinOnly() {
        val genericBidiHtml = """<title> خرائط ${'\u202a'}Google${'\u202c'}${'\u200f'} </title>"""
        assertEquals(null, CoordinateParser.extractPlaceNameFromHtml(genericBidiHtml))

        val placeHtml = """<meta property="og:title" content="The Avenues Mall · Al Rai, Kuwait"><title>The Avenues Mall - Google Maps</title>"""
        assertEquals("The Avenues Mall", CoordinateParser.extractPlaceNameFromHtml(placeHtml))

        // Must ignore IP-based APP_INITIALIZATION_STATE viewport and only accept exact pin coordinates
        val viewportOnlyHtml = """window.APP_INITIALIZATION_STATE=[[[3000.0,48.06730065,29.333454400000004]]];"""
        assertEquals(null, CoordinateParser.parseExactPinFromHtml(viewportOnlyHtml))

        val exactPinHtml = """data=!3m1!1s0x123!8m2!3d33.893812!4d35.541823"""
        val pin = CoordinateParser.parseExactPinFromHtml(exactPinHtml)
        assertNotNull(pin)
        assertEquals(33.893812, pin!!.first, 0.0001)
        assertEquals(35.541823, pin.second, 0.0001)

        val markersHtml = """staticmap?center=29.3,47.9&amp;markers=color:red%7C29.303612%2C47.934711"""
        val markerPin = CoordinateParser.parseExactPinFromHtml(markersHtml)
        assertNotNull(markerPin)
        assertEquals(29.303612, markerPin!!.first, 0.0001)
        assertEquals(47.934711, markerPin.second, 0.0001)

        assertEquals(
            "شارع مكة المكرمة",
            CoordinateParser.shortenPlaceName("شارع مكة المكرمة، جسر الكنيسة امام مدرسه الطارق")
        )
    }
}
