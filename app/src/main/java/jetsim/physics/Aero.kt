package jetsim.physics

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Control surface deflections in radians. Positive: elevator trailing edge down (nose down), aileron roll right, rudder yaw right. */
data class Surfaces(val elevator: Double, val aileron: Double, val rudder: Double)

class AeroResult(
    val forceBody: Vec3,
    val momentBody: Vec3,
    val alpha: Double,
    val beta: Double,
    val mach: Double,
    val qbar: Double,
    val cl: Double,
    val cd: Double,
    /** 0 in attached flow, 1 fully stalled. */
    val stall: Double,
)

/**
 * Coefficient-build-up aerodynamics with compressibility. Lift slope rises a little
 * towards Mach 1 and falls beyond it, so the same stick input does far less at
 * Mach 2.5 than at Mach 0.8. Wave drag rises from the critical Mach number to a
 * peak just past Mach 1 and then falls away slowly. Past the stall
 * angle, lift and drag blend into flat-plate values, which keeps the numbers
 * finite in a spin or a tail slide.
 */
object Aero {
    /**
     * Lift-slope multiplier for compressibility; 1 at low speed. Below Mach 0.9 it is the
     * rise for a wing of this aspect ratio (Helmbold's formula), which is much less for a
     * stubby wing than the Prandtl-Glauert rise of an endless one. Above Mach 1 the slope is
     * 4 / sqrt(M^2 - 1) less what the tips lose, however good the wing was at low speed.
     */
    fun liftSlopeFactor(spec: AircraftSpec, mach: Double): Double {
        val ar = spec.spanM * spec.spanM / spec.wingAreaM2
        val m = abs(mach)
        val sub = min(m, 0.9)
        val rise = (2 + sqrt(4 + ar * ar)) / (2 + sqrt(4 + ar * ar * (1 - sub * sub)))
        if (m <= 1.0) return rise
        val beta = max(sqrt(m * m - 1), 1 / ar)
        return min(rise, 4 / beta * (1 - 1 / (2 * ar * beta)) / spec.clAlpha)
    }

    /** How well the control surfaces work: they lose authority supersonic, like the lift slope. */
    fun controlEffectiveness(spec: AircraftSpec, mach: Double): Double = min(1.0, liftSlopeFactor(spec, mach))

    /** Pitch stability: the aerodynamic centre moves aft supersonic, so more nose-down for the same alpha. */
    fun cmAlpha(spec: AircraftSpec, mach: Double): Double =
        spec.cmAlpha * (1 + 1.0 * ((mach - 0.9) / 0.5).coerceIn(0.0, 1.0))

    /**
     * Extra drag coefficient from shock waves. Past its peak it falls slowly: a real fighter
     * still has about three quarters of its Mach 1.2 wave drag at Mach 2.
     */
    fun waveDrag(spec: AircraftSpec, mach: Double): Double {
        val m = abs(mach)
        val peakAt = 1.05
        return when {
            m <= spec.machCritical -> 0.0
            m < peakAt -> {
                val t = (m - spec.machCritical) / (peakAt - spec.machCritical)
                spec.waveDragPeak * t * t
            }
            else -> spec.waveDragPeak * (peakAt / m).pow(0.6)
        }
    }

    /** The angle of attack where the wing stalls; it comes down as Mach rises. */
    fun stallAngle(spec: AircraftSpec, mach: Double): Double =
        spec.alphaStallRad * (1 - 0.3 * ((mach - 0.3) / 0.6).coerceIn(0.0, 1.0))

    /** Lift coefficient and how stalled the wing is (0..1). Flaps add lift but stall a little earlier. */
    fun liftCoefficient(spec: AircraftSpec, alpha: Double, mach: Double, flaps: Double = 0.0): Pair<Double, Double> {
        val stallAlpha = stallAngle(spec, mach) - 2.0.rad() * flaps
        val s = smoothstep(stallAlpha, stallAlpha + 0.15, abs(alpha))
        val linear = spec.cl0 + spec.flapCl * flaps + spec.clAlpha * liftSlopeFactor(spec, mach) * alpha
        val flatPlate = spec.flatPlateCl * sin(2 * alpha)
        return Pair((1 - s) * linear + s * flatPlate, s)
    }

    /**
     * How much of the induced drag is left with the wing [heightM] above the ground
     * (McCormick's formula): under half at a big wing's touchdown height, all of it from
     * about a span up. It is why aircraft float in the flare.
     */
    fun groundEffect(spec: AircraftSpec, heightM: Double): Double {
        val r = 16 * max(heightM, 0.0) / spec.spanM
        return r * r / (1 + r * r)
    }

    fun compute(
        spec: AircraftSpec,
        airVelocityBody: Vec3,
        omegaBody: Vec3,
        atmosphere: Atmosphere.State,
        surfaces: Surfaces,
        /** Landing gear, 0 up .. 1 down; speed brake and flaps, 0 in .. 1 fully out. */
        gear: Double,
        speedBrake: Double,
        flaps: Double = 0.0,
        /** From [groundEffect]; 1 away from the ground. */
        groundEffect: Double = 1.0,
    ): AeroResult {
        val v = airVelocityBody.length()
        if (v < 0.5) {
            return AeroResult(Vec3.ZERO, Vec3.ZERO, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        }
        val u = airVelocityBody.x
        val w = airVelocityBody.z
        val alpha = atan2(w, u)
        val beta = asin((airVelocityBody.y / v).coerceIn(-1.0, 1.0))
        val mach = v / atmosphere.speedOfSound
        val qbar = 0.5 * atmosphere.density * v * v

        val (cl, stall) = liftCoefficient(spec, alpha, mach, flaps)

        val inducedK = spec.inducedK * (1 + 0.5 * max(0.0, mach - 0.9))
        val cd = spec.cd0 +
            waveDrag(spec, mach) +
            (1 - stall) * inducedK * groundEffect * cl * cl +
            stall * 1.8 * sin(alpha) * sin(alpha) +
            0.5 * sin(beta) * sin(beta) +
            spec.gearDragCd * gear +
            spec.brakeDragCd * speedBrake +
            spec.flapCd * flaps

        // Controls lose authority supersonic (same factor as lift slope, capped
        // at its low-speed value) and in a stall.
        val effectiveness = controlEffectiveness(spec, mach) * (1 - 0.5 * stall)
        val de = surfaces.elevator * effectiveness
        val da = surfaces.aileron * effectiveness
        val dr = surfaces.rudder * effectiveness

        // Rate terms are normalised by speed; below 10 m/s the dynamic pressure is
        // negligible anyway, and the floor keeps the ratios finite.
        val vRate = max(v, 10.0)
        val pHat = omegaBody.x * spec.spanM / (2 * vRate)
        val qHat = omegaBody.y * spec.chordM / (2 * vRate)
        val rHat = omegaBody.z * spec.spanM / (2 * vRate)

        val cmAlpha = cmAlpha(spec, mach)

        val cy = spec.cyBeta * beta + -0.15 * dr
        val cRoll = spec.clBeta * beta + spec.clP * pHat + spec.clR * rHat + spec.clDa * da + spec.clDr * dr
        val cPitch = spec.cm0 + spec.flapCm * flaps + cmAlpha * sin(alpha) + spec.cmQ * qHat + spec.cmDe * de
        val cYaw = spec.cnBeta * sin(beta) + spec.cnR * rHat + spec.cnP * pHat + spec.cnDa * da + spec.cnDr * dr

        val qs = qbar * spec.wingAreaM2
        val velocityDir = airVelocityBody / v
        val liftDir = Vec3(sin(alpha), 0.0, -cos(alpha))
        val force = (velocityDir * (-cd) + liftDir * cl + Vec3.Y * cy) * qs
        val moment = Vec3(
            qs * spec.spanM * cRoll,
            qs * spec.chordM * cPitch,
            qs * spec.spanM * cYaw,
        )
        return AeroResult(force, moment, alpha, beta, mach, qbar, cl, cd, stall)
    }
}
