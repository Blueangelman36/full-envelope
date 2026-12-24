package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3
import jetsim.render.ModelKit.cap
import jetsim.render.ModelKit.duct
import jetsim.render.ModelKit.mark
import jetsim.render.ModelKit.mesh
import jetsim.render.ModelKit.mirrored
import jetsim.render.ModelKit.navLight
import jetsim.render.ModelKit.onWing
import jetsim.render.ModelKit.panelOf
import jetsim.render.ModelKit.plate
import jetsim.render.ModelKit.stitch
import jetsim.render.ModelKit.surface
import jetsim.render.ModelKit.wheel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The stealth fighter: a chined forebody between two slanted intakes, clipped diamond wings,
 * canted fins, hexagonal tailplanes on short booms and flat nozzles. Outlines follow a
 * public three-view drawing of the F-22 class, measured to about 0.1 m.
 */
internal object ModelFighter {
    private val skin = ModelKit.skin(0.56f, 0.58f, 0.60f)
    private val wing = skin.onWing()
    /** The paler border round every edge of the aircraft: radar-absorbent, no panel lines. */
    private val edge = rgb(0.61f, 0.63f, 0.645f, 0.20f)
    private val glass = rgb(0.60f, 0.47f, 0.20f, 1.0f)
    private val nozzlePaint = rgb(0.30f, 0.295f, 0.29f, 0.18f)

    // Half cross-section, one row a station:
    // x, spine z, shoulder (y, z), upper side (y, z), chine (y, z), lower corner (y, z), belly z.
    private val hull = Curve(listOf(
        doubleArrayOf(9.80, 0.10, 0.01, 0.11, 0.02, 0.12, 0.02, 0.14, 0.01, 0.16, 0.17),
        doubleArrayOf(9.45, 0.00, 0.08, 0.01, 0.16, 0.06, 0.20, 0.13, 0.09, 0.28, 0.29),
        doubleArrayOf(9.12, -0.13, 0.14, -0.11, 0.27, 0.00, 0.35, 0.12, 0.15, 0.37, 0.39),
        doubleArrayOf(8.51, -0.32, 0.22, -0.28, 0.43, -0.11, 0.54, 0.09, 0.22, 0.51, 0.53),
        doubleArrayOf(7.90, -0.47, 0.28, -0.42, 0.55, -0.20, 0.67, 0.04, 0.27, 0.59, 0.61),
        doubleArrayOf(7.28, -0.60, 0.33, -0.54, 0.64, -0.28, 0.77, 0.00, 0.30, 0.65, 0.67),
        doubleArrayOf(6.40, -0.68, 0.38, -0.62, 0.71, -0.35, 0.85, -0.05, 0.31, 0.72, 0.74),
        doubleArrayOf(5.45, -0.74, 0.45, -0.68, 0.76, -0.42, 0.90, -0.10, 0.30, 0.79, 0.81),
        doubleArrayOf(4.60, -0.84, 0.50, -0.74, 0.80, -0.48, 0.92, -0.14, 0.28, 0.85, 0.87),
        doubleArrayOf(4.00, -1.02, 0.46, -0.84, 0.95, -0.55, 1.15, -0.12, 0.40, 0.86, 0.88),
        doubleArrayOf(3.30, -1.08, 0.45, -0.90, 1.30, -0.55, 1.98, -0.05, 1.22, 0.86, 0.88),
        doubleArrayOf(2.40, -0.97, 0.48, -0.86, 1.36, -0.56, 2.08, -0.04, 1.30, 0.87, 0.88),
        doubleArrayOf(1.20, -0.85, 0.60, -0.81, 1.40, -0.56, 2.24, -0.02, 1.34, 0.87, 0.88),
        doubleArrayOf(-1.00, -0.81, 0.70, -0.80, 1.42, -0.55, 2.10, 0.00, 1.36, 0.86, 0.87),
        doubleArrayOf(-3.00, -0.80, 0.78, -0.79, 1.42, -0.52, 2.00, 0.02, 1.34, 0.78, 0.80),
        doubleArrayOf(-4.60, -0.74, 0.80, -0.75, 1.36, -0.46, 1.80, 0.04, 1.26, 0.62, 0.64),
        doubleArrayOf(-5.50, -0.62, 0.72, -0.66, 1.22, -0.42, 1.62, 0.05, 1.16, 0.52, 0.52),
    ))

    private fun half(x: Double): List<Pair<Double, Double>> = hull.at(x).let { s ->
        listOf(0.0 to s[1], s[2] to s[3], s[4] to s[5], s[6] to s[7], s[8] to s[9], 0.0 to s[10])
    }

    /** The belly's z at [x], [y]. */
    private fun belly(x: Double, y: Double): Double {
        val s = hull.at(x)
        val a = kotlin.math.abs(y)
        return if (a <= s[8]) s[10] + (s[9] - s[10]) * a / s[8] else s[9] + (s[7] - s[9]) * ((a - s[8]) / (s[6] - s[8])).coerceAtMost(1.0)
    }

    private fun wingPlan(side: Double) = Planform(listOf(
        Planform.Station(Vec3(1.45, side * 1.90, -0.03), Vec3(-6.05, side * 1.90, -0.03), 0.26, 0.22),
        Planform.Station(Vec3(0.55, side * 3.03, 0.00), Vec3(-5.78, side * 3.03, 0.00), 0.17, 0.13),
        Planform.Station(Vec3(-2.06, side * 6.05, 0.09), Vec3(-4.72, side * 6.05, 0.09), 0.065, 0.05),
        Planform.Station(Vec3(-2.78, side * 6.80, 0.12), Vec3(-3.97, side * 6.80, 0.12), 0.02, 0.02),
    ), ModelKit.UP)

    private fun tailPlan(side: Double) = Planform(listOf(
        Planform.Station(Vec3(-4.45, side * 1.30, 0.06), Vec3(-7.75, side * 1.30, 0.06), 0.10, 0.09),
        Planform.Station(Vec3(-5.85, side * 2.89, 0.06), Vec3(-9.15, side * 2.89, 0.06), 0.075, 0.07),
        Planform.Station(Vec3(-7.34, side * 4.52, 0.06), Vec3(-8.64, side * 4.52, 0.06), 0.02, 0.02),
    ), ModelKit.UP)

    private val cant = Math.toRadians(26.0)
    private fun finPlan(side: Double): Planform {
        val up = Vec3(0.0, side * sin(cant), -cos(cant))
        val root = Vec3(0.0, side * 1.58, -0.30)
        fun s(le: Double, te: Double, h: Double, t: Double) = Planform.Station(root + Vec3(le, 0.0, 0.0) + up * h, root + Vec3(te, 0.0, 0.0) + up * h, t, t)
        return Planform(listOf(s(-3.10, -7.35, 0.0, 0.15), s(-4.45, -6.02, 2.95, 0.045), s(-4.62, -5.86, 3.12, 0.015)), Vec3(0.0, side * cos(cant), sin(cant)))
    }

    private const val LEF_V = 0.13
    private const val TE_V = 0.74

    fun build(spec: AircraftSpec): List<Part> {
        val parts = mutableListOf<Part>()
        val body = MeshBuilder()

        // The hull. Creases: chine and lower corners (places 3, 4 and their mirrors 6, 7).
        val xs = hull.rings(9.80, -5.50, 0.65)
        body.stitch(xs.map { mirrored(it, half(it)) }, setOf(3, 4, 6, 7)) { r, _ -> if (xs[r] > 9.1) edge else skin }
        body.cap(mirrored(9.80, half(9.80)), edge, Vec3.X)
        body.cap(mirrored(-5.50, half(-5.50)), ModelKit.fanFace, ModelKit.BACK)

        for (side in listOf(-1.0, 1.0)) {
            intake(body, side)
            nozzle(body, side)
            // The boom outboard of the nozzle that carries the fin and tailplane.
            fun boom(x: Double, y0: Double, y1: Double, top: Double, bottom: Double) =
                listOf(Vec3(x, side * (y0 + y1) / 2, top), Vec3(x, side * y1, (top + bottom) / 2), Vec3(x, side * (y0 + y1) / 2, bottom), Vec3(x, side * y0, (top + bottom) / 2)).let { if (side < 0) listOf(it[0], it[3], it[2], it[1]) else it }
            body.stitch(listOf(boom(-4.2, 0.95, 1.95, -0.52, 0.70), boom(-6.0, 1.10, 1.70, -0.36, 0.48), boom(-7.72, 1.24, 1.36, 0.00, 0.12)), setOf(0, 1, 2, 3)) { _, _ -> skin }
        }

        for (side in listOf(-1.0, 1.0)) {
            val w = wingPlan(side)
            val u1 = w.us[1]; val u2 = w.us[2]; val mid = w.uAt(4.63)
            body.panelOf(w, 0.0, 1.0, LEF_V, TE_V, wing, nu = 8, nv = 5)
            body.panelOf(w, 0.0, 0.07, 0.0, LEF_V, edge, nu = 1, nv = 3)
            body.panelOf(w, u2, 1.0, 0.0, LEF_V, edge, nu = 2, nv = 3)
            body.panelOf(w, 0.0, u1, TE_V, 1.0, wing, nu = 1, nv = 2)
            body.panelOf(w, u2, 1.0, TE_V, 1.0, edge, nu = 1, nv = 2)
            parts += surface(PartKind.LEADING_EDGE_FLAP, w, 0.07, u2, 0.0, LEF_V, edge, side).let { p ->
                // A leading edge is hinged at its back, not its front.
                val (pivot, axis) = w.hinge(0.07, u2, LEF_V)
                Part(p.kind, p.mesh, pivot, axis, side)
            }
            parts += surface(PartKind.FLAPERON, w, u1, mid, TE_V, 1.0, edge, side)
            parts += surface(PartKind.AILERON, w, mid, u2, TE_V, 1.0, edge, side)
            body.navLight(w.at(1.0, 0.3), side)

            val f = finPlan(side)
            body.panelOf(f, 0.0, 1.0, 0.0, 0.70, wing, nu = 6, nv = 5)
            body.panelOf(f, 0.0, 0.06, 0.70, 1.0, wing, nu = 1, nv = 2)
            body.panelOf(f, 0.93, 1.0, 0.70, 1.0, edge, nu = 1, nv = 2)
            parts += surface(PartKind.RUDDER, f, 0.06, 0.93, 0.70, 1.0, edge, side, upward = true)
            for (s in listOf(true, false)) {
                body.mark(f, 0.06 to 0.004, 0.97 to 0.004, 0.97 to 0.11, 0.06 to 0.07, edge, s)
                body.mark(w, 0.10 to LEF_V, u2 to LEF_V, u2 to LEF_V + 0.05, 0.10 to LEF_V + 0.02, edge, s)
            }

            val st = tailPlan(side)
            parts += Part(PartKind.STAB, mesh {
                panelOf(st, 0.0, 1.0, 0.0, 1.0, wing, nu = 5, nv = 6)
                for (s in listOf(true, false)) {
                    mark(st, 0.0 to 0.004, 0.98 to 0.004, 0.98 to 0.20, 0.0 to 0.09, edge, s, 6)
                    mark(st, 0.0 to 0.90, 0.98 to 0.80, 0.98 to 0.99, 0.0 to 0.99, edge, s, 6)
                }
            }, Vec3(-7.0, side * 1.30, 0.06), Vec3.Y, side)
        }

        details(body)
        parts += Part(PartKind.BODY, body.build())
        parts += Part(PartKind.SPEED_BRAKE, mesh {
            // A panel on the spine behind the cockpit, hinged at its front edge.
            val z = hull.at(-0.4)[1]
            plate(listOf(Vec3(0.5, -0.42, z - 0.05), Vec3(0.5, 0.42, z - 0.05), Vec3(-1.5, 0.42, hull.at(-1.5)[1] - 0.03), Vec3(-1.5, -0.42, hull.at(-1.5)[1] - 0.03)), skin, ModelKit.UP)
        }, Vec3(0.5, 0.0, hull.at(0.5)[1] - 0.03), Vec3.Y)
        parts += Part(PartKind.CANOPY, canopy())
        parts += pilot(spec.cockpit)
        parts += Cockpits.build(spec, spec.cockpit)
        gear(spec, parts)

        parts += Part(PartKind.STROBES, mesh {
            for (side in listOf(-1.0, 1.0)) box(finPlan(side).at(1.0, 0.5), Vec3(0.08, 0.04, 0.05), ModelKit.white)
            box(Vec3(-1.0, 0.0, 0.89), Vec3(0.08, 0.08, 0.03), ModelKit.red)
        })
        parts += Part(PartKind.NOZZLE_GLOW, mesh {
            for (n in spec.nozzles) for ((x, k) in listOf(0.75 to 0.95f, 0.02 to 0.35f)) {
                val c = n + Vec3(x, 0.0, 0.0)
                quad(c + Vec3(0.0, -0.36, -0.20), c + Vec3(0.0, 0.36, -0.20), c + Vec3(0.0, 0.36, 0.20), c + Vec3(0.0, -0.36, 0.20), floatArrayOf(1.0f, 0.62f, 0.28f, k))
            }
        })
        return ModelKit.shaded(Markings.paint(parts, Markings.fighter()), spec.nozzles.map { it to 0.55 }).flatMap { if (it.kind == PartKind.BODY) noseApart(it, spec.cockpit.x - 0.75) else listOf(it) }
    }

    /**
     * The body in two: what reaches ahead of [x], round the pilot, is left out in the cockpit view,
     * where it came up through the floor. Cut after the shading, which has to see it whole.
     */
    private fun noseApart(body: Part, x: Double): List<Part> {
        val (nose, rest) = (0 until body.mesh.size / 30).partition { t -> (0..2).any { body.mesh[t * 30 + it * 10] > x } }
        fun of(kind: PartKind, triangles: List<Int>): Part {
            val out = FloatArray(triangles.size * 30)
            for ((i, t) in triangles.withIndex()) body.mesh.copyInto(out, i * 30, t * 30, t * 30 + 30)
            return Part(kind, out)
        }
        return listOf(of(PartKind.NOSE, nose), of(PartKind.BODY, rest))
    }

    /**
     * One intake and the trunk behind it: a parallelogram mouth raked back from its inner
     * top corner to its outer bottom one, standing off the forebody by a narrow gap.
     */
    private fun intake(m: MeshBuilder, side: Double) {
        fun ring(vararg p: Vec3) = p.map { Vec3(it.x, side * it.y, it.z) }.let { if (side < 0) listOf(it[1], it[0], it[3], it[2]) else it }
        // Inner top, outer top, outer bottom, inner bottom.
        val lip = ring(Vec3(4.95, 1.02, -0.24), Vec3(4.15, 1.80, -0.10), Vec3(3.62, 1.22, 0.86), Vec3(4.40, 0.50, 0.80))
        val s = hull.at(3.0)
        val back = ring(Vec3(3.0, 1.02, -0.68), Vec3(3.0, s[6], s[7]), Vec3(3.0, s[8], s[9]), Vec3(3.0, 0.30, 0.86))
        val near = ring(Vec3(3.9, 1.02, -0.50), Vec3(3.55, 1.95, -0.07), Vec3(3.30, 1.24, 0.87), Vec3(3.7, 0.42, 0.85))
        m.stitch(listOf(lip, near, back), setOf(0, 1, 2, 3)) { r, _ -> if (r == 0) edge else skin }
        m.duct(lip, 3.0, 0.05, edge, Vec3(0.0, -side * 0.45, 0.0), creases = setOf(0, 1, 2, 3))
    }

    /** One flat nozzle: upper and lower flaps ending in a shallow point, hollow between. */
    private fun nozzle(m: MeshBuilder, side: Double) {
        fun ring(x: Double, y0: Double, y1: Double, top: Double, bottom: Double): List<Vec3> {
            val a = minOf(side * y0, side * y1); val b = maxOf(side * y0, side * y1)
            return listOf(Vec3(x, a, top), Vec3(x, b, top), Vec3(x, b, bottom), Vec3(x, a, bottom))
        }
        val all = setOf(0, 1, 2, 3)
        m.stitch(listOf(ring(-4.6, 0.06, 1.14, -0.72, 0.62), ring(-5.7, 0.08, 1.12, -0.54, 0.46), ring(-6.55, 0.12, 1.08, -0.33, 0.33)), all) { r, _ -> if (r == 0) skin else nozzlePaint }
        m.stitch(listOf(ring(-4.9, 0.20, 1.00, -0.28, 0.28), ring(-6.0, 0.16, 1.04, -0.27, 0.27), ring(-6.55, 0.14, 1.06, -0.30, 0.30)), all, inward = true) { r, _ -> ModelKit.hot.shade(0.35f + 0.35f * r) }
        m.cap(ring(-4.9, 0.20, 1.00, -0.28, 0.28), ModelKit.fanFace, ModelKit.BACK)
        m.stitch(listOf(ring(-6.55, 0.12, 1.08, -0.33, 0.33), ring(-6.55, 0.14, 1.06, -0.30, 0.30)), all) { _, _ -> ModelKit.hot }
        // The pointed flaps, above and below the opening.
        for (s in listOf(-1.0, 1.0)) {
            val z = s * 0.33; val tip = Vec3(-7.05, side * 0.60, s * 0.22)
            val a = Vec3(-6.55, side * 0.12, z); val b = Vec3(-6.55, side * 1.08, z); val out = Vec3(0.0, 0.0, s)
            m.plate(listOf(a, b, tip), nozzlePaint, out)
            m.plate(listOf(a, b, tip).map { it - out * 0.03 }, ModelKit.hot, out * -1.0)
        }
    }

    /** A flat patch just under the belly. */
    private fun MeshBuilder.under(x0: Double, x1: Double, y0: Double, y1: Double, color: FloatArray) =
        plate(listOf(x0 to y0, x0 to y1, x1 to y1, x1 to y0).map { (x, y) -> Vec3(x, y, belly(x, y) + 0.014) }, color, Vec3.Z)

    /** Hatches, vents and seams that sit on the hull. */
    private fun details(m: MeshBuilder) {
        fun top(x: Double, y: Double): Vec3 {
            val h = half(x); val a = kotlin.math.abs(y)
            val i = (0 until 3).first { a <= h[it + 1].first || it == 2 }
            val t = ((a - h[i].first) / (h[i + 1].first - h[i].first)).coerceIn(0.0, 1.0)
            return Vec3(x, y, h[i].second + (h[i + 1].second - h[i].second) * t - 0.015)
        }
        fun patch(x0: Double, x1: Double, y0: Double, y1: Double, color: FloatArray, skew: Double = 0.0) =
            m.plate(listOf(top(x0, y0), top(x0 - skew, y1), top(x1 - skew, y1), top(x1, y0)), color, ModelKit.UP)
        val vent = rgb(0.17f, 0.17f, 0.18f, 0.10f)
        val bare = rgb(0.52f, 0.49f, 0.42f, 0.35f)
        for (s in listOf(-1.0, 1.0)) {
            // Bleed vents behind the cockpit, bypass doors over the ducts, and the exhaust shields.
            patch(3.15, 2.45, s * 0.52, s * 0.98, vent)
            patch(3.85, 3.45, s * 1.05, s * 1.28, vent, 0.25)
            patch(0.55, -0.20, s * 0.50, s * 1.05, edge)
            patch(-3.35, -4.40, s * 0.28, s * 1.02, bare)
            patch(4.35, 3.95, s * 0.62, s * 0.74, vent, 0.15)
        }
        patch(0.55, 0.05, -0.30, 0.30, edge)
        // Weapon bay doors down the belly, and a toothed joint across them.
        val seam = rgb(0.30f, 0.31f, 0.32f, 0.10f)
        fun under(x0: Double, x1: Double, y0: Double, y1: Double, color: FloatArray) = m.under(x0, x1, y0, y1, color)
        under(2.9, -1.2, -0.012, 0.012, seam)
        for (y in listOf(-0.62, 0.62)) under(2.9, -1.2, y - 0.012, y + 0.012, seam)
        for (x in listOf(2.9, -1.2)) under(x + 0.012, x - 0.012, -0.62, 0.62, seam)
        // A data probe either side of the nose.
        for (s in listOf(-1.0, 1.0)) m.cylinder(Vec3(7.55, s * 0.62, 0.20), Vec3(7.85, s * 0.72, 0.20), 0.018, ModelKit.metal, 6)
    }

    /** One long bubble of gold-tinted glass with no bow across it. */
    private fun canopy(): FloatArray {
        // x, half width, height of the top above the datum.
        val shape = Curve(listOf(
            doubleArrayOf(7.25, 0.03, -0.60), doubleArrayOf(6.85, 0.27, -0.84), doubleArrayOf(6.35, 0.42, -1.12),
            doubleArrayOf(5.70, 0.50, -1.33), doubleArrayOf(5.20, 0.51, -1.34), doubleArrayOf(4.60, 0.47, -1.25),
            doubleArrayOf(3.95, 0.28, -1.10), doubleArrayOf(3.60, 0.06, -1.04),
        ))
        val arc = 12
        val rings = shape.rings(7.25, 3.60, 0.35).map { x ->
            val s = shape.at(x)
            val base = hull.at(x).let { it[1] + 0.10 }
            // A closed ring: over the top from left to right, then back under, inside the hull.
            (0..arc).map { k -> val a = PI * k / arc; Vec3(x, -s[1] * cos(a), base + (s[2] - base) * sin(a)) }
        }
        return mesh {
            for (r in 0 until rings.size - 1) for (k in 0 until arc) {
                fun n(rr: Int, kk: Int): Vec3 {
                    val a = rings[(rr + 1).coerceAtMost(rings.size - 1)][kk] - rings[(rr - 1).coerceAtLeast(0)][kk]
                    val b = rings[rr][(kk + 1).coerceAtMost(arc)] - rings[rr][(kk - 1).coerceAtLeast(0)]
                    val v = (a cross b).normalized()
                    return if (!v.isFinite() || v.length() < 0.5) ModelKit.UP else if ((v dot Vec3(0.0, rings[rr][kk].y, -0.3)) < 0) v * -1.0 else v
                }
                quadN(rings[r][k], n(r, k), rings[r][k + 1], n(r, k + 1), rings[r + 1][k + 1], n(r + 1, k + 1), rings[r + 1][k], n(r + 1, k), glass)
            }
        }
    }

    /** The pilot and seat, seen through the canopy; [e] is the pilot's eye. */
    private fun pilot(e: Vec3) = Part(PartKind.PILOT, mesh {
        sphere(e + Vec3(-0.09, 0.0, 0.00), 0.15, rgb(0.70f, 0.71f, 0.70f, 0.45f))
        sphere(e + Vec3(-0.02, 0.0, 0.02), 0.13, rgb(0.05f, 0.05f, 0.07f, 0.9f))
        box(e + Vec3(-0.16, 0.0, 0.27), Vec3(0.15, 0.22, 0.12), rgb(0.26f, 0.29f, 0.22f))
        box(e + Vec3(-0.36, 0.0, 0.12), Vec3(0.07, 0.19, 0.25), rgb(0.10f, 0.10f, 0.11f))
        box(e + Vec3(0.95, 0.0, 0.33), Vec3(0.18, 0.28, 0.10), rgb(0.08f, 0.08f, 0.09f))
    })

    private fun gear(spec: AircraftSpec, parts: MutableList<Part>) {
        val strut = ModelKit.strut; val chrome = ModelKit.chrome
        for ((i, leg) in spec.gear.withIndex()) {
            val p = leg.position
            if (i == 0) {
                val pivot = Vec3(p.x, 0.0, 0.60)
                val r = 0.29
                val axle = Vec3(p.x, 0.0, p.z - r)
                parts += Part(PartKind.NOSE_GEAR, mesh {
                    val knee = pivot.z + 0.45 * (axle.z - pivot.z)
                    cylinder(pivot, Vec3(p.x, 0.0, knee + 0.05), 0.075, strut, 12)
                    cylinder(Vec3(p.x, 0.0, knee), axle, 0.05, chrome, 12)
                    cylinder(Vec3(p.x, 0.0, knee), Vec3(p.x + 0.65, 0.0, 0.62), 0.035, strut, 8)
                    for (s in listOf(-1.0, 1.0)) cylinder(Vec3(p.x, s * 0.13, axle.z - 0.36), Vec3(p.x, s * 0.13, axle.z), 0.03, strut, 8)
                    box(Vec3(p.x, 0.0, axle.z - 0.37), Vec3(0.05, 0.16, 0.04), strut)
                    wheel(axle, r, 0.10)
                    for (s in listOf(-1.0, 1.0)) box(Vec3(p.x + 0.10, s * 0.10, knee), Vec3(0.03, 0.06, 0.06), ModelKit.white)
                }, pivot, Vec3.Y, 0.0, i, travel = Math.toRadians(95.0))
                parts += ModelKit.gearBay(PartKind.NOSE_GEAR) { under(p.x + 1.65, p.x - 0.15, -0.27, 0.27, ModelKit.bay) }
                for (side in listOf(-1.0, 1.0)) {
                    fun q(x: Double) = Vec3(x, side * 0.28, belly(x, 0.28) + 0.03)
                    parts += ModelKit.door(PartKind.NOSE_DOOR, q(p.x + 1.65), q(p.x - 0.15), Vec3(0.0, -side * 0.27, 0.0), side, skin)
                }
            } else {
                val side = if (p.y < 0) -1.0 else 1.0
                val pivot = Vec3(p.x, p.y - side * 0.12, 0.60)
                val r = 0.43
                val axle = Vec3(p.x, p.y + side * 0.14, p.z - r)
                parts += Part(PartKind.MAIN_GEAR, mesh {
                    val foot = Vec3(p.x, p.y - side * 0.05, axle.z)
                    val knee = pivot + (foot - pivot) * 0.55
                    cylinder(pivot, knee, 0.095, strut, 12)
                    cylinder(knee, foot, 0.065, chrome, 12)
                    cylinder(foot, axle, 0.055, strut, 10)
                    cylinder(knee, Vec3(p.x, p.y - side * 0.75, 0.70), 0.045, strut, 8)
                    cylinder(knee, Vec3(p.x + 0.55, p.y - side * 0.10, 0.62), 0.035, strut, 8)
                    wheel(axle, r, 0.15)
                }, pivot, Vec3.X, side, i, travel = side * Math.toRadians(90.0))
                parts += ModelKit.gearBay(PartKind.MAIN_GEAR) { under(p.x + 1.2, p.x - 1.2, side * 0.70, side * 1.95, ModelKit.bay) }
                fun q(x: Double) = Vec3(x, side * 1.92, belly(x, 1.92) + 0.03)
                val across = Vec3(0.0, -side * 1.18, belly(p.x, 0.74) - belly(p.x, 1.92))
                parts += ModelKit.door(PartKind.MAIN_DOOR, q(p.x + 1.2), q(p.x - 1.2), across, side, skin, 78.0)
            }
        }
    }
}
