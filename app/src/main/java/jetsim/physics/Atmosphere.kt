package jetsim.physics

import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * U.S. Standard Atmosphere 1976, from below sea level to 84 km. It covers the
 * whole envelope the aircraft fly in (surface to beyond 100,000 ft), including
 * the temperature rise above 20 km that the simpler two-layer models leave out.
 */
object Atmosphere {
    const val R = 287.05287          // J/(kg K), dry air
    const val G0 = 9.80665           // m/s^2
    const val GAMMA = 1.4
    const val EARTH_RADIUS = 6356766.0
    const val SEA_LEVEL_TEMPERATURE = 288.15
    const val SEA_LEVEL_PRESSURE = 101325.0
    const val SEA_LEVEL_DENSITY = 1.225
    val SEA_LEVEL_SOUND = sqrt(GAMMA * R * 288.15)
    private const val TOP = 84000.0

    class State(val temperature: Double, val pressure: Double, val density: Double, val speedOfSound: Double)

    // Geopotential base altitude (m), base temperature (K), lapse rate (K/m), base pressure (Pa).
    private val layers = arrayOf(
        doubleArrayOf(0.0, 288.15, -0.0065, 101325.0),
        doubleArrayOf(11000.0, 216.65, 0.0, 22632.06),
        doubleArrayOf(20000.0, 216.65, 0.001, 5474.889),
        doubleArrayOf(32000.0, 228.65, 0.0028, 868.0187),
        doubleArrayOf(47000.0, 270.65, 0.0, 110.9063),
        doubleArrayOf(51000.0, 270.65, -0.0028, 66.93887),
        doubleArrayOf(71000.0, 214.65, -0.002, 3.956420),
    )

    /**
     * Conditions at a geometric altitude in metres. Above the standard's 84 km top, the
     * temperature is held and pressure and density keep falling with a 5.5 km scale height,
     * close enough for a rocket plane coasting to 100 km.
     */
    fun at(altitudeM: Double): State {
        if (altitudeM > TOP) {
            val top = at(TOP)
            val f = exp(-(altitudeM - TOP) / 5500.0)
            return State(top.temperature, top.pressure * f, top.density * f, top.speedOfSound)
        }
        val z = altitudeM.coerceAtLeast(-2000.0)
        val h = EARTH_RADIUS * z / (EARTH_RADIUS + z)
        var i = layers.size - 1
        while (i > 0 && h < layers[i][0]) i--
        val (hb, tb, lapse, pb) = layers[i]
        val t = tb + lapse * (h - hb)
        val p = if (lapse == 0.0) {
            pb * exp(-G0 * (h - hb) / (R * tb))
        } else {
            pb * (tb / t).pow(G0 / (R * lapse))
        }
        return State(t, p, p / (R * t), sqrt(GAMMA * R * t))
    }

    /**
     * What gravity comes to (m/s^2) for something at [altitudeM] going round the Earth at
     * [horizontalMs]: weaker with height, and less still because the ground curves away
     * beneath it. Nothing at a bomber's speed; 1.5% at Mach 3, 6% at Mach 6.
     */
    fun gravity(altitudeM: Double, horizontalMs: Double): Double {
        val r = EARTH_RADIUS + altitudeM
        return G0 * (EARTH_RADIUS / r) * (EARTH_RADIUS / r) - horizontalMs * horizontalMs / r
    }

    /**
     * Calibrated airspeed (m/s) from Mach and static pressure: what the airspeed
     * indicator reads. Uses the Rayleigh pitot formula above Mach 1, where a
     * shock stands in front of the probe.
     */
    fun calibratedAirspeed(mach: Double, staticPressure: Double): Double {
        if (mach <= 0.0) return 0.0
        val m2 = mach * mach
        val totalOverStatic = if (mach < 1.0) {
            (1 + 0.2 * m2).pow(3.5)
        } else {
            166.92158 * mach.pow(7) / (7 * m2 - 1).pow(2.5)
        }
        val qc = staticPressure * (totalOverStatic - 1)
        // Subsonic inverse at sea level. Above about 660 kt CAS it under-reads a little,
        // which no aircraft here reaches at low altitude.
        return SEA_LEVEL_SOUND * sqrt(5 * ((qc / SEA_LEVEL_PRESSURE + 1).pow(2.0 / 7.0) - 1))
    }
}
