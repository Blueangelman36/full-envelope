package jetsim.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AtmosphereAndMathTest {
    @Test
    fun gravityEasesWithHeightAndSpeed() {
        assertEquals(Atmosphere.G0, Atmosphere.gravity(0.0, 0.0), 1e-9)
        assertEquals("a satellite falls round the Earth", 0.0, Atmosphere.gravity(0.0, 7905.0), 0.03)
        println("gravity: %.2f at Mach 3 and 75,000 ft, %.2f at Mach 6 and 100,000 ft, %.2f at 100 km".format(
            Atmosphere.gravity(22860.0, 890.0), Atmosphere.gravity(30480.0, 1810.0), Atmosphere.gravity(100000.0, 0.0)))
        assertTrue(Atmosphere.gravity(30480.0, 1810.0) in 9.1..9.3)
    }

    private fun close(expected: Double, actual: Double, fraction: Double, what: String) {
        assertTrue("$what: expected $expected, got $actual", abs(actual - expected) <= abs(expected) * fraction)
    }

    // Reference values: U.S. Standard Atmosphere 1976 tables, geometric altitude.
    @Test
    fun seaLevel() {
        val s = Atmosphere.at(0.0)
        close(288.15, s.temperature, 1e-4, "T")
        close(101325.0, s.pressure, 1e-4, "p")
        close(1.2250, s.density, 1e-3, "rho")
        close(340.29, s.speedOfSound, 1e-3, "a")
    }

    @Test
    fun standardTableAltitudes() {
        val table = listOf(
            // metres, K, Pa, kg/m^3
            doubleArrayOf(10000.0, 223.252, 26499.9, 0.41351),
            doubleArrayOf(20000.0, 216.650, 5529.3, 0.088910),
            doubleArrayOf(30000.0, 226.509, 1197.0, 0.018410),
        )
        for (row in table) {
            val s = Atmosphere.at(row[0])
            close(row[1], s.temperature, 0.002, "T at ${row[0]} m")
            close(row[2], s.pressure, 0.005, "p at ${row[0]} m")
            close(row[3], s.density, 0.005, "rho at ${row[0]} m")
        }
    }

    @Test
    fun densityFallsAllTheWayUp() {
        var last = Double.MAX_VALUE
        var alt = 0.0
        while (alt <= 35000.0) {
            val rho = Atmosphere.at(alt).density
            assertTrue("density rose at $alt m", rho < last)
            last = rho
            alt += 250.0
        }
    }

    @Test
    fun calibratedAirspeedMatchesTrueAtSeaLevel() {
        val a = Atmosphere.at(0.0)
        val tas = 150.0
        close(tas, Atmosphere.calibratedAirspeed(tas / a.speedOfSound, a.pressure), 0.002, "CAS")
        // Above Mach 1 the formula changes; it must not jump.
        val p = Atmosphere.at(11000.0).pressure
        val below = Atmosphere.calibratedAirspeed(0.9999, p)
        val above = Atmosphere.calibratedAirspeed(1.0001, p)
        close(below, above, 0.002, "CAS across Mach 1")
    }

    @Test
    fun quaternionEulerRoundTrip() {
        val q = Quat.fromEuler(0.3, -0.2, 1.1)
        assertEquals(0.3, q.roll(), 1e-9)
        assertEquals(-0.2, q.pitch(), 1e-9)
        assertEquals(1.1, q.yaw(), 1e-9)
    }

    @Test
    fun headingEastPointsNoseEast() {
        val q = Quat.fromEuler(0.0, 0.0, 90.0.rad())
        val nose = q.rotate(Vec3.X)
        assertEquals(0.0, nose.x, 1e-9)
        assertEquals(1.0, nose.y, 1e-9)
        assertEquals(0.0, nose.z, 1e-9)
    }

    @Test
    fun pitchUpPointsNoseUp() {
        val nose = Quat.fromEuler(0.0, 30.0.rad(), 0.0).rotate(Vec3.X)
        assertTrue("nose should point up (negative z in NED), got $nose", nose.z < -0.49)
    }

    @Test
    fun rotateThenInverseIsIdentity() {
        val q = Quat.fromEuler(0.7, 0.4, -2.0)
        val v = Vec3(1.0, -2.0, 3.0)
        val back = q.inverseRotate(q.rotate(v))
        assertEquals(v.x, back.x, 1e-9)
        assertEquals(v.y, back.y, 1e-9)
        assertEquals(v.z, back.z, 1e-9)
    }
}
