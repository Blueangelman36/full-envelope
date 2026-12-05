package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Triangles with flat normals and per-vertex colour: 9 floats a vertex (position, normal, colour). */
class MeshBuilder {
    private var data = FloatArray(4096)
    private var size = 0

    private fun put(v: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    private fun vertex(p: Vec3, n: Vec3, c: FloatArray) {
        put(p.x.toFloat()); put(p.y.toFloat()); put(p.z.toFloat())
        put(n.x.toFloat()); put(n.y.toFloat()); put(n.z.toFloat())
        put(c[0]); put(c[1]); put(c[2])
    }

    fun tri(a: Vec3, b: Vec3, c: Vec3, color: FloatArray) {
        val n = ((b - a) cross (c - a)).normalized()
        vertex(a, n, color); vertex(b, n, color); vertex(c, n, color)
    }

    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, color: FloatArray) {
        tri(a, b, c, color)
        tri(a, c, d, color)
    }

    /** Axis-aligned box in the mesh's own frame. */
    fun box(center: Vec3, half: Vec3, color: FloatArray) {
        val (cx, cy, cz) = Triple(center.x, center.y, center.z)
        val (hx, hy, hz) = Triple(half.x, half.y, half.z)
        fun p(sx: Int, sy: Int, sz: Int) = Vec3(cx + sx * hx, cy + sy * hy, cz + sz * hz)
        quad(p(1, -1, -1), p(1, 1, -1), p(1, 1, 1), p(1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1), color)
        quad(p(-1, 1, -1), p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), color)
        quad(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1), p(1, -1, -1), color)
        quad(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1), color)
    }

    fun build(): FloatArray = data.copyOf(size)
}

private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

object Meshes {
    private val skin = rgb(0.52f, 0.55f, 0.58f)
    private val skinDark = rgb(0.40f, 0.43f, 0.46f)
    private val canopy = rgb(0.30f, 0.24f, 0.10f)
    private val nozzle = rgb(0.16f, 0.16f, 0.17f)
    private val tyre = rgb(0.08f, 0.08f, 0.08f)
    private val strut = rgb(0.70f, 0.70f, 0.72f)

    /**
     * A generic twin-tail stealth fighter in the body frame (x forward, y right, z down),
     * built from a lofted chined fuselage and flat panels. Low-poly on purpose: an
     * original shape, flat-shaded, cheap to draw on any phone.
     */
    fun fighter(): FloatArray {
        val m = MeshBuilder()
        // x, half width, height above centreline, depth below.
        val stations = listOf(
            doubleArrayOf(7.5, 0.55, 0.45, 0.40),
            doubleArrayOf(5.0, 0.95, 0.80, 0.60),
            doubleArrayOf(3.6, 1.15, 1.20, 0.65),
            doubleArrayOf(1.6, 1.60, 1.05, 0.80),
            doubleArrayOf(0.0, 1.90, 0.75, 0.85),
            doubleArrayOf(-4.0, 2.10, 0.65, 0.80),
            doubleArrayOf(-8.0, 1.70, 0.55, 0.60),
            doubleArrayOf(-9.7, 1.40, 0.50, 0.50),
        )
        fun section(s: DoubleArray): List<Vec3> {
            val (x, hw, top, bot) = listOf(s[0], s[1], s[2], s[3])
            return listOf(
                Vec3(x, 0.0, -top),
                Vec3(x, 0.55 * hw, -0.75 * top),
                Vec3(x, hw, 0.0),
                Vec3(x, 0.6 * hw, 0.8 * bot),
                Vec3(x, 0.0, bot),
                Vec3(x, -0.6 * hw, 0.8 * bot),
                Vec3(x, -hw, 0.0),
                Vec3(x, -0.55 * hw, -0.75 * top),
            )
        }
        val rings = stations.map(::section)
        val tip = Vec3(9.8, 0.0, 0.1)
        val first = rings[0]
        for (i in first.indices) m.tri(tip, first[(i + 1) % 8], first[i], skinDark)
        for (r in 0 until rings.size - 1) {
            val a = rings[r]
            val b = rings[r + 1]
            for (i in 0 until 8) {
                val j = (i + 1) % 8
                val isCanopy = (r == 1 || r == 2) && (i == 7 || i == 0)
                m.quad(a[i], a[j], b[j], b[i], if (isCanopy) canopy else skin)
            }
        }
        val last = rings.last()
        val tail = Vec3(-9.7, 0.0, 0.0)
        for (i in last.indices) m.tri(tail, last[i], last[(i + 1) % 8], nozzle)

        for (side in listOf(-1.0, 1.0)) {
            // Wing
            m.quad(
                Vec3(2.0, side * 1.7, 0.05), Vec3(-3.6, side * 6.8, 0.15),
                Vec3(-5.6, side * 6.8, 0.15), Vec3(-6.0, side * 1.9, 0.05), skin,
            )
            // Horizontal tail
            m.quad(
                Vec3(-6.8, side * 1.6, 0.1), Vec3(-9.0, side * 4.3, 0.1),
                Vec3(-10.1, side * 4.3, 0.1), Vec3(-9.9, side * 1.6, 0.1), skinDark,
            )
            // Fins, canted 26 degrees outward
            val cant = Vec3(0.0, side * sin(Math.toRadians(26.0)), -cos(Math.toRadians(26.0))) * 3.0
            val rootLe = Vec3(-5.6, side * 1.4, -0.5)
            val rootTe = Vec3(-9.2, side * 1.4, -0.5)
            val tipLe = Vec3(-8.2, rootLe.y, rootLe.z) + cant
            val tipTe = Vec3(-9.8, rootLe.y, rootLe.z) + cant
            m.quad(rootLe, tipLe, tipTe, rootTe, skinDark)
            // Intake, a dark wedge on each side of the cockpit
            m.quad(
                Vec3(3.0, side * 1.25, -0.2), Vec3(3.0, side * 1.65, 0.5),
                Vec3(1.0, side * 1.95, 0.5), Vec3(1.0, side * 1.6, -0.3), nozzle,
            )
        }
        return m.build()
    }

    /** Wheels and struts, drawn while the gear is down. */
    fun gear(spec: AircraftSpec): FloatArray {
        val m = MeshBuilder()
        for (leg in spec.gear) {
            val top = 0.6
            val bottom = leg.position.z
            m.box(Vec3(leg.position.x, leg.position.y, (top + bottom - 0.35) / 2), Vec3(0.08, 0.08, (bottom - 0.35 - top) / 2), strut)
            m.box(Vec3(leg.position.x, leg.position.y, bottom - 0.35), Vec3(0.38, 0.16, 0.35), tyre)
        }
        return m.build()
    }

    /** A unit cone pointing back along -x, for the afterburner flame; scaled in the shader's model matrix. */
    fun flame(): FloatArray {
        val m = MeshBuilder()
        val color = rgb(1.0f, 0.55f, 0.15f)
        val n = 10
        val tip = Vec3(-1.0, 0.0, 0.0)
        for (i in 0 until n) {
            val a0 = 2 * Math.PI * i / n
            val a1 = 2 * Math.PI * (i + 1) / n
            m.tri(Vec3(0.0, 0.45 * cos(a0), 0.45 * sin(a0)), tip, Vec3(0.0, 0.45 * cos(a1), 0.45 * sin(a1)), color)
        }
        return m.build()
    }

    /**
     * The airfield and the country around it, in the world frame (x north, y east, z down).
     * The runway runs north from x = 0 to x = 3000. Random seed fixed: the same town every time.
     */
    fun scenery(): FloatArray {
        val m = MeshBuilder()
        val hangar = rgb(0.62f, 0.60f, 0.55f)
        val roof = rgb(0.35f, 0.38f, 0.40f)
        val concrete = rgb(0.55f, 0.55f, 0.52f)
        for (i in 0 until 4) {
            val x = 700.0 + i * 120.0
            m.box(Vec3(x, 170.0, -7.0), Vec3(45.0, 30.0, 7.0), hangar)
            m.box(Vec3(x, 170.0, -14.6), Vec3(46.0, 31.0, 0.6), roof)
        }
        // Control tower
        m.box(Vec3(1400.0, 130.0, -14.0), Vec3(4.0, 4.0, 14.0), concrete)
        m.box(Vec3(1400.0, 130.0, -30.0), Vec3(6.0, 6.0, 2.5), rgb(0.25f, 0.35f, 0.40f))

        // Towns and farms out to 15 km, so speed and height read at low level.
        val rnd = Random(2009)
        val colors = listOf(rgb(0.70f, 0.66f, 0.60f), rgb(0.60f, 0.35f, 0.30f), rgb(0.75f, 0.75f, 0.72f), rgb(0.45f, 0.42f, 0.40f))
        repeat(14) {
            val cx = rnd.nextDouble(-15000.0, 18000.0)
            val cy = rnd.nextDouble(-15000.0, 15000.0)
            if (cy in -600.0..600.0 && cx in -2000.0..5000.0) return@repeat
            repeat(40) {
                val x = cx + rnd.nextDouble(-700.0, 700.0)
                val y = cy + rnd.nextDouble(-700.0, 700.0)
                val h = rnd.nextDouble(4.0, if (rnd.nextDouble() < 0.1) 45.0 else 12.0)
                val w = rnd.nextDouble(6.0, 18.0)
                m.box(Vec3(x, y, -h / 2), Vec3(w, w * rnd.nextDouble(0.6, 1.4), h / 2), colors[rnd.nextInt(colors.size)])
            }
        }
        return m.build()
    }
}
