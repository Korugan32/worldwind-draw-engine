package com.tcsappdev.worldwinddraw.adapter.layer

import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.geometry.VertexId
import com.tcsappdev.worldwinddraw.core.history.HistoryManager
import com.tcsappdev.worldwinddraw.core.raster.PictureArea
import com.tcsappdev.worldwinddraw.core.repository.EntityRepository
import com.tcsappdev.worldwinddraw.core.state.DrawEvent
import com.tcsappdev.worldwinddraw.core.state.DrawMode
import com.tcsappdev.worldwinddraw.core.state.DrawStateMachine
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ImageFit
import com.tcsappdev.worldwinddraw.core.style.ImageRef
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import earth.worldwind.shape.Polygon
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// jvmTest: decoding a picture and building WWK renderables is platform code (the Android version was
// checked on an emulator, see docs/PLAN.md).
class ImageFillTest {
    private fun png(width: Int = 60, height: Int = 40): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply { color = Color.RED; fillRect(0, 0, width, height); dispose() }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    // The one picture of a shape that doesn't cross the antimeridian; null if there is none.
    private fun surfaceOf(polygon: DrawnPolygon, fill: ShapeStyle.ImageFill) = imageFillSurface(polygon, fill).let { assertTrue(it.size <= 1); it.singleOrNull() }

    private fun polygon(style: ShapeStyle, id: String = "A") = DrawnPolygon(
        id = EntityId(id),
        style = style,
        vertices = listOf(
            Vertex(VertexId("v1"), GeoPosition(10.0, 20.0)),
            Vertex(VertexId("v2"), GeoPosition(14.0, 20.0)),
            Vertex(VertexId("v3"), GeoPosition(14.0, 28.0)),
            Vertex(VertexId("v4"), GeoPosition(10.0, 28.0)),
        ),
    )

    private fun fill(
        key: String,
        fit: ImageFit = ImageFit.Contain,
        scale: Float = 1f,
        opacity: Float = 1f,
        background: ColorRgba? = null,
        repeat: Boolean = false,
        anchorX: Float? = null,
        anchorY: Float? = null,
        extendEdges: Boolean = false,
        edgeSoftness: Float = 0f,
    ) = ShapeStyle.ImageFill(ImageRef.Bytes(key, png()), fit, scale, opacity, background, repeat, anchorX, anchorY, extendEdges, edgeSoftness)

    private val PictureArea.north get() = minLatitude + latitudeSpan
    private val PictureArea.east get() = minLongitude + longitudeSpan

    // -- the renderable

    @Test
    fun aPictureThatFillsTheShapeIsLaidOverExactlyItsBoundingBoxAndIsNotPickable() {
        val stretched = fill("box", fit = ImageFit.Stretch)
        val surface = assertNotNull(surfaceOf(polygon(stretched), stretched)) as PicturePolygon

        assertEquals(10.0, surface.picture.area.minLatitude)
        assertEquals(14.0, surface.picture.area.north)
        assertEquals(20.0, surface.picture.area.minLongitude)
        assertEquals(28.0, surface.picture.area.east)
        assertFalse(surface.isPickEnabled, "the polygon on top is what gets picked")
    }

    @Test
    fun aPictureThatLeavesPartOfTheShapeEmptyIsLaidOverOnlyItsOwnRectangleOfTheBoundingBox() {
        val contained = fill("rect", fit = ImageFit.Contain, scale = 0.5f)
        val surface = assertNotNull(surfaceOf(polygon(contained), contained)) as PicturePolygon

        val sector = surface.picture.area
        assertTrue(sector.minLatitude >= 10.0 && sector.north <= 14.0, "inside the box")
        assertTrue(sector.minLongitude >= 20.0 && sector.east <= 28.0)
        assertTrue(sector.longitudeSpan < 8.0 - 0.5, "and smaller than it, as the picture is")
        assertEquals(24.0, (sector.minLongitude + sector.east) / 2, 0.01, "centred: the middle of 20..28")

        val withBackground = fill("rect", fit = ImageFit.Contain, scale = 0.5f, background = ColorRgba(0, 255, 0))
        val whole = assertNotNull(surfaceOf(polygon(withBackground), withBackground)) as PicturePolygon
        assertEquals(20.0, whole.picture.area.minLongitude, "with a background the whole box is needed")
        assertEquals(28.0, whole.picture.area.east)
    }

    @Test
    fun theSameInputsReuseTheSamePictureAndAChangeMakesANewOne() {
        val first = surfaceOf(polygon(fill("reuse")), fill("reuse")) as PicturePolygon
        val again = surfaceOf(polygon(fill("reuse")), fill("reuse")) as PicturePolygon
        val larger = surfaceOf(polygon(fill("reuse", scale = 0.5f)), fill("reuse", scale = 0.5f)) as PicturePolygon

        // WWK compares an in-memory image by reference: reusing the instance is what keeps its texture cache working.
        assertSame(first.picture.image, again.picture.image)
        assertNotSame(first.picture.image, larger.picture.image)
    }

    @Test
    fun theOpacityIsAppliedWhenDrawnSoFadingAFillMakesNoNewPicture() {
        val opaque = surfaceOf(polygon(fill("fade")), fill("fade")) as PicturePolygon
        val half = surfaceOf(polygon(fill("fade", opacity = 0.5f)), fill("fade", opacity = 0.5f)) as PicturePolygon
        val clear = surfaceOf(polygon(fill("fade", opacity = 0f)), fill("fade", opacity = 0f)) as PicturePolygon

        assertSame(opaque.picture.image, half.picture.image, "one picture for every opacity")
        assertSame(opaque.picture.image, clear.picture.image)
        assertEquals(listOf(1f, 0.5f, 0f), listOf(opaque.picture.opacity, half.picture.opacity, clear.picture.opacity))
    }

    @Test
    fun theBackgroundColourIsPartOfWhatMakesAPictureSoChangingItMakesANewOne() {
        val plain = surfaceOf(polygon(fill("bg")), fill("bg")) as PicturePolygon
        val green = fill("bg", background = ColorRgba(0, 255, 0))
        val withGreen = surfaceOf(polygon(green), green) as PicturePolygon
        val greenAgain = surfaceOf(polygon(green), green) as PicturePolygon

        assertNotSame(plain.picture.image, withGreen.picture.image)
        assertSame(withGreen.picture.image, greenAgain.picture.image)
    }

    private fun withRings(style: ShapeStyle, vararg extra: List<Vertex>) = polygon(style).copy(extraRings = extra.toList())

    private fun squareRing(prefix: String, lat: Double, lon: Double, size: Double) = listOf(
        Vertex(VertexId("${prefix}1"), GeoPosition(lat, lon)),
        Vertex(VertexId("${prefix}2"), GeoPosition(lat + size, lon)),
        Vertex(VertexId("${prefix}3"), GeoPosition(lat + size, lon + size)),
        Vertex(VertexId("${prefix}4"), GeoPosition(lat, lon + size)),
    )

    @Test
    fun aPictureForAPolygonOfSeveralRingsIsLaidOverTheBoxOfThemAll() {
        val stretched = fill("rings", fit = ImageFit.Stretch)
        val polygon = withRings(stretched, squareRing("p", 30.0, 40.0, 2.0)) // another part, far from the first
        val surface = assertNotNull(surfaceOf(polygon, stretched)) as PicturePolygon

        assertEquals(10.0, surface.picture.area.minLatitude)
        assertEquals(32.0, surface.picture.area.north)
        assertEquals(20.0, surface.picture.area.minLongitude)
        assertEquals(42.0, surface.picture.area.east)
    }

    @Test
    fun theRingsArePartOfWhatMakesAPictureSoAddingOrChangingOneMakesANewOne() {
        val stretched = fill("rings2", fit = ImageFit.Stretch)
        val one = surfaceOf(polygon(stretched), stretched) as PicturePolygon
        val withHole = withRings(stretched, squareRing("h", 11.0, 22.0, 1.0))
        val holed = surfaceOf(withHole, stretched) as PicturePolygon
        val holedAgain = surfaceOf(withRings(stretched, squareRing("h", 11.0, 22.0, 1.0)), stretched) as PicturePolygon
        val biggerHole = surfaceOf(withRings(stretched, squareRing("h", 11.0, 22.0, 2.0)), stretched) as PicturePolygon

        assertNotSame(one.picture.image, holed.picture.image)
        assertSame(holed.picture.image, holedAgain.picture.image)
        assertNotSame(holed.picture.image, biggerHole.picture.image)
    }

    @Test
    fun theSoftnessOfTheEdgeIsPartOfWhatMakesAPictureSoChangingItMakesANewOne() {
        val sharp = fill("soft", fit = ImageFit.Stretch)
        val soft = fill("soft", fit = ImageFit.Stretch, edgeSoftness = 0.5f)
        val sharpSurface = surfaceOf(polygon(sharp), sharp) as PicturePolygon
        val softSurface = surfaceOf(polygon(soft), soft) as PicturePolygon
        val softAgain = surfaceOf(polygon(soft), soft) as PicturePolygon

        assertNotSame(sharpSurface.picture.image, softSurface.picture.image)
        assertSame(softSurface.picture.image, softAgain.picture.image)
    }

    @Test
    fun extendingTheEdgesIsPartOfWhatMakesAPictureSoChangingItMakesANewOne() {
        val plain = fill("ext", scale = 0.5f)
        val extended = fill("ext", scale = 0.5f, extendEdges = true)
        val plainSurface = surfaceOf(polygon(plain), plain) as PicturePolygon
        val extendedSurface = surfaceOf(polygon(extended), extended) as PicturePolygon
        val extendedAgain = surfaceOf(polygon(extended), extended) as PicturePolygon

        assertNotSame(plainSurface.picture.image, extendedSurface.picture.image)
        assertSame(extendedSurface.picture.image, extendedAgain.picture.image)
    }

    @Test
    fun repeatAndTheAnchorArePartOfWhatMakesAPictureSoChangingThemMakesANewOne() {
        val plain = surfaceOf(polygon(fill("rep")), fill("rep")) as PicturePolygon
        val tiled = fill("rep", scale = 0.5f, repeat = true)
        val moved = fill("rep", scale = 0.5f, repeat = true, anchorX = 0.25f)
        val tiledSurface = surfaceOf(polygon(tiled), tiled) as PicturePolygon
        val movedSurface = surfaceOf(polygon(moved), moved) as PicturePolygon

        assertNotSame(plain.picture.image, tiledSurface.picture.image)
        assertNotSame(tiledSurface.picture.image, movedSurface.picture.image)
    }

    @Test
    fun aUrlAndBrokenBytesAndAShapeWiderThanHalfTheGlobeProduceNothing() {
        val url = ShapeStyle.ImageFill(ImageRef.Url("https://example.com/flag.png"))
        val broken = ShapeStyle.ImageFill(ImageRef.Bytes("broken-fill", byteArrayOf(1, 2, 3)))
        // Each edge the short way round, and together all the way round the globe.
        val wide = DrawnPolygon(
            id = EntityId("wide"),
            style = fill("wide"),
            vertices = listOf(
                Vertex(VertexId("a"), GeoPosition(0.0, 0.0)),
                Vertex(VertexId("b"), GeoPosition(0.0, 100.0)),
                Vertex(VertexId("c"), GeoPosition(10.0, -150.0)),
            ),
        )

        assertNull(surfaceOf(polygon(url), url))
        assertNull(surfaceOf(polygon(broken), broken))
        assertTrue(imageFillSurface(wide, fill("wide")).isEmpty())
    }

    @Test
    fun aShapeAcrossTheAntimeridianGetsOnePictureOnEachSideOfIt() {
        // From 170 east to 170 west: twenty degrees wide, across 180.
        val across = DrawnPolygon(
            id = EntityId("across"),
            style = fill("across", fit = ImageFit.Stretch),
            vertices = listOf(
                Vertex(VertexId("a"), GeoPosition(0.0, 170.0)),
                Vertex(VertexId("b"), GeoPosition(0.0, -170.0)),
                Vertex(VertexId("c"), GeoPosition(10.0, -170.0)),
                Vertex(VertexId("d"), GeoPosition(10.0, 170.0)),
            ),
        )
        val (east, west) = imageFillSurface(across, across.style as ShapeStyle.ImageFill).map { it as PicturePolygon }

        assertEquals(listOf(170.0, 180.0, 180.0, 170.0), (0 until 4).map { east.getBoundary(0)[it].longitude.inDegrees })
        assertEquals(listOf(-180.0, -170.0, -170.0, -180.0), (0 until 4).map { west.getBoundary(0)[it].longitude.inDegrees })
        // One picture: the west side's place is the east side's moved round a whole turn, so 180 and -180 meet in its middle.
        assertEquals(170.0, east.picture.area.minLongitude, 1e-9)
        assertEquals(20.0, east.picture.area.longitudeSpan, 1e-9)
        assertEquals(170.0 - 360.0, west.picture.area.minLongitude, 1e-9)
        assertSame(east.picture.image, west.picture.image)
    }

    // -- in the layer

    private fun layerWith(style: ShapeStyle, scope: kotlinx.coroutines.CoroutineScope): Triple<DrawLayer, DrawStateMachine, EntityRepository> {
        val repository = EntityRepository()
        repository.add(polygon(style))
        val stateMachine = DrawStateMachine(HistoryManager(), repository)
        return Triple(DrawLayer(repository, stateMachine, scope), stateMachine, repository)
    }

    @Test
    fun theLayerLaysThePictureOnThePolygonItselfWhichStaysPickable() = runTest {
        val (layer, _, _) = layerWith(fill("layer", opacity = 0.5f), backgroundScope)
        delay(50)

        val polygon = layer.toList().single() as PicturePolygon
        assertEquals(0.5f, polygon.picture.opacity)
        assertTrue(polygon.hasUserProperty(DrawLayer.ENTITY_ID_KEY))
        assertTrue(polygon.isPickEnabled)
    }

    @Test
    fun theLayerCutsAPictureForEachPartOfAShapeBeforehand() = runTest {
        val (layer, _, _) = layerWith(fill("inscribed", fit = ImageFit.Inscribed), backgroundScope)
        delay(50)

        val renderables = layer.toList()
        assertEquals(2, renderables.size, "the picture and the polygon")
        assertTrue(renderables[0] is PicturePolygon, "the picture is first, so it is drawn below")
        assertEquals(0f, (renderables[1] as Polygon).attributes.interiorColor.alpha, "the polygon's own fill is invisible")
    }

    @Test
    fun whenThePictureCannotBeProducedAGreyPlaceholderFillsTheShapeInstead() = runTest {
        val (layer, _, _) = layerWith(ShapeStyle.ImageFill(ImageRef.Url("https://example.com/flag.png")), backgroundScope)
        delay(50)

        val renderables = layer.toList()
        assertEquals(1, renderables.size, "just the polygon: no picture")
        val polygon = renderables.single() as Polygon
        assertTrue(polygon.attributes.interiorColor.alpha > 0f, "visible, so the shape isn't lost")
        assertTrue(kotlin.math.abs(polygon.attributes.interiorColor.red - 128 / 255f) < 1e-3, "a neutral grey")
    }

    @Test
    fun aShapeThatIsEditedKeepsItsPictureAndDoesNotMakeItAgain() = runTest {
        val (layer, stateMachine, _) = layerWith(fill("drag"), backgroundScope)
        val id = EntityId("A")
        stateMachine.onEvent(DrawEvent.Click(GeoPosition(12.0, 24.0), id))
        stateMachine.onEvent(DrawEvent.Click(GeoPosition(12.0, 24.0), id))
        assertEquals(DrawMode.Edit(id), stateMachine.state.value.mode)
        delay(50)
        val before = layer.filterIsInstance<PicturePolygon>().single()
        assertTrue(before.isDynamic, "drawn apart from the cached map while it is edited")

        stateMachine.onEvent(DrawEvent.DragStart(GeoPosition(10.0, 20.0), VertexId("v1"), id))
        stateMachine.onEvent(DrawEvent.DragMove(GeoPosition(9.0, 19.0)))
        delay(50)
        val during = layer.filterIsInstance<PicturePolygon>().single()
        assertNotSame(before, during)
        assertSame(before.picture.image, during.picture.image)
    }

    // -- the picture laid on the polygon

    @Test
    fun thePictureLiesWhereTheOneCutBeforehandDoes() {
        for (style in listOf(fill("p1", fit = ImageFit.Stretch), fill("p2", scale = 0.5f), fill("p3", fit = ImageFit.Contain, scale = 0.5f), fill("p4", scale = 0.5f, anchorX = 0.3f, anchorY = 0.4f))) {
            val cut = (surfaceOf(polygon(style), style) as PicturePolygon).picture.area
            val laid = assertNotNull(
                com.tcsappdev.worldwinddraw.core.raster.ImageFillRasterizer
                    .pictureArea(60, 40, listOf(polygon(style).vertices.map { it.position }), style.fit, style.scale, style.anchorX, style.anchorY),
            )
            assertEquals(cut.minLatitude, laid.minLatitude, 0.05)
            assertEquals(cut.minLongitude, laid.minLongitude, 0.05)
            assertEquals(cut.latitudeSpan, laid.latitudeSpan, 0.1)
            assertEquals(cut.longitudeSpan, laid.longitudeSpan, 0.1)
        }
    }
}
