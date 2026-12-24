package jetsim.physics

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * The other aircraft of a wing drop, for drawing: the bomber while you fly the rocket plane,
 * the rocket plane while you fly the bomber. [attached]: the two are still joined.
 */
data class LaunchMate(val spec: AircraftSpec, val position: Vec3, val attitude: Quat, val velocity: Vec3, val attached: Boolean)

/**
 * The rocket plane under the heavy bomber's right wing, between the fuselage and the inner
 * engines, as the real research aircraft was carried: its cockpit ahead of the wing, its
 * upper fin in a slot cut in the wing's flap.
 */
object AirLaunch {
    val bomber get() = Aircraft.heavyBomber
    val rocket get() = Aircraft.rocketPlane

    /** Where the rocket plane's drawing sits on the bomber's: 5.2 m out, clear of the body and of the engines. */
    val ON_BOMBER_DRAWING = Vec3(7.6, 5.2, 0.1)

    /** From the bomber's centre of gravity to the rocket plane's, in body axes. */
    val HANG = ON_BOMBER_DRAWING + rocket.cgOnDrawing - bomber.cgOnDrawing

    /** Drag area of the rocket plane and its pylon under the wing, m^2: its own, and a third more where they meet. */
    val DRAG_AREA_M2 = 1.33 * rocket.cd0 * rocket.wingAreaM2

    /** The rocket plane full, as carried. */
    val massKg get() = rocket.emptyMassKg + rocket.fuelCapacityKg

    /** The rocket can't be lit until this long after the drop, when it is clear of the bomber. */
    const val IGNITION_DELAY_S = 1.0
}

/**
 * The bomber flying itself, once you are in the rocket plane: straight and level with it on
 * the wing; after the drop, on for [TURN_AFTER_S] and then round to the left, away from it,
 * to go home. It follows a path rather than being simulated: nothing pushes it about.
 */
class Carrier(var position: Vec3, var velocity: Vec3, var attitude: Quat) {
    private companion object {
        const val TURN_AFTER_S = 5.0
        val TURN_BANK = (-25.0).rad()
        val ROLL_RATE = 6.0.rad()
        val PITCH_RATE = 2.0.rad()
        val CLIMB_AWAY = 6.0.rad()
    }

    private var bank = attitude.roll()
    private var heading = kotlin.math.atan2(velocity.y, velocity.x)
    private val speed = velocity.length()
    private var climb = kotlin.math.asin((-velocity.z / max(speed, 1.0)).coerceIn(-1.0, 1.0))
    /** The nose's height above the flight path. */
    private val alpha = attitude.pitch() - climb
    /** How far the nose points off the way over the ground, into the wind. */
    private val crab = wrapPi(attitude.yaw() - heading)
    private var turned = 0.0

    /** [sinceDrop]: seconds since the rocket plane left, or null while it hangs there. */
    fun step(dt: Double, sinceDrop: Double?) {
        fun approach(from: Double, to: Double, by: Double) = if (to > from) min(to, from + by) else max(to, from - by)
        val turning = sinceDrop != null && sinceDrop > TURN_AFTER_S && abs(turned) < Math.PI
        bank = approach(bank, if (turning) TURN_BANK else 0.0, ROLL_RATE * dt)
        // Level, unless it was brought down among the hills to drop: then it climbs away over them.
        val low = sinceDrop != null && -position.z < Terrain.MAX_HEIGHT_M + 500
        climb = approach(climb, if (low) CLIMB_AWAY else 0.0, PITCH_RATE * dt)
        val turn = Atmosphere.G0 * tan(bank) / max(speed, 1.0) * dt
        heading += turn
        if (sinceDrop != null) turned += turn
        velocity = Vec3(speed * cos(climb) * cos(heading), speed * cos(climb) * sin(heading), -speed * sin(climb))
        position += velocity * dt
        attitude = Quat.fromEuler(bank, climb + alpha, heading + crab)
    }
}
