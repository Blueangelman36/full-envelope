package jetsim.physics

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The height of the ground anywhere in the world, in metres above sea level. Its inputs
 * are metres east and north of the runway's south end.
 *
 * The world: flat within 5 km of the home field's runway, rolling farmland hills (up to about 350 m)
 * beyond, lakes at sea level, and mountain country (up to about 3,300 m) from 30 km out.
 * There is always a mountain range 40–90 km north-east of the airfield. Round the other airports
 * ([Airport]) the land is levelled at the runway's height.
 *
 * **This function exists twice**: here, for the flight model, and as GLSL in
 * `render/Shaders.kt` (TERRAIN_GLSL), for drawing. The two must match number for number,
 * or the aircraft would land on ground drawn somewhere else. The hash is integer-only so
 * a phone's GPU computes exactly the same lattice values as the JVM.
 *
 * [spacing] is the drawing grid's spacing: octaves too fine for that grid are replaced
 * by their average so distant terrain doesn't shimmer. The flight model passes 0 (all
 * detail).
 */
object Terrain {
    /** No ground anywhere is higher than this; above it, contact checks are skipped. */
    const val MAX_HEIGHT_M = 4000.0

    /** Where the home field's runway is: a segment from (0, 0) to (0, 3000) in (east, north). */
    private const val RUNWAY_END_NORTH = 3000.0

    fun height(east: Double, north: Double, spacing: Double = 0.0): Double {
        var h = land(east, north, spacing)
        if (h == 0.0 && distanceToRunway(east, north) <= Airport.HOME.flatM) return 0.0
        for (a in LEVELLED) {
            // A coarse grid needs a wider level, or its triangles would cut through the runway.
            val flat = maxOf(a.flatM, 1.5 * spacing)
            h = a.elevationM + (h - a.elevationM) * smoothstep(flat, flat + a.blendM - a.flatM, a.distance(east, north))
        }
        return h
    }

    private val LEVELLED = Airport.entries - Airport.HOME

    /** How far from the nearest runway, for what must keep clear of one: the mountain strip's clearing is narrower, so it counts for more. */
    fun clearing(east: Double, north: Double): Double =
        minOf(distanceToRunway(east, north), Airport.LAKE.distance(east, north), Airport.STRIP.distance(east, north) * NARROW)

    const val NARROW = 2.2

    /** The height before any airport but the home field was built. */
    private fun land(east: Double, north: Double, spacing: Double): Double {
        val d = distanceToRunway(east, north)
        val flat = smoothstep(5000.0, 14000.0, d)
        if (flat <= 0.0) return 0.0

        val base = noise(east / 11000.0 + 3.7, north / 11000.0 + 9.1)
        var hill = 0.0
        var amp = 0.5
        var wl = 2400.0
        for (i in 0 until 4) {
            val n = noise(east / wl + i * 7.31, north / wl + i * 3.17)
            hill += amp * (0.5 + (n - 0.5) * octaveWeight(wl, spacing))
            amp *= 0.5
            wl *= 0.5
        }
        hill /= 0.9375
        val land = 25.0 + 420.0 * base * hill * hill

        val mreg = mountainRegion(east, north, d)
        var mtn = 0.0
        if (mreg > 0.0) {
            var ridge = 0.0
            amp = 0.5
            wl = 9000.0
            for (i in 0 until 5) {
                val n = noise(east / wl + i * 5.13 + 11.0, north / wl + i * 9.71)
                val r = 1.0 - abs(2.0 * n - 1.0)
                ridge += amp * (0.33 + (r * r - 0.33) * octaveWeight(wl, spacing))
                amp *= 0.5
                wl *= 0.5
            }
            ridge /= 0.96875
            mtn = mreg * mreg * (500.0 + 3000.0 * ridge * ridge)
        }
        val lake = lakeMask(east, north) * (1.0 - mreg)
        return flat * (land + mtn) * (1.0 - lake)
    }

    /** 0 outside the mountains, 1 deep inside them. */
    fun mountainRegion(east: Double, north: Double, distanceToRunway: Double = distanceToRunway(east, north)): Double {
        val anchor = 1.0 - smoothstep(15000.0, 45000.0, hypot(east - 25000.0, north - 55000.0))
        val random = smoothstep(0.52, 0.78, noise(east / 38000.0 + 5.2, north / 38000.0 + 1.3))
        return maxOf(random, anchor) * smoothstep(30000.0, 45000.0, distanceToRunway)
    }

    /** Above 0.5: a lake (the ground there is at sea level). */
    fun lakeMask(east: Double, north: Double): Double =
        smoothstep(0.75, 0.79, noise(east / 4800.0 + 41.3, north / 4800.0 + 17.9))

    /** From the home field's runway, which the whole country is laid out round. */
    fun distanceToRunway(east: Double, north: Double): Double =
        hypot(east, north - north.coerceIn(0.0, RUNWAY_END_NORTH))

    private fun octaveWeight(wavelength: Double, spacing: Double): Double =
        if (spacing <= 0.0) 1.0 else smoothstep(3.0 * spacing, 6.0 * spacing, wavelength)

    /** Value noise, 0..1, on a unit lattice, with quintic smoothing. */
    fun noise(x: Double, y: Double): Double {
        val fx0 = floor(x)
        val fy0 = floor(y)
        val ix = fx0.toInt()
        val iy = fy0.toInt()
        val fx = x - fx0
        val fy = y - fy0
        val ux = fx * fx * fx * (fx * (fx * 6.0 - 15.0) + 10.0)
        val uy = fy * fy * fy * (fy * (fy * 6.0 - 15.0) + 10.0)
        val a = lattice(ix, iy)
        val b = lattice(ix + 1, iy)
        val c = lattice(ix, iy + 1)
        val e = lattice(ix + 1, iy + 1)
        val ab = a + (b - a) * ux
        val ce = c + (e - c) * ux
        return ab + (ce - ab) * uy
    }

    /** A pseudo-random 0..1 per lattice point, from 32-bit integer arithmetic only. */
    fun lattice(x: Int, y: Int): Double {
        var h = ((x + 65536) * 0x8da6b343.toInt()) xor ((y + 65536) * 0xd8163841.toInt())
        h = (h xor (h ushr 13)) * 0x85ebca6b.toInt()
        h = h xor (h ushr 16)
        return (h and 0xffffff).toDouble() / 16777215.0
    }
}
