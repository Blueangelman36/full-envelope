package jetsim.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Both challenges, flown from start to finish in the real flight model. */
class ChallengeTest {
    private fun start(kind: ChallengeKind) = FlightSim(Aircraft.stealthFighter).let { s -> s to World().also { it.start(kind, s) } }
    private fun World.state() = challenge!!.state()

    /** Flies until the challenge or the flight ends, or [limit] seconds; the pilot looks and decides 20 times a second. */
    private fun fly(sim: FlightSim, w: World, limit: Double, each: () -> Unit = {}, pilot: () -> PilotInput) {
        while (!sim.crashed && !w.challenge!!.finished && sim.time < limit) {
            sim.setInput(pilot())
            repeat(12) { sim.step() }
            w.step(sim, TrafficMode.AROUND)
            each()
        }
    }

    @Test
    fun everyRingStandsClearOfTheGround() {
        val gates = MountainRun.GATES
        var least = 1e9
        var longest = 0.0
        var shortest = 1e9
        var sharpest = 0.0
        for ((i, g) in gates.withIndex()) {
            assertEquals(1.0, g.way.length(), 1e-9)
            val up = Flyer.level(g.way)
            val side = g.way cross up
            for (k in 0 until 32) {
                val a = k * Math.PI / 16
                val p = g.position + (up * cos(a) + side * sin(a)) * MountainRun.RADIUS_M
                least = min(least, -p.z - Terrain.height(p.y, p.x))
            }
            if (i > 0) {
                val d = (g.position - gates[i - 1].position)
                longest = max(longest, d.length())
                shortest = min(shortest, d.length())
                if (i < gates.size - 1) sharpest = max(sharpest, Math.acos((d.normalized() dot (gates[i + 1].position - g.position).normalized()).coerceIn(-1.0, 1.0)).deg())
            }
        }
        println("%d rings: lowest edge %.0f m above ground, %.0f to %.0f m apart, sharpest turn %.0f degrees".format(gates.size, least, shortest, longest, sharpest))
        assertTrue("clear of the ground: $least", least > 25)
        assertTrue("time to turn between them: $shortest", shortest > 1200)
        assertTrue("no turn too sharp: $sharpest", sharpest < 75)
    }

    @Test
    fun theMountainRunCanBeFlownClean() {
        for (speed in listOf(190.0, 225.0)) {
            val (sim, w) = start(ChallengeKind.MOUNTAIN_RUN)
            assertEquals("the start is level flight", 0.0, w.state().clockS, 0.0)
            val pilot = TestPilot(sim, 7.5)
            var low = 1e9
            var most = 0.0
            fly(sim, w, 400.0, { val t = sim.telemetry(); low = min(low, t.heightAboveGroundM); most = max(most, t.loadFactor) }) {
                val s = w.state()
                val g = s.gates.first()
                // Head for a point short of the ring while far off, so as to arrive facing through it, and mind the ground.
                val d = (g.position - sim.position).length()
                var aim = (g.position - g.way * min(d * 0.35, 700.0) - sim.position).normalized()
                for (sec in listOf(1.5, 3.0, 5.0)) {
                    val far = sim.velocity.length() * sec
                    val p = sim.position + aim * min(far, d)
                    aim = Vec3(aim.x, aim.y, min(aim.z, -(Terrain.height(p.y, p.x) + 60 + sim.position.z) / far)).normalized()
                }
                pilot.input(aim, if (sim.velocity.length() > speed) 0.2 else 0.84, gain = 2.0)
            }
            val s = w.state()
            println("mountain run at %.0f m/s: %.1f s, %d missed, lowest %.0f m above ground, up to %.1f g%s".format(speed, s.clockS, s.missed, low, most, if (sim.crashed) ", " + sim.crashReason else ""))
            assertFalse("no crash: ${sim.crashReason}", sim.crashed)
            assertTrue("finished", s.finished)
            assertEquals("none missed", 0, s.missed)
            assertTrue("two minutes or so: ${s.clockS}", s.clockS in 70.0..200.0)
        }
    }

    @Test
    fun missingRingsCostsMoreThanItSaves() {
        val (sim, w) = start(ChallengeKind.MOUNTAIN_RUN)
        val pilot = TestPilot(sim)
        // Straight from each end to the other, high over everything, as fast as it goes.
        val end = MountainRun.GATES.last()
        fly(sim, w, 600.0) {
            val to = Vec3(end.position.x, end.position.y, -4500.0) - sim.position
            pilot.input((if (to.length() > 6000) to else end.way * 1.0).normalized(), 1.0)
        }
        val s = w.state()
        println("over the top in a straight line: %.0f s, %d missed, finished %b".format(s.clockS, s.missed, s.finished))
        assertTrue("it is no short cut: ${s.clockS}", !s.finished || s.clockS > 190)
    }

    @Test
    fun theDogfightCanBeWon() {
        val (sim, w) = start(ChallengeKind.DOGFIGHT)
        val pilot = TestPilot(sim, 7.5)
        var low = 1e9
        var most = 0.0
        val fell = ArrayList<Double>()
        var round = 0
        fly(sim, w, 900.0, {
            w.others().firstOrNull()?.let { if (!it.falling) { low = min(low, -it.position.z - Terrain.height(it.position.y, it.position.x)); most = max(most, it.load) } }
            if (w.state().round != round) { round = w.state().round; fell += sim.time }
        }) {
            val s = w.state()
            val o = s.opponent
            val aim = s.lead ?: o?.let { (it.position + it.velocity * 1.0 - sim.position).normalized() } ?: Vec3(sim.velocity.x, sim.velocity.y, 0.0).normalized()
            val clear = o?.let { Flyer(sim.spec, sim.position, sim.velocity, sim.velocity.length()).keepAway(it.position, it.velocity, 80.0, 2.0) } ?: Vec3.ZERO
            val range = o?.let { (it.position - sim.position).length() } ?: 9999.0
            // Its own rule for the ground: the same sum the opponents use.
            val safe = Flyer(sim.spec, sim.position, sim.velocity, sim.velocity.length()).clearOfGround((aim + clear).normalized(), 500.0, 5.0)
            val nose = sim.attitude.rotate(Vec3.X)
            // Fast while far behind, no faster than the opponent once close: the throttle is half of it.
            val faster = sim.velocity.length() - (o?.velocity?.length() ?: 230.0) - ((range - 400) * 0.06).coerceIn(-20.0, 90.0)
            pilot.input(safe, if (faster > 0) 0.1 else 0.95, s.lead != null && range < Dogfight.REACH_M && (s.lead!! dot nose) > cos(3.0.rad()), 2.0)
        }
        val s = w.state()
        println("dogfight: %s in %.0f s (rounds ended at %s), %.0f%% left of you; opponents never below %.0f m, up to %.1f g%s"
            .format(if (s.finished) "won" else "not won", s.clockS, fell.joinToString { "%.0f".format(it) }, s.yours * 100, low, most, if (sim.crashed) ", " + sim.crashReason else ""))
        assertTrue("won", s.finished && !sim.crashed)
        assertTrue("the opponents keep off the ground: $low", low > 100)
        assertTrue("and within what they can pull: $most", most < 4.5)
    }

    @Test
    fun flyingStraightInADogfightLosesIt() {
        val (sim, w) = start(ChallengeKind.DOGFIGHT)
        val pilot = TestPilot(sim)
        var tail = false
        var hits = false
        fly(sim, w, 400.0, { tail = tail || w.state().onYourTail; hits = hits || w.state().underFire }) { pilot.input(Vec3.X, 0.7) }
        println("flying straight on: %s after %.0f s".format(sim.crashReason, sim.time))
        assertEquals("Shot down", sim.crashReason)
        assertTrue("with warning", tail && hits)
        assertTrue("not at once: ${sim.time}", sim.time > 20)
    }

    @Test
    fun aChallengeHasTheSkyToItselfAndEndsWhenLeft() {
        val (sim, w) = start(ChallengeKind.DOGFIGHT)
        repeat(30) { sim.step(); w.step(sim, TrafficMode.AIRPORT) }
        assertEquals("only the opponent", 1, w.others().size)
        assertFalse("the opponent is drawn in full", w.others()[0].traffic)
        sim.reset(StartPoint.RUNWAY)
        w.clear(sim)
        repeat(30) { sim.step(); w.step(sim, TrafficMode.AIRPORT) }
        assertEquals("then the traffic is back", 5, w.others().size)
        assertTrue(w.challenge == null)
    }
}
