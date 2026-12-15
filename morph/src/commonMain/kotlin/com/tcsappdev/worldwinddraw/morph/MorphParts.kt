package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnMarker
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolyline
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.MarkerLabel
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import com.tcsappdev.worldwinddraw.core.style.ImageFit
import com.tcsappdev.worldwinddraw.core.style.ShapeStyle
import kotlin.math.abs

// The parts a transition is made of (see Morph): each gives its shapes at a moment `t` strictly between 0 and 1.

/** A shape of a frame, with how much of what the host draws on it to show (see [HostDrawing]). */
internal class Piece(val shape: DrawableEntity, val shown: Float = 1f) {
    fun faded(factor: Float): Piece = Piece(shape.faded(factor), shown * factor.coerceIn(0f, 1f))
}

internal interface Part {
    fun at(t: Float): List<Piece>
}

internal class PartContext(options: MorphOptions, val newId: (EntityId) -> EntityId) {
    val host: HostDrawing? = options.hostDrawing
    val grow: Boolean = options.grow

    fun drawingChanges(a: DrawableEntity, b: DrawableEntity): Boolean = host != null && host.of(a) != host.of(b)
}

/** What the host draws on a shape whose drawing changes: the old one goes in the first half, the new one comes in the second. */
private fun swapShare(t: Float) = abs(1f - 2f * t)

/** What the host draws on a shape that arrives or leaves while another takes its place: never both at once. */
private fun nameShare(t: Float, arriving: Boolean) = (if (arriving) 2f * t - 1f else 1f - 2f * t).coerceIn(0f, 1f)

/** A polygon that is at both ends. */
internal class PolygonMorph(val a: DrawnPolygon, val b: DrawnPolygon, private val ctx: PartContext) : Part {
    val sameGeometry: Boolean = a.rings.map { ring -> ring.map { it.position } } == b.rings.map { ring -> ring.map { it.position } }
    private val rings = if (sameGeometry) null else ringsBetween(a, b)

    // A picture made to fit inside the outline is made again for every outline: the two ends' pictures are laid over each other instead.
    private val pictureIds = if (!sameGeometry && (inscribed(a.style) || inscribed(b.style))) ctx.newId(b.id) to ctx.newId(b.id) else null
    private val overId = if (pictureIds == null && blendStyle(a.style, b.style, 0.5f) == null) ctx.newId(b.id) else null
    private val drawingChanges = ctx.drawingChanges(a, b)

    private var cutters: List<PolygonMorph> = emptyList()
    private var difference: ((DrawnPolygon, DrawnPolygon) -> List<List<Vertex>>)? = null

    // A cut polygon asks its neighbour for its rings: they are worked out once a frame.
    private var memoT = Float.NaN
    private var memo: List<List<Vertex>> = b.rings

    fun ringsAt(t: Float): List<List<Vertex>> {
        val rings = rings ?: return b.rings
        if (t != memoT) {
            memo = rings(t)
            memoT = t
        }
        return memo
    }

    fun cutBy(neighbours: List<PolygonMorph>, difference: (DrawnPolygon, DrawnPolygon) -> List<List<Vertex>>) {
        cutters = neighbours
        this.difference = difference
    }

    override fun at(t: Float): List<Piece> {
        val geometry = if (cutters.isEmpty()) ringsAt(t) else cutAt(t) ?: return emptyList()
        val shape = b.copy(
            vertices = geometry.first(),
            extraRings = geometry.drop(1),
            outlineStyle = lerpOptionalStyle(a.outlineStyle, b.outlineStyle, t),
            outlineWidth = lerp(a.outlineWidth, b.outlineWidth, t),
            description = step(a.description, b.description, t),
            zIndex = step(a.zIndex, b.zIndex, t),
            properties = step(a.properties, b.properties, t),
        )
        val shown = if (drawingChanges) swapShare(t) else 1f
        if (pictureIds != null) {
            return listOf(
                Piece(a.copy(id = pictureIds.first, style = a.style.faded(keptShare(coverOf(a.style), coverOf(b.style), t)), outlineStyle = null), 0f),
                Piece(b.copy(id = pictureIds.second, style = b.style.faded(t), outlineStyle = null), 0f),
                Piece(shape.copy(style = CLEAR, outlineStyle = shape.outlineStyle ?: ShapeStyle.SolidColor(edgeColour(a, b, t))), shown),
            )
        }
        if (overId == null) return listOf(Piece(shape.copy(style = lerpStyle(a.style, b.style, t)), shown))
        // The outline goes with the copy on top, so it is drawn once and whole.
        return listOf(
            Piece(shape.copy(style = a.style.faded(keptShare(coverOf(a.style), coverOf(b.style), t)), outlineStyle = null), 0f),
            Piece(shape.copy(id = overId, style = b.style.faded(t)), shown),
        )
    }

    // The start without the neighbours as they are now; null if nothing is left. If the neighbours can't be taken out (one crosses
    // itself half way), the polygon goes its own way.
    private fun cutAt(t: Float): List<List<Vertex>>? {
        val neighbours = cutters.map { it.b.copy(vertices = it.ringsAt(t).first(), extraRings = it.ringsAt(t).drop(1)) }
        val rings = runCatching { subtract(a, neighbours, difference!!) }.getOrNull() ?: return ringsAt(t)
        return rings.ifEmpty { null }
    }
}

/** [base] with [cutters] taken out one after the other: its rings (none if nothing is left). */
internal fun subtract(base: DrawnPolygon, cutters: List<DrawnPolygon>, difference: (DrawnPolygon, DrawnPolygon) -> List<List<Vertex>>): List<List<Vertex>> {
    var rings = base.rings
    for (cutter in cutters) {
        if (rings.isEmpty()) break
        rings = difference(base.copy(vertices = rings.first(), extraRings = rings.drop(1)), cutter)
    }
    return rings
}

/** A line or a marker that is at both ends (see [PolygonMorph] for a polygon). */
internal fun otherMorph(a: DrawableEntity, b: DrawableEntity, ctx: PartContext): Part = when {
    a is DrawnPolyline && b is DrawnPolyline -> LineMorph(a, b, ctx)
    a is DrawnMarker && b is DrawnMarker -> MarkerMorph(a, b, ctx)
    else -> KindChange(a, b, ctx)
}

private class LineMorph(private val a: DrawnPolyline, private val b: DrawnPolyline, ctx: PartContext) : Part {
    private val line = lineBetween(a.vertices, b.vertices)
    private val overId = if (blendStyle(a.style, b.style, 0.5f) == null) ctx.newId(b.id) else null
    private val drawingChanges = ctx.drawingChanges(a, b)

    override fun at(t: Float): List<Piece> {
        val shape = b.copy(
            vertices = line(t),
            lineWidth = lerp(a.lineWidth, b.lineWidth, t),
            description = step(a.description, b.description, t),
            zIndex = step(a.zIndex, b.zIndex, t),
            properties = step(a.properties, b.properties, t),
        )
        val shown = if (drawingChanges) swapShare(t) else 1f
        if (overId == null) return listOf(Piece(shape.copy(style = lerpStyle(a.style, b.style, t)), shown))
        return listOf(
            Piece(shape.copy(style = a.style.faded(keptShare(coverOf(a.style), coverOf(b.style), t))), 0f),
            Piece(shape.copy(id = overId, style = b.style.faded(t)), shown),
        )
    }
}

private class MarkerMorph(private val a: DrawnMarker, private val b: DrawnMarker, ctx: PartContext) : Part {
    // An icon, a label or a drawing of the host's that cannot be blended: the new one comes in on top while the old one leaves; half
    // way both are whole.
    private val overId = if (blendStyle(a.style, b.style, 0.5f) != null && sameLabel(a.label, b.label) && !ctx.drawingChanges(a, b)) null else ctx.newId(b.id)

    override fun at(t: Float): List<Piece> {
        val marker = b.copy(
            position = lerpPosition(a.position, b.position, t),
            size = lerp(a.size, b.size, t),
            rotation = lerpAngle(a.rotation, b.rotation, t),
            description = step(a.description, b.description, t),
            zIndex = step(a.zIndex, b.zIndex, t),
            properties = step(a.properties, b.properties, t),
        )
        if (overId == null) return listOf(Piece(marker.copy(style = lerpStyle(a.style, b.style, t), label = lerpLabel(a.label, b.label, t))))
        return listOf(
            Piece(marker.copy(style = a.style, label = a.label, properties = a.properties)).faded(leaving(t)),
            Piece(marker.copy(id = overId, style = b.style, label = b.label, properties = b.properties)).faded(arriving(t)),
        )
    }

    private fun sameLabel(a: MarkerLabel?, b: MarkerLabel?) =
        a == b || (a != null && b != null && a.text == b.text && a.size == b.size && a.position == b.position)
}

/** A shape that became another kind of shape (a polygon a line): the new one is whole by the half way point, the old one leaves after it. */
internal class KindChange(private val a: DrawableEntity, b: DrawableEntity, ctx: PartContext) : Part {
    private val copy = b.withId(ctx.newId(b.id))

    override fun at(t: Float): List<Piece> = listOf(Piece(a).faded(leaving(t)), Piece(copy).faded(arriving(t)))
}

/** A shape at one end only: it fades in or out or, with [PartContext.grow], grows out of its centre or shrinks into it. */
internal class Lone(private val shape: DrawableEntity, private val appear: Boolean, private val ctx: PartContext) : Part {
    private val centre = if (ctx.grow) centreOf(shape) else null

    override fun at(t: Float): List<Piece> {
        val s = if (appear) t else 1f - t
        if (centre == null) return listOf(Piece(shape).faded(s))
        if (s <= 0.001f) return emptyList()
        val grown = when (shape) {
            is DrawnPolygon -> shape.copy(
                vertices = shape.vertices.map { it.copy(position = scaled(it.position, centre, s)) },
                extraRings = shape.extraRings.map { ring -> ring.map { it.copy(position = scaled(it.position, centre, s)) } },
            )
            is DrawnPolyline -> shape.copy(vertices = shape.vertices.map { it.copy(position = scaled(it.position, centre, s)) })
            is DrawnMarker -> shape.copy(size = (shape.size * s).coerceAtLeast(0.5f))
        }
        // A marker is what is drawn on it, and grows with it; a name over a shape waits until there is a shape to be on.
        return listOf(Piece(grown, if (shape is DrawnMarker) s else nameShare(s, arriving = true)))
    }
}

/**
 * A polygon of a split or a merge: it stays where [geometry] is while its look goes from [source]'s to [target]'s. Its outline and
 * what the host draws on it come in ([arriving], a piece of a split) or leave (a polygon going into another). [fadeOut]: a polygon
 * going into one that morphs from a partner of its own fades out under it.
 */
internal class Recolor(
    private val source: DrawnPolygon,
    private val target: DrawnPolygon,
    private val geometry: DrawnPolygon,
    private val arriving: Boolean,
    ctx: PartContext,
    private val fadeOut: Boolean = false,
) : Part {
    private val overId = if (blendStyle(source.style, target.style, 0.5f) == null) ctx.newId(geometry.id) else null

    override fun at(t: Float): List<Piece> {
        val outline = if (arriving) arriving(t) else leaving(t)
        val shown = nameShare(t, arriving)
        val shape = geometry.copy(outlineStyle = geometry.outlineStyle?.faded(outline))
        val pieces = if (overId == null) {
            listOf(Piece(shape.copy(style = lerpStyle(source.style, target.style, t)), shown))
        } else {
            listOf(
                Piece(shape.copy(style = source.style.faded(keptShare(coverOf(source.style), coverOf(target.style), t)), outlineStyle = null), 0f),
                Piece(shape.copy(id = overId, style = target.style.faded(t)), shown),
            )
        }
        return if (fadeOut) pieces.map { it.faded(1f - t) } else pieces
    }
}

/** Only the outline (and what the host draws) of a polygon that was split, or that polygons went into: it gives way to theirs, or theirs to it. */
internal class Border(private val shape: DrawnPolygon, private val arriving: Boolean, ctx: PartContext) : Part {
    private val id = if (shape.outlineStyle == null && ctx.host?.of(shape) == null) null else ctx.newId(shape.id)

    override fun at(t: Float): List<Piece> {
        id ?: return emptyList()
        val outline = if (arriving) arriving(t) else leaving(t)
        return listOf(Piece(shape.copy(id = id, style = CLEAR, outlineStyle = shape.outlineStyle?.faded(outline)), nameShare(t, arriving)))
    }
}

internal fun DrawableEntity.withId(id: EntityId): DrawableEntity = when (this) {
    is DrawnPolygon -> copy(id = id)
    is DrawnPolyline -> copy(id = id)
    is DrawnMarker -> copy(id = id)
}

private fun inscribed(style: ShapeStyle) = style is ShapeStyle.ImageFill && style.fit == ImageFit.Inscribed

// The colour of the outline drawn while two pictures are laid over each other: the outline's, or the look's colour if it has none.
private fun edgeColour(a: DrawnPolygon, b: DrawnPolygon, t: Float): ColorRgba {
    fun of(p: DrawnPolygon) = ((p.outlineStyle ?: p.style) as? ShapeStyle.SolidColor)?.color?.copy(alpha = 255) ?: ColorRgba(255, 255, 255)
    return lerpColor(of(a), of(b), t)
}

private val CLEAR = ShapeStyle.SolidColor(ColorRgba(0, 0, 0, 0))
