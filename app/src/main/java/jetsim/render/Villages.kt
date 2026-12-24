package jetsim.render

import jetsim.physics.Airport
import jetsim.physics.Terrain
import jetsim.physics.Vec3
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The villages near the airports, as houses that stand up. The ground shader paints a village at
 * four in ten of the places where two country roads cross, all over the world (TERRAIN_FS); this
 * works out the same ones with the same arithmetic, number for number, and puts a house on each
 * painted roof, beside its painted shadow. Change both together. `SceneryTest` checks the numbers
 * they share.
 */
internal object Villages {
    /** Villages within this of a runway get houses that stand up; from farther out the painted ones do. */
    private const val REACH_M = 7000.0
    const val ROADS_M = 2400.0
    const val PLOT_M = 32.0
    const val BEND_M = 460.0
    const val SHARE = 0.4
    const val HOUSES = 0.74

    /** A house: its middle (north, east), half its size along each, and two random numbers. */
    class House(val north: Double, val east: Double, val halfNorth: Double, val halfEast: Double, val h1: Double, val h2: Double)

    private fun fract(v: Float) = v - floor(v)

    /** `fhash` in NOISE_GLSL, in the same 32-bit arithmetic. */
    fun hash(x: Double, y: Double): Double {
        var a = fract(x.toFloat() * 0.1031f)
        var b = fract(y.toFloat() * 0.1031f)
        var c = a
        val d = a * (b + 33.33f) + b * (c + 33.33f) + c * (a + 33.33f)
        a += d; b += d; c += d
        return fract((a + b) * c).toDouble()
    }

    private val table by lazy { Meshes.noiseTable() }

    /** The first number of `tnoise` in TNOISE_GLSL. */
    fun noise(x: Double, y: Double): Double {
        val i = floor(x); val j = floor(y)
        fun at(di: Int, dj: Int) = table[(Math.floorMod(j.toInt() + dj, Meshes.NOISE_N) * Meshes.NOISE_N + Math.floorMod(i.toInt() + di, Meshes.NOISE_N)) * 4].toDouble()
        val u = (x - i).let { it * it * (3 - 2 * it) }; val v = (y - j).let { it * it * (3 - 2 * it) }
        val top = at(0, 0) + (at(1, 0) - at(0, 0)) * u
        return top + (at(0, 1) + (at(1, 1) - at(0, 1)) * u - top) * v
    }

    /** Where the point ([x], [y]) of the straight pattern of roads really lies: (east, south). */
    fun unbend(x: Double, y: Double): Pair<Double, Double> {
        var px = x; var py = y
        repeat(12) {
            val qx = px / 2400.0; val qy = py / 2400.0
            px = x - (Terrain.noise(qx + 311.0, qy + 311.0) - 0.5) * BEND_M
            py = y - (Terrain.noise(qx + 157.0, qy + 157.0) - 0.5) * BEND_M
        }
        return px to py
    }

    /** Whether houses may stand there: not in a lake, the mountains or the way of the runway. */
    fun dry(east: Double, south: Double): Boolean {
        val run = Terrain.distanceToRunway(east, -south)
        val hills = Terrain.mountainRegion(east, -south)
        val shore = ((run - 5000) / 1500).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
        if (Terrain.clearing(east, -south) <= 1500 || hills >= 0.15 || Terrain.lakeMask(east, -south) * (1 - hills) * shore >= 0.1) return false
        return !(abs(east) < 900 && south > -3400 && south < 400)
    }

    /** The houses of every village in reach of [airport], one list a village. */
    fun near(airport: Airport): List<List<House>> {
        val out = ArrayList<List<House>>()
        // The crossing of the straight pattern of roads that the airport is nearest.
        val mx = floor(airport.east / ROADS_M + 0.5).toInt()
        val my = floor(-airport.north / ROADS_M + 0.5).toInt()
        for (cx in mx - 5..mx + 5) for (cy in my - 5..my + 5) {
            val pick = hash(Math.floorMod(cx, 20) + 61.0, Math.floorMod(cy, 20) + 61.0)
            val (e, s) = unbend(cx * ROADS_M, cy * ROADS_M)
            if (pick >= SHARE || airport.distance(e, -s) > REACH_M) continue
            val size = 150.0 + 170.0 * (pick * 25.0).let { it - floor(it) }
            val houses = ArrayList<House>()
            for (i in -14..13) for (j in -14..13) {
                // The plot's number, and its middle on the straight pattern.
                val ix = Math.floorMod((cx * ROADS_M / PLOT_M).toInt() + i, 1500).toDouble()
                val iy = Math.floorMod((cy * ROADS_M / PLOT_M).toInt() + j, 1500).toDouble()
                val h1 = hash(ix + 5.0, iy + 5.0); val h2 = hash(ix + 91.0, iy + 91.0)
                if (h1 > HOUSES) continue
                fun part(v: Double) = v - floor(v)
                val ox = (i + 0.5) * PLOT_M + (part(h1 * 13.0) - 0.5) * 9.0
                val oy = (j + 0.5) * PLOT_M + (part(h2 * 13.0) - 0.5) * 9.0
                val (he, hs) = unbend(cx * ROADS_M + ox, cy * ROADS_M + oy)
                // Well inside the painted edge, so that no house stands in a field.
                if (hypot(ox, oy) + 200.0 * (noise(he / 150.0, -hs / 150.0) - 0.5) > size - 8.0 || !dry(he, hs)) continue
                val scale = 0.8 + 0.45 * part(h1 * 7.0)
                val wide = h2 < 0.5
                houses += House(-hs, he, (if (wide) 4.4 else 7.0) * scale, (if (wide) 7.0 else 4.4) * scale, h1, h2)
            }
            if (houses.isNotEmpty()) out += houses
        }
        return out
    }

    private fun rgb(r: Double, g: Double, b: Double) = floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat(), 0.1f)
    private val walls = listOf(rgb(0.55, 0.53, 0.48), rgb(0.45, 0.33, 0.28), rgb(0.58, 0.57, 0.54), rgb(0.42, 0.40, 0.37))
    // The same three as `tiles` in the ground shader.
    private val tiles = listOf(rgb(0.47, 0.30, 0.23), rgb(0.34, 0.345, 0.36), rgb(0.55, 0.52, 0.47))

    private val glass = floatArrayOf(0.14f, 0.17f, 0.19f, -2f)

    /** Adds them all to [m], measured from [airport]'s place, standing on the ground ([groundZ] of north and east). */
    fun build(m: MeshBuilder, airport: Airport, groundZ: (Double, Double) -> Double) {
        for (village in near(airport)) {
            for (h in village) {
                val base = groundZ(h.north, h.east) + 1.0
                val wall = 4.0 + 1.8 * h.h1
                val top = base - 1.0 - wall
                val kind = (h.h2 * 31.0).let { it - floor(it) }
                val roof = tiles[if (kind < 0.5) 0 else if (kind < 0.8) 1 else 2]
                val c = walls[(h.h1 * 1000).toInt() % walls.size]
                val n = h.halfNorth; val e = h.halfEast
                fun p(dn: Double, de: Double, z: Double) = Vec3(h.north - airport.north + dn, h.east - airport.east + de, z)
                // Walls, then a ridge along the longer side.
                m.quad(p(-n, -e, base), p(n, -e, base), p(n, -e, top), p(-n, -e, top), c)
                m.quad(p(n, e, base), p(-n, e, base), p(-n, e, top), p(n, e, top), c)
                m.quad(p(-n, e, base), p(-n, -e, base), p(-n, -e, top), p(-n, e, top), c)
                m.quad(p(n, -e, base), p(n, e, base), p(n, e, top), p(n, -e, top), c)
                // Two windows to a long side, a hand's breadth off the wall: dark glass by day, lit at night.
                for (s in listOf(-1.0, 1.0)) for (w in listOf(-0.45, 0.45)) {
                    val low = top + wall - 1.2; val high = low - 1.3
                    if (e > n) m.quad(p(s * (n + 0.08), w * e - 0.7, low), p(s * (n + 0.08), w * e + 0.7, low), p(s * (n + 0.08), w * e + 0.7, high), p(s * (n + 0.08), w * e - 0.7, high), glass)
                    else m.quad(p(w * n - 0.7, s * (e + 0.08), low), p(w * n + 0.7, s * (e + 0.08), low), p(w * n + 0.7, s * (e + 0.08), high), p(w * n - 0.7, s * (e + 0.08), high), glass)
                }
                val ridge = top - 0.65 * minOf(n, e)
                if (e > n) {
                    m.quad(p(-n, -e, top), p(0.0, -e, ridge), p(0.0, e, ridge), p(-n, e, top), roof)
                    m.quad(p(n, e, top), p(0.0, e, ridge), p(0.0, -e, ridge), p(n, -e, top), roof)
                    m.tri(p(-n, -e, top), p(n, -e, top), p(0.0, -e, ridge), c)
                    m.tri(p(n, e, top), p(-n, e, top), p(0.0, e, ridge), c)
                } else {
                    m.quad(p(-n, -e, top), p(n, -e, top), p(n, 0.0, ridge), p(-n, 0.0, ridge), roof)
                    m.quad(p(n, e, top), p(-n, e, top), p(-n, 0.0, ridge), p(n, 0.0, ridge), roof)
                    m.tri(p(-n, e, top), p(-n, -e, top), p(-n, 0.0, ridge), c)
                    m.tri(p(n, -e, top), p(n, e, top), p(n, 0.0, ridge), c)
                }
            }
        }
    }
}
