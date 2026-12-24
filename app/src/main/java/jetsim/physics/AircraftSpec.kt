package jetsim.physics

import kotlin.math.abs
import kotlin.math.max

/** A wheel (or a skid): where it touches (body frame, metres, with the leg extended) and its strut. */
data class GearLeg(
    val position: Vec3,
    val springNPerM: Double,
    val damperNsPerM: Double,
    val strokeM: Double,
    val steerable: Boolean,
    /** A skid, not a wheel: it drags along the ground whether or not the brakes are on. */
    val skid: Boolean = false,
    /** Nose wheels have no brakes. */
    val braked: Boolean = !steerable,
)

enum class EngineKind {
    /** Turbojets and turbofans, with or without afterburner: thrust falls with air density. */
    JET,
    /** A liquid-fuel rocket: thrust rises a little as the air thins and doesn't need air at all. */
    ROCKET,
}

/**
 * A wing that sweeps back in flight. The spec's own numbers are for the wings fully forward;
 * these are the ones that change, fully swept. In between, [FlightSim] blends the two.
 */
data class SweepSpec(
    val forwardDeg: Double,
    val aftDeg: Double,
    /** Seconds to go all the way from forward to aft. */
    val travelS: Double,
    val clAlpha: Double,
    val alphaStallRad: Double,
    val cd0: Double,
    val inducedK: Double,
    val machCritical: Double,
    val waveDragPeak: Double,
    val spanM: Double,
    val clP: Double,
    val ixx: Double,
    /** Not the whole wing sweeping back but its tips folding down: [forwardDeg] and [aftDeg] are how far. */
    val foldingTips: Boolean = false,
)

/**
 * Everything that makes one aircraft fly the way it does. Figures are public,
 * approximate values for the class of aircraft (dimensions, weights, thrust),
 * and textbook-range stability derivatives tuned so the handling tests pass.
 * They are not manufacturer data. Fuel loads are sometimes less than the real
 * aircraft's maximum, so take-offs fit the 3,000 m runway.
 */
data class AircraftSpec(
    val id: String,
    val name: String,
    val description: String,

    // Geometry
    val wingAreaM2: Double,
    val spanM: Double,
    val chordM: Double,

    // Mass (kg) and inertia (kg m^2, body axes)
    val emptyMassKg: Double,
    val fuelCapacityKg: Double,
    val ixx: Double,
    val iyy: Double,
    val izz: Double,

    // Lift
    val cl0: Double,
    val clAlpha: Double,            // per rad, low subsonic
    val alphaStallRad: Double,      // at low Mach
    val flatPlateCl: Double,        // post-stall lift peak

    // Drag
    val cd0: Double,
    val inducedK: Double,           // CDi = k CL^2
    val machCritical: Double,       // where wave drag starts
    val waveDragPeak: Double,       // extra CD at Mach 1.05
    val gearDragCd: Double,
    val brakeDragCd: Double,        // speed brake, fully open; 0 if there is none
    // Flaps, fully down: extra lift, drag and (nose-down) pitching moment; 0 if there are none
    val flapCl: Double = 0.35,
    val flapCd: Double = 0.045,
    val flapCm: Double = -0.03,

    // Side force and moments (per rad; rate terms per normalised rate)
    val cyBeta: Double,
    val clBeta: Double,
    val clP: Double,
    val clR: Double,
    val clDa: Double,
    val clDr: Double,
    val cm0: Double,
    val cmAlpha: Double,
    val cmQ: Double,
    val cmDe: Double,
    val cnBeta: Double,
    val cnR: Double,
    val cnP: Double,
    val cnDa: Double,
    val cnDr: Double,

    // Control surface limits (rad)
    val elevatorMax: Double,
    val aileronMax: Double,
    val rudderMax: Double,

    // Engines (all engines together)
    val engineKind: EngineKind = EngineKind.JET,
    val engineCount: Int = 2,
    val thrustIdleN: Double,
    /** Jets: full dry thrust at sea level. Rockets: full thrust at sea level. */
    val thrustDryN: Double,
    /** Jets: with afterburner, equal to dry if there is none. Rockets: full thrust in a vacuum. */
    val thrustWetN: Double,
    val ramA: Double = 0.0,         // thrust x (1 + ramA M + ramB M^2): intake ram effect
    val ramB: Double = 0.0,
    /** Instead of ramA/ramB: the ram factor at Mach 0, 0.5, 1.0 ... (linear between, held past the end). */
    val ramCurve: DoubleArray? = null,
    /** How fast thrust falls once the air reaching the compressor is too hot for full power ([FlightSim.hotFactor]); 0 leaves it out. */
    val hotLoss: Double = 0.0,
    val spoolSeconds: Double,
    /** Fuel, kg per N of thrust per second, standing still at sea level. Wet: for the whole thrust with full afterburner. */
    val tsfcDry: Double,
    val tsfcWet: Double,
    /** Rockets: the lowest thrust setting while lit, as a fraction of full. */
    val rocketMinThrottle: Double = 0.5,

    // Fly-by-wire limits
    val maxPitchRate: Double,       // rad/s
    val maxRollRate: Double,        // rad/s
    val maxLoadFactor: Double,      // g
    /** Above either of these the HUD warns OVERSPEED. The second (knots, equivalent airspeed) is what limits it low down. */
    val maxMach: Double,
    val maxEquivalentKt: Double,

    /** Small thrusters for turning the aircraft where the air is too thin for its controls (N m, body axes); null if none. */
    val reactionControl: Vec3? = null,
    val sweep: SweepSpec? = null,

    // Ground
    val gear: List<GearLeg>,
    val gearTravelS: Double = 4.5,
    /** Points on the airframe that must not touch the ground (nose, tail, wingtips, fins). */
    val structurePoints: List<Vec3>,
    /** Pilot's eye, body frame. */
    val cockpit: Vec3,
    /** Exhaust nozzles, body frame, for the flame and the contrails. */
    val nozzles: List<Vec3>,
    /** The right wingtip's trailing edge, body frame, for wingtip vapour. */
    val wingtip: Vec3,

    // How it is flown (also used by the tests)
    /** Where the flights can start, in menu order. */
    val starts: List<StartPoint>,
    /** The "high and fast" start: altitude (m) and Mach. */
    val cruiseAltM: Double,
    val cruiseMach: Double,
    val rotateSpeedMs: Double,
    /** Nose-up attitude to hold after rotating, degrees. */
    val climbPitchDeg: Double,
    val approachSpeedMs: Double,
    /** Descent angle on the approach, degrees (3 for an ordinary jet; far steeper for a glider). */
    val approachGlideDeg: Double = 3.0,
    /** How full the tanks are at the start of an approach. */
    val approachFuelFraction: Double = 0.3,
    /** Rough size, for the chase camera's distance (metres). */
    val lengthM: Double,
    /**
     * Where the centre of gravity is on the drawing the 3D model was measured from. Every
     * position above is measured from the centre of gravity, which is what the aircraft
     * turns about; the model builders work in the drawing's own coordinates.
     */
    val cgOnDrawing: Vec3 = Vec3.ZERO,
) {
    /** The same aircraft with every position moved by [by]. */
    private fun shifted(by: Vec3) = copy(
        gear = gear.map { it.copy(position = it.position + by) },
        structurePoints = structurePoints.map { it + by },
        cockpit = cockpit + by,
        nozzles = nozzles.map { it + by },
        wingtip = wingtip + by,
    )

    /** Turns positions read off the drawing into positions about the centre of gravity, [cg] on that drawing. */
    fun balancedAt(cg: Vec3) = shifted(-cg).copy(cgOnDrawing = cg)

    /** Positions as they are on the drawing, for building the 3D model. */
    fun onDrawing() = shifted(cgOnDrawing).copy(cgOnDrawing = Vec3.ZERO)

    val hasFlaps get() = flapCl > 0.0
    val hasSpeedBrake get() = brakeDragCd > 0.0
    /**
     * Where each engine pushes, from the left wing to the right. The heavy bomber has two in each
     * pod, with one nozzle here for the pair.
     */
    val engineAt: List<Vec3> by lazy {
        val pods = nozzles.sortedBy { it.y }
        if (pods.size == engineCount) pods else pods.flatMap { listOf(it - Vec3.Y * POD_HALF_M, it + Vec3.Y * POD_HALF_M) }
    }

    /** How hard the engine behind [nozzle] runs, 0 to 1, when each runs as [engines] say (left to right; empty: all well). */
    fun running(nozzle: Vec3, engines: List<Double>): Double {
        if (engines.isEmpty()) return 1.0
        var most = 0.0
        for ((i, at) in engineAt.withIndex()) if (abs(at.y - nozzle.y) <= POD_HALF_M + 0.01) most = max(most, engines[i])
        return most
    }

    val hasAfterburner get() = engineKind == EngineKind.JET && thrustWetN > thrustDryN
    val canTakeOff get() = StartPoint.RUNWAY in starts

    /** The blend of forward and swept numbers at sweep [s] (0 forward .. 1 fully aft). */
    fun swept(s: Double): AircraftSpec {
        val w = sweep ?: return this
        fun mix(a: Double, b: Double) = a + (b - a) * s
        return copy(
            clAlpha = mix(clAlpha, w.clAlpha),
            alphaStallRad = mix(alphaStallRad, w.alphaStallRad),
            cd0 = mix(cd0, w.cd0),
            inducedK = mix(inducedK, w.inducedK),
            machCritical = mix(machCritical, w.machCritical),
            waveDragPeak = mix(waveDragPeak, w.waveDragPeak),
            spanM = mix(spanM, w.spanM),
            clP = mix(clP, w.clP),
            ixx = mix(ixx, w.ixx),
        )
    }

    /** The menu label for a start point, with this aircraft's own numbers where they differ. */
    fun startLabel(start: StartPoint): String = when (start) {
        StartPoint.HIGH_FAST ->
            if (engineKind == EngineKind.ROCKET) "Re-entry, %,d ft, Mach %.0f".format((cruiseAltM * 3.28084 / 1000).toInt() * 1000, cruiseMach)
            else "High and fast, %,d ft, Mach %.1f".format((cruiseAltM * 3.28084 / 1000).toInt() * 1000, cruiseMach)
        StartPoint.MATED -> if (engineKind == EngineKind.ROCKET) "Under the bomber's wing, 45,000 ft" else "Carrying the rocket plane, 45,000 ft"
        else -> start.label
    }
}

private val JET_STARTS = listOf(StartPoint.RUNWAY, StartPoint.AIR_LOW, StartPoint.HIGH_FAST, StartPoint.APPROACH)

/**
 * The aircraft. Positions are read off three-view drawings, metres from the drawing's origin
 * (x forward, z down), and end with [AircraftSpec.balancedAt]: the centre of gravity, placed
 * where the main wheels carry about nine tenths of the weight. That comes out at 23 to 32% of
 * the wing's mean chord, where such aircraft are really balanced. The heavy bomber's tandem
 * trucks share the weight, so its centre of gravity comes from the wing alone (29%), and so
 * does the rocket plane's, whose skids are far back under the tail.
 * Wheels: how far down they hang with no weight on them; standing, the struts give 0.12 to
 * 0.26 m, which puts the aircraft at its real height.
 */
/** Half the way between the two engines of a pod, metres. */
private const val POD_HALF_M = 0.7

object Aircraft {
    /**
     * A twin-engine stealth air-superiority fighter. Sized like the F-22 class (13.6 m span,
     * 78 m^2 wing, about 29 t at take-off, two 116 kN afterburning engines), so it can cruise
     * supersonic without afterburner and reach about Mach 2 with it. Low down its engines run
     * too hot for full power ([hotLoss]), so there it stops at about Mach 1.2.
     */
    val stealthFighter = AircraftSpec(
        id = "asf",
        name = "Stealth fighter",
        description = "Twin-engine air-superiority fighter. Supercruise, Mach 2 with afterburner, 9 g.",
        wingAreaM2 = 78.0, spanM = 13.6, chordM = 5.75,
        emptyMassKg = 19700.0, fuelCapacityKg = 8200.0,
        ixx = 60000.0, iyy = 300000.0, izz = 340000.0,
        cl0 = 0.08, clAlpha = 3.8, alphaStallRad = 28.0.rad(), flatPlateCl = 1.1,
        cd0 = 0.020, inducedK = 0.18, machCritical = 0.85, waveDragPeak = 0.021,
        gearDragCd = 0.02, brakeDragCd = 0.05,
        cyBeta = -0.9, clBeta = -0.08, clP = -0.30, clR = 0.06, clDa = 0.08, clDr = -0.005,
        cm0 = 0.0, cmAlpha = -0.35, cmQ = -6.0, cmDe = -0.6,
        cnBeta = 0.12, cnR = -0.25, cnP = -0.02, cnDa = 0.0, cnDr = 0.08,
        elevatorMax = 25.0.rad(), aileronMax = 25.0.rad(), rudderMax = 30.0.rad(),
        engineCount = 2,
        thrustIdleN = 10000.0, thrustDryN = 205000.0, thrustWetN = 312000.0,
        ramCurve = doubleArrayOf(1.0, 1.21, 1.33, 1.45, 2.13, 3.3), hotLoss = 1.6, spoolSeconds = 1.5, tsfcDry = 1.75e-5, tsfcWet = 5.0e-5,
        maxPitchRate = 0.6, maxRollRate = 3.5, maxLoadFactor = 9.0, maxMach = 2.25, maxEquivalentKt = 800.0,
        gear = listOf(
            GearLeg(Vec3(4.1, 0.0, 2.06), 1.9e5, 2.5e4, 0.4, steerable = true),
            GearLeg(Vec3(-2.0, -1.61, 2.1), 5.4e5, 8.2e4, 0.45, steerable = false),
            GearLeg(Vec3(-2.0, 1.61, 2.1), 5.4e5, 8.2e4, 0.45, steerable = false),
        ),
        structurePoints = listOf(
            Vec3(9.8, 0.0, 0.17),   // nose
            Vec3(7.9, 0.0, 0.61), Vec3(-3.0, 0.0, 0.8),   // belly
            Vec3(2.89, -0.62, 0.89), Vec3(2.89, 0.62, 0.89),   // intakes
            Vec3(-2.8, -6.8, 0.13), Vec3(-2.8, 6.8, 0.13),   // wingtips
            Vec3(-3.97, -6.8, 0.12), Vec3(-3.97, 6.8, 0.12),
            Vec3(-8.64, -4.52, 0.06), Vec3(-8.64, 4.52, 0.06),   // tailplanes
            Vec3(-9.15, -2.89, 0.06), Vec3(-9.15, 2.89, 0.06),
            Vec3(-4.81, -2.96, -3.11), Vec3(-4.81, 2.96, -3.11),   // fin tips
            Vec3(4.6, 0.0, -1.55),   // canopy
        ),
        cockpit = Vec3(5.4, 0.0, -1.02),
        nozzles = listOf(Vec3(-6.6, -0.6, 0.0), Vec3(-6.6, 0.6, 0.0)),
        wingtip = Vec3(-4.0, 6.8, 0.12),
        starts = JET_STARTS, cruiseAltM = 13716.0, cruiseMach = 1.5,
        rotateSpeedMs = 70.0, climbPitchDeg = 12.0, approachSpeedMs = 75.0,
        lengthM = 19.0,
    ).balancedAt(Vec3(-1.25, 0.0, 0.0))

    /**
     * A four-engine supersonic bomber with variable-sweep wings, in the B-1 class: 41.7 m span
     * with the wings forward, 24 m swept; 181 m^2; four 137 kN afterburning turbofans. The
     * wings sweep themselves: forward for take-off and landing, back as Mach rises.
     */
    val swingWingBomber = AircraftSpec(
        id = "swb",
        name = "Swing-wing bomber",
        description = "Four-engine supersonic bomber. Wings sweep from 15° to 67° by themselves as speed rises.",
        wingAreaM2 = 181.0, spanM = 41.7, chordM = 6.0,
        emptyMassKg = 87000.0, fuelCapacityKg = 80000.0,
        ixx = 5.0e6, iyy = 1.9e7, izz = 2.3e7,
        cl0 = 0.15, clAlpha = 5.2, alphaStallRad = 15.0.rad(), flatPlateCl = 1.1,
        cd0 = 0.018, inducedK = 0.05, machCritical = 0.72, waveDragPeak = 0.05,
        gearDragCd = 0.025, brakeDragCd = 0.04,
        flapCl = 0.75, flapCd = 0.06, flapCm = -0.05,
        cyBeta = -0.8, clBeta = -0.06, clP = -0.35, clR = 0.06, clDa = 0.06, clDr = 0.004,
        cm0 = 0.0, cmAlpha = -0.4, cmQ = -18.0, cmDe = -1.5,
        cnBeta = 0.10, cnR = -0.20, cnP = -0.02, cnDa = 0.0, cnDr = 0.07,
        elevatorMax = 25.0.rad(), aileronMax = 20.0.rad(), rudderMax = 25.0.rad(),
        engineCount = 4,
        thrustIdleN = 16000.0, thrustDryN = 308000.0, thrustWetN = 548000.0,
        ramA = 0.35, ramB = -0.12, spoolSeconds = 3.0, tsfcDry = 1.6e-5, tsfcWet = 6.2e-5,
        maxPitchRate = 0.25, maxRollRate = 1.0, maxLoadFactor = 3.0, maxMach = 1.25, maxEquivalentKt = 600.0,
        sweep = SweepSpec(
            forwardDeg = 15.0, aftDeg = 67.5, travelS = 12.0,
            clAlpha = 3.2, alphaStallRad = 20.0.rad(), cd0 = 0.015, inducedK = 0.16,
            machCritical = 0.92, waveDragPeak = 0.022, spanM = 24.1, clP = -0.22, ixx = 3.2e6,
        ),
        gear = listOf(
            GearLeg(Vec3(13.2, 0.0, 3.62), 8.6e5, 1.3e5, 0.5, steerable = true),
            GearLeg(Vec3(-3.7, -2.21, 3.65), 2.9e6, 4.6e5, 0.55, steerable = false),
            GearLeg(Vec3(-3.7, 2.21, 3.65), 2.9e6, 4.6e5, 0.55, steerable = false),
        ),
        gearTravelS = 8.0,
        structurePoints = listOf(
            Vec3(22.0, 0.0, -0.06),   // nose
            Vec3(18.42, 0.0, 0.62),   // chin
            Vec3(13.74, 0.0, -2.61),   // cabin roof
            Vec3(-2.5, -3.68, 2.0), Vec3(-2.5, 3.68, 2.0),   // engine pods
            Vec3(-9.0, -3.68, 2.04), Vec3(-9.0, 3.68, 2.04),
            Vec3(-20.0, 0.0, 0.05), Vec3(-21.6, 0.0, -0.63),   // tail cone
            Vec3(-20.8, 0.0, -7.15),   // fin
            Vec3(-22.1, -6.85, -3.15), Vec3(-22.1, 6.85, -3.15),   // tailplanes
            Vec3(-4.16, -20.85, 0.69), Vec3(-4.16, 20.85, 0.69),   // wingtips
            Vec3(-6.04, -20.85, 0.69), Vec3(-6.04, 20.85, 0.69),
        ),
        cockpit = Vec3(14.9, -0.45, -1.85),
        nozzles = listOf(Vec3(-12.0, -4.38, 0.95), Vec3(-12.0, 4.38, 0.95), Vec3(-12.0, -2.98, 0.95), Vec3(-12.0, 2.98, 0.95)),
        wingtip = Vec3(-6.1, 20.8, 0.69),
        starts = JET_STARTS, cruiseAltM = 9144.0, cruiseMach = 0.9,
        rotateSpeedMs = 80.0, climbPitchDeg = 9.0, approachSpeedMs = 80.0,
        lengthM = 44.5,
    ).balancedAt(Vec3(-1.75, 0.0, 0.0))

    /**
     * A four-engine stealth bomber with no tail at all, in the B-2 class: 52.4 m span,
     * 478 m^2, four 77 kN turbofans buried in the wing, subsonic. With no fin, it is steered
     * in yaw by split surfaces at the wingtips that open like beaks; opened on both sides
     * they are its speed brake.
     */
    val flyingWingBomber = AircraftSpec(
        id = "fwb",
        name = "Flying-wing bomber",
        description = "Tailless stealth bomber. Subsonic, long-legged; yaw by split wingtip brakes.",
        wingAreaM2 = 478.0, spanM = 52.4, chordM = 9.1,
        emptyMassKg = 71700.0, fuelCapacityKg = 60000.0,
        ixx = 1.0e7, iyy = 2.4e6, izz = 1.2e7,
        cl0 = 0.05, clAlpha = 4.3, alphaStallRad = 16.0.rad(), flatPlateCl = 1.0,
        cd0 = 0.0095, inducedK = 0.07, machCritical = 0.80, waveDragPeak = 0.06,
        gearDragCd = 0.025, brakeDragCd = 0.03,
        flapCl = 0.0, flapCd = 0.0, flapCm = 0.0,
        cyBeta = -0.3, clBeta = -0.12, clP = -0.40, clR = 0.10, clDa = 0.06, clDr = 0.0,
        cm0 = 0.0, cmAlpha = -0.15, cmQ = -3.0, cmDe = -0.35,
        cnBeta = 0.015, cnR = -0.06, cnP = -0.01, cnDa = 0.0, cnDr = 0.03,
        elevatorMax = 30.0.rad(), aileronMax = 30.0.rad(), rudderMax = 45.0.rad(),
        engineCount = 4,
        thrustIdleN = 12000.0, thrustDryN = 308000.0, thrustWetN = 308000.0,
        ramA = 0.15, ramB = -0.15, spoolSeconds = 4.0, tsfcDry = 1.65e-5, tsfcWet = 1.65e-5,
        maxPitchRate = 0.25, maxRollRate = 0.9, maxLoadFactor = 2.5, maxMach = 0.95, maxEquivalentKt = 500.0,
        gear = listOf(
            GearLeg(Vec3(9.2, 0.0, 3.08), 7.0e5, 1.0e5, 0.45, steerable = true),
            GearLeg(Vec3(-0.28, -6.05, 3.13), 2.3e6, 3.7e5, 0.5, steerable = false),
            GearLeg(Vec3(-0.28, 6.05, 3.13), 2.3e6, 3.7e5, 0.5, steerable = false),
        ),
        gearTravelS = 7.0,
        structurePoints = listOf(
            Vec3(10.24, 0.0, 0.51),   // nose
            Vec3(7.65, 0.0, 1.27), Vec3(3.19, 0.0, 1.5), Vec3(-2.39, 0.0, 1.12),   // belly
            Vec3(5.4, 0.0, -1.62),   // cabin roof
            Vec3(-10.1, -22.1, 0.08), Vec3(-10.1, 22.1, 0.08),   // the notches inboard of the tips
            Vec3(-7.45, -26.1, 0.1), Vec3(-7.45, 26.1, 0.1),   // wingtips
            Vec3(-9.7, 0.0, 0.0),   // tail
        ),
        cockpit = Vec3(7.0, -0.6, -0.95),
        nozzles = listOf(Vec3(-4.4, -3.5, -0.4), Vec3(-4.4, 3.5, -0.4), Vec3(-4.4, -4.6, -0.4), Vec3(-4.4, 4.6, -0.4)),
        wingtip = Vec3(-7.5, 26.1, 0.1),
        starts = JET_STARTS, cruiseAltM = 12192.0, cruiseMach = 0.8,
        rotateSpeedMs = 74.0, climbPitchDeg = 9.0, approachSpeedMs = 70.0,
        lengthM = 30.0,
    ).balancedAt(Vec3(0.75, 0.0, 0.0))

    /**
     * A Mach 3 strategic reconnaissance jet in the SR-71 class: 32.7 m long, 16.9 m span,
     * 170 m^2, two 145 kN engines whose inlets turn them into ramjets at speed, so thrust
     * grows with Mach up to about 3.2. Cruises at 75,000-85,000 ft; can't do much below.
     */
    val mach3Recon = AircraftSpec(
        id = "m3r",
        name = "Mach 3 reconnaissance jet",
        description = "Twin-engine reconnaissance jet. Cruises at Mach 3.2 above 75,000 ft; engines work best flat out.",
        wingAreaM2 = 166.8, spanM = 16.9, chordM = 12.0,
        emptyMassKg = 30600.0, fuelCapacityKg = 36000.0,
        ixx = 1.0e6, iyy = 3.5e6, izz = 4.4e6,
        cl0 = 0.0, clAlpha = 2.9, alphaStallRad = 22.0.rad(), flatPlateCl = 1.0,
        cd0 = 0.011, inducedK = 0.25, machCritical = 0.85, waveDragPeak = 0.018,
        gearDragCd = 0.02, brakeDragCd = 0.0,
        flapCl = 0.0, flapCd = 0.0, flapCm = 0.0,
        cyBeta = -0.5, clBeta = -0.05, clP = -0.20, clR = 0.04, clDa = 0.05, clDr = 0.003,
        // The long chined forebody lifts ahead of the centre of gravity: only mildly
        // stable, so the elevons can still trim the 7-8 degrees it needs at Mach 3.
        cm0 = 0.02, cmAlpha = -0.12, cmQ = -4.0, cmDe = -0.35,
        cnBeta = 0.09, cnR = -0.15, cnP = -0.01, cnDa = 0.0, cnDr = 0.06,
        elevatorMax = 20.0.rad(), aileronMax = 20.0.rad(), rudderMax = 20.0.rad(),
        engineCount = 2,
        thrustIdleN = 12000.0, thrustDryN = 222000.0, thrustWetN = 302000.0,
        ramCurve = doubleArrayOf(1.0, 1.05, 1.2, 1.6, 2.3, 3.4, 5.0, 4.0, 1.5),
        spoolSeconds = 3.0, tsfcDry = 2.3e-5, tsfcWet = 4.6e-5,
        maxPitchRate = 0.3, maxRollRate = 1.4, maxLoadFactor = 3.0, maxMach = 3.3, maxEquivalentKt = 500.0,
        gear = listOf(
            GearLeg(Vec3(6.4, 0.0, 2.4), 3.2e5, 4.6e4, 0.45, steerable = true),
            GearLeg(Vec3(-5.9, -2.54, 2.42), 1.3e6, 2.0e5, 0.45, steerable = false),
            GearLeg(Vec3(-5.9, 2.54, 2.42), 1.3e6, 2.0e5, 0.45, steerable = false),
        ),
        gearTravelS = 6.0,
        structurePoints = listOf(
            Vec3(17.0, 0.0, 0.27),   // nose
            Vec3(-15.74, 0.0, -0.52),   // tail
            Vec3(-2.6, -4.24, 0.65), Vec3(-2.6, 4.24, 0.65),   // engines
            Vec3(-12.94, -4.24, 0.53), Vec3(-12.94, 4.24, 0.53),
            Vec3(-11.8, -3.59, -3.71), Vec3(-11.8, 3.59, -3.71),   // fin tips
            Vec3(-13.36, -3.58, -3.71), Vec3(-13.36, 3.58, -3.71),
            Vec3(-12.45, -8.3, 0.08), Vec3(-12.45, 8.3, 0.08),   // wingtips
        ),
        cockpit = Vec3(10.75, 0.0, -0.92),
        nozzles = listOf(Vec3(-13.5, -4.24, -0.24), Vec3(-13.5, 4.24, -0.24)),
        wingtip = Vec3(-12.1, 8.45, 0.08),
        starts = JET_STARTS, cruiseAltM = 22860.0, cruiseMach = 3.0,
        rotateSpeedMs = 93.0, climbPitchDeg = 11.0, approachSpeedMs = 88.0,
        lengthM = 32.7,
    ).balancedAt(Vec3(-4.7, 0.0, 0.0))

    /**
     * A six-engine Mach 3 bomber in the XB-70 class: 57.6 m long, 32 m span, a 585 m^2 delta
     * wing, a canard, two fins, and six 133 kN afterburning engines side by side in one box
     * under the wing. The wingtips fold down as it goes supersonic, 25 degrees and then 65,
     * which steadies it and traps its own shock wave's pressure under the wing. It takes off
     * and lands fast, like the real one, which used a longer runway than this airfield's:
     * here it carries 127 of its 136 tonnes of fuel, for the 242 tonnes (534,000 lb) it is
     * usually quoted at. A flight report has it rotating at 195 knots and leaving at 215.
     */
    val mach3Bomber = AircraftSpec(
        id = "m3b",
        name = "Mach 3 bomber",
        description = "Six-engine delta with folding wingtips. Mach 3 at 73,000 ft; big, fast and heavy to land.",
        wingAreaM2 = 585.0, spanM = 32.0, chordM = 23.9,
        emptyMassKg = 115000.0, fuelCapacityKg = 127000.0,
        ixx = 2.4e6, iyy = 2.7e7, izz = 3.0e7,
        cl0 = 0.02, clAlpha = 2.5, alphaStallRad = 24.0.rad(), flatPlateCl = 1.0,
        cd0 = 0.0085, inducedK = 0.24, machCritical = 0.90, waveDragPeak = 0.0075,
        gearDragCd = 0.012, brakeDragCd = 0.0,
        // The canard's own flaps: they lift the nose, so the elevons can go down and lift too.
        flapCl = 0.10, flapCd = 0.008, flapCm = 0.0,
        cyBeta = -0.4, clBeta = -0.04, clP = -0.18, clR = 0.05, clDa = 0.04, clDr = 0.002,
        cm0 = 0.0, cmAlpha = -0.06, cmQ = -1.6, cmDe = -0.22,
        cnBeta = 0.08, cnR = -0.18, cnP = -0.01, cnDa = 0.0, cnDr = 0.05,
        elevatorMax = 25.0.rad(), aileronMax = 25.0.rad(), rudderMax = 12.0.rad(),
        engineCount = 6,
        thrustIdleN = 30000.0, thrustDryN = 530000.0, thrustWetN = 800000.0,
        ramCurve = doubleArrayOf(1.0, 1.05, 1.2, 1.6, 2.2, 3.0, 3.8, 2.6, 1.2),
        spoolSeconds = 3.5, tsfcDry = 2.2e-5, tsfcWet = 5.1e-5,
        maxPitchRate = 0.2, maxRollRate = 0.8, maxLoadFactor = 2.5, maxMach = 3.1, maxEquivalentKt = 560.0,
        sweep = SweepSpec(
            forwardDeg = 0.0, aftDeg = 65.0, travelS = 14.0,
            clAlpha = 2.3, alphaStallRad = 24.0.rad(), cd0 = 0.0085, inducedK = 0.24,
            machCritical = 0.90, waveDragPeak = 0.0075, spanM = 27.0, clP = -0.15, ixx = 2.1e6,
            foldingTips = true,
        ),
        gear = listOf(
            GearLeg(Vec3(1.9, 0.0, 4.80), 1.4e6, 2.0e5, 0.5, steerable = true),
            GearLeg(Vec3(-12.1, -3.53, 4.84), 3.9e6, 6.1e5, 0.55, steerable = false),
            GearLeg(Vec3(-12.1, 3.53, 4.84), 3.9e6, 6.1e5, 0.55, steerable = false),
        ),
        gearTravelS = 9.0,
        structurePoints = listOf(
            Vec3(29.1, 0.0, -0.34),   // nose boom
            Vec3(17.5, 0.0, -2.60), Vec3(7.5, 0.0, -2.57),   // cabin roof
            Vec3(15.5, -4.39, -1.85), Vec3(15.5, 4.39, -1.85),   // canard
            Vec3(-1.27, -0.33, 2.38), Vec3(-1.27, 0.33, 2.38),   // the fairing under the intakes
            Vec3(-18.0, -4.3, 1.93), Vec3(-18.0, 4.3, 1.93),   // engine box
            Vec3(-26.6, -3.63, 1.56), Vec3(-26.6, 3.63, 1.56),   // nozzles
            Vec3(-28.6, -4.39, -4.83), Vec3(-28.6, 4.39, -4.83),   // fins
            Vec3(-27.0, -16.0, 0.2), Vec3(-27.0, 16.0, 0.2), Vec3(-28.04, -16.0, 0.2), Vec3(-28.04, 16.0, 0.2),   // wingtips
        ),
        cockpit = Vec3(20.1, -0.5, -1.95),
        nozzles = listOf(
            Vec3(-26.6, -3.63, 1.0), Vec3(-26.6, 3.63, 1.0), Vec3(-26.6, -2.18, 1.0), Vec3(-26.6, 2.18, 1.0),
            Vec3(-26.6, -0.73, 1.0), Vec3(-26.6, 0.73, 1.0),
        ),
        wingtip = Vec3(-28.0, 16.0, 0.2),
        starts = JET_STARTS, cruiseAltM = 22250.0, cruiseMach = 3.0,
        rotateSpeedMs = 100.0, climbPitchDeg = 9.0, approachSpeedMs = 95.0, approachFuelFraction = 0.24,
        lengthM = 57.6,
    ).balancedAt(Vec3(-10.3, 0.0, 0.0))

    /**
     * An eight-engine subsonic heavy bomber in the B-52 class: 56.4 m span, 370 m^2, eight
     * 76 kN turbofans in four pods. Its wing is set at a high angle on the fuselage and its
     * main wheels are in tandem under the fuselage, so it can't rotate: it lifts off level.
     * Small wheels near the wingtips stop the wings touching on the ground.
     */
    val heavyBomber = AircraftSpec(
        id = "hb",
        name = "Heavy bomber",
        description = "Eight-engine subsonic bomber. Lifts off level on tandem wheels; slow to roll, steady as a rock.",
        wingAreaM2 = 371.6, spanM = 56.4, chordM = 7.3,
        emptyMassKg = 83000.0, fuelCapacityKg = 80000.0,
        ixx = 1.4e7, iyy = 1.9e7, izz = 3.2e7,
        cl0 = 0.45, clAlpha = 5.0, alphaStallRad = 14.0.rad(), flatPlateCl = 1.0,
        cd0 = 0.0135, inducedK = 0.042, machCritical = 0.74, waveDragPeak = 0.20,
        gearDragCd = 0.025, brakeDragCd = 0.04,
        flapCl = 0.8, flapCd = 0.08, flapCm = -0.03,
        cyBeta = -0.8, clBeta = -0.08, clP = -0.45, clR = 0.08, clDa = 0.05, clDr = 0.005,
        cm0 = 0.0, cmAlpha = -0.5, cmQ = -15.0, cmDe = -1.0,
        cnBeta = 0.11, cnR = -0.18, cnP = -0.03, cnDa = 0.0, cnDr = 0.06,
        elevatorMax = 20.0.rad(), aileronMax = 25.0.rad(), rudderMax = 20.0.rad(),
        engineCount = 8,
        thrustIdleN = 25000.0, thrustDryN = 608000.0, thrustWetN = 608000.0,
        ramA = 0.0, ramB = -0.3, spoolSeconds = 5.0, tsfcDry = 1.6e-5, tsfcWet = 1.6e-5,
        maxPitchRate = 0.15, maxRollRate = 0.45, maxLoadFactor = 2.0, maxMach = 0.9, maxEquivalentKt = 390.0,
        gear = listOf(
            GearLeg(Vec3(9.85, -1.26, 3.76), 1.7e6, 2.8e5, 0.55, steerable = true, braked = true),
            GearLeg(Vec3(9.85, 1.26, 3.76), 1.7e6, 2.8e5, 0.55, steerable = true, braked = true),
            GearLeg(Vec3(-4.95, -1.26, 3.76), 1.4e6, 2.2e5, 0.55, steerable = false),
            GearLeg(Vec3(-4.95, 1.26, 3.76), 1.4e6, 2.2e5, 0.55, steerable = false),
            GearLeg(Vec3(-4.9, -22.6, 3.32), 3.0e5, 6.0e4, 0.6, steerable = false),
            GearLeg(Vec3(-4.9, 22.6, 3.32), 3.0e5, 6.0e4, 0.6, steerable = false),
        ),
        gearTravelS = 10.0,
        structurePoints = listOf(
            Vec3(24.3, 0.0, 0.0),   // nose
            Vec3(22.6, -0.62, 1.44), Vec3(22.6, 0.62, 1.44),   // chin
            Vec3(20.02, 0.0, -2.21),   // cabin roof
            Vec3(8.0, 0.0, 1.93), Vec3(-6.05, 0.0, 1.93),   // belly
            Vec3(11.1, -11.05, 1.25), Vec3(11.1, 11.05, 1.25),   // inner engine pods
            Vec3(5.45, -19.34, 0.81), Vec3(5.45, 19.34, 0.81),   // outer engine pods
            Vec3(4.45, -18.84, 1.21), Vec3(4.45, 18.84, 1.21),
            Vec3(-24.22, 0.0, -0.16),   // tail
            Vec3(-20.65, 0.0, -8.65),   // fin
            Vec3(-10.25, -28.2, -0.47), Vec3(-10.25, 28.2, -0.47),   // wingtips
            Vec3(-7.1, -28.2, -0.47), Vec3(-7.1, 28.2, -0.47),
        ),
        cockpit = Vec3(20.6, -0.55, -1.62),
        nozzles = listOf(
            Vec3(0.75, -18.1, 0.45), Vec3(0.75, 18.1, 0.45), Vec3(6.6, -10.3, 0.35), Vec3(6.6, 10.3, 0.35),
        ),
        wingtip = Vec3(-10.2, 28.2, -0.47),
        starts = JET_STARTS + StartPoint.MATED, cruiseAltM = 10668.0, cruiseMach = 0.78,
        // "Rotating" only unloads the front wheels: the tandem gear can't tip the nose up much.
        rotateSpeedMs = 72.0, climbPitchDeg = 5.0, approachSpeedMs = 70.0,
        lengthM = 48.5,
    ).balancedAt(Vec3(3.3, 0.0, 0.0))

    /**
     * A rocket-powered research plane in the X-15 class, dropped from under a carrier's wing
     * at 45,000 ft: 15.5 m long, 6.8 m span, one rocket of 227 kN at sea level and 262 kN in
     * a vacuum, about 80 seconds of propellant. Mach 6, or the edge of space. Above the air,
     * small hydrogen-peroxide thrusters turn it. It lands gliding, on skids and a nose wheel.
     */
    val rocketPlane = AircraftSpec(
        id = "rp",
        name = "Rocket plane",
        description = "Air-launched rocket research plane. 85 s of thrust: Mach 6, or 300,000 ft. Lands as a glider.",
        wingAreaM2 = 18.6, spanM = 6.8, chordM = 2.9,
        emptyMassKg = 6800.0, fuelCapacityKg = 8200.0,
        ixx = 5000.0, iyy = 90000.0, izz = 92000.0,
        cl0 = 0.0, clAlpha = 3.5, alphaStallRad = 25.0.rad(), flatPlateCl = 1.0,
        cd0 = 0.040, inducedK = 0.34, machCritical = 0.85, waveDragPeak = 0.025,
        gearDragCd = 0.015, brakeDragCd = 0.08,
        flapCl = 0.3, flapCd = 0.02, flapCm = -0.02,
        cyBeta = -1.0, clBeta = -0.03, clP = -0.25, clR = 0.05, clDa = 0.06, clDr = 0.002,
        cm0 = 0.0, cmAlpha = -0.4, cmQ = -5.0, cmDe = -0.7,
        cnBeta = 0.15, cnR = -0.30, cnP = -0.01, cnDa = 0.0, cnDr = 0.07,
        elevatorMax = 25.0.rad(), aileronMax = 15.0.rad(), rudderMax = 20.0.rad(),
        engineKind = EngineKind.ROCKET, engineCount = 1,
        thrustIdleN = 0.0, thrustDryN = 227000.0, thrustWetN = 262000.0,
        spoolSeconds = 0.4, tsfcDry = 3.69e-4, tsfcWet = 3.69e-4,
        maxPitchRate = 0.5, maxRollRate = 2.0, maxLoadFactor = 7.3, maxMach = 7.0, maxEquivalentKt = 860.0,
        reactionControl = Vec3(4000.0, 12000.0, 12000.0),
        gear = listOf(
            GearLeg(Vec3(4.95, 0.0, 1.2), 3.4e5, 3.4e4, 0.4, steerable = true),
            GearLeg(Vec3(-6.0, -1.45, 1.73), 1.6e5, 2.2e4, 0.4, steerable = false, skid = true),
            GearLeg(Vec3(-6.0, 1.45, 1.73), 1.6e5, 2.2e4, 0.4, steerable = false, skid = true),
        ),
        gearTravelS = 1.5,
        structurePoints = listOf(
            Vec3(7.85, 0.0, -0.01),   // nose
            Vec3(0.5, 0.0, 0.7),   // belly
            Vec3(-7.03, 0.0, 1.12),   // lower fin
            Vec3(-7.05, 0.0, -1.92),   // upper fin
            Vec3(-2.43, -3.4, -0.03), Vec3(-2.43, 3.4, -0.03),   // wingtips
            Vec3(-6.94, -2.64, 0.5), Vec3(-6.94, 2.64, 0.5),   // tailplanes
        ),
        cockpit = Vec3(3.75, 0.0, -0.66),
        nozzles = listOf(Vec3(-7.8, 0.0, 0.0)),
        wingtip = Vec3(-3.3, 3.4, -0.04),
        starts = listOf(StartPoint.DROP, StartPoint.MATED, StartPoint.HIGH_FAST, StartPoint.APPROACH),
        cruiseAltM = 61000.0, cruiseMach = 5.0,
        rotateSpeedMs = 999.0, climbPitchDeg = 0.0, approachSpeedMs = 145.0,
        approachGlideDeg = 20.0, approachFuelFraction = 0.0,
        lengthM = 15.5,
    ).balancedAt(Vec3(-1.6, 0.0, 0.0))

    val all = listOf(stealthFighter, swingWingBomber, flyingWingBomber, mach3Recon, mach3Bomber, heavyBomber, rocketPlane)

    fun byId(id: String?): AircraftSpec = all.firstOrNull { it.id == id } ?: stealthFighter
}
