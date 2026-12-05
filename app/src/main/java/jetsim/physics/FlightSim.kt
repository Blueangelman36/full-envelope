package jetsim.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/** What the pilot is asking for. Stick axes run -1..1; throttle 0..1, where the top [AFTERBURNER_START] and up is afterburner. */
data class PilotInput(
    val pitch: Double = 0.0,      // + pull (nose up)
    val roll: Double = 0.0,       // + right
    val yaw: Double = 0.0,        // + right
    val throttle: Double = 0.0,
    val brakes: Boolean = false,
    val speedBrake: Boolean = false,
) {
    companion object {
        const val AFTERBURNER_START = 0.85
    }
}

/** Where a flight starts. */
enum class StartPoint(val label: String, val throttle: Double, val brakes: Boolean) {
    RUNWAY("Runway, ready for take-off", 0.0, true),
    AIR_LOW("In the air, 10,000 ft", 0.45, false),
    HIGH_FAST("High and fast, 45,000 ft, Mach 1.5", 0.8, false),
    APPROACH("Final approach, 5 miles out", 0.45, false),
}

/** A snapshot for the HUD and the renderer. Immutable, so another thread can read it safely. */
data class Telemetry(
    val position: Vec3,
    val attitude: Quat,
    val velocity: Vec3,
    val altitudeFt: Double,
    val heightAboveGroundM: Double,
    val calibratedKt: Double,
    val trueKt: Double,
    val groundKt: Double,
    val mach: Double,
    val verticalSpeedFpm: Double,
    val headingDeg: Double,
    val pitchDeg: Double,
    val rollDeg: Double,
    val alphaDeg: Double,
    val betaDeg: Double,
    val loadFactor: Double,
    val throttle: Double,
    val afterburner: Double,
    val thrustN: Double,
    val fuelKg: Double,
    val fuelCapacityKg: Double,
    val gearDown: Boolean,
    val onGround: Boolean,
    val brakes: Boolean,
    val speedBrake: Boolean,
    /** Control surface positions in radians, for drawing them moving. */
    val elevatorRad: Double,
    val aileronRad: Double,
    val stall: Double,
    val stallWarning: Boolean,
    val crashed: Boolean,
    val crashReason: String,
    val flameout: Boolean,
    val timeS: Double,
)

/**
 * Six-degree-of-freedom rigid-body flight model over flat ground at sea level.
 *
 * Runs at a fixed [STEP] (240 Hz) whatever the frame rate, so the landing-gear
 * springs stay stable and a run is repeatable: the same inputs give the same flight,
 * which is what lets the unit tests check handling.
 */
class FlightSim(val spec: AircraftSpec) {
    companion object {
        const val STEP = 1.0 / 240.0
        const val GROUND_Z = 0.0
        const val RUNWAY_LENGTH_M = 3000.0
        const val RUNWAY_WIDTH_M = 45.0
        private const val G = Atmosphere.G0
    }

    var position = Vec3.ZERO; private set
    var velocity = Vec3.ZERO; private set
    var attitude = Quat.IDENTITY; private set
    var omega = Vec3.ZERO; private set
    var fuelKg = spec.fuelCapacityKg; private set
    var gearDown = true; private set
    var crashed = false; private set
    var crashReason = ""; private set
    var time = 0.0; private set

    /** Spooled engine output, 0..1 of the dry range plus 0..1 of the afterburner range. */
    private var engineDry = 0.0
    private var engineWet = 0.0

    // Flight control system state
    private var pitchIntegrator = 0.0
    private var wasAirborne = false
    private var lastSurfaces = Surfaces(0.0, 0.0, 0.0)

    private var lastAero: AeroResult? = null
    private var lastSpecificForceBody = Vec3(0.0, 0.0, -G)
    private var lastThrust = 0.0
    private var wheelsLoaded = false
    var input = PilotInput(); private set
    private var pendingInput = PilotInput()

    init {
        reset(StartPoint.RUNWAY)
    }

    val massKg get() = spec.emptyMassKg + fuelKg
    val altitudeM get() = GROUND_Z - position.z

    fun setInput(i: PilotInput) {
        pendingInput = i
    }

    fun toggleGear() {
        // A real gear handle won't raise the gear with weight on the wheels.
        if (gearDown && wheelsLoaded) return
        gearDown = !gearDown
    }

    fun reset(start: StartPoint) {
        crashed = false
        crashReason = ""
        time = 0.0
        omega = Vec3.ZERO
        pitchIntegrator = 0.0
        fuelKg = spec.fuelCapacityKg
        lastSurfaces = Surfaces(0.0, 0.0, 0.0)
        when (start) {
            StartPoint.RUNWAY -> {
                // Wheels just touching; the struts settle in the first second.
                val wheelHeight = spec.gear.maxOf { it.position.z }
                position = Vec3(150.0, 0.0, GROUND_Z - wheelHeight + 0.12)
                velocity = Vec3.ZERO
                attitude = Quat.IDENTITY
                gearDown = true
                engineDry = 0.0; engineWet = 0.0
                wasAirborne = false
                pendingInput = PilotInput(throttle = start.throttle, brakes = start.brakes)
            }
            StartPoint.AIR_LOW -> airStart(3048.0, 220.0, start.throttle)
            StartPoint.HIGH_FAST -> airStart(13716.0, 1.5 * Atmosphere.at(13716.0).speedOfSound, start.throttle)
            StartPoint.APPROACH -> {
                // 3-degree glide path to the runway threshold, 9 km out.
                airStart(470.0, 85.0, start.throttle, northM = -9000.0, gear = true, pitchDeg = 5.0, gammaDeg = -3.0)
            }
        }
        input = pendingInput
        wheelsLoaded = false
    }

    private fun airStart(
        altM: Double,
        speedMs: Double,
        throttle: Double,
        northM: Double = 0.0,
        gear: Boolean = false,
        pitchDeg: Double = 2.0,
        gammaDeg: Double = 0.0,
    ) {
        position = Vec3(northM, 0.0, GROUND_Z - altM)
        val gamma = gammaDeg.rad()
        velocity = Vec3(speedMs * kotlin.math.cos(gamma), 0.0, -speedMs * kotlin.math.sin(gamma))
        attitude = Quat.fromEuler(0.0, pitchDeg.rad(), 0.0)
        gearDown = gear
        val dry = min(1.0, throttle / PilotInput.AFTERBURNER_START)
        engineDry = dry
        engineWet = 0.0
        wasAirborne = true
        pendingInput = PilotInput(throttle = throttle)
    }

    /** Advances the simulation by [seconds] of real time in fixed steps. */
    fun advance(seconds: Double) {
        accumulator += seconds.coerceIn(0.0, 0.1)
        while (accumulator >= STEP) {
            step()
            accumulator -= STEP
        }
    }

    private var accumulator = 0.0

    /** One fixed step. Public for tests. */
    fun step(dt: Double = STEP) {
        if (crashed) return
        input = pendingInput
        time += dt

        val atm = Atmosphere.at(altitudeM)
        val airVelBody = attitude.inverseRotate(velocity)
        val surfaces = flightControls(airVelBody, atm)
        lastSurfaces = surfaces
        val aero = Aero.compute(spec, airVelBody, omega, atm, surfaces, gearDown, input.speedBrake)
        lastAero = aero

        val thrust = engine(dt, atm, aero.mach)
        lastThrust = thrust

        var forceBody = aero.forceBody + Vec3(thrust, 0.0, 0.0)
        var momentBody = aero.momentBody

        val (gearForceWorld, gearMomentBody) = groundContact()
        val gearForceBody = attitude.inverseRotate(gearForceWorld)
        forceBody += gearForceBody
        momentBody += gearMomentBody

        val m = massKg
        lastSpecificForceBody = forceBody / m

        // Translation, in the world frame, with gravity.
        val accel = attitude.rotate(forceBody) / m + Vec3(0.0, 0.0, G)
        velocity += accel * dt
        position += velocity * dt

        // Rotation: Euler's equations with a diagonal inertia tensor.
        val inertia = Vec3(spec.ixx, spec.iyy, spec.izz)
        val iw = Vec3(inertia.x * omega.x, inertia.y * omega.y, inertia.z * omega.z)
        val torque = momentBody - (omega cross iw)
        val omegaDot = Vec3(torque.x / inertia.x, torque.y / inertia.y, torque.z / inertia.z)
        omega += omegaDot * dt
        // Nothing real spins faster than this; the cap keeps a numerical blow-up from
        // turning into NaN if a test or a crash produces absurd forces.
        val spin = omega.length()
        if (spin > 10.0) omega = omega * (10.0 / spin)
        attitude = attitude.integrate(omega, dt)

        if (!position.isFinite() || !velocity.isFinite() || !omega.isFinite()) {
            crash("Simulation fault")
        }
    }

    /**
     * Fly-by-wire: the stick asks for a pitch rate and a roll rate, not a surface
     * angle. With the stick centred the aircraft holds its attitude, which is what
     * makes tilt control flyable. Pitch rate is limited so the load factor stays
     * under [AircraftSpec.maxLoadFactor]; gains fall with dynamic pressure so the
     * response feels the same at 150 kt and at Mach 2.
     */
    private fun flightControls(airVelBody: Vec3, atm: Atmosphere.State): Surfaces {
        val v = airVelBody.length()
        val qbar = 0.5 * atm.density * v * v
        val gainScale = (10000.0 / max(qbar, 1.0)).coerceIn(0.05, 3.0)
        val airborne = !wheelsLoaded

        // Pitch
        val gLimitedRate = spec.maxLoadFactor * G / max(v, 1.0)
        val maxQ = min(spec.maxPitchRate, gLimitedRate)
        val qCmd = input.pitch * maxQ
        val kp = 0.45 * gainScale
        val ki = 0.7 * gainScale
        val qErr = omega.y - qCmd
        val elevator: Double
        if (airborne && qbar > 500.0) {
            if (!wasAirborne) {
                // Bumpless transfer at lift-off: start the integrator where the
                // elevator already is, so the nose doesn't jump.
                pitchIntegrator = lastSurfaces.elevator - kp * qErr
            }
            pitchIntegrator = (pitchIntegrator + ki * qErr * STEP).coerceIn(-spec.elevatorMax, spec.elevatorMax)
            elevator = (kp * qErr + pitchIntegrator).coerceIn(-spec.elevatorMax, spec.elevatorMax)
            wasAirborne = true
        } else {
            // On the ground (or nearly stopped) the stick moves the elevator directly.
            elevator = (-input.pitch * spec.elevatorMax + 0.3 * omega.y).coerceIn(-spec.elevatorMax, spec.elevatorMax)
            pitchIntegrator = 0.0
            wasAirborne = false
        }

        // Roll
        val pCmd = input.roll * spec.maxRollRate * min(1.0, sqrt(max(qbar, 0.0) / 4000.0))
        val kpRoll = 0.6 * gainScale
        val aileron = (kpRoll * (pCmd - omega.x)).coerceIn(-spec.aileronMax, spec.aileronMax)

        // Yaw: pedals plus automatic turn coordination (rudder against sideslip).
        val beta = if (v > 1.0) kotlin.math.asin((airVelBody.y / v).coerceIn(-1.0, 1.0)) else 0.0
        val rudder = (input.yaw * spec.rudderMax + 1.0 * beta * min(1.0, gainScale) - 0.1 * omega.z * gainScale)
            .coerceIn(-spec.rudderMax, spec.rudderMax)

        return Surfaces(elevator, aileron, rudder)
    }

    private fun engine(dt: Double, atm: Atmosphere.State, mach: Double): Double {
        val t = input.throttle.coerceIn(0.0, 1.0)
        val dryCmd = min(1.0, t / PilotInput.AFTERBURNER_START)
        val wetCmd = if (spec.thrustWetN > spec.thrustDryN) {
            ((t - PilotInput.AFTERBURNER_START) / (1 - PilotInput.AFTERBURNER_START)).coerceIn(0.0, 1.0)
        } else 0.0
        val k = min(1.0, dt / spec.spoolSeconds)
        engineDry += (dryCmd - engineDry) * k
        engineWet += (wetCmd - engineWet) * min(1.0, dt / 0.5)
        if (fuelKg <= 0.0) {
            engineDry = 0.0; engineWet = 0.0
            return 0.0
        }
        val sigma = atm.density / Atmosphere.SEA_LEVEL_DENSITY
        val lapse = Math.pow(sigma, 0.7)
        val ram = max(0.0, 1 + spec.ramA * mach + spec.ramB * mach * mach)
        val dry = spec.thrustIdleN + (spec.thrustDryN - spec.thrustIdleN) * engineDry
        val wet = (spec.thrustWetN - spec.thrustDryN) * engineWet
        val thrust = (dry + wet) * lapse * ram
        val flow = dry * lapse * ram * spec.tsfcDry + wet * lapse * ram * spec.tsfcWet
        fuelKg = max(0.0, fuelKg - flow * dt)
        return thrust
    }

    /** Landing gear and airframe contact with the ground. Returns world force and body moment. */
    private fun groundContact(): Pair<Vec3, Vec3> {
        var force = Vec3.ZERO
        var moment = Vec3.ZERO
        var loaded = false
        val speed = Vec3(velocity.x, velocity.y, 0.0).length()

        if (gearDown) {
            for (leg in spec.gear) {
                val p = position + attitude.rotate(leg.position)
                val depth = p.z - GROUND_Z
                if (depth <= 0) continue
                if (depth > leg.strokeM * 1.6) {
                    crash("Landing gear collapsed")
                    return Pair(Vec3.ZERO, Vec3.ZERO)
                }
                val pointVel = velocity + attitude.rotate(omega cross leg.position)
                val normal = max(0.0, leg.springNPerM * depth + leg.damperNsPerM * pointVel.z)
                if (normal <= 0) continue
                loaded = true

                // Rolling direction: the aircraft's nose, turned by nose-wheel steering.
                var heading = attitude.rotate(Vec3.X)
                if (leg.steerable) {
                    val steer = (input.roll * 0.5 + input.yaw * 0.5).coerceIn(-1.0, 1.0) *
                        0.6 * (1 - smoothstep(8.0, 40.0, speed))
                    heading = attitude.rotate(Vec3(kotlin.math.cos(steer), kotlin.math.sin(steer), 0.0))
                }
                val fwd = Vec3(heading.x, heading.y, 0.0).normalized()
                val side = Vec3(-fwd.y, fwd.x, 0.0)
                val vf = pointVel dot fwd
                val vs = pointVel dot side
                val mu = if (input.brakes) 0.55 else 0.02
                val f = fwd * (-mu * normal * tanh(vf / 0.5)) +
                    side * (-0.8 * normal * tanh(vs / 0.2)) +
                    Vec3(0.0, 0.0, -normal)
                force += f
                moment += leg.position cross attitude.inverseRotate(f)
            }
        }

        for (point in spec.structurePoints) {
            val p = position + attitude.rotate(point)
            val depth = p.z - GROUND_Z
            if (depth <= 0) continue
            val pointVel = velocity + attitude.rotate(omega cross point)
            if (pointVel.z > 4.0 || depth > 0.4 || (speed > 30 && !gearDown && pointVel.z > 2.5)) {
                crash(if (gearDown) "Hit the ground" else "Hit the ground, gear up")
                return Pair(Vec3.ZERO, Vec3.ZERO)
            }
            // A gentle scrape (tail strike, belly slide) is survivable: stiff spring and friction.
            val normal = max(0.0, 2.0e6 * depth + 2.0e5 * pointVel.z)
            val horiz = Vec3(pointVel.x, pointVel.y, 0.0)
            val f = Vec3(0.0, 0.0, -normal) + horiz.normalized() * (-0.5 * normal * tanh(horiz.length() / 0.5))
            force += f
            moment += point cross attitude.inverseRotate(f)
            loaded = true
        }

        wheelsLoaded = loaded
        return Pair(force, moment)
    }

    private fun crash(reason: String) {
        crashed = true
        crashReason = reason
        velocity = Vec3.ZERO
        omega = Vec3.ZERO
    }

    fun telemetry(): Telemetry {
        val atm = Atmosphere.at(altitudeM)
        val aero = lastAero
        val tas = velocity.length()
        val mach = tas / atm.speedOfSound
        val stall = aero?.stall ?: 0.0
        val alpha = aero?.alpha ?: 0.0
        var heading = attitude.yaw().deg()
        if (heading < 0) heading += 360.0
        val stallAngle = Aero.stallAngle(spec, mach)
        return Telemetry(
            position = position,
            attitude = attitude,
            velocity = velocity,
            altitudeFt = altitudeM * 3.28084,
            heightAboveGroundM = altitudeM,
            calibratedKt = Atmosphere.calibratedAirspeed(mach, atm.pressure) * 1.943844,
            trueKt = tas * 1.943844,
            groundKt = Vec3(velocity.x, velocity.y, 0.0).length() * 1.943844,
            mach = mach,
            verticalSpeedFpm = -velocity.z * 196.8504,
            headingDeg = heading,
            pitchDeg = attitude.pitch().deg(),
            rollDeg = attitude.roll().deg(),
            alphaDeg = alpha.deg(),
            betaDeg = (aero?.beta ?: 0.0).deg(),
            loadFactor = -lastSpecificForceBody.z / G,
            throttle = input.throttle,
            afterburner = engineWet,
            thrustN = lastThrust,
            fuelKg = fuelKg,
            fuelCapacityKg = spec.fuelCapacityKg,
            gearDown = gearDown,
            onGround = wheelsLoaded,
            brakes = input.brakes,
            speedBrake = input.speedBrake,
            elevatorRad = lastSurfaces.elevator,
            aileronRad = lastSurfaces.aileron,
            stall = stall,
            stallWarning = !wheelsLoaded && tas > 20 && (abs(alpha) > stallAngle - 3.0.rad() || stall > 0.05),
            crashed = crashed,
            crashReason = crashReason,
            flameout = fuelKg <= 0.0,
            timeS = time,
        )
    }
}

/** Wraps an angle to -PI..PI. */
fun wrapPi(a: Double): Double {
    var x = a
    while (x > PI) x -= 2 * PI
    while (x < -PI) x += 2 * PI
    return x
}
