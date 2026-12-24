package jetsim.physics

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The airports: where each runway starts (metres north and east of the home field's south end), which way
 * it runs, how high it is and how long. The names are saved in settings: never rename one.
 *
 * An airport's own frame, in which its buildings, markings and lamps are made, has x along the runway from its
 * start, y to the right and z down from its surface. The home field's own frame is the world's.
 *
 * The ground is level for [flatM] round a runway and the land's own shape from [blendM] on
 * ([Terrain.height], and TERRAIN_GLSL, which has these numbers too).
 */
enum class Airport(
    val label: String,
    /** For the cockpit's screens, whose lettering has no J. */
    val short: String,
    val north: Double,
    val east: Double,
    val headingDeg: Double,
    val elevationM: Double,
    val lengthM: Double,
    val flatM: Double,
    val blendM: Double,
) {
    HOME("Home field", "HOME", 0.0, 0.0, 0.0, 0.0, 3000.0, 5000.0, 14000.0),
    /** Farmland by a lake, 25 km south of the home field. */
    LAKE("Lakeside", "LAKE", -25208.0, 1818.0, 80.0, 44.0, 2400.0, 1300.0, 2300.0),
    /** High in a valley of the mountains to the north; clear of [MountainRun]'s rings. */
    STRIP("Mountain strip", "STRIP", 53239.0, 8370.0, 170.0, 1183.0, 1500.0, 500.0, 1600.0);

    private val c = cos(headingDeg.rad())
    private val s = sin(headingDeg.rad())

    /** The attitude of something standing level that points along the runway. */
    val attitude: Quat = Quat.fromEuler(0.0, 0.0, headingDeg.rad())

    /** A direction in the airport's own frame as one in the world. */
    fun turned(v: Vec3) = Vec3(c * v.x - s * v.y, s * v.x + c * v.y, v.z)

    /** A direction in the world as one in the airport's own frame. */
    fun own(v: Vec3) = Vec3(c * v.x + s * v.y, -s * v.x + c * v.y, v.z)

    /** A place in the airport's own frame as one in the world. */
    fun place(v: Vec3) = turned(v) + Vec3(north, east, -elevationM)

    /** A place in the world as one in the airport's own frame. */
    fun local(p: Vec3) = own(p - Vec3(north, east, -elevationM))

    val centre: Vec3 get() = place(Vec3(lengthM / 2, 0.0, 0.0))

    /** From the nearest point of the runway's middle line, over the ground. */
    fun distance(atEast: Double, atNorth: Double): Double {
        val n = atNorth - north
        val e = atEast - east
        val along = (c * n + s * e).coerceIn(0.0, lengthM)
        return hypot(n - c * along, e - s * along)
    }

    /** Whether [spec] with full tanks gets off the ground in this runway's length (`AirportFlightTest` measures it). */
    fun isLongEnoughFor(spec: AircraftSpec) = this != STRIP || spec.id == "asf"

    /** The numbers painted on the runway: at its start, then at its far end. */
    val numbers: Pair<Int, Int> get() {
        fun number(deg: Double) = ((deg / 10).roundToInt() + 35).mod(36) + 1
        return number(headingDeg) to number(headingDeg + 180)
    }

    companion object {
        fun nearest(p: Vec3): Airport = entries.minBy { it.distance(p.y, p.x) }
    }
}

/** Where a flight takes off, and the airport the marker and the cockpit's needles lead to. */
data class Route(val from: Airport = Airport.HOME, val to: Airport = Airport.HOME) {
    /** The airport a flight that begins at [start] begins from: the one it is about to land at, or the one it left. */
    fun at(start: StartPoint) = when (start) {
        StartPoint.RUNWAY, StartPoint.AIR_LOW, StartPoint.HIGH_FAST -> from
        StartPoint.APPROACH, StartPoint.DROP, StartPoint.MATED -> to
    }
}
