package com.tcsappdev.worldwinddraw.adapter.input

import com.tcsappdev.worldwinddraw.adapter.layer.DrawLayer
import com.tcsappdev.worldwinddraw.adapter.layer.TAP_RADIUS_KEY
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.VertexId
import com.tcsappdev.worldwinddraw.core.state.DrawEvent
import com.tcsappdev.worldwinddraw.core.state.DrawStateMachine
import earth.worldwind.geom.Position
import earth.worldwind.geom.Vec2
import earth.worldwind.gesture.SelectDragCallback
import earth.worldwind.render.Renderable
import earth.worldwind.shape.Movable
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Translates WWK's [SelectDragCallback] gestures into [DrawEvent]s for [stateMachine] — the
 * single entry point real user input reaches the draw engine through.
 *
 * [SelectDragCallback] is defined once in `commonMain` by WWK itself and backed by a
 * platform-specific gesture detector on every target (Android/JVM/JS/iOS), so this whole
 * bridge is ordinary shared code — a host wires it up per-platform with one line:
 * `worldWindow.selectDragDetector.callback = pickInputBridge`.
 *
 * [canMoveObjects] arms WWK's drag machinery for two kinds of handle placemarks (see
 * [DrawLayer]'s KDoc): a vertex handle (tagged with [DrawLayer.VERTEX_ID_KEY]) and a
 * midpoint handle (tagged with [DrawLayer.EDGE_INDEX_KEY]) — never for a whole
 * polygon/polyline/marker. Dragging either still moves the placemark via WWK's own
 * `Movable.moveTo` (harmless — [DrawLayer] rebuilds and replaces it right after, driven by
 * the effect [onObjectMoved] has through [stateMachine]), but
 * [onObjectMoved]/[onObjectMovingFinished] are what actually drive the draw engine,
 * converting each step into [DrawEvent.DragStart]/[DrawEvent.DragMove]/[DrawEvent.DragEnd].
 *
 * The same two handle kinds exist on a shape that is still being drawn (see [DrawLayer.DRAFT_POINT_INDEX_KEY]):
 * they carry an index into the draft instead of an entity/vertex id, and dragging them reshapes the
 * draft ([DrawEvent.DragStart.hitDraftPointIndex]/[DrawEvent.DragStart.hitDraftEdgeIndex]).
 *
 * The marker being edited has a move target too (see [DrawLayer.MARKER_MOVE_KEY]): dragging it moves the
 * marker ([DrawEvent.DragStart.hitMarker]).
 *
 * **Grab offset (midpoint and marker drags).** WWK drags a ground-clamped handle by snapping it straight
 * to the cursor (`toPosition` is the terrain under the finger), keeping no memory of where on
 * the handle it was grabbed, and a drag only starts once the finger has moved past the touch
 * slop. So the first `toPosition` is already some distance — the grab point's offset from the
 * handle's centre plus the slop — away from the handle. Passed through as-is, the new vertex
 * would leap that far on the first move, and because it's a brand-new spike on the outline the
 * whole shape visibly "grows" at once. Instead the offset between the handle
 * (`fromPosition`, WWK's reference position for a `Movable`) and that first cursor position is
 * remembered, and every later position is shifted back by it: the new vertex starts exactly
 * where the handle was and then follows the finger, staying at the same distance from it.
 * Vertex-handle drags are unchanged (they already move an existing point, not grow the shape).
 *
 * A midpoint-handle drag needs a fresh [VertexId] only once it actually commits (at
 * [DragEnd][DrawEvent.DragEnd] — see [DrawMode.Edit.ActiveDrag.NewVertex][com.tcsappdev.worldwinddraw.core.state.DrawMode.Edit.ActiveDrag]'s
 * KDoc for why nothing is inserted before then), so [pendingNewVertexId] is generated once
 * at [DragStart][DrawEvent.DragStart] and carried across the gesture by this bridge, not
 * regenerated on every step.
 *
 * **Positions are on the ground.** WWK reports a picked position at the terrain's elevation; every position this bridge sends is at
 * altitude 0 instead, so a tap never writes the terrain height into a vertex (a polyline with altitude above 0 is drawn as a 3D route
 * in the air, see `PolylineMapper`, and would sink into hills). [onObjectMovingFinished] ends the drag where the finger last moved, not
 * at the position WWK passes: on the web and iOS WWK 2.1.1 reports the position the drag STARTED at there, and the vertex would jump
 * back.
 *
 * **Which handle a touch is on.** A handle's grab area is much wider than its dot (see `HandleStyle.touchTargetDiameter`), and seen
 * from far away the grab areas of neighbouring points overlap, the one drawn last winning the pick. Once the engine is attached to a
 * window (it then knows the screen and [handles]), a tap is on the handle nearest to the finger on the screen, and only within
 * `HandleStyle.tapSlack` of its dot: farther out it is a tap on the ground under the finger, sent to the window's own touch callback
 * (so a host that wraps this bridge sees it as one). A drag takes the handle nearest to where the finger first moves, and starts
 * from that handle's place. Without a window the handle WWK picked is used as it is.
 */
public class PickInputBridge(
    private val stateMachine: DrawStateMachine,
    private val handles: () -> List<Renderable> = { emptyList() },
) : SelectDragCallback {
    // Set when the engine is attached to a window (see attachTo).
    internal var screen: MapScreen? = null
    // The callback the window gives its touches to, which may be a host's wrapper around this bridge.
    internal var windowInput: () -> SelectDragCallback? = { null }
    internal var onDraftPointTapped: (Int) -> Unit = {}
    // The handle the current drag holds (chosen at its first move); null between drags.
    private var dragged: Any? = null

    private var isDragging = false
    private var pendingNewVertexId: VertexId? = null
    // Where the current drag last moved to (grab offset already removed); null between drags.
    private var lastDragPosition: GeoPosition? = null

    // How far (degrees) the cursor was from the midpoint handle when its drag began; see the
    // class KDoc. Zero for any other drag, and between drags.
    private var grabOffsetLatitude = 0.0
    private var grabOffsetLongitude = 0.0

    /**
     * Must be true for [onObjectPicked] to ever fire — see [SelectDragCallback]'s KDoc. False for a bare [Position]: on the web a
     * point pick lists the terrain as the top object, as its position, and a tap there must reach [onTerrainPicked] instead.
     */
    override fun canPickObjects(userObject: Any): Boolean = userObject !is Position

    override fun onObjectPicked(userObject: Any, position: Position) {
        val target = tapTarget(userObject)
        val hit = if (target != null) handleTapped(target, position) ?: return tapOnGround(position) else userObject
        // A tap on a draft's own handle must not add a point under it: dragging is how a handle is
        // used, and a tap landing exactly on an existing point would otherwise just duplicate it.
        draftPointIndexOf(hit)?.let { return onDraftPointTapped(it) }
        if (isDraftHandle(hit)) return
        // A vertex handle names its vertex, which is how a tap selects it. The "+" on a stretch's middle vertex also carries a vertex id
        // (dragging it moves that vertex) but is not a handle ON a vertex, so tapping it selects nothing.
        val vertex = if ((hit as? Renderable)?.hasUserProperty(DrawLayer.STRETCH_MIDDLE_KEY) == true) null else vertexIdOf(hit)
        stateMachine.onEvent(DrawEvent.Click(position.onGround(), entityIdOf(hit), hitVertexId = vertex))
    }

    override fun onTerrainPicked(position: Position) {
        stateMachine.onEvent(DrawEvent.Click(position.onGround(), hitEntityId = null))
    }

    // onNothingPicked() is left as the default no-op: a tap that misses the globe entirely
    // has no geographic position to attach to a Click event.

    override fun canMoveObjects(userObject: Any): Boolean {
        if (isDraftHandle(userObject)) return true
        if (entityIdOf(userObject) == null) return false
        return vertexIdOf(userObject) != null || edgeIndexOf(userObject) != null || isMarkerMove(userObject)
    }

    override fun onObjectMoved(userObject: Any, fromPosition: Position, toPosition: Position) {
        val held = dragged ?: nearestForDrag(userObject, toPosition).also { dragged = it }
        // WWK starts the drag from the picked handle's place; another handle starts from its own.
        val from = if (held !== userObject) (held as Renderable).place else fromPosition
        val draftPoint = draftPointIndexOf(held)
        val draftEdge = draftEdgeIndexOf(held)
        val entityId = entityIdOf(held)
        if (entityId == null && draftPoint == null && draftEdge == null) return
        if (!isDragging) {
            isDragging = true
            val vertexId = vertexIdOf(held)
            val edgeIndex = edgeIndexOf(held)
            when {
                draftPoint != null ->
                    stateMachine.onEvent(DrawEvent.DragStart(from.onGround(), null, null, hitDraftPointIndex = draftPoint))
                draftEdge != null -> {
                    rememberGrabOffset(from, toPosition)
                    stateMachine.onEvent(DrawEvent.DragStart(from.onGround(), null, null, hitDraftEdgeIndex = draftEdge))
                }
                isMarkerMove(held) -> {
                    // Like a midpoint handle, the marker must not leap to the finger when grabbed off-centre.
                    rememberGrabOffset(from, toPosition)
                    stateMachine.onEvent(
                        DrawEvent.DragStart(from.onGround(), hitVertexId = null, hitEntityId = entityId, hitMarker = true)
                    )
                }
                vertexId != null ->
                    stateMachine.onEvent(
                        DrawEvent.DragStart(
                            from.onGround(), vertexId, entityId,
                            hitSpanPrevId = spanOf(held, DrawLayer.SPAN_PREV_KEY),
                            hitSpanNextId = spanOf(held, DrawLayer.SPAN_NEXT_KEY),
                        )
                    )
                edgeIndex != null -> {
                    pendingNewVertexId = VertexId(Random.nextLong().toString())
                    rememberGrabOffset(from, toPosition)
                    stateMachine.onEvent(
                        DrawEvent.DragStart(
                            from.onGround(), hitVertexId = null, hitEntityId = entityId, hitEdgeIndex = edgeIndex,
                            hitRingIndex = ringIndexOf(held) ?: 0,
                        )
                    )
                }
                else -> {
                    isDragging = false
                    return
                }
            }
        }
        val to = toPosition.withoutGrabOffset()
        lastDragPosition = to
        stateMachine.onEvent(DrawEvent.DragMove(to))
    }

    override fun onObjectMovingFinished(userObject: Any, position: Position) {
        dragged = null
        if (!isDragging) return
        isDragging = false
        val newVertexId = pendingNewVertexId
        pendingNewVertexId = null
        val end = lastDragPosition ?: position.withoutGrabOffset()
        lastDragPosition = null
        stateMachine.onEvent(DrawEvent.DragEnd(end, newVertexId))
        grabOffsetLatitude = 0.0
        grabOffsetLongitude = 0.0
    }

    // The handle nearest to the finger, if the tap is close enough to its dot; null for a tap on the ground between handles.
    private fun handleTapped(picked: Renderable, position: Position): Renderable? {
        val screen = screen ?: return picked
        val finger = screen.screenPoint(position) ?: return picked
        val (handle, distance) = nearest(screen, finger, picked) ?: return picked
        val radius = handle.getUserProperty<Double>(TAP_RADIUS_KEY) ?: return handle
        return if (distance <= radius) handle else null
    }

    private fun nearestForDrag(picked: Any, finger: Position): Any {
        val target = tapTarget(picked) ?: return picked
        val screen = screen ?: return picked
        val point = screen.screenPoint(finger) ?: return picked
        return nearest(screen, point, target)?.first ?: picked
    }

    // The handle nearest to the screen point, with its distance in pixels. The picked one counts even if the layer has just replaced it.
    private fun nearest(screen: MapScreen, finger: Vec2, picked: Renderable): Pair<Renderable, Double>? {
        val all = handles().let { if (it.any { h -> h === picked }) it else it + picked }
        return all.mapNotNull { handle -> screen.screenPoint(handle.place)?.let { handle to hypot(it.x - finger.x, it.y - finger.y) } }
            .minByOrNull { it.second }
    }

    // A vertex or "+" handle's grab area (the layer makes them Placemarks, which are Movable).
    private fun tapTarget(userObject: Any): Renderable? =
        (userObject as? Renderable)?.takeIf { it is Movable && it.hasUserProperty(TAP_RADIUS_KEY) }

    private val Renderable.place: Position get() = (this as Movable).referencePosition

    private fun tapOnGround(position: Position) {
        val ground = screen?.let { screen -> screen.screenPoint(position)?.let(screen::groundAt) } ?: position
        (windowInput() ?: this).onTerrainPicked(ground)
    }

    private fun rememberGrabOffset(fromPosition: Position, toPosition: Position) {
        grabOffsetLatitude = toPosition.latitude.inDegrees - fromPosition.latitude.inDegrees
        grabOffsetLongitude = shortestLongitudeDelta(toPosition.longitude.inDegrees - fromPosition.longitude.inDegrees)
    }

    private fun Position.withoutGrabOffset(): GeoPosition {
        val geo = onGround()
        if (grabOffsetLatitude == 0.0 && grabOffsetLongitude == 0.0) return geo
        return GeoPosition(
            latitude = (geo.latitude - grabOffsetLatitude).coerceIn(-90.0, 90.0),
            longitude = ((geo.longitude - grabOffsetLongitude + 540.0) % 360.0) - 180.0,
        )
    }

    private fun Position.onGround(): GeoPosition = GeoPosition(latitude.inDegrees, longitude.inDegrees, 0.0)

    /** [delta] wrapped into -180..180, so a drag across the antimeridian doesn't produce a ~360 degree offset. */
    private fun shortestLongitudeDelta(delta: Double): Double = ((delta + 540.0) % 360.0) - 180.0

    private fun isMarkerMove(userObject: Any) =
        (userObject as? Renderable)?.getUserProperty<Boolean>(DrawLayer.MARKER_MOVE_KEY) == true

    private fun draftPointIndexOf(userObject: Any): Int? =
        (userObject as? Renderable)?.getUserProperty(DrawLayer.DRAFT_POINT_INDEX_KEY)

    private fun draftEdgeIndexOf(userObject: Any): Int? =
        (userObject as? Renderable)?.getUserProperty(DrawLayer.DRAFT_EDGE_INDEX_KEY)

    private fun isDraftHandle(userObject: Any) = draftPointIndexOf(userObject) != null || draftEdgeIndexOf(userObject) != null

    private fun entityIdOf(userObject: Any): EntityId? =
        (userObject as? Renderable)?.getUserProperty(DrawLayer.ENTITY_ID_KEY)

    private fun vertexIdOf(userObject: Any): VertexId? =
        (userObject as? Renderable)?.getUserProperty(DrawLayer.VERTEX_ID_KEY)

    private fun spanOf(userObject: Any, key: String): VertexId? =
        (userObject as? Renderable)?.getUserProperty(key)

    private fun edgeIndexOf(userObject: Any): Int? =
        (userObject as? Renderable)?.getUserProperty(DrawLayer.EDGE_INDEX_KEY)

    private fun ringIndexOf(userObject: Any): Int? =
        (userObject as? Renderable)?.getUserProperty(DrawLayer.RING_INDEX_KEY)
}
