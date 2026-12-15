package com.tcsappdev.worldwinddraw.morph

import com.tcsappdev.worldwinddraw.core.geometry.Antimeridian
import com.tcsappdev.worldwinddraw.core.geometry.DrawnPolygon
import com.tcsappdev.worldwinddraw.core.geometry.GeoPosition
import com.tcsappdev.worldwinddraw.core.geometry.Vertex
import com.tcsappdev.worldwinddraw.core.geometry.VertexId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The rings of [a] on their way to those of [b], as a function of `t` (the largest ring first).
 *
 * Rings with the same corners (the same ids in the same order) move corner to corner, and a polygon whose outline only grew or shrank
 * keeps its corners in place ([alignOutlines]). Any other pair of rings shares no corner by id: each ring of [a] is paired with the ring
 * of [b] nearest to it and most like it in size (largest first). Corners the two have in the very same place stay still
 * ([anchoredByPlace]); with fewer than three such, the two are matched point to point by [RingMatch]. A ring left
 * without a partner (an island or a hole that is only at one end) grows from its own centre, or shrinks into it.
 */
internal fun ringsBetween(a: DrawnPolygon, b: DrawnPolygon): (Float) -> List<List<Vertex>> {
    val ids = { ring: List<Vertex> -> ring.map { it.id } }
    if (a.rings.map(ids) == b.rings.map(ids)) return { t -> a.rings.zip(b.rings) { x, y -> lerpVertices(x, y, t) } }
    if (a.extraRings.map(ids) == b.extraRings.map(ids)) {
        alignOutlines(a.vertices, b.vertices)?.let { slots ->
            return { t -> listOf(slots.map { it.at(t) }) + a.extraRings.zip(b.extraRings) { x, y -> lerpVertices(x, y, t) } }
        }
    }

    // The pairs are found on the globe turned so that neither shape is cut by the antimeridian (see Antimeridian).
    val turn = Antimeridian.center((a.rings + b.rings).map { ring -> ring.map { it.position } })
    val flatA = a.rings.map { ring -> ring.map { Antimeridian.shifted(it.position, turn) } }
    val flatB = b.rings.map { ring -> ring.map { Antimeridian.shifted(it.position, turn) } }
    val back = { points: List<GeoPosition> -> points.map { Antimeridian.shifted(it, -turn) } }

    val tracks = ArrayList<Pair<Double, (Float) -> List<Vertex>>>()
    val freeA = a.rings.indices.toMutableList()
    val freeB = b.rings.indices.toMutableList()
    for (i in a.rings.indices) {
        val j = freeB.firstOrNull { ids(b.rings[it]) == ids(a.rings[i]) } ?: continue
        freeA -= i
        freeB -= j
        tracks += max(boxArea(flatA[i]), boxArea(flatB[j])) to { t -> lerpVertices(a.rings[i], b.rings[j], t) }
    }
    for (i in freeA.sortedByDescending { boxArea(flatA[it]) }) {
        val center = centroid(flatA[i])
        val j = freeB.minByOrNull { j ->
            val sizeRatio = max(boxArea(flatA[i]), boxArea(flatB[j])) / max(min(boxArea(flatA[i]), boxArea(flatB[j])), 1e-12)
            distance(center, centroid(flatB[j])) / sqrt(max(boxArea(flatA[i]), 1e-12)) + SIZE_WEIGHT * ln(sizeRatio)
        }
        val size = max(boxArea(flatA[i]), j?.let { boxArea(flatB[it]) } ?: 0.0)
        if (j == null) {
            tracks += size to points(back(flatA[i]), back(flatA[i].map { center }), tracks.size)
            continue
        }
        freeB -= j
        val grown = alignOutlines(a.rings[i], b.rings[j])
        tracks += size to if (grown != null) {
            { t: Float -> grown.map { it.at(t) } }
        } else {
            val (from, to) = anchoredByPlace(flatA[i], flatB[j], closed = true) ?: RingMatch(flatA[i], flatB[j], closed = true).let { it.from to it.to }
            points(back(from), back(to), tracks.size)
        }
    }
    for (j in freeB) {
        val center = centroid(flatB[j])
        tracks += boxArea(flatB[j]) to points(back(flatB[j].map { center }), back(flatB[j]), tracks.size)
    }
    val ordered = tracks.sortedByDescending { it.first }.map { it.second }
    return { t -> distinctIds(ordered.map { it(t) }) }
}

/** The points of a line from [from] to [to] (they need not share any corner), as a function of `t`. */
internal fun lineBetween(from: List<Vertex>, to: List<Vertex>): (Float) -> List<Vertex> {
    if (from.map { it.id } == to.map { it.id }) return { t -> lerpVertices(from, to, t) }
    val turn = Antimeridian.center(listOf(from.map { it.position }, to.map { it.position }))
    val flatFrom = from.map { Antimeridian.shifted(it.position, turn) }
    val flatTo = to.map { Antimeridian.shifted(it.position, turn) }
    val (a, b) = anchoredByPlace(flatFrom, flatTo, closed = false) ?: RingMatch(flatFrom, flatTo, closed = false).let { it.from to it.to }
    return points(a.map { Antimeridian.shifted(it, -turn) }, b.map { Antimeridian.shifted(it, -turn) }, 0)
}

// Points that go from [from] to [to], one for one, with ids of their own (the ring's place [ring] keeps them apart from other rings').
private fun points(from: List<GeoPosition>, to: List<GeoPosition>, ring: Int): (Float) -> List<Vertex> {
    val ids = List(from.size) { VertexId("~morph$ring.$it") }
    return { t -> List(from.size) { Vertex(ids[it], lerpPosition(from[it], to[it], t)) } }
}

// A polygon needs every vertex id once; a corner kept from one shape could meet the same id kept from the other in another ring.
private fun distinctIds(rings: List<List<Vertex>>): List<List<Vertex>> {
    val seen = HashSet<VertexId>()
    return rings.map { ring -> ring.map { if (seen.add(it.id)) it else it.copy(id = VertexId("${it.id.id}~again${seen.size}")).also { v -> seen += v.id } } }
}

/**
 * Two outlines that share no corners, matched point to point ([from] goes to [to], one for one). Both are brought to the same number of
 * points: the one with fewer gets points along its edges, in proportion to their length, its own corners kept; a ring of very many
 * points is sampled evenly along its length. A ring is then turned to go round the same way as the other and started at the point that
 * makes the whole way the points travel shortest (the method of the flubber library); a line is only turned round if it was drawn the
 * other way. Positions are on a plane: longitudes must not jump at the antimeridian (turn the globe first, see Antimeridian).
 */
internal class RingMatch(a: List<GeoPosition>, b: List<GeoPosition>, closed: Boolean) {
    val from: List<GeoPosition>
    val to: List<GeoPosition>

    init {
        val n = max(max(a.size, b.size), if (closed) MIN_RING_POINTS else 2).coerceAtMost(MAX_POINTS)
        val fa = fit(a, n, closed)
        var fb = fit(b, n, closed)
        if (closed) {
            if (signedArea(fa) * signedArea(fb) < 0) fb = fb.reversed()
            fb = bestStart(fa, fb)
        } else if (distance(fa.first(), fb.last()) + distance(fa.last(), fb.first()) < distance(fa.first(), fb.first()) + distance(fa.last(), fb.last())) {
            fb = fb.reversed()
        }
        from = fa
        to = fb
    }
}

/**
 * [a] and [b] brought to the same number of points with the corners they have in the very same place (*anchors*) kept still: between
 * two anchors the stretch of each is given points to the length of the longer, so a part that did not change stays point for point the
 * same and only the part between that changed moves. Of the anchors, the longest run that comes in the same order round both is used;
 * a ring of [b] may go round the other way. `null` with fewer than three anchors on a ring, two on a line (no part to keep still).
 */
internal fun anchoredByPlace(a: List<GeoPosition>, b: List<GeoPosition>, closed: Boolean): Pair<List<GeoPosition>, List<GeoPosition>>? {
    val needed = if (closed) 3 else 2
    val best = listOfNotNull(anchored(a, b, closed), if (closed) anchored(a, b.reversed(), closed) else null).maxByOrNull { it.third } ?: return null
    return if (best.third >= needed) best.first to best.second else null
}

// The points of both and the number of anchors used.
private fun anchored(a: List<GeoPosition>, b: List<GeoPosition>, closed: Boolean): Triple<List<GeoPosition>, List<GeoPosition>, Int>? {
    val inB = HashMap<GeoPosition, Int>()
    b.forEachIndexed { i, p -> if (p !in inB) inB[p] = i }
    val raw = a.indices.mapNotNull { i -> inB[a[i]]?.let { i to it } }
    if (raw.size < 2) return null
    // Round a ring, the places in b are counted from the first anchor.
    val base = raw.first().second
    val order = raw.map { (_, j) -> if (closed) (j - base + b.size) % b.size else j }
    val anchors = longestIncreasing(order).map { raw[it] }
    if (anchors.size < 2) return null
    val outA = ArrayList<GeoPosition>()
    val outB = ArrayList<GeoPosition>()
    fun cyclic(points: List<GeoPosition>, from: Int, to: Int): List<GeoPosition> {
        val list = ArrayList<GeoPosition>()
        var i = from
        while (true) {
            list += points[i]
            if (i == to) break
            i = (i + 1) % points.size
        }
        return list
    }
    fun stretch(points: List<GeoPosition>, m: Int) = if (points.size == 1) List(m) { points[0] } else fit(points, m, closed = false)
    // A stretch ends on the anchor the next one starts on: it is added without its last point, except at the end of a line.
    fun add(stretchA: List<GeoPosition>, stretchB: List<GeoPosition>, keepLast: Boolean) {
        val m = max(stretchA.size, stretchB.size)
        val fa = stretch(stretchA, m)
        val fb = stretch(stretchB, m)
        for (k in 0 until if (keepLast) m else m - 1) {
            outA += fa[k]
            outB += fb[k]
        }
    }
    if (closed) {
        for (k in anchors.indices) {
            val (ia, ib) = anchors[k]
            val (ja, jb) = anchors[(k + 1) % anchors.size]
            add(cyclic(a, ia, ja), cyclic(b, ib, jb), keepLast = false)
        }
    } else {
        add(a.subList(0, anchors.first().first + 1), b.subList(0, anchors.first().second + 1), keepLast = false)
        for (k in 0 until anchors.size - 1) {
            val (ia, ib) = anchors[k]
            val (ja, jb) = anchors[k + 1]
            add(a.subList(ia, ja + 1), b.subList(ib, jb + 1), keepLast = false)
        }
        add(a.subList(anchors.last().first, a.size), b.subList(anchors.last().second, b.size), keepLast = true)
    }
    return Triple(outA, outB, anchors.size)
}

// The places of the longest strictly increasing run of [values] (O(n log n)).
private fun longestIncreasing(values: List<Int>): List<Int> {
    val tails = ArrayList<Int>()
    val previous = IntArray(values.size) { -1 }
    for (i in values.indices) {
        var lo = 0
        var hi = tails.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (values[tails[mid]] < values[i]) lo = mid + 1 else hi = mid
        }
        if (lo > 0) previous[i] = tails[lo - 1]
        if (lo == tails.size) tails += i else tails[lo] = i
    }
    val result = ArrayList<Int>()
    var k = if (tails.isEmpty()) -1 else tails.last()
    while (k >= 0) {
        result += k
        k = previous[k]
    }
    return result.reversed()
}

private fun fit(points: List<GeoPosition>, n: Int, closed: Boolean): List<GeoPosition> = when {
    points.size == n -> points
    points.size < n -> densify(points, n, closed)
    else -> resample(points, n, closed)
}

private fun edgesOf(points: List<GeoPosition>, closed: Boolean): List<Double> =
    List(if (closed) points.size else points.size - 1) { distance(points[it], points[(it + 1) % points.size]) }

private fun densify(points: List<GeoPosition>, n: Int, closed: Boolean): List<GeoPosition> {
    val edges = edgesOf(points, closed)
    val total = edges.sum()
    val extra = n - points.size
    // Each edge gets points in proportion to its length; the largest remainders take what rounding left over.
    val raw = edges.map { if (total > 0) it / total * extra else extra.toDouble() / edges.size }
    val counts = raw.map { it.toInt() }.toMutableList()
    var missing = extra - counts.sum()
    for (i in raw.indices.sortedByDescending { raw[it] - counts[it] }) {
        if (missing == 0) break
        counts[i]++
        missing--
    }
    val result = ArrayList<GeoPosition>(n)
    for (i in points.indices) {
        result += points[i]
        if (i < edges.size) {
            val next = points[(i + 1) % points.size]
            for (k in 1..counts[i]) result += pointBetween(points[i], next, k.toDouble() / (counts[i] + 1))
        }
    }
    return result
}

private fun resample(points: List<GeoPosition>, n: Int, closed: Boolean): List<GeoPosition> {
    val edges = edgesOf(points, closed)
    val total = edges.sum()
    if (total <= 0.0) return List(n) { points.first() }
    val step = if (closed) total / n else total / (n - 1)
    val result = ArrayList<GeoPosition>(n)
    var edge = 0
    var walked = 0.0
    for (k in 0 until n) {
        val target = k * step
        while (edge < edges.size - 1 && walked + edges[edge] < target) {
            walked += edges[edge]
            edge++
        }
        val f = if (edges[edge] > 0) ((target - walked) / edges[edge]).coerceIn(0.0, 1.0) else 0.0
        result += pointBetween(points[edge], points[(edge + 1) % points.size], f)
    }
    return result
}

// [b] started at the point that puts it, all round, nearest to [a]: a coarse search over the starts, then a fine one around the best.
private fun bestStart(a: List<GeoPosition>, b: List<GeoPosition>): List<GeoPosition> {
    val n = a.size
    val ax = DoubleArray(n) { x(a[it]) }
    val ay = DoubleArray(n) { a[it].latitude }
    val bx = DoubleArray(n) { x(b[it]) }
    val by = DoubleArray(n) { b[it].latitude }
    val stride = max(1, n / COST_SAMPLES)
    fun cost(shift: Int): Double {
        var sum = 0.0
        var i = 0
        while (i < n) {
            val j = (i + shift) % n
            val dx = ax[i] - bx[j]
            val dy = ay[i] - by[j]
            sum += dx * dx + dy * dy
            i += stride
        }
        return sum
    }
    val coarse = max(1, n / COARSE_STARTS)
    val rough = (0 until n step coarse).minBy(::cost)
    val best = (rough - coarse..rough + coarse).map { ((it % n) + n) % n }.minBy(::cost)
    return List(n) { b[(it + best) % n] }
}

private fun pointBetween(a: GeoPosition, b: GeoPosition, f: Double) =
    GeoPosition(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f, a.altitude + (b.altitude - a.altitude) * f)

// On the plane a degree of longitude is shorter away from the equator.
private fun x(p: GeoPosition) = p.longitude * cos(p.latitude * PI / 180)

private fun distance(a: GeoPosition, b: GeoPosition): Double {
    val dx = (a.longitude - b.longitude) * cos((a.latitude + b.latitude) / 2 * PI / 180)
    val dy = a.latitude - b.latitude
    return sqrt(dx * dx + dy * dy)
}

private fun signedArea(ring: List<GeoPosition>): Double {
    var area = 0.0
    for (i in ring.indices) {
        val p = ring[i]
        val q = ring[(i + 1) % ring.size]
        area += p.longitude * q.latitude - q.longitude * p.latitude
    }
    return area / 2
}

private fun centroid(ring: List<GeoPosition>) = GeoPosition(ring.sumOf { it.latitude } / ring.size, ring.sumOf { it.longitude } / ring.size)

private fun boxArea(ring: List<GeoPosition>) =
    (ring.maxOf { it.latitude } - ring.minOf { it.latitude }) * (ring.maxOf { it.longitude } - ring.minOf { it.longitude })

// A ring with fewer points than this is given more, so that a triangle can round into a circle smoothly.
private const val MIN_RING_POINTS = 48
private const val MAX_POINTS = 2000
private const val COARSE_STARTS = 200
private const val COST_SAMPLES = 400
// How much a difference in size counts against a difference in place when pairing rings.
private const val SIZE_WEIGHT = 0.2
