package jetsim.app

import jetsim.physics.Aircraft
import jetsim.physics.ChallengeKind
import jetsim.physics.ChallengeState
import jetsim.physics.FailureKind
import jetsim.physics.FlightSim
import jetsim.physics.PilotInput
import jetsim.physics.StartPoint
import jetsim.physics.Telemetry
import jetsim.physics.World
import jetsim.render.AirportSight
import jetsim.render.GlassSight
import jetsim.render.SkySight
import java.util.concurrent.ConcurrentLinkedQueue

/** Camera views, in the order the VIEW button cycles through them. */
enum class CameraView(val label: String) {
    /** Behind the aircraft, following it smoothly; drag to swing round it, pinch to zoom. */
    CHASE("Chase"),
    /** Bolted to the aircraft: it stays where you put it relative to the jet, horizon and all. */
    LOCKED("Locked"),
    COCKPIT("Cockpit"),
    /** A camera left beside the flight path that watches the aircraft go by. */
    FLYBY("Fly-by"),
    TOWER("Tower"),
}

/** How the user has moved a view's camera from its default: swung round, tilted, zoomed. */
data class CamAdjust(val yawDeg: Double = 0.0, val pitchDeg: Double = 0.0, val zoom: Double = 1.0)

sealed interface Command {
    data class Reset(val start: StartPoint) : Command
    /** Fly another aircraft (by [AircraftSpec.id]), from [start] or its first start point. */
    data class SelectAircraft(val id: String, val start: StartPoint? = null) : Command
    data object ToggleGear : Command
    /** Breaks something, or puts it right (null: everything). */
    data class Fail(val kind: FailureKind) : Command
    data class Mend(val kind: FailureKind? = null) : Command
    /** Lets the rocket plane go from under the bomber's wing; whoever was flying is then in the rocket plane. */
    data object Drop : Command
    /** Begins a challenge, in the fighter. [Reset] and [SelectAircraft] end it. */
    data class StartChallenge(val kind: ChallengeKind) : Command
}

/**
 * The one flight in progress. The simulator belongs to the GL thread, which
 * steps it every frame; the UI thread talks to it only through the volatile
 * fields and the command queue here, and reads back [telemetry], an immutable
 * snapshot. Kept in an object so it outlives the activity being recreated.
 */
object FlightSession {
    /** Replaced only by the GL thread (on [Command.SelectAircraft], [Command.Drop] and [Command.StartChallenge]), or before it starts. */
    @Volatile var sim = FlightSim(Aircraft.stealthFighter)
    val commands = ConcurrentLinkedQueue<Command>()

    /** The other aircraft and the challenge. The GL thread's alone; the HUD reads [challenge] and [sky]. */
    val world = World()

    @Volatile var telemetry: Telemetry = sim.telemetry()
    @Volatile var input = PilotInput(brakes = true)
    @Volatile var paused = false
    @Volatile var view = CameraView.CHASE
    /** Per-view camera adjustments; replaced whole (never mutated) so the GL thread reads a consistent one. */
    @Volatile var camAdjust: Map<CameraView, CamAdjust> = emptyMap()

    fun adjust(v: CameraView) = camAdjust[v] ?: CamAdjust()
    /** Set by the GL thread after a reset, so the UI can re-centre the tilt and the throttle. */
    @Volatile var resetCount = 0

    /** The user's settings; replaced whole when one changes. */
    @Volatile var settings = Settings()

    /** Where the airfield is, and where it is in the picture; null when the marker is off. */
    @Volatile var airport: AirportSight? = null

    /** The challenge being flown, as it stands; null when just flying. */
    @Volatile var challenge: ChallengeState? = null

    /** Where the other aircraft and the next ring are in the picture; null when there are none. */
    @Volatile var sky: SkySight? = null

    /** What the pitch ladder and the rest of the flight symbols are drawn from. */
    @Volatile var glass: GlassSight? = null

    /** Frames drawn per second, measured by the GL thread over the last half second. */
    @Volatile var frameRate = 0.0

    /** The newest answer from the update check (set by its background thread). */
    @Volatile var update: UpdateStatus = UpdateStatus.Checking
}
