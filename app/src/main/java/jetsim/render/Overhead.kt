package jetsim.render

import jetsim.physics.Storm
import jetsim.physics.Storms
import jetsim.physics.Vec3
import jetsim.physics.Weather
import jetsim.physics.smoothstep
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The layer of cloud's own noise, as DECK_FS works it out from the same table (Meshes.noiseTable). */
class Overcast(private val table: FloatArray) {
    companion object {
        /** The noise repeats after this many metres: 240 patches of each size, all of which divide it. */
        const val PERIOD = 1152000.0
        /** The layer's underside is this far above the heaped clouds' base, and it is this deep, metres. */
        const val ABOVE_BASE_M = 150.0
        const val DEEP_M = 500.0
        /** The layer is solid where the noise is more than about this; DECK_FS has the numbers too. */
        fun cut(layer: Double) = 0.74 - 0.66 * layer
    }

    private fun noise(east: Double, north: Double, size: Double, channel: Int): Double {
        val n = Meshes.NOISE_N
        val x = east / size; val y = north / size
        val i = floor(x); val j = floor(y)
        fun ease(f: Double) = f * f * (3 - 2 * f)
        val fx = ease(x - i); val fy = ease(y - j)
        fun at(a: Int, b: Int) = table[(Math.floorMod(j.toInt() + b, n) * n + Math.floorMod(i.toInt() + a, n)) * 4 + channel].toDouble()
        return (at(0, 0) * (1 - fx) + at(1, 0) * fx) * (1 - fy) + (at(0, 1) * (1 - fx) + at(1, 1) * fx) * fy
    }

    fun thickness(east: Double, north: Double) = 0.50 * noise(east, north, 4800.0, 0) + 0.32 * noise(east, north, 1200.0, 1) + 0.18 * noise(east, north, 400.0, 2)

    /** How solid the layer is there, 0 (a hole) to 1. */
    fun solid(east: Double, north: Double, layer: Double): Double =
        if (layer <= 0) 0.0 else cut(layer).let { smoothstep(it - 0.05, it + 0.09, thickness(east, north)) }
}

/**
 * What the weather does to the picture from where the camera is, worked out once a frame: the
 * light, whether the camera is in cloud, how hard it rains there, and lightning.
 */
class Overhead(clear: Daylight, val weather: Weather, val drift: Vec3, eye: Vec3, timeS: Double, layer: Overcast) {
    private val height = -eye.z
    private val under = weather.baseM + Overcast.ABOVE_BASE_M
    private val over = under + Overcast.DEEP_M
    /** Seen from above the layer rather than from below. */
    val above = height > (under + over) / 2
    /** How far the layer's near side is above the camera, metres. */
    val deckHeight = (if (above) over else under) - height

    private val near = if (weather.thunder) Storms.nearness(eye, drift) else 0.0
    /** How hard it rains here, 0 to 1. A storm's rain falls mostly round the storm. */
    val rain = weather.rain * (if (weather.thunder) 0.45 + 0.55 * near.coerceIn(0.0, 1.0) else 1.0) * (1 - smoothstep(weather.baseM, weather.baseM + 400, height))
    /** How much of the sky is shut off by the layer overhead, 0 to 1. */
    val shut = smoothstep(0.0, 0.55, weather.layer) * (1 - smoothstep(under, over, height))
    /** How much sun gets through to here, 0 to 1. */
    val sunny = 1 - 0.95 * shut
    /** The camera is inside the layer: nothing to see but white. */
    val white = layer.solid(eye.y - drift.y, eye.x - drift.x, weather.layer) * smoothstep(under - 60, under + 60, height) * (1 - smoothstep(over - 90, over + 50, height))
    /** How heavy the clouds look. */
    val dark = (0.30 * weather.rain + (if (weather.thunder) 0.35 else 0.0) + 0.10 * weather.layer).coerceAtMost(0.7)
    /** How little of the high sky's own colour reaches the eye. */
    val veiled = max(white, shut)
    val cirrus = if (shut > 0.9) 0.0 else smoothstep(0.0, 0.3, weather.cover) * (1 - shut)
    val strike: Lightning.Strike? = if (weather.thunder) Lightning.at(timeS, eye, drift, weather.baseM) else null

    val light: Daylight = run {
        var l = if (shut > 0) clear.towards(clear.overcast(dark), shut.toFloat()) else clear
        if (white > 0) {
            val g = (clear.onLevelGround().average() * (0.62 + 0.33 * smoothstep(under, over, height)) * (1 - 0.3 * dark)).toFloat()
            val c = floatArrayOf(0.96f * g, 0.985f * g, 1.01f * g)
            // You can see about 250 m. The haze is given for sea level and thins with height, so it is made up for that.
            l = l.towards(Daylight(l.sun, FloatArray(3) { l.sunColour[it] * 0.15f }, l.skyLight, c, c, c, FloatArray(3), (0.012 * exp(height / 2200)).toFloat(), 1f, l.bright, l.lamps), white.toFloat())
        }
        val flash = 0.9f * (strike?.flash ?: 0.0).toFloat()
        // Heavy rain cuts the view to about 5 km.
        if (rain > 0 || flash > 0) {
            // By day a flash is a little more light; at night it is nearly all there is.
            val burst = flash * (1 - l.bright) * 0.34f
            fun lit(a: FloatArray, blue: Float) = floatArrayOf(a[0] * (1 + flash) + burst * 0.84f, a[1] * (1 + flash) + burst * 0.90f, a[2] * (1 + flash * blue) + burst * 1.10f)
            l = Daylight(l.sun, l.sunColour, lit(l.skyLight, 1.15f), lit(l.zenith, 1.1f), lit(l.horizon, 1.05f), lit(l.horizonSun, 1.05f), l.glow, l.haze + 6e-4f * rain.toFloat(), l.high, l.bright, l.lamps)
        }
        l
    }
}

/** Lightning, worked out from the time alone, so a paused flight stops it and tests can repeat it. */
object Lightning {
    /** A flash lasts this long, and its bolt this long, seconds. */
    private const val FLASH_S = 0.45
    private const val BOLT_S = 0.20
    /** There may be one in each stretch of this many seconds. */
    const val EVERY_S = 3.4

    /** [flash]: how bright the sky is with it where the camera is, 0 to 1. [bolt]: its path down, world axes; empty inside a cloud. */
    class Strike(val flash: Double, val bolt: List<Pair<Vec3, Vec3>>, val glow: Double)

    fun at(timeS: Double, eye: Vec3, drift: Vec3, baseM: Double): Strike? {
        val slot = floor(timeS / EVERY_S)
        val rnd = Random(slot.toLong() * 7919 + 17)
        rnd.nextInt()   // the first number of neighbouring seeds is nearly the same
        if (rnd.nextDouble() > 0.8) return null
        val age = timeS - slot * EVERY_S - rnd.nextDouble() * (EVERY_S - FLASH_S)
        if (age < 0 || age > FLASH_S) return null
        // Two or three strokes down the same path, each fading.
        val glow = max(exp(-age * 14), if (age > 0.11) 0.8 * exp(-(age - 0.11) * 11) else 0.0)
        val cell: Storm = Storms.ALL[rnd.nextInt(Storms.ALL.size)]
        val a = rnd.nextDouble() * 2 * PI
        val out = rnd.nextDouble() * 0.7 * cell.radius
        fun near(at: Double, here: Double) = at + Math.round((here - at) / Storms.TILE_M) * Storms.TILE_M
        val top = Vec3(near(cell.north + drift.x, eye.x) + out * cos(a), near(cell.east + drift.y, eye.y) + out * sin(a), -(baseM + 250))
        val away = (top - eye).length()
        val flash = glow * exp(-away / 14000)
        if (rnd.nextDouble() < 0.4 || age > BOLT_S) return Strike(flash, emptyList(), glow)
        val path = ArrayList<Pair<Vec3, Vec3>>()
        fun down(from: Vec3, to: Double, steps: Int, wild: Double, forks: Boolean) {
            var p = from
            var lean = Vec3((rnd.nextDouble() - 0.5) * wild, (rnd.nextDouble() - 0.5) * wild, 0.0)
            val step = (to - from.z) / steps
            for (k in 0 until steps) {
                lean = lean * 0.6 + Vec3((rnd.nextDouble() - 0.5) * wild, (rnd.nextDouble() - 0.5) * wild, 0.0)
                val q = p + lean * step + Vec3(0.0, 0.0, step)
                path += p to q
                if (forks && k % 5 == 3) down(q, q.z + step * 3.5, 5, wild * 1.6, false)
                p = q
            }
        }
        down(top, 0.0, 18, 1.1, true)
        return Strike(flash, path, glow)
    }

    /** The bolt as ribbons facing the camera, as [Trails] makes them. Returns the floats written. */
    fun build(s: Strike, eye: Vec3, out: FloatArray): Int {
        var n = 0
        for ((a, b) in s.bolt) n = ribbon(a - eye, b - eye, 0.9, 0.0016, s.glow.coerceAtMost(1.0), out, n)
        return n
    }
}

/** Rain close by, as streaks the way each drop crosses the camera's view while the shutter is open. */
object Rain {
    private const val DROPS = 2200
    /** Drops fill a cube of this side round the camera, metres. */
    private const val BOX_M = 36.0
    private const val FALL_MS = 8.0
    private const val SHUTTER_S = 0.018
    /** Drops nearer than this would be inside the cockpit. */
    private const val NEAR_M = 3.2
    private val at = Random(612).let { r -> DoubleArray(DROPS * 3) { r.nextDouble() * BOX_M } }

    /** Fills [out] as [Trails] does; [middle] is a point a little way ahead of the camera, [moving] is the camera's own velocity, [wind] the air's. */
    fun build(amount: Double, eye: Vec3, middle: Vec3, moving: Vec3, wind: Vec3, timeS: Double, out: FloatArray): Int {
        var n = 0
        val fall = Vec3(wind.x, wind.y, FALL_MS)
        val streak = (fall - moving) * SHUTTER_S
        // At speed each drop is a long faint line; much longer than this they look like scratches.
        val s = if (streak.length() > 1.3) streak * (1.3 / streak.length()) else streak
        fun wrap(v: Double) = v - floor(v / BOX_M + 0.5) * BOX_M
        for (i in 0 until (DROPS * min(1.0, 0.25 + 0.75 * amount)).toInt()) {
            val q = Vec3(wrap(at[3 * i] + fall.x * timeS - middle.x), wrap(at[3 * i + 1] + fall.y * timeS - middle.y), wrap(at[3 * i + 2] + fall.z * timeS - middle.z))
            val d = q.length()
            val p = q + middle - eye
            if (d > BOX_M / 2 || p.length() < NEAR_M + s.length() / 2) continue
            n = ribbon(p - s * 0.5, p + s * 0.5, 0.004, 0.0011, 0.38 * (0.5 + 0.5 * amount) * (1 - smoothstep(BOX_M * 0.3, BOX_M * 0.5, d)), out, n)
        }
        return n
    }
}

/**
 * A line from [a] to [b] (from the camera, world axes) as two triangles for TRAIL_VS: [halfM] metres each
 * side, or [share] of the distance if that is more, so that it never gets thinner than a pixel or so.
 */
private fun ribbon(a: Vec3, b: Vec3, halfM: Double, share: Double, alpha: Double, out: FloatArray, from: Int): Int {
    if (from + 30 > out.size) return from
    var n = from
    fun gl(v: Vec3) = Vec3(v.y, -v.z, -v.x)
    val p = gl(a); val q = gl(b)
    val side = ((q - p) cross p).let { if (it.length() < 1e-9) return from else it.normalized() }
    fun put(v: Vec3, across: Float) {
        out[n++] = v.x.toFloat(); out[n++] = v.y.toFloat(); out[n++] = v.z.toFloat()
        out[n++] = alpha.toFloat(); out[n++] = across
    }
    val sp = side * max(halfM, abs(p.length()) * share); val sq = side * max(halfM, abs(q.length()) * share)
    put(p + sp, 1f); put(p - sp, -1f); put(q - sq, -1f)
    put(p + sp, 1f); put(q - sq, -1f); put(q + sq, 1f)
    return n
}
