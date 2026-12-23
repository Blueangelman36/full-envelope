package jetsim.physics

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/** Flies the real flight model towards a direction with the stick alone, the way a player would, for tests. */
class TestPilot(private val sim: FlightSim, private val mostG: Double = 6.0) {
    fun input(aim: Vec3, throttle: Double, fire: Boolean = false, gain: Double = 1.2): PilotInput {
        val v = sim.velocity.length()
        val way = sim.velocity / max(v, 1.0)
        val off = aim - way * (aim dot way)
        val angle = atan2(off.length(), aim dot way)
        val across = if (off.length() < 1e-6) Vec3.ZERO else off.normalized()
        val g = Vec3(0.0, 0.0, Atmosphere.G0)
        val lift = across * min(angle * gain * v, mostG * Atmosphere.G0) - (g - way * (g dot way))
        val b = sim.attitude.inverseRotate(lift)
        val roll = if (lift.length() < 0.2 * Atmosphere.G0) 0.0 else atan2(b.y, -b.z)
        val gUp = -sim.attitude.inverseRotate(g).z
        val rate = (max(0.0, -b.z) + gUp) / max(v, 1.0)
        val most = min(sim.spec.maxPitchRate, (sim.spec.maxLoadFactor - 1) * Atmosphere.G0 / max(v, 1.0))
        val pull = if (abs(roll) > 1.2) 0.0 else rate / most
        return PilotInput(pitch = pull.coerceIn(-1.0, 1.0), roll = (roll * 1.4).coerceIn(-1.0, 1.0), throttle = throttle, fire = fire)
    }
}
