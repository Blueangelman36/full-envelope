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
    /** Flap lever: 0 up, 0.5 take-off, 1 landing. */
    val flaps: Double = 0.0,
    /** The gun, which only does anything in a dogfight ([Dogfight]). */
    val fire: Boolean = false,
) {
    companion object {
        const val AFTERBURNER_START = 0.85
    }
}

/** Where a flight starts. Each aircraft lists the ones it can use ([AircraftSpec.starts]). */
enum class StartPoint(val label: String, val brakes: Boolean, val flaps: Double) {
    RUNWAY("Runway, ready for take-off", true, 0.5),
    /** Released from under a carrier aircraft's wing, rocket not yet lit. */
    DROP("Drop launch, 45,000 ft", false, 0.0),
    /** Rocket plane and bomber joined, in either one's cockpit, until the drop ([AirLaunch]). */
    MATED("Under the bomber's wing, 45,000 ft", false, 0.0),
    AIR_LOW("In the air, 10,000 ft", false, 0.0),
    /** At the aircraft's own cruise height and speed ([AircraftSpec.cruiseAltM]). */
    HIGH_FAST("High and fast", false, 0.0),
    APPROACH("Final approach, 5 miles out", false, 1.0),
}

/** A snapshot for the HUD and the renderer. Immutable, so another thread can read it safely. */
data class Telemetry(
    val position: Vec3,
    val attitude: Quat,
    val velocity: Vec3,
    val altitudeFt: Double,
    val heightAboveGroundM: Double,
    /** Height of the ground under the aircraft, metres above sea level. */
    val groundHeightM: Double,
    val calibratedKt: Double,
    val trueKt: Double,
    /** True airspeed scaled to sea-level density: what the airframe feels. Speed limits are set in it. */
    val equivalentKt: Double,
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
    /** Where the gear handle is. */
    val gearDown: Boolean,
    /** Where the gear actually is: 0 up and stowed, 1 down and locked. */
    val gearPosition: Double,
    /** Flaps and speed brake, 0 in .. 1 fully out. */
    val flapPosition: Double,
    val speedBrakePosition: Double,
    /** How far each gear leg's strut is pushed in, metres, in [AircraftSpec.gear] order. */
    val strutCompressionM: List<Double>,
    /** Wing sweep, 0 fully forward .. 1 fully back (0 for fixed wings). */
    val wingSweep: Double,
    /** Reaction-control thrusters are doing the steering (the air is too thin for the controls). */
    val reactionControl: Boolean,
    /** Seconds of fuel left at the present rate; infinite when nothing is burning. */
    val enduranceS: Double,
    val onGround: Boolean,
    val brakes: Boolean,
    val speedBrake: Boolean,
    /** Control surface positions in radians, for drawing them moving. */
    val elevatorRad: Double,
    val aileronRad: Double,
    val rudderRad: Double,
    val stall: Double,
    val stallWarning: Boolean,
    val crashed: Boolean,
    val crashReason: String,
    val flameout: Boolean,
    val timeS: Double,
    /** The other aircraft of a wing drop; null in every other flight. */
    val companion: LaunchMate? = null,
    /** The rocket plane is hanging from the bomber and can be dropped now. */
    val canDrop: Boolean = false,
    /** How the air here is moving, without the gusts: metres a second in world axes. */
    val wind: Vec3 = Vec3.ZERO,
    val failures: Failures = Failures.NONE,
    /** How far each engine still runs, 0 to 1, from the left; empty when all of them are well. */
    val engines: List<Double> = emptyList(),
    /** Where on the aircraft smoke comes from an engine that has just failed; null when none does. */
    val smokeAt: Vec3? = null,
    /** Where the pilot means to land: the cockpit's needles and maps lead there. */
    val airport: Airport = Airport.HOME,
)

/** Where and how fast an air start begins. */
class AirStart(val altM: Double, val speedMs: Double, val gammaDeg: Double, val alongM: Double, val gear: Boolean, val fuelKg: Double)

/**
 * Six-degree-of-freedom rigid-body flight model over the [Terrain].
 *
 * Runs at a fixed [STEP] (240 Hz) whatever the frame rate, so the landing-gear
 * springs stay stable and a run is repeatable: the same inputs give the same flight,
 * which is what lets the unit tests check handling.
 */
class FlightSim(val spec: AircraftSpec) {
    companion object {
        const val STEP = 1.0 / 240.0
        /** A failed engine: seconds until it gives nothing, seconds it smokes, and until the rudder is held against it. */
        private const val RUN_DOWN_S = 1.5
        private const val SMOKE_S = 25.0
        private const val YAW_TRIM_S = 1.2
        /** Stiffness of the airframe on the ground, N/m for each kilogram of the aircraft. */
        private const val SKIN_PER_KG = 60.0
        /** Seconds in which the rocket plane lets out full tanks. */
        private const val DUMP_S = 100.0
        const val GROUND_Z = 0.0
        const val RUNWAY_LENGTH_M = 3000.0
        const val RUNWAY_WIDTH_M = 45.0
        private const val G = Atmosphere.G0
        /** How hot the air at the compressor may get at full power, over a standard day's 288 K. */
        private const val THETA_BREAK = 1.07
        /** Seconds for the flaps to go fully out, speed brake fully open. Gear: [AircraftSpec.gearTravelS]. */
        const val FLAP_TRAVEL_S = 3.0
        const val SPEED_BRAKE_TRAVEL_S = 1.5
        /** How hard the rudder takes out the crab near the ground, against 1 for sideslip in flight. */
        private const val CRAB_GAIN = 2.5
        /** Flaps blow back as calibrated airspeed rises through this range (m/s; 230-300 kt). */
        private const val FLAP_LIMIT_START = 118.0
        private const val FLAP_LIMIT_END = 155.0

        /**
         * The fly-by-wire gains were tuned on the fighter. Other aircraft scale them by how
         * hard their controls can turn them (inertia over control power), relative to it,
         * so a 160-tonne bomber's loop behaves like the fighter's, only slower.
         */
        private fun pitchNorm(s: AircraftSpec) = (s.iyy / (s.wingAreaM2 * s.chordM * abs(s.cmDe))) / 1115.0
        private fun rollNorm(s: AircraftSpec) = (s.ixx / (s.wingAreaM2 * s.spanM * abs(s.clDa))) / 707.0
        private fun yawNorm(s: AircraftSpec) = (s.izz / (s.wingAreaM2 * s.spanM * abs(s.cnDr).coerceAtLeast(0.01))) / 4006.0

        /**
         * Where the wings of a swing-wing aircraft go by themselves: forward slow or with flaps
         * or gear out, back as Mach rises. Folding wingtips go down in two stages instead: 25
         * degrees on the way to Mach 1, all the way past about Mach 1.4.
         */
        fun sweepSchedule(spec: AircraftSpec, mach: Double, flapsOrGear: Boolean): Double {
            val w = spec.sweep ?: return 0.0
            if (flapsOrGear) return 0.0
            if (!w.foldingTips) return smoothstep(0.55, 0.92, mach)
            val half = 25.0 / w.aftDeg
            return half * smoothstep(0.60, 0.95, mach) + (1 - half) * smoothstep(1.30, 1.50, mach)
        }

        /**
         * Thrust of all engines together, given where the engine is spooled to ([dry] 0..1
         * of the dry range, [wet] 0..1 of the afterburner; for a rocket, [wet] is its thrust
         * setting, 0 for off), the air and the Mach number.
         */
        fun thrust(spec: AircraftSpec, dry: Double, wet: Double, atm: Atmosphere.State, mach: Double): Double {
            if (spec.engineKind == EngineKind.ROCKET) {
                // Exhaust pushes against the outside air: full thrust only in a vacuum.
                val p = atm.pressure / Atmosphere.SEA_LEVEL_PRESSURE
                return (spec.thrustWetN - (spec.thrustWetN - spec.thrustDryN) * p) * wet
            }
            val sigma = atm.density / Atmosphere.SEA_LEVEL_DENSITY
            val lapse = Math.pow(sigma, 0.7)
            val ram = ramFactor(spec, mach) * hotFactor(spec, mach, atm)
            val thrustDry = spec.thrustIdleN + (spec.thrustDryN - spec.thrustIdleN) * dry
            val thrustWet = (spec.thrustWetN - spec.thrustDryN) * wet
            return (thrustDry + thrustWet) * lapse * ram
        }

        /**
         * What is left of the thrust once the air arriving at the compressor is too hot. A fighter's
         * engine holds full power only up to a certain temperature there; past it, the fuel has to
         * be cut back to save the turbine (Mattingly's "theta break"). Low down that comes near
         * Mach 0.6, in the cold at 45,000 ft not until Mach 1.5, which is why such aircraft
         * are so much slower at sea level.
         */
        fun hotFactor(spec: AircraftSpec, mach: Double, atm: Atmosphere.State): Double {
            if (spec.hotLoss <= 0.0) return 1.0
            val theta = atm.temperature / Atmosphere.SEA_LEVEL_TEMPERATURE * (1 + 0.2 * mach * mach)
            return (1 - spec.hotLoss * max(0.0, theta - THETA_BREAK) / theta).coerceIn(0.1, 1.0)
        }

        fun ramFactor(spec: AircraftSpec, mach: Double): Double {
            val curve = spec.ramCurve ?: return max(0.0, 1 + spec.ramA * mach + spec.ramB * mach * mach)
            val x = (mach.coerceAtLeast(0.0) / 0.5)
            val i = x.toInt()
            if (i >= curve.size - 1) return curve.last()
            return curve[i] + (curve[i + 1] - curve[i]) * (x - i)
        }

        /**
         * The throttle setting that holds [speedMs] on a [gammaDeg] path: what the menu's air
         * starts set, so the aircraft neither speeds up nor slows down at first.
         */
        fun trimThrottle(spec: AircraftSpec, altM: Double, speedMs: Double, massKg: Double, flaps: Double, gear: Double, gammaDeg: Double = 0.0): Double {
            if (spec.engineKind == EngineKind.ROCKET) return 0.0
            val atm = Atmosphere.at(altM)
            val mach = speedMs / atm.speedOfSound
            val s = spec.swept(sweepSchedule(spec, mach, flaps > 0.0 || gear > 0.0))
            val q = 0.5 * atm.density * speedMs * speedMs
            val gamma = gammaDeg.rad()
            val g = Atmosphere.gravity(altM, speedMs * kotlin.math.cos(gamma))
            val cl = massKg * g * kotlin.math.cos(gamma) / (q * s.wingAreaM2)
            val cd = s.cd0 + Aero.waveDrag(s, mach) + s.inducedK * (1 + 0.5 * max(0.0, mach - 0.9)) * cl * cl +
                s.gearDragCd * gear + s.flapCd * flaps
            val needed = cd * q * s.wingAreaM2 + massKg * g * kotlin.math.sin(gamma)
            val f = Math.pow(atm.density / Atmosphere.SEA_LEVEL_DENSITY, 0.7) * ramFactor(s, mach) * hotFactor(s, mach, atm)
            val perUnit = needed / max(f, 1e-6)
            val dry = (perUnit - s.thrustIdleN) / (s.thrustDryN - s.thrustIdleN)
            if (dry <= 1.0 || !s.hasAfterburner) return (dry.coerceIn(0.0, 1.0)) * PilotInput.AFTERBURNER_START
            val wet = ((perUnit - s.thrustDryN) / (s.thrustWetN - s.thrustDryN)).coerceIn(0.0, 1.0)
            return PilotInput.AFTERBURNER_START + (1 - PilotInput.AFTERBURNER_START) * wet
        }

        /** Where the flap lever is at a start point (always up on an aircraft without flaps). */
        fun startFlaps(spec: AircraftSpec, start: StartPoint) = if (spec.hasFlaps) start.flaps else 0.0

        /** The throttle a start point begins with. */
        fun startThrottle(spec: AircraftSpec, start: StartPoint, route: Route = Route()): Double = when (start) {
            StartPoint.RUNWAY, StartPoint.DROP -> 0.0
            else -> {
                val c = startConditions(spec, start, route)
                val load = if (start == StartPoint.MATED) AirLaunch.massKg else 0.0
                trimThrottle(spec, c.altM, c.speedMs, spec.emptyMassKg + c.fuelKg + load, startFlaps(spec, start), if (c.gear) 1.0 else 0.0, c.gammaDeg)
            }
        }

        /** [AirStart.alongM] is along the runway of the airport it starts from ([Route.at]), the start of it being 0. */
        fun startConditions(spec: AircraftSpec, start: StartPoint, route: Route = Route()): AirStart = when (start) {
            StartPoint.RUNWAY, StartPoint.AIR_LOW -> AirStart(3048.0, if (spec.maxMach < 1.0) 180.0 else 220.0, 0.0, 0.0, false, spec.fuelCapacityKg)
            StartPoint.DROP -> AirStart(13716.0, 0.8 * Atmosphere.at(13716.0).speedOfSound, 0.0, -20000.0, false, spec.fuelCapacityKg)
            // Heading for the airfield, a minute and a half short of it, so a drop on the way
            // leaves it in gliding range. The bomber has half its fuel, or it couldn't hold the height.
            StartPoint.MATED -> AirStart(13716.0, 0.8 * Atmosphere.at(13716.0).speedOfSound, 0.0, -30000.0, false,
                spec.fuelCapacityKg * (if (spec.engineKind == EngineKind.ROCKET) 1.0 else 0.5))
            StartPoint.HIGH_FAST -> AirStart(
                spec.cruiseAltM, spec.cruiseMach * Atmosphere.at(spec.cruiseAltM).speedOfSound, 0.0, 0.0, false,
                if (spec.engineKind == EngineKind.ROCKET) 0.0 else spec.fuelCapacityKg,
            )
            StartPoint.APPROACH -> {
                // A straight path down to an aim point: the threshold for a jet's 3 degrees;
                // well short of it for a steep glider, which floats a long way after its flare.
                val glide = spec.approachGlideDeg
                val aim = if (glide > 6.0) -1800.0 else 0.0
                val distance = 9000.0
                AirStart(route.to.elevationM + distance * kotlin.math.tan(glide.rad()), spec.approachSpeedMs * 1.13, -glide, aim - distance, true,
                    spec.fuelCapacityKg * spec.approachFuelFraction)
            }
        }
    }

    /** Which airports this flight is between. [Route.from] counts at the next [reset], [Route.to] at once. */
    var route = Route()

    var position = Vec3.ZERO; private set
    var velocity = Vec3.ZERO; private set
    var attitude = Quat.IDENTITY; private set
    var omega = Vec3.ZERO; private set
    var fuelKg = spec.fuelCapacityKg; private set
    /** The gear handle; [gearPosition] follows it over [AircraftSpec.gearTravelS]. */
    var gearDown = true; private set
    var gearPosition = 1.0; private set
    var flapPosition = 0.0; private set
    var speedBrakePosition = 0.0; private set
    var wingSweep = 0.0; private set
    /** [spec] with the wings where they are now; the same object for fixed wings. */
    private var aeroSpec = spec
    private var rcsActive = false
    private val strut = DoubleArray(spec.gear.size)
    var crashed = false; private set
    var crashReason = ""; private set
    var time = 0.0; private set

    /** Spooled engine output, 0..1 of the dry range plus 0..1 of the afterburner range. */
    private var engineDry = 0.0
    private var engineWet = 0.0

    /** What has gone wrong; nothing, on nearly every flight. */
    var failures = Failures.NONE; private set
    /** How far each engine still runs: falls from 1 to 0 when it fails. */
    private val running = DoubleArray(spec.engineCount) { 1.0 }
    private var enginesWell = true
    /** The flaps' place when they jammed. */
    private var flapsStuck = 0.0
    /** The rudder held against engines that push unevenly, radians. */
    private var yawTrim = 0.0
    private var smoking: Vec3? = null
    private var smokeUntil = 0.0

    // Flight control system state
    private var pitchIntegrator = 0.0
    private var wasAirborne = false
    private var lastSurfaces = Surfaces(0.0, 0.0, 0.0)

    private var lastAero: AeroResult? = null
    private var lastSpecificForceBody = Vec3(0.0, 0.0, -G)
    private var lastThrust = 0.0
    private var wheelsLoaded = false
    /** The wind and turbulence round the aircraft; set its weather before [reset]. */
    val air = Air()
    var input = PilotInput(); private set
    private var pendingInput = PilotInput()

    init {
        reset(spec.starts.first())
    }

    /** Flying the bomber: the rocket plane is still on its wing. */
    private var carrying = false
    /** Flying the rocket plane: the bomber it is on, or has left. */
    private var carrier: Carrier? = null
    private var hanging = false
    private var dropTime = 0.0

    val massKg get() = spec.emptyMassKg + fuelKg + if (carrying) AirLaunch.massKg else 0.0
    val altitudeM get() = GROUND_Z - position.z
    /** Ground height under a world point (NED). */
    private fun groundZ(p: Vec3) = GROUND_Z - Terrain.height(p.y, p.x)
    /** Off the ground, and on nobody's wing. */
    val flying get() = !hanging && !wheelsLoaded && time > 1.0
    private val gearLocked get() = gearPosition > 0.98
    /** Nothing on the airframe is further than this from the centre of gravity. */
    private val reach = (spec.structurePoints + spec.gear.map { it.position }).maxOf { it.length() } + 2.0

    fun setInput(i: PilotInput) {
        pendingInput = i
    }

    fun toggleGear() {
        if (hanging) return   // the gear is folded against the bomber's pylon
        // A real gear handle won't raise the gear with weight on the wheels.
        if (gearDown && wheelsLoaded) return
        gearDown = !gearDown
    }

    /** Makes something go wrong now. For an engine, one that still runs, by [random]. */
    fun fail(kind: FailureKind, random: kotlin.random.Random = kotlin.random.Random.Default) {
        failures = when (kind) {
            FailureKind.ENGINE -> {
                val left = running.indices.filter { it !in failures.engines }
                if (left.isEmpty()) return
                failEngine(left.random(random))
                return
            }
            FailureKind.GEAR -> failures.copy(gear = true)
            FailureKind.FLAPS -> { flapsStuck = flapPosition; failures.copy(flaps = true) }
            FailureKind.AIR_DATA -> failures.copy(airData = true)
        }
    }

    /** Stops engine [i], counted from the left from 0. */
    fun failEngine(i: Int) {
        failures = failures.copy(engines = failures.engines + i)
        enginesWell = false
        smoking = spec.engineAt[i]
        smokeUntil = time + SMOKE_S
    }

    /** Puts [kind] right again, or everything. A mended engine takes as long to come up as from idle. */
    fun mend(kind: FailureKind? = null) {
        failures = when (kind) {
            null -> Failures.NONE
            FailureKind.ENGINE -> failures.copy(engines = emptySet())
            FailureKind.GEAR -> failures.copy(gear = false)
            FailureKind.FLAPS -> failures.copy(flaps = false)
            FailureKind.AIR_DATA -> failures.copy(airData = false)
        }
        if (failures.engines.isEmpty()) smoking = null
    }

    fun reset(start: StartPoint) {
        failures = Failures.NONE
        running.fill(1.0)
        enginesWell = true
        yawTrim = 0.0
        smoking = null
        air.reset()
        crashed = false
        crashReason = ""
        time = 0.0
        omega = Vec3.ZERO
        pitchIntegrator = 0.0
        fuelKg = spec.fuelCapacityKg
        lastSurfaces = Surfaces(0.0, 0.0, 0.0)
        val flaps = startFlaps(spec, start)
        flapPosition = flaps
        speedBrakePosition = 0.0
        wingSweep = 0.0
        aeroSpec = spec
        strut.fill(0.0)
        carrying = start == StartPoint.MATED && spec.engineKind != EngineKind.ROCKET
        carrier = null
        hanging = false
        when (start) {
            StartPoint.RUNWAY -> {
                // Wheels just touching; the struts settle in the first second.
                val wheelHeight = spec.gear.maxOf { it.position.z }
                position = route.from.place(Vec3(150.0, 0.0, 0.12 - wheelHeight))
                velocity = Vec3.ZERO
                attitude = route.from.attitude
                gearDown = true
                engineDry = 0.0; engineWet = 0.0
                wasAirborne = false
                pendingInput = PilotInput(throttle = 0.0, brakes = start.brakes, flaps = flaps)
            }
            else -> {
                val c = startConditions(spec, start, route)
                fuelKg = c.fuelKg
                airStart(route.at(start), c, startThrottle(spec, start, route), flaps)
            }
        }
        if (start == StartPoint.MATED && !carrying) {
            // The bomber is trimmed for the pair of them, and the rocket plane takes its attitude.
            val b = FlightSim(AirLaunch.bomber).also { it.air.follow(air); it.route = route; it.reset(StartPoint.MATED) }
            carrier = Carrier(b.position, b.velocity, b.attitude)
            hanging = true
            hang()
        }
        gearPosition = if (gearDown) 1.0 else 0.0
        if (spec.sweep != null) {
            wingSweep = sweepSchedule(spec, velocity.length() / Atmosphere.at(altitudeM).speedOfSound, flapPosition > 0.0 || gearDown)
            aeroSpec = spec.swept(wingSweep)
        }
        input = pendingInput
        wheelsLoaded = false
    }

    /** Begins in the air on the line of [from]'s runway, flying along it. Worked out as if it ran north, then turned. */
    private fun airStart(from: Airport, c: AirStart, throttle: Double, flaps: Double) {
        position = from.place(Vec3(c.alongM, 0.0, from.elevationM - c.altM))
        val gamma = c.gammaDeg.rad()
        velocity = Vec3(c.speedMs * kotlin.math.cos(gamma), 0.0, -c.speedMs * kotlin.math.sin(gamma))
        // Nose up by the angle of attack that carries the weight at this speed, so the
        // flight starts steady (as far as the wing can: some starts are beyond it).
        val atm = Atmosphere.at(c.altM)
        val mach = c.speedMs / atm.speedOfSound
        val q = 0.5 * atm.density * c.speedMs * c.speedMs
        val s = spec.swept(sweepSchedule(spec, mach, flaps > 0.0 || c.gear))
        val cl = massKg * Atmosphere.gravity(c.altM, velocity.x) * kotlin.math.cos(gamma) / (q * s.wingAreaM2)
        val alpha = ((cl - s.cl0 - s.flapCl * flaps) / (s.clAlpha * Aero.liftSlopeFactor(s, mach))).coerceIn(-0.05, 15.0.rad())
        attitude = Quat.fromEuler(0.0, gamma + alpha, 0.0)
        val blowing = air.wind(position, heightAboveGround())
        if (blowing != Vec3.ZERO) {
            val wind = from.own(blowing)
            // Pointed far enough into the wind to go straight along the runway's line over the ground, on the same path down.
            val crab = kotlin.math.asin((-wind.y / c.speedMs).coerceIn(-0.7, 0.7))
            val over = velocity.x * kotlin.math.cos(crab) + wind.x
            val down = over * kotlin.math.tan(-gamma)
            velocity = Vec3(over, 0.0, down)
            attitude = Quat.fromEuler(0.0, kotlin.math.asin((-(down - wind.z) / c.speedMs).coerceIn(-0.9, 0.9)) + alpha, crab)
        }
        velocity = from.turned(velocity)
        attitude = from.attitude * attitude
        gearDown = c.gear
        if (spec.engineKind == EngineKind.ROCKET) {
            engineDry = 0.0
            engineWet = 0.0
        } else {
            engineDry = min(1.0, throttle / PilotInput.AFTERBURNER_START)
            engineWet = ((throttle - PilotInput.AFTERBURNER_START) / (1 - PilotInput.AFTERBURNER_START)).coerceIn(0.0, 1.0)
        }
        wasAirborne = true
        pendingInput = PilotInput(throttle = throttle, flaps = flaps)
    }

    /** Whether the rocket plane can be let go: it is there, and it isn't being taxied about. */
    val canDrop get() = !crashed && (hanging || (carrying && !wheelsLoaded))

    /** Flying the rocket plane: lets go of the bomber. */
    fun drop() {
        if (!hanging) return
        hanging = false
        dropTime = time
        // The controls were free to move under the wing; start flying from neutral.
        lastSurfaces = Surfaces(0.0, 0.0, 0.0)
        pitchIntegrator = 0.0
        wasAirborne = true
    }

    /**
     * Flying the bomber: lets the rocket plane go, and returns the flight in its cockpit.
     * This bomber's own flight ends here; a [Carrier] takes it home. Null if there is nothing to drop.
     */
    fun dropRocket(): FlightSim? {
        if (!carrying || !canDrop) return null
        val from = this
        return FlightSim(AirLaunch.rocket).apply {
            air.follow(from.air)
            route = from.route
            reset(StartPoint.DROP)
            carrier = Carrier(from.position, from.velocity, from.attitude)
            time = from.time
            dropTime = time
            hang()
            velocity += from.attitude.rotate(from.omega cross AirLaunch.HANG)
            omega = from.omega
            input = pendingInput
        }
    }

    /** Puts the rocket plane on the bomber's pylon. */
    private fun hang() {
        val c = carrier ?: return
        attitude = c.attitude
        position = c.position + c.attitude.rotate(AirLaunch.HANG)
        velocity = c.velocity
        omega = Vec3.ZERO
    }

    /** One step on the pylon: carried along, engine off, the controls free to try. */
    private fun stepHanging(dt: Double) {
        val c = carrier ?: return
        c.step(dt, null)
        hang()
        val atm = Atmosphere.at(altitudeM)
        val height = heightAboveGround()
        val past = attitude.inverseRotate(velocity - air.wind(position, height))
        air.step(dt, position, height, past.length(), spec.spanM)
        actuators(dt, past.length() / atm.speedOfSound, atm)
        val s = Surfaces(-input.pitch * spec.elevatorMax, input.roll * spec.aileronMax, input.yaw * spec.rudderMax)
        lastAero = Aero.compute(aeroSpec, past, omega, atm, s, gearPosition, speedBrakePosition, flapPosition)
        lastSurfaces = s
        engineWet = 0.0
        lastThrust = 0.0
        lastFlow = 0.0
        lastSpecificForceBody = attitude.inverseRotate(Vec3(0.0, 0.0, -G))
    }

    /** Puts the aircraft somewhere in flight, gear up, engines at [throttle], [fuelShare] of its fuel left. */
    fun place(position: Vec3, velocity: Vec3, attitude: Quat, throttle: Double, fuelShare: Double = 1.0) {
        reset(StartPoint.AIR_LOW)
        fuelKg = spec.fuelCapacityKg * fuelShare
        this.position = position
        this.velocity = velocity
        this.attitude = attitude
        pendingInput = PilotInput(throttle = throttle)
        input = pendingInput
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
        if (hanging) return stepHanging(dt)
        carrier?.step(dt, time - dropTime)

        val atm = Atmosphere.at(altitudeM)
        val height = heightAboveGround()
        val wind = air.wind(position, height)
        val steadyBody = attitude.inverseRotate(velocity - wind)
        air.step(dt, position, height, steadyBody.length(), spec.spanM)
        val airVelBody = steadyBody - air.gust
        actuators(dt, airVelBody.length() / atm.speedOfSound, atm)
        val surfaces = flightControls(airVelBody, atm, height)
        lastSurfaces = surfaces
        val aero = Aero.compute(aeroSpec, airVelBody, omega - air.gustTurn, atm, surfaces, gearPosition, speedBrakePosition, flapPosition, Aero.groundEffect(aeroSpec, height))
        lastAero = aero

        val share = enginesRunning(dt)
        val thrust = engine(dt, atm, aero.mach, share)
        lastThrust = thrust

        var forceBody = aero.forceBody + Vec3(thrust, 0.0, 0.0)
        if (carrying) forceBody += airVelBody * (-0.5 * atm.density * airVelBody.length() * AirLaunch.DRAG_AREA_M2)
        var momentBody = aero.momentBody + reactionControl(aero.qbar)
        if (!enginesWell) {
            // Engines out on one side: the others push the nose round.
            var arm = 0.0
            for ((i, r) in running.withIndex()) arm += spec.engineAt[i].y * r
            val turn = if (share > 0) -thrust * arm / (spec.engineCount * share) else 0.0
            momentBody += Vec3(0.0, 0.0, turn)
            trimRudder(dt, turn, aero.qbar, aero.mach)
        }

        val (gearForceWorld, gearMomentBody) = groundContact()
        val gearForceBody = attitude.inverseRotate(gearForceWorld)
        forceBody += gearForceBody
        momentBody += gearMomentBody

        val m = massKg
        lastSpecificForceBody = forceBody / m

        // Translation, in the world frame, with gravity.
        val gravity = Atmosphere.gravity(altitudeM, kotlin.math.hypot(velocity.x, velocity.y))
        val accel = attitude.rotate(forceBody) / m + Vec3(0.0, 0.0, gravity)
        velocity += accel * dt
        position += velocity * dt

        // Rotation: Euler's equations with a diagonal inertia tensor.
        val inertia = Vec3(aeroSpec.ixx, spec.iyy, spec.izz)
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

    /** Engines that failed run down, mended ones come up. Returns how much of all of them runs, 1 when nothing is wrong. */
    private fun enginesRunning(dt: Double): Double {
        if (enginesWell) return 1.0
        var sum = 0.0
        for (i in running.indices) {
            val out = i in failures.engines
            running[i] = if (out) max(0.0, running[i] - dt / RUN_DOWN_S) else min(1.0, running[i] + dt / spec.spoolSeconds)
            sum += running[i]
        }
        enginesWell = failures.engines.isEmpty() && sum > spec.engineCount - 1e-9 && abs(yawTrim) < 1e-4
        if (enginesWell) yawTrim = 0.0
        return sum / spec.engineCount
    }

    /**
     * The fly-by-wire holds rudder against a dead engine, a second or two late: long enough for the
     * nose to swing, as it does. It has 85% of the rudder for that; slower than a certain speed it
     * isn't enough, and the pilot must take power off the other side.
     */
    private fun trimRudder(dt: Double, turn: Double, qbar: Double, mach: Double) {
        val power = max(qbar, 200.0) * spec.wingAreaM2 * spec.spanM * spec.cnDr * Aero.controlEffectiveness(spec, mach)
        val want = (-turn / power).coerceIn(-0.85 * spec.rudderMax, 0.85 * spec.rudderMax)
        yawTrim += (want - yawTrim) * min(1.0, dt / YAW_TRIM_S)
    }

    /** From the front wheels back to the rearmost, and how far the lowest are below the centre of gravity, metres. */
    private val wheelbase = spec.gear.maxOf { it.position.x } - spec.gear.minOf { it.position.x }
    private val wheelsBelow = spec.gear.maxOf { it.position.z }

    private fun over(v: Vec3) = kotlin.math.hypot(v.x, v.y)

    /** Above every hill the height of the ground makes no difference to anything, so it isn't worked out. */
    private fun heightAboveGround(): Double =
        if (altitudeM > Terrain.MAX_HEIGHT_M + 1500) altitudeM else altitudeM - Terrain.height(position.y, position.x)

    /** Gear, flaps and speed brake move at their own pace towards where the pilot put them. */
    private fun actuators(dt: Double, mach: Double, atm: Atmosphere.State) {
        fun approach(from: Double, to: Double, rate: Double) =
            if (to > from) min(to, from + rate) else max(to, from - rate)
        if (!failures.gear) gearPosition = approach(gearPosition, if (gearDown) 1.0 else 0.0, dt / spec.gearTravelS)
        // Flaps blow back at high speed, as real flap systems do, instead of breaking.
        val cas = Atmosphere.calibratedAirspeed(mach, atm.pressure)
        val flapTarget = (if (failures.flaps) flapsStuck else input.flaps.coerceIn(0.0, 1.0)) * (1 - smoothstep(FLAP_LIMIT_START, FLAP_LIMIT_END, cas))
        flapPosition = approach(flapPosition, flapTarget, dt / FLAP_TRAVEL_S)
        speedBrakePosition = approach(speedBrakePosition, if (input.speedBrake) 1.0 else 0.0, dt / SPEED_BRAKE_TRAVEL_S)
        val sw = spec.sweep
        if (sw != null) {
            val target = sweepSchedule(spec, mach, flapPosition > 0.0 || input.flaps > 0.0 || gearPosition > 0.0)
            val moved = approach(wingSweep, target, dt / sw.travelS)
            if (abs(moved - wingSweep) > 1e-9) {
                wingSweep = moved
                // Rebuilding the blended numbers is cheap, but not needed every step.
                if (abs(aeroSpec.clAlpha - spec.swept(wingSweep).clAlpha) > 0.005 || moved == target) aeroSpec = spec.swept(wingSweep)
            }
        }
    }

    /**
     * Small thrusters at the nose and wingtips: where the air is too thin for the control
     * surfaces, they turn the aircraft at the rates the stick asks for (gentle ones; there
     * is no g limit in a vacuum). They fade out as the air thickens.
     */
    private fun reactionControl(qbar: Double): Vec3 {
        val torque = spec.reactionControl
        val fade = if (torque == null || wheelsLoaded) 0.0 else 1 - smoothstep(1500.0, 6000.0, qbar)
        rcsActive = fade > 0.05
        if (torque == null || fade <= 0.0) return Vec3.ZERO
        val want = Vec3(input.roll * 0.6, input.pitch * 0.15, input.yaw * 0.1)
        val err = want - omega
        fun axis(e: Double, inertia: Double, max: Double) = (e * inertia * 3.0).coerceIn(-max, max) * fade
        return Vec3(axis(err.x, spec.ixx, torque.x), axis(err.y, spec.iyy, torque.y), axis(err.z, spec.izz, torque.z))
    }

    /**
     * Fly-by-wire: the stick asks for a pitch rate and a roll rate, not a surface
     * angle. With the stick centred the aircraft holds its attitude, which is what
     * makes tilt control flyable. Pitch rate is limited so the load factor stays
     * under [AircraftSpec.maxLoadFactor]; gains fall with dynamic pressure so the
     * response feels the same at 150 kt and at Mach 2.
     */
    private fun flightControls(airVelBody: Vec3, atm: Atmosphere.State, height: Double): Surfaces {
        val spec = aeroSpec
        val v = airVelBody.length()
        val qbar = 0.5 * atm.density * v * v
        val baseScale = (10000.0 / max(qbar, 1.0)).coerceIn(0.05, 3.0)
        val gainScale = baseScale * pitchNorm(spec)
        val airborne = !wheelsLoaded

        // Pitch
        // In a pull, load factor is about 1 + pitch rate x speed / g, so the rate allows for the 1 g already there.
        val gLimitedRate = (spec.maxLoadFactor - 1.0) * G / max(v, 1.0)
        val maxQ = min(spec.maxPitchRate, gLimitedRate)
        // Angle-of-attack limit: past 85% of the stall angle the stick can't pull any
        // harder, and the nose comes down by itself if it is already beyond.
        val alpha = kotlin.math.atan2(airVelBody.z, max(airVelBody.x, 1.0))
        val mach = v / atm.speedOfSound
        val alphaRoom = 0.85 * Aero.stallAngle(spec, mach) - alpha
        val qCmd = min(input.pitch * maxQ, 2.0 * alphaRoom)
        val kp = 0.45 * gainScale
        val ki = 0.7 * gainScale
        val qErr = omega.y - qCmd
        val elevator: Double
        if (airborne && qbar > 500.0) {
            // Feed-forward of most of the elevator that trims the current angle of attack,
            // so the integrator need not wind it up by itself (slow at high dynamic pressure,
            // where the commanded rates are small).
            val trim = trimElevator(spec, alpha.coerceIn(-0.5, 0.5), mach)
            if (!wasAirborne) {
                // Bumpless transfer at lift-off: start the integrator where the
                // elevator already is, so the nose doesn't jump.
                pitchIntegrator = lastSurfaces.elevator - kp * qErr - trim
            }
            pitchIntegrator = (pitchIntegrator + ki * qErr * STEP).coerceIn(-spec.elevatorMax, spec.elevatorMax)
            elevator = (kp * qErr + pitchIntegrator + trim).coerceIn(-spec.elevatorMax, spec.elevatorMax)
            wasAirborne = true
        } else {
            // On the ground (or nearly stopped) the stick moves the elevator directly.
            elevator = (-input.pitch * spec.elevatorMax + 0.3 * omega.y).coerceIn(-spec.elevatorMax, spec.elevatorMax)
            pitchIntegrator = 0.0
            wasAirborne = false
        }

        // Roll
        val pCmd = input.roll * spec.maxRollRate * min(1.0, sqrt(max(qbar, 0.0) / 4000.0))
        val kpRoll = 0.6 * baseScale * rollNorm(spec)
        val aileron = (kpRoll * (pCmd - omega.x)).coerceIn(-spec.aileronMax, spec.aileronMax)

        // Yaw: pedals plus automatic turn coordination (rudder against sideslip).
        val beta = if (v > 1.0) kotlin.math.asin((airVelBody.y / v).coerceIn(-1.0, 1.0)) else 0.0
        val yawScale = baseScale * yawNorm(spec)
        // In the last few metres of a landing, and on the wheels, it lines the nose up with the way
        // over the ground instead: after an approach pointing into a crosswind the tyres would be
        // dragged sideways, and there are no pedals on a phone to straighten it with.
        val align = if (wheelsLoaded) 1.0 else if (!gearLocked) 0.0 else 1 - smoothstep(2.0, 10.0, height - wheelsBelow)
        val slip = if (align == 0.0) beta else {
            val over = attitude.inverseRotate(velocity)
            val drift = if (over.length() > 5) kotlin.math.asin((over.y / over.length()).coerceIn(-1.0, 1.0)) else 0.0
            beta + (drift * CRAB_GAIN - beta) * align
        }
        // On the wheels the stick works the rudder too, for when the nose wheel is off the ground.
        // Not all of it: full rudder at 120 kt tips the fighter over its outer wheel.
        val pedals = (input.yaw + if (wheelsLoaded) 0.3 * input.roll * smoothstep(8.0, 40.0, over(velocity)) else 0.0).coerceIn(-1.0, 1.0)
        // A crosswind on the fins turns the nose into it. On the wheels the rudder holds against that.
        val hold = if (wheelsLoaded) (-spec.cnBeta / spec.cnDr * beta).coerceIn(-0.7 * spec.rudderMax, 0.7 * spec.rudderMax) else 0.0
        val rudder = (pedals * spec.rudderMax + hold + yawTrim + 1.0 * slip * min(1.0, baseScale) * yawNorm(spec) - 0.1 * omega.z * yawScale)
            .coerceIn(-spec.rudderMax, spec.rudderMax)

        return Surfaces(elevator, aileron, rudder)
    }

    /** 80% of the elevator that balances the pitching moment at [alpha]. */
    private fun trimElevator(spec: AircraftSpec, alpha: Double, mach: Double): Double {
        val moment = spec.cm0 + spec.flapCm * flapPosition + Aero.cmAlpha(spec, mach) * kotlin.math.sin(alpha)
        return (-0.8 * moment / (spec.cmDe * Aero.controlEffectiveness(spec, mach))).coerceIn(-spec.elevatorMax, spec.elevatorMax)
    }

    /** [share]: how much of the engines runs. */
    private fun engine(dt: Double, atm: Atmosphere.State, mach: Double, share: Double): Double {
        val t = input.throttle.coerceIn(0.0, 1.0)
        if (spec.engineKind == EngineKind.ROCKET) {
            // Off below 5%; lit, the throttle runs from the lowest stable setting to full.
            val clear = carrier == null || time - dropTime > AirLaunch.IGNITION_DELAY_S
            val cmd = if (t < 0.05 || fuelKg <= 0.0 || !clear) 0.0 else spec.rocketMinThrottle + (1 - spec.rocketMinThrottle) * ((t - 0.05) / 0.95)
            engineWet += (cmd - engineWet) * min(1.0, dt / spec.spoolSeconds)
            if (cmd == 0.0 && engineWet < 0.02) engineWet = 0.0
            val thrust = thrust(spec, 0.0, engineWet, atm, mach) * share
            // With the engine dead the rest is let out, or it would be far too heavy to land.
            if (share == 0.0) fuelKg = max(0.0, fuelKg - spec.fuelCapacityKg / DUMP_S * dt)
            fuelKg = max(0.0, fuelKg - thrust * spec.tsfcWet * dt)
            lastFlow = thrust * spec.tsfcWet
            return thrust
        }
        val dryCmd = min(1.0, t / PilotInput.AFTERBURNER_START)
        val wetCmd = if (spec.thrustWetN > spec.thrustDryN) {
            ((t - PilotInput.AFTERBURNER_START) / (1 - PilotInput.AFTERBURNER_START)).coerceIn(0.0, 1.0)
        } else 0.0
        val k = min(1.0, dt / spec.spoolSeconds)
        engineDry += (dryCmd - engineDry) * k
        engineWet += (wetCmd - engineWet) * min(1.0, dt / 0.5)
        if (fuelKg <= 0.0) {
            engineDry = 0.0; engineWet = 0.0
            lastFlow = 0.0
            return 0.0
        }
        if (share == 0.0) engineWet = 0.0
        val f = share * Math.pow(atm.density / Atmosphere.SEA_LEVEL_DENSITY, 0.7) * ramFactor(spec, mach) * hotFactor(spec, mach, atm)
        val dry = (spec.thrustIdleN + (spec.thrustDryN - spec.thrustIdleN) * engineDry) * f
        val wet = (spec.thrustWetN - spec.thrustDryN) * engineWet * f
        // The afterburner's own share of the fuel is what is left of the full figure for the
        // whole engine: about half as much thrust again for about four times the flow.
        val sfcDry = spec.tsfcDry * sfcFactor(mach, atm, 0.33)
        val sfcWet = spec.tsfcWet * sfcFactor(mach, atm, 0.15)
        val flow = dry * sfcDry + (spec.thrustWetN * sfcWet - spec.thrustDryN * sfcDry) * engineWet * f
        lastFlow = flow
        fuelKg = max(0.0, fuelKg - flow * dt)
        return dry + wet
    }

    /** Fuel per newton rises with Mach number and falls in cold air (Mattingly's engine model). */
    private fun sfcFactor(mach: Double, atm: Atmosphere.State, perMach: Double) =
        (1 + perMach * mach) * sqrt(atm.temperature / Atmosphere.SEA_LEVEL_TEMPERATURE)

    private var lastFlow = 0.0

    /** Landing gear and airframe contact with the ground. Returns world force and body moment. */
    private fun groundContact(): Pair<Vec3, Vec3> {
        var force = Vec3.ZERO
        var moment = Vec3.ZERO
        var loaded = false
        val speed = Vec3(velocity.x, velocity.y, 0.0).length()
        strut.fill(0.0)
        if (altitudeM > Terrain.MAX_HEIGHT_M + reach) {
            wheelsLoaded = false
            return Pair(force, moment)
        }

        if (gearLocked) {
            for ((i, leg) in spec.gear.withIndex()) {
                val p = position + attitude.rotate(leg.position)
                val depth = p.z - groundZ(p)
                if (depth <= 0) continue
                strut[i] = min(depth, leg.strokeM)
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
                        // At speed only as much as gives a sideways pull of a tenth of a g.
                        max(0.6 * (1 - smoothstep(8.0, 40.0, speed)), min(0.6, 0.1 * G * wheelbase / (speed * speed + 1)))
                    heading = attitude.rotate(Vec3(kotlin.math.cos(steer), kotlin.math.sin(steer), 0.0))
                }
                val fwd = Vec3(heading.x, heading.y, 0.0).normalized()
                val side = Vec3(-fwd.y, fwd.x, 0.0)
                val vf = pointVel dot fwd
                val vs = pointVel dot side
                val mu = when {
                    leg.skid -> 0.35
                    input.brakes && leg.braked -> 0.55 - 0.2 * air.weather.rain   // a wet runway
                    else -> 0.02
                }
                val f = fwd * (-mu * normal * tanh(vf / 0.5)) +
                    side * (-0.8 * normal * tanh(vs / 0.2)) +
                    Vec3(0.0, 0.0, -normal)
                force += f
                moment += leg.position cross attitude.inverseRotate(f)
            }
        }

        // Stiff enough that the heaviest, lying on two points, sinks a few centimetres and not half a metre.
        val skin = max(2.0e6, massKg * SKIN_PER_KG)
        for (point in spec.structurePoints) {
            val p = position + attitude.rotate(point)
            val depth = p.z - groundZ(p)
            if (depth <= 0) continue
            val pointVel = velocity + attitude.rotate(omega cross point)
            if (pointVel.z > 4.0 || depth > 0.4 || (speed > 30 && !gearLocked && velocity.z > 2.5)) {
                crash(
                    when {
                        gearLocked -> "Hit the ground"
                        gearPosition > 0.02 -> "Hit the ground, gear not locked down"
                        else -> "Hit the ground, gear up"
                    },
                )
                return Pair(Vec3.ZERO, Vec3.ZERO)
            }
            // A gentle scrape (tail strike, belly slide) is survivable: stiff spring and friction.
            val normal = max(0.0, skin * depth + 0.1 * skin * pointVel.z)
            val horiz = Vec3(pointVel.x, pointVel.y, 0.0)
            val f = Vec3(0.0, 0.0, -normal) + horiz.normalized() * (-0.5 * normal * tanh(horiz.length() / 0.5))
            force += f
            moment += point cross attitude.inverseRotate(f)
            loaded = true
        }

        wheelsLoaded = loaded
        return Pair(force, moment)
    }

    /** Ends the flight from outside it: shot down, or run into. */
    fun wreck(reason: String) {
        if (!crashed) crash(reason)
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
        val height = heightAboveGround()
        val wind = air.wind(position, height)
        // What the instruments show: past the wind, and as much of the gusts as they can follow.
        val tas = max(0.0, (velocity - wind).length() - (if (wheelsLoaded && velocity.length() < 5) 0.0 else air.gustShown))
        val mach = tas / atm.speedOfSound
        val stall = aero?.stall ?: 0.0
        val alpha = aero?.alpha ?: 0.0
        var heading = attitude.yaw().deg()
        if (heading < 0) heading += 360.0
        val stallAngle = Aero.stallAngle(aeroSpec, mach) - 2.0.rad() * flapPosition
        val groundHeight = Terrain.height(position.y, position.x)
        return Telemetry(
            airport = route.to,
            position = position,
            attitude = attitude,
            velocity = velocity,
            altitudeFt = altitudeM * 3.28084,
            heightAboveGroundM = altitudeM - groundHeight,
            groundHeightM = groundHeight,
            calibratedKt = Atmosphere.calibratedAirspeed(mach, atm.pressure) * 1.943844,
            trueKt = tas * 1.943844,
            equivalentKt = tas * sqrt(atm.density / Atmosphere.SEA_LEVEL_DENSITY) * 1.943844,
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
            // For a rocket, how hard it is burning; the renderer draws the flame from this.
            afterburner = engineWet,
            thrustN = lastThrust,
            fuelKg = fuelKg,
            fuelCapacityKg = spec.fuelCapacityKg,
            gearDown = gearDown,
            gearPosition = gearPosition,
            flapPosition = flapPosition,
            speedBrakePosition = speedBrakePosition,
            strutCompressionM = strut.toList(),
            wingSweep = wingSweep,
            reactionControl = rcsActive,
            enduranceS = if (lastFlow > 1e-9) fuelKg / lastFlow else Double.POSITIVE_INFINITY,
            onGround = wheelsLoaded,
            brakes = input.brakes,
            speedBrake = input.speedBrake,
            elevatorRad = lastSurfaces.elevator,
            aileronRad = lastSurfaces.aileron,
            rudderRad = lastSurfaces.rudder,
            stall = stall,
            stallWarning = !wheelsLoaded && !hanging && tas > 20 && (abs(alpha) > stallAngle - 3.0.rad() || stall > 0.05),
            crashed = crashed,
            crashReason = crashReason,
            flameout = fuelKg <= 0.0 || failures.engines.size == spec.engineCount,
            timeS = time,
            companion = carrier?.let { LaunchMate(AirLaunch.bomber, it.position, it.attitude, it.velocity, hanging) }
                ?: if (carrying) LaunchMate(AirLaunch.rocket, position + attitude.rotate(AirLaunch.HANG), attitude, velocity, true) else null,
            canDrop = canDrop,
            wind = wind,
            failures = failures,
            engines = if (enginesWell) emptyList() else running.toList(),
            smokeAt = if (time < smokeUntil) smoking else null,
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
