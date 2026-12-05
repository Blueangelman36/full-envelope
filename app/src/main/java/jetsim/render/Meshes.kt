package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.FlightSim
import jetsim.physics.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Triangles with flat normals and per-vertex colour: 10 floats a vertex (position,
 * normal, colour with gloss in the fourth channel; see Shaders.LIT_FS).
 */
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
        put(c[0]); put(c[1]); put(c[2]); put(c[3])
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
        fun p(sx: Int, sy: Int, sz: Int) = Vec3(center.x + sx * half.x, center.y + sy * half.y, center.z + sz * half.z)
        quad(p(1, -1, -1), p(1, 1, -1), p(1, 1, 1), p(1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1), color)
        quad(p(-1, 1, -1), p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), color)
        quad(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1), p(1, -1, -1), color)
        quad(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1), color)
    }

    /** A four-sided pyramid standing on z = baseZ (z down): a tree, seen from a fast jet. */
    fun pyramid(base: Vec3, radius: Double, height: Double, color: FloatArray) {
        val top = base + Vec3(0.0, 0.0, -height)
        val c = listOf(Vec3(radius, 0.0, 0.0), Vec3(0.0, radius, 0.0), Vec3(-radius, 0.0, 0.0), Vec3(0.0, -radius, 0.0)).map { base + it }
        for (i in 0 until 4) tri(c[i], c[(i + 1) % 4], top, color)
    }

    /**
     * A tapered lifting surface (wing, tail, fin) with thickness: a ridge at 40% chord,
     * sharp leading and trailing edges. [up] is the unit direction of the top surface.
     */
    fun surface(rootLe: Vec3, rootTe: Vec3, tipLe: Vec3, tipTe: Vec3, up: Vec3, tRoot: Double, tTip: Double, color: FloatArray) {
        val rr = rootLe + (rootTe - rootLe) * 0.4
        val tr = tipLe + (tipTe - tipLe) * 0.4
        val rTop = rr + up * (tRoot / 2)
        val rBot = rr - up * (tRoot / 2)
        val tTop = tr + up * (tTip / 2)
        val tBot = tr - up * (tTip / 2)
        quad(rootLe, tipLe, tTop, rTop, color)
        quad(rTop, tTop, tipTe, rootTe, color)
        quad(rootLe, rBot, tBot, tipLe, color)
        quad(rBot, rootTe, tipTe, tBot, color)
        tri(tipLe, tipTe, tTop, color)
        tri(tipLe, tBot, tipTe, color)
    }

    fun build(): FloatArray = data.copyOf(size)
}

/** Colour with gloss (0 matt .. 1 glass; below 0 = a light, unlit). */
private fun rgb(r: Float, g: Float, b: Float, gloss: Float = 0.08f) = floatArrayOf(r, g, b, gloss)

private fun FloatArray.shade(f: Float) = floatArrayOf(this[0] * f, this[1] * f, this[2] * f, this[3])

object Meshes {
    private val skin = rgb(0.53f, 0.56f, 0.59f, 0.35f)
    private val skinDark = rgb(0.43f, 0.46f, 0.49f, 0.35f)
    private val canopy = rgb(0.32f, 0.25f, 0.10f, 1.0f)
    private val intake = rgb(0.07f, 0.07f, 0.08f, 0.1f)
    private val metal = rgb(0.24f, 0.24f, 0.26f, 0.45f)
    private val tyre = rgb(0.06f, 0.06f, 0.06f, 0.05f)
    private val strut = rgb(0.72f, 0.72f, 0.74f, 0.5f)

    /** Where each all-moving tailplane pivots (body frame); the renderer rotates them about y. */
    fun stabPivot(side: Double) = Vec3(-8.3, side * 1.7, 0.15)

    /**
     * An original twin-tail stealth fighter in the body frame (x forward, y right, z down):
     * a faceted, chined fuselage lofted through 13 stations, a glass canopy, caret intakes,
     * thick tapered wings, canted fins and twin nozzles. Flat-shaded on purpose: stealth
     * aircraft are faceted, and flat shading reads that way.
     */
    fun fighter(): FloatArray {
        val m = MeshBuilder()
        // x, half width, height above centreline, depth below.
        val stations = listOf(
            doubleArrayOf(9.0, 0.22, 0.18, 0.15),
            doubleArrayOf(8.0, 0.45, 0.36, 0.30),
            doubleArrayOf(6.8, 0.70, 0.55, 0.45),
            doubleArrayOf(5.4, 0.95, 0.70, 0.55),
            doubleArrayOf(4.0, 1.20, 0.78, 0.65),
            doubleArrayOf(2.6, 1.55, 0.80, 0.75),
            doubleArrayOf(1.0, 1.95, 0.76, 0.85),
            doubleArrayOf(-1.5, 2.15, 0.72, 0.85),
            doubleArrayOf(-4.5, 2.15, 0.68, 0.80),
            doubleArrayOf(-7.0, 1.90, 0.60, 0.65),
            doubleArrayOf(-8.8, 1.55, 0.52, 0.52),
            doubleArrayOf(-9.6, 1.35, 0.45, 0.45),
        )
        fun section(s: DoubleArray): List<Vec3> {
            val x = s[0]; val hw = s[1]; val top = s[2]; val bot = s[3]
            return listOf(
                Vec3(x, 0.0, -top),
                Vec3(x, 0.6 * hw, -0.85 * top),
                Vec3(x, hw, 0.05),
                Vec3(x, 0.75 * hw, 0.75 * bot),
                Vec3(x, 0.0, bot),
                Vec3(x, -0.75 * hw, 0.75 * bot),
                Vec3(x, -hw, 0.05),
                Vec3(x, -0.6 * hw, -0.85 * top),
            )
        }
        val rings = stations.map(::section)
        val tip = Vec3(9.8, 0.0, 0.02)
        for (i in 0 until 8) m.tri(tip, rings[0][(i + 1) % 8], rings[0][i], skinDark)
        val rnd = Random(22)
        for (r in 0 until rings.size - 1) {
            val a = rings[r]
            val b = rings[r + 1]
            for (i in 0 until 8) {
                val j = (i + 1) % 8
                // Slightly different tones panel to panel, like a real airframe's.
                val tone = 0.96f + rnd.nextFloat() * 0.08f
                m.quad(a[i], a[j], b[j], b[i], skin.shade(tone))
            }
        }
        val last = rings.last()
        val tail = Vec3(-9.6, 0.0, 0.0)
        for (i in 0 until 8) m.tri(tail, last[i], last[(i + 1) % 8], metal)

        // Canopy: a bubble lofted over the forward fuselage.
        val canopyStations = listOf(
            doubleArrayOf(6.0, 0.05, 0.02, 0.62),
            doubleArrayOf(5.2, 0.42, 0.34, 0.70),
            doubleArrayOf(4.2, 0.55, 0.55, 0.76),
            doubleArrayOf(3.0, 0.56, 0.56, 0.79),
            doubleArrayOf(2.0, 0.45, 0.40, 0.80),
            doubleArrayOf(1.2, 0.05, 0.02, 0.78),
        )
        fun arc(s: DoubleArray): List<Vec3> = (0..6).map { k ->
            val a = PI * k / 6
            Vec3(s[0], s[1] * cos(a), -s[3] - s[2] * sin(a))
        }
        val arcs = canopyStations.map(::arc)
        for (r in 0 until arcs.size - 1) for (k in 0 until 6) {
            m.quad(arcs[r][k], arcs[r][k + 1], arcs[r + 1][k + 1], arcs[r + 1][k], canopy)
        }

        for (side in listOf(-1.0, 1.0)) {
            // Wings
            m.surface(
                Vec3(2.2, side * 1.9, 0.05), Vec3(-5.8, side * 2.1, 0.05),
                Vec3(-3.7, side * 6.8, 0.12), Vec3(-5.7, side * 6.8, 0.12),
                Vec3(0.0, 0.0, -1.0), 0.40, 0.10, skin,
            )
            // Fins, canted 27 degrees outward
            val cant = Vec3(0.0, side * sin(Math.toRadians(27.0)), -cos(Math.toRadians(27.0)))
            val finUp = Vec3(0.0, cos(Math.toRadians(27.0)), side * sin(Math.toRadians(27.0)))
            val rootLe = Vec3(-5.0, side * 1.5, -0.55)
            val rootTe = Vec3(-9.0, side * 1.5, -0.55)
            m.surface(
                rootLe, rootTe,
                Vec3(-7.9, rootLe.y, rootLe.z) + cant * 3.1, Vec3(-9.5, rootLe.y, rootLe.z) + cant * 3.1,
                finUp, 0.26, 0.08, skinDark,
            )
            // Caret intake mouths beside the cockpit
            m.quad(
                Vec3(3.2, side * 1.25, -0.40), Vec3(2.6, side * 1.88, -0.35),
                Vec3(2.4, side * 1.84, 0.66), Vec3(3.0, side * 1.20, 0.62), intake,
            )
            // Nozzles
            m.box(Vec3(-9.85, side * 0.72, 0.0), Vec3(0.40, 0.46, 0.33), metal)
            m.box(Vec3(-10.26, side * 0.72, 0.0), Vec3(0.02, 0.36, 0.24), intake)
        }
        return m.build()
    }

    /** One all-moving tailplane, [side] -1 left or +1 right. */
    fun stab(side: Double): FloatArray {
        val m = MeshBuilder()
        m.surface(
            Vec3(-6.9, side * 1.7, 0.15), Vec3(-9.8, side * 1.7, 0.15),
            Vec3(-8.9, side * 4.4, 0.15), Vec3(-10.1, side * 4.4, 0.15),
            Vec3(0.0, 0.0, -1.0), 0.22, 0.06, skinDark,
        )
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

    /**
     * The afterburner plume, one unit long, pointing back along -x: rings whose radius and
     * brightness pulse four times along its length (shock diamonds). The fourth colour
     * channel is opacity here, fading to nothing at the tail.
     */
    fun flame(): FloatArray {
        val m = MeshBuilder()
        val rings = 28
        val segments = 12
        fun ring(k: Int): Pair<List<Vec3>, FloatArray> {
            val x = k.toDouble() / rings
            val diamond = 0.5 + 0.5 * cos(x * 2 * PI * 4)
            val r = 0.42 * (1 - 0.6 * x) * (1 + 0.16 * diamond)
            val pts = (0 until segments).map { s ->
                val a = 2 * PI * s / segments
                Vec3(-x, r * cos(a), r * sin(a))
            }
            val hot = (1 - x).toFloat()
            val glow = (0.75 + 0.25 * diamond).toFloat()
            val color = floatArrayOf(
                1.0f * glow,
                (0.35f + 0.55f * hot * hot) * glow,
                (0.10f + 0.55f * hot * hot * hot) * glow,
                (1 - x).toFloat() * (0.55f + 0.45f * diamond.toFloat()),
            )
            return Pair(pts, color)
        }
        for (k in 0 until rings) {
            val (a, ca) = ring(k)
            val (b, _) = ring(k + 1)
            for (s in 0 until segments) {
                val t = (s + 1) % segments
                m.quad(a[s], b[s], b[t], a[t], ca)
            }
        }
        return m.build()
    }

    /**
     * The airfield's buildings, lights and trees, and towns out to 15 km, in the world frame
     * (x north, y east, z down). The runway runs north from x = 0 to x = 3000. Fixed seed:
     * the same country every flight.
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

        // Trees in clumps around the airfield and along the field edges.
        val rnd = Random(2009)
        val treeColors = listOf(rgb(0.13f, 0.24f, 0.11f), rgb(0.16f, 0.28f, 0.12f), rgb(0.11f, 0.20f, 0.10f))
        repeat(70) {
            val cx = rnd.nextDouble(-4000.0, 7000.0)
            val cy = rnd.nextDouble(-4000.0, 4000.0)
            if (cy in -400.0..400.0 && cx in -1200.0..3400.0) return@repeat
            repeat(rnd.nextInt(8, 30)) {
                val px = cx + rnd.nextDouble(-120.0, 120.0)
                val py = cy + rnd.nextDouble(-120.0, 120.0)
                val h = rnd.nextDouble(8.0, 18.0)
                m.pyramid(Vec3(px, py, 0.0), h * 0.35, h, treeColors[rnd.nextInt(treeColors.size)])
            }
        }

        // Towns and farms out to 15 km, so speed and height read at low level.
        val colors = listOf(rgb(0.70f, 0.66f, 0.60f), rgb(0.60f, 0.35f, 0.30f), rgb(0.75f, 0.75f, 0.72f), rgb(0.45f, 0.42f, 0.40f))
        repeat(14) {
            val cx = rnd.nextDouble(-15000.0, 18000.0)
            val cy = rnd.nextDouble(-15000.0, 15000.0)
            if (cy in -600.0..600.0 && cx in -2000.0..5000.0) return@repeat
            repeat(40) {
                val bx = cx + rnd.nextDouble(-700.0, 700.0)
                val by = cy + rnd.nextDouble(-700.0, 700.0)
                val h = rnd.nextDouble(4.0, if (rnd.nextDouble() < 0.1) 45.0 else 12.0)
                val w = rnd.nextDouble(6.0, 18.0)
                val d = w * rnd.nextDouble(0.6, 1.4)
                val c = colors[rnd.nextInt(colors.size)]
                m.box(Vec3(bx, by, -h / 2), Vec3(w, d, h / 2), c)
                m.box(Vec3(bx, by, -h - 0.4), Vec3(w * 1.03, d * 1.03, 0.4), c.shade(0.75f))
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

    /** The aircraft's shadow: an ellipse 20 m by 16 m, same vertex layout as [airfield]. */
    fun shadow(): FloatArray {
        fun v(x: Double, y: Double) = floatArrayOf((x * 10).toFloat(), (y * 8).toFloat(), 0f, x.toFloat(), y.toFloat(), 0f)
        return v(-1.0, -1.0) + v(1.0, -1.0) + v(1.0, 1.0) + v(-1.0, -1.0) + v(1.0, 1.0) + v(-1.0, 1.0)
    }

    const val CLOUD_TILE_M = 32000.0

    /**
     * One square tile of fair-weather cumulus, [CLOUD_TILE_M] on a side, in the world
     * frame; the renderer repeats it around the camera. Each cloud is a cluster of
     * camera-facing puffs: 7 floats a vertex (centre, corner, size and shade).
     */
    fun cloudTile(): FloatArray {
        val out = ArrayList<Float>()
        val rnd = Random(1903)
        repeat(55) {
            val cx = rnd.nextDouble(0.0, CLOUD_TILE_M)
            val cy = rnd.nextDouble(0.0, CLOUD_TILE_M)
            val base = rnd.nextDouble(1700.0, 2300.0)
            val size = rnd.nextDouble(350.0, 1000.0)
            repeat(rnd.nextInt(9, 18)) {
                val a = rnd.nextDouble(0.0, 2 * PI)
                val d = size * kotlin.math.sqrt(rnd.nextDouble())
                val px = cx + cos(a) * d
                val py = cy + sin(a) * d * 0.8
                val rise = (1 - d / size) * size * 0.45 * rnd.nextDouble(0.5, 1.0)
                val pz = -(base + rise)
                val r = rnd.nextDouble(0.22, 0.42) * size
                val shade = rnd.nextDouble(0.85, 1.05).toFloat()
                for ((u, v) in listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0)) {
                    out += listOf(px.toFloat(), py.toFloat(), pz.toFloat(), u.toFloat(), v.toFloat(), r.toFloat(), shade)
                }
            }
        }
        return out.toFloatArray()
    }
}
