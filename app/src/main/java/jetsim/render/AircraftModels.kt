package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3
import jetsim.render.Meshes.Planform
import jetsim.render.Meshes.panelOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * An aircraft's 3D model: its moving parts, and the size of its exhaust flame
 * ([flameWidth] across, [flameLength] along, relative to the fighter's), drawn from
 * [flameOffset] metres behind each nozzle.
 */
class AircraftModel(
    val parts: List<Part>,
    val flameWidth: Double = 1.0,
    val flameLength: Double = 1.0,
    val flameOffset: Double = 0.0,
)

/**
 * A fuselage, nacelle or pod: stations along x (front first), each giving
 * x, half width, height above and depth below its centre, the centre's z and its y.
 * Cross-sections are superellipses: [power] 2 is an ellipse, larger is boxier.
 */
internal class Body(stations: List<DoubleArray>, private val power: Double = 2.0) {
    private val st = stations.map { s -> DoubleArray(6) { k -> s.getOrElse(k) { 0.0 } } }
    val front get() = st.first()[0]
    val back get() = st.last()[0]
    val xs get() = st.map { it[0] }

    fun at(x: Double): DoubleArray {
        if (x >= st.first()[0]) return st.first()
        if (x <= st.last()[0]) return st.last()
        for (i in 0 until st.size - 1) {
            val a = st[i]; val b = st[i + 1]
            if (x <= a[0] && x >= b[0]) {
                val t = (a[0] - x) / (a[0] - b[0])
                return DoubleArray(6) { k -> a[k] + (b[k] - a[k]) * t }
            }
        }
        return st.last()
    }

    /** The surface point at [x], angle [a]: 0 right (+y), PI/2 top, PI left, 3PI/2 bottom. */
    fun point(x: Double, a: Double): Vec3 {
        val s = at(x)
        val c = cos(a); val sn = sin(a)
        val e = 2.0 / power
        val y = s[5] + s[1] * sign(c) * abs(c).pow(e)
        val z = s[4] + (if (sn > 0) -s[2] else s[3]) * abs(sn).pow(e)
        return Vec3(x, y, z)
    }

    fun centre(x: Double): Vec3 = at(x).let { Vec3(x, it[5], it[4] + (it[3] - it[2]) / 2) }

    fun normal(x: Double, a: Double): Vec3 {
        val e = 1e-3
        val da = point(x, a + e) - point(x, a - e)
        val dx = point(x + e, a) - point(x - e, a)
        var n = (da cross dx).normalized()
        val out = point(x, a) - centre(x)
        if (!n.isFinite() || n.length() < 0.5) n = out.normalized()
        return if ((n dot out) < 0) n * -1.0 else n
    }
}

object AircraftModels {
    private val intake = rgb(0.05f, 0.05f, 0.06f, 0.05f)
    private val metal = rgb(0.30f, 0.29f, 0.29f, 0.55f)
    private val hot = rgb(0.20f, 0.17f, 0.16f, 0.40f)
    private val tyre = rgb(0.06f, 0.06f, 0.06f, 0.05f)
    private val hub = rgb(0.62f, 0.63f, 0.64f, 0.45f)
    private val strut = rgb(0.75f, 0.76f, 0.78f, 0.60f)
    private val chrome = rgb(0.85f, 0.86f, 0.88f, 0.85f)
    private val window = rgb(0.04f, 0.06f, 0.08f, 0.92f)
    private val clearGlass = rgb(0.45f, 0.52f, 0.58f, 1.0f)
    private val white = rgb(0.92f, 0.92f, 0.90f, -1f)
    private val red = rgb(1.0f, 0.12f, 0.08f, -1f)
    private val green = rgb(0.15f, 1.0f, 0.3f, -1f)
    private val glow = floatArrayOf(1.0f, 0.62f, 0.28f, 0.9f)

    /** The model for [spec]. */
    fun build(spec: AircraftSpec): AircraftModel = when (spec.id) {
        "swb" -> AircraftModel(swingWingBomber(spec), flameWidth = 1.3, flameLength = 1.3)
        "fwb" -> AircraftModel(flyingWing(spec))
        "m3r" -> AircraftModel(mach3(spec), flameWidth = 2.1, flameLength = 1.8)
        "hb" -> AircraftModel(heavyBomber(spec))
        "rp" -> AircraftModel(rocketPlane(spec), flameWidth = 1.3, flameLength = 2.2)
        else -> AircraftModel(Meshes.fighterParts(spec), flameOffset = 0.55)
    }

    // ---- Building blocks ------------------------------------------------------------------

    /**
     * Skins [b] between x = [x0] and [x1] (front to back) with [around] points a ring;
     * [capFront] / [capBack] close the ends in that colour.
     */
    private fun MeshBuilder.loft(
        b: Body, color: FloatArray, x0: Double = b.front, x1: Double = b.back, around: Int = 20,
        capFront: FloatArray? = null, capBack: FloatArray? = null,
    ) {
        val xs = (b.xs.filter { it < x0 && it > x1 } + listOf(x0, x1)).sortedDescending().toMutableList()
        // Extra rings between widely spaced stations, so the skin curves smoothly.
        var i = 0
        while (i < xs.size - 1) {
            if (xs[i] - xs[i + 1] > 3.0) xs.add(i + 1, (xs[i] + xs[i + 1]) / 2) else i++
        }
        for (r in 0 until xs.size - 1) {
            val xa = xs[r]; val xb = xs[r + 1]
            for (k in 0 until around) {
                val a0 = 2 * PI * k / around; val a1 = 2 * PI * (k + 1) / around
                quadN(
                    b.point(xa, a0), b.normal(xa, a0), b.point(xa, a1), b.normal(xa, a1),
                    b.point(xb, a1), b.normal(xb, a1), b.point(xb, a0), b.normal(xb, a0), color,
                )
            }
        }
        fun cap(x: Double, c: FloatArray, n: Vec3) {
            val centre = b.centre(x)
            for (k in 0 until around) {
                val p0 = b.point(x, 2 * PI * k / around); val p1 = b.point(x, 2 * PI * (k + 1) / around)
                quadN(centre, n, p0, n, p1, n, p1, n, c)
            }
        }
        capFront?.let { cap(x0, it, Vec3.X) }
        capBack?.let { cap(x1, it, Vec3(-1.0, 0.0, 0.0)) }
    }

    /** Dark window panes on [b]'s surface between x [x0] > [x1] and angles [a0] < [a1] (degrees). */
    private fun MeshBuilder.windows(b: Body, x0: Double, x1: Double, a0: Double, a1: Double, color: FloatArray = window) {
        val nx = 2; val na = 6
        fun p(x: Double, aDeg: Double): Vec3 {
            val a = Math.toRadians(aDeg)
            return b.point(x, a) + b.normal(x, a) * 0.02
        }
        for (i in 0 until nx) for (j in 0 until na) {
            val xa = x0 + (x1 - x0) * i / nx; val xb = x0 + (x1 - x0) * (i + 1) / nx
            val aa = a0 + (a1 - a0) * j / na; val ab = a0 + (a1 - a0) * (j + 1) / na
            val n = b.normal((xa + xb) / 2, Math.toRadians((aa + ab) / 2))
            quadN(p(xa, aa), n, p(xa, ab), n, p(xb, ab), n, p(xb, aa), n, color)
        }
    }

    /** The upper ([upper]) or lower half of a split surface over part of a planform. */
    private fun MeshBuilder.halfPanel(w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, upper: Boolean, color: FloatArray) {
        val f: (Double, Double) -> Vec3 = if (upper) { u, v -> w.at(u, v) + w.up * (0.5 * w.thick(u, v)) }
        else { u, v -> w.at(u, v) - w.up * (0.4 * w.thick(u, v)) }
        panel(f, { u, v -> 0.5 * w.thick(u, v) }, w.up, u0, u1, v0, v1, color, 4, 3)
    }

    private fun mesh(build: MeshBuilder.() -> Unit) = MeshBuilder().apply(build).build()

    /** A movable surface cut from planform [w], hinged along its front edge at v = [v0]. */
    private fun surface(
        kind: PartKind, w: Planform, u0: Double, u1: Double, v0: Double, v1: Double, color: FloatArray,
        side: Double, swing: Vec3? = null, upward: Boolean = false,
    ): Part {
        val (pivot, axis) = w.hinge(u0, u1, v0, upward)
        return Part(kind, mesh { panelOf(w, u0, u1, v0, v1, color, nu = 4, nv = 3) }, pivot, axis, side, swingPivot = swing)
    }

    /**
     * A landing-gear leg for [spec].gear[[i]], hanging from [topZ]: a strut, an oleo,
     * and wheels of radius [r] at [wheels] (x, y offsets from the axle's centre), or a
     * skid. It turns by [travel] about [axis] as it retracts.
     */
    private fun gearLeg(
        spec: AircraftSpec, i: Int, topZ: Double, r: Double, wheels: List<Pair<Double, Double>>,
        kind: PartKind, axis: Vec3, travel: Double, strutR: Double = 0.1,
    ): Part {
        val p = spec.gear[i].position
        val side = if (p.y < -0.1) -1.0 else if (p.y > 0.1) 1.0 else 0.0
        val m = MeshBuilder()
        val pivot = Vec3(p.x, p.y, topZ)
        if (spec.gear[i].skid) {
            val inboard = Vec3(p.x + 0.8, p.y * 0.4, topZ)
            m.cylinder(inboard, Vec3(p.x, p.y, p.z - 0.12), strutR, strut)
            m.box(Vec3(p.x - 0.1, p.y, p.z - 0.06), Vec3(0.75, 0.07, 0.05), metal)
            return Part(kind, m.build(), inboard, axis, side, i, travel)
        }
        val axle = Vec3(p.x, p.y, p.z - r)
        val oleoTop = topZ + 0.55 * (axle.z - topZ)
        m.cylinder(pivot, Vec3(p.x, p.y, oleoTop + 0.1), strutR, strut)
        m.cylinder(Vec3(p.x, p.y, oleoTop), Vec3(p.x, p.y, axle.z), strutR * 0.7, chrome)
        val halfWidth = r * 0.32
        val xs = wheels.map { it.first }
        if (xs.max() - xs.min() > 0.1) {
            // A bogie beam joining the wheels fore and aft.
            m.box(Vec3(p.x + (xs.max() + xs.min()) / 2, p.y, axle.z), Vec3((xs.max() - xs.min()) / 2 + 0.1, 0.08, 0.08), strut)
        }
        val ys = wheels.map { it.second }
        if (ys.max() - ys.min() > 0.1) {
            m.cylinder(Vec3(p.x, p.y + ys.min(), axle.z), Vec3(p.x, p.y + ys.max(), axle.z), 0.06, strut, 8)
        }
        for ((dx, dy) in wheels) {
            val c = Vec3(axle.x + dx, axle.y + dy, axle.z)
            m.cylinder(c + Vec3(0.0, -halfWidth, 0.0), c + Vec3(0.0, halfWidth, 0.0), r, tyre, 14)
            m.cylinder(c + Vec3(0.0, -halfWidth - 0.005, 0.0), c + Vec3(0.0, halfWidth + 0.005, 0.0), r * 0.5, hub, 10)
        }
        return Part(kind, m.build(), pivot, axis, side, i, travel)
    }

    private fun pair(dy: Double) = listOf(0.0 to -dy, 0.0 to dy)
    private fun bogie(dx: Double, dy: Double) = listOf(-dx to -dy, -dx to dy, dx to -dy, dx to dy)

    /** Exhaust pipes at [spec]'s nozzles (radius [r]) and the afterburner glow inside them. */
    private fun nozzles(parts: MutableList<Part>, body: MeshBuilder, spec: AircraftSpec, r: Double, length: Double = 0.9) {
        val g = MeshBuilder()
        for (n in spec.nozzles) {
            body.cylinder(n + Vec3(length, 0.0, 0.0), n, r, metal, 14, intake)
            body.cylinder(n + Vec3(0.02, 0.0, 0.0), n + Vec3(-0.01, 0.0, 0.0), r * 0.8, hot, 14, intake)
            val c = n + Vec3(-0.03, 0.0, 0.0)
            val q = r * 0.75
            g.quad(c + Vec3(0.0, -q, -q), c + Vec3(0.0, q, -q), c + Vec3(0.0, q, q), c + Vec3(0.0, -q, q), glow)
        }
        parts += Part(PartKind.NOZZLE_GLOW, g.build())
    }

    /**
     * The inside of the cockpit, for the cockpit view, in front of the eye [e]: glare shield,
     * an instrument panel with displays, side consoles and the window frame.
     */
    private fun cockpit(e: Vec3, halfWidth: Double = 0.42, frame: Boolean = true): Part {
        val m = MeshBuilder()
        val panel = rgb(0.10f, 0.10f, 0.11f, 0.1f)
        // Placed like the fighter's: the glare shield about 13 degrees below the eye line,
        // the displays along the bottom of the 50-degree view.
        val gx = e.x + 1.08
        val gz = e.z + 0.26
        m.box(Vec3(gx, e.y, gz), Vec3(0.20, halfWidth, 0.02), panel)
        m.quad(Vec3(gx - 0.2, e.y - halfWidth, gz), Vec3(gx - 0.2, e.y + halfWidth, gz),
            Vec3(gx - 0.1, e.y + halfWidth, gz + 0.5), Vec3(gx - 0.1, e.y - halfWidth, gz + 0.5), panel)
        val n = (halfWidth / 0.3).toInt().coerceIn(2, 4)
        for (k in 0 until n) {
            val y = e.y - halfWidth + (k + 0.5) * 2 * halfWidth / n
            val z = gz + 0.22
            val x = gx - 0.17
            m.quad(Vec3(x, y - 0.09, z - 0.08), Vec3(x, y + 0.09, z - 0.08), Vec3(x + 0.02, y + 0.09, z + 0.08), Vec3(x + 0.02, y - 0.09, z + 0.08), rgb(0.03f, 0.16f, 0.09f, -1f))
            m.quad(Vec3(x - 0.004, y - 0.05, z - 0.02), Vec3(x - 0.004, y + 0.05, z - 0.02), Vec3(x - 0.002, y + 0.05, z - 0.01), Vec3(x - 0.002, y - 0.05, z - 0.01), rgb(0.35f, 0.95f, 0.5f, -1f))
        }
        for (s in listOf(-1.0, 1.0)) m.box(Vec3(e.x - 0.1, e.y + s * (halfWidth + 0.05), e.z + 0.45), Vec3(0.7, 0.07, 0.05), panel)
        if (frame) {
            // Window posts either side of the windscreen, and the bar along its top.
            val post = rgb(0.16f, 0.17f, 0.18f, 0.1f)
            for (s in listOf(-1.0, 1.0)) {
                m.cylinder(Vec3(gx + 0.05, e.y + s * halfWidth * 1.1, gz - 0.02), Vec3(gx - 0.35, e.y + s * halfWidth * 1.3, e.z - 0.42), 0.025, post, 6)
            }
            m.cylinder(Vec3(gx - 0.35, e.y - halfWidth * 1.3, e.z - 0.42), Vec3(gx - 0.35, e.y + halfWidth * 1.3, e.z - 0.42), 0.025, post, 6)
        }
        return Part(PartKind.COCKPIT, m.build())
    }

    /** A helmeted pilot sitting with the eyes at [e], seen through a clear canopy. */
    private fun pilot(e: Vec3, suit: FloatArray = rgb(0.26f, 0.29f, 0.22f)): Part {
        val m = MeshBuilder()
        m.sphere(e + Vec3(-0.06, 0.0, -0.02), 0.16, rgb(0.85f, 0.85f, 0.82f, 0.45f))
        m.sphere(e + Vec3(0.03, 0.0, 0.0), 0.13, rgb(0.05f, 0.05f, 0.07f, 0.9f))
        m.box(e + Vec3(-0.15, 0.0, 0.30), Vec3(0.16, 0.25, 0.14), suit)
        return Part(PartKind.PILOT, m.build())
    }

    private fun navLights(m: MeshBuilder, left: Vec3, right: Vec3) {
        m.box(left, Vec3(0.10, 0.04, 0.04), red)
        m.box(right, Vec3(0.10, 0.04, 0.04), green)
    }

    /** Anti-collision strobes, drawn only while they flash. */
    private fun strobes(vararg at: Vec3) = Part(PartKind.STROBES, mesh { for (p in at) box(p, Vec3(0.08, 0.06, 0.05), white) })

    /** The fuselage split for the cockpit view: [PartKind.NOSE] ahead of [split], body behind. */
    private fun fuselage(parts: MutableList<Part>, body: MeshBuilder, b: Body, split: Double, color: FloatArray, around: Int = 22, nose: MeshBuilder.() -> Unit = {}) {
        body.loft(b, color, split, b.back, around, capBack = color)
        parts += Part(PartKind.NOSE, mesh { loft(b, color, b.front, split, around); nose() })
    }

    // ---- Swing-wing bomber -------------------------------------------------------------

    private fun swingWingBomber(spec: AircraftSpec): List<Part> {
        val skin = rgb(0.46f, 0.49f, 0.51f, 0.30f)
        val skinDark = skin.shade(0.88f)
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()
        val eye = spec.cockpit

        val fus = Body(listOf(
            doubleArrayOf(21.6, 0.04, 0.04, 0.04, 0.45),
            doubleArrayOf(20.5, 0.55, 0.50, 0.55, 0.40),
            doubleArrayOf(19.0, 0.95, 1.10, 0.95, 0.30),
            doubleArrayOf(17.0, 1.30, 1.85, 1.25, 0.20),
            doubleArrayOf(15.0, 1.55, 2.05, 1.45, 0.15),
            doubleArrayOf(12.0, 1.72, 2.05, 1.55, 0.08),
            doubleArrayOf(5.0, 1.80, 1.85, 1.60, 0.0),
            doubleArrayOf(-3.0, 1.80, 1.75, 1.60, 0.0),
            doubleArrayOf(-10.0, 1.60, 1.60, 1.40, -0.05),
            doubleArrayOf(-16.0, 1.25, 1.45, 1.05, -0.15),
            doubleArrayOf(-20.5, 0.80, 1.25, 0.70, -0.30),
            doubleArrayOf(-23.4, 0.25, 0.80, 0.30, -0.45),
        ), power = 2.3)
        fuselage(parts, body, fus, eye.x - 1.2, skin) {
            windows(fus, eye.x + 1.4, eye.x + 0.35, 55.0, 125.0)
            windows(fus, eye.x + 0.3, eye.x - 1.1, 28.0, 55.0)
            windows(fus, eye.x + 0.3, eye.x - 1.1, 125.0, 152.0)
        }

        // Engine nacelles, two engines each, under the wing roots.
        for (side in listOf(-1.0, 1.0)) {
            val nac = Body(listOf(
                doubleArrayOf(-4.5, 1.25, 1.45, 0.55, 1.55, side * 2.6),
                doubleArrayOf(-6.0, 1.35, 1.60, 0.62, 1.60, side * 2.6),
                doubleArrayOf(-11.0, 1.35, 1.60, 0.62, 1.60, side * 2.6),
                doubleArrayOf(-12.4, 1.25, 1.40, 0.50, 1.65, side * 2.6),
            ), power = 3.5)
            body.loft(nac, skinDark, around = 20, capFront = intake, capBack = hot)
        }
        nozzles(parts, body, spec, 0.55)

        // Fixed wing gloves, and the swinging outer wings.
        for (side in listOf(-1.0, 1.0)) {
            val glove = Planform(
                Vec3(11.0, side * 1.5, -0.35), Vec3(-5.5, side * 1.5, -0.35),
                Vec3(1.8, side * 6.8, -0.35), Vec3(-3.6, side * 6.8, -0.35),
                1.1, 0.55, Vec3(0.0, 0.0, -1.0),
            )
            body.panelOf(glove, 0.0, 1.0, 0.0, 1.0, skin, nu = 6, nv = 6)

            val pivot = Vec3(0.0, side * 6.4, -0.35)
            val w = Planform(
                Vec3(2.4, side * 6.4, -0.35), Vec3(-3.4, side * 6.4, -0.35),
                Vec3(-1.47, side * 20.85, -0.35), Vec3(-3.37, side * 20.85, -0.35),
                0.5, 0.18, Vec3(0.0, 0.0, -1.0),
            )
            val wing = MeshBuilder()
            wing.panelOf(w, 0.0, 1.0, 0.0, 0.74, skin, nu = 8, nv = 5)
            wing.panelOf(w, 0.0, 0.08, 0.74, 1.0, skin, nu = 1, nv = 2)
            wing.panelOf(w, 0.96, 1.0, 0.74, 1.0, skin, nu = 1, nv = 2)
            wing.box(w.at(1.0, 0.4) + Vec3(0.0, side * 0.04, 0.0), Vec3(0.10, 0.04, 0.04), if (side < 0) red else green)
            parts += Part(PartKind.BODY, wing.build(), side = side, swingPivot = pivot)
            parts += surface(PartKind.FLAP, w, 0.08, 0.96, 0.74, 1.0, skinDark, side, pivot)
            // Spoilers lie on the upper surface ahead of the flaps.
            val sp = Planform(
                w.at(0.3, 0.5) + w.up * 0.12, w.at(0.3, 0.7) + w.up * 0.10,
                w.at(0.9, 0.5) + w.up * 0.06, w.at(0.9, 0.7) + w.up * 0.05,
                0.03, 0.03, w.up,
            )
            parts += surface(PartKind.SPOILER, sp, 0.0, 1.0, 0.0, 1.0, skinDark, side, pivot)

            // All-moving tailplanes at the base of the fin.
            val st = Planform(
                Vec3(-17.0, side * 0.6, -1.0), Vec3(-22.6, side * 0.6, -1.0),
                Vec3(-21.3, side * 7.0, -1.4), Vec3(-23.4, side * 7.0, -1.4),
                0.4, 0.12, Vec3(0.0, 0.0, -1.0),
            )
            parts += Part(PartKind.STAB, mesh { panelOf(st, 0.0, 1.0, 0.0, 1.0, skinDark, nu = 5, nv = 5) }, Vec3(-19.5, side * 0.6, -1.0), Vec3.Y, side)
        }

        val fin = Planform(
            Vec3(-13.5, 0.0, -1.4), Vec3(-22.8, 0.0, -1.4),
            Vec3(-20.0, 0.0, -7.4), Vec3(-23.6, 0.0, -7.4),
            0.55, 0.2, Vec3.Y,
        )
        body.panelOf(fin, 0.0, 1.0, 0.0, 0.72, skin, nu = 6, nv = 5)
        body.panelOf(fin, 0.0, 0.35, 0.72, 1.0, skin, nu = 2, nv = 2)
        body.panelOf(fin, 0.95, 1.0, 0.72, 1.0, skin, nu = 1, nv = 2)
        parts += surface(PartKind.RUDDER, fin, 0.35, 0.95, 0.72, 1.0, skinDark, 0.0, upward = true)
        parts += Part(PartKind.BODY, body.build())

        parts += gearLeg(spec, 0, 1.2, 0.5, pair(0.32), PartKind.NOSE_GEAR, Vec3.Y, Math.toRadians(95.0))
        for (i in 1..2) parts += gearLeg(spec, i, 0.2, 0.55, bogie(0.65, 0.33), PartKind.MAIN_GEAR, Vec3.Y, Math.toRadians(-95.0), 0.14)
        parts += cockpit(eye, 0.85)
        parts += strobes(fin.at(1.0, 0.5) + Vec3(0.0, 0.0, -0.05), Vec3(-6.0, 0.0, 1.62))
        return parts
    }

    // ---- Flying-wing bomber ------------------------------------------------------------

    private fun flyingWing(spec: AircraftSpec): List<Part> {
        val skin = rgb(0.29f, 0.30f, 0.32f, 0.30f)
        val skinDark = skin.shade(0.9f)
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()
        val eye = spec.cockpit

        // Spanwise breakpoints of the sawtooth trailing edge, and thickness there.
        val ys = doubleArrayOf(0.0, 8.0, 14.0, 20.0, 26.2)
        val te = doubleArrayOf(-10.4, -6.2, -9.4, -6.6, -8.2)
        val thick = doubleArrayOf(2.4, 1.2, 0.65, 0.38, 0.12)
        fun le(y: Double) = 10.6 - y * (18.2 / 26.2)
        for (side in listOf(-1.0, 1.0)) {
            val seg = (0 until 4).map { i ->
                Planform(
                    Vec3(le(ys[i]), side * ys[i], 0.0), Vec3(te[i], side * ys[i], 0.0),
                    Vec3(le(ys[i + 1]), side * ys[i + 1], 0.0), Vec3(te[i + 1], side * ys[i + 1], 0.0),
                    thick[i], thick[i + 1], Vec3(0.0, 0.0, -1.0),
                )
            }
            // Centre: the "beaver tail" at the trailing-edge point moves as an elevator.
            body.panelOf(seg[0], 0.0, 1.0, 0.0, 0.88, skin, nu = 6, nv = 8)
            body.panelOf(seg[0], 0.35, 1.0, 0.88, 1.0, skin, nu = 3, nv = 1)
            parts += surface(PartKind.ELEVATOR, seg[0], 0.0, 0.35, 0.88, 1.0, skinDark, side)
            // Elevons on the next two segments.
            body.panelOf(seg[1], 0.0, 1.0, 0.0, 0.82, skin, nu = 4, nv = 6)
            body.panelOf(seg[1], 0.0, 0.1, 0.82, 1.0, skin, nu = 1, nv = 1)
            body.panelOf(seg[1], 0.9, 1.0, 0.82, 1.0, skin, nu = 1, nv = 1)
            parts += surface(PartKind.ELEVON, seg[1], 0.1, 0.9, 0.82, 1.0, skinDark, side)
            body.panelOf(seg[2], 0.0, 1.0, 0.0, 0.8, skin, nu = 4, nv = 5)
            body.panelOf(seg[2], 0.0, 0.05, 0.8, 1.0, skin, nu = 1, nv = 1)
            body.panelOf(seg[2], 0.95, 1.0, 0.8, 1.0, skin, nu = 1, nv = 1)
            parts += surface(PartKind.ELEVON, seg[2], 0.05, 0.95, 0.8, 1.0, skinDark, side)
            // Split drag rudders at the tips: they open like a beak to yaw, or both sides as a brake.
            val tip = seg[3]
            body.panelOf(tip, 0.0, 1.0, 0.0, 0.55, skin, nu = 4, nv = 4)
            body.panelOf(tip, 0.0, 0.25, 0.55, 1.0, skin, nu = 1, nv = 2)
            body.panelOf(tip, 0.95, 1.0, 0.55, 1.0, skin, nu = 1, nv = 2)
            val (hp, ha) = tip.hinge(0.25, 0.95, 0.55)
            parts += Part(PartKind.DRAG_RUDDER_UPPER, mesh { halfPanel(tip, 0.25, 0.95, 0.55, 1.0, true, skinDark) }, hp, ha, side)
            parts += Part(PartKind.DRAG_RUDDER_LOWER, mesh { halfPanel(tip, 0.25, 0.95, 0.55, 1.0, false, skinDark) }, hp, ha, side)

            // Engines buried in the wing: humps on top with intakes, exhausts in troughs.
            val hump = Body(listOf(
                doubleArrayOf(2.6, 0.9, 0.2, 0.3, -0.55, side * 4.3),
                doubleArrayOf(1.5, 1.25, 0.55, 0.3, -0.6, side * 4.3),
                doubleArrayOf(-2.0, 1.3, 0.6, 0.3, -0.6, side * 4.3),
                doubleArrayOf(-5.0, 1.1, 0.4, 0.3, -0.5, side * 4.3),
                doubleArrayOf(-6.3, 0.8, 0.12, 0.3, -0.4, side * 4.3),
            ), power = 2.5)
            body.loft(hump, skin, around = 16, capFront = intake)
        }
        for (n in spec.nozzles) {
            body.box(n + Vec3(0.3, 0.0, 0.1), Vec3(0.6, 0.6, 0.1), hot)
            body.box(n + Vec3(-0.35, 0.0, 0.18), Vec3(0.05, 0.55, 0.06), intake)
        }
        navLights(body, Vec3(-7.9, -26.25, 0.0), Vec3(-7.9, 26.25, 0.0))

        // Cockpit hump on the centre of the wing.
        val cab = Body(listOf(
            doubleArrayOf(10.4, 0.05, 0.05, 0.3, 0.0),
            doubleArrayOf(9.0, 1.4, 0.75, 0.3, 0.0),
            doubleArrayOf(7.5, 2.0, 1.9, 0.3, 0.0),
            doubleArrayOf(6.0, 2.3, 2.35, 0.3, 0.0),
            doubleArrayOf(4.0, 2.4, 2.35, 0.3, 0.0),
            doubleArrayOf(1.0, 2.4, 2.1, 0.3, 0.0),
            doubleArrayOf(-2.5, 2.0, 1.5, 0.3, 0.0),
            doubleArrayOf(-5.5, 1.2, 0.9, 0.3, 0.0),
            doubleArrayOf(-7.5, 0.4, 0.5, 0.3, 0.0),
        ), power = 2.5)
        fuselage(parts, body, cab, eye.x - 1.2, skin) {
            windows(cab, eye.x + 1.1, eye.x + 0.1, 40.0, 140.0)
            windows(cab, eye.x + 0.0, eye.x - 1.2, 20.0, 45.0)
            windows(cab, eye.x + 0.0, eye.x - 1.2, 135.0, 160.0)
        }
        parts += Part(PartKind.BODY, body.build())

        parts += gearLeg(spec, 0, 0.7, 0.55, pair(0.3), PartKind.NOSE_GEAR, Vec3.Y, Math.toRadians(95.0), 0.13)
        for (i in 1..2) {
            val side = sign(spec.gear[i].position.y)
            parts += gearLeg(spec, i, 0.4, 0.6, bogie(0.7, 0.35), PartKind.MAIN_GEAR, Vec3.X, side * Math.toRadians(90.0), 0.16)
        }
        parts += cockpit(eye, 0.9)
        parts += strobes(Vec3(1.0, 0.0, -2.1), Vec3(0.0, 0.0, 1.0))
        return parts
    }

    // ---- Mach 3 reconnaissance jet -----------------------------------------------------

    private fun mach3(spec: AircraftSpec): List<Part> {
        val skin = rgb(0.10f, 0.10f, 0.12f, 0.30f)
        val skinDark = rgb(0.08f, 0.08f, 0.09f, 0.28f)
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()
        val eye = spec.cockpit

        val fus = Body(listOf(
            doubleArrayOf(17.0, 0.03, 0.03, 0.03, 0.15),
            doubleArrayOf(15.5, 0.35, 0.30, 0.25, 0.12),
            doubleArrayOf(13.5, 0.60, 0.52, 0.42, 0.10),
            doubleArrayOf(11.5, 0.75, 0.70, 0.50, 0.08),
            doubleArrayOf(9.0, 0.85, 0.85, 0.58, 0.05),
            doubleArrayOf(5.0, 0.95, 0.90, 0.65, 0.0),
            doubleArrayOf(-3.0, 0.95, 0.90, 0.65, 0.0),
            doubleArrayOf(-9.0, 0.85, 0.80, 0.55, 0.0),
            doubleArrayOf(-13.5, 0.55, 0.60, 0.40, 0.0),
            doubleArrayOf(-15.7, 0.15, 0.25, 0.15, 0.0),
        ))
        fuselage(parts, body, fus, eye.x - 1.2, skin)
        // A narrow canopy on the spine, see-through.
        val canopy = Body(listOf(
            doubleArrayOf(13.6, 0.05, 0.05, 0.0, -0.44),
            doubleArrayOf(12.6, 0.45, 0.55, 0.0, -0.48),
            doubleArrayOf(11.3, 0.50, 0.95, 0.0, -0.63),
            doubleArrayOf(10.0, 0.48, 0.85, 0.0, -0.72),
            doubleArrayOf(8.8, 0.30, 0.45, 0.0, -0.80),
            doubleArrayOf(8.0, 0.05, 0.05, 0.0, -0.84),
        ))
        parts += Part(PartKind.CANOPY, mesh { loft(canopy, clearGlass, around = 16) })
        parts += pilot(eye, rgb(0.62f, 0.48f, 0.26f))

        for (side in listOf(-1.0, 1.0)) {
            // Chines: sharp shelves along the forward fuselage, blending into the wing.
            val chine = Planform(
                Vec3(16.0, side * 0.32, 0.05), Vec3(-4.0, side * 0.9, 0.02),
                Vec3(-3.8, side * 3.3, 0.02), Vec3(-4.6, side * 3.3, 0.02),
                0.22, 0.12, Vec3(0.0, 0.0, -1.0),
            )
            body.panelOf(chine, 0.0, 1.0, 0.0, 1.0, skin, nu = 6, nv = 8)

            val w = Planform(
                Vec3(-1.0, side * 0.9, 0.02), Vec3(-13.8, side * 0.9, 0.02),
                Vec3(-10.8, side * 8.45, 0.1), Vec3(-12.9, side * 8.45, 0.1),
                0.45, 0.12, Vec3(0.0, 0.0, -1.0),
            )
            body.panelOf(w, 0.0, 1.0, 0.0, 0.86, skin, nu = 8, nv = 6)
            body.panelOf(w, 0.0, 0.03, 0.86, 1.0, skin, nu = 1, nv = 1)
            body.panelOf(w, 0.5, 0.66, 0.86, 1.0, skin, nu = 1, nv = 1)
            body.panelOf(w, 0.98, 1.0, 0.86, 1.0, skin, nu = 1, nv = 1)
            parts += surface(PartKind.ELEVON, w, 0.03, 0.5, 0.86, 1.0, skinDark, side)
            parts += surface(PartKind.ELEVON, w, 0.66, 0.98, 0.86, 1.0, skinDark, side)
            body.box(w.at(1.0, 0.6) + Vec3(0.0, side * 0.04, 0.0), Vec3(0.10, 0.04, 0.04), if (side < 0) red else green)

            // Engine nacelles with the inlet spikes that make them ramjets at speed.
            val y = side * 5.4
            val nac = Body(listOf(
                doubleArrayOf(4.5, 0.85, 0.85, 0.85, 0.0, y),
                doubleArrayOf(3.0, 1.05, 1.05, 1.05, 0.0, y),
                doubleArrayOf(0.0, 1.2, 1.2, 1.2, 0.0, y),
                doubleArrayOf(-8.0, 1.25, 1.25, 1.25, 0.0, y),
                doubleArrayOf(-13.0, 1.2, 1.2, 1.2, 0.0, y),
                doubleArrayOf(-15.0, 1.0, 1.0, 1.0, 0.0, y),
            ))
            body.loft(nac, skin, around = 20, capFront = intake, capBack = hot)
            val spike = Body(listOf(
                doubleArrayOf(7.2, 0.02, 0.02, 0.02, 0.0, y),
                doubleArrayOf(5.5, 0.35, 0.35, 0.35, 0.0, y),
                doubleArrayOf(4.3, 0.62, 0.62, 0.62, 0.0, y),
            ))
            body.loft(spike, metal, around = 14)

            // All-moving fins on the nacelles, canted inwards.
            val up = Vec3(0.0, -side * 0.9, -3.2).normalized()
            val fin = Planform(
                Vec3(-8.6, y, -1.1), Vec3(-14.6, y, -1.1),
                Vec3(-12.6, y - side * 0.9, -4.3), Vec3(-14.9, y - side * 0.9, -4.3),
                0.3, 0.1, Vec3(0.0, side * 0.963, -0.271),
            )
            parts += Part(PartKind.RUDDER, mesh { panelOf(fin, 0.0, 1.0, 0.0, 1.0, skinDark, nu = 5, nv = 5) }, Vec3(-12.0, y, -1.1), up, side)
        }
        nozzles(parts, body, spec, 0.9, 0.7)
        parts += Part(PartKind.BODY, body.build())

        parts += gearLeg(spec, 0, 0.45, 0.38, pair(0.2), PartKind.NOSE_GEAR, Vec3.Y, Math.toRadians(95.0), 0.09)
        for (i in 1..2) {
            val side = sign(spec.gear[i].position.y)
            parts += gearLeg(spec, i, 0.1, 0.45, listOf(0.0 to -0.5, 0.0 to 0.0, 0.0 to 0.5), PartKind.MAIN_GEAR, Vec3.X, side * Math.toRadians(90.0), 0.12)
        }
        parts += cockpit(eye, 0.4, frame = false)
        parts += strobes(Vec3(-2.0, 0.0, 0.68), Vec3(-2.0, 0.0, -0.92))
        return parts
    }

    // ---- Heavy bomber ------------------------------------------------------------------

    private fun heavyBomber(spec: AircraftSpec): List<Part> {
        val skin = rgb(0.44f, 0.47f, 0.45f, 0.30f)
        val skinDark = skin.shade(0.88f)
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()
        val eye = spec.cockpit

        val fus = Body(listOf(
            doubleArrayOf(24.2, 0.05, 0.05, 0.05, 0.30),
            doubleArrayOf(23.2, 0.85, 0.75, 0.95, 0.25),
            doubleArrayOf(21.5, 1.30, 1.60, 1.55, 0.15),
            doubleArrayOf(20.5, 1.42, 2.05, 1.70, 0.12),
            doubleArrayOf(19.6, 1.50, 2.15, 1.80, 0.10),
            doubleArrayOf(17.5, 1.55, 2.15, 1.90, 0.0),
            doubleArrayOf(14.0, 1.55, 2.10, 1.95, 0.0),
            doubleArrayOf(5.0, 1.55, 2.05, 1.95, 0.0),
            doubleArrayOf(-5.0, 1.50, 2.00, 1.90, 0.0),
            doubleArrayOf(-12.0, 1.35, 1.85, 1.75, 0.0),
            doubleArrayOf(-18.0, 1.05, 1.60, 1.40, -0.10),
            doubleArrayOf(-22.0, 0.75, 1.25, 1.00, -0.30),
            doubleArrayOf(-24.6, 0.35, 0.60, 0.60, -0.60),
        ), power = 2.2)
        fuselage(parts, body, fus, eye.x - 1.2, skin) {
            windows(fus, eye.x + 1.6, eye.x + 0.6, 45.0, 135.0)
            windows(fus, eye.x + 0.55, eye.x - 0.9, 28.0, 58.0)
            windows(fus, eye.x + 0.55, eye.x - 0.9, 122.0, 152.0)
        }

        for (side in listOf(-1.0, 1.0)) {
            // A shoulder wing, swept 35 degrees, drooping a little to the tips.
            val w = Planform(
                Vec3(11.0, side * 1.4, -1.35), Vec3(-1.5, side * 1.4, -1.35),
                Vec3(-8.3, side * 28.2, -1.0), Vec3(-12.0, side * 28.2, -1.0),
                1.3, 0.35, Vec3(0.0, 0.0, -1.0),
            )
            body.panelOf(w, 0.0, 1.0, 0.0, 0.76, skin, nu = 10, nv = 6)
            body.panelOf(w, 0.0, 0.04, 0.76, 1.0, skin, nu = 1, nv = 2)
            body.panelOf(w, 0.55, 1.0, 0.76, 1.0, skin, nu = 4, nv = 2)
            parts += surface(PartKind.FLAP, w, 0.04, 0.55, 0.76, 1.0, skinDark, side)
            val sp = Planform(
                w.at(0.25, 0.5) + w.up * 0.36, w.at(0.25, 0.72) + w.up * 0.26,
                w.at(0.85, 0.5) + w.up * 0.17, w.at(0.85, 0.72) + w.up * 0.12,
                0.03, 0.03, w.up,
            )
            parts += surface(PartKind.SPOILER, sp, 0.0, 1.0, 0.0, 1.0, skinDark, side)
            body.box(w.at(1.0, 0.4) + Vec3(0.0, side * 0.05, 0.0), Vec3(0.10, 0.04, 0.04), if (side < 0) red else green)

            // Two twin-engine pods a side, hanging on pylons.
            for ((y, xf) in listOf(7.2 to 7.6, 13.5 to 4.0)) {
                val pod = Body(listOf(
                    doubleArrayOf(xf, 1.15, 0.62, 0.62, 2.0, side * y),
                    doubleArrayOf(xf - 0.8, 1.25, 0.70, 0.70, 2.0, side * y),
                    doubleArrayOf(xf - 4.6, 1.25, 0.70, 0.70, 2.0, side * y),
                    doubleArrayOf(xf - 6.0, 1.05, 0.55, 0.55, 2.0, side * y),
                ), power = 2.8)
                body.loft(pod, skinDark, around = 18, capFront = intake, capBack = hot)
                val u = (y - 1.4) / 26.8
                val wingLe = w.at(u, 0.0).x
                val wingBottom = w.at(u, 0.3).z + 0.2
                val pylon = Planform(
                    Vec3(xf - 1.0, side * y, 1.4), Vec3(xf - 5.2, side * y, 1.4),
                    Vec3(wingLe - 0.8, side * y, wingBottom), Vec3(wingLe - 4.8, side * y, wingBottom),
                    0.4, 0.4, Vec3.Y,
                )
                body.panelOf(pylon, 0.0, 1.0, 0.0, 1.0, skinDark, nu = 2, nv = 4)
                for (dy in listOf(-0.6, 0.6)) {
                    val n = Vec3(xf - 6.0, side * y + dy, 2.0)
                    body.cylinder(n + Vec3(0.5, 0.0, 0.0), n + Vec3(-0.3, 0.0, 0.0), 0.42, metal, 12, intake)
                }
            }

            // Tailplane with elevators.
            val st = Planform(
                Vec3(-17.8, side * 0.8, -0.3), Vec3(-24.0, side * 0.8, -0.3),
                Vec3(-22.6, side * 10.4, -0.3), Vec3(-24.9, side * 10.4, -0.3),
                0.55, 0.18, Vec3(0.0, 0.0, -1.0),
            )
            body.panelOf(st, 0.0, 1.0, 0.0, 0.7, skin, nu = 5, nv = 4)
            body.panelOf(st, 0.0, 0.05, 0.7, 1.0, skin, nu = 1, nv = 1)
            body.panelOf(st, 0.95, 1.0, 0.7, 1.0, skin, nu = 1, nv = 1)
            parts += surface(PartKind.ELEVATOR, st, 0.05, 0.95, 0.7, 1.0, skinDark, side)
        }

        val fin = Planform(
            Vec3(-14.0, 0.0, -1.9), Vec3(-24.3, 0.0, -1.9),
            Vec3(-21.4, 0.0, -10.2), Vec3(-24.8, 0.0, -10.2),
            0.7, 0.25, Vec3.Y,
        )
        body.panelOf(fin, 0.0, 1.0, 0.0, 0.78, skin, nu = 6, nv = 5)
        body.panelOf(fin, 0.0, 0.1, 0.78, 1.0, skin, nu = 1, nv = 1)
        body.panelOf(fin, 0.9, 1.0, 0.78, 1.0, skin, nu = 1, nv = 1)
        parts += surface(PartKind.RUDDER, fin, 0.1, 0.9, 0.78, 1.0, skinDark, 0.0, upward = true)
        parts += Part(PartKind.BODY, body.build())

        // Four main trucks in tandem under the fuselage, outriggers near the wingtips.
        for (i in 0..3) {
            parts += gearLeg(spec, i, 1.6, 0.55, listOf(-0.7 to 0.0, 0.7 to 0.0), if (i < 2) PartKind.NOSE_GEAR else PartKind.MAIN_GEAR, Vec3.Y, Math.toRadians(92.0), 0.15)
        }
        for (i in 4..5) parts += gearLeg(spec, i, -0.95, 0.35, listOf(0.0 to 0.0), PartKind.MAIN_GEAR, Vec3.Y, Math.toRadians(-90.0), 0.08)
        parts += cockpit(eye, 0.9)
        parts += strobes(fin.at(1.0, 0.5) + Vec3(0.0, 0.0, -0.05), Vec3(0.0, 0.0, 1.97))
        return parts
    }

    // ---- Rocket plane ------------------------------------------------------------------

    private fun rocketPlane(spec: AircraftSpec): List<Part> {
        val skin = rgb(0.08f, 0.08f, 0.09f, 0.32f)
        val skinDark = rgb(0.06f, 0.06f, 0.07f, 0.30f)
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()
        val eye = spec.cockpit
        val split = eye.x - 1.2

        val fus = Body(listOf(
            doubleArrayOf(7.7, 0.03, 0.03, 0.03, 0.15),
            doubleArrayOf(6.8, 0.30, 0.30, 0.28, 0.12),
            doubleArrayOf(5.6, 0.52, 0.50, 0.45, 0.08),
            doubleArrayOf(4.4, 0.62, 0.60, 0.55, 0.05),
            doubleArrayOf(2.0, 0.68, 0.65, 0.60, 0.0),
            doubleArrayOf(-5.0, 0.68, 0.65, 0.60, 0.0),
            doubleArrayOf(-7.0, 0.62, 0.62, 0.55, 0.0),
        ))
        // A metal canopy with small windows, faired into the spine.
        val cab = Body(listOf(
            doubleArrayOf(6.2, 0.05, 0.05, 0.0, -0.35),
            doubleArrayOf(5.4, 0.38, 0.45, 0.0, -0.45),
            doubleArrayOf(4.6, 0.42, 0.55, 0.0, -0.50),
            doubleArrayOf(3.6, 0.38, 0.45, 0.0, -0.55),
            doubleArrayOf(2.4, 0.20, 0.20, 0.0, -0.60),
            doubleArrayOf(1.6, 0.05, 0.05, 0.0, -0.62),
        ))
        fuselage(parts, body, fus, split, skin) {
            loft(cab, skin, cab.front, split, 16)
            windows(cab, eye.x + 1.0, eye.x + 0.15, 35.0, 145.0)
            windows(cab, eye.x + 0.1, eye.x - 0.6, 18.0, 52.0)
            windows(cab, eye.x + 0.1, eye.x - 0.6, 128.0, 162.0)
        }
        body.loft(cab, skin, split, cab.back, 16)
        for (side in listOf(-1.0, 1.0)) {
            // Side fairings carrying the propellant lines.
            val tunnel = Body(listOf(
                doubleArrayOf(4.0, 0.05, 0.05, 0.05, 0.0, side * 0.62),
                doubleArrayOf(2.8, 0.30, 0.30, 0.30, 0.0, side * 0.62),
                doubleArrayOf(-6.0, 0.32, 0.32, 0.32, 0.0, side * 0.62),
                doubleArrayOf(-6.9, 0.20, 0.20, 0.20, 0.0, side * 0.62),
            ))
            body.loft(tunnel, skin, around = 14, capBack = skin)

            val w = Planform(
                Vec3(-0.4, side * 0.95, 0.05), Vec3(-3.8, side * 0.95, 0.05),
                Vec3(-2.6, side * 3.4, 0.05), Vec3(-3.8, side * 3.4, 0.05),
                0.22, 0.08, Vec3(0.0, 0.0, -1.0),
            )
            body.panelOf(w, 0.0, 1.0, 0.0, 0.75, skin, nu = 5, nv = 5)
            body.panelOf(w, 0.0, 0.05, 0.75, 1.0, skin, nu = 1, nv = 1)
            body.panelOf(w, 0.55, 1.0, 0.75, 1.0, skin, nu = 2, nv = 1)
            parts += surface(PartKind.FLAP, w, 0.05, 0.55, 0.75, 1.0, skinDark, side)
            body.box(w.at(1.0, 0.5) + Vec3(0.0, side * 0.03, 0.0), Vec3(0.08, 0.03, 0.03), if (side < 0) red else green)

            // All-moving tailplanes with anhedral: together for pitch, apart for roll.
            val st = Planform(
                Vec3(-4.4, side * 0.95, 0.25), Vec3(-7.3, side * 0.95, 0.25),
                Vec3(-6.5, side * 3.0, 0.8), Vec3(-7.6, side * 3.0, 0.8),
                0.18, 0.06, Vec3(0.0, 0.0, -1.0),
            )
            parts += Part(PartKind.STAB, mesh { panelOf(st, 0.0, 1.0, 0.0, 1.0, skinDark, nu = 4, nv = 4) }, Vec3(-5.9, side * 0.95, 0.25), Vec3.Y, side)

            // Speed brakes: panels on each side of the fin's root, opening outwards.
            val sb = mesh { box(Vec3(-6.6, side * 0.26, -1.05), Vec3(0.6, 0.03, 0.35), skinDark) }
            parts += Part(PartKind.SPEED_BRAKE, sb, Vec3(-6.0, side * 0.26, -1.05), Vec3(0.0, 0.0, side), side)
        }

        // Wedge-section fins above and below; the upper fin's outer part moves as the rudder.
        val fin = Planform(
            Vec3(-3.6, 0.0, -0.6), Vec3(-7.5, 0.0, -0.6),
            Vec3(-5.8, 0.0, -2.4), Vec3(-7.7, 0.0, -2.4),
            0.45, 0.25, Vec3.Y,
        )
        body.panelOf(fin, 0.0, 0.45, 0.0, 1.0, skin, nu = 3, nv = 5)
        parts += Part(PartKind.RUDDER, mesh { panelOf(fin, 0.45, 1.0, 0.0, 1.0, skinDark, nu = 3, nv = 5) }, Vec3(-6.6, 0.0, -1.4), Vec3(0.0, 0.0, -1.0))
        val ventral = Planform(
            Vec3(-4.6, 0.0, 0.55), Vec3(-7.4, 0.0, 0.55),
            Vec3(-6.2, 0.0, 1.1), Vec3(-7.5, 0.0, 1.1),
            0.4, 0.25, Vec3.Y,
        )
        body.panelOf(ventral, 0.0, 1.0, 0.0, 1.0, skin, nu = 2, nv = 4)
        nozzles(parts, body, spec, 0.52, 0.9)
        parts += Part(PartKind.BODY, body.build())

        parts += gearLeg(spec, 0, 0.4, 0.24, pair(0.15), PartKind.NOSE_GEAR, Vec3.Y, Math.toRadians(95.0), 0.06)
        for (i in 1..2) parts += gearLeg(spec, i, 0.45, 0.0, emptyList(), PartKind.MAIN_GEAR, Vec3.Y, Math.toRadians(-50.0), 0.06)
        parts += cockpit(eye, 0.32, frame = false)
        parts += strobes(fin.at(1.0, 0.5))
        return parts
    }

    /** Wingtip position helper for trails: [spec].wingtip on both sides. */
    fun wingtips(spec: AircraftSpec): List<Vec3> = listOf(Vec3(spec.wingtip.x, -spec.wingtip.y, spec.wingtip.z), spec.wingtip)
}
