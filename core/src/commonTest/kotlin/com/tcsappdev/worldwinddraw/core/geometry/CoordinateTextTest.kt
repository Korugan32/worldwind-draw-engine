package com.tcsappdev.worldwinddraw.core.geometry

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoordinateTextTest {
    private fun check(text: String, latitude: Double, longitude: Double, tolerance: Double = 1e-6) {
        val found = CoordinateText.parse(text)
        assertTrue(found != null && abs(found.latitude - latitude) < tolerance && abs(found.longitude - longitude) < tolerance, "$text -> $found")
    }

    @Test
    fun decimal() {
        check("39.92512, 32.83691", 39.92512, 32.83691)
        check("39.92512,32.83691", 39.92512, 32.83691)
        check("39,92512 32,83691", 39.92512, 32.83691)
        check("39,92512, 32,83691", 39.92512, 32.83691)
        check("-33.8688 151.2093", -33.8688, 151.2093)
        check("39,32", 39.0, 32.0)
        check("32.83691 D, 39.92512 K", 39.92512, 32.83691)
        check("33.8688G 70.5B", -33.8688, -70.5)
    }

    @Test
    fun degreesMinutesSeconds() {
        check("39°55'30.4\"N 32°50'12.8\"E", 39.925111, 32.836889, 1e-5)
        check("N 39° 55.5' E 32° 50.25'", 39.925, 32.8375)
        check("39 55 30 32 50 12", 39.925, 32.836667, 1e-5)
        check("-0 30 0 10 0 0", -0.5, 10.0)
    }

    @Test
    fun utm() {
        check("36S 485000 4419000", 39.9209, 32.8244, 1e-3)
        check("36 S 485000E 4419000N", 39.9209, 32.8244, 1e-3)
        check("56H 334000 6250000", -33.877, 151.205, 1e-2)
    }

    @Test
    fun notACoordinate() {
        listOf("", "Türkiye", "Benin", "39.9", "1 2 3", "95 10", "39 75 0 32 0 0", "39N 32N", "Gine 2 3", "61S 485000 4419000").forEach {
            assertNull(CoordinateText.parse(it), it)
        }
    }

    @Test
    fun utmOnTheCentralMeridianAndEquator() {
        check("33N 500000 0", 0.0, 15.0, 1e-9)
        check("33M 500000 10000000", 0.0, 15.0, 1e-9)
    }
}
