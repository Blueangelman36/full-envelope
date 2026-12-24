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
) {
    val sun: FloatArray = sqrt(sun[0] * sun[0] + sun[1] * sun[1] + sun[2] * sun[2]).let { l -> FloatArray(3) { sun[it] / l } }

    /** The light on level ground: the same sum as TERRAIN_FS, 1 at midday. */
    fun onLevelGround(): FloatArray = FloatArray(3) { 0.48f * skyLight[it] + 0.72f * sunColour[it] * sun[1] }
}

private fun c(r: Double, g: Double, b: Double) = floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat())

/** The times of day on the Settings page. The names are saved: don't rename them. */
enum class TimeOfDay(val label: String, val light: Daylight) {
    /** Sun high in the south-west, so a jet taking off north is lit from behind. */
    MIDDAY("midday", Daylight(
        sun = c(-0.42, 0.72, 0.55), sunColour = c(1.05, 0.97, 0.86), skyLight = c(0.96, 1.00, 1.08),
        zenith = c(0.15, 0.32, 0.66), horizon = c(0.68, 0.77, 0.87), horizonSun = c(0.76, 0.81, 0.86),
        glow = c(0.42, 0.33, 0.18), haze = 5.6e-5f, high = 1f)),
    EVENING("evening", Daylight(
        sun = c(-0.88, 0.20, 0.40), sunColour = c(1.45, 0.94, 0.55), skyLight = c(1.06, 1.02, 1.12),
        zenith = c(0.17, 0.32, 0.62), horizon = c(0.62, 0.64, 0.73), horizonSun = c(0.96, 0.74, 0.52),
        glow = c(0.52, 0.30, 0.11), haze = 5.5e-5f, high = 0.9f)),
    DUSK("dusk", Daylight(
        sun = c(-0.92, 0.045, 0.36), sunColour = c(1.00, 0.46, 0.25), skyLight = c(0.92, 0.88, 1.08),
        zenith = c(0.10, 0.18, 0.40), horizon = c(0.40, 0.42, 0.56), horizonSun = c(0.88, 0.55, 0.38),
        glow = c(0.26, 0.13, 0.06), haze = 5.5e-5f, high = 0.7f)),
    DAWN("dawn", Daylight(
        sun = c(0.92, 0.13, 0.30), sunColour = c(1.35, 0.85, 0.62), skyLight = c(0.96, 0.94, 1.08),
        zenith = c(0.18, 0.30, 0.57), horizon = c(0.60, 0.61, 0.72), horizonSun = c(0.97, 0.73, 0.62),
        glow = c(0.46, 0.24, 0.16), haze = 8.0e-5f, high = 0.85f)),
}
