package com.tcsappdev.worldwinddraw.booleanops

import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.Antimeridian
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.LocalFrame
import com.tcsappdev.worldwinddraw.core.geometry.Plane
import com.tcsappdev.worldwinddraw.core.geometry.PolygonParts
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.geometry.VertexId
import com.tcsappdev.worldwinddraw.core.overlay.InvalidShapeException
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryCollection
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.Polygon
import org.locationtech.jts.geom.PrecisionModel
import org.locationtech.jts.operation.buffer.BufferOp
import org.locationtech.jts.operation.buffer.BufferParameters
import org.locationtech.jts.operation.overlayng.OverlayNG
import org.locationtech.jts.operation.overlayng.OverlayNGRobust
import org.locationtech.jts.operation.valid.IsValidOp

// The bridge to JTS: a DrawnPolygon to a JTS geometry (x = longitude, y = latitude), the overlay, and the result back to rings with vertex ids.
// Shapes across the antimeridian are turned about the axis first, until they aren't cut (see Antimeridian), and the result turned back.

internal object JtsOverlay {
    enum class Operation(val code: Int) {
        Union(OverlayNG.UNION),
        Difference(OverlayNG.DIFFERENCE),
        Intersection(OverlayNG.INTERSECTION),
    }

    private val factory = GeometryFactory()

    fun run(operation: Operation, a: DrawnPolygon, b: DrawnPolygon, gridSize: Double, newVertexId: () -> VertexId): List<List<Vertex>> {
        require(gridSize >= 0.0 && gridSize.isFinite()) { "gridSize must be 0 or more, was $gridSize" }
        val turn = Antimeridian.center(positionsOf(a) + positionsOf(b))
        val first = geometryOf(a, turn)
        val second = geometryOf(b, turn)
        val result = if (gridSize == 0.0) {
            OverlayNGRobust.overlay(first, second, operation.code)
        } else {
            OverlayNG.overlay(first, second, operation.code, PrecisionModel(1.0 / gridSize))
        }
        return ringsOf(result, listOf(a, b), gridSize, turn, newVertexId)
    }

    /**
     * [polygon] with a strip of [distanceMeters] taken off its inside: done on a flat map in metres around the plot (a buffer needs the same
     * distance in every direction, which longitude and latitude do not give), with mitred corners.
     */
    fun inset(polygon: DrawnPolygon, distanceMeters: Double, newVertexId: () -> VertexId): List<List<Vertex>> {
        requireDistance(distanceMeters)
        return insetFlat(polygon, newVertexId) { flat, _ ->
            BufferOp.bufferOp(flat, -distanceMeters, BufferParameters(QUADRANT_SEGMENTS, BufferParameters.CAP_FLAT, BufferParameters.JOIN_MITRE, MITRE_LIMIT))
        }
    }

    /**
     * [polygon] with a strip along each edge taken off its inside, each as wide as [distanceMeters] says. An even buffer cannot do this, so the
     * strips are made one by one (see [EdgeStrips]) and cut off together.
     */
    fun inset(polygon: DrawnPolygon, distanceMeters: (ring: Int, edge: Int) -> Double, newVertexId: () -> VertexId): List<List<Vertex>> {
        val distances = polygon.rings.mapIndexed { ring, vertices -> DoubleArray(vertices.size) { edge -> distanceMeters(ring, edge).also(::requireDistance) } }
        return insetFlat(polygon, newVertexId) { flat, frame ->
            val rings = polygon.rings.map { ring -> ring.map { frame.toPlane(it.position) } }
            val strips = EdgeStrips.of(rings, distances).map { corners ->
                val coordinates = corners.map { Coordinate(it.x, it.y) }
                factory.createPolygon((coordinates + coordinates.first().copy()).toTypedArray())
            }
            if (strips.isEmpty()) flat else OverlayNGRobust.overlay(flat, OverlayNGRobust.union(strips), OverlayNG.DIFFERENCE)
        }
    }

    private fun requireDistance(distanceMeters: Double) =
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) { "the distance has to be 0 or more, was $distanceMeters" }

    private fun insetFlat(polygon: DrawnPolygon, newVertexId: () -> VertexId, inset: (Geometry, LocalFrame) -> Geometry): List<List<Vertex>> {
        val turn = Antimeridian.center(positionsOf(polygon))
        geometryOf(polygon, turn) // the shape has to be valid (as the overlays ask)
        // The frame's middle is worked out turned, so that a plot across the antimeridian has it among its points (LocalFrame itself goes the
        // short way round).
        val positions = Antimeridian.shifted(positionsOf(polygon), turn).flatten()
        val middle = Antimeridian.unshifted(positions.sumOf { it.longitude } / positions.size, turn)
        val frame = LocalFrame(GeoPosition(positions.sumOf { it.latitude } / positions.size, middle))
        val flat = build(polygon) { frame.toPlane(it).let { p -> Coordinate(p.x, p.y) } }
        val inner = inset(flat, frame)

        val polygons = ArrayList<Polygon>()
        collectPolygons(inner, polygons)
        val taken = HashSet<String>()
        polygon.rings.forEach { ring -> ring.forEach { taken += it.id.id } }
        fun vertexAt(c: Coordinate): Vertex {
            // newVertexId has to give ids that nothing else has; one that keeps giving the same id would make this go on for ever.
            repeat(MAX_ID_ATTEMPTS) {
                val id = newVertexId()
                if (taken.add(id.id)) return Vertex(id, frame.toGeo(Plane(c.x, c.y)))
            }
            throw IllegalArgumentException("newVertexId gave $MAX_ID_ATTEMPTS ids in a row that are already used: it has to make new ones")
        }
        val rings = ArrayList<List<Vertex>>()
        for (part in polygons) {
            rings += ringVertices(part.getExteriorRing().getCoordinates(), ::vertexAt)
            for (i in 0 until part.getNumInteriorRing()) rings += ringVertices(part.getInteriorRingN(i).getCoordinates(), ::vertexAt)
        }
        return rings
    }

    private const val QUADRANT_SEGMENTS = 8
    private const val MAX_ID_ATTEMPTS = 1_000
    private const val MITRE_LIMIT = 10.0

    fun invalidReason(polygon: DrawnPolygon): String? {
        val geometry = try {
            build(polygon, turned(Antimeridian.center(positionsOf(polygon))))
        } catch (e: IllegalArgumentException) {
            return e.message ?: "not a polygon"
        }
        return IsValidOp(geometry).getValidationError()?.getMessage()
    }

    // ---- DrawnPolygon -> JTS ----

    private fun positionsOf(polygon: DrawnPolygon): List<List<GeoPosition>> = polygon.rings.map { ring -> ring.map { it.position } }

    // A position as a JTS coordinate, on the globe turned by [turn] degrees westward.
    private fun turned(turn: Double): (GeoPosition) -> Coordinate = { Coordinate(Antimeridian.wrap(it.longitude - turn), it.latitude) }

    private fun geometryOf(polygon: DrawnPolygon, turn: Double): Geometry {
        val geometry = try {
            build(polygon, turned(turn))
        } catch (e: IllegalArgumentException) {
            throw InvalidShapeException("shape \"${polygon.id.id}\" is not a valid polygon: ${e.message}", e)
        }
        IsValidOp(geometry).getValidationError()?.let { throw InvalidShapeException("shape \"${polygon.id.id}\" is not a valid polygon: ${it.getMessage()}") }
        return geometry
    }

    // The rings of a DrawnPolygon are parts and holes together (even-odd); PolygonParts tells which is which: a part is an outline with its holes.
    private fun build(polygon: DrawnPolygon, coordinate: (GeoPosition) -> Coordinate): Geometry {
        val parts = PolygonParts.split(polygon.rings.map { ring -> ring.map { it.position } })
        val polygons = parts.map { part ->
            val shell = ringOf(part.first(), coordinate)
            val holes = part.drop(1).map { ringOf(it, coordinate) }.toTypedArray()
            factory.createPolygon(shell, holes)
        }
        require(polygons.isNotEmpty()) { "no ring with 3 points" }
        return if (polygons.size == 1) polygons.single() else factory.createMultiPolygon(polygons.toTypedArray())
    }

    private fun ringOf(positions: List<GeoPosition>, coordinate: (GeoPosition) -> Coordinate): LinearRing {
        val coordinates = positions.map(coordinate)
        return factory.createLinearRing((coordinates + coordinates.first()).toTypedArray())
    }

    // ---- JTS -> rings ----

    private fun ringsOf(result: Geometry, inputs: List<DrawnPolygon>, gridSize: Double, turn: Double, newVertexId: () -> VertexId): List<List<Vertex>> {
        val polygons = ArrayList<Polygon>()
        collectPolygons(result, polygons)
        if (polygons.isEmpty()) return emptyList()

        // The inputs' vertices by where the overlay will have them: on the grid, so a vertex that was moved to its cell is still found. The
        // first one at a place wins, and [a] comes first.
        val precision = if (gridSize == 0.0) null else PrecisionModel(1.0 / gridSize)
        fun key(longitude: Double, latitude: Double) =
            if (precision == null) longitude to latitude else precision.makePrecise(longitude) to precision.makePrecise(latitude)
        val known = HashMap<Pair<Double, Double>, Vertex>()
        for (input in inputs) for (ring in input.rings) for (vertex in ring) {
            val at = key(Antimeridian.wrap(vertex.position.longitude - turn), vertex.position.latitude)
            if (at !in known) known[at] = vertex
        }
        val used = HashSet<String>()
        inputs.forEach { input -> input.rings.forEach { ring -> ring.forEach { used += it.id.id } } }
        val taken = HashSet<String>()

        fun fresh(): VertexId {
            while (true) {
                val id = newVertexId()
                if (id.id !in used && taken.add(id.id)) return id
            }
        }

        fun vertexAt(coordinate: Coordinate): Vertex {
            val original = known[coordinate.x to coordinate.y]
            // A kept vertex is the original (id, metadata and exact position), unless its id was already given out in this result.
            if (original != null && taken.add(original.id.id)) return original
            return Vertex(fresh(), GeoPosition(latitude = coordinate.y, longitude = Antimeridian.unshifted(coordinate.x, turn)))
        }

        val rings = ArrayList<List<Vertex>>()
        for (polygon in polygons) {
            rings += ringVertices(polygon.getExteriorRing().getCoordinates(), ::vertexAt)
            for (i in 0 until polygon.getNumInteriorRing()) rings += ringVertices(polygon.getInteriorRingN(i).getCoordinates(), ::vertexAt)
        }
        return rings
    }

    // The ring without its closing point, which repeats the first.
    private fun ringVertices(coordinates: Array<Coordinate>, vertexAt: (Coordinate) -> Vertex): List<Vertex> =
        coordinates.dropLast(1).map(vertexAt)

    // An overlay of polygons can also leave lines and points (two shapes that only touch); those are not shapes of ours.
    private fun collectPolygons(geometry: Geometry, out: MutableList<Polygon>) {
        when {
            geometry.isEmpty() -> {}
            geometry is Polygon -> out += geometry
            // a MultiPolygon or a mixed collection: look inside (only those, a line's "member" is itself)
            geometry is GeometryCollection -> for (i in 0 until geometry.getNumGeometries()) collectPolygons(geometry.getGeometryN(i), out)
        }
    }
}
