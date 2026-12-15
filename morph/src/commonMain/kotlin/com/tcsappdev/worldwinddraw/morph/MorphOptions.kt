package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.Vertex

/**
 * How [Morph] tells which shape of one drawing becomes which of the other, and what it does with the rest. The default goes by id only
 * and fades in or out what is at one end only.
 *
 * Two drawings of a story are often not one drawing edited: a country taken out and added again has a new id, a parcel divided into
 * shares has given way to new shapes. With [nameOf] and [byPlace] such shapes still turn into each other, and with [grow] what is new
 * comes from somewhere instead of fading in over the map.
 */
public class MorphOptions(
    /**
     * A shape's name (blank for none). Shapes of the same kind with no partner by id but the same name are one shape, as a country removed
     * and added again. `null` leaves names out of it.
     */
    public val nameOf: ((DrawableEntity) -> String)? = null,
    /**
     * Polygons left without a partner are matched by where they are. One whose box lies mostly ([CONTAINED] of it) inside the box of a
     * polygon of the first drawing came from it: one alone is that shape changed; several are a *split* (a parcel divided into shares),
     * shown as the pieces in their places with their colour going from the parcel's to their own, while the parcel's outline leaves. A
     * polygon of the first drawing that lies inside one of the second *merges* into it the same way, the other way round.
     */
    public val byPlace: Boolean = false,
    /** A shape at one end only grows out of its centre, or shrinks into it, instead of fading. */
    public val grow: Boolean = false,
    /**
     * What is left of a polygon when another is taken out of it (the overlay's difference, such as `PolygonOverlay.difference` from the
     * `boolean-ops` module), as rings. Given it, a polygon that was cut by a neighbour moving into it (its end is its start without the
     * neighbour's end) is cut by the neighbour as it is at every moment, so the cut follows the neighbour's edge instead of the two
     * going their own ways and overlapping or leaving a gap. `null` leaves cuts to the plain morph.
     */
    public val difference: ((DrawnPolygon, DrawnPolygon) -> List<List<Vertex>>)? = null,
    /** What the host draws on shapes itself, so that it comes and goes with them; `null` if it draws nothing. */
    public val hostDrawing: HostDrawing? = null,
) {
    public companion object {
        /** How much of a polygon's box must lie inside another's for [byPlace] to say it came from it (or went into it). */
        public const val CONTAINED: Double = 0.7
    }
}

/**
 * What the host draws on a shape from its properties, beside what the library draws (a name over a country, a military symbol on a
 * marker). [Morph] cannot fade what it does not draw; it says through [shown] how much of it to show on every shape it gives.
 *
 * Copies that only carry a look while it is laid over another get 0: the name is on one shape at a time. A shape whose drawing changes
 * shows the old one fading out in the first half and the new one fading in the second, so the two are never on top of each other.
 */
public interface HostDrawing {
    /** What is drawn on [shape] (null for nothing); two shapes whose drawings are not equal swap them as above. */
    public fun of(shape: DrawableEntity): Any?

    /** [shape] with what is drawn on it shown at [share] of its opacity (1 whole, 0 not at all). */
    public fun shown(shape: DrawableEntity, share: Float): DrawableEntity
}
