package jetsim.physics

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The weather as set on the Environment page. Immutable: a change makes a new one.
 *
 * @property cover how much of the sky is cloud, 0 to 1: heaped clouds up to about a half, then a layer as well
 * @property baseM the clouds' base above sea level, which is the runway's height
 * @property rain 0 none to 1 heavy
 * @property windKt the wind at the runway, 10 m up; it is stronger higher up ([Air.profile])
 * @property windFromDeg where it blows from, true
 * @property turbulence 0 smooth, about 0.25 light, 0.5 moderate, 0.75 and up severe
 */
data class Weather(
    val cover: Double = 0.3,
    val baseM: Double = 2000.0,
    val rain: Double = 0.0,
    val thunder: Boolean = false,
    val windKt: Double = 0.0,
    val windFromDeg: Double = 330.0,
    val turbulence: Double = 0.0,
) {
    /** How far the layer of cloud over the heaped ones is closed, 0 (there is none) to 1. */
    val layer get() = ((cover - 0.5) / 0.5).coerceIn(0.0, 1.0)

    /** Rain and thunder need cloud to come from, so asking for them brings it, and a clear sky ends them. */
    fun covered(c: Double) = copy(cover = c, rain = if (c < RAIN_COVER) 0.0 else rain, thunder = thunder && c >= RAIN_COVER)
    fun raining(r: Double) = copy(rain = r, cover = if (r > 0) max(cover, RAIN_COVER) else cover)
    fun thundering(on: Boolean) = copy(thunder = on, cover = if (on) max(cover, RAIN_COVER) else cover)

    /** The wind along and across a runway heading [headingDeg], knots: positive from ahead, and from the right. */
    fun onRunway(headingDeg: Double = 0.0): Pair<Double, Double> = (windFromDeg - headingDeg).rad().let { Pair(windKt * cos(it), windKt * sin(it)) }

    companion object {
        const val RAIN_COVER = 0.7
        /** For the challenges: the same for every try, so that best times can be compared. */
        val STILL = Weather()
    }
}

/** Ready-made weather. The app saves the figures, not the name, so these can be changed. */
enum class WeatherKind(val label: String, val weather: Weather) {
    CLEAR("clear", Weather(cover = 0.0, windKt = 4.0, turbulence = 0.0)),
    FAIR("fair", Weather(windKt = 8.0, turbulence = 0.1)),
    CLOUDY("cloudy", Weather(cover = 0.8, baseM = 1400.0, windKt = 13.0, windFromDeg = 310.0, turbulence = 0.2)),
    RAIN("rain", Weather(cover = 1.0, baseM = 760.0, rain = 0.5, windKt = 16.0, windFromDeg = 30.0, turbulence = 0.3)),
    STORM("thunderstorm", Weather(cover = 0.85, baseM = 1100.0, rain = 0.9, thunder = true, windKt = 22.0, windFromDeg = 320.0, turbulence = 0.5)),
    ;

    companion object {
        /** Which of these [w] is, or null when it has been adjusted. */
        fun of(w: Weather) = entries.firstOrNull { it.weather == w }
    }
}

/** A storm cloud: where it stands in each [Storms.TILE_M] square of the world, and how wide it is. */
class Storm(val north: Double, val east: Double, val radius: Double)

/** Where the storm clouds are: the renderer builds its towers here, and here the air is roughest. */
object Storms {
    /** The clouds repeat every this many metres, both ways. */
    const val TILE_M = 32000.0
    /** How far a storm's cloud reaches above its base. */
    const val HEIGHT_M = 8500.0

    /** Clear of the runway and its approach, until the wind moves them there. */
    val ALL = listOf(
        Storm(7500.0, 9800.0, 3000.0), Storm(17500.0, 22000.0, 3400.0), Storm(27000.0, 8800.0, 2700.0), Storm(3500.0, 23000.0, 2500.0),
    )

    /** How near the heart of the nearest storm [p] is, 1 at the middle, falling to 0 outside; [drift] is how far they have moved. */
    fun nearness(p: Vec3, drift: Vec3): Double = ALL.maxOf { s ->
        fun off(a: Double) = a - Math.floor(a / TILE_M + 0.5) * TILE_M
        val d = hypot(off(p.x - drift.x - s.north), off(p.y - drift.y - s.east)) / s.radius
        exp(-d * d)
    }
}

/**
 * The moving air round one aircraft: the steady wind, storm draughts, and turbulence.
 *
 * The wind grows with height near the ground as in the US military's flying-qualities
 * specification (MIL-F-8785C), and so does the turbulence, which is its Dryden model: random
 * gusts along, across and up through the aircraft, each filtered so that it changes over a
 * distance, not a time. Flying faster through the same air is bumpier.
 *
 * The random numbers are the same every flight, so tests can be repeated.
 */
class Air {
    companion object {
        private const val KT = 0.514444
        private const val FT = 0.3048
        /** Roughness of open country, 0.15 ft: the specification's figure for take-off and landing. */
        private const val ROUGHNESS_M = 0.15 * FT
        /** The wind settles into its new speed at this rate when the setting is changed in flight, m/s each second. */
        private const val CHANGE = 1.5
        /** Up to here the specification's logarithm holds: 1,000 ft. */
        private const val SURFACE_LAYER_M = 304.8

        /** How much stronger the wind is [heightM] above the ground than at 10 m. */
        fun profile(heightM: Double): Double {
            fun log(h: Double) = ln(h / ROUGHNESS_M) / ln(10.0 / ROUGHNESS_M)
            val low = log(heightM.coerceIn(0.5, SURFACE_LAYER_M))
            if (heightM <= SURFACE_LAYER_M) return low
            // On up to the jet stream's height, then away to nothing at the edge of space.
            val up = low + (2.6 - low) * ((heightM - SURFACE_LAYER_M) / 9000.0).coerceIn(0.0, 1.0)
            return up * (1 - smoothstep(12000.0, 32000.0, heightM))
        }
    }

    /** Set before the first step it is there at once; later the wind takes some seconds to change. */
    var weather = Weather.STILL
        set(v) { field = v; if (!begun) surface = wanted() }
    private var begun = false
    /** The wind at 10 m now, metres a second towards north and east. */
    private var surface = Vec3.ZERO
    /** How far the clouds have blown since the app started, metres north and east. */
    var drift = Vec3.ZERO; private set

    /** The gusts on the aircraft now, in its own axes, and how they turn it (radians a second). */
    var gust = Vec3.ZERO; private set
    var gustTurn = Vec3.ZERO; private set
    /** The part of the gust along the flight that an airspeed needle has time to follow. */
    var gustShown = 0.0; private set

    private val random = Random(8785)
    private var u = 0.0
    private val v1 = DoubleArray(2)
    private val w1 = DoubleArray(2)
    private var p = 0.0
    private var vLag = 0.0
    private var wLag = 0.0

    private fun wanted() = Vec3(-cos(weather.windFromDeg.rad()), -sin(weather.windFromDeg.rad()), 0.0) * (weather.windKt * KT)

    /** A new flight: the wind is as set at once, and the gusts begin from nothing. */
    fun reset() {
        surface = wanted()
        random.setSeed(8785)
        u = 0.0; v1.fill(0.0); w1.fill(0.0); p = 0.0; vLag = 0.0; wLag = 0.0
        gust = Vec3.ZERO; gustTurn = Vec3.ZERO; gustShown = 0.0
    }

    /** The same air as another aircraft's, for the rocket plane as it leaves the bomber. */
    fun follow(o: Air) {
        weather = o.weather
        begun = true
        surface = o.surface
        drift = o.drift
    }

    /** The air's own movement at [position], [heightM] above the ground: the wind, and a storm's draughts. World axes. */
    fun wind(position: Vec3, heightM: Double): Vec3 {
        val storm = if (weather.thunder) Storms.nearness(position, drift) else 0.0
        if (surface == Vec3.ZERO && storm < 0.01) return Vec3.ZERO
        // It turns to the right with height, as it does north of the equator: 20 degrees in the first 1,000 m.
        val turn = (20.0 * (heightM / 1000.0).coerceIn(0.0, 1.0)).rad()
        val k = profile(heightM)
        val w = Vec3(surface.x * cos(turn) - surface.y * sin(turn), surface.x * sin(turn) + surface.y * cos(turn), 0.0) * k
        if (storm < 0.01) return w
        // Up inside the cloud, over 3,000 ft a minute; down in the rain under it, but not into the ground.
        val inside = smoothstep(weather.baseM - 300, weather.baseM + 600, -position.z) * (1 - smoothstep(weather.baseM + 5000, weather.baseM + Storms.HEIGHT_M, -position.z))
        val under = (1 - smoothstep(weather.baseM - 300, weather.baseM + 600, -position.z)) * (heightM / 400).coerceIn(0.0, 1.0)
        return w + Vec3(0.0, 0.0, storm * (-17.0 * inside + 7.0 * under))
    }

    /** One step of [dt] seconds, flying at [airspeed] in an aircraft [spanM] wide. */
    fun step(dt: Double, position: Vec3, heightM: Double, airspeed: Double, spanM: Double) {
        begun = true
        val want = wanted()
        if (want != surface) {
            val d = want - surface
            surface = if (d.length() <= CHANGE * dt) want else surface + d * (CHANGE * dt / d.length())
        }
        drift += surface * (profile(max(weather.baseM, 300.0)) * dt)

        val storm = if (weather.thunder) Storms.nearness(position, drift) else 0.0
        // Rough air is mostly low down or round a storm: smooth by 20 km, whatever is asked for.
        val high = 1 - 0.65 * smoothstep(3000.0, 10000.0, -position.z)
        val amount = (weather.turbulence * high + 0.45 * storm) * (1 - smoothstep(12000.0, 20000.0, -position.z))
        if (amount <= 0.0) {
            if (gust != Vec3.ZERO) { gust = Vec3.ZERO; gustTurn = Vec3.ZERO; gustShown = 0.0 }
            return
        }
        // The specification works in feet: below 1,000 the gusts' size and strength go with
        // height, above 2,000 they are the same everywhere, and in between they are blended.
        val h = (heightM / FT).coerceAtLeast(10.0)
        val hLow = min(h, 1000.0)
        val near = 0.177 + 0.000823 * hLow
        val t = ((h - 1000) / 1000).coerceIn(0.0, 1.0)
        fun blend(low: Double, high: Double) = low + (high - low) * t
        val lw = blend(hLow, 1750.0) * FT
        val lu = blend(hLow / near.pow(1.2), 1750.0) * FT
        // Severe is a 45-knot wind's turbulence near the ground, and about 20 ft/s up high.
        val swLow = 0.1 * amount * 60 * KT
        val sw = blend(swLow, amount * 7.0)
        val su = blend(swLow / near.pow(0.4), amount * 7.0)

        val speed = max(airspeed, 15.0)
        fun noise(from: Double, lag: Double, strength: Double): Double {
            val k = (dt / lag).coerceAtMost(0.5)
            return from - from * k + strength * sqrt(2 * k) * random.nextGaussian()
        }
        u = noise(u, lu / speed, su)
        fun across(s: DoubleArray, lag: Double, strength: Double): Double {
            s[0] = noise(s[0], lag, strength / sqrt(2.0))
            s[1] += (s[0] - s[1]) * (dt / lag).coerceAtMost(0.5)
            return SQRT3 * s[0] + (1 - SQRT3) * s[1]
        }
        val v = across(v1, lu / speed, su)
        val w = across(w1, lw / speed, sw)
        // A gust wider than the wing only lifts it; a smaller one rolls it. The same for the nose and tail.
        val lag = 4 * spanM / (PI * speed)
        p = noise(p, lag, sw * sqrt(0.8 * (PI * lw / (4 * spanM)).pow(1.0 / 3) * PI * PI / (8 * spanM * lw)))
        val k = (dt / lag).coerceAtMost(1.0)
        vLag += (v - vLag) * k
        wLag += (w - wLag) * k
        gust = Vec3(u, v, w)
        // Air pushed down at the nose before the tail turns the nose down, which is a negative pitch rate.
        gustTurn = Vec3(p, -(w - wLag) / (lag * speed), (v - vLag) / (lag * speed))
        gustShown += (u - gustShown) * dt / 0.7
    }
}

private val SQRT3 = sqrt(3.0)
