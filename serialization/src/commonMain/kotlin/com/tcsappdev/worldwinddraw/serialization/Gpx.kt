package com.tcsappdev.worldwinddraw.serialization

import com.tcsappdev.worldwinddraw.core.InternalWorldWindDrawApi
import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.MarkerLabel
import com.tcsappdev.worldwinddraw.core.geometry.PathSimplifier
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle

/**
 * GPX 1.0 and 1.1, the format of GPS devices, sports watches and route planners, read into the library's shapes. Reading only: GPX has
 * no polygons and no styles, so writing it would lose most of a drawing.
 *
 * Every `trk` becomes one polyline per `trkseg` (a recording that was paused and resumed has several), every `rte` one polyline of its
 * `rtept`s and every `wpt` a marker. The `name` is a marker's label and, for a line, stands in for a missing description, as in [Kml]; it
 * is also kept as the property `name`. `desc` (or else `cmt`) is the description. A line's first and last point times become the properties
 * `timeBegin` and `timeEnd`, the text kept as GPX has it. Elevations (`ele`) are not kept: the shapes lie on the ground. A segment of fewer
 * than two points is left out, with a line in [ImportResult.warnings].
 *
 * GPX has no colours: lines are drawn red, 3 wide, and markers white.
 *
 * A track logged every second has thousands of points that lie on a straight road; [decode] can thin them with a tolerance in metres (see
 * [PathSimplifier]), keeping the first and the last point. Every kept point is one of the originals.
 */
public object Gpx {
    /**
     * The shapes in [text], and what was left out. [toleranceMeters] above 0 drops the line points that lie within that distance of the
     * line through their kept neighbours.
     *
     * @throws DrawFormatException if [text] is not well-formed XML, or XML whose root is not `gpx`.
     */
    public fun decode(text: String, toleranceMeters: Double = 0.0): ImportResult {
        val root = Xml.parse(text)
        if (root.name != "gpx") throw DrawFormatException("not GPX: the root element is <${root.name}>")
        val log = ReadLog()
        val ids = UniqueIds()
        val entities = ArrayList<DrawableEntity>()
        root.children("wpt").forEachIndexed { i, point ->
            val position = position(point, log) ?: return@forEachIndexed
            val name = point.childText("name")
            val id = ids.make(point.attributes["id"] ?: "waypoint-${i + 1}")
            entities += DrawnMarker(
                id = EntityId(id),
                style = ShapeStyle.SolidColor(WHITE),
                position = position,
                label = name?.let { MarkerLabel(it) },
                description = description(point),
                properties = properties(name, emptyList()),
            )
        }
        val lines = root.children("rte").map { it to listOf(it.children("rtept")) } +
            root.children("trk").map { track -> track to track.children("trkseg").map { it.children("trkpt") } }
        lines.forEachIndexed { i, (owner, segments) ->
            val name = owner.childText("name")
            val base = if (owner.name == "rte") "route-${i + 1}" else "track-${i + 1}"
            segments.forEachIndexed { s, points ->
                val positions = points.mapNotNull { position(it, log) }
                if (positions.size < 2) {
                    log.leave("short segment", "a ${owner.name} segment of ${positions.size} point(s) was left out: a line needs two")
                    return@forEachIndexed
                }
                val kept = thinned(positions, toleranceMeters)
                val id = ids.make(base, if (segments.size > 1) s + 1 else null)
                entities += DrawnPolyline(
                    EntityId(id), ShapeStyle.SolidColor(RED), vertices(id, 0, kept), LINE_WIDTH,
                    description(owner) ?: name, 0, properties(name, points),
                )
            }
        }
        return ImportResult(entities, log.warnings, log.leftOut)
    }

    private fun position(point: XmlNode, log: ReadLog): GeoPosition? {
        val latitude = point.attributes["lat"]?.trim()?.toDoubleOrNull()
        val longitude = point.attributes["lon"]?.trim()?.toDoubleOrNull()
        if (latitude == null || longitude == null || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            log.leave("bad point", "a <${point.name}> without a valid lat/lon was left out")
            return null
        }
        return GeoPosition(latitude, longitude)
    }

    private fun description(node: XmlNode): String? = node.childText("desc") ?: node.childText("cmt")

    private fun properties(name: String?, points: List<XmlNode>): Map<String, String> = buildMap {
        name?.let { put("name", it) }
        points.firstNotNullOfOrNull { it.childText("time") }?.let { put("timeBegin", it) }
        points.asReversed().firstNotNullOfOrNull { it.childText("time") }?.let { put("timeEnd", it) }
    }

    @OptIn(InternalWorldWindDrawApi::class)
    private fun thinned(positions: List<GeoPosition>, toleranceMeters: Double): List<GeoPosition> =
        if (toleranceMeters <= 0.0) positions else PathSimplifier.simplifyPath(positions, toleranceMeters).map { positions[it] }

    private const val LINE_WIDTH = 3f
    private val RED = ColorRgba(229, 57, 53, 255)
    private val WHITE = ColorRgba(255, 255, 255, 255)
}
