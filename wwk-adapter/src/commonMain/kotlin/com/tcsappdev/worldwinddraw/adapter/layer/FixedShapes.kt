package com.tcsappdev.worldwinddraw.adapter.layer

import earth.worldwind.geom.Position
import earth.worldwind.shape.Path
import earth.worldwind.shape.Polygon
import earth.worldwind.shape.ShapeAttributes

/**
 * A polygon whose corners don't change once it is made: a changed shape gets a new one. WWK otherwise reads every corner of every shape on
 * every frame to see whether one has moved, about a quarter of a frame's time on a map with a few hundred shapes. (Who does move a corner of
 * one calls `reset()`.)
 */
internal open class FixedPolygon(positions: List<Position>, attributes: ShapeAttributes) : Polygon(positions, attributes) {
    override fun computeContentHash(): Long = 0L
}

/** See [FixedPolygon]. */
internal class FixedPath(positions: List<Position>, attributes: ShapeAttributes) : Path(positions, attributes) {
    override fun computeContentHash(): Long = 0L
}
