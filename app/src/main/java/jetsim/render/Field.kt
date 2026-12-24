package jetsim.render

import jetsim.physics.Airport
import jetsim.physics.Vec3

/** An aircraft standing on an apron: which, and where in the airport's own frame. It faces the runway. */
data class Stand(val id: String, val x: Double, val y: Double = 124.0)

/** A vehicle on the apron: a tanker, or a van. */
class Truck(val x: Double, val y: Double, val colour: FloatArray, val tanker: Boolean)

/**
 * What stands at each airport and where, in the airport's own frame ([Airport]): x along the runway from
 * its start, y to the right. [Meshes] and [NightLights] build it. The apron is right of the runway, from
 * y = 101 to 140, with everything else behind it.
 */
class Field private constructor(
    val airport: Airport,
    /** The apron, along x. */
    val apron: ClosedFloatingPointRange<Double>,
    /** Where taxiways join the runway. */
    val links: List<Double>,
    /** Whether a taxiway runs beside the runway; if not, the links lead straight to the apron. */
    val taxiway: Boolean,
    /** The apron's three floodlight masts; LAMPS_GLSL gets them as uMasts. */
    val masts: List<Double>,
    val parked: List<Stand>,
    val hangars: List<Double>,
    /** The control tower's foot, and how high its cab is. */
    val tower: Vec3,
    val towerM: Double,
    /** The terminal's middle and half its length; none if that is 0. */
    val terminal: Pair<Double, Double>,
    val tanks: Int,
    val trucks: List<Truck>,
    /** Bars of approach lights, 60 m apart. */
    val bars: Int,
) {
    /** How far in from each end the aiming points and the glide-slope lights are. */
    val aim = if (airport.lengthM < 2000) 250.0 else 400.0

    /** The middle of the apron, in the world. */
    val middle: Vec3 = airport.place(Vec3((apron.start + apron.endInclusive) / 2, 120.0, 0.0))
    /** Where the tower camera is, in the world: just over the cab. */
    val towerEye: Vec3 = airport.place(tower + Vec3(0.0, 0.0, -towerM - 8.0))
    /** The middle of its tanks, where the red lamp stands. */
    val tankLamp = Vec3(600.0 - 30.0 * (tanks / 2), 260.0, -11.0)

    companion object {
        private val YELLOW = floatArrayOf(0.82f, 0.62f, 0.10f, 0.2f)
        private val WHITE = floatArrayOf(0.84f, 0.84f, 0.82f, 0.2f)
        private val RED = floatArrayOf(0.62f, 0.10f, 0.08f, 0.3f)
        /** Where the windsock hangs on its pole, at every airport. */
        val SOCK_AT = Vec3(420.0, 62.0, -6.6)

        val HOME = Field(
            Airport.HOME, 650.0..1150.0, listOf(40.0, 1500.0, 2960.0), true, listOf(660.0, 880.0, 1140.0),
            listOf(Stand("asf", 760.0), Stand("asf", 786.0), Stand("asf", 812.0), Stand("m3r", 950.0, 124.5)),
            listOf(700.0, 820.0, 940.0, 1060.0), Vec3(1400.0, 130.0, 0.0), 28.0, 1250.0 to 80.0, 3,
            listOf(Truck(842.0, 126.0, YELLOW, true), Truck(900.0, 132.0, WHITE, true), Truck(1010.0, 118.0, YELLOW, false), Truck(1100.0, 130.0, RED, false)), 15,
        )
        val LAKE = Field(
            Airport.LAKE, 650.0..1150.0, listOf(40.0, 1200.0, 2360.0), true, listOf(660.0, 880.0, 1140.0),
            listOf(Stand("asf", 760.0), Stand("asf", 786.0)),
            listOf(700.0, 820.0), Vec3(1300.0, 130.0, 0.0), 20.0, 1040.0 to 40.0, 2,
            listOf(Truck(842.0, 126.0, YELLOW, true), Truck(1100.0, 130.0, RED, false)), 15,
        )
        /** Little more than a runway: one hangar, a hut with a lookout, and no taxiway. */
        val STRIP = Field(
            Airport.STRIP, 560.0..760.0, listOf(660.0), false, listOf(566.0, 640.0, 754.0),
            listOf(Stand("asf", 610.0)),
            listOf(700.0), Vec3(810.0, 130.0, 0.0), 8.0, 0.0 to 0.0, 1,
            listOf(Truck(736.0, 118.0, YELLOW, true)), 5,
        )
        val ALL = listOf(HOME, LAKE, STRIP)
        fun of(airport: Airport) = ALL.first { it.airport == airport }
    }
}
