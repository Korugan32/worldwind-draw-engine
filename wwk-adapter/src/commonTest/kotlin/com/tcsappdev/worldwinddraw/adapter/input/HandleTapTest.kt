package com.tcsappdev.worldwinddraw.adapter.input

import com.tcsappdev.worldwinddraw.adapter.layer.DrawLayer
import com.tcsappdev.worldwinddraw.adapter.layer.TAP_RADIUS_KEY
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.geometry.VertexId
import com.tcsappdev.worldwinddraw.core.history.HistoryManager
import com.tcsappdev.worldwinddraw.core.repository.EntityRepository
import com.tcsappdev.worldwinddraw.core.state.DrawEvent
import com.tcsappdev.worldwinddraw.core.state.DrawMode
import com.tcsappdev.worldwinddraw.core.state.DrawStateMachine
import com.tcsappdev.worldwinddraw.core.state.DrawableEntityType
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import earth.worldwind.geom.Position
import earth.worldwind.geom.Vec2
import earth.worldwind.render.Renderable
import earth.worldwind.shape.Polygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which handle a touch is on once the bridge knows the screen: the nearest one, and only near its dot (see PickInputBridge's KDoc). */
class HandleTapTest {
    // A flat screen: one degree is 100 pixels. The ground under a point is the same place at altitude 0.
    private val screen = object : MapScreen {
        override fun screenPoint(position: Position) = Vec2(position.longitude.inDegrees * 100, position.latitude.inDegrees * 100)
        override fun groundAt(point: Vec2) = Position.fromDegrees(point.y / 100, point.x / 100, 0.0)
    }

    // A Placemark can't be made in Android's host tests (see PickInputBridgeTest); a one-point Polygon is also Movable, at that point.
    private fun handle(lat: Double, lon: Double, radius: Double = 20.0, tag: Renderable.() -> Unit) =
        Polygon(listOf(Position.fromDegrees(lat, lon, 0.0))).apply { putUserProperty(TAP_RADIUS_KEY, radius); tag() }

    private val square = DrawnPolygon(
        EntityId("A"), ShapeStyle.SolidColor(ColorRgba(0, 0, 0)),
        listOf(0.0 to 0.0, 0.0 to 1.0, 1.0 to 1.0, 1.0 to 0.0).mapIndexed { i, (lat, lon) -> Vertex(VertexId("v$i"), GeoPosition(lat, lon)) },
    )

    private fun vertexHandle(i: Int) = square.vertices[i].position.let { p ->
        handle(p.latitude, p.longitude) { putUserProperty(DrawLayer.ENTITY_ID_KEY, square.id); putUserProperty(DrawLayer.VERTEX_ID_KEY, square.vertices[i].id) }
    }

    @Test
    fun aTapGoesToTheNearestHandleNotTheOneWwkPicked() {
        val repository = EntityRepository().apply { add(square) }
        val machine = DrawStateMachine(HistoryManager(), repository).apply { onEvent(DrawEvent.ModeChange(DrawMode.Edit(square.id))) }
        val handles = square.vertices.indices.map(::vertexHandle)
        val bridge = PickInputBridge(machine) { handles }.apply { this.screen = this@HandleTapTest.screen }

        // WWK picked the handle of v0, but the finger is 10 px from v1's dot.
        bridge.onObjectPicked(handles[0], Position.fromDegrees(0.0, 0.9, 0.0))

        assertEquals(VertexId("v1"), (machine.state.value.mode as DrawMode.Edit).selectedVertexId)
    }

    @Test
    fun aTapInTheGrabAreaButAwayFromTheDotIsATapOnTheGround() {
        val machine = DrawStateMachine(HistoryManager(), EntityRepository())
        machine.onEvent(DrawEvent.ModeChange(DrawMode.Draw(DrawableEntityType.Polygon, emptyList())))
        machine.onEvent(DrawEvent.Click(GeoPosition(0.0, 0.0), null))
        val point = handle(0.0, 0.0) { putUserProperty(DrawLayer.DRAFT_POINT_INDEX_KEY, 0) }
        var tapped: Int? = null
        val bridge = PickInputBridge(machine) { listOf(point) }.apply { screen = this@HandleTapTest.screen; onDraftPointTapped = { tapped = it } }

        // 30 px from the dot (its tap radius is 20): a new point where the finger is, on the ground.
        bridge.onObjectPicked(point, Position.fromDegrees(0.0, 0.3, 500.0))
        assertEquals(listOf(GeoPosition(0.0, 0.0), GeoPosition(0.0, 0.3, 0.0)), (machine.state.value.mode as DrawMode.Draw).pendingVertices)
        assertNull(tapped)

        // 10 px: the point itself is tapped, and nothing is added.
        bridge.onObjectPicked(point, Position.fromDegrees(0.0, 0.1, 0.0))
        assertEquals(0, tapped)
        assertEquals(2, (machine.state.value.mode as DrawMode.Draw).pendingVertices.size)
    }

    @Test
    fun aTapAwayFromTheDotGoesThroughTheWindowsCallback() {
        val point = handle(0.0, 0.0) { putUserProperty(DrawLayer.DRAFT_POINT_INDEX_KEY, 0) }
        var seen: Position? = null
        val wrapper = object : earth.worldwind.gesture.SelectDragCallback {
            override fun onTerrainPicked(position: Position) { seen = position }
        }
        val bridge = PickInputBridge(DrawStateMachine(HistoryManager(), EntityRepository())) { listOf(point) }
            .apply { screen = this@HandleTapTest.screen; windowInput = { wrapper } }

        bridge.onObjectPicked(point, Position.fromDegrees(0.5, 0.0, 300.0))

        assertEquals(0.5, seen!!.latitude.inDegrees, 1e-9)
        assertEquals(0.0, seen.altitude)
    }

    @Test
    fun aDragHoldsTheHandleNearestToWhereTheFingerFirstMoves() {
        val repository = EntityRepository().apply { add(square) }
        val machine = DrawStateMachine(HistoryManager(), repository).apply { onEvent(DrawEvent.ModeChange(DrawMode.Edit(square.id))) }
        val handles = square.vertices.indices.map(::vertexHandle)
        val bridge = PickInputBridge(machine) { handles }.apply { this.screen = this@HandleTapTest.screen }

        // WWK holds v0, but the finger starts next to v1 and moves on.
        bridge.onObjectMoved(handles[0], Position.fromDegrees(0.0, 0.0, 0.0), Position.fromDegrees(0.0, 0.95, 0.0))
        bridge.onObjectMoved(handles[0], Position.fromDegrees(0.0, 0.0, 0.0), Position.fromDegrees(-0.2, 1.1, 0.0))
        bridge.onObjectMovingFinished(handles[0], Position.fromDegrees(0.0, 0.0, 0.0))

        val moved = (repository.entities.value.single() as DrawnPolygon).vertices
        assertEquals(GeoPosition(0.0, 0.0), moved[0].position)
        assertEquals(-0.2, moved[1].position.latitude, 1e-9)
        assertEquals(1.1, moved[1].position.longitude, 1e-9)
    }
}
