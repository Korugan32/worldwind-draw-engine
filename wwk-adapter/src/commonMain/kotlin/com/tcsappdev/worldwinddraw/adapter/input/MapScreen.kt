package com.tcsappdev.worldwinddraw.adapter.input

import earth.worldwind.WorldWind
import earth.worldwind.geom.Position
import earth.worldwind.geom.Vec2

/** Where things are on the screen of the map a [PickInputBridge] gets its touches from; a test gives its own. */
internal interface MapScreen {
    /** The screen point (pixels) of [position], or null when it is not in front of the camera. */
    fun screenPoint(position: Position): Vec2?

    /** The place on the ground under the screen point [point], or null when it misses the globe. */
    fun groundAt(point: Vec2): Position?
}

internal class EngineScreen(private val engine: WorldWind) : MapScreen {
    override fun screenPoint(position: Position): Vec2? = Vec2().takeIf { engine.geographicToScreenPoint(position, it) }

    override fun groundAt(point: Vec2): Position? = Position().takeIf { engine.screenPointToGroundPosition(point.x, point.y, it) }
}
