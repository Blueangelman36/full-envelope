package jetsim.render

import jetsim.physics.Airport
import jetsim.physics.FlightSim
import jetsim.physics.Vec3
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Where the airport to land at is, for the HUD's marker: how far off, which way, and where its runway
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
        private val CORNERS = Airport.entries.map { a -> listOf(0.0 to -1, a.lengthM to -1, a.lengthM to 1, 0.0 to 1)
            .map { (x, side) -> a.place(Vec3(x, side * FlightSim.RUNWAY_WIDTH_M / 2, 0.0)) } }
        /** Twice the Earth's radius: distant ground is drawn d^2 / this lower (Shaders.TERRAIN_VS). */
        private const val EARTH_DIAMETER = 12742000.0

        /** [airport] as an aircraft at [aircraft] has it, seen from [eye] along [forward]. */
        fun from(airport: Airport, aircraft: Vec3, eye: Vec3, forward: Vec3, up: Vec3, fovDeg: Double, aspect: Double): AirportSight {
            val way = airport.centre - aircraft
            val picture = Picture(eye, forward, up, fovDeg, aspect)
            val out = FloatArray(8)
            var ahead = true
            for ((i, c) in CORNERS[airport.ordinal].withIndex()) {
                var d = c - eye
                d = Vec3(d.x, d.y, d.z + (d.x * d.x + d.y * d.y) / EARTH_DIAMETER)
                if (picture.along(d) < 1.0) { ahead = false; break }
                out[2 * i] = picture.x(d)
                out[2 * i + 1] = picture.y(d)
            }
            return AirportSight(
                sqrt(way.x * way.x + way.y * way.y),
                (Math.toDegrees(atan2(way.y, way.x)) + 360.0) % 360.0,
                if (ahead) out else null,
            )
        }
    }
}
