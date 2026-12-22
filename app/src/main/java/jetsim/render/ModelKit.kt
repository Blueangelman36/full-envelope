package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Columns of numbers that change along x, front first, joined by smooth curves that never
 * overshoot (monotone cubics): a few measured stations give a skin with no kinks.
 */
internal class Curve(rows: List<DoubleArray>) {
    private val rows = rows.sortedByDescending { it[0] }
    val xs = this.rows.map { it[0] }
    private val columns = rows[0].size
    private val slopes = this.rows.indices.map { i -> DoubleArray(columns) { k -> slope(i, k) } }

    private fun secant(i: Int, k: Int) = (rows[i + 1][k] - rows[i][k]) / (rows[i + 1][0] - rows[i][0])

    private fun slope(i: Int, k: Int): Double {
        if (k == 0) return 1.0
        if (i == 0) return secant(0, k)
        if (i == rows.size - 1) return secant(i - 1, k)
        val a = secant(i - 1, k); val b = secant(i, k)
        return if (a * b <= 0) 0.0 else 2 * a * b / (a + b)
    }

    fun at(x: Double): DoubleArray {
        if (x >= xs.first()) return rows.first()
        if (x <= xs.last()) return rows.last()
        val i = (0 until rows.size - 1).first { x <= xs[it] && x >= xs[it + 1] }
        val h = xs[i + 1] - xs[i]
        val t = (x - xs[i]) / h
        val h00 = (1 + 2 * t) * (1 - t) * (1 - t); val h10 = t * (1 - t) * (1 - t)
        val h01 = t * t * (3 - 2 * t); val h11 = t * t * (t - 1)
        return DoubleArray(columns) { k ->
            if (k == 0) x
            else h00 * rows[i][k] + h10 * h * slopes[i][k] + h01 * rows[i + 1][k] + h11 * h * slopes[i + 1][k]
        }
    }

    /** The stations from [x0] back to [x1], with extra ones wherever they are over [step] apart. */
    fun rings(x0: Double, x1: Double, step: Double): List<Double> {
        val given = (xs.filter { it < x0 && it > x1 } + listOf(x0, x1)).sortedDescending()
        val out = mutableListOf(given[0])
        for (i in 1 until given.size) {
            val n = kotlin.math.ceil((given[i - 1] - given[i]) / step).toInt().coerceAtLeast(1)
            for (k in 1..n) out += given[i - 1] + (given[i] - given[i - 1]) * k / n
        }
        return out
    }
}

/**
 * A fuselage, nacelle or pod: stations along x (front first), each giving x, half width,
 * height above and depth below its centre, the centre's z and its y. Cross-sections are
 * superellipses: [power] 2 is an ellipse, larger is boxier.
 */
internal class Body(stations: List<DoubleArray>, private val power: Double = 2.0) {
    private val curve = Curve(stations.map { s -> DoubleArray(6) { k -> s.getOrElse(k) { 0.0 } } })
    val front get() = curve.xs.first()
    val back get() = curve.xs.last()

    fun at(x: Double) = curve.at(x)
    fun rings(x0: Double, x1: Double, step: Double) = curve.rings(x0, x1, step)

    /** The surface point at [x], angle [a]: 0 right (+y), PI/2 top, PI left, 3PI/2 bottom. */
    fun point(x: Double, a: Double): Vec3 {
        val s = at(x)
        val c = cos(a); val sn = sin(a)
        val e = 2.0 / power
        return Vec3(x, s[5] + s[1] * sign(c) * abs(c).pow(e), s[4] + (if (sn > 0) -s[2] else s[3]) * abs(sn).pow(e))
    }

    fun centre(x: Double): Vec3 = at(x).let { Vec3(x, it[5], it[4] + (it[3] - it[2]) / 2) }

    fun normal(x: Double, a: Double): Vec3 {
        val e = 1e-3
        val inside = x.coerceIn(back + e, front - e)
        val da = point(inside, a + e) - point(inside, a - e)
        val dx = point(inside + e, a) - point(inside - e, a)
        var n = (da cross dx).normalized()
        val out = point(inside, a) - centre(inside)
        if (!n.isFinite() || n.length() < 0.5) n = out.normalized()
        return if ((n dot out) < 0) n * -1.0 else n
    }
}

/**
 * A wing, fin or tailplane: stations from root to tip, each with its leading and trailing
 * edge, and how far the surface stands above and below the plane between them at its
 * thickest. [at] takes u (root 0 to tip 1) and v (leading edge 0 to trailing edge 1).
 */
internal class Planform(private val st: List<Station>, val up: Vec3) {
    /**
     * [flap] is how much of the chord here lies behind v = 0.8. Left at 0.2, v is simply the
     * fraction of the chord; set to depth / chord it keeps a hinge at v = 0.8 parallel to a
     * trailing edge that the chord narrows towards.
     */
    class Station(val le: Vec3, val te: Vec3, val above: Double, val below: Double = 0.75 * above, val flap: Double = 0.2)

    /** A plain four-cornered surface; [tRoot] and [tTip] are its thickness there. */
    constructor(rootLe: Vec3, rootTe: Vec3, tipLe: Vec3, tipTe: Vec3, tRoot: Double, tTip: Double, up: Vec3) :
        this(listOf(Station(rootLe, rootTe, tRoot / 2), Station(tipLe, tipTe, tTip / 2)), up)

    /** Where each station lies between root (0) and tip (1), measured across the span. */
    val us: List<Double>

    init {
        var sum = 0.0
        val d = mutableListOf(0.0)
        for (i in 1 until st.size) {
            val a = (st[i - 1].le + st[i - 1].te) / 2.0; val b = (st[i].le + st[i].te) / 2.0
            sum += hypot(b.y - a.y, b.z - a.z)
            d += sum
        }
        us = d.map { it / sum }
    }

    private inline fun <T> between(u: Double, mix: (Station, Station, Double) -> T): T {
        val i = (0 until st.size - 1).firstOrNull { u <= us[it + 1] } ?: (st.size - 2)
        return mix(st[i], st[i + 1], (u - us[i]) / (us[i + 1] - us[i]))
    }

    private fun chord(a: Station, b: Station, t: Double, v: Double): Double {
        val flap = a.flap + (b.flap - a.flap) * t
        return if (v <= 0.8) v / 0.8 * (1 - flap) else 1 - flap + (v - 0.8) / 0.2 * flap
    }

    fun at(u: Double, v: Double): Vec3 = between(u) { a, b, t -> lerp(lerp(a.le, b.le, t), lerp(a.te, b.te, t), chord(a, b, t, v)) }
    fun above(u: Double, v: Double) = between(u) { a, b, t -> (a.above + (b.above - a.above) * t) * airfoil(chord(a, b, t, v)) }
    fun below(u: Double, v: Double) = between(u) { a, b, t -> (a.below + (b.below - a.below) * t) * airfoil(chord(a, b, t, v)) }
    fun top(u: Double, v: Double) = at(u, v) + up * above(u, v)
    fun bottom(u: Double, v: Double) = at(u, v) - up * below(u, v)

    /** The u of the point [y] metres out from the centre line. */
    fun uAt(y: Double): Double {
        val ys = st.map { abs(it.le.y) }
        val i = (0 until st.size - 1).firstOrNull { abs(y) <= ys[it + 1] } ?: (st.size - 2)
        return us[i] + (us[i + 1] - us[i]) * ((abs(y) - ys[i]) / (ys[i + 1] - ys[i])).coerceIn(0.0, 1.0)
    }

    /**
     * A hinge along constant v, from u0 to u1. Its axis is turned to point right (+y), or
     * up (-z) for a fin, so one angle moves both sides' surfaces the same way.
     */
    fun hinge(u0: Double, u1: Double, v: Double, upward: Boolean = false): Pair<Vec3, Vec3> {
        val a = at(u0, v)
        var axis = (at(u1, v) - a).normalized()
        if (if (upward) axis.z > 0 else axis.y < 0) axis = axis * -1.0
        return Pair(a, axis)
    }

    companion object {
        fun lerp(a: Vec3, b: Vec3, t: Double) = a + (b - a) * t

        /** Half thickness along the chord: 1 at a third of the way back, 0 at both edges. */
        fun airfoil(v: Double) = 2.6 * sqrt(v.coerceIn(0.0, 1.0)) * (1 - v.coerceIn(0.0, 1.0))
    }
}

/** The pieces every aircraft model is built from. */
internal object ModelKit {
    val intakeDark = rgb(0.02f, 0.02f, 0.025f, 0.02f)
    val fanFace = rgb(0.10f, 0.10f, 0.11f, 0.20f)
    val metal = rgb(0.34f, 0.33f, 0.32f, 0.60f)
    val hot = rgb(0.22f, 0.19f, 0.17f, 0.45f)
    val tyre = rgb(0.06f, 0.06f, 0.06f, 0.05f)
    val hub = rgb(0.72f, 0.73f, 0.73f, 0.30f + 0.10f)
    val strut = rgb(0.80f, 0.81f, 0.82f, 0.45f)
    val chrome = rgb(0.85f, 0.86f, 0.88f, 0.85f)
    val pane = rgb(0.05f, 0.07f, 0.09f, 0.93f)
    val gasket = rgb(0.10f, 0.10f, 0.11f, 0.10f)
    val bay = rgb(0.20f, 0.21f, 0.20f, 0.05f)
    val bayPaint = rgb(0.80f, 0.81f, 0.79f, 0.12f)
    val white = rgb(0.92f, 0.92f, 0.90f, -1f)
    val red = rgb(1.0f, 0.12f, 0.08f, -1f)
    val green = rgb(0.15f, 1.0f, 0.3f, -1f)
    private val glow = floatArrayOf(1.0f, 0.72f, 0.38f, 0.95f)
    private val glowRim = floatArrayOf(1.0f, 0.42f, 0.12f, 0.45f)
    val BACK = Vec3(-1.0, 0.0, 0.0)
    val UP = Vec3(0.0, 0.0, -1.0)

    /** Paint for skin that gets panel lines and wear: on a body, or on a wing, fin or tail. */
    fun skin(r: Float, g: Float, b: Float) = rgb(r, g, b, SKIN_BODY)
    fun FloatArray.onWing() = floatArrayOf(this[0], this[1], this[2], SKIN_WING)
    const val SKIN_BODY = 0.27f
    const val SKIN_WING = 0.32f

    fun mesh(build: MeshBuilder.() -> Unit) = MeshBuilder().apply(build).build()

    // ---- Skins ------------------------------------------------------------------------

    /** Skins [b] between x = [x0] and [x1] (front to back) with [around] points a ring. */
    fun MeshBuilder.loft(
        b: Body, color: FloatArray, x0: Double = b.front, x1: Double = b.back, around: Int = 20,
        capFront: FloatArray? = null, capBack: FloatArray? = null, step: Double = 1.6,
    ) {
        val xs = b.rings(x0, x1, step)
        val points = xs.map { x -> (0 until around).map { b.point(x, 2 * PI * it / around) } }
        val normals = xs.map { x -> (0 until around).map { b.normal(x, 2 * PI * it / around) } }
        for (r in 0 until xs.size - 1) for (k in 0 until around) {
            val j = (k + 1) % around
            quadN(points[r][k], normals[r][k], points[r][j], normals[r][j], points[r + 1][j], normals[r + 1][j], points[r + 1][k], normals[r + 1][k], color)
        }
        capFront?.let { cap(points.first(), it, Vec3.X) }
        capBack?.let { cap(points.last(), it, BACK) }
    }

    /** [b]'s cross-section at [x] as a ring for [stitch]: top, right side, bottom, left side. */
    fun ringOf(b: Body, x: Double, points: Int = 20): List<Vec3> = (0 until points).map { b.point(x, PI / 2 - 2 * PI * it / points) }

    /** The fuselage split for the cockpit view: [PartKind.NOSE] ahead of [split], body behind. */
    fun fuselage(parts: MutableList<Part>, body: MeshBuilder, b: Body, split: Double, color: FloatArray, around: Int = 24, nose: MeshBuilder.() -> Unit = {}) {
        body.loft(b, color, split, b.back, around, capBack = color)
        parts += Part(PartKind.NOSE, mesh { loft(b, color, b.front, split, around, step = 0.8); nose() })
    }

    /** Closes a ring of points with a flat face looking along [n]. */
    fun MeshBuilder.cap(ring: List<Vec3>, color: FloatArray, n: Vec3) {
        val c = ring.fold(Vec3.ZERO) { s, p -> s + p } / ring.size.toDouble()
        for (k in ring.indices) triN(c, n, ring[k], n, ring[(k + 1) % ring.size], n, color, color, color)
    }

    /**
     * A ring across the body at [x] from its right half, listed as (y, z) from the top centre
     * down to the bottom centre and mirrored to the left: top, right side, bottom, left side.
     */
    fun mirrored(x: Double, half: List<Pair<Double, Double>>): List<Vec3> =
        half.map { (y, z) -> Vec3(x, y, z) } + half.subList(1, half.size - 1).reversed().map { (y, z) -> Vec3(x, -y, z) }

    /**
     * Joins rings of points (front to back, each going round top, right, bottom, left) into a
     * skin, smooth except along the [creases], which are places in the ring. [inward] turns it
     * inside out, for a duct. [color] is asked for each ring and place.
     */
    fun MeshBuilder.stitch(rings: List<List<Vec3>>, creases: Set<Int> = emptySet(), inward: Boolean = false, color: (Int, Int) -> FloatArray) {
        val np = rings[0].size
        val faces = Array(rings.size - 1) { r ->
            Array(np) { i ->
                val j = (i + 1) % np
                // From the diagonals, so a face with one side shrunk to a point still has a normal.
                val n = ((rings[r + 1][i] - rings[r][j]) cross (rings[r + 1][j] - rings[r][i])).normalized()
                val out = if (n.isFinite() && n.length() > 0.5) n else Vec3.ZERO
                if (inward) out * -1.0 else out
            }
        }
        fun normal(r: Int, i: Int, face: Int): Vec3 {
            var sum = Vec3.ZERO
            for (rr in r - 1..r) {
                if (rr < 0 || rr >= rings.size - 1) continue
                sum += faces[rr][face]
                if (i !in creases) sum += faces[rr][if (face == i) (i - 1 + np) % np else i]
            }
            val n = sum.normalized()
            return if (n.isFinite() && n.length() > 0.5) n else faces[r.coerceAtMost(rings.size - 2)][face]
        }
        for (r in 0 until rings.size - 1) for (i in 0 until np) {
            val j = (i + 1) % np
            if (faces[r][i].length() < 0.5) continue
            val a = color(r, i); val b = color(r + 1, i)
            val pa = rings[r][i]; val pb = rings[r][j]; val pc = rings[r + 1][j]; val pd = rings[r + 1][i]
            val na = normal(r, i, i); val nb = normal(r, j, i); val nc = normal(r + 1, j, i); val nd = normal(r + 1, i, i)
            triN(pa, na, pb, nb, pc, nc, a, a, b)
            triN(pa, na, pc, nc, pd, nd, a, b, b)
        }
    }

    /**
     * An air intake you can see into: from the mouth [lip] (a ring of points, as in [stitch])
     * a rim [wall] metres thick, then a duct running [depth] back to a dark engine face,
     * shifting by [shift] on the way.
     */
    fun MeshBuilder.duct(lip: List<Vec3>, depth: Double, wall: Double, paint: FloatArray, shift: Vec3 = Vec3.ZERO, narrow: Double = 0.85, creases: Set<Int> = emptySet()) {
        val c = lip.fold(Vec3.ZERO) { s, p -> s + p } / lip.size.toDouble()
        val radius = lip.map { (it - c).length() }.average()
        val inner = lip.map { c + (it - c) * (1 - wall / radius) }
        fun ring(t: Double) = inner.map { p ->
            val towards = c + (p - c) * (1 + (narrow - 1) * t)
            Vec3(towards.x + (c.x - depth - towards.x) * t, towards.y, towards.z) + shift * t
        }
        // The rim faces forward; the duct's walls face inwards and fall quickly into the dark.
        stitch(listOf(inner, lip), lip.indices.toSet()) { _, _ -> paint }
        val shades = listOf(paint.shade(0.55f), paint.shade(0.22f), paint.shade(0.09f), intakeDark)
        stitch(listOf(ring(0.0), ring(0.25), ring(0.6), ring(1.0)), creases, inward = true) { r, _ -> shades[r].copyOf().also { it[3] = 0.05f } }
        cap(ring(1.0), intakeDark, Vec3.X)
    }

    // ---- Wings, fins and their moving parts ------------------------------------------------

    /**
     * Part of a wing, between u0..u1 and v0..v1, closed round its edges. It has rows at the
     * planform's own stations, and closer together towards the leading edge, where it curves.
     */
    fun MeshBuilder.panelOf(w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, color: FloatArray, nu: Int = 6, nv: Int = 5) =
        slab(w, u0, u1, v0, v1, color, nu, nv, w::top, w::bottom)

    /** The upper or lower half of a split surface over part of a planform. */
    fun MeshBuilder.halfPanel(w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, upper: Boolean, color: FloatArray) =
        if (upper) slab(w, u0, u1, v0, v1, color, 4, 3, w::top, { u, v -> w.at(u, v) + w.up * 0.005 })
        else slab(w, u0, u1, v0, v1, color, 4, 3, { u, v -> w.at(u, v) - w.up * 0.005 }, w::bottom)

    private fun MeshBuilder.slab(
        w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, color: FloatArray, nu: Int, nv: Int,
        top: (Double, Double) -> Vec3, bottom: (Double, Double) -> Vec3,
    ) {
        val cuts = (listOf(u0, u1) + w.us.filter { it > u0 + 1e-6 && it < u1 - 1e-6 }).sorted()
        val us = mutableListOf(u0)
        for (i in 1 until cuts.size) {
            val n = kotlin.math.ceil(nu * (cuts[i] - cuts[i - 1]) / (u1 - u0)).toInt().coerceAtLeast(1)
            for (k in 1..n) us += cuts[i - 1] + (cuts[i] - cuts[i - 1]) * k / n
        }
        val vs = (0..nv).map { k -> val t = k.toDouble() / nv; v0 + (v1 - v0) * (if (v0 < 1e-9) t * t * (1.6 - 0.6 * t) else t) }
        fun normal(s: (Double, Double) -> Vec3, u: Double, v: Double, out: Vec3): Vec3 {
            val e = 1e-3
            val du = s((u + e).coerceAtMost(1.0), v) - s((u - e).coerceAtLeast(0.0), v)
            // Just behind the leading edge the skin turns down to meet it: look a little way in.
            val vv = v.coerceIn(0.004, 0.999)
            val dv = s(u, vv + e) - s(u, vv - e)
            val n = (du cross dv).normalized()
            if (!n.isFinite() || n.length() < 0.5) return out
            return if ((n dot out) < 0) n * -1.0 else n
        }
        val upN = w.up.normalized(); val down = upN * -1.0
        val t = us.map { u -> vs.map { v -> top(u, v) } }; val tn = us.map { u -> vs.map { v -> normal(top, u, v, upN) } }
        val b = us.map { u -> vs.map { v -> bottom(u, v) } }; val bn = us.map { u -> vs.map { v -> normal(bottom, u, v, down) } }
        for (i in 0 until us.size - 1) for (j in 0 until vs.size - 1) {
            quadN(t[i][j], tn[i][j], t[i + 1][j], tn[i + 1][j], t[i + 1][j + 1], tn[i + 1][j + 1], t[i][j + 1], tn[i][j + 1], color)
            quadN(b[i][j], bn[i][j], b[i][j + 1], bn[i][j + 1], b[i + 1][j + 1], bn[i + 1][j + 1], b[i + 1][j], bn[i + 1][j], color)
        }
        // Close the edges, facing away from the panel's middle.
        val middle = w.at((u0 + u1) / 2, (v0 + v1) / 2)
        fun side(a: Vec3, b1: Vec3, c: Vec3, d: Vec3) {
            var n = ((c - a) cross (d - b1)).normalized()
            if (!n.isFinite() || n.length() < 0.5) return
            if ((n dot ((a + c) / 2.0 - middle)) < 0) n = n * -1.0
            quadN(a, n, b1, n, c, n, d, n, color)
        }
        for (i in 0 until us.size - 1) for (j in listOf(0, vs.size - 1)) side(t[i][j], t[i + 1][j], b[i + 1][j], b[i][j])
        for (j in 0 until vs.size - 1) for (i in listOf(0, us.size - 1)) side(t[i][j], t[i][j + 1], b[i][j + 1], b[i][j])
    }

    /** A movable surface cut from planform [w], hinged along its front edge at v = [v0]. */
    fun surface(
        kind: PartKind, w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, color: FloatArray,
        side: Double, swing: Vec3? = null, upward: Boolean = false,
    ): Part {
        val (pivot, axis) = w.hinge(u0, u1, v0, upward)
        // A hair's gap round it, so the cut shows as a dark line.
        val g = 0.004
        return Part(kind, mesh { panelOf(w, u0 + g, u1 - g, v0 + g, v1, color, nu = 4, nv = 3) }, pivot, axis, side, swingPivot = swing)
    }

    /** A spoiler: a thin plate lying on the top of [w], hinged at its front. */
    fun spoiler(w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, color: FloatArray, side: Double, swing: Vec3? = null): Part {
        fun p(u: Double, v: Double) = w.top(u, v) + w.up * 0.012
        val plate = Planform(p(u0, v0), p(u0, v1), p(u1, v0), p(u1, v1), 0.03, 0.03, w.up)
        return surface(PartKind.SPOILER, plate, 0.0, 1.0, 0.0, 1.0, color, side, swing)
    }

    // ---- Paint and small things on the skin ------------------------------------------------

    /** A painted quad lying on [w]'s upper (or lower) skin; corners are (u, v). */
    fun MeshBuilder.mark(w: Planform, a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>, d: Pair<Double, Double>, color: FloatArray, upper: Boolean = true, pieces: Int = 4) {
        val n = if (upper) w.up.normalized() else w.up.normalized() * -1.0
        fun p(q: Pair<Double, Double>) = (if (upper) w.top(q.first, q.second) else w.bottom(q.first, q.second)) + n * 0.015
        fun mix(p: Pair<Double, Double>, q: Pair<Double, Double>, t: Double) = Pair(p.first + (q.first - p.first) * t, p.second + (q.second - p.second) * t)
        for (k in 0 until pieces) {
            val s = k.toDouble() / pieces; val t = (k + 1.0) / pieces
            quadN(p(mix(a, b, s)), n, p(mix(a, b, t)), n, p(mix(d, c, t)), n, p(mix(d, c, s)), n, color)
        }
    }

    /** A painted line on [w] from ([u0], [v0]) to ([u1], [v1]), [width] metres wide. */
    fun MeshBuilder.line(w: Planform, u0: Double, v0: Double, u1: Double, v1: Double, width: Double, color: FloatArray, upper: Boolean = true) {
        val chord = (w.at(u0, 1.0) - w.at(u0, 0.0)).length()
        val span = (w.at(1.0, 0.5) - w.at(0.0, 0.5)).length()
        // Widened across its own direction, in u for a line that runs back and in v for one that runs out.
        val runsBack = abs(v1 - v0) * chord > abs(u1 - u0) * span
        val du = if (runsBack) width / 2 / span else 0.0
        val dv = if (runsBack) 0.0 else width / 2 / chord
        mark(w, Pair(u0 - du, v0 - dv), Pair(u1 - du, v1 - dv), Pair(u1 + du, v1 + dv), Pair(u0 + du, v0 + dv), color, upper, 6)
    }

    /** A patch lying on [b]'s skin between x [x0] > [x1] and angles [a0] < [a1] (degrees). */
    fun MeshBuilder.patch(b: Body, x0: Double, x1: Double, a0: Double, a1: Double, color: FloatArray, lift: Double = 0.012, skew: Double = 0.0) {
        val na = 4; val nx = kotlin.math.ceil((x0 - x1) / 1.2).toInt().coerceIn(1, 12)
        // [skew] slides the edge at a1 back, for windows with slanting posts.
        fun p(i: Int, j: Int): Pair<Vec3, Vec3> {
            val t = j.toDouble() / na
            val x = x0 + (x1 - x0) * i / nx - skew * t
            val a = Math.toRadians(a0 + (a1 - a0) * t)
            val n = b.normal(x, a)
            return Pair(b.point(x, a) + n * lift, n)
        }
        for (i in 0 until nx) for (j in 0 until na) {
            val (q0, n0) = p(i, j); val (q1, n1) = p(i, j + 1); val (q2, n2) = p(i + 1, j + 1); val (q3, n3) = p(i + 1, j)
            quadN(q0, n0, q1, n1, q2, n2, q3, n3, color)
        }
    }

    /** A window pane on [b] with a dark seal round it, as [patch]. */
    fun MeshBuilder.window(b: Body, x0: Double, x1: Double, a0: Double, a1: Double, skew: Double = 0.0, seal: Double = 0.05) {
        val r = b.at((x0 + x1) / 2).let { hypot(it[1], it[2]) / 1.4 }
        val da = Math.toDegrees(seal / r)
        patch(b, x0 + seal, x1 - seal, a0 - da, a1 + da, gasket, 0.010, skew)
        patch(b, x0, x1, a0, a1, pane, 0.022, skew)
    }

    /** A flat four-cornered pane or plate (corners in order), with a border [seal] wide behind it. */
    fun MeshBuilder.plate(corners: List<Vec3>, color: FloatArray, out: Vec3, seal: Double = 0.0, border: FloatArray = gasket) {
        val c = corners.fold(Vec3.ZERO) { s, p -> s + p } / corners.size.toDouble()
        fun fan(pts: List<Vec3>, col: FloatArray) {
            var n = ((pts[1] - pts[0]) cross (pts[2] - pts[0])).normalized()
            if ((n dot out) < 0) n = n * -1.0
            for (k in 1 until pts.size - 1) triN(pts[0], n, pts[k], n, pts[k + 1], n, col, col, col)
        }
        if (seal > 0) fan(corners.map { it + (it - c).normalized() * seal }, border)
        fan(corners.map { it + out * (if (seal > 0) 0.012 else 0.0) }, color)
    }

    fun MeshBuilder.navLight(at: Vec3, side: Double) {
        box(at, Vec3(0.12, 0.03, 0.035), if (side < 0) red else green)
    }

    /** Anti-collision strobes, drawn only while they flash. */
    fun strobes(vararg at: Vec3) = Part(PartKind.STROBES, mesh { for (p in at) box(p, Vec3(0.08, 0.06, 0.05), white) })

    /** A blade aerial or a small vane standing on the skin at [p]. */
    fun MeshBuilder.blade(p: Vec3, length: Double, height: Double, color: FloatArray, up: Vec3 = UP) {
        val w = Planform(p + Vec3(length / 2, 0.0, 0.0), p - Vec3(length / 2, 0.0, 0.0), p + Vec3(0.05 * length, 0.0, 0.0) + up * height, p - Vec3(0.45 * length, 0.0, 0.0) + up * height, 0.05, 0.03, (up cross Vec3.X).normalized())
        panelOf(w, 0.0, 1.0, 0.0, 1.0, color, 1, 3)
    }

    // ---- Engines --------------------------------------------------------------------------

    /**
     * A round exhaust ending at [n]: narrowing petals outside, a hollow pipe inside, and
     * [glowParts] gets the disc that lights up in afterburner.
     */
    fun MeshBuilder.jetPipe(n: Vec3, r: Double, length: Double, glowParts: MeshBuilder, base: Double = r * 1.18, petals: FloatArray = metal) {
        val seg = 18
        fun ring(x: Double, rad: Double) = (0 until seg).map { k -> val a = 2 * PI * k / seg; Vec3(n.x + x, n.y + rad * sin(a), n.z - rad * cos(a)) }
        val alternate = petals.shade(0.80f)
        stitch(listOf(ring(length, base), ring(length * 0.45, base * 0.98), ring(0.0, r))) { _, i -> if (i % 2 == 0) petals else alternate }
        stitch(listOf(ring(0.0, r), ring(0.0, r * 0.93)), (0 until seg).toSet()) { _, _ -> hot }
        // Seen from behind, the pipe's far end is its front: list it front first, facing in.
        stitch(listOf(ring(length * 0.95, r * 0.80), ring(length * 0.4, r * 0.88), ring(0.0, r * 0.93)), inward = true) { k, _ -> hot.shade(0.35f + 0.3f * k) }
        cap(ring(length * 0.95, r * 0.80), fanFace, BACK)
        glowParts.disc(n + Vec3(length * 0.5, 0.0, 0.0), r * 0.86, glow, glowRim)
        glowParts.disc(n + Vec3(0.02, 0.0, 0.0), r * 0.92, glowRim, floatArrayOf(1f, 0.4f, 0.1f, 0.1f))
    }

    // ---- Landing gear -----------------------------------------------------------------------

    /**
     * A landing-gear leg for [spec].gear[[i]], hanging from [topZ]: a strut, a sliding oleo
     * with its scissor link, a drag brace reaching [brace] forward (or back), and wheels of
     * radius [r] at [wheels] (x, y offsets from the axle's centre), or a skid. It turns by
     * [travel] about [axis] as it retracts.
     */
    fun gearLeg(
        spec: AircraftSpec, i: Int, topZ: Double, r: Double, wheels: List<Pair<Double, Double>>,
        kind: PartKind, axis: Vec3, travel: Double, strutR: Double = 0.1, brace: Double = 0.0, light: Boolean = false,
    ): Part {
        val p = spec.gear[i].position
        val side = if (p.y < -0.1) -1.0 else if (p.y > 0.1) 1.0 else 0.0
        val m = MeshBuilder()
        val pivot = Vec3(p.x, p.y, topZ)
        if (spec.gear[i].skid) {
            val inboard = Vec3(p.x + 0.8, p.y * 0.4, topZ)
            m.cylinder(inboard, Vec3(p.x, p.y, p.z - 0.12), strutR, strut)
            m.cylinder(Vec3(p.x - 0.1, p.y * 0.42, topZ), Vec3(p.x, p.y, p.z - 0.14), strutR * 0.6, strut, 8)
            m.box(Vec3(p.x - 0.1, p.y, p.z - 0.05), Vec3(0.75, 0.08, 0.04), metal)
            m.quad(Vec3(p.x + 0.65, p.y - 0.08, p.z - 0.09), Vec3(p.x + 0.65, p.y + 0.08, p.z - 0.09), Vec3(p.x + 0.85, p.y + 0.08, p.z - 0.22), Vec3(p.x + 0.85, p.y - 0.08, p.z - 0.22), metal)
            return Part(kind, m.build(), inboard, axis, side, i, travel)
        }
        val axle = Vec3(p.x, p.y, p.z - r)
        val oleoTop = topZ + 0.55 * (axle.z - topZ)
        m.cylinder(pivot, Vec3(p.x, p.y, oleoTop + 0.1), strutR, strut, 12)
        m.cylinder(Vec3(p.x, p.y, oleoTop - 0.02), Vec3(p.x, p.y, oleoTop + 0.12), strutR * 1.25, strut, 12)
        m.cylinder(Vec3(p.x, p.y, oleoTop), Vec3(p.x, p.y, axle.z), strutR * 0.7, chrome, 12)
        // The scissor link that stops the oleo turning.
        val knee = Vec3(p.x - strutR * 3.2, p.y, (oleoTop + axle.z) / 2 + 0.05)
        m.cylinder(Vec3(p.x - strutR, p.y, oleoTop + 0.05), knee, strutR * 0.3, strut, 6)
        m.cylinder(knee, Vec3(p.x - strutR * 0.6, p.y, axle.z - 0.05), strutR * 0.3, strut, 6)
        if (brace != 0.0) m.cylinder(Vec3(p.x, p.y, oleoTop), Vec3(p.x + brace, p.y, topZ), strutR * 0.45, strut, 8)
        val halfWidth = r * 0.30
        val xs = wheels.map { it.first }
        if (xs.max() - xs.min() > 0.1) {
            // A bogie beam joining the wheels fore and aft.
            m.box(Vec3(p.x + (xs.max() + xs.min()) / 2, p.y, axle.z), Vec3((xs.max() - xs.min()) / 2 + 0.1, 0.08, 0.08), strut)
        }
        for (dx in xs.distinct()) {
            val ys = wheels.filter { it.first == dx }.map { it.second }
            if (ys.max() - ys.min() > 0.1) m.cylinder(Vec3(p.x + dx, p.y + ys.min(), axle.z), Vec3(p.x + dx, p.y + ys.max(), axle.z), 0.06, strut, 8)
        }
        for ((dx, dy) in wheels) m.wheel(Vec3(axle.x + dx, axle.y + dy, axle.z), r, halfWidth)
        if (light) for (s in listOf(-1.0, 1.0)) m.box(Vec3(p.x + strutR + 0.04, p.y + s * 0.13, oleoTop - 0.1), Vec3(0.03, 0.08, 0.08), white)
        return Part(kind, m.build(), pivot, axis, side, i, travel)
    }

    /** A tyre with rounded shoulders, and a hub with a dark brake behind it. */
    fun MeshBuilder.wheel(c: Vec3, r: Double, halfWidth: Double) {
        val seg = 18
        fun ring(dy: Double, rad: Double) = (0 until seg).map { k -> val a = 2 * PI * k / seg; Vec3(c.x + rad * cos(a), c.y + dy, c.z + rad * sin(a)) }
        stitch(listOf(ring(-halfWidth, r * 0.72), ring(-halfWidth, r * 0.88), ring(-halfWidth * 0.55, r), ring(halfWidth * 0.55, r), ring(halfWidth, r * 0.88), ring(halfWidth, r * 0.72))) { _, _ -> tyre }
        for (s in listOf(-1.0, 1.0)) {
            cap(ring(s * halfWidth * 0.75, r * 0.72), hub.shade(0.45f), Vec3(0.0, s, 0.0))
            cylinder(c + Vec3(0.0, s * halfWidth * 0.5, 0.0), c + Vec3(0.0, s * halfWidth * 0.95, 0.0), r * 0.52, hub, 12)
            cylinder(c + Vec3(0.0, s * halfWidth * 0.9, 0.0), c + Vec3(0.0, s * halfWidth * 1.1, 0.0), r * 0.16, strut, 8)
        }
    }

    fun pair(dy: Double) = listOf(0.0 to -dy, 0.0 to dy)
    fun bogie(dx: Double, dy: Double) = listOf(-dx to -dy, -dx to dy, dx to -dy, dx to dy)

    /** A dark gear bay painted on the belly: a gear part, so it is there only while the gear is out. */
    fun gearBay(kind: PartKind, paint: MeshBuilder.() -> Unit) = Part(kind, mesh(paint))

    /**
     * A gear door, modelled shut: hinged along [a]-[b] and reaching [across] to its free
     * edge. It swings down by [openDeg] about that line when the gear is out.
     */
    fun door(kind: PartKind, a: Vec3, b: Vec3, across: Vec3, side: Double, color: FloatArray, openDeg: Double = 88.0): Part {
        val down = Vec3(0.0, 0.0, 1.0)
        // Sunk a little into the skin, so a shut door never shows its lining past the hull.
        val corners = listOf(a, b, b + across, a + across).map { it - down * 0.05 }
        return Part(kind, mesh {
            plate(corners, color, down)
            plate(corners.map { it - down * 0.03 }, bayPaint, UP)
        }, (a + b) / 2.0, (b - a).normalized().let { if (it.x < 0) it * -1.0 else it }, side, travel = sign(across.y) * Math.toRadians(openDeg))
    }

    // ---- Cockpit ----------------------------------------------------------------------------

    /**
     * The inside of the cockpit, for the cockpit view, in front of the eye [e]: glare shield,
     * an instrument panel with displays, side consoles and the window frame.
     */
    fun cockpit(e: Vec3, halfWidth: Double = 0.42, frame: Boolean = true): Part {
        val m = MeshBuilder()
        val panel = rgb(0.10f, 0.10f, 0.11f, 0.1f)
        // The glare shield is about 14 degrees below the eye line, and the tops of the displays
        // show under its lip along the bottom of the 50-degree view.
        val gx = e.x + 1.08
        val gz = e.z + 0.30
        val near = gx - 0.2
        m.box(Vec3(gx, e.y, gz), Vec3(0.20, halfWidth, 0.015), panel)
        m.quad(Vec3(near, e.y - halfWidth, gz), Vec3(near, e.y + halfWidth, gz),
            Vec3(near + 0.03, e.y + halfWidth, gz + 0.5), Vec3(near + 0.03, e.y - halfWidth, gz + 0.5), panel)
        // A dark shelf in front of the panel, so the hull never shows through the floor.
        m.quad(Vec3(near, e.y - halfWidth, gz + 0.115), Vec3(near, e.y + halfWidth, gz + 0.115),
            Vec3(e.x + 0.1, e.y + halfWidth, gz + 0.115), Vec3(e.x + 0.1, e.y - halfWidth, gz + 0.115), panel)
        val n = (halfWidth / 0.14).toInt().coerceIn(3, 6)
        val pitch = 2 * halfWidth / n
        for (k in 0 until n) {
            val y = e.y - halfWidth + (k + 0.5) * pitch
            fun face(y0: Double, y1: Double, z0: Double, z1: Double, lift: Double, color: FloatArray) {
                val x = near - lift
                m.quad(Vec3(x, y + y0 * pitch, gz + z0), Vec3(x, y + y1 * pitch, gz + z0), Vec3(x, y + y1 * pitch, gz + z1), Vec3(x, y + y0 * pitch, gz + z1), color)
            }
            face(-0.44, 0.44, 0.022, 0.112, 0.002, rgb(0.20f, 0.21f, 0.22f, 0.1f))
            face(-0.40, 0.40, 0.027, 0.107, 0.004, rgb(0.02f, 0.07f, 0.07f, -1f))
            val lit = rgb(0.25f, 0.75f, 0.42f, -1f)
            when (k % 3) {
                0 -> for (j in 0..3) face(-0.32, -0.05 + 0.09 * ((j * 7) % 4), 0.036 + 0.017 * j, 0.040 + 0.017 * j, 0.006, lit)
                1 -> {   // an attitude display: sky over ground
                    face(-0.34, 0.34, 0.033, 0.067, 0.006, rgb(0.12f, 0.33f, 0.52f, -1f))
                    face(-0.34, 0.34, 0.067, 0.101, 0.006, rgb(0.33f, 0.22f, 0.12f, -1f))
                    face(-0.16, 0.16, 0.0655, 0.0685, 0.008, rgb(0.95f, 0.85f, 0.35f, -1f))
                }
                else -> for (j in 0..4) face(-0.30 + 0.13 * j, -0.23 + 0.13 * j, 0.090 - 0.010 * ((j * 5) % 6), 0.100, 0.006, if (j == 3) rgb(0.95f, 0.65f, 0.2f, -1f) else lit)
            }
        }
        for (s in listOf(-1.0, 1.0)) m.box(Vec3(e.x - 0.1, e.y + s * (halfWidth + 0.05), e.z + 0.45), Vec3(0.7, 0.07, 0.05), panel)
        if (frame) {
            // Window posts either side of the windscreen, and the bar along its top.
            val post = rgb(0.16f, 0.17f, 0.18f, 0.1f)
            for (s in listOf(-1.0, 1.0)) {
                m.cylinder(Vec3(gx + 0.25, e.y + s * halfWidth * 1.0, gz + 0.32), Vec3(gx - 0.35, e.y + s * halfWidth * 1.3, e.z - 0.42), 0.025, post, 6)
            }
            m.cylinder(Vec3(gx - 0.35, e.y - halfWidth * 1.3, e.z - 0.42), Vec3(gx - 0.35, e.y + halfWidth * 1.3, e.z - 0.42), 0.025, post, 6)
        }
        return Part(PartKind.COCKPIT, m.build())
    }

    // ---- Shading worked out once ---------------------------------------------------------------

    /** Paint that soot settles on: skin, but not glass, lights, tyres or bare metal. */
    private fun isSkin(gloss: Float) = gloss > 0.25f && gloss < 0.35f

    /**
     * Works out, once when the model is built, how much of the sky each point of the skin can
     * see past the rest of the aircraft, and darkens its paint to match: wing roots, the
     * foot of a fin, the gap between nacelles. Then dirties the skin round the exhausts at
     * [soot] (point, radius). Costs nothing per frame.
     *
     * The aircraft is filled into a coarse grid of cells and each point looks out through it
     * in a few directions; landing gear is left out, because it moves.
     */
    fun shaded(parts: List<Part>, soot: List<Pair<Vec3, Double>> = emptyList()): List<Part> {
        val moving = setOf(PartKind.NOSE_GEAR, PartKind.MAIN_GEAR, PartKind.NOSE_DOOR, PartKind.MAIN_DOOR)
        val unlit = setOf(PartKind.STROBES, PartKind.NOZZLE_GLOW, PartKind.COCKPIT, PartKind.CANOPY)
        val solid = parts.filter { it.kind !in moving && it.kind !in unlit }
        val reach = solid.maxOf { p -> (p.mesh.indices step 10).maxOf { maxOf(abs(p.mesh[it]), abs(p.mesh[it + 1])) } } + 1f
        val high = 14f
        val cell = (reach / 72f).coerceAtLeast(0.10f)
        val n = (2 * reach / cell).toInt() + 1; val nz = (2 * high / cell).toInt() + 1
        val filled = java.util.BitSet(n * n * nz)
        fun index(x: Float, y: Float, z: Float): Int {
            val i = ((x + reach) / cell).toInt(); val j = ((y + reach) / cell).toInt(); val k = ((z + high) / cell).toInt()
            return if (i < 0 || j < 0 || k < 0 || i >= n || j >= n || k >= nz) -1 else (i * n + j) * nz + k
        }
        for (p in solid) for (t in p.mesh.indices step 30) {
            val m = p.mesh
            fun edge(a: Int, b: Int) = sqrt((0..2).sumOf { ((m[t + a * 10 + it] - m[t + b * 10 + it]).toDouble()).pow(2) })
            val steps = kotlin.math.ceil(maxOf(edge(0, 1), edge(1, 2), edge(0, 2)) / (cell * 0.7)).toInt().coerceIn(1, 200)
            for (a in 0..steps) for (b in 0..steps - a) {
                val u = a.toFloat() / steps; val v = b.toFloat() / steps; val w = 1 - u - v
                fun c(k: Int) = m[t + k] * w + m[t + 10 + k] * u + m[t + 20 + k] * v
                val at = index(c(0), c(1), c(2))
                if (at >= 0) filled.set(at)
            }
        }
        // Directions spread evenly over a sphere; each point uses those on its own side.
        val rays = (0 until 40).map { k ->
            val z = 1 - (2 * k + 1) / 40.0; val r = sqrt(1 - z * z); val a = k * 2.39996
            floatArrayOf((r * cos(a)).toFloat(), (r * sin(a)).toFloat(), z.toFloat())
        }
        val known = HashMap<Long, Float>()
        fun openness(m: FloatArray, i: Int): Float {
            val x = m[i]; val y = m[i + 1]; val z = m[i + 2]; val nx = m[i + 3]; val ny = m[i + 4]; val nzz = m[i + 5]
            fun q(v: Float, s: Float) = ((v * s).toInt() and 0xfff).toLong()
            val key = q(x, 20f) or (q(y, 20f) shl 12) or (q(z, 20f) shl 24) or (q(nx, 3f) shl 36) or (q(ny, 3f) shl 45) or (q(nzz, 3f) shl 54)
            return known.getOrPut(key) {
                var open = 0f; var all = 0f
                for (d in rays) {
                    val facing = d[0] * nx + d[1] * ny + d[2] * nzz
                    if (facing < 0.15f) continue
                    all += facing
                    var blocked = 0f
                    var s = 0
                    while (s < 9) {
                        val far = cell * (0.6f + 1.15f * s)
                        val at = index(x + nx * cell * 1.6f + d[0] * far, y + ny * cell * 1.6f + d[1] * far, z + nzz * cell * 1.6f + d[2] * far)
                        if (at >= 0 && filled.get(at)) { blocked = 1f - 0.07f * s; break }
                        s++
                    }
                    open += facing * (1 - blocked)
                }
                open / all
            }
        }
        for (p in parts) {
            if (p.kind in unlit) continue
            val m = p.mesh
            for (i in m.indices step 10) {
                val gloss = m[i + 9]
                if (gloss < 0f || gloss > 0.95f) continue
                var f = if (p.kind in moving) 0.92f else 0.42f + 0.58f * openness(m, i).pow(0.8f)
                if (isSkin(gloss)) for ((c, r) in soot) {
                    val along = m[i] - c.x
                    val off = hypot(m[i + 1] - c.y, m[i + 2] - c.z)
                    val near = (1 - (off / (r * 2.2)).coerceIn(0.0, 1.0)) * (1 - (abs(along) / (r * 5.0)).coerceIn(0.0, 1.0))
                    f *= (1 - 0.45 * near).toFloat()
                }
                for (k in 6..8) m[i + k] *= f
            }
        }
        return parts
    }
}
