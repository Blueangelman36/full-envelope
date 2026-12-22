package jetsim.render

import jetsim.physics.FlightSim
import jetsim.physics.Vec3
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Where the airfield is, for the HUD's marker: how far off, which way, and where its runway
 * is in the picture. Worked out from the camera that drew the frame, so the marker sits on
 * the runway in every view. Immutable: the GL thread makes one a frame, the HUD reads it.
 */
class AirportSight(
    /** From the aircraft to the middle of the runway, over the ground. */
    val distanceM: Double,
    /** Which way it is from the aircraft, degrees from north, 0 to 360. */
    val bearingDeg: Double,
    /**
     * The runway's corners in the picture: x then y for each, -1..1 from left to right and
     * from bottom to top, in order round it. Null when any of it is behind the camera.
     */
    val corners: FloatArray?,
) {
    companion object {
        /** The middle of the runway. */
        val CENTRE = Vec3(FlightSim.RUNWAY_LENGTH_M / 2, 0.0, 0.0)
        private val CORNERS = listOf(0.0 to -1, FlightSim.RUNWAY_LENGTH_M to -1, FlightSim.RUNWAY_LENGTH_M to 1, 0.0 to 1)
            .map { (x, side) -> Vec3(x, side * FlightSim.RUNWAY_WIDTH_M / 2, 0.0) }
        /** Twice the Earth's radius: distant ground is drawn d^2 / this lower (Shaders.TERRAIN_VS). */
        private const val EARTH_DIAMETER = 12742000.0

        /** The airfield as an aircraft at [aircraft] has it, seen from [eye] along [forward]. */
        fun from(aircraft: Vec3, eye: Vec3, forward: Vec3, up: Vec3, fovDeg: Double, aspect: Double): AirportSight {
            val way = CENTRE - aircraft
            val f = forward.normalized()
            val right = (f cross up).normalized()
            val top = right cross f
            val slope = tan(Math.toRadians(fovDeg / 2))
            val out = FloatArray(8)
            var ahead = true
            for ((i, c) in CORNERS.withIndex()) {
                var d = c - eye
                d = Vec3(d.x, d.y, d.z + (d.x * d.x + d.y * d.y) / EARTH_DIAMETER)
                val along = d dot f
                if (along < 1.0) { ahead = false; break }
                out[2 * i] = ((d dot right) / (along * slope * aspect)).toFloat()
                out[2 * i + 1] = ((d dot top) / (along * slope)).toFloat()
            }
            return AirportSight(
                sqrt(way.x * way.x + way.y * way.y),
                (Math.toDegrees(atan2(way.y, way.x)) + 360.0) % 360.0,
                if (ahead) out else null,
            )
        }
    }
}
