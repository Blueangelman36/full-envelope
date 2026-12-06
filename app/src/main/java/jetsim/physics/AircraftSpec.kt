package jetsim.physics

/** A wheel: where it touches (body frame, metres, with the leg extended) and its strut. */
data class GearLeg(
    val position: Vec3,
    val springNPerM: Double,
    val damperNsPerM: Double,
    val strokeM: Double,
    val steerable: Boolean,
)

/**
 * Everything that makes one aircraft fly the way it does. Figures are public,
 * approximate values for the class of aircraft (dimensions, weights, thrust),
 * and textbook-range stability derivatives tuned so the handling tests pass.
 * They are not manufacturer data.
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
    val brakeDragCd: Double,        // speed brake, fully open
    // Flaps, fully down: extra lift, drag and (nose-down) pitching moment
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
    val thrustIdleN: Double,
    val thrustDryN: Double,
    val thrustWetN: Double,         // with afterburner; equal to dry if none
    val ramA: Double,               // thrust x (1 + ramA M + ramB M^2): intake ram effect
    val ramB: Double,
    val spoolSeconds: Double,
    val tsfcDry: Double,            // kg of fuel per N of thrust per second
    val tsfcWet: Double,

    // Fly-by-wire limits
    val maxPitchRate: Double,       // rad/s
    val maxRollRate: Double,        // rad/s
    val maxLoadFactor: Double,      // g

    // Ground
    val gear: List<GearLeg>,
    /** Points on the airframe that must not touch the ground (nose, tail, wingtips, fins). */
    val structurePoints: List<Vec3>,
    /** Pilot's eye, body frame. */
    val cockpit: Vec3,
    /** Exhaust nozzles, body frame, for the afterburner flame. */
    val nozzles: List<Vec3>,
    val rotateSpeedMs: Double,
)

object Aircraft {
    /**
     * A twin-engine stealth air-superiority fighter: the first of the six aircraft
     * classes the app will have. Sized like the F-22 class (13.6 m span, 78 m^2 wing,
     * about 29 t at take-off, two 116 kN afterburning engines), so it can cruise
     * supersonic without afterburner and reach about Mach 2 with it.
     */
    val stealthFighter = AircraftSpec(
        id = "asf",
        name = "ASF stealth fighter",
        description = "Twin-engine air-superiority fighter. Supercruise, Mach 2 with afterburner, 9 g.",
        wingAreaM2 = 78.0,
        spanM = 13.6,
        chordM = 5.75,
        emptyMassKg = 19700.0,
        fuelCapacityKg = 8200.0,
        ixx = 60000.0,
        iyy = 300000.0,
        izz = 340000.0,
        cl0 = 0.08,
        clAlpha = 3.8,
        alphaStallRad = 28.0.rad(),
        flatPlateCl = 1.1,
        cd0 = 0.018,
        inducedK = 0.18,
        machCritical = 0.85,
        waveDragPeak = 0.03,
        gearDragCd = 0.02,
        brakeDragCd = 0.05,
        cyBeta = -0.9,
        clBeta = -0.08,
        clP = -0.30,
        clR = 0.06,
        clDa = 0.08,
        clDr = -0.005,
        cm0 = 0.0,
        cmAlpha = -0.35,
        cmQ = -6.0,
        cmDe = -0.6,
        cnBeta = 0.12,
        cnR = -0.25,
        cnP = -0.02,
        cnDa = 0.0,
        cnDr = 0.08,
        elevatorMax = 25.0.rad(),
        aileronMax = 25.0.rad(),
        rudderMax = 30.0.rad(),
        thrustIdleN = 8000.0,
        thrustDryN = 140000.0,
        thrustWetN = 232000.0,
        ramA = 0.6,
        ramB = -0.25,
        spoolSeconds = 1.5,
        tsfcDry = 2.3e-5,
        tsfcWet = 5.7e-5,
        maxPitchRate = 0.6,
        maxRollRate = 3.5,
        maxLoadFactor = 9.0,
        gear = listOf(
            GearLeg(Vec3(5.5, 0.0, 2.3), 4.0e5, 4.6e4, 0.40, steerable = true),
            GearLeg(Vec3(-1.2, -1.6, 2.3), 1.0e6, 1.1e5, 0.45, steerable = false),
            GearLeg(Vec3(-1.2, 1.6, 2.3), 1.0e6, 1.1e5, 0.45, steerable = false),
        ),
        structurePoints = listOf(
            Vec3(9.8, 0.0, 0.2),     // nose tip
            Vec3(-9.6, -1.2, 0.5),   // tail, bottom
            Vec3(-9.6, 1.2, 0.5),
            Vec3(-5.0, -6.8, 0.2),   // wingtips
            Vec3(-5.0, 6.8, 0.2),
            Vec3(-9.0, -3.0, -3.2),  // fin tips
            Vec3(-9.0, 3.0, -3.2),
            Vec3(3.0, 0.0, -1.2),    // canopy
            Vec3(0.0, 0.0, 0.8),     // belly
        ),
        cockpit = Vec3(4.6, 0.0, -1.1),
        nozzles = listOf(Vec3(-9.7, -0.7, 0.0), Vec3(-9.7, 0.7, 0.0)),
        rotateSpeedMs = 80.0,
    )

    val all = listOf(stealthFighter)
}
