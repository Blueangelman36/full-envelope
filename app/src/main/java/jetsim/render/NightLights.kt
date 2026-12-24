package jetsim.render

import jetsim.physics.FlightSim
import jetsim.physics.Terrain
import jetsim.physics.Vec3
import jetsim.physics.rad
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Lamps for LAMP_VS, [FLOATS] numbers each: where, colour and strength, the way it faces, and a glide-slope light's angle. */
internal class Lamps {
    companion object {
        const val FLOATS = 10
        val LAYOUT = intArrayOf(3, 4, 3)
        val WHITE = floatArrayOf(1.0f, 0.93f, 0.78f)
        val AMBER = floatArrayOf(1.0f, 0.62f, 0.16f)
        val RED = floatArrayOf(1.0f, 0.10f, 0.05f)
        val GREEN = floatArrayOf(0.12f, 1.0f, 0.42f)
        val BLUE = floatArrayOf(0.14f, 0.30f, 1.0f)
    }

    private val out = ArrayList<Float>()

    /** [north] and [east] are the way it faces, in the frame it is drawn in; both 0 if it shines all round. */
    fun add(at: Vec3, colour: FloatArray, strength: Double, north: Double = 0.0, east: Double = 0.0, angle: Double = 0.0) {
        out += at.x.toFloat(); out += at.y.toFloat(); out += at.z.toFloat()
        for (c in colour.take(3)) out += c
        out += strength.toFloat()
        out += north.toFloat(); out += east.toFloat(); out += angle.toFloat()
    }

    fun build() = out.toFloatArray()
}

/** Everything that shines by itself at night, other than lit windows, which are in the models, and what the ground shader paints. */
internal object NightLights {
    /** The four glide-slope lights turn from red to white at these angles, degrees: two of each is 3 degrees. */
    val GLIDE_SLOPE = listOf(3.5, 3.17, 2.83, 2.5)

    /** The glide-slope lights of both ends of a runway. Shown by day too, as real ones are. */
    fun glideSlope(field: Field): FloatArray = Lamps().apply {
        for ((x, side, way) in listOf(Triple(field.aim, -1.0, -1.0), Triple(field.airport.lengthM - field.aim, 1.0, 1.0)))
            for ((k, angle) in GLIDE_SLOPE.withIndex()) add(Vec3(x + way * 0.7, side * (papiY(k)), -0.8), Lamps.WHITE, 5.0, north = way, angle = sin(angle.rad()))
    }.build()

    /** How far from the runway's middle the glide-slope light [k] is; the first is the nearest the runway. */
    fun papiY(k: Int) = 32.0 + 9.0 * k

    /** The runway's, the approach's and the taxiways' lights, in the runway's own frame: x along it from its start, y to the right. */
    fun field(field: Field): FloatArray = Lamps().apply {
        val l = field.airport.lengthM
        val hw = FlightSim.RUNWAY_WIDTH_M / 2 + 1.0
        var x = 0.0
        while (x <= l) {
            for (s in listOf(-1.0, 1.0)) {
                // Amber over the last 600 m, whichever way you are going.
                add(Vec3(x, s * hw, -0.7), if (x > l - 600) Lamps.AMBER else Lamps.WHITE, 1.3, north = -1.0)
                add(Vec3(x, s * hw, -0.7), if (x < 600) Lamps.AMBER else Lamps.WHITE, 1.3, north = 1.0)
            }
            x += 60.0
        }
        for (y in -20..20 step 4) for ((at, out) in listOf(-2.0 to -1.0, l + 2.0 to 1.0)) {
            add(Vec3(at, y.toDouble(), -0.6), Lamps.GREEN, 1.3, north = out)
            add(Vec3(at, y.toDouble(), -0.6), Lamps.RED, 1.0, north = -out)
        }
        for (k in 1..field.bars) for (y in if (k == 5) (-14..14 step 2) else (-2..2 step 1)) add(Vec3(-60.0 * k, y.toDouble(), -3.5), Lamps.WHITE, 1.5, north = -1.0)
        var t = 0.0
        while (field.taxiway && t <= l) {
            for (y in listOf(77.5, 102.5)) if (y < 100 || t !in field.apron) add(Vec3(t, y, -0.4), Lamps.BLUE, 0.30)
            t += 60.0
        }
        for (c in field.links) for (y in listOf(34.0, 52.0, 68.0)) for (s in listOf(-12.5, 12.5)) add(Vec3(c + s, y, -0.4), Lamps.BLUE, 0.30)
        // The apron's floodlights, and red lamps on what stands highest.
        for (m in field.masts) add(Vec3(m, 137.0, -20.0), Lamps.WHITE, 2.2)
        for (at in listOf(field.tower + Vec3(0.0, 0.0, -field.towerM - 6.5), field.tankLamp) + field.hangars.filterIndexed { i, _ -> i % 2 == 1 }.map { Vec3(it, 170.0, -23.5) }) add(at, Lamps.RED, 0.8)
    }.build()

    /** On top of the control tower: it turns, so it flashes white, then green. */
    fun beacon(field: Field, green: Boolean): FloatArray = Lamps().apply { add(field.tower + Vec3(0.0, 0.0, -field.towerM - 7.5), if (green) Lamps.GREEN else Lamps.WHITE, 14.0) }.build()

    /** How bright the beacon is at [timeS], and whether it is its green side: one flash every 2.5 seconds. */
    fun beaconAt(timeS: Double): Pair<Double, Boolean> {
        val turn = timeS / 5.0 - floor(timeS / 5.0)
        val half = turn * 2 - floor(turn * 2)
        return Pair((1 - abs(half - 0.5) / 0.075).coerceIn(0.0, 1.0), turn >= 0.5)
    }

    /**
     * The lamps among an aircraft's parts: every run of corners with a light's colour (gloss -1) that lie
     * close together is one lamp. So they are where the model has them, and move with the part.
     */
    fun of(part: Part, strength: Double): FloatArray {
        val m = part.mesh
        val lamps = Lamps()
        var n = 0; var sum = Vec3.ZERO; var first = Vec3.ZERO; var colour = floatArrayOf()
        fun close() { if (n > 0) lamps.add(sum * (1.0 / n), colour, strength); n = 0; sum = Vec3.ZERO }
        for (i in m.indices step 10) {
            if (m[i + 9] >= 0f || m[i + 9] < -1.5f) { close(); continue }
            val p = Vec3(m[i].toDouble(), m[i + 1].toDouble(), m[i + 2].toDouble())
            if (n > 0 && ((p - first).length() > 0.6 || (0..2).any { abs(m[i + 6 + it] - colour[it]) > 0.01f })) close()
            if (n == 0) { first = p; colour = floatArrayOf(m[i + 6], m[i + 7], m[i + 8]) }
            sum += p; n++
        }
        close()
        return lamps.build()
    }

    /** Points on the sky, GL axes, colour and brightness: mostly scattered evenly, some along the Milky Way. Not the real constellations. */
    fun stars(): FloatArray {
        val rnd = Random(1957)
        val out = ArrayList<Float>()
        // The Milky Way crosses the northern sky from low in the north-west to high in the east.
        val pole = Vec3(0.55, 0.52, 0.65).normalized()
        fun star(d: Vec3, bright: Double) {
            if (d.y < -0.35) return   // below even a rocket plane's horizon
            val warm = rnd.nextDouble()
            val c = if (warm < 0.25) floatArrayOf(1.0f, 0.84f, 0.66f) else if (warm < 0.6) floatArrayOf(1.0f, 0.97f, 0.92f) else floatArrayOf(0.78f, 0.87f, 1.0f)
            out += listOf(d.x.toFloat(), d.y.toFloat(), d.z.toFloat(), c[0], c[1], c[2], bright.toFloat())
        }
        fun any(): Vec3 { while (true) { val v = Vec3(rnd.nextDouble() * 2 - 1, rnd.nextDouble() * 2 - 1, rnd.nextDouble() * 2 - 1); if (v.length() in 0.1..1.0) return v.normalized() } }
        // Few bright ones, many faint: each magnitude fainter has about three times as many.
        repeat(1900) { star(any(), (0.13 * (1 - rnd.nextDouble()).pow(-0.52)).coerceAtMost(1.0)) }
        repeat(1700) {
            val v = any()
            star((v - pole * (v dot pole) + pole * (rnd.nextGaussian() * 0.13)).normalized(), 0.07 + 0.13 * rnd.nextDouble())
        }
        return out.toFloatArray()
    }
}

/**
 * The street lamps of every village within [REACH_M] of the camera, found a few villages a frame. The
 * ground shader paints the pools of light under them (`street` in TERRAIN_FS): the same lanes,
 * the same [STEP_M]. Change both together.
 */
internal class Towns {
    companion object {
        const val REACH_M = 18000.0
        const val STEP_M = 48.0
        const val LANES_M = 96.0
        private const val MOST = 12000
        private const val PER_FRAME = 5
        private val SODIUM = floatArrayOf(1.0f, 0.66f, 0.30f)
        private val LED = floatArrayOf(1.0f, 0.90f, 0.76f)

        /** The lamps of the village at the crossing ([cx], [cy]) of the pattern of roads: north, east and down of each; none if there is no village. */
        fun village(cx: Int, cy: Int): List<Vec3> {
            val pick = Villages.hash(Math.floorMod(cx, 20) + 61.0, Math.floorMod(cy, 20) + 61.0)
            if (pick >= Villages.SHARE) return emptyList()
            val size = 150.0 + 170.0 * (pick * 25.0).let { it - floor(it) }
            val out = ArrayList<Vec3>()
            fun lamp(ox: Double, oy: Double) {
                val (e, s) = Villages.unbend(cx * Villages.ROADS_M + ox, cy * Villages.ROADS_M + oy)
                if (hypot(ox, oy) + 200.0 * (Villages.noise(e / 150.0, -s / 150.0) - 0.5) > size || !Villages.dry(e, s)) return
                out += Vec3(-s, e, -(Terrain.height(e, -s) + 6.0))
            }
            for (i in -4..4) for (j in -8..8) {
                lamp(i * LANES_M, j * STEP_M)
                // Where two lanes cross, one lamp is enough.
                if (j % 2 != 0) lamp(j * STEP_M, i * LANES_M)
            }
            return out
        }
    }

    private val cells = HashMap<Pair<Int, Int>, List<Vec3>>()
    val data = FloatArray(MOST * Lamps.FLOATS)
    var floats = 0
        private set
    /** What [data] is measured from. */
    var origin = Vec3.ZERO
        private set

    /** Brings the lamps up to date for a camera at [eye]. True if [data] changed. */
    fun update(eye: Vec3): Boolean {
        val mx = floor(eye.y / Villages.ROADS_M + 0.5).toInt()
        val my = floor(-eye.x / Villages.ROADS_M + 0.5).toInt()
        val r = (REACH_M / Villages.ROADS_M).toInt() + 1
        val left = cells.keys.removeAll { (x, y) -> hypot((x - mx).toDouble(), (y - my).toDouble()) > r + 1.5 }
        var made = 0
        // The nearest first.
        for ((dx, dy) in around(r)) {
            val key = Pair(mx + dx, my + dy)
            if (key in cells) continue
            val lamps = village(key.first, key.second)
            cells[key] = lamps
            if (lamps.isNotEmpty() && ++made >= PER_FRAME) break
        }
        if (!left && made == 0) return false
        origin = Vec3(-my * Villages.ROADS_M, mx * Villages.ROADS_M, 0.0)
        var n = 0
        for (cell in cells.values) for ((k, p) in cell.withIndex()) {
            if (n + Lamps.FLOATS > data.size) break
            val c = if ((k * 7 + cell.size) % 5 == 0) LED else SODIUM
            data[n] = (p.x - origin.x).toFloat(); data[n + 1] = (p.y - origin.y).toFloat(); data[n + 2] = p.z.toFloat()
            data[n + 3] = c[0]; data[n + 4] = c[1]; data[n + 5] = c[2]; data[n + 6] = 1.05f
            data[n + 7] = 0f; data[n + 8] = 0f; data[n + 9] = 0f
            n += Lamps.FLOATS
        }
        floats = n
        return true
    }

    private var ring = emptyList<Pair<Int, Int>>()
    private fun around(r: Int): List<Pair<Int, Int>> {
        if (ring.isEmpty()) ring = (-r..r).flatMap { x -> (-r..r).map { y -> Pair(x, y) } }.filter { (x, y) -> sqrt((x * x + y * y).toDouble()) <= r + 0.5 }.sortedBy { (x, y) -> x * x + y * y }
        return ring
    }
}
