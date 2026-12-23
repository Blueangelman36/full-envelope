package jetsim.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The other aircraft in the sky: clear of the ground, of the runway, and of whoever is flying. */
class TrafficTest {
    private fun OtherAircraft.clearance() = -position.z - Terrain.height(position.y, position.x)

    @Test
    fun trafficAtTheAirportKeepsOffTheRunwayAndTheGround() {
        val tr = Traffic(TrafficMode.AIRPORT)
        var low = 1e9
        var nearest = 1e9
        var bank = 0.0
        var apart = 1e9
        val passes = HashSet<Int>()
        for (i in 0 until 15 * 60 * 20) {
            tr.step(0.05, Vec3(150.0, 0.0, -2.0), Vec3.ZERO)
            val all = tr.snapshot()
            assertEquals(5, all.size)
            for ((k, a) in all.withIndex()) {
                low = min(low, a.clearance())
                bank = max(bank, abs(a.attitude.roll().deg()))
                // The runway, and the way out and in along it as far as 6 km: nobody below 600 m within 150 m of it.
                if (abs(a.position.y) < 1000 && a.position.x in -6000.0..9000.0 && -a.position.z < 600) nearest = min(nearest, abs(a.position.y))
                if (a.gearDown && abs(a.position.x - 1500) < 200 && -a.position.z < 200) passes += k
                for (b in all) if (b !== a) apart = min(apart, (a.position - b.position).length())
            }
        }
        println("airport traffic, 15 min: lowest %.0f m above ground, nearest the runway's line %.0f m, steepest bank %.0f, nearest each other %.0f m; %d pass beside the runway".format(low, nearest, bank, apart, passes.size))
        assertTrue("clear of the ground: $low", low > 80)
        assertTrue("clear of the runway: $nearest", nearest > 150)
        assertTrue("normal turns: $bank", bank < 65)
        assertTrue("not into each other: $apart", apart > 25)
        assertEquals("the two low ones go past where you can see them", 2, passes.size)
    }

    @Test
    fun trafficAroundYouStaysNearButOutOfTheWay() {
        // On the runway; over the farmland; among the mountains, lower than they are; fast and high; faster than any of them.
        val flights = listOf(
            Triple("parked", Vec3(150.0, 0.0, -2.0), Vec3.ZERO),
            Triple("farmland", Vec3(5000.0, -9000.0, -900.0), Vec3(150.0, -160.0, 0.0)),
            Triple("mountains", Vec3(30000.0, 25000.0, -3400.0), Vec3(200.0, 20.0, 0.0)),
            Triple("high", Vec3(0.0, 0.0, -13700.0), Vec3(440.0, 0.0, 0.0)),
            Triple("Mach 3", Vec3(0.0, 0.0, -24000.0), Vec3(890.0, 0.0, 0.0)),
        )
        for ((name, from, v) in flights) {
            val tr = Traffic(TrafficMode.AROUND)
            var you = from
            var low = 1e9
            var nearest = 1e9
            var far = 0.0
            var seen = 0
            var inFront = 0
            val n = 8 * 60 * 20
            for (i in 0 until n) {
                you += v * 0.05
                tr.step(0.05, you, v)
                val all = tr.snapshot()
                assertEquals(5, all.size)
                for (a in all) {
                    assertTrue(a.position.isFinite() && a.attitude.rotate(Vec3.X).isFinite())
                    low = min(low, a.clearance())
                    nearest = min(nearest, (a.position - you).length())
                    far = max(far, hypot(a.position.x - you.x, a.position.y - you.y))
                }
                if (all.any { (it.position - you).length() < 3000 }) seen++
                if (all.any { val d = it.position - you; d.length() < 4000 && (d.normalized() dot v.normalized()) > 0.87 }) inFront++
            }
            println("around you, %s: lowest %.0f m above ground, nearest %.0f m, furthest %.1f km, one within 3 km %d%% of the time, one in front within 4 km %d%%".format(name, low, nearest, far / 1000, 100 * seen / n, 100 * inFront / n))
            if (name == "farmland" || name == "mountains") assertTrue("$name: seldom in view, $inFront of $n", inFront > n / 2)
            assertTrue("$name: clear of the ground: $low", low > 60)
            assertTrue("$name: clear of you: $nearest", nearest > 150)
            assertTrue("$name: not left behind: $far", far < 14500)
            if (name != "Mach 3") assertTrue("$name: there to be seen: $seen of $n", seen > n / 3)
        }
    }

    @Test
    fun aFlyerTurnsLikeAnAircraft() {
        val f = Flyer(Aircraft.stealthFighter, Vec3(0.0, 0.0, -3000.0), Vec3.X, 230.0)
        var most = 0.0
        var t = 0.0
        while ((f.way dot Vec3.Y) < 0.999 && t < 60) {
            f.steer(0.05, Vec3.Y, 230.0, 5.0, 2.4)
            most = max(most, f.load)
            t += 0.05
            assertEquals(1.0, f.way.length(), 1e-9)
            assertEquals(0.0, f.way dot f.up, 1e-9)
        }
        val a = f.attitude()
        println("a 90 degree turn at up to %.1f g took %.1f s, losing %.0f m/s and %.0f m".format(most, t, 230 - f.speed, 3000 - f.altitude))
        assertTrue("within its load: $most", most in 3.5..5.05)
        assertTrue("about v/g seconds: $t", t in 6.0..20.0)
        // The attitude it is drawn in goes with the way it flies and the way it leans.
        assertTrue((a.rotate(Vec3.X) dot f.way) > 0.93)
        assertTrue((a.rotate(-Vec3.Z) dot f.up) > 0.93)
        repeat(400) { f.steer(0.05, Vec3.Y, 230.0, 5.0, 2.4) }
        assertEquals("wings level again", 0.0, f.attitude().roll().deg(), 2.0)
        assertEquals("level", 0.0, asin(-f.way.z).deg(), 1.0)
    }

    @Test
    fun anAttitudeFromItsAxes() {
        for (r in -170..170 step 34) for (p in -80..80 step 20) for (y in -180..170 step 35) {
            val q = Quat.fromEuler(r.toDouble().rad(), p.toDouble().rad(), y.toDouble().rad())
            val back = Quat.fromAxes(q.rotate(Vec3.X), q.rotate(Vec3.Y), q.rotate(Vec3.Z))
            for (v in listOf(Vec3.X, Vec3.Y, Vec3.Z)) assertEquals(0.0, (q.rotate(v) - back.rotate(v)).length(), 1e-9)
        }
    }

    @Test
    fun runningIntoAnotherAircraftEndsTheFlight() {
        val sim = FlightSim(Aircraft.stealthFighter)
        sim.reset(StartPoint.AIR_LOW)
        val w = World()
        w.clear(sim)
        repeat(20) { sim.step(); w.step(sim, TrafficMode.AROUND) }
        assertEquals(5, w.others().size)
        assertTrue(!sim.crashed)
        val o = w.others().first()
        sim.place(o.position + o.velocity * 0.02, o.velocity, o.attitude, 0.5)
        repeat(3) { sim.step(); w.step(sim, TrafficMode.AROUND) }
        assertTrue("hit", sim.crashed)
        assertEquals("Hit another aircraft", sim.crashReason)
        w.step(sim, TrafficMode.OFF)
        assertTrue("off means nobody", w.others().isEmpty())
    }
}
