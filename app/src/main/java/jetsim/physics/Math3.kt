package jetsim.physics

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Double-precision vector. The simulation runs in a flat-earth NED frame
 * (x north, y east, z down, metres) and a body frame (x forward, y right wing,
 * z down). Double, not Float: positions reach hundreds of kilometres, where a
 * Float's step is centimetres and the aircraft would visibly jitter.
 */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    operator fun div(s: Double) = Vec3(x / s, y / s, z / s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val l = length()
        return if (l > 1e-12) this / l else ZERO
    }
    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
        val X = Vec3(1.0, 0.0, 0.0)
        val Y = Vec3(0.0, 1.0, 0.0)
        val Z = Vec3(0.0, 0.0, 1.0)
    }
}

/** Unit quaternion rotating body-frame vectors into the NED world frame. */
data class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {
    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )

    fun conj() = Quat(w, -x, -y, -z)

    /** Body to world. */
    fun rotate(v: Vec3): Vec3 {
        val u = Vec3(x, y, z)
        return u * (2.0 * (u dot v)) + v * (w * w - (u dot u)) + (u cross v) * (2.0 * w)
    }

    /** World to body. */
    fun inverseRotate(v: Vec3): Vec3 = conj().rotate(v)

    fun normalized(): Quat {
        val n = sqrt(w * w + x * x + y * y + z * z)
        return if (n > 1e-12) Quat(w / n, x / n, y / n, z / n) else IDENTITY
    }

    /** Integrates a body-frame angular rate (rad/s) over dt. */
    fun integrate(omegaBody: Vec3, dt: Double): Quat {
        val dq = this * Quat(0.0, omegaBody.x, omegaBody.y, omegaBody.z)
        return Quat(
            w + 0.5 * dq.w * dt,
            x + 0.5 * dq.x * dt,
            y + 0.5 * dq.y * dt,
            z + 0.5 * dq.z * dt,
        ).normalized()
    }

    /** Aerospace Euler angles in radians: roll (bank), pitch, yaw (heading). */
    fun roll() = atan2(2.0 * (w * x + y * z), 1.0 - 2.0 * (x * x + y * y))
    fun pitch() = asin((2.0 * (w * y - z * x)).coerceIn(-1.0, 1.0))
    fun yaw() = atan2(2.0 * (w * z + x * y), 1.0 - 2.0 * (y * y + z * z))

    /** Normalised linear interpolation; enough for camera smoothing. */
    fun nlerp(o: Quat, t: Double): Quat {
        val s = if (w * o.w + x * o.x + y * o.y + z * o.z < 0) -1.0 else 1.0
        return Quat(
            w + (s * o.w - w) * t,
            x + (s * o.x - x) * t,
            y + (s * o.y - y) * t,
            z + (s * o.z - z) * t,
        ).normalized()
    }

    companion object {
        val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)

        /** The attitude whose body axes point along [x], [y] and [z] (unit vectors, square to each other). */
        fun fromAxes(x: Vec3, y: Vec3, z: Vec3): Quat {
            // Whichever part is largest is found first, so that nothing is divided by a small number.
            val w4 = 1 + x.x + y.y + z.z
            val x4 = 1 + x.x - y.y - z.z
            val y4 = 1 - x.x + y.y - z.z
            val z4 = 1 - x.x - y.y + z.z
            return when (maxOf(w4, x4, y4, z4)) {
                w4 -> Quat(w4, y.z - z.y, z.x - x.z, x.y - y.x)
                x4 -> Quat(y.z - z.y, x4, x.y + y.x, z.x + x.z)
                y4 -> Quat(z.x - x.z, x.y + y.x, y4, y.z + z.y)
                else -> Quat(x.y - y.x, z.x + x.z, y.z + z.y, z4)
            }.normalized()
        }

        fun fromEuler(roll: Double, pitch: Double, yaw: Double): Quat {
            val cr = cos(roll / 2); val sr = sin(roll / 2)
            val cp = cos(pitch / 2); val sp = sin(pitch / 2)
            val cy = cos(yaw / 2); val sy = sin(yaw / 2)
            return Quat(
                cr * cp * cy + sr * sp * sy,
                sr * cp * cy - cr * sp * sy,
                cr * sp * cy + sr * cp * sy,
                cr * cp * sy - sr * sp * cy,
            )
        }
    }
}

fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
    return t * t * (3 - 2 * t)
}

fun Double.deg() = Math.toDegrees(this)
fun Double.rad() = Math.toRadians(this)
fun approxZero(v: Double, eps: Double = 1e-9) = abs(v) < eps
