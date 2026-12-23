package jetsim.render

import jetsim.physics.ChallengeKind
import jetsim.physics.ChallengeState
import jetsim.physics.MountainRun
import jetsim.physics.OtherAircraft
import jetsim.physics.Vec3
import kotlin.math.tan

/** A camera's picture of the world: where in it something shows. */
class Picture(private val eye: Vec3, forward: Vec3, up: Vec3, fovDeg: Double, private val aspect: Double) {
    private val f = forward.normalized()
    private val right = (f cross up).normalized()
    private val top = right cross f
    private val slope = tan(Math.toRadians(fovDeg / 2))

    /** How far in front of the camera [d] (from the eye) is, metres; negative behind it. */
    fun along(d: Vec3) = d dot f
    /** Where [d] shows: -1 to 1 from left to right, and from bottom to top. Only for what is in front. */
    fun x(d: Vec3) = ((d dot right) / (along(d) * slope * aspect)).toFloat()
    fun y(d: Vec3) = ((d dot top) / (along(d) * slope)).toFloat()

    fun mark(kind: Mark.Kind, at: Vec3, from: Vec3, radius: Double): Mark {
        val d = at - eye
        val a = along(d)
        val ahead = a > 1.0
        // Behind the camera there is no place in the picture, only a side to turn to.
        return Mark(kind, if (ahead) x(d) else (d dot right).toFloat(), if (ahead) y(d) else (d dot top).toFloat(), ahead,
            (at - from).length(), if (ahead) (radius / (a * slope)).toFloat() else 0f)
    }
}

/**
 * One thing the HUD marks. [x] and [y] are its place in the picture, -1..1 from left to right and
 * from bottom to top; when it isn't [ahead] of the camera they only say which way it is. [size]
 * is its radius as a share of half the picture's height.
 */
class Mark(val kind: Kind, val x: Float, val y: Float, val ahead: Boolean, val distanceM: Double, val size: Float) {
    enum class Kind { RING, OPPONENT, TRAFFIC }
}

/**
 * What the HUD marks in the sky: the next ring, the opponent, other traffic. Worked out from the
 * camera that drew the frame, like [AirportSight], so it is right in every view. Immutable.
 */
class SkySight(
    val marks: List<Mark>,
    /** In a dogfight, where the nose points, and where to point it to hit the opponent: x, y; null when there is nowhere. */
    val nose: FloatArray?,
    val lead: FloatArray?,
) {
    companion object {
        /** Traffic is marked this far off, metres. */
        private const val TRAFFIC_M = 9000.0

        fun from(aircraft: Vec3, nose: Vec3, others: List<OtherAircraft>, challenge: ChallengeState?, p: Picture): SkySight? {
            if (others.isEmpty() && challenge == null) return null
            val marks = ArrayList<Mark>()
            for ((i, o) in others.withIndex()) {
                val opponent = !o.traffic
                // A wingman comes straight after its leader, and one mark does for both.
                if (i > 0 && (o.position - others[i - 1].position).length() < 60.0) continue
                if (o.falling || (!opponent && (o.position - aircraft).length() > TRAFFIC_M)) continue
                marks += p.mark(if (opponent) Mark.Kind.OPPONENT else Mark.Kind.TRAFFIC, o.position, aircraft, o.spec.lengthM / 2)
            }
            challenge?.gates?.firstOrNull()?.let { marks += p.mark(Mark.Kind.RING, it.position, aircraft, MountainRun.RADIUS_M) }
            // Directions, not places: rounds go by where the nose points, wherever the camera is.
            fun way(v: Vec3) = if (p.along(v) < 0.2) null else floatArrayOf(p.x(v), p.y(v))
            return SkySight(marks, if (challenge?.kind == ChallengeKind.DOGFIGHT) way(nose) else null, challenge?.lead?.let { way(it) })
        }
    }
}
