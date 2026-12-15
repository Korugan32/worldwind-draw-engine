package com.tcsappdev.worldwinddraw.core.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.sin
import kotlin.math.sinh

/**
 * Reads a coordinate that a person typed, for a search box. Understood are:
 * - decimal degrees, latitude first: `39.925, 32.837`, `39.925 32.837`, or with decimal commas `39,925 32,837`;
 * - degrees, minutes and seconds: `39°55'30"N 32°50'12"E`, `N 39° 55.5' E 32° 50.25'`, `39 55 30 32 50 12`;
 * - UTM: `36S 485000 4419000` (zone, latitude band, easting, northing; `E`/`N` or `mE`/`mN` after the numbers may be written).
 *
 * Direction letters may be English (N, S, E, W) or Turkish (K, G, D, B); with them the order may also be longitude first. A minus sign is
 * written on the degrees only (`-0 30 0` is south too). `39,32` is two whole numbers, not a decimal comma.
 */
public object CoordinateText {
    /** The position [text] names, at altitude 0; null if it is not a coordinate (a place name, for example) or out of range. */
    public fun parse(text: String): GeoPosition? {
        val input = text.trim().uppercase()
        UTM.matchEntire(input)?.let { return utm(it.groupValues) }
        if (!input.all { it in ALLOWED || it.isWhitespace() }) return null
        var numbers = NUMBER.findAll(input).map { it.value }.toList()
        if (numbers.size == 1 && ',' in numbers[0]) numbers = numbers[0].split(',')
        if (numbers.size !in setOf(2, 4, 6)) return null
        val values = numbers.map { it.replace(',', '.').toDoubleOrNull() ?: return null }
        val letters = input.filter { it.isLetter() }
        if (letters.isNotEmpty() && letters.length != 2) return null

        val half = values.size / 2
        var first = degrees(values.take(half), letters.getOrNull(0)) ?: return null
        var second = degrees(values.drop(half), letters.getOrNull(1)) ?: return null
        if (letters.isNotEmpty()) {
            val latitudeFirst = letters[0] in LATITUDE
            if (latitudeFirst == (letters[1] in LATITUDE)) return null
            if (!latitudeFirst) first = second.also { second = first }
        }
        return if (first in -90.0..90.0 && second in -180.0..180.0) GeoPosition(first, second) else null
    }

    /**
     * The position of a UTM coordinate on WGS84: [zone] 1 to 60, [north] for the northern hemisphere, [easting] and [northing] in metres
     * (the northing of the southern hemisphere counts from 10 000 km at the equator). Null if out of range.
     *
     * Krüger's series to the third order of the flattening (Karney, "Transverse Mercator with an accuracy of a few nanometers", 2011):
     * well under a millimetre within a zone.
     */
    public fun fromUtm(zone: Int, north: Boolean, easting: Double, northing: Double): GeoPosition? {
        if (zone !in 1..60 || easting !in 100_000.0..900_000.0 || northing !in 0.0..10_000_000.0) return null
        val xi = (northing - if (north) 0.0 else FALSE_NORTHING) / (K0 * RECTIFYING_RADIUS)
        val eta = (easting - FALSE_EASTING) / (K0 * RECTIFYING_RADIUS)
        var xiPrime = xi
        var etaPrime = eta
        for (j in 1..3) {
            xiPrime -= BETA[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta)
            etaPrime -= BETA[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta)
        }
        val chi = asin((sin(xiPrime) / cosh(etaPrime)).coerceIn(-1.0, 1.0))
        var latitude = chi
        for (j in 1..3) latitude += DELTA[j - 1] * sin(2 * j * chi)
        val longitude = (zone * 6 - 183) + atan2(sinh(etaPrime), cos(xiPrime)) * 180.0 / PI
        val degrees = latitude * 180.0 / PI
        return if (degrees in -90.0..90.0) GeoPosition(degrees, ((longitude + 540.0) % 360.0) - 180.0) else null
    }

    // Degrees, minutes, seconds to degrees.
    private fun degrees(parts: List<Double>, letter: Char?): Double? {
        if (parts.drop(1).any { it < 0.0 || it >= 60.0 }) return null
        val size = parts.foldIndexed(0.0) { index, sum, part -> sum + abs(part) / SCALE[index] }
        val negative = parts[0] < 0.0 || 1.0 / parts[0] < 0.0 || (letter != null && letter in NEGATIVE)
        return if (negative) -size else size
    }

    // The letter is the MGRS latitude band: N and after are the northern hemisphere ("36S" is in Turkey, not in the south).
    private fun utm(groups: List<String>): GeoPosition? {
        val zone = groups[1].toInt()
        return fromUtm(zone, groups[2][0] >= 'N', groups[3].replace(',', '.').toDouble(), groups[4].replace(',', '.').toDouble())
    }

    private val NUMBER = Regex("""-?\d+(?:[.,]\d+)?""")
    private val UTM = Regex("""(\d{1,2})\s*([C-HJ-NP-X])[\s,]+(\d{6}(?:[.,]\d+)?)\s*(?:M?E)?[\s,]+(\d{1,8}(?:[.,]\d+)?)\s*(?:M?N)?""")
    private const val ALLOWED = "0123456789.,;/-+°º'’′\"”″NSEWKGDB"
    private const val LATITUDE = "NSKG"
    private const val NEGATIVE = "SGWB"
    private val SCALE = doubleArrayOf(1.0, 60.0, 3600.0)

    private const val K0 = 0.9996
    private const val FALSE_EASTING = 500_000.0
    private const val FALSE_NORTHING = 10_000_000.0
    private val N = Wgs84.F / (2 - Wgs84.F)
    private val RECTIFYING_RADIUS = Wgs84.A / (1 + N) * (1 + N * N / 4 + N * N * N * N / 64)
    private val BETA = doubleArrayOf(N / 2 - 2.0 / 3 * N * N + 37.0 / 96 * N * N * N, N * N / 48 + N * N * N / 15, 17.0 / 480 * N * N * N)
    private val DELTA = doubleArrayOf(2 * N - 2.0 / 3 * N * N - 2 * N * N * N, 7.0 / 3 * N * N - 8.0 / 5 * N * N * N, 56.0 / 15 * N * N * N)
}
