package com.tcsappdev.worldwinddraw.serialization

import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GpxTest {
    private val file = """<?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1">
          <wpt lat="41.0" lon="29.0"><name>Start</name><desc>The start</desc></wpt>
          <rte><name>Plan</name><rtept lat="41.0" lon="29.0"/><rtept lat="41.5" lon="29.5"/></rte>
          <trk><name>Ride</name>
            <trkseg>
              <trkpt lat="41.0" lon="29.0"><ele>10</ele><time>2026-05-01T08:00:00Z</time></trkpt>
              <trkpt lat="41.0001" lon="29.0001"><time>2026-05-01T08:00:01Z</time></trkpt>
              <trkpt lat="41.0002" lon="29.0002"><time>2026-05-01T08:00:02Z</time></trkpt>
            </trkseg>
            <trkseg><trkpt lat="42.0" lon="30.0"/></trkseg>
            <trkseg><trkpt lat="42.0" lon="30.0"/><trkpt lat="42.1" lon="30.1"/></trkseg>
          </trk>
        </gpx>"""

    @Test
    fun waypointsRoutesAndTrackSegmentsBecomeShapes() {
        val result = Gpx.decode(file)
        val marker = result.entities.filterIsInstance<DrawnMarker>().single()
        assertEquals("Start", marker.label?.text)
        assertEquals("The start", marker.description)
        assertEquals(41.0, marker.position.latitude)

        val lines = result.entities.filterIsInstance<DrawnPolyline>()
        assertEquals(listOf("route-1", "track-2-1", "track-2-3"), lines.map { it.id.id })
        assertEquals(2, lines[0].vertices.size)
        assertEquals("Ride", lines[1].description)
        assertEquals("2026-05-01T08:00:00Z", lines[1].properties["timeBegin"])
        assertEquals("2026-05-01T08:00:02Z", lines[1].properties["timeEnd"])
        // the one-point segment is left out
        assertEquals(1, result.leftOut["short segment"])
    }

    @Test
    fun aToleranceDropsThePointsOnAStraightLine() {
        val track = Gpx.decode(file, toleranceMeters = 5.0).entities.filterIsInstance<DrawnPolyline>()[1]
        assertEquals(2, track.vertices.size)
        assertEquals(29.0002, track.vertices.last().position.longitude)
    }

    @Test
    fun anotherRootIsNotGpx() {
        assertFailsWith<DrawFormatException> { Gpx.decode("<kml/>") }
    }
}
