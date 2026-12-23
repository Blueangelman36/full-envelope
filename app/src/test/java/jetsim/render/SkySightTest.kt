package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.ChallengeKind
import jetsim.physics.ChallengeState
import jetsim.physics.Gate
import jetsim.physics.MountainRun
import jetsim.physics.OtherAircraft
import jetsim.physics.Quat
import jetsim.physics.Tracer
import jetsim.physics.Traffic
import jetsim.physics.TrafficMode
import jetsim.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.tan

/** What the HUD marks in the sky, and the shapes drawn for the challenges and the traffic. */
class SkySightTest {
    private val here = Vec3(1000.0, 2000.0, -3000.0)
    /** Level, looking north. */
    private val north = Picture(here, Vec3.X, Vec3(0.0, 0.0, -1.0), 50.0, 2.0)
    private val edge = tan(Math.toRadians(25.0))

    private fun other(at: Vec3, traffic: Boolean = true, falling: Boolean = false) =
        OtherAircraft(Aircraft.stealthFighter, here + at, Quat.IDENTITY, Vec3(200.0, 0.0, 0.0), falling = falling, traffic = traffic)

    private fun see(vararg o: OtherAircraft, c: ChallengeState? = null) = SkySight.from(here, Vec3.X, o.toList(), c, north)

    @Test
    fun somethingAheadIsMarkedWhereItIs() {
        val m = see(other(Vec3(2000.0, 400.0, -300.0)))!!.marks.single()
        assertTrue(m.ahead)
        assertEquals("right of the middle", 0.2 / edge / 2, m.x.toDouble(), 1e-4)
        assertEquals("above it", 0.15 / edge, m.y.toDouble(), 1e-4)
        assertEquals(Vec3(2000.0, 400.0, -300.0).length(), m.distanceM, 0.01)
    }

    @Test
    fun somethingBehindOnlyHasASide() {
        val m = see(other(Vec3(-2000.0, -400.0, 300.0), traffic = false))!!.marks.single()
        assertFalse(m.ahead)
        assertTrue("left and below", m.x < 0 && m.y < 0)
    }

    @Test
    fun aPairGetsOneMarkAndTheFarOrFallingGetNone() {
        val lead = Vec3(2000.0, 0.0, 0.0)
        assertEquals(1, see(other(lead), other(lead + Vec3(-20.0, 20.0, 0.0)))!!.marks.size)
        assertEquals(0, see(other(Vec3(9500.0, 0.0, 0.0)), other(Vec3(900.0, 0.0, 0.0), traffic = false, falling = true))!!.marks.size)
        assertNull("nothing to mark", see())
    }

    @Test
    fun theGunSightShowsOnlyInADogfight() {
        val run = see(c = ChallengeState(ChallengeKind.MOUNTAIN_RUN, 0.0, false, "", true, gates = listOf(Gate(here + Vec3(1500.0, 0.0, 0.0), Vec3.X))))!!
        assertNull(run.nose)
        assertEquals(Mark.Kind.RING, run.marks.single().kind)
        assertEquals("its size in the picture", MountainRun.RADIUS_M / 1500 / edge, run.marks.single().size.toDouble(), 1e-4)
        val fight = see(c = ChallengeState(ChallengeKind.DOGFIGHT, 0.0, false, "", true, lead = Vec3(1.0, 0.1, 0.0).normalized()))!!
        assertEquals(0f, fight.nose!![0], 1e-6f)
        assertEquals(0.1 / edge / 2, fight.lead!![0].toDouble(), 1e-4)
        assertNull("behind you", see(c = ChallengeState(ChallengeKind.DOGFIGHT, 0.0, false, "", true, lead = Vec3(-1.0, 0.0, 0.0)))!!.lead)
    }

    private fun points(mesh: FloatArray) = (mesh.indices step 10).map { Vec3(mesh[it].toDouble(), mesh[it + 1].toDouble(), mesh[it + 2].toDouble()) }

    /** The hole is as wide as the rule that counts a pass, so what looks like through is through. */
    @Test
    fun theRingIsAsWideAsTheRuleAndFacesOutwards() {
        val mesh = Meshes.ring(MountainRun.RADIUS_M, floatArrayOf(1f, 1f, 1f, -1f))
        val p = points(mesh)
        assertEquals(MountainRun.RADIUS_M, p.minOf { hypot(it.y, it.z) }, 0.3)
        for (i in p.indices step 3) {
            val n = Vec3(mesh[10 * i + 3].toDouble(), mesh[10 * i + 4].toDouble(), mesh[10 * i + 5].toDouble())
            assertTrue("triangle ${i / 3} is wound against its normal", (((p[i + 1] - p[i]) cross (p[i + 2] - p[i])) dot n) > 0)
        }
    }

    @Test
    fun trafficWithItsWheelsUpHasNoneShowing() {
        for (id in TrafficMode.entries.flatMap { Traffic.kinds(it) }.map { it.first }.distinct()) {
            val shape = AircraftModels.build(Aircraft.byId(id))
            val up = points(AircraftModels.solid(shape, wheels = false))
            val down = points(AircraftModels.solid(shape, wheels = true))
            println("%s: %,d triangles with the wheels up, %,d down; lowest %.1f and %.1f m".format(id, up.size / 3, down.size / 3, up.maxOf { it.z }, down.maxOf { it.z }))
            assertTrue("$id: nothing hangs as low as the wheels", up.maxOf { it.z } < down.maxOf { it.z } - 0.5)
        }
    }

    @Test
    fun aTracerIsAThinStreakAlongItsFlight() {
        val out = FloatArray(100)
        val n = Trails.tracers(List(5) { Tracer(here + Vec3(500.0, 30.0, 0.0), Vec3(1000.0, 0.0, 0.0), it == 0) }, here, out)
        assertEquals("only whole streaks, as many as fit", 90, n)
        val p = (0 until 30 step 5).map { Vec3(out[it].toDouble(), out[it + 1].toDouble(), out[it + 2].toDouble()) }
        // GL axes: north is -z.
        assertEquals("30 ms of flight", 30.0, p.maxOf { it.z } - p.minOf { it.z }, 0.1)
        assertTrue("thin", p.maxOf { abs(it.y) } < 1.5)
        assertNotNull(p.find { abs(it.z + 500.0) < 0.1 })
    }
}
