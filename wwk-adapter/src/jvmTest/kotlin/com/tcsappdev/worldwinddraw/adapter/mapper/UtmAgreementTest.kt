package com.tcsappdev.worldwinddraw.adapter.mapper

import com.tcsappdev.worldwinddraw.core.geometry.CoordinateText
import earth.worldwind.geom.coords.Hemisphere
import earth.worldwind.geom.coords.UTMCoord
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// core's own UTM conversion against WorldWind's, over a zone and well around it, in both hemispheres.
class UtmAgreementTest {
    @Test
    fun agreesWithWorldWindToACentimetre() {
        var compared = 0
        for (north in listOf(true, false)) for (easting in 170_000..830_000 step 55_000) for (northing in 100_000..9_300_000 step 400_000) {
            val ours = assertNotNull(CoordinateText.fromUtm(36, north, easting.toDouble(), northing.toDouble()))
            // WorldWind refuses the polar areas (UPS there, not UTM).
            val theirs = runCatching { UTMCoord.fromUTM(36, if (north) Hemisphere.N else Hemisphere.S, easting.toDouble(), northing.toDouble()) }
                .getOrNull() ?: continue
            val metresNorth = abs(ours.latitude - theirs.latitude.inDegrees) * 111_000
            val metresEast = abs(ours.longitude - theirs.longitude.inDegrees) * 111_000 * cos(Math.toRadians(ours.latitude))
            // A zone is 3° either side of its meridian. Far beyond it WorldWind's older series drifts (Krüger's does not): not compared.
            if (abs(ours.longitude - 33.0) > 9.0) continue
            assertTrue(metresNorth < 0.01 && metresEast < 0.01, "$north $easting $northing: $ours vs $theirs")
            compared++
        }
        assertTrue(compared > 300, "compared $compared")
    }
}
