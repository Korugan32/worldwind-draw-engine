package com.tcsappdev.worldwinddraw.booleanops

import com.tcsappdev.worldwinddraw.core.geometry.Plane
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The strips along the inside of a plot's edges, each as wide as its own edge asks: what has to be cut off the plot so that every edge keeps its
 * distance. An edge gives a rectangle; where two edges meet, the rectangles leave a corner open when the corner turns into the plot (or when one
 * strip is much wider than the other), and a triangle up to the point where the two inner lines cross closes it, so corners stay sharp.
 * The pieces overlap; only their union matters.
 */
internal object EdgeStrips {
    private class Edge(val from: Plane, val to: Plane, val width: Double, side: Double) {
        private val length = hypot(to.x - from.x, to.y - from.y)
        val dx = (to.x - from.x) / length
        val dy = (to.y - from.y) / length

        // The unit normal pointing into the plot.
        val nx = -dy * side
        val ny = dx * side

        fun inner(p: Plane) = Plane(p.x + nx * width, p.y + ny * width)
    }

    fun of(rings: List<List<Plane>>, widths: List<DoubleArray>): List<List<Plane>> {
        val strips = ArrayList<List<Plane>>()
        rings.forEachIndexed { index, ring ->
            val side = insideOf(ring, rings)
            val edges = ring.indices.mapNotNull { i ->
                val next = ring[(i + 1) % ring.size]
                // Two points at one place are not an edge.
                if (hypot(next.x - ring[i].x, next.y - ring[i].y) < MIN_LENGTH) null else Edge(ring[i], next, widths[index][i], side)
            }
            edges.forEachIndexed { i, edge ->
                if (edge.width > 0.0) strips += listOf(edge.from, edge.to, edge.inner(edge.to), edge.inner(edge.from))
                closeCorner(edges[(i + edges.size - 1) % edges.size], edge, strips)
            }
        }
        return strips
    }

    // The corner where [a] ends and [b] starts.
    private fun closeCorner(a: Edge, b: Edge, strips: MutableList<List<Plane>>) {
        val turn = a.dx * b.dy - a.dy * b.dx
        if (abs(turn) < MIN_TURN) return
        val corner = b.from
        // Where the inner lines cross, as steps along a (from its end) and along b (from its start), both measured from the corner.
        val wx = b.nx * b.width - a.nx * a.width
        val wy = b.ny * b.width - a.ny * a.width
        val alongA = (wx * b.dy - wy * b.dx) / turn
        val alongB = (wx * a.dy - wy * a.dx) / turn
        val startA = a.inner(corner)
        var cross = Plane(startA.x + a.dx * alongA, startA.y + a.dy * alongA)
        val reach = hypot(cross.x - corner.x, cross.y - corner.y)
        val limit = MITRE_LIMIT * maxOf(a.width, b.width)
        if (reach > limit) {
            // Nearly one straight line with two widths: a step, no corner to close. A spike into the plot: its point is cut off.
            if (a.dx * b.dx + a.dy * b.dy > 0.0) return
            cross = Plane(corner.x + (cross.x - corner.x) * limit / reach, corner.y + (cross.y - corner.y) * limit / reach)
        }
        if (alongA > MIN_LENGTH && a.width > 0.0) strips += listOf(corner, startA, cross)
        if (alongB < -MIN_LENGTH && b.width > 0.0) strips += listOf(corner, b.inner(corner), cross)
    }

    // 1 if the plot lies to the left of the ring's edges, -1 if to the right: looked up beside the middle of the longest edge.
    private fun insideOf(ring: List<Plane>, rings: List<List<Plane>>): Double {
        val i = ring.indices.maxBy { hypot(ring[(it + 1) % ring.size].x - ring[it].x, ring[(it + 1) % ring.size].y - ring[it].y) }
        val from = ring[i]
        val to = ring[(i + 1) % ring.size]
        val step = 1e-6
        val x = (from.x + to.x) / 2 - (to.y - from.y) * step
        val y = (from.y + to.y) / 2 + (to.x - from.x) * step
        val crossings = rings.sumOf { r ->
            r.indices.count { k ->
                val p = r[k]
                val q = r[(k + 1) % r.size]
                (p.y > y) != (q.y > y) && x < (q.x - p.x) * (y - p.y) / (q.y - p.y) + p.x
            }
        }
        return if (crossings % 2 == 1) 1.0 else -1.0
    }

    private const val MIN_LENGTH = 1e-6
    private const val MIN_TURN = 1e-6
    private const val MITRE_LIMIT = 10.0
}
