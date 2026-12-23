package jetsim.physics

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** An aircraft the computer flies, as it is now, for drawing and for the HUD. Immutable. */
class OtherAircraft(
    val spec: AircraftSpec,
    val position: Vec3,
    val attitude: Quat,
    val velocity: Vec3,
    /** How hard it is pulling, g. */
    val load: Double = 1.0,
    val gearDown: Boolean = false,
    val afterburner: Double = 0.0,
    /** Shot down, and on its way to the ground trailing smoke. */
    val falling: Boolean = false,
    /** Traffic is drawn as one solid shape; the opponent in a dogfight with every part moving. */
    val traffic: Boolean = true,
)

/**
 * An aircraft flown by the computer: a point that turns the way an aircraft must, by rolling
 * until its lift points where it wants to go and then pulling. No forces on surfaces and no
 * landing gear, so half a dozen cost nothing, but it banks, bleeds speed in a hard turn and
 * can't turn on the spot. [way] is where it is going (a unit vector), [up] is out through its roof.
 */
class Flyer(val spec: AircraftSpec, var position: Vec3, way: Vec3, var speed: Double) {
    var way = way.normalized(); private set
    var up = level(this.way); private set
    var load = 1.0; private set
    var falling = false; private set
    /** Its acceleration, m/s^2, for whoever is aiming at it. */
    var acceleration = Vec3.ZERO; private set
    /** [clearOfGround] found it climbing less steeply than the ground ahead needs. */
    var mustClimb = false; private set
    val velocity get() = way * speed
    val altitude get() = -position.z

    /** Flies for [dt] seconds towards [aim] (a direction), pulling at most [maxLoad] g and rolling at most [rollRate] rad/s. */
    fun steer(dt: Double, aim: Vec3, wantSpeed: Double, maxLoad: Double, rollRate: Double) {
        val n = max(1, ceil(dt / STEP).toInt())
        repeat(n) { step(dt / n, aim, wantSpeed, maxLoad, rollRate) }
    }

    private fun step(dt: Double, aim: Vec3, wantSpeed: Double, maxLoad: Double, rollRate: Double) {
        // The wing gives less the slower it goes: 1 g at four fifths of its approach speed.
        val slow = speed / (0.8 * spec.approachSpeedMs)
        val most = min(maxLoad, slow * slow).coerceAtLeast(1.2)
        val across = (aim - way * (aim dot way)).let { if (it.length() < 1e-6) up else it.normalized() }
        val off = atan2((aim - way * (aim dot way)).length(), aim dot way)
        val weight = Vec3(0.0, 0.0, Atmosphere.G0)
        val weightAcross = weight - way * (weight dot way)
        // The lift that turns it towards the aim and holds its weight up as well.
        val turning = sqrt(most * most - 1) * Atmosphere.G0
        var lift = across * min(off * TURN_GAIN * speed, turning) - weightAcross
        if (maxLoad < 3.0) {
            // Bombers, and fighters with nobody to fight, don't roll over to go down: they push.
            val roof = level(way)
            lift += roof * (0.45 * Atmosphere.G0 - (lift dot roof)).coerceAtLeast(0.0)
        }
        val wanted = lift.length().coerceAtMost(most * Atmosphere.G0)
        val toUp = if (wanted > 0.15 * Atmosphere.G0) lift.normalized() else up
        val roll = atan2((up cross toUp) dot way, up dot toUp)
        up = turned(up, way, roll.coerceIn(-rollRate * dt, rollRate * dt))
        val pull = wanted * max(0.0, up dot toUp) / Atmosphere.G0
        load += (pull - load) * (1 - exp(-dt / 0.25))
        acceleration = up * (load * Atmosphere.G0) + weightAcross
        val push = (wantSpeed - speed).coerceIn(-6.0, 7.0) - 0.2 * (load * load - 1).coerceAtLeast(0.0) + 0.3 * (weight dot way)
        speed = (speed + push * dt).coerceAtLeast(MIN_SPEED)
        move(dt)
    }

    /** Shot down: rolling over and falling, no longer flying. */
    fun fall(dt: Double) {
        falling = true
        up = turned(up, way, 2.6 * dt)
        load = 0.3
        acceleration = Vec3(0.0, 0.0, 0.7 * Atmosphere.G0)
        move(dt)
    }

    /** Where it last looked at the ground ahead, and how steeply it had to climb from there. */
    private var lookedAt = Vec3(0.0, 0.0, 1e9)
    private var climb = -1.0

    private fun move(dt: Double) {
        way = (way + acceleration * (dt / speed)).normalized()
        up = (up - way * (up dot way)).normalized()
        position += way * (speed * dt)
    }

    /** [aim], lifted where the ground ahead would come within [clearance] metres, for one that can pull [maxLoad] g. */
    fun clearOfGround(aim: Vec3, clearance: Double, maxLoad: Double): Vec3 {
        // Going down, it needs the height that pulling out will take as well.
        val pullOut = if (way.z <= 0) 0.0 else speed * speed * (1 - sqrt(1 - way.z * way.z)) / (0.6 * (maxLoad - 1) * Atmosphere.G0)
        val floor = clearance + pullOut
        mustClimb = false
        if (altitude > Terrain.MAX_HEIGHT_M + floor) return aim
        if ((position - lookedAt).length() > 0.15 * speed) {
            // Five times a second is often enough, and it is most of the work.
            lookedAt = position
            climb = -1.0
            for (path in arrayOf(way, aim)) {
                val flat = sqrt(path.x * path.x + path.y * path.y)
                if (flat < 1e-3) continue
                for (s in LOOK_AHEAD) {
                    val ahead = max(speed * s, 1.0)
                    val ground = Terrain.height(position.y + path.y / flat * ahead, position.x + path.x / flat * ahead)
                    climb = max(climb, (ground + floor - altitude) / max(ahead, 300.0))
                }
            }
        }
        val flat = sqrt(aim.x * aim.x + aim.y * aim.y)
        val now = if (flat < 1e-3) Double.NEGATIVE_INFINITY else -aim.z / flat
        if (now >= climb) return aim
        // Not climbing steeply enough yet: that comes before any turn, which would use up the lift.
        val going = Vec3(way.x, way.y, 0.0)
        mustClimb = -way.z < climb * going.length() - 0.03
        val level = if (flat < 1e-3 || mustClimb) going.normalized() else Vec3(aim.x / flat, aim.y / flat, 0.0)
        return Vec3(level.x, level.y, -climb.coerceAtMost(1.2)).normalized()
    }

    /**
     * What to add to an aim (a direction) to miss something at [p] going at [v], if it would pass
     * within [room] metres of it in the next [seconds]; zero when it won't.
     */
    fun keepAway(p: Vec3, v: Vec3, room: Double, seconds: Double): Vec3 {
        val r = position - p
        val dv = velocity - v
        val t = (-(r dot dv) / max(dv dot dv, 1.0)).coerceIn(0.0, seconds)
        val near = r + dv * t
        val d = near.length()
        if (d > room) return Vec3.ZERO
        return (if (d > 1) near / d else level(way)) * (2.5 * (1 - d / room) + 0.5)
    }

    fun snapshot(gearDown: Boolean = false, afterburner: Double = 0.0, traffic: Boolean = true) =
        OtherAircraft(spec, position, attitude(), velocity, load, gearDown, afterburner, falling, traffic)

    /** Nose above the path by the angle of attack that this much lift takes. */
    fun attitude(): Quat {
        val alpha = (3.0 * load * (200.0 / speed) * (200.0 / speed)).coerceIn(-5.0, 16.0).rad()
        val nose = way * cos(alpha) + up * sin(alpha)
        val down = way * sin(alpha) - up * cos(alpha)
        return Quat.fromAxes(nose, down cross nose, down)
    }

    companion object {
        private const val STEP = 1.0 / 60.0
        private const val TURN_GAIN = 1.3
        const val MIN_SPEED = 85.0
        /** Seconds ahead at which it looks at the ground. */
        private val LOOK_AHEAD = doubleArrayOf(0.0, 1.5, 3.0, 4.5, 6.0, 8.0, 10.0, 12.5, 15.0, 18.0, 22.0, 26.0)

        /** Straight up, seen from something going along [way]. */
        fun level(way: Vec3): Vec3 {
            val v = Vec3(0.0, 0.0, -1.0) - way * -way.z
            return if (v.length() < 1e-3) Vec3.X else v.normalized()
        }

        /** [v], which is square to the unit vector [axis], turned about it. */
        private fun turned(v: Vec3, axis: Vec3, angle: Double) =
            if (abs(angle) < 1e-12) v else (v * cos(angle) + (axis cross v) * sin(angle)).normalized()
    }
}
