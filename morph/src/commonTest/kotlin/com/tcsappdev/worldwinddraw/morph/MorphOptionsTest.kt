package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.booleanops.PolygonOverlay
import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.style.ImageFit
import com.tcsappdev.worldwinddraw.core.style.ImageRef
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MorphOptionsTest {
    private val blue = solid(40, 90, 220, 102)
    private val red = solid(220, 40, 40, 102)

    private fun box(id: String, south: Double, west: Double, north: Double, east: Double, style: ShapeStyle = blue, name: String? = null) = DrawnPolygon(
        EntityId(id), style,
        listOf(vertex("$id-1", south, west), vertex("$id-2", south, east), vertex("$id-3", north, east), vertex("$id-4", north, west)),
        properties = name?.let { mapOf(NAME to it) } ?: emptyMap(),
    )

    private fun morph(from: List<DrawableEntity>, to: List<DrawableEntity>, options: MorphOptions) = Morph.plan(Snapshot(from), Snapshot(to), options)

    private val names = MorphOptions(nameOf = { it.properties[NAME].orEmpty() })
    private val places = MorphOptions(byPlace = true, hostDrawing = Names)
    private val all = MorphOptions(nameOf = { it.properties[NAME].orEmpty() }, byPlace = true, grow = true, difference = { a, b -> PolygonOverlay.difference(a, b) }, hostDrawing = Names)

    @Test
    fun theDefaultGoesByIdOnly() {
        val middle = Morph.between(Snapshot(listOf(box("old", 0.0, 0.0, 1.0, 1.0, name = "X"))), Snapshot(listOf(box("new", 0.0, 0.0, 1.0, 1.0, name = "X"))), 0.5f)
        assertEquals(listOf("old", "new"), middle.map { it.id.id }, "one fades out, the other in")
    }

    @Test
    fun aShapeAddedAgainUnderTheSameNameIsOneShapeUnderItsNewId() {
        val middle = morph(listOf(box("old", 0.0, 0.0, 1.0, 1.0, name = "Türkiye")), listOf(box("new", 0.0, 0.0, 1.0, 1.0, red, name = "Türkiye")), names)(0.5f)
        assertEquals(listOf("new"), middle.map { it.id.id })
        assertEquals(lerpColor(blue.color, red.color, 0.5f), ((middle.single() as DrawnPolygon).style as ShapeStyle.SolidColor).color)
    }

    @Test
    fun namesOnlyMatchShapesOfTheSameKind() {
        val middle = morph(listOf(box("old", 0.0, 0.0, 1.0, 1.0, name = "X")), listOf(marker("new", 0.5, 0.5).copy(properties = mapOf(NAME to "X"))), names)(0.5f)
        assertEquals(setOf("old", "new"), middle.map { it.id.id }.toSet())
    }

    @Test
    fun aSplitShowsThePiecesInTheirPlacesWhileTheParcelsOutlineLeaves() {
        val parcel = box("parcel", 0.0, 0.0, 1.0, 3.0, name = "Parcel").copy(outlineStyle = solid(0, 0, 0))
        val pieces = (0 until 3).map { box("share$it", 0.0, it.toDouble(), 1.0, it + 1.0, red, name = "Share") }
        val frames = morph(listOf(parcel), pieces, places)
        val middle = frames(0.5f)
        assertTrue(pieces.all { piece -> middle.any { it.id == piece.id && (it as DrawnPolygon).vertices == piece.vertices } }, "the pieces are where they end")
        val border = middle.filterIsInstance<DrawnPolygon>().single { it.id.id.startsWith("parcel") }
        assertEquals(255, (border.outlineStyle as ShapeStyle.SolidColor).color.alpha, "half way the outline is still whole")
        assertEquals(0, (border.style as ShapeStyle.SolidColor).color.alpha, "the parcel is only its outline")
        fun shownNames(t: Float) = frames(t).filter { (it.properties[SHOWN]?.toFloat() ?: 1f) > 0f }.mapNotNull { it.properties[NAME] }.toSet()
        assertEquals(setOf("Parcel"), shownNames(0.25f))
        assertEquals(setOf("Share"), shownNames(0.75f), "never both names at once")
    }

    @Test
    fun oneShapeInsideAnotherIsThatShapeChanged() {
        val middle = morph(listOf(box("old", 0.0, 0.0, 2.0, 2.0)), listOf(box("new", 0.0, 0.0, 1.0, 1.0)), places)(0.5f)
        assertEquals(listOf("new"), middle.map { it.id.id })
    }

    @Test
    fun shapesInsideOneOfTheSecondMergeIntoIt() {
        val parts = listOf(box("p1", 0.0, 0.0, 1.0, 1.0), box("p2", 0.0, 1.0, 1.0, 2.0))
        val whole = box("whole", 0.0, 0.0, 1.0, 2.0, red, name = "Whole").copy(outlineStyle = solid(0, 0, 0))
        val middle = morph(parts, listOf(whole), places)(0.5f).filterIsInstance<DrawnPolygon>()
        // The parts stay in place with the new colour coming in; the whole is only its outline coming in.
        assertTrue(middle.any { it.id.id == "p1" && it.vertices == parts[0].vertices })
        assertEquals(lerpColor(blue.color, red.color, 0.5f), (middle.first { it.id.id == "p1" }.style as ShapeStyle.SolidColor).color)
        val border = middle.single { it.id.id.startsWith("whole") }
        assertEquals(0, (border.style as ShapeStyle.SolidColor).color.alpha)
    }

    @Test
    fun aNewShapeGrowsFromItsCentreAndAGoneOneShrinksIntoIt() {
        val square = box("a", 0.0, 0.0, 1.0, 1.0)
        val grown = morph(emptyList(), listOf(square), all)(0.5f).single() as DrawnPolygon
        assertEquals(0.5, grown.vertices.maxOf { it.position.longitude } - grown.vertices.minOf { it.position.longitude }, 1e-9)
        assertEquals(blue, grown.style, "it is whole, only smaller")
        val shrunk = morph(listOf(square), emptyList(), all)(0.75f).single() as DrawnPolygon
        assertEquals(0.25, shrunk.vertices.maxOf { it.position.longitude } - shrunk.vertices.minOf { it.position.longitude }, 1e-9)
    }

    @Test
    fun aMarkerGrowsInSizeWithWhatTheHostDrawsOnIt() {
        val unit = marker("m", 0.0, 0.0).copy(size = 20f, properties = mapOf(NAME to "Unit"))
        val middle = morph(emptyList(), listOf(unit), all)(0.5f).single() as DrawnMarker
        assertEquals(10f, middle.size, 1e-4f)
        assertEquals(0.5f, middle.properties[SHOWN]!!.toFloat(), 1e-4f)
    }

    @Test
    fun whatTheHostDrawsIsSwappedNeverShownTwice() {
        fun unit(symbol: String) = marker("m", 0.0, 0.0).copy(properties = mapOf(NAME to symbol))
        val frames = morph(listOf(unit("friend")), listOf(unit("enemy")), places)
        fun shown(t: Float, symbol: String) = frames(t).first { it.properties[NAME] == symbol }.properties[SHOWN]?.toFloat() ?: 1f
        assertTrue(shown(0.1f, "friend") == 1f && shown(0.1f, "enemy") < 0.3f)
        assertTrue(shown(0.9f, "enemy") == 1f && shown(0.9f, "friend") < 0.3f)
        // A polygon whose name changes: one copy only, the old name leaving and then the new one coming.
        val renamed = morph(listOf(box("a", 0.0, 0.0, 1.0, 1.0, name = "Old")), listOf(box("a", 0.0, 0.0, 1.0, 1.0, name = "New")), places)
        assertEquals("Old" to 0.5f, renamed(0.25f).single().let { it.properties[NAME] to it.properties[SHOWN]!!.toFloat() })
        assertEquals("New" to 0.5f, renamed(0.75f).single().let { it.properties[NAME] to it.properties[SHOWN]!!.toFloat() })
    }

    @Test
    fun aLaidOverCopyDoesNotCarryTheName() {
        val picture = ShapeStyle.ImageFill(ImageRef.Url("x"))
        val middle = morph(listOf(box("a", 0.0, 0.0, 1.0, 1.0, name = "A")), listOf(box("a", 0.0, 0.0, 1.0, 1.0, picture, name = "A")), places)(0.5f)
        assertEquals(listOf(0f, 1f), middle.map { it.properties[SHOWN]?.toFloat() ?: 1f })
    }

    @Test
    fun aPictureInsideAMovingOutlineIsLaidOverFromBothEndsAndTheOutlineMovesEmpty() {
        val picture = ShapeStyle.ImageFill(ImageRef.Url("x"), fit = ImageFit.Inscribed)
        val from = box("a", 0.0, 0.0, 1.0, 1.0, picture)
        val to = box("a", 0.0, 0.0, 2.0, 2.0, picture)
        val middle = morph(listOf(from), listOf(to), MorphOptions())(0.5f).filterIsInstance<DrawnPolygon>()
        assertEquals(3, middle.size)
        assertTrue(middle[0].vertices == from.vertices && middle[1].vertices == to.vertices, "each picture stays on its own outline (made once)")
        assertEquals(0, (middle[2].style as ShapeStyle.SolidColor).color.alpha)
        assertEquals(1.5, middle[2].vertices.maxOf { it.position.latitude }, 1e-9)
    }

    @Test
    fun cornersInTheSamePlaceStayStillThoughTheirIdsDiffer() {
        // The same square drawn again (new ids) with a point added to its lower edge and pulled down: the top does not move.
        val square = box("a", 0.0, 0.0, 1.0, 1.0)
        val edited = polygon("a", vertex("n1", 0.0, 0.0), vertex("n2", -0.5, 0.5), vertex("n3", 0.0, 1.0), vertex("n4", 1.0, 1.0), vertex("n5", 1.0, 0.0))
        val points = (morph(listOf(square), listOf(edited), MorphOptions())(0.5f).single() as DrawnPolygon).vertices.map { it.position }
        assertTrue(GeoPosition(1.0, 1.0) in points && GeoPosition(1.0, 0.0) in points, "$points")
        assertEquals(2, points.count { it.latitude == 1.0 }, "no point is added to the edge that stays")
        assertTrue(points.any { abs(it.latitude + 0.25) < 1e-9 && abs(it.longitude - 0.5) < 1e-9 }, "the new corner is half way down: $points")
    }

    @Test
    fun aCutFollowsTheNeighbourThatMovesIntoIt() {
        // B is dragged into A (its corner to 0.6, 1.2) and A is cut by it: half way, A ends where B is then, no overlap, no gap.
        val aBefore = box("A", 0.0, 0.0, 1.0, 2.0)
        val bBefore = box("B", 0.0, 2.0, 1.0, 3.0, red)
        val bAfter = polygon("B", vertex("B-1", 0.0, 2.0), vertex("B-2", 0.0, 3.0), vertex("B-3", 1.0, 3.0), vertex("B-4", 0.6, 1.2), style = red)
        val rings = PolygonOverlay.difference(aBefore, bAfter)
        val aAfter = aBefore.copy(vertices = rings.first(), extraRings = rings.drop(1))
        val frames = morph(listOf(aBefore, bBefore), listOf(aAfter, bAfter), all)
        fun area(p: DrawnPolygon) = ringsArea(p.rings.map { ring -> ring.map { it.position } })
        fun at(t: Float) = frames(t).map { it as DrawnPolygon }.let { s -> s.single { it.id.id == "A" } to s.single { it.id.id == "B" } }
        assertTrue(area(at(0.05f).first) > area(aBefore) * 0.97, "the cut comes with B, not at once")
        val (a, b) = at(0.5f)
        val overlap = PolygonOverlay.intersection(a, b).sumOf { ring -> abs(planeArea(ring.map { it.position })) }
        assertTrue(overlap < 1e-6, "A and B overlap by $overlap")
        assertTrue(area(a) < area(aBefore) - 1e-3 && area(a) > area(aAfter), "A half way: ${area(a)}")
    }

    @Test
    fun withAllOptionsNoIdIsUsedTwiceAndTheEndsAreExact() {
        val from = listOf(box("parcel", 0.0, 0.0, 1.0, 2.0, name = "P"), box("gone", 5.0, 5.0, 6.0, 6.0), marker("m", 3.0, 3.0))
        val to = listOf(box("s1", 0.0, 0.0, 1.0, 1.0, red), box("s2", 0.0, 1.0, 1.0, 2.0, red), box("new", 8.0, 8.0, 9.0, 9.0), line("m", 3.0, 3.0, 4.0, 4.0))
        val frames = morph(from, to, all)
        for (t in listOf(0.1f, 0.5f, 0.9f)) frames(t).map { it.id }.let { ids -> assertEquals(ids.size, ids.toSet().size, "$ids") }
        assertEquals(from, frames(0f))
        assertEquals(to, frames(1f))
    }

    // The host here draws a shape's name; how much of it shows is written beside it.
    private object Names : HostDrawing {
        override fun of(shape: DrawableEntity): Any? = shape.properties[NAME]
        override fun shown(shape: DrawableEntity, share: Float): DrawableEntity =
            if (share >= 1f) shape else shape.withProperties(shape.properties + (SHOWN to share.toString()))
    }

    private companion object {
        const val NAME = "name"
        const val SHOWN = "shown"
    }
}

private fun DrawableEntity.withProperties(properties: Map<String, String>): DrawableEntity = when (this) {
    is DrawnPolygon -> copy(properties = properties)
    is DrawnPolyline -> copy(properties = properties)
    is DrawnMarker -> copy(properties = properties)
}
