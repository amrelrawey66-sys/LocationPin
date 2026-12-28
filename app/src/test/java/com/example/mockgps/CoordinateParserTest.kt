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
    fun parsesGoogleMapsHtmlStaticMapAndAppInitState() {
        val html1 = """<meta content="https://maps.google.com/maps/api/staticmap?center=29.3334544%2C48.06730065&amp;zoom=15" itemprop="image">"""
        val c1 = CoordinateParser.parseCoordinatesFromUrlOrHtml(html1)
        assertNotNull(c1)
        assertEquals(29.3334544, c1!!.first, 0.0001)
        assertEquals(48.06730065, c1.second, 0.0001)

        val html2 = """window.APP_INITIALIZATION_STATE=[[[3000.0,48.06730065,29.333454400000004],[0,0,0]]];"""
        val c2 = CoordinateParser.parseCoordinatesFromUrlOrHtml(html2)
        assertNotNull(c2)
        assertEquals(29.3334544, c2!!.first, 0.0001)
        assertEquals(48.06730065, c2.second, 0.0001)

        val html3 = """<meta property="og:title" content="The Avenues Mall · Al Rai, Kuwait"><title>The Avenues Mall - Google Maps</title>"""
        assertEquals("The Avenues Mall", CoordinateParser.extractPlaceNameFromHtml(html3))
    }
}
