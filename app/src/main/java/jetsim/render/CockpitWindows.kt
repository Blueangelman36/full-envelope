package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * What stands between one aircraft's pilot and the world. Places are from the eye forward and
 * down, but sideways from the aircraft's middle, and only the right half is listed.
 *
 * [foot]: where the windscreen meets the skin, from the middle round to the corner beside the
 * panel. Its heights are the 3D model's own there, where the pilot can see it (`CockpitTest`
 * checks). [sill]: how far below the eye the side windows start. [meets]: the 3D models are smooth
 * from nose to roof, where the windscreens of the real B-1B and SR-71 stand up from the nose and the
 * XB-70's ramp is lowered for the pilot to see out. For those three the pilot sees the skin held
 * down to a straight line from the foot to this point on the nose.
 */
internal class WindowPlan(val foot: List<Vec3>, val sill: Double = 0.174, val meets: Vec3? = null, val deck: DeckPlan? = null)

/**
 * The windows of a flight deck. [top]: their upper edge at the middle, the front corner, the side
 * and the back. [post]: half the thickness of the posts; [middle]: how far each of two middle posts
 * is from the middle, or 0 for a single one. [curved]: the front corners bow outwards. [roofLights]: windows overhead.
 */
internal class DeckPlan(val top: List<Vec3>, val post: Double, val middle: Double = 0.0, val curved: Boolean = false, val roofLights: Boolean = false, val paint: FloatArray? = null)

/**
 * The window frames seen from the seat, and the cut through the fuselage that leaves the nose
 * outside in view. From photographs looked at on 2026-12-24: the SR-71's two triangular panes
 * under a peaked frame, the X-15's metal lid with a slot each side, the F-22's canopy without any
 * frame, the B-52's two middle posts and roof windows, the B-1B's curved pillars, the B-2's tall
 * panes, and the XB-70's low windscreen behind its long black nose.
 */
internal object CockpitWindows {
    private fun rgb(r: Double, g: Double, b: Double, gloss: Double = 0.1) = floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat(), gloss.toFloat())
    private val black = rgb(0.035, 0.035, 0.04, 0.12)
    private val dark = rgb(0.075, 0.075, 0.08)
    private val metal = rgb(0.24, 0.235, 0.225, 0.22)

    private val plans = HashMap<String, WindowPlan>()

    @Synchronized
    fun of(spec: AircraftSpec): WindowPlan = plans.getOrPut(spec.id) {
        val w = Cockpits.of(spec).half
        when (spec.id) {
            "asf" -> WindowPlan(listOf(Vec3(1.30, 0.0, 0.365), Vec3(1.20, 0.27, 0.365), Vec3(1.05, 0.39, 0.36), Vec3(0.84, 0.45, 0.30)), sill = 0.265)
            "swb" -> WindowPlan(listOf(Vec3(1.34, 0.0, 0.330), Vec3(1.28, 0.45, 0.320), Vec3(1.10, 0.86, 0.27), Vec3(0.84, w + 0.02, 0.19)), meets = Vec3(2.9, 0.0, 0.54), deck = DeckPlan(
                listOf(Vec3(0.80, 0.0, -0.290), Vec3(0.60, 0.74 * w, -0.285), Vec3(0.13, 0.80 * w, -0.34), Vec3(-0.32, 0.80 * w, -0.34)), 0.030, curved = true, roofLights = true))
            "fwb" -> WindowPlan(listOf(Vec3(1.62, 0.0, 0.30), Vec3(1.50, 0.60, 0.30), Vec3(0.86, w + 0.02, 0.19)), deck = DeckPlan(
                listOf(Vec3(0.72, 0.0, -0.365), Vec3(0.56, 0.84 * w, -0.345), Vec3(0.10, 0.88 * w, -0.35), Vec3(-0.32, 0.88 * w, -0.35)), 0.044, paint = rgb(0.055, 0.058, 0.065)))
            "m3b" -> WindowPlan(listOf(Vec3(1.38, 0.0, 0.335), Vec3(1.32, 0.50, 0.325), Vec3(1.12, 0.88, 0.28), Vec3(0.86, w + 0.02, 0.19)), meets = Vec3(5.6, 0.0, 1.00), deck = DeckPlan(
                listOf(Vec3(1.00, 0.0, -0.195), Vec3(0.70, 0.80 * w, -0.195), Vec3(0.13, 0.86 * w, -0.27), Vec3(-0.32, 0.86 * w, -0.30)), 0.024, paint = rgb(0.10, 0.10, 0.10)))
            "hb" -> WindowPlan(listOf(Vec3(1.50, 0.0, 0.19), Vec3(1.46, 0.55, 0.21), Vec3(0.86, w + 0.02, 0.19)), deck = DeckPlan(
                listOf(Vec3(0.76, 0.0, -0.330), Vec3(0.60, 0.80 * w, -0.315), Vec3(0.13, 0.86 * w, -0.33), Vec3(-0.32, 0.86 * w, -0.33)), 0.028, middle = 0.19, roofLights = true))
            "m3r" -> WindowPlan(listOf(Vec3(1.20, 0.0, 0.285), Vec3(0.82, w + 0.01, 0.200)), meets = Vec3(2.7, 0.0, 0.56))
            else -> WindowPlan(listOf(Vec3(1.12, 0.0, 0.245), Vec3(1.02, 0.19, 0.250), Vec3(0.82, w + 0.01, 0.205)), sill = 0.205)
        }
    }

    /** The windscreen's foot, [y] out from the middle. */
    fun footAt(plan: WindowPlan, y: Double): Vec3 {
        val a = abs(y)
        val i = (0 until plan.foot.size - 2).firstOrNull { a <= plan.foot[it + 1].y } ?: (plan.foot.size - 2)
        val p = plan.foot[i]; val q = plan.foot[i + 1]
        val v = p + (q - p) * ((a - p.y) / (q.y - p.y)).coerceIn(0.0, 1.0)
        return Vec3(v.x, if (y < 0) -v.y else v.y, v.z)
    }

    // ---- The nose outside ------------------------------------------------------------------------

    /**
     * What the pilot sees of [nose] over the panel and the sills, cut along the windows' foot, for
     * an eye at [e]. It is a copy, drawn in the cockpit view only: from outside the nose is whole.
     */
    fun prow(spec: AircraftSpec, nose: Part, e: Vec3): Part {
        val plan = of(spec)
        val level = e.z + min(plan.sill, plan.foot.minOf { it.z }) - 0.02
        // Each cut: how far a point is outside it. Together they fence in the cockpit, seen from above.
        val cuts = ArrayList<(FloatArray) -> Double>()
        val side = plan.foot.last().y
        for (s in listOf(-1.0, 1.0)) cuts += { v -> s * v[1] - side }
        for (s in listOf(-1.0, 1.0)) {
            for (i in 0 until plan.foot.size - 1) {
                val p = plan.foot[i]; val q = plan.foot[i + 1]
                val out = Vec3(q.y - p.y, p.x - q.x, 0.0).normalized()
                cuts += { v -> (v[0] - e.x - p.x) * out.x + (s * v[1] - p.y) * out.y }
            }
        }
        val seen = ArrayList<FloatArray>()
        for (i in nose.mesh.indices step 30) {
            var left = listOf(0, 10, 20).map { nose.mesh.copyOfRange(i + it, i + it + 10) }
            // Not the windows painted on the outside: here they are holes.
            if (left.any { isWindow(it) }) continue
            for ((k, cut) in cuts.withIndex()) {
                if (left.size < 3) break
                val (out, within) = split(left, cut)
                left = within
                // Outside the side windows (the first two cuts), only what lies below them.
                if (out.size >= 3) fan(if (k < 2) split(out) { it[2] - level }.first else out, seen)
            }
        }
        plan.meets?.let { far -> for (i in seen.indices) seen[i] = seen[i].copyOf().also { heldDown(plan, it, e, far) } }
        return Part(PartKind.PROW, joined(seen.chunked(3).filter { faces(it, e) }.flatten()))
    }

    /** Whether the outside of [triangle] is towards an eye at [e], give or take the pilot's head moving. */
    private fun faces(triangle: List<FloatArray>, e: Vec3): Boolean {
        val (a, b, c) = triangle.map { Vec3(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
        return (((b - a) cross (c - a)).normalized() dot (e - a)) > -0.1
    }

    /** A pane or the seal round it. The seal has been darkened by [ModelKit.shaded], so only its hue tells. */
    private fun isWindow(v: FloatArray): Boolean = ModelKit.gasket.let { g ->
        v[9] == ModelKit.pane[3] || (v[9] == g[3] && v[6] > 0f && abs(v[7] / v[6] - g[1] / g[0]) < 0.005f && abs(v[8] / v[6] - g[2] / g[0]) < 0.005f)
    }

    /** Lowers [v] to a straight line from the windscreen's foot to the skin [far] ahead of the eye, if it is above it. */
    private fun heldDown(plan: WindowPlan, v: FloatArray, e: Vec3, far: Vec3) {
        val x = v[0] - e.x
        if (x >= far.x) return
        val foot = footAt(plan, v[1].toDouble())
        // Paint stays a little above the skin it lies on, but not at the foot, where the pilot would see under it.
        val lift = if (v[9] == ModelKit.SKIN_BODY) 0.0 else 0.008 * ((x - foot.x) / 0.4).coerceIn(0.1, 1.0)
        val t = ((x - foot.x) / (far.x - foot.x)).coerceIn(0.0, 1.0)
        v[2] = max(v[2].toDouble(), e.z + foot.z + (far.z - foot.z) * t - lift).toFloat()
    }

    /** The parts of a flat [shape] where [side] is positive, and where it isn't. */
    private fun split(shape: List<FloatArray>, side: (FloatArray) -> Double): Pair<List<FloatArray>, List<FloatArray>> {
        val at = shape.map(side)
        if (at.all { it >= 0 }) return Pair(shape, emptyList())
        if (at.all { it <= 0 }) return Pair(emptyList(), shape)
        val yes = ArrayList<FloatArray>(); val no = ArrayList<FloatArray>()
        for (i in shape.indices) {
            val j = (i + 1) % shape.size
            if (at[i] >= 0) yes += shape[i]
            if (at[i] <= 0) no += shape[i]
            if (at[i] * at[j] < 0) between(shape[i], at[i], shape[j], at[j]).let { yes += it; no += it }
        }
        return Pair(yes, no)
    }

    /** Where the edge from [a] to [b] is cut: the same to the last bit from whichever end the triangle comes. */
    private fun between(a: FloatArray, da: Double, b: FloatArray, db: Double): FloatArray {
        if (compareValuesBy(a, b, { it[0] }, { it[1] }, { it[2] }) > 0) return between(b, db, a, da)
        val t = (da / (da - db)).toFloat()
        return FloatArray(10) { a[it] + (b[it] - a[it]) * t }
    }

    private fun fan(shape: List<FloatArray>, out: MutableList<FloatArray>) {
        for (i in 1 until shape.size - 1) {
            fun p(v: FloatArray) = Vec3(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
            if (((p(shape[i]) - p(shape[0])) cross (p(shape[i + 1]) - p(shape[0]))).length() < 1e-9) continue
            out += shape[0]; out += shape[i]; out += shape[i + 1]
        }
    }

    private fun joined(points: List<FloatArray>): FloatArray {
        val out = FloatArray(points.size * 10)
        for ((i, p) in points.withIndex()) p.copyInto(out, i * 10)
        return out
    }

    // ---- The frames ------------------------------------------------------------------------------

    /** A flat piece whose lit side is towards an eye at [e]. */
    private fun MeshBuilder.facing(e: Vec3, a: Vec3, b: Vec3, c: Vec3, col: FloatArray) =
        if ((((b - a) cross (c - a)) dot (e - a)) >= 0) tri(a, b, c, col) else tri(a, c, b, col)

    private fun MeshBuilder.facing(e: Vec3, a: Vec3, b: Vec3, c: Vec3, d: Vec3, col: FloatArray) { facing(e, a, b, c, col); facing(e, a, c, d, col) }

    /**
     * One bent bar through [at], [r] thick. A row of separate cylinders leaves a step at every bend
     * and open ends in mid-air, as the canopy frames did until 2026-12-24.
     */
    private fun MeshBuilder.tube(at: List<Vec3>, r: Double, col: FloatArray, around: Int = 10) {
        var u = Vec3.ZERO
        val rings = at.indices.map { i ->
            val along = (at[min(i + 1, at.size - 1)] - at[maxOf(i - 1, 0)]).normalized()
            val ref = if (i > 0) u else if (abs(along.z) < 0.9) Vec3.Z else Vec3.X
            u = (ref - along * (ref dot along)).normalized()
            val v = along cross u
            (0 until around).map { k -> val a = 2 * PI * k / around; u * cos(a) + v * sin(a) }
        }
        for (i in 0 until at.size - 1) for (k in 0 until around) {
            val j = (k + 1) % around
            quadN(at[i] + rings[i][k] * r, rings[i][k], at[i + 1] + rings[i + 1][k] * r, rings[i + 1][k],
                at[i + 1] + rings[i + 1][j] * r, rings[i + 1][j], at[i] + rings[i][j] * r, rings[i][j], col)
        }
        for ((i, s) in listOf(0 to -1.0, at.size - 1 to 1.0)) {
            val n = (at[maxOf(i, 1)] - at[maxOf(i, 1) - 1]).normalized() * s
            for (k in 0 until around) triN(at[i], n, at[i] + rings[i][k] * r, n, at[i] + rings[i][(k + 1) % around] * r, n, col, col, col)
        }
    }

    /** Sheet metal inside [outer] with a window [hole] in it, corner for corner, and the window's rim. */
    private fun MeshBuilder.sheet(e: Vec3, outer: List<Vec3>, hole: List<Vec3>, col: FloatArray, rim: FloatArray) {
        for (i in outer.indices) { val j = (i + 1) % outer.size; facing(e, outer[i], outer[j], hole[j], hole[i], col) }
        tube(hole + hole.take(2), 0.008, rim, 8)
    }

    /** Everything round the windows of [spec], for an eye at [e]; [wall] is the cockpit's own colour. */
    fun build(m: MeshBuilder, spec: AircraftSpec, e: Vec3, wall: FloatArray) {
        val plan = of(spec)
        val w = Cockpits.of(spec).half
        fun p(v: Vec3) = Vec3(e.x + v.x, v.y, e.z + v.z)
        fun Vec3.on(s: Double) = p(Vec3(x, s * y, z))
        // The seal along the windscreen's foot.
        val end = plan.foot.last().y
        m.tube((-12..12).map { p(footAt(plan, end * it / 12)) }, 0.011, black)
        when {
            plan.deck != null -> deck(m, plan, plan.deck, e, w, wall)
            spec.id == "asf" -> {
                // One clear piece: only the rail it sits on, going round behind the seat.
                for (s in listOf(-1.0, 1.0)) m.tube(listOf(plan.foot.last(), Vec3(0.60, 0.455, 0.262), Vec3(-0.30, 0.455, 0.235), Vec3(-0.70, 0.43, 0.20)).map { it.on(s) }, 0.020, dark)
            }
            spec.id == "m3r" -> {
                // Two triangular panes meeting at a post, under a peaked frame, and a kite-shaped window each side.
                val inside = rgb(0.105, 0.110, 0.120)
                val peak = Vec3(0.56, 0.0, -0.200)
                m.tube(listOf(plan.foot[0], peak).map(::p), 0.013, inside)
                for (s in listOf(-1.0, 1.0)) {
                    val outer = listOf(peak, plan.foot.last(), Vec3(-0.45, w, plan.sill), Vec3(-0.45, 0.0, -0.270))
                    val hole = listOf(Vec3(0.505, 0.140, -0.158), Vec3(0.690, 0.390, 0.135), Vec3(0.170, 0.425, 0.120), Vec3(-0.100, 0.355, -0.050))
                    m.sheet(e, outer.map { it.on(s) }, hole.map { it.on(s) }, inside, metal)
                    m.tube(listOf(peak, plan.foot.last()).map { it.on(s) }, 0.017, inside)
                }
                back(m, e, w, plan.sill, -0.270, inside)
            }
            else -> {
                // A metal lid with one slanting slot each side, and a thick beam between them.
                val lid = rgb(0.27, 0.275, 0.27, 0.15)
                for (s in listOf(-1.0, 1.0)) {
                    val outer = listOf(plan.foot[0], Vec3(0.44, 0.0, -0.195), Vec3(-0.45, 0.0, -0.255), Vec3(-0.45, w, plan.sill), plan.foot.last())
                    val hole = listOf(Vec3(1.060, 0.036, 0.222), Vec3(0.520, 0.042, -0.135), Vec3(-0.060, 0.205, -0.180), Vec3(-0.130, 0.350, 0.020), Vec3(0.690, 0.348, 0.165))
                    m.sheet(e, outer.map { it.on(s) }, hole.map { it.on(s) }, lid, dark)
                    // The foot bends between the lid's corners: without this, daylight shows under its edge.
                    m.facing(e, plan.foot[0].on(s), plan.foot[1].on(s), plan.foot[2].on(s), lid)
                }
                back(m, e, w, plan.sill, -0.255, lid)
            }
        }
    }

    /** What closes a single seat's canopy behind the headrest, from [sill] up to [top]. */
    private fun back(m: MeshBuilder, e: Vec3, w: Double, sill: Double, top: Double, col: FloatArray) {
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, y, e.z + z)
        m.facing(e, p(-0.45, -w, sill), p(-0.45, w, sill), p(-0.45, 0.0, top), col)
        m.facing(e, p(-0.45, -w, sill), p(-0.45, w, sill), p(-0.70, w, sill), p(-0.70, -w, sill), col)
    }

    /** Window posts and roof of a flight deck. */
    private fun deck(m: MeshBuilder, plan: WindowPlan, d: DeckPlan, e: Vec3, w: Double, wall: FloatArray) {
        fun p(v: Vec3) = Vec3(e.x + v.x, v.y, e.z + v.z)
        fun Vec3.on(s: Double) = Vec3(x, s * y, z)
        val post = d.paint ?: wall.shade(0.66f)
        val roof = wall.shade(0.75f)
        val top = d.top
        if (d.middle > 0) for (s in listOf(-1.0, 1.0)) {
            m.tube(listOf(footAt(plan, s * d.middle), top[0] + Vec3(-0.02, s * d.middle * 0.86, 0.0)).map(::p), d.post * 0.8, post)
        } else m.tube(listOf(plan.foot[0], top[0]).map(::p), d.post * 0.8, post)
        // The B-52's box of dials over the windscreen.
        if (d.middle > 0) m.box(p(Vec3(0.735, 0.0, -0.292)), Vec3(0.033, 0.80 * w, 0.040), post)
        val feet = listOf(plan.foot.last(), Vec3(0.16, w + 0.03, plan.sill), Vec3(-0.32, w + 0.03, plan.sill - 0.014))
        // The inner edge of the roof's sloping part.
        val inner = top.indices.map { Vec3(top[it].x - 0.10, top[it].y * 0.55, -0.42 - 0.02 * it) }
        for (s in listOf(-1.0, 1.0)) {
            for (i in 1..3) {
                val a = feet[i - 1]; val b = top[i]
                val bow = if (i == 1 && d.curved) (0..8).map { k -> a + (b - a) * (k / 8.0) + Vec3(0.03, 0.065, -0.02) * sin(PI * k / 8) } else listOf(a, b)
                m.tube(bow.map { p(it.on(s)) }, d.post, post)
            }
            // Along the tops of the windows.
            m.tube(top.map { p(it.on(s)) }, d.post * 0.85, post)
            for (i in 0..2) {
                val a = p(top[i].on(s)); val b = p(top[i + 1].on(s)); val a1 = p(inner[i].on(s)); val b1 = p(inner[i + 1].on(s))
                if (d.roofLights && i > 0) {
                    m.tube(listOf(a, a1), 0.022, post, 8)
                    m.tube(listOf(b, b1), 0.022, post, 8)
                    m.tube(listOf(a1, b1), 0.020, post, 8)
                } else m.facing(e, a, b, b1, a1, roof)
                m.facing(e, a1, b1, Vec3(b1.x, 0.0, b1.z - 0.01), Vec3(a1.x, 0.0, a1.z - 0.01), roof)
            }
            val b = top[3].on(s); val far = Vec3(-0.70, b.y, b.z - 0.11)
            m.facing(e, p(b), p(far), p(Vec3(-0.70, 0.0, -0.49)), p(inner[3].on(s)), roof)
            m.facing(e, p(inner[3].on(s)), p(Vec3(-0.70, 0.0, -0.49)), p(Vec3(inner[3].x, 0.0, -0.49)), roof)
            m.facing(e, p(Vec3(-0.32, s * w, 0.17)), p(Vec3(-0.70, s * w, 0.17)), p(far), p(b), wall)
        }
        m.facing(e, p(Vec3(-0.70, -w, 0.16)), p(Vec3(-0.70, w, 0.16)), p(Vec3(-0.70, w, -0.50)), p(Vec3(-0.70, -w, -0.50)), wall)
        // The overhead panel, between the seats.
        m.box(p(Vec3(0.28, 0.0, -0.40)), Vec3(0.24, 0.22, 0.022), dark)
        val knob = rgb(0.42, 0.43, 0.43, 0.15)
        for (i in 0..6) for (j in 0..7) if ((i * 5 + j * 3) % 4 != 0) m.box(p(Vec3(0.08 + 0.065 * i, -0.175 + 0.05 * j, -0.370)), Vec3(0.005, 0.005, 0.010), knob)
    }
}
