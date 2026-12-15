package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.geometry.Vertex

/**
 * The drawing at a moment between two [Snapshot]s: what a transition shows while it plays.
 *
 * **A shape that is in both** (the same id, or by [MorphOptions] the same name or place) *morphs*: its outline moves to the new one,
 * and so do the size of a marker, the width of a line and the opacity or colour of a look (colours are blended in OKLab, so the middle
 * of two colours looks like it). What has no middle (a text, a list of properties) is the first one's up to the half way point and the
 * second one's after it. The shape goes under the id it has in the second snapshot.
 *
 * How an outline moves depends on what the two have in common. With the same corners every corner moves in a straight line. A
 * polygon whose corners changed but share at least three (a merge adds the other shape's corners, a cut takes some away, a point was
 * added) *grows or shrinks*: the corners it has in both stay or move straight and the others slide along the outline (see
 * [alignOutlines]). Outlines that share no corner keep still the corners they have in the very same place, and with none are brought
 * to the same number of points and matched so that the points travel the shortest way in all (see [RingMatch]); islands and holes are
 * paired by place and size, and one that is only at one end grows from its centre or shrinks into it.
 *
 * **A look that changes kind** (a colour to a picture, one picture to another, a hatch to another colour) is laid over: the new look
 * comes in on top while the old one stays beneath, fading only as much as keeps the two together as opaque as a straight blend would
 * be. The map never shows through a shape that is there at both ends. The second look is a copy under another id (the id with `#to`
 * added). A hatch's colour is not blended, as each colour in between would be a new texture on every frame; nor is a picture's
 * placement while it fits [inside][com.tcsappdev.worldwinddraw.core.style.ImageFit.Inscribed] an outline that moves (that picture
 * is made again for every outline): the picture of each end is laid over the other, and the moving outline is drawn without a fill.
 *
 * **A shape that becomes another kind of shape** (a polygon a line) is laid over too: the new one is whole by the half way point and
 * the old one leaves after it. A shape that is only at one end fades in or out, or grows and shrinks (see [MorphOptions.grow]).
 *
 * Shapes that leave are drawn first (beneath), in the order of the first snapshot; then the shapes of the second in its order, which is
 * the order the transition ends on; the pieces of a split come last. `t` is how far along it is: at 0 the result is exactly the first
 * snapshot's shapes and at 1 exactly the second's, so a transition begins and ends on the real drawing.
 */
public object Morph {
    /** The shapes at [t] of the way from [from] (0) to [to] (1): exactly [from]'s shapes at 0 and [to]'s at 1 (outside 0..1 the nearest end). */
    public fun between(from: Snapshot, to: Snapshot, t: Float, options: MorphOptions = MorphOptions()): List<DrawableEntity> =
        plan(from, to, options)(t)

    /**
     * The same as [between] for every `t`, with the work that does not depend on `t` (which shape becomes which, which outline point
     * goes where) done once, here: what a transition calls on every frame.
     */
    public fun plan(from: Snapshot, to: Snapshot, options: MorphOptions = MorphOptions()): (t: Float) -> List<DrawableEntity> {
        val parts = Matching(from.entities, to.entities, options).parts()
        val host = options.hostDrawing
        return { t ->
            require(!t.isNaN()) { "t is not a number" }
            when {
                t <= 0f -> from.entities
                t >= 1f -> to.entities
                else -> parts.flatMap { part -> part.at(t).map { if (host == null) it.shape else host.shown(it.shape, it.shown) } }
            }
        }
    }
}

/** Which shape of [from] becomes which of [to], and the parts of the transition that follow from it. */
private class Matching(private val from: List<DrawableEntity>, private val to: List<DrawableEntity>, private val options: MorphOptions) {
    private val usedIds = (from.map { it.id } + to.map { it.id }).toMutableSet()
    private val leftFrom = LinkedHashSet(from)
    private val leftTo = LinkedHashSet(to)
    private val partnerOf = HashMap<EntityId, DrawableEntity>() // an id of [to] → the shape of [from] that becomes it

    private fun newId(id: EntityId): EntityId {
        var candidate = EntityId(id.id + "#to")
        while (candidate in usedIds) candidate = EntityId(candidate.id + "#to")
        usedIds += candidate
        return candidate
    }

    private fun pair(a: DrawableEntity, b: DrawableEntity) {
        partnerOf[b.id] = a
        leftFrom -= a
        leftTo -= b
    }

    fun parts(): List<Part> {
        val fromById = from.associateBy { it.id }
        // The same id: the same shape, even if it became another kind.
        for (b in to) fromById[b.id]?.let { pair(it, b) }
        options.nameOf?.let { nameOf ->
            for (b in leftTo.toList()) {
                val name = nameOf(b).trim()
                if (name.isEmpty()) continue
                leftFrom.firstOrNull { it::class == b::class && nameOf(it).trim() == name }?.let { pair(it, b) }
            }
        }
        val splits = if (options.byPlace) splits() else emptyList()
        val merges = if (options.byPlace) merges() else emptyList()

        val ctx = PartContext(options, ::newId)
        val parts = ArrayList<Part>()
        for (a in from) if (a in leftFrom) parts += Lone(a, appear = false, ctx)
        parts += merges
        val polygons = ArrayList<PolygonMorph>()
        for (b in to) {
            val a = partnerOf[b.id]
            when {
                a == null -> if (b in leftTo) parts += Lone(b, appear = true, ctx)
                a is DrawnPolygon && b is DrawnPolygon -> parts += PolygonMorph(a, b, ctx).also { polygons += it }
                a::class == b::class -> parts += otherMorph(a, b, ctx)
                else -> parts += KindChange(a, b, ctx)
            }
        }
        parts += splits
        options.difference?.let { findCuts(polygons, it) }
        return parts
    }

    // A polygon of [to] whose box lies mostly in one of [from] came from it: one is that shape changed, several are a split.
    private fun splits(): List<Part> {
        val ctx = PartContext(options, ::newId)
        val pieces = LinkedHashMap<DrawnPolygon, MutableList<DrawnPolygon>>()
        for (b in leftTo.filterIsInstance<DrawnPolygon>()) {
            val source = leftFrom.filterIsInstance<DrawnPolygon>().maxByOrNull { containment(b, it) } ?: continue
            if (containment(b, source) >= MorphOptions.CONTAINED) pieces.getOrPut(source) { mutableListOf() } += b
        }
        val parts = ArrayList<Part>()
        for ((source, found) in pieces) {
            if (found.size == 1) {
                pair(source, found.single())
                continue
            }
            // The pieces are in their places already: each takes the parcel's look to its own, while the parcel's outline leaves.
            leftFrom -= source
            for (piece in found) {
                leftTo -= piece
                parts += Recolor(source, piece, geometry = piece, arriving = true, ctx)
            }
            parts += Border(source, arriving = false, ctx)
        }
        return parts
    }

    // A polygon of [from] whose box lies mostly in one of [to] goes into it: it keeps its place and takes the other's look. A
    // target with no partner of its own stays hidden under them and its outline comes in; one that morphs from a partner covers them.
    private fun merges(): List<Part> {
        val ctx = PartContext(options, ::newId)
        val targets = to.filterIsInstance<DrawnPolygon>()
        val unmatched = leftTo.toSet()
        val parts = ArrayList<Part>()
        val mergedInto = LinkedHashSet<DrawnPolygon>()
        for (a in leftFrom.filterIsInstance<DrawnPolygon>()) {
            val target = targets.maxByOrNull { containment(a, it) } ?: continue
            if (containment(a, target) < MorphOptions.CONTAINED) continue
            leftFrom -= a
            parts += Recolor(a, target, geometry = a, arriving = false, ctx, fadeOut = target !in unmatched)
            if (target in leftTo) {
                leftTo -= target
                mergedInto += target
            }
        }
        mergedInto.forEach { parts += Border(it, arriving = true, ctx) }
        return parts
    }

    /**
     * A polygon cut by a neighbour that moved into it follows the neighbour as it moves. That is when, at the start, the neighbours
     * don't overlap it (it minus them is itself) and its end is its start minus the neighbours' ends; anything else (it was edited too)
     * goes its own way.
     */
    private fun findCuts(polygons: List<PolygonMorph>, difference: (DrawnPolygon, DrawnPolygon) -> List<List<Vertex>>) {
        val moving = polygons.filter { !it.sameGeometry }
        if (moving.size < 2) return
        for (morph in moving) {
            val near = boxOf(morph.a)
            val whole = ringsArea(morph.a.positions())
            // A cut shape gets smaller and stays within where it was: no other is worked out (cutting costs).
            if (!near.contains(boxOf(morph.b)) || ringsArea(morph.b.positions()) >= whole) continue
            val candidates = moving.filter { it !== morph && boxOf(it.b).overlaps(near) }
            if (candidates.isEmpty()) continue
            val cut = runCatching {
                val before = ringsArea(subtract(morph.a, candidates.map { it.a }, difference).map { ring -> ring.map { it.position } })
                val after = subtract(morph.a, candidates.map { it.b }, difference)
                val left = ringsArea(after.map { ring -> ring.map { it.position } })
                before >= whole * (1 - CUT_TOLERANCE) && left <= whole * (1 - CUT_TOLERANCE) && sameRegion(after, morph.b, difference)
            }.getOrDefault(false)
            if (cut) morph.cutBy(candidates, difference)
        }
    }

    private fun sameRegion(
        rings: List<List<Vertex>>,
        shape: DrawnPolygon,
        difference: (DrawnPolygon, DrawnPolygon) -> List<List<Vertex>>,
    ): Boolean {
        if (rings.isEmpty()) return false
        val other = shape.copy(vertices = rings.first(), extraRings = rings.drop(1))
        val extra = ringsArea(difference(other, shape).map { ring -> ring.map { it.position } })
        val missing = ringsArea(difference(shape, other).map { ring -> ring.map { it.position } })
        return extra + missing <= ringsArea(shape.positions()) * CUT_TOLERANCE
    }
}

private fun DrawnPolygon.positions() = rings.map { ring -> ring.map { it.position } }

// Corners an overlay made are rounded to a fine grid: this share of the area is not counted when telling a cut.
private const val CUT_TOLERANCE = 1e-3
