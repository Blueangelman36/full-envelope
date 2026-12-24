package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.AircraftSpec
import jetsim.physics.FlightSim
import jetsim.physics.Quat
import jetsim.physics.Telemetry
import jetsim.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** The cockpits' instruments, and the symbols on the head-up display. */
class CockpitTest {
    private fun flying(spec: AircraftSpec, roll: Double = 0.0, pitch: Double = 0.0, heading: Double = 0.0): Telemetry {
        val sim = FlightSim(spec)
        val q = Quat.fromEuler(Math.toRadians(roll), Math.toRadians(pitch), Math.toRadians(heading))
        sim.place(Vec3(-20000.0, 3000.0, -2000.0), q.rotate(Vec3(200.0, 0.0, 0.0)), q, 0.6)
        return sim.telemetry()
    }

    /** Ordinary flight, and everything at or past the end of its scale. */
    private fun flights(spec: AircraftSpec): List<Telemetry> {
        val t = flying(spec, 25.0, 8.0, 217.0)
        return listOf(t, flying(spec, 180.0, -89.0), flying(spec, -90.0, 89.9, 359.9),
            t.copy(calibratedKt = 2500.0, mach = 9.0, altitudeFt = 354000.0, verticalSpeedFpm = 65000.0, loadFactor = 14.0, alphaDeg = 90.0, thrustN = 1e7, afterburner = 1.0, groundKt = 4500.0, position = Vec3(-900000.0, 0.0, -108000.0)),
            t.copy(calibratedKt = 0.0, mach = 0.0, altitudeFt = -40.0, verticalSpeedFpm = -65000.0, loadFactor = -9.0, alphaDeg = -90.0, thrustN = 0.0, fuelKg = 0.0, gearPosition = 0.4))
    }

    @Test
    fun everyInstrumentIsDrawnWhateverTheFlight() {
        for (spec in Aircraft.all) {
            var most = 0
            for (t in flights(spec)) {
                val pen = Pen()
                Cockpits.live(spec, t, spec.cockpit, pen)
                assertNull("${spec.name}: a letter with no shape", pen.missing)
                val m = pen.build()
                most = max(most, m.size)
                assertTrue("${spec.name}: a number that isn't one", m.all { it.isFinite() })
                assertEquals("${spec.name}: whole triangles", 0, m.size % 30)
                for (i in m.indices step 30) {
                    fun v(vertex: Int, at: Int) = (i + vertex * 10 + at).let { Vec3(m[it].toDouble(), m[it + 1].toDouble(), m[it + 2].toDouble()) }
                    val face = (v(1, 0) - v(0, 0)) cross (v(2, 0) - v(0, 0))
                    if (face.length() > 1e-8) assertTrue("${spec.name}: a triangle wound backwards", (face dot v(0, 3)) > 0)
                    // Nothing thrown across the cockpit by a reading off its scale.
                    assertTrue("${spec.name}: drawn ${v(0, 0) - spec.cockpit} from the eye", (v(0, 0) - spec.cockpit).length() < 1.7)
                }
            }
            println("[${spec.name}] instruments: ${most / 30} triangles at most, ${most} of ${Cockpits.LIVE_FLOATS} floats")
            assertTrue("${spec.name}: no room for all the instruments", most <= Cockpits.LIVE_FLOATS)
        }
    }

    /** Many languages write 0,69 or other digits altogether; the instruments must not. */
    @Test
    fun instrumentsReadTheSameInEveryLanguage() {
        val before = Locale.getDefault()
        fun drawn(spec: AircraftSpec) = Pen().also { Cockpits.live(spec, flights(spec)[0], spec.cockpit, it); assertNull(it.missing) }.build() + Cockpits.build(spec, spec.cockpit).mesh
        try {
            for (spec in Aircraft.all) {
                Locale.setDefault(Locale.US)
                val here = drawn(spec)
                for (tag in listOf("de-DE", "ar-EG-u-nu-arab")) {
                    Locale.setDefault(Locale.forLanguageTag(tag))
                    assertTrue("${spec.name} in $tag", here.contentEquals(drawn(spec)))
                }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun instrumentsFitThePanelWithoutTouching() {
        for (spec in Aircraft.all) {
            val plan = Cockpits.of(spec)
            val middle = if (plan.shell == Shell.DECK) -spec.cockpit.y else 0.0
            for ((i, a) in plan.gauges.withIndex()) {
                val name = "${spec.name} ${a.dial} at ${a.u}, ${a.v}"
                assertTrue("$name is off the side of the panel", abs(a.u - middle) + a.r <= plan.half)
                // A round dial's edge, or a square one's corner, may not cross the panel's own.
                val top = (0..16).maxOf { k ->
                    val x = a.r * (k / 8.0 - 1)
                    Cockpits.topEdge(plan, a.u + x, -middle) - (if (a.dial.square) -a.h else -kotlin.math.sqrt(a.r * a.r - x * x))
                }
                assertTrue("$name is ${top - a.v} m over the top", a.v >= top)
                assertTrue("$name is off the bottom", a.v + a.h < 0.40)
                for (b in plan.gauges.drop(i + 1)) {
                    val apart = if (a.dial.square || b.dial.square) max(abs(a.u - b.u) - a.r - b.r, abs(a.v - b.v) - a.h - b.h) else kotlin.math.hypot(a.u - b.u, a.v - b.v) - a.r - b.r
                    assertTrue("$name touches ${b.dial} at ${b.u}, ${b.v}: ${"%.4f".format(apart)}", apart >= 0.0)
                }
            }
        }
    }

    private fun sight(t: Telemetry, inside: Boolean, spec: AircraftSpec = Aircraft.stealthFighter, lookRight: Double = 0.0): GlassSight {
        val y = Math.toRadians(lookRight)
        val f = t.attitude.rotate(Vec3(kotlin.math.cos(y), kotlin.math.sin(y), 0.0))
        return GlassSight.from(Picture(Vec3.ZERO, f, t.attitude.rotate(Vec3(0.0, 0.0, -1.0)), 60.0, 2.0), t, spec, 60.0, inside, Vec3.ZERO)
    }

    /** The horizon line has to lie where the horizon is drawn: along level directions from the camera. */
    @Test
    fun theSymbolsLieOnTheWorld() {
        val s = sight(flying(Aircraft.stealthFighter, 0.0, 6.0, 140.0), inside = true)
        val horizon = s.way(s.level(0.0, 0.0))!!
        assertEquals("the horizon is below a raised nose", -kotlin.math.tan(Math.toRadians(6.0)) / kotlin.math.tan(Math.toRadians(30.0)), horizon[1].toDouble(), 1e-3)
        assertEquals(0.0, horizon[0].toDouble(), 1e-4)
        assertEquals(0.0, s.way(s.offNose(0.0, 0.0))!![1].toDouble(), 1e-4)
        // Banked right, the right end of the horizon is higher in the picture.
        val banked = sight(flying(Aircraft.stealthFighter, 30.0), inside = true)
        assertTrue(banked.way(banked.level(0.0, 5.0))!![1] > banked.way(banked.level(0.0, -5.0))!![1] + 0.05)
        assertNull("behind the camera", s.way(s.offNose(0.0, 0.0) * -1.0))
    }

    @Test
    fun onlyTheFightersCockpitHasTheGlass() {
        val t = flying(Aircraft.stealthFighter)
        val ahead = sight(t, inside = true)
        assertNotNull(ahead.glass)
        assertTrue(ahead.readable)
        assertNull("from outside", sight(t, inside = false).glass)
        assertTrue("looking off to the side, the figures go along the top", !sight(t, inside = true, lookRight = 80.0).readable)
        for (spec in Aircraft.all) assertEquals(spec.name, spec.id == "asf", GlassSight.hasGlass(spec))
    }

    /** Everything ahead of the pilot is left out in the cockpit view, or it comes up through the floor. */
    @Test
    fun noHullInsideTheCockpit() {
        for (spec in Aircraft.all) {
            val half = Cockpits.of(spec).half
            for (p in AircraftModels.build(spec).parts) {
                if (p.kind in setOf(PartKind.NOSE, PartKind.PILOT, PartKind.CANOPY, PartKind.COCKPIT, PartKind.STROBES, PartKind.NOZZLE_GLOW)) continue
                val inside = (p.mesh.indices step 10).count { i ->
                    val d = Vec3(p.mesh[i].toDouble(), p.mesh[i + 1].toDouble(), p.mesh[i + 2].toDouble()) - spec.cockpit
                    d.x in -0.6..0.8 && abs(d.y) < half * 0.9 && d.z in -0.4..0.45
                }
                assertEquals("${spec.name}: corners of ${p.kind} inside the cockpit", 0, inside)
            }
        }
    }
}
