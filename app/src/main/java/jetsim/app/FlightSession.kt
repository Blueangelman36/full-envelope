package jetsim.app

import jetsim.physics.Aircraft
import jetsim.physics.FlightSim
import jetsim.physics.PilotInput
import jetsim.physics.StartPoint
import jetsim.physics.Telemetry
import java.util.concurrent.ConcurrentLinkedQueue

enum class CameraView(val label: String) { CHASE("Chase"), COCKPIT("Cockpit"), TOWER("Tower") }

sealed interface Command {
    data class Reset(val start: StartPoint) : Command
    data object ToggleGear : Command
}

/**
 * The one flight in progress. The simulator belongs to the GL thread, which
 * steps it every frame; the UI thread talks to it only through the volatile
 * fields and the command queue here, and reads back [telemetry], an immutable
 * snapshot. Kept in an object so it outlives the activity being recreated.
 */
object FlightSession {
    val sim = FlightSim(Aircraft.stealthFighter)
    val commands = ConcurrentLinkedQueue<Command>()

    @Volatile var telemetry: Telemetry = sim.telemetry()
    @Volatile var input = PilotInput(brakes = true)
    @Volatile var paused = false
    @Volatile var view = CameraView.CHASE
    /** Set by the GL thread after a reset, so the UI can re-centre the tilt and the throttle. */
    @Volatile var resetCount = 0
}
