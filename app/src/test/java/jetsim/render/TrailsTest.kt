package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.FlightSim
import jetsim.physics.StartPoint
import jetsim.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The contrails and wingtip vapour as the renderer gets them: 5 floats a vertex, opacity fourth. */
class TrailsTest {
    private val out = FloatArray(120000)

    /** The triangles built [late] seconds after the last point was dropped, from a jet at cruise. */
    private fun contrail(late: Double): List<FloatArray> {
        val sim = FlightSim(Aircraft.stealthFighter).also { it.reset(StartPoint.HIGH_FAST) }
        val trails = Trails()
        // Points are dropped every 50 ms, starting with the first update.
        repeat(20) { trails.update(sim.telemetry(), sim.spec); sim.advance(0.0501) }
        trails.update(sim.telemetry(), sim.spec)
        if (late > 0) { sim.advance(late); trails.update(sim.telemetry(), sim.spec) }
        val t = sim.telemetry()
        assertTrue("not at contrail height: ${t.altitudeFt} ft", t.altitudeFt * 0.3048 in 7500.0..16500.0)
        val n = trails.build(t.position, t.timeS, out)
        assertEquals("whole triangles", 0, n % 15)
        return (0 until n step 5).map { out.copyOfRange(it, it + 5) }
    }

    private fun distance(v: FloatArray) = Vec3(v[0].toDouble(), v[1].toDouble(), v[2].toDouble()).length()

    @Test
    fun aTrailStaysJoinedToTheAircraftBetweenPoints() {
        // 40 ms after a point the jet has moved about 18 m; the trail must have come with it.
        for (late in listOf(0.0, 0.04)) {
            val nearest = contrail(late).minOf(::distance)
            println("nearest trail vertex %.1f m from the aircraft, %.0f ms after a point".format(nearest, late * 1000))
            assertTrue("the trail starts $nearest m behind the aircraft", nearest < 15.0)
        }
    }

    @Test
    fun aTrailFadesInInsteadOfStartingWithAHardEdge() {
        val v = contrail(0.04)
        assertEquals("opacity where it leaves the engine", 0f, v.minBy(::distance)[3], 0.01f)
        assertTrue("the trail is never visible", v.maxOf { it[3] } > 0.4f)
        assertTrue("opacity out of range", v.all { it[3] in 0f..1f })
    }
}
