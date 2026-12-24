package jetsim.physics

import kotlin.random.Random

/** What can go wrong. */
enum class FailureKind { ENGINE, GEAR, FLAPS, AIR_DATA }

/**
 * What has gone wrong on this flight. [engines]: the ones that stopped, counted from the left
 * wing, from 0 ([AircraftSpec.engineAt]). [gear] and [flaps] are jammed where they were. [airData]:
 * the probes in the airstream are blocked, so speed, Mach, height and climb can't be read.
 */
data class Failures(val engines: Set<Int> = emptySet(), val gear: Boolean = false, val flaps: Boolean = false, val airData: Boolean = false) {
    val any get() = engines.isNotEmpty() || gear || flaps || airData

    companion object {
        val NONE = Failures()
    }
}

/** One thing goes wrong on each flight, some time after take-off: which, and when, the pilot isn't told beforehand. */
class Surprise(private val random: Random = Random.Default) {
    private var due = next()
    private var airborne = 0.0
    private var sprung = false

    /** A new flight. */
    fun reset() {
        due = next()
        airborne = 0.0
        sprung = false
    }

    private fun next() = random.nextDouble(EARLIEST_S, LATEST_S)

    fun step(dt: Double, sim: FlightSim) {
        if (sprung || sim.crashed || !sim.flying) return
        airborne += dt
        if (airborne < due) return
        // Only what will be noticed: gear that is already down can't fail to come down.
        val can = buildList {
            if (sim.fuelKg > 0) add(FailureKind.ENGINE)
            if (sim.gearPosition == 0.0) add(FailureKind.GEAR)
            if (sim.spec.hasFlaps && sim.flapPosition == 0.0) add(FailureKind.FLAPS)
            add(FailureKind.AIR_DATA)
        }
        sim.fail(can.random(random), random)
        sprung = true
    }

    companion object {
        /** Seconds off the ground. The first is soon enough to catch you just after take-off. */
        const val EARLIEST_S = 8.0
        const val LATEST_S = 180.0
    }
}
