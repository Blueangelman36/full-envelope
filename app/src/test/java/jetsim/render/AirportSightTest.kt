package jetsim.render

import jetsim.physics.Airport
import jetsim.physics.Quat
import jetsim.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The HUD's airport marker must sit on the runway, and point the way to it. */
class AirportSightTest {
    private val up = Vec3(0.0, 0.0, -1.0)

    private fun look(from: Vec3, headingDeg: Double, pitchDeg: Double = 0.0, at: Airport = Airport.HOME): AirportSight {
        val q = Quat.fromEuler(0.0, Math.toRadians(pitchDeg), Math.toRadians(headingDeg))
        return AirportSight.from(at, from, from, q.rotate(Vec3.X), q.rotate(up), 50.0, 2.0)
    }

    @Test
    fun onFinalTheRunwayIsAheadAndBelow() {
        val s = look(Vec3(-9000.0, 0.0, -470.0), 0.0)
        assertEquals(10500.0, s.distanceM, 1.0)
        assertEquals(0.0, s.bearingDeg, 0.01)
        val c = s.corners!!
        // Near end 3 degrees down: 3 of the 25 degrees from the middle to the bottom edge.
        assertEquals(-Math.tan(Math.toRadians(2.99)) / Math.tan(Math.toRadians(25.0)), c[1].toDouble(), 0.002)
        assertTrue("the far end is higher in the picture", c[3] > c[1])
        assertTrue("left edge left, right edge right", c[0] < 0 && c[6] > 0)
        assertEquals("evenly about the middle", -c[0], c[6], 1e-4f)
    }

    /** On final at every airport the picture of the runway is the same, but for its length. */
    @Test
    fun itWorksAtEveryAirport() {
        val home = look(Vec3(-9000.0, 0.0, -470.0), 0.0).corners!!
        for (a in Airport.entries) {
            val s = look(a.place(Vec3(-9000.0, 0.0, -470.0)), a.headingDeg, at = a)
            assertEquals(a.label, 9000.0 + a.lengthM / 2, s.distanceM, 1.0)
            for (i in listOf(0, 1, 6, 7)) assertEquals("${a.label}: corner $i", home[i], s.corners!![i], 1e-4f)
        }
    }

    @Test
    fun itGivesTheBearingAllRoundTheCompass() {
        assertEquals(180.0, look(Vec3(20000.0, 0.0, -3000.0), 0.0).bearingDeg, 0.01)
        assertEquals(270.0, look(Vec3(1500.0, 8000.0, -3000.0), 0.0).bearingDeg, 0.01)
        assertEquals(90.0, look(Vec3(1500.0, -8000.0, -3000.0), 0.0).bearingDeg, 0.01)
    }

    @Test
    fun behindTheCameraItIsNotInThePicture() {
        assertNull(look(Vec3(20000.0, 0.0, -3000.0), 0.0).corners)
        assertNotNull(look(Vec3(20000.0, 0.0, -3000.0), 180.0).corners)
        assertNull("over the runway, with one end behind", look(Vec3(1500.0, 0.0, -100.0), 0.0).corners)
    }

    /** 200 km off the ground has curved 3.1 km down: the marker goes with it, as the drawn ground does. */
    @Test
    fun farOffItFollowsTheCurveOfTheEarth() {
        val s = look(Vec3(-200000.0, 0.0, -30000.0), 0.0)
        val down = Math.toDegrees(Math.atan(-s.corners!![1] * Math.tan(Math.toRadians(25.0))))
        assertEquals(Math.toDegrees(Math.atan2(30000.0 + 3139.0, 200000.0)), down, 0.01)
    }
}
