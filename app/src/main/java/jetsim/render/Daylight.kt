package jetsim.render

import kotlin.math.sqrt

/**
 * The light at one time of day, shared by every shader. Colours are as seen on screen.
 *
 * @property sun towards the sun, GL axes (x east, y up, z south)
 * @property sunColour the sun's own light
 * @property skyLight light from the whole sky on level ground, about 1 at midday
 * @property horizon the sky at the horizon, away from the sun; [horizonSun] towards it
 * @property glow the brightening of the sky round the sun
 * @property haze how fast distance fades into the horizon (per metre, at sea level)
 * @property high how bright the sky's colours are from high altitude, against midday
 * @property bright how bright a white thing in full light is: 1 all day, little by moonlight
 * @property lamps how much of the lamps' light shows, 0 by day to 1 at night
 */
class Daylight(
    sun: FloatArray,
    val sunColour: FloatArray,
    val skyLight: FloatArray,
    val zenith: FloatArray,
    val horizon: FloatArray,
    val horizonSun: FloatArray,
    val glow: FloatArray,
    val haze: Float,
    val high: Float,
    val bright: Float = 1f,
    val lamps: Float = 0f,
) {
    val sun: FloatArray = sqrt(sun[0] * sun[0] + sun[1] * sun[1] + sun[2] * sun[2]).let { l -> FloatArray(3) { sun[it] / l } }

    /** Part of the way, [k] from 0 to 1, from this light to [o]. */
    fun towards(o: Daylight, k: Float): Daylight {
        fun m(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] + (b[it] - a[it]) * k }
        return Daylight(
            m(sun, o.sun), m(sunColour, o.sunColour), m(skyLight, o.skyLight), m(zenith, o.zenith), m(horizon, o.horizon),
            m(horizonSun, o.horizonSun), m(glow, o.glow), haze + (o.haze - haze) * k, high + (o.high - high) * k,
            bright + (o.bright - bright) * k, lamps + (o.lamps - lamps) * k,
        )
    }

    /**
     * This light under a closed layer of cloud: grey from edge to edge, the sun gone. [dark] is how
     * heavy the cloud is, 0 to 1.
     */
    fun overcast(dark: Double): Daylight {
        val l = (onLevelGround().average() * (1 - 0.38 * dark)).toFloat()
        // A trace of the hour's own colour comes through.
        fun grey(r: Double, g: Double, b: Double) = FloatArray(3) { (floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat())[it] * l * (0.85f + 0.15f * horizonSun[it] / (horizonSun.average().toFloat()))) }
        val low = grey(0.73, 0.76, 0.785)
        return Daylight(sun, FloatArray(3) { sunColour[it] * 0.05f }, grey(1.50, 1.56, 1.62), grey(0.56, 0.59, 0.625), low, low, FloatArray(3), haze * 1.6f, high, bright, lamps)
    }

    /** The light on level ground: the same sum as TERRAIN_FS, 1 at midday. */
    fun onLevelGround(): FloatArray = FloatArray(3) { 0.48f * skyLight[it] + 0.72f * sunColour[it] * sun[1] }
}

private fun c(r: Double, g: Double, b: Double) = floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat())

/** Moonlight, from the north-east, so that it lies on the country ahead of a take-off. Brighter than a real moon's, or a phone would show nothing but lamps. */
private val MOONLIT = Daylight(
    sun = c(0.52, 0.34, -0.62), sunColour = c(0.270, 0.320, 0.430), skyLight = c(0.250, 0.310, 0.440),
    zenith = c(0.020, 0.032, 0.076), horizon = c(0.075, 0.102, 0.170), horizonSun = c(0.100, 0.130, 0.205),
    glow = c(0.070, 0.080, 0.100), haze = 5.0e-5f, high = 0.12f, bright = 0.27f, lamps = 1f)

/**
 * The light at certain hours; [at] blends between them. Until 0.1.45 these were the choices on the
 * Settings page, and their names are still what an older version saved: don't rename them.
 */
enum class TimeOfDay(val hour: Double, val light: Daylight) {
    /** Sun high in the south-west, so a jet taking off north is lit from behind. */
    MIDDAY(13.5, Daylight(
        sun = c(-0.42, 0.72, 0.55), sunColour = c(1.05, 0.97, 0.86), skyLight = c(0.96, 1.00, 1.08),
        zenith = c(0.15, 0.32, 0.66), horizon = c(0.68, 0.77, 0.87), horizonSun = c(0.76, 0.81, 0.86),
        glow = c(0.42, 0.33, 0.18), haze = 5.6e-5f, high = 1f)),
    EVENING(18.5, Daylight(
        sun = c(-0.88, 0.20, 0.40), sunColour = c(1.45, 0.94, 0.55), skyLight = c(1.06, 1.02, 1.12),
        zenith = c(0.17, 0.32, 0.62), horizon = c(0.62, 0.64, 0.73), horizonSun = c(0.96, 0.74, 0.52),
        glow = c(0.52, 0.30, 0.11), haze = 5.5e-5f, high = 0.9f)),
    DUSK(20.0, Daylight(
        sun = c(-0.92, 0.045, 0.36), sunColour = c(1.00, 0.46, 0.25), skyLight = c(0.92, 0.88, 1.08),
        zenith = c(0.10, 0.18, 0.40), horizon = c(0.40, 0.42, 0.56), horizonSun = c(0.88, 0.55, 0.38),
        glow = c(0.26, 0.13, 0.06), haze = 5.5e-5f, high = 0.7f, lamps = 0.35f)),
    /** The sun is just down: its direction stays, for the glow in the west, but it lights nothing. */
    TWILIGHT(20.75, Daylight(
        sun = c(-0.92, 0.02, 0.36), sunColour = c(0.0, 0.0, 0.0), skyLight = c(0.54, 0.60, 0.84),
        zenith = c(0.035, 0.062, 0.165), horizon = c(0.13, 0.16, 0.27), horizonSun = c(0.46, 0.27, 0.21),
        glow = c(0.10, 0.045, 0.02), haze = 5.3e-5f, high = 0.30f, bright = 0.34f, lamps = 0.85f)),
    NIGHT(21.5, MOONLIT),
    SMALL_HOURS(4.75, MOONLIT),
    FIRST_LIGHT(5.6, Daylight(
        sun = c(0.92, 0.02, 0.30), sunColour = c(0.0, 0.0, 0.0), skyLight = c(0.55, 0.60, 0.82),
        zenith = c(0.045, 0.080, 0.20), horizon = c(0.17, 0.19, 0.30), horizonSun = c(0.52, 0.31, 0.26),
        glow = c(0.12, 0.055, 0.03), haze = 7.0e-5f, high = 0.33f, bright = 0.36f, lamps = 0.75f)),
    DAWN(6.5, Daylight(
        sun = c(0.92, 0.13, 0.30), sunColour = c(1.35, 0.85, 0.62), skyLight = c(0.96, 0.94, 1.08),
        zenith = c(0.18, 0.30, 0.57), horizon = c(0.60, 0.61, 0.72), horizonSun = c(0.97, 0.73, 0.62),
        glow = c(0.46, 0.24, 0.16), haze = 8.0e-5f, high = 0.85f, lamps = 0.2f)),
    MORNING(9.0, Daylight(
        sun = c(0.78, 0.50, 0.38), sunColour = c(1.16, 0.96, 0.78), skyLight = c(0.96, 0.98, 1.08),
        zenith = c(0.16, 0.32, 0.64), horizon = c(0.66, 0.73, 0.83), horizonSun = c(0.82, 0.80, 0.78),
        glow = c(0.44, 0.31, 0.18), haze = 6.4e-5f, high = 0.96f)),
    AFTERNOON(16.5, Daylight(
        sun = c(-0.76, 0.46, 0.46), sunColour = c(1.18, 0.96, 0.75), skyLight = c(0.97, 1.00, 1.08),
        zenith = c(0.16, 0.32, 0.65), horizon = c(0.66, 0.74, 0.84), horizonSun = c(0.82, 0.79, 0.76),
        glow = c(0.45, 0.32, 0.16), haze = 5.6e-5f, high = 0.97f)),
    ;

    companion object {
        /** The hours that can be flown: all of them, by the half hour. */
        const val FIRST = 0.0
        const val LAST = 23.5
        private val inOrder = entries.sortedBy { it.hour }

        /** The light at [hour] o'clock. From [NIGHT] round to [SMALL_HOURS] it doesn't change. */
        fun at(hour: Double): Daylight {
            val b = inOrder.firstOrNull { it.hour >= hour } ?: return inOrder.last().light
            val a = inOrder.lastOrNull { it.hour <= hour } ?: return inOrder.first().light
            return if (a == b) a.light else a.light.towards(b.light, ((hour - a.hour) / (b.hour - a.hour)).toFloat())
        }
    }
}
