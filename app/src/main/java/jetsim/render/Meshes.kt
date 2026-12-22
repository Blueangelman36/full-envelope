package jetsim.render

import jetsim.physics.FlightSim
import jetsim.physics.Terrain
import jetsim.physics.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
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
        triN(a, na, b, nb, c, nc, color, color, color)
        triN(a, na, c, nc, d, nd, color, color, color)
    }

    /**
     * A smooth-shaded triangle, wound to agree with its normals. The lit shader turns the
     * normal round on a back face, so a mirrored panel wound the other way was lit from
     * underneath: the right half of every aircraft was dark until 2026-12-22. Each corner
     * has its own colour.
     */
    fun triN(a: Vec3, na: Vec3, b: Vec3, nb: Vec3, c: Vec3, nc: Vec3, ca: FloatArray, cb: FloatArray, cc: FloatArray) {
        val backwards = (((b - a) cross (c - a)) dot (na + nb + nc)) < 0
        vertex(a, na, ca)
        if (backwards) { vertex(c, nc, cc); vertex(b, nb, cb) } else { vertex(b, nb, cb); vertex(c, nc, cc) }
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
    FLAP, ELEVON, ELEVATOR,
    /** The outer wing of an aircraft whose tips fold down: it turns with the "sweep". */
    WINGTIP,
    SPOILER, DRAG_RUDDER_UPPER, DRAG_RUDDER_LOWER,
    NOSE_GEAR, MAIN_GEAR, NOSE_DOOR, MAIN_DOOR,
    STROBES, NOZZLE_GLOW,
    /** What a bomber carries the rocket plane on: only there on a wing drop. */
    PYLON,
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

    /** Entries along a side of [noiseTable]. The ground's fine pattern sizes are 200 m / n because of it (see TERRAIN_FS). */
    const val NOISE_N = 240

    /** Random numbers for the ground's patterns: four to an entry, the same every run. */
    fun noiseTable(): FloatArray = Random(1066).let { rnd -> FloatArray(NOISE_N * NOISE_N * 4) { rnd.nextFloat() } }

    /** Texels along a side of [cloudShadows]; each covers 125 m. */
    const val CLOUD_MAP_N = 256

    /** How much sun each part of the [tile] from [cloudTile] stops, 0 to 1: rows run north, columns east. */
    fun cloudShadows(tile: FloatArray): FloatArray {
        val out = FloatArray(CLOUD_MAP_N * CLOUD_MAP_N)
        val m = CLOUD_TILE_M / CLOUD_MAP_N
        for (k in tile.indices step 42) {   // six vertices of seven floats a puff
            val r = tile[k + 5] * 1.05
            val n = tile[k] / m - 0.5
            val e = tile[k + 1] / m - 0.5
            val w = max(r / m, 1.0)   // at least a texel, or the smallest puffs would miss them all
            for (i in floor(n - w).toInt()..ceil(n + w).toInt()) for (j in floor(e - w).toInt()..ceil(e + w).toInt()) {
                val d2 = ((i - n) * (i - n) + (j - e) * (j - e)) / (w * w)
                if (d2 >= 1) continue
                val at = Math.floorMod(i, CLOUD_MAP_N) * CLOUD_MAP_N + Math.floorMod(j, CLOUD_MAP_N)
                out[at] = 1 - (1 - out[at]) * (1 - 0.75 * (1 - d2)).toFloat()
            }
        }
        return out
    }
}
