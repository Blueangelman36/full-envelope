package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.FlightSim
import jetsim.physics.Terrain
import jetsim.physics.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Triangles with per-vertex normal and colour: 10 floats a vertex (position, normal,
 * colour with gloss in the fourth channel; see Shaders.LIT_FS).
 */
class MeshBuilder {
    private var data = FloatArray(4096)
    private var size = 0

    private fun put(v: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    fun vertex(p: Vec3, n: Vec3, c: FloatArray) {
        put(p.x.toFloat()); put(p.y.toFloat()); put(p.z.toFloat())
        put(n.x.toFloat()); put(n.y.toFloat()); put(n.z.toFloat())
        put(c[0]); put(c[1]); put(c[2]); put(c[3])
    }

    /** A flat-shaded triangle. */
    fun tri(a: Vec3, b: Vec3, c: Vec3, color: FloatArray) {
        val n = ((b - a) cross (c - a)).normalized()
        if (!n.isFinite() || n.length() < 0.5) return
        vertex(a, n, color); vertex(b, n, color); vertex(c, n, color)
    }

    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, color: FloatArray) {
        tri(a, b, c, color)
        tri(a, c, d, color)
    }

    /** A smooth-shaded quad: each corner has its own normal. */
    fun quadN(a: Vec3, na: Vec3, b: Vec3, nb: Vec3, c: Vec3, nc: Vec3, d: Vec3, nd: Vec3, color: FloatArray) {
        triN(a, na, b, nb, c, nc, color)
        triN(a, na, c, nc, d, nd, color)
    }

    /**
     * A smooth-shaded triangle, wound to agree with its normals. The lit shader turns the
     * normal round on a back face, so a mirrored panel wound the other way was lit from
     * underneath: the right half of every aircraft was dark until 2026-12-22.
     */
    private fun triN(a: Vec3, na: Vec3, b: Vec3, nb: Vec3, c: Vec3, nc: Vec3, color: FloatArray) {
        val backwards = (((b - a) cross (c - a)) dot (na + nb + nc)) < 0
        vertex(a, na, color)
        if (backwards) { vertex(c, nc, color); vertex(b, nb, color) } else { vertex(b, nb, color); vertex(c, nc, color) }
    }

    /** A round disc facing back along -x, shading from [middle] to [rim]. */
    fun disc(center: Vec3, radius: Double, middle: FloatArray, rim: FloatArray, segments: Int = 14) {
        val back = Vec3(-1.0, 0.0, 0.0)
        fun p(i: Int): Vec3 { val a = 2 * PI * i / segments; return center + Vec3(0.0, radius * cos(a), radius * sin(a)) }
        for (i in 0 until segments) { vertex(center, back, middle); vertex(p(i + 1), back, rim); vertex(p(i), back, rim) }
    }

    /** Axis-aligned box in the mesh's own frame. */
    fun box(center: Vec3, half: Vec3, color: FloatArray) {
        fun p(sx: Int, sy: Int, sz: Int) = Vec3(center.x + sx * half.x, center.y + sy * half.y, center.z + sz * half.z)
        quad(p(1, -1, -1), p(1, 1, -1), p(1, 1, 1), p(1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1), color)
        quad(p(-1, 1, -1), p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), color)
        quad(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1), p(1, -1, -1), color)
        quad(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1), color)
    }

    /** A cone-roofed tree standing on [base] (z down). */
    fun tree(base: Vec3, radius: Double, height: Double, color: FloatArray) {
        val top = base + Vec3(0.0, 0.0, -height)
        val ring = (0 until 6).map { k ->
            val a = 2 * PI * k / 6
            base + Vec3(radius * cos(a), radius * sin(a), -height * 0.25)
        }
        for (i in 0 until 6) tri(ring[i], ring[(i + 1) % 6], top, color)
        for (i in 0 until 6) tri(ring[(i + 1) % 6], ring[i], base, color.shade(0.7f))
    }

    /** A smooth cylinder from [a] to [b], capped. */
    fun cylinder(a: Vec3, b: Vec3, r: Double, color: FloatArray, segments: Int = 10, cap: FloatArray = color) {
        val axis = (b - a).normalized()
        val ref = if (abs(axis.z) < 0.9) Vec3.Z else Vec3.X
        val u = (axis cross ref).normalized()
        val v = axis cross u
        fun dir(k: Int): Vec3 {
            val t = 2 * PI * k / segments
            return u * cos(t) + v * sin(t)
        }
        for (k in 0 until segments) {
            val d0 = dir(k); val d1 = dir(k + 1)
            quadN(a + d0 * r, d0, b + d0 * r, d0, b + d1 * r, d1, a + d1 * r, d1, color)
            tri(b, b + d1 * r, b + d0 * r, cap)
            tri(a, a + d0 * r, a + d1 * r, cap)
        }
    }

    /** A smooth sphere. */
    fun sphere(c: Vec3, r: Double, color: FloatArray, stacks: Int = 8, slices: Int = 12) {
        fun p(i: Int, j: Int): Vec3 {
            val th = PI * i / stacks
            val ph = 2 * PI * j / slices
            return Vec3(sin(th) * cos(ph), sin(th) * sin(ph), cos(th))
        }
        for (i in 0 until stacks) for (j in 0 until slices) {
            val a = p(i, j); val b = p(i + 1, j); val d = p(i + 1, j + 1); val e = p(i, j + 1)
            quadN(c + a * r, a, c + b * r, b, c + d * r, d, c + e * r, e, color)
        }
    }

    /**
     * A thin lifting surface patch: base points [f] (u spanwise, v chordwise, 0..1),
     * thickened along [up] by [thick] (half thickness), with smooth normals, and closed
     * around its four edges. Used for wings, flaps, fins and tailplanes.
     */
    fun panel(
        f: (Double, Double) -> Vec3,
        thick: (Double, Double) -> Double,
        up: Vec3,
        u0: Double, u1: Double, v0: Double, v1: Double,
        color: FloatArray,
        nu: Int = 6, nv: Int = 6,
    ) {
        fun top(u: Double, v: Double) = f(u, v) + up * thick(u, v)
        fun bot(u: Double, v: Double) = f(u, v) - up * (thick(u, v) * 0.75)
        fun normal(s: (Double, Double) -> Vec3, u: Double, v: Double, outward: Vec3): Vec3 {
            val e = 1e-3
            val du = s(u + e, v) - s(u - e, v)
            val dv = s(u, (v + e).coerceAtMost(1.0)) - s(u, (v - e).coerceAtLeast(0.0))
            var n = (du cross dv).normalized()
            if (!n.isFinite() || n.length() < 0.5) n = outward
            return if ((n dot outward) < 0) n * -1.0 else n
        }
        val upN = up.normalized()
        val down = upN * -1.0
        for (i in 0 until nu) for (j in 0 until nv) {
            val ua = u0 + (u1 - u0) * i / nu; val ub = u0 + (u1 - u0) * (i + 1) / nu
            val va = v0 + (v1 - v0) * j / nv; val vb = v0 + (v1 - v0) * (j + 1) / nv
            quadN(
                top(ua, va), normal(::top, ua, va, upN), top(ub, va), normal(::top, ub, va, upN),
                top(ub, vb), normal(::top, ub, vb, upN), top(ua, vb), normal(::top, ua, vb, upN), color,
            )
            quadN(
                bot(ua, va), normal(::bot, ua, va, down), bot(ua, vb), normal(::bot, ua, vb, down),
                bot(ub, vb), normal(::bot, ub, vb, down), bot(ub, va), normal(::bot, ub, va, down), color,
            )
        }
        // Close the edges.
        for (i in 0 until nu) {
            val ua = u0 + (u1 - u0) * i / nu; val ub = u0 + (u1 - u0) * (i + 1) / nu
            for (v in listOf(v0, v1)) quad(top(ua, v), top(ub, v), bot(ub, v), bot(ua, v), color)
        }
        for (j in 0 until nv) {
            val va = v0 + (v1 - v0) * j / nv; val vb = v0 + (v1 - v0) * (j + 1) / nv
            for (u in listOf(u0, u1)) quad(top(u, va), top(u, vb), bot(u, vb), bot(u, va), color)
        }
    }

    fun build(): FloatArray = data.copyOf(size)
}

/** Colour with gloss (0 matt .. 1 glass; below 0 = a light, unlit). */
fun rgb(r: Float, g: Float, b: Float, gloss: Float = 0.08f) = floatArrayOf(r, g, b, gloss)

fun FloatArray.shade(f: Float) = floatArrayOf(this[0] * f, this[1] * f, this[2] * f, this[3])

/** Which way a part of the aircraft moves, and what moves it; see SceneRenderer.partAngle. */
enum class PartKind {
    BODY, CANOPY, PILOT, COCKPIT,
    /** The fuselage around and ahead of the cockpit: left out in the cockpit view, where the camera is inside it. */
    NOSE,
    STAB, FLAPERON, AILERON, LEADING_EDGE_FLAP, RUDDER, SPEED_BRAKE,
    FLAP, ELEVON, ELEVATOR, SPOILER, DRAG_RUDDER_UPPER, DRAG_RUDDER_LOWER,
    NOSE_GEAR, MAIN_GEAR, NOSE_DOOR, MAIN_DOOR,
    STROBES, NOZZLE_GLOW,
}

/**
 * A piece of the aircraft model that moves as one: it rotates by an angle about [axis]
 * through [pivot] (body frame). [side] is -1 left, +1 right, 0 centre; [leg] is the
 * landing-gear leg it belongs to, for strut travel. [travel] is how far a gear leg or
 * door turns when fully up (radians). A part on a swing wing also turns about
 * [swingPivot] (about +z, by side x the sweep) before its own hinge.
 */
class Part(
    val kind: PartKind,
    val mesh: FloatArray,
    val pivot: Vec3 = Vec3.ZERO,
    val axis: Vec3 = Vec3.Y,
    val side: Double = 0.0,
    val leg: Int = -1,
    val travel: Double = 0.0,
    val swingPivot: Vec3? = null,
)

object Meshes {
    private val skin = rgb(0.50f, 0.53f, 0.56f, 0.30f)       // gloss 0.30: gets panel lines
    private val skinDark = rgb(0.44f, 0.47f, 0.50f, 0.30f)
    private val edge = rgb(0.36f, 0.38f, 0.41f, 0.20f)       // radar-absorbent edges
    private val canopyGlass = rgb(0.62f, 0.48f, 0.16f, 1.0f)
    private val intake = rgb(0.05f, 0.05f, 0.06f, 0.05f)
    private val metal = rgb(0.30f, 0.29f, 0.29f, 0.55f)
    private val hot = rgb(0.20f, 0.17f, 0.16f, 0.40f)
    private val tyre = rgb(0.06f, 0.06f, 0.06f, 0.05f)
    private val hub = rgb(0.62f, 0.63f, 0.64f, 0.45f)
    private val strut = rgb(0.75f, 0.76f, 0.78f, 0.60f)
    private val chrome = rgb(0.85f, 0.86f, 0.88f, 0.85f)
    private val bay = rgb(0.16f, 0.17f, 0.17f, 0.05f)
    private val white = rgb(0.92f, 0.92f, 0.90f, -1f)

    /** Where each all-moving tailplane pivots (body frame); the renderer rotates them about y. */
    fun stabPivot(side: Double) = Vec3(-8.3, side * 1.7, 0.15)

    // Fuselage: x, half width at the chine, height of the spine above the datum, depth of the belly below.
    private val stations = listOf(
        doubleArrayOf(9.0, 0.24, 0.19, 0.16),
        doubleArrayOf(8.0, 0.48, 0.37, 0.30),
        doubleArrayOf(7.0, 0.70, 0.54, 0.42),
        doubleArrayOf(6.0, 0.90, 0.67, 0.52),
        doubleArrayOf(5.0, 1.10, 0.75, 0.60),
        doubleArrayOf(4.0, 1.30, 0.79, 0.66),
        doubleArrayOf(3.3, 1.92, 0.79, 0.72),   // intake lips
        doubleArrayOf(2.0, 2.00, 0.78, 0.80),
        doubleArrayOf(0.5, 2.10, 0.76, 0.84),
        doubleArrayOf(-1.5, 2.18, 0.74, 0.84),
        doubleArrayOf(-3.5, 2.18, 0.72, 0.82),
        doubleArrayOf(-5.5, 2.05, 0.68, 0.74),
        doubleArrayOf(-7.0, 1.85, 0.60, 0.64),
        doubleArrayOf(-8.5, 1.60, 0.52, 0.54),
        doubleArrayOf(-9.6, 1.45, 0.44, 0.46),
    )

    /** The fuselage station values at [x], interpolated. */
    private fun stationAt(x: Double): DoubleArray {
        val s = stations
        if (x >= s.first()[0]) return s.first()
        if (x <= s.last()[0]) return s.last()
        for (i in 0 until s.size - 1) {
            val a = s[i]; val b = s[i + 1]
            if (x <= a[0] && x >= b[0]) {
                val t = (a[0] - x) / (a[0] - b[0])
                return DoubleArray(4) { k -> a[k] + (b[k] - a[k]) * t }
            }
        }
        return s.last()
    }

    /** Height of the belly (z, down positive) at [x], [y]: flat in the middle, sloping up to the side. */
    private fun bellyZ(x: Double, y: Double): Double {
        val s = stationAt(x)
        val t = (abs(y) / (0.80 * s[1])).coerceIn(0.0, 1.0)
        return s[3] + (0.68 * s[3] - s[3]) * t
    }

    /** The cross-section at a station, right side first, and which points are sharp edges. */
    private fun section(s: DoubleArray): List<Vec3> {
        val x = s[0]; val hw = s[1]; val top = s[2]; val bot = s[3]
        return listOf(
            Vec3(x, 0.0, -top),
            Vec3(x, 0.5 * hw, -0.92 * top),
            Vec3(x, 0.86 * hw, -0.52 * top),
            Vec3(x, hw, 0.05),
            Vec3(x, 0.80 * hw, 0.68 * bot),
            Vec3(x, 0.0, bot),
            Vec3(x, -0.80 * hw, 0.68 * bot),
            Vec3(x, -hw, 0.05),
            Vec3(x, -0.86 * hw, -0.52 * top),
            Vec3(x, -0.5 * hw, -0.92 * top),
        )
    }
    private val crease = booleanArrayOf(false, false, false, true, true, false, true, true, false, false)

    /**
     * Lofts rings of points into a smooth skin: normals are averaged across neighbouring
     * faces except at [creases], which stay sharp (the chines).
     */
    private fun loft(m: MeshBuilder, rings: List<List<Vec3>>, creases: BooleanArray, color: (Int, Int) -> FloatArray) {
        val nr = rings.size
        val np = rings[0].size
        val fn = Array(nr - 1) { r ->
            Array(np) { i ->
                val a = rings[r][i]; val b = rings[r][(i + 1) % np]; val c = rings[r + 1][i]
                var n = ((c - a) cross (b - a)).normalized()
                if (!n.isFinite() || n.length() < 0.5) n = Vec3.Z
                val centre = Vec3((a.x + c.x) / 2, 0.0, 0.0)
                val mid = (a + b + c) / 3.0
                if ((n dot (mid - centre)) < 0) n = n * -1.0
                n
            }
        }
        fun vn(r: Int, i: Int, face: Int): Vec3 {
            var sum = Vec3.ZERO
            for (rr in listOf(r - 1, r)) {
                if (rr < 0 || rr >= nr - 1) continue
                if (creases[i]) sum += fn[rr][face]
                else { sum += fn[rr][(i - 1 + np) % np]; sum += fn[rr][i] }
            }
            return sum.normalized()
        }
        for (r in 0 until nr - 1) for (i in 0 until np) {
            val j = (i + 1) % np
            m.quadN(
                rings[r][i], vn(r, i, i), rings[r][j], vn(r, j, i),
                rings[r + 1][j], vn(r + 1, j, i), rings[r + 1][i], vn(r + 1, i, i),
                color(r, i),
            )
        }
    }

    // ---- Wings, fins and tailplanes as functions of (u spanwise, v chordwise) -------------

    internal fun airfoil(v: Double) = 2.6 * sqrt(v.coerceIn(0.0, 1.0)) * (1 - v.coerceIn(0.0, 1.0))

    internal fun lerp(a: Vec3, b: Vec3, t: Double) = a + (b - a) * t

    internal class Planform(val rootLe: Vec3, val rootTe: Vec3, val tipLe: Vec3, val tipTe: Vec3, val tRoot: Double, val tTip: Double, val up: Vec3) {
        fun at(u: Double, v: Double) = lerp(lerp(rootLe, tipLe, u), lerp(rootTe, tipTe, u), v)
        fun thick(u: Double, v: Double) = (tRoot + (tTip - tRoot) * u) / 2 * airfoil(v)
        /**
         * A hinge along constant v, from u0 to u1. Its axis is turned to point right (+y), or
         * up (-z) for a fin, so one angle moves both sides' surfaces the same way.
         */
        fun hinge(u0: Double, u1: Double, v: Double, upward: Boolean = false): Pair<Vec3, Vec3> {
            val a = at(u0, v); val b = at(u1, v)
            var axis = (b - a).normalized()
            if (if (upward) axis.z > 0 else axis.y < 0) axis = axis * -1.0
            return Pair(a, axis)
        }
    }

    private fun wing(side: Double) = Planform(
        Vec3(2.6, side * 1.95, 0.05), Vec3(-6.6, side * 2.15, 0.05),
        Vec3(-2.9, side * 6.8, 0.12), Vec3(-5.2, side * 6.8, 0.12),
        0.42, 0.10, Vec3(0.0, 0.0, -1.0),
    )

    private val finCant = Math.toRadians(27.0)
    private fun fin(side: Double): Planform {
        val cant = Vec3(0.0, side * sin(finCant), -cos(finCant))
        val outward = Vec3(0.0, side * cos(finCant), side * sin(finCant))
        val root = Vec3(0.0, side * 1.55, -0.5)
        return Planform(
            root + Vec3(-4.9, 0.0, 0.0), root + Vec3(-8.9, 0.0, 0.0),
            root + Vec3(-7.6, 0.0, 0.0) + cant * 3.1, root + Vec3(-9.4, 0.0, 0.0) + cant * 3.1,
            0.28, 0.08, outward,
        )
    }

    private fun stabPlan(side: Double) = Planform(
        Vec3(-6.9, side * 1.7, 0.15), Vec3(-9.8, side * 1.7, 0.15),
        Vec3(-8.9, side * 4.4, 0.15), Vec3(-10.1, side * 4.4, 0.15),
        0.24, 0.06, Vec3(0.0, 0.0, -1.0),
    )

    internal fun MeshBuilder.panelOf(p: Planform, u0: Double, u1: Double, v0: Double, v1: Double, color: FloatArray, nu: Int = 6, nv: Int = 5) =
        panel(p::at, p::thick, p.up, u0, u1, v0, v1, color, nu, nv)

    /** Wing control surfaces: where they are on the planform (u0, u1, v0, v1). */
    private const val LEF_V = 0.11
    private const val TE_V = 0.80
    private const val FLAPERON_U0 = 0.04
    private const val FLAPERON_U1 = 0.50
    private const val AILERON_U1 = 0.92
    private const val RUDDER_U0 = 0.08
    private const val RUDDER_U1 = 0.78
    private const val RUDDER_V = 0.72

    /**
     * An original twin-tail stealth fighter in the body frame (x forward, y right, z down),
     * as separate parts so flaps, rudders, tailplanes, speed brake, gear and doors can move.
     * Fuselage smooth-shaded with sharp chines; caret intakes; thin, airfoil-section wings.
     */
    fun fighterParts(spec: AircraftSpec): List<Part> {
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()

        // Fuselage
        val rings = stations.map(::section)
        val rnd = Random(22)
        val tones = Array(rings.size) { FloatArray(10) { 0.98f + rnd.nextFloat() * 0.04f } }
        loft(body, rings, crease) { r, i ->
            // The forward-facing step where the fuselage widens is the intake mouth.
            val mouth = r == 5 && (i == 2 || i == 3 || i == 6 || i == 7)
            if (mouth) intake else skin.shade(tones[r][i])
        }
        val tip = Vec3(9.8, 0.0, 0.03)
        val first = rings.first()
        for (i in first.indices) body.tri(tip, first[(i + 1) % first.size], first[i], edge)
        val last = rings.last()
        val tail = Vec3(-9.6, 0.0, 0.0)
        for (i in last.indices) body.tri(tail, last[i], last[(i + 1) % last.size], metal)

        // Intake ducts: dark inside the mouths.
        for (side in listOf(-1.0, 1.0)) {
            body.quad(
                Vec3(3.25, side * 1.32, -0.40), Vec3(3.25, side * 1.86, -0.38),
                Vec3(3.25, side * 1.84, 0.46), Vec3(3.25, side * 1.30, 0.45), intake,
            )
            // Nozzles: two flat, rectangular two-dimensional nozzles.
            val c = Vec3(-9.75, side * 0.74, 0.0)
            body.box(c, Vec3(0.55, 0.50, 0.36), hot)
            body.box(c + Vec3(-0.56, 0.0, 0.0), Vec3(0.02, 0.40, 0.27), intake)
            body.box(c + Vec3(0.0, 0.0, -0.37), Vec3(0.5, 0.48, 0.015), metal)
            body.box(c + Vec3(0.0, 0.0, 0.37), Vec3(0.5, 0.48, 0.015), metal)
        }

        // Wings, with the control surfaces cut out of them.
        for (side in listOf(-1.0, 1.0)) {
            val w = wing(side)
            body.panelOf(w, 0.0, 1.0, LEF_V, TE_V, skin, nu = 8, nv = 6)
            body.panelOf(w, 0.0, FLAPERON_U0, 0.0, LEF_V, edge, nu = 1, nv = 2)
            body.panelOf(w, 1 - FLAPERON_U0, 1.0, 0.0, LEF_V, edge, nu = 1, nv = 2)
            body.panelOf(w, 0.0, FLAPERON_U0, TE_V, 1.0, skin, nu = 1, nv = 2)
            body.panelOf(w, AILERON_U1, 1.0, TE_V, 1.0, skin, nu = 1, nv = 2)

            val (lefPivot, lefAxis) = w.hinge(FLAPERON_U0, 1 - FLAPERON_U0, LEF_V)
            parts += Part(PartKind.LEADING_EDGE_FLAP, MeshBuilder().apply { panelOf(w, FLAPERON_U0, 1 - FLAPERON_U0, 0.0, LEF_V, edge, nu = 8, nv = 2) }.build(), lefPivot, lefAxis, side)
            val (fPivot, fAxis) = w.hinge(FLAPERON_U0, FLAPERON_U1, TE_V)
            parts += Part(PartKind.FLAPERON, MeshBuilder().apply { panelOf(w, FLAPERON_U0, FLAPERON_U1, TE_V, 1.0, skinDark, nu = 4, nv = 3) }.build(), fPivot, fAxis, side)
            val (aPivot, aAxis) = w.hinge(FLAPERON_U1, AILERON_U1, TE_V)
            parts += Part(PartKind.AILERON, MeshBuilder().apply { panelOf(w, FLAPERON_U1, AILERON_U1, TE_V, 1.0, skinDark, nu = 4, nv = 3) }.build(), aPivot, aAxis, side)

            // Fins with rudders
            val f = fin(side)
            body.panelOf(f, 0.0, 1.0, 0.0, RUDDER_V, skin, nu = 6, nv = 6)
            body.panelOf(f, 0.0, RUDDER_U0, RUDDER_V, 1.0, skin, nu = 1, nv = 2)
            body.panelOf(f, RUDDER_U1, 1.0, RUDDER_V, 1.0, skin, nu = 2, nv = 2)
            val (rPivot, rAxis) = f.hinge(RUDDER_U0, RUDDER_U1, RUDDER_V, upward = true)
            parts += Part(PartKind.RUDDER, MeshBuilder().apply { panelOf(f, RUDDER_U0, RUDDER_U1, RUDDER_V, 1.0, skinDark, nu = 4, nv = 3) }.build(), rPivot, rAxis, side)

            // All-moving tailplanes
            val st = stabPlan(side)
            parts += Part(PartKind.STAB, MeshBuilder().apply { panelOf(st, 0.0, 1.0, 0.0, 1.0, skinDark, nu = 5, nv = 6) }.build(), stabPivot(side), Vec3.Y, side)

            // Navigation lights: red on the left wingtip, green on the right.
            val lightColor = if (side < 0) rgb(1.0f, 0.12f, 0.08f, -1f) else rgb(0.15f, 1.0f, 0.3f, -1f)
            body.box(w.at(1.0, 0.45) + Vec3(0.0, side * 0.03, 0.0), Vec3(0.10, 0.03, 0.04), lightColor)
        }
        body.box(Vec3(-10.32, 0.0, -0.05), Vec3(0.03, 0.06, 0.06), white)

        // Speed brake well (dark) under the dorsal panel.
        body.quad(Vec3(-0.6, -0.45, -0.748), Vec3(-0.6, 0.45, -0.748), Vec3(-3.0, 0.45, -0.748), Vec3(-3.0, -0.45, -0.748), bay)

        // Gear bays (dark), just under the belly; the doors cover them when shut.
        fun bayQuad(x0: Double, x1: Double, y0: Double, y1: Double) {
            fun p(x: Double, y: Double) = Vec3(x, y, bellyZ(x, y) + 0.012)
            body.quad(p(x0, y0), p(x1, y0), p(x1, y1), p(x0, y1), bay)
        }
        bayQuad(6.4, 4.6, -0.30, 0.30)
        for (side in listOf(-1.0, 1.0)) bayQuad(0.1, -2.5, side * 0.35, side * 1.75)
        parts += Part(PartKind.BODY, body.build())

        // Speed brake: a panel on the spine behind the cockpit, hinged at its front edge.
        val sb = MeshBuilder()
        sb.box(Vec3(-1.8, 0.0, -0.768), Vec3(1.2, 0.45, 0.018), skinDark)
        sb.box(Vec3(-1.8, 0.0, -0.748), Vec3(1.1, 0.40, 0.004), bay)
        parts += Part(PartKind.SPEED_BRAKE, sb.build(), Vec3(-0.6, 0.0, -0.768), Vec3.Y)

        // Canopy: a bubble over the cockpit, gold-tinted glass.
        val canopyStations = listOf(
            doubleArrayOf(6.3, 0.06, 0.03),
            doubleArrayOf(5.6, 0.40, 0.36),
            doubleArrayOf(4.8, 0.55, 0.60),
            doubleArrayOf(3.8, 0.60, 0.64),
            doubleArrayOf(2.8, 0.56, 0.52),
            doubleArrayOf(1.9, 0.42, 0.32),
            doubleArrayOf(1.2, 0.05, 0.04),
        )
        val canopyRings = canopyStations.map { s ->
            val base = -stationAt(s[0])[2] * 0.93
            (0..8).map { k ->
                val a = PI * k / 8
                Vec3(s[0], s[1] * cos(a), base - s[2] * sin(a))
            }
        }
        val canopy = MeshBuilder()
        // The arc is open at the bottom, so stitch it as a strip, not a closed ring.
        for (r in 0 until canopyRings.size - 1) for (k in 0 until 8) {
            fun n(rr: Int, kk: Int): Vec3 {
                val a = PI * kk / 8
                val s = canopyStations[rr]
                return Vec3(0.15, cos(a) / (s[1] + 0.05), -sin(a) / (s[2] + 0.05)).normalized()
            }
            canopy.quadN(
                canopyRings[r][k], n(r, k), canopyRings[r][k + 1], n(r, k + 1),
                canopyRings[r + 1][k + 1], n(r + 1, k + 1), canopyRings[r + 1][k], n(r + 1, k), canopyGlass,
            )
        }
        parts += Part(PartKind.CANOPY, canopy.build())

        // The pilot, seen through the canopy.
        val pilot = MeshBuilder()
        pilot.sphere(Vec3(4.42, 0.0, -1.13), 0.155, rgb(0.78f, 0.78f, 0.76f, 0.45f))
        pilot.sphere(Vec3(4.50, 0.0, -1.11), 0.135, rgb(0.05f, 0.05f, 0.07f, 0.9f))
        pilot.box(Vec3(4.32, 0.0, -0.86), Vec3(0.16, 0.24, 0.12), rgb(0.26f, 0.29f, 0.22f))
        pilot.box(Vec3(4.12, 0.0, -1.02), Vec3(0.08, 0.18, 0.24), rgb(0.10f, 0.10f, 0.11f))
        parts += Part(PartKind.PILOT, pilot.build())

        // Cockpit interior, for the cockpit view: glare shield, panel, three displays.
        val cockpit = MeshBuilder()
        val panelCol = rgb(0.10f, 0.10f, 0.11f, 0.1f)
        cockpit.box(Vec3(5.55, 0.0, -0.86), Vec3(0.25, 0.46, 0.02), panelCol)
        cockpit.quad(Vec3(5.32, -0.46, -0.86), Vec3(5.32, 0.46, -0.86), Vec3(5.42, 0.46, -0.40), Vec3(5.42, -0.46, -0.40), panelCol)
        for (y in listOf(-0.27, 0.0, 0.27)) {
            val z = -0.66
            cockpit.quad(
                Vec3(5.335, y - 0.10, z - 0.09), Vec3(5.335, y + 0.10, z - 0.09),
                Vec3(5.355, y + 0.10, z + 0.09), Vec3(5.355, y - 0.10, z + 0.09), rgb(0.03f, 0.16f, 0.09f, -1f),
            )
            cockpit.quad(
                Vec3(5.33, y - 0.06, z - 0.03), Vec3(5.33, y + 0.06, z - 0.03),
                Vec3(5.335, y + 0.06, z - 0.02), Vec3(5.335, y - 0.06, z - 0.02), rgb(0.35f, 0.95f, 0.5f, -1f),
            )
        }
        for (side in listOf(-1.0, 1.0)) cockpit.box(Vec3(4.5, side * 0.45, -0.70), Vec3(0.8, 0.08, 0.06), panelCol)
        parts += Part(PartKind.COCKPIT, cockpit.build())

        // Landing gear: each leg swings on its pivot; its strut slides with compression.
        for ((i, leg) in spec.gear.withIndex()) {
            val m = MeshBuilder()
            val p = leg.position
            if (i == 0) {
                val pivot = Vec3(p.x, 0.0, 0.55)
                val r = 0.30
                val axle = Vec3(p.x, 0.0, p.z - r)
                m.cylinder(pivot, Vec3(p.x, 0.0, axle.z - 0.5), 0.075, strut)
                m.cylinder(Vec3(p.x, 0.0, axle.z - 0.55), Vec3(p.x, 0.0, axle.z - 0.05), 0.05, chrome)
                m.cylinder(Vec3(p.x + 0.05, 0.0, axle.z - 0.65), Vec3(p.x + 0.75, 0.0, 0.62), 0.035, strut)
                m.cylinder(axle + Vec3(0.0, -0.11, 0.0), axle + Vec3(0.0, 0.11, 0.0), r, tyre, 14)
                m.cylinder(axle + Vec3(0.0, -0.115, 0.0), axle + Vec3(0.0, 0.115, 0.0), 0.15, hub, 10)
                m.box(Vec3(p.x + 0.12, 0.0, axle.z - 0.7), Vec3(0.03, 0.06, 0.04), white)
                parts += Part(PartKind.NOSE_GEAR, m.build(), pivot, Vec3.Y, 0.0, i, travel = Math.toRadians(95.0))
                // Two doors, hinged along the bay's sides.
                for (side in listOf(-1.0, 1.0)) {
                    val d = MeshBuilder()
                    fun q(x: Double, y: Double) = Vec3(x, y, bellyZ(x, y) + 0.025)
                    d.quad(q(6.4, side * 0.30), q(4.6, side * 0.30), q(4.6, side * 0.01), q(6.4, side * 0.01), skin)
                    parts += Part(PartKind.NOSE_DOOR, d.build(), Vec3(5.5, side * 0.30, bellyZ(5.5, 0.3) + 0.025), Vec3.X, side, travel = -side * Math.toRadians(85.0))
                }
            } else {
                val side = if (p.y < 0) -1.0 else 1.0
                val pivot = Vec3(p.x, p.y, 0.62)
                val r = 0.42
                val axle = Vec3(p.x, p.y + side * 0.2, p.z - r)
                m.cylinder(pivot, Vec3(p.x, p.y, axle.z - 0.35), 0.09, strut)
                m.cylinder(Vec3(p.x, p.y, axle.z - 0.40), Vec3(p.x, p.y, axle.z), 0.065, chrome)
                m.cylinder(Vec3(p.x, p.y, axle.z), axle + Vec3(0.0, side * 0.02, 0.0), 0.05, strut)
                m.cylinder(Vec3(p.x, p.y, axle.z - 0.75), Vec3(p.x, p.y - side * 0.55, 0.68), 0.04, strut)
                m.cylinder(axle + Vec3(0.0, -0.14, 0.0), axle + Vec3(0.0, 0.14, 0.0), r, tyre, 16)
                m.cylinder(axle + Vec3(0.0, -0.145, 0.0), axle + Vec3(0.0, 0.145, 0.0), 0.22, hub, 10)
                parts += Part(PartKind.MAIN_GEAR, m.build(), pivot, Vec3.X, side, i, travel = side * Math.toRadians(90.0))
                val d = MeshBuilder()
                fun q(x: Double, y: Double) = Vec3(x, y, bellyZ(x, y) + 0.025)
                d.quad(q(0.1, side * 1.75), q(-2.5, side * 1.75), q(-2.5, side * 0.36), q(0.1, side * 0.36), skin)
                parts += Part(PartKind.MAIN_DOOR, d.build(), Vec3(-1.2, side * 1.75, bellyZ(-1.2, 1.75) + 0.025), Vec3.X, side, travel = -side * Math.toRadians(85.0))
            }
        }

        // Anti-collision strobes on the fin tips, drawn only while they flash.
        val strobes = MeshBuilder()
        for (side in listOf(-1.0, 1.0)) strobes.box(fin(side).at(1.0, 0.5) + Vec3(0.0, 0.0, -0.05), Vec3(0.08, 0.05, 0.05), white)
        strobes.box(Vec3(-1.0, 0.0, 0.86), Vec3(0.08, 0.08, 0.04), rgb(1.0f, 0.2f, 0.1f, -1f))
        parts += Part(PartKind.STROBES, strobes.build())

        // Afterburner glow inside the nozzles (drawn additive, like the flame).
        val glow = MeshBuilder()
        for (side in listOf(-1.0, 1.0)) {
            val c = Vec3(-10.29, side * 0.74, 0.0)
            glow.quad(c + Vec3(0.0, -0.38, -0.25), c + Vec3(0.0, 0.38, -0.25), c + Vec3(0.0, 0.38, 0.25), c + Vec3(0.0, -0.38, 0.25), floatArrayOf(1.0f, 0.62f, 0.28f, 0.9f))
        }
        parts += Part(PartKind.NOZZLE_GLOW, glow.build())
        return parts
    }

    /**
     * The afterburner plume, one unit long, pointing back along -x: rings whose radius and
     * brightness pulse four times along its length (shock diamonds). The fourth colour
     * channel is opacity here, fading to nothing at the tail. Colours and normals are per
     * vertex, so it shades smoothly and the shader can soften its outline.
     */
    fun flame(): FloatArray {
        val m = MeshBuilder()
        val rings = 28
        val segments = 14
        fun ring(k: Int): Pair<List<Vec3>, FloatArray> {
            val x = k.toDouble() / rings
            val diamond = 0.5 + 0.5 * cos(x * 2 * PI * 4)
            val r = 0.40 * (1 - 0.6 * x) * (1 + 0.16 * diamond)
            val pts = (0 until segments).map { s ->
                val a = 2 * PI * s / segments
                Vec3(-x, r * cos(a) * 1.15, r * sin(a) * 0.8)
            }
            val hotness = (1 - x).toFloat()
            val glow = (0.75 + 0.25 * diamond).toFloat()
            val color = floatArrayOf(
                1.0f * glow,
                (0.35f + 0.55f * hotness * hotness) * glow,
                (0.10f + 0.55f * hotness * hotness * hotness) * glow,
                (1 - x).toFloat() * (0.55f + 0.45f * diamond.toFloat()),
            )
            return Pair(pts, color)
        }
        for (k in 0 until rings) {
            val (a, ca) = ring(k)
            val (b, cb) = ring(k + 1)
            fun n(s: Int): Vec3 { val t = 2 * PI * s / segments; return Vec3(0.0, cos(t), sin(t)) }
            for (s in 0 until segments) {
                val t = (s + 1) % segments
                m.vertex(a[s], n(s), ca); m.vertex(b[s], n(s), cb); m.vertex(b[t], n(t), cb)
                m.vertex(a[s], n(s), ca); m.vertex(b[t], n(t), cb); m.vertex(a[t], n(t), ca)
            }
        }
        return m.build()
    }

    /** Ground height under a north/east point, as a z (down) coordinate. */
    private fun groundZ(north: Double, east: Double) = -Terrain.height(east, north)

    /**
     * The airfield's buildings, lights and trees, and towns out to 18 km, in the world frame
     * (x north, y east, z down), standing on the terrain. The runway runs north from
     * x = 0 to x = 3000. Fixed seed: the same country every flight.
     */
    fun scenery(): FloatArray {
        val m = MeshBuilder()
        val hangar = rgb(0.62f, 0.60f, 0.55f)
        val roof = rgb(0.36f, 0.39f, 0.42f, 0.30f)
        val door = rgb(0.30f, 0.32f, 0.33f, 0.15f)
        val concrete = rgb(0.58f, 0.58f, 0.55f)
        val glass = rgb(0.20f, 0.30f, 0.36f, 0.9f)
        val light = rgb(1.0f, 0.96f, 0.82f, -1f)
        val red = rgb(1.0f, 0.15f, 0.10f, -1f)
        val green = rgb(0.2f, 1.0f, 0.35f, -1f)

        for (i in 0 until 4) {
            val x = 700.0 + i * 120.0
            m.box(Vec3(x, 170.0, -7.0), Vec3(45.0, 30.0, 7.0), hangar)
            m.box(Vec3(x, 170.0, -14.6), Vec3(46.0, 31.0, 0.6), roof)
            m.box(Vec3(x, 139.9, -5.5), Vec3(36.0, 0.2, 5.5), door)
        }
        // Control tower and terminal
        m.box(Vec3(1400.0, 130.0, -14.0), Vec3(4.0, 4.0, 14.0), concrete)
        m.box(Vec3(1400.0, 130.0, -30.0), Vec3(6.0, 6.0, 2.5), glass)
        m.box(Vec3(1400.0, 130.0, -32.8), Vec3(6.6, 6.6, 0.3), roof)
        m.box(Vec3(1250.0, 175.0, -5.0), Vec3(80.0, 25.0, 5.0), concrete)
        m.box(Vec3(1250.0, 175.0, -10.3), Vec3(81.0, 26.0, 0.3), roof)
        // Fuel tanks
        for (k in 0 until 3) m.cylinder(Vec3(600.0 - k * 30.0, 260.0, 0.0), Vec3(600.0 - k * 30.0, 260.0, -9.0), 9.0, rgb(0.82f, 0.82f, 0.80f, 0.2f), 16)

        // Runway edge lights every 60 m, threshold lights, and the approach light bars.
        val hw = FlightSim.RUNWAY_WIDTH_M / 2 + 1.0
        var x = 0.0
        while (x <= FlightSim.RUNWAY_LENGTH_M) {
            for (s in listOf(-1.0, 1.0)) m.box(Vec3(x, s * hw, -0.3), Vec3(0.25, 0.25, 0.3), light)
            x += 60.0
        }
        for (y in -20..20 step 4) {
            m.box(Vec3(-2.0, y.toDouble(), -0.25), Vec3(0.3, 0.3, 0.25), green)
            m.box(Vec3(FlightSim.RUNWAY_LENGTH_M + 2.0, y.toDouble(), -0.25), Vec3(0.3, 0.3, 0.25), red)
        }
        for (k in 1..15) {
            val ax = -60.0 * k
            m.box(Vec3(ax, 0.0, -1.5), Vec3(0.12, 0.12, 1.5), concrete)
            m.box(Vec3(ax, 0.0, -3.1), Vec3(0.4, 2.5, 0.25), light)
            if (k == 5) m.box(Vec3(ax, 0.0, -3.1), Vec3(0.4, 15.0, 0.25), light)
        }
        // Glide-slope lights (PAPI) left of the touchdown zone: two red, two white = on path.
        for ((i, c) in listOf(light, light, red, red).withIndex()) {
            m.box(Vec3(400.0, -32.0 - i * 9.0, -0.6), Vec3(0.6, 1.5, 0.6), c)
        }

        // Trees in clumps around the airfield.
        val rnd = Random(2009)
        val treeColors = listOf(rgb(0.13f, 0.24f, 0.11f), rgb(0.16f, 0.28f, 0.12f), rgb(0.11f, 0.20f, 0.10f), rgb(0.20f, 0.27f, 0.12f))
        repeat(110) {
            val cx = rnd.nextDouble(-6000.0, 9000.0)
            val cy = rnd.nextDouble(-6000.0, 6000.0)
            if (cy in -450.0..450.0 && cx in -1200.0..3400.0) return@repeat
            repeat(rnd.nextInt(10, 36)) {
                val px = cx + rnd.nextDouble(-140.0, 140.0)
                val py = cy + rnd.nextDouble(-140.0, 140.0)
                if (Terrain.lakeMask(py, px) > 0.4 && Terrain.distanceToRunway(py, px) > 5000) return@repeat
                val h = rnd.nextDouble(8.0, 20.0)
                m.tree(Vec3(px, py, groundZ(px, py) + 0.5), h * 0.33, h, treeColors[rnd.nextInt(treeColors.size)])
            }
        }

        // Towns and farms out to 18 km, so speed and height read at low level.
        val colors = listOf(rgb(0.72f, 0.68f, 0.62f), rgb(0.62f, 0.36f, 0.30f), rgb(0.78f, 0.78f, 0.74f), rgb(0.48f, 0.44f, 0.41f), rgb(0.66f, 0.60f, 0.50f))
        val roofs = listOf(rgb(0.48f, 0.22f, 0.18f, 0.15f), rgb(0.30f, 0.30f, 0.32f, 0.2f), rgb(0.42f, 0.30f, 0.24f, 0.1f))
        repeat(18) {
            val cx = rnd.nextDouble(-18000.0, 20000.0)
            val cy = rnd.nextDouble(-18000.0, 18000.0)
            if (cy in -700.0..700.0 && cx in -2000.0..5000.0) return@repeat
            if (Terrain.lakeMask(cy, cx) > 0.3 && Terrain.distanceToRunway(cy, cx) > 4000) return@repeat
            repeat(45) {
                val bx = cx + rnd.nextDouble(-700.0, 700.0)
                val by = cy + rnd.nextDouble(-700.0, 700.0)
                val tall = rnd.nextDouble() < 0.08
                val h = rnd.nextDouble(4.0, if (tall) 40.0 else 10.0)
                val w = rnd.nextDouble(6.0, 16.0)
                val d = w * rnd.nextDouble(0.6, 1.4)
                val base = groundZ(bx, by) + 1.0
                val c = colors[rnd.nextInt(colors.size)]
                m.box(Vec3(bx, by, base - (h + 1.0) / 2), Vec3(w, d, (h + 1.0) / 2), c)
                if (tall) {
                    m.box(Vec3(bx, by, base - h - 1.4), Vec3(w * 1.03, d * 1.03, 0.4), c.shade(0.75f))
                } else {
                    // A pitched roof.
                    val r = roofs[rnd.nextInt(roofs.size)]
                    val top = base - h - 1.0
                    val ridge = top - w * 0.45
                    m.quad(Vec3(bx - w, by - d, top), Vec3(bx + w, by - d, top), Vec3(bx + w, by, ridge), Vec3(bx - w, by, ridge), r)
                    m.quad(Vec3(bx - w, by + d, top), Vec3(bx - w, by, ridge), Vec3(bx + w, by, ridge), Vec3(bx + w, by + d, top), r)
                    m.tri(Vec3(bx - w, by - d, top), Vec3(bx - w, by, ridge), Vec3(bx - w, by + d, top), c)
                    m.tri(Vec3(bx + w, by - d, top), Vec3(bx + w, by + d, top), Vec3(bx + w, by, ridge), c)
                }
            }
        }
        return m.build()
    }

    /**
     * Runway, taxiways and apron: 6 floats a vertex (NED position, local along/across
     * coordinates for the markings, surface kind: 0 runway, 1 taxiway, 2 apron).
     */
    fun airfield(): FloatArray {
        val out = ArrayList<Float>()
        fun rect(x0: Double, x1: Double, y0: Double, y1: Double, kind: Int, local: (Double, Double) -> Pair<Double, Double>) {
            fun v(x: Double, y: Double) {
                val (a, b) = local(x, y)
                out += listOf(x.toFloat(), y.toFloat(), 0f, a.toFloat(), b.toFloat(), kind.toFloat())
            }
            v(x0, y0); v(x1, y0); v(x1, y1)
            v(x0, y0); v(x1, y1); v(x0, y1)
        }
        val hw = FlightSim.RUNWAY_WIDTH_M / 2
        // Drawn in this order, later over earlier: apron and taxiways first, runway on top.
        rect(650.0, 1150.0, 101.0, 140.0, 2) { x, y -> Pair(x, y) }
        rect(-20.0, 3020.0, 78.5, 101.5, 1) { x, y -> Pair(x, y - 90.0) }
        for (c in listOf(40.0, 1500.0, 2960.0)) {
            rect(c - 11.5, c + 11.5, 20.0, 80.0, 1) { x, y -> Pair(y, x - c) }
        }
        rect(-60.0, FlightSim.RUNWAY_LENGTH_M + 60.0, -hw, hw, 0) { x, y -> Pair(x, y) }
        return out.toFloatArray()
    }

    /**
     * Terrain grids: (2n+1)^2 vertices of integer grid coordinates, and indices for
     * either the whole square or a ring with a hole of [hole] cells either side of the
     * centre (where a finer grid draws instead). 2 floats a vertex.
     */
    fun terrainGrid(n: Int): FloatArray {
        val out = FloatArray((2 * n + 1) * (2 * n + 1) * 2)
        var k = 0
        for (j in -n..n) for (i in -n..n) {
            out[k++] = i.toFloat(); out[k++] = j.toFloat()
        }
        return out
    }

    fun terrainIndices(n: Int, hole: Int): ShortArray {
        val side = 2 * n + 1
        val out = ArrayList<Short>()
        fun idx(i: Int, j: Int) = ((j + n) * side + (i + n)).toShort()
        for (j in -n until n) for (i in -n until n) {
            if (hole > 0 && i >= -hole && i < hole && j >= -hole && j < hole) continue
            val a = idx(i, j); val b = idx(i + 1, j); val c = idx(i + 1, j + 1); val d = idx(i, j + 1)
            // Alternate the diagonal, so slopes don't all crease the same way.
            if ((i + j) and 1 == 0) out += listOf(a, b, c, a, c, d) else out += listOf(a, b, d, b, c, d)
        }
        return out.toShortArray()
    }

    const val CLOUD_TILE_M = 32000.0

    /**
     * One square tile of fair-weather cumulus, [CLOUD_TILE_M] on a side, in the world
     * frame; the renderer repeats it around the camera. Each cloud is a cluster of
     * camera-facing puffs with a flat base and a heaped top: 7 floats a vertex (centre,
     * corner, size and shade; shade is brighter towards the top).
     */
    fun cloudTile(): FloatArray {
        val out = ArrayList<Float>()
        val rnd = Random(1903)
        repeat(60) {
            val cx = rnd.nextDouble(0.0, CLOUD_TILE_M)
            val cy = rnd.nextDouble(0.0, CLOUD_TILE_M)
            val base = rnd.nextDouble(1800.0, 2300.0)
            val size = rnd.nextDouble(300.0, 1000.0)
            repeat(rnd.nextInt(12, 24)) {
                val a = rnd.nextDouble(0.0, 2 * PI)
                val d = size * sqrt(rnd.nextDouble())
                val px = cx + cos(a) * d
                val py = cy + sin(a) * d * 0.75
                val r = rnd.nextDouble(0.20, 0.40) * size
                val heap = (1 - d / size) * size * 0.55 * rnd.nextDouble(0.4, 1.0)
                val pz = -(base + r * 0.55 + heap)
                val shade = (0.80 + 0.30 * (heap / (size * 0.55))).toFloat()
                for ((u, v) in listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0)) {
                    out += listOf(px.toFloat(), py.toFloat(), pz.toFloat(), u.toFloat(), v.toFloat(), r.toFloat(), shade)
                }
            }
        }
        return out.toFloatArray()
    }
}
