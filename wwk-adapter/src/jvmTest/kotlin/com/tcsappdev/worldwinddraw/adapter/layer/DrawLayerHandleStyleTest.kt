package com.tcsappdev.worldwinddraw.adapter.layer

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
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.HandleStyle
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import earth.worldwind.shape.Placemark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// jvmTest, not commonTest: entering Edit mode builds handle Placemarks, and PlacemarkAttributes()
// can't be constructed in Android's plain host unit tests (see StyleAttributesMapperTest).
class DrawLayerHandleStyleTest {
    private val id = EntityId("A")

    // An edit handle is two renderables: a visible dot that is NOT pickable, and an invisible
    // pickable square (tagged for PickInputBridge) that a finger actually grabs.
    private class Setup(val layer: DrawLayer, val stateMachine: DrawStateMachine) {
        fun placemarks() = layer.filterIsInstance<Placemark>()
        fun dots() = placemarks().filter { !it.isPickEnabled }
        fun dotsOf(diameter: Float) = dots().count { kotlin.math.abs(it.attributes.imageScale * HANDLE_IMAGE_DISC_DIAMETER - diameter) < 1e-3 }
        fun vertexTargets() = placemarks().filter { it.hasUserProperty(DrawLayer.VERTEX_ID_KEY) }
        fun midpointTargets() = placemarks().filter { it.hasUserProperty(DrawLayer.EDGE_INDEX_KEY) }
    }

    private fun editing(scope: CoroutineScope, onContentChanged: () -> Unit = {}, handleStyle: HandleStyle? = null): Setup {
        val repository = EntityRepository()
        val stateMachine = DrawStateMachine(HistoryManager(), repository)
        repository.add(
            DrawnPolygon(
                id = id,
                style = ShapeStyle.SolidColor(ColorRgba(0, 0, 0)),
                vertices = listOf(
                    Vertex(VertexId("v1"), GeoPosition(0.0, 0.0)),
                    Vertex(VertexId("v2"), GeoPosition(1.0, 0.0)),
                    Vertex(VertexId("v3"), GeoPosition(1.0, 1.0)),
                ),
            )
        )
        val layer = if (handleStyle != null) DrawLayer(repository, stateMachine, scope, onContentChanged, handleStyle)
        else DrawLayer(repository, stateMachine, scope, onContentChanged)
        stateMachine.onEvent(DrawEvent.ModeChange(DrawMode.Edit(id)))
        return Setup(layer, stateMachine)
    }

    @Test
    fun appliesTheRequestedDiameters() = runTest {
        val setup = editing(backgroundScope, handleStyle = HandleStyle(vertexDiameter = 31f, midpointDiameter = 17f))
        delay(50)

        // 3 vertex dots + 3 midpoint dots; they differ in size, so the two kinds are told apart by it.
        assertEquals(3, setup.dotsOf(31f))
        assertEquals(3, setup.dotsOf(17f))
    }

    @Test
    fun usesTheDefaultStyleWhenNoneIsGiven() = runTest {
        val setup = editing(backgroundScope)
        delay(50)

        val style = HandleStyle()
        assertEquals(3, setup.dotsOf(style.vertexDiameter))
        assertEquals(3, setup.dotsOf(style.midpointDiameter))
    }

    @Test
    fun changingHandleStyleResizesTheLiveHandlesAndRequestsARedraw() = runTest {
        var redraws = 0
        val setup = editing(backgroundScope, onContentChanged = { redraws++ })
        delay(50)
        val before = redraws

        setup.layer.handleStyle = HandleStyle(vertexDiameter = 50f, midpointDiameter = 40f)
        delay(50)

        assertEquals(3, setup.dotsOf(50f))
        assertEquals(3, setup.dotsOf(40f))
        assertTrue(redraws > before, "a live size change must ask the host to redraw")
        assertEquals(HandleStyle(vertexDiameter = 50f, midpointDiameter = 40f), setup.layer.handleStyle)
    }

    @Test
    fun handleFillColorIsAppliedAndCanBeChangedLive() = runTest {
        val setup = editing(backgroundScope, handleStyle = HandleStyle(fillColor = ColorRgba(255, 0, 0)))
        delay(50)
        fun withFill(color: ColorRgba) = HandleStyle(fillColor = color).let { style ->
            setup.dots().count { it.attributes.imageSource === vertexHandleImage(style.ringColor, color) } to
                setup.dots().count { it.attributes.imageSource === midpointHandleImage(style.ringColor, color, style.plusColor) }
        }
        assertEquals(3 to 3, withFill(ColorRgba(255, 0, 0)))

        setup.layer.handleStyle = HandleStyle(fillColor = ColorRgba(0, 0, 255))
        delay(50)

        assertEquals(3 to 3, withFill(ColorRgba(0, 0, 255)))
    }

    @Test
    fun everyHandleHasAnInvisiblePickableTargetBiggerThanItsDot() = runTest {
        val setup = editing(backgroundScope, handleStyle = HandleStyle(vertexDiameter = 27f, midpointDiameter = 24f, touchTargetDiameter = 60f))
        delay(50)

        // The dots are not pickable; only the tagged targets are — and they are what a finger grabs.
        assertEquals(3, setup.vertexTargets().size)
        assertEquals(3, setup.midpointTargets().size)
        assertTrue(setup.dots().none { it.isPickEnabled })
        (setup.vertexTargets() + setup.midpointTargets()).forEach { target ->
            assertTrue(target.isPickEnabled)
            assertEquals(60.0, target.attributes.imageScale)
            // Fully transparent: it must draw nothing visible.
            assertEquals(0f, target.attributes.imageColor.alpha)
        }
    }

    @Test
    fun aTargetIsNeverSmallerThanTheDotItBelongsTo() = runTest {
        val setup = editing(backgroundScope, handleStyle = HandleStyle(vertexDiameter = 40f, midpointDiameter = 20f, touchTargetDiameter = 30f))
        delay(50)

        assertTrue(setup.vertexTargets().all { it.attributes.imageScale == 40.0 }, "raised to the dot's own size")
        assertTrue(setup.midpointTargets().all { it.attributes.imageScale == 30.0 })
    }

    @Test
    fun thePlusHandlesAreHiddenWhileTheCameraIsTooFarForThem() = runTest {
        val repository = EntityRepository()
        val stateMachine = DrawStateMachine(HistoryManager(), repository)
        val id = EntityId("T")
        repository.add(degreeTriangle(id)) // edges of 111 km and more
        val layer = DrawLayer(repository, stateMachine, backgroundScope)
        stateMachine.onEvent(DrawEvent.ModeChange(DrawMode.Edit(id)))
        delay(50)
        fun plusCount() = layer.count { it.getUserProperty<Any>(DrawLayer.EDGE_INDEX_KEY) != null }
        fun vertexCount() = layer.count { it.getUserProperty<Any>(DrawLayer.VERTEX_ID_KEY) != null }

        layer.onFrame(level = LodLevel.NONE, handleLevel = LodLevel.NONE, view = null, pixelMeters = 100.0) // an edge is 1,100 pixels
        assertEquals(3, plusCount())
        layer.onFrame(level = LodLevel.NONE, handleLevel = LodLevel.NONE, view = null, pixelMeters = 10_000.0) // 11 pixels
        assertEquals(0, plusCount())
        assertEquals(3, vertexCount(), "the corners stay")
        layer.onFrame(level = LodLevel.NONE, handleLevel = LodLevel.NONE, view = null, pixelMeters = 100.0)
        assertEquals(3, plusCount())
    }

    @Test
    fun theGrabAreasOfTheHandlesAreKnownWithHowNearATapMustBe() = runTest {
        val repository = EntityRepository()
        val stateMachine = DrawStateMachine(HistoryManager(), repository)
        val id = EntityId("T")
        repository.add(degreeTriangle(id))
        val layer = DrawLayer(repository, stateMachine, backgroundScope, handleStyle = HandleStyle(vertexDiameter = 20f, midpointDiameter = 16f, tapSlack = 6f))
        stateMachine.onEvent(DrawEvent.ModeChange(DrawMode.Edit(id)))
        delay(50)
        val targets = layer.handleTargets
        assertEquals(6, targets.size, "three corners and three \"+\"")
        assertTrue(targets.all { it in layer && it.isPickEnabled })
        assertEquals(setOf(16.0, 14.0), targets.map { it.getUserProperty<Double>(TAP_RADIUS_KEY) }.toSet())
        stateMachine.onEvent(DrawEvent.ModeChange(DrawMode.Idle))
        delay(50)
        assertTrue(layer.handleTargets.isEmpty())
    }

    private fun degreeTriangle(id: EntityId) = DrawnPolygon(
        id = id,
        style = ShapeStyle.SolidColor(ColorRgba(0, 0, 0)),
        vertices = listOf(
            Vertex(VertexId("v1"), GeoPosition(0.0, 0.0)),
            Vertex(VertexId("v2"), GeoPosition(1.0, 0.0)),
            Vertex(VertexId("v3"), GeoPosition(1.0, 1.0)),
        ),
    )
}
