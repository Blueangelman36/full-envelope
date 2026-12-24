package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Telemetry
import jetsim.physics.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * What the flight symbols (pitch ladder, horizon, flight path) are drawn from: the camera that
 * drew the frame and the flight as it was then, so that they lie on the world whichever way the
 * camera looks. Immutable: the GL thread makes one a frame, the HUD reads it.
 */
class GlassSight(
    private val picture: Picture,
    val t: Telemetry,
    /** Degrees from the top of the picture to the bottom. */
    val fovDeg: Double,
    /** Seen from the pilot's seat, not from outside. */
    val inside: Boolean,
    /**
     * The corners of the head-up display's glass in the picture, x and y from -1 to 1: the symbols
     * show only in there. Null from outside, and in an aircraft without one or when it is behind.
     */
    val glass: FloatArray?,
) {
    private val heading = t.attitude.yaw()

    /** Where a direction shows, x and y from -1 to 1; null when it is behind the camera or nearly. */
    fun way(d: Vec3): FloatArray? = if (picture.along(d) < 0.15) null else floatArrayOf(picture.x(d), picture.y(d))

    /** The direction [upDeg] above the horizon and [asideDeg] right of where the nose heads. */
    fun level(upDeg: Double, asideDeg: Double): Vec3 {
        val p = upDeg * PI / 180
        val s = tan(asideDeg * PI / 180)
        return Vec3(cos(p) * cos(heading) - sin(heading) * s, cos(p) * sin(heading) + cos(heading) * s, -sin(p))
    }

    /** The direction [upDeg] above and [asideDeg] right of the nose, turning with the aircraft. */
    fun offNose(upDeg: Double, asideDeg: Double): Vec3 = t.attitude.rotate(Vec3(1.0, tan(asideDeg * PI / 180), -tan(upDeg * PI / 180)))

    /** Whether the glass is in the picture far enough to be read. */
    val readable = glass != null && (glass.indices step 2).count { abs(glass[it]) < 1.05f && abs(glass[it + 1]) < 1.05f } >= 3

    companion object {
        fun hasGlass(spec: AircraftSpec) = Cockpits.of(spec).hud

        /** [shift]: how far the pilot's head has moved, in the aircraft's own axes. */
        fun from(picture: Picture, t: Telemetry, spec: AircraftSpec, fovDeg: Double, inside: Boolean, shift: Vec3): GlassSight {
            val out = if (inside && hasGlass(spec)) FloatArray(8) else null
            val c = Cockpits
            val corners = listOf(-c.GLASS_HALF to c.GLASS_TOP, c.GLASS_HALF to c.GLASS_TOP, c.GLASS_HALF to c.GLASS_BOTTOM, -c.GLASS_HALF to c.GLASS_BOTTOM)
            var ahead = out != null
            if (out != null) for ((i, y) in corners.withIndex()) {
                val d = t.attitude.rotate(Vec3(c.GLASS_X, y.first, y.second) - shift)
                if (picture.along(d) < 0.1) { ahead = false; break }
                out[2 * i] = picture.x(d); out[2 * i + 1] = picture.y(d)
            }
            return GlassSight(picture, t, fovDeg, inside, if (ahead) out else null)
        }
    }
}
