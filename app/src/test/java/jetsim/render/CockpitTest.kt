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

    private fun corners(m: FloatArray, i: Int, from: Vec3) = (0..2).map { k -> Vec3(m[i + k * 10].toDouble(), m[i + k * 10 + 1].toDouble(), m[i + k * 10 + 2].toDouble()) - from }

    /** How high the skin [m] is at ([x], [y]) from [from], or null beside it. */
    private fun topOf(m: FloatArray, from: Vec3, x: Double, y: Double): Double? = m.indices.step(30).mapNotNull { i ->
        val (a, b, c) = corners(m, i, from)
        val d = (b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y)
        val u = ((x - a.x) * (c.y - a.y) - (c.x - a.x) * (y - a.y)) / d
        val v = ((b.x - a.x) * (y - a.y) - (x - a.x) * (b.y - a.y)) / d
        if (abs(d) < 1e-9 || u < 0 || v < 0 || u + v > 1) null else a.z + (b.z - a.z) * u + (c.z - a.z) * v
    }.minOrNull()

    private fun meshOf(spec: AircraftSpec, kind: PartKind) = AircraftModels.build(spec).parts.first { it.kind == kind }.mesh

    /** The glass has to stand on the nose that the pilot sees, or the ground shows between them. */
    @Test
    fun theWindscreenStandsOnTheNose() {
        for (spec in Aircraft.all) {
            val plan = CockpitWindows.of(spec); val foot = plan.foot
            val middle = Vec3(spec.cockpit.x, 0.0, spec.cockpit.z)
            // Where the pilot sees it held down, that copy; elsewhere the skin itself.
            val skin = topOf(meshOf(spec, if (plan.meets != null) PartKind.PROW else PartKind.NOSE), middle, foot[0].x + 0.01, 0.0)
            assertNotNull("${spec.name}: no nose in front of the windscreen", skin)
            assertEquals("${spec.name}: the skin at the windscreen's foot", foot[0].z, skin!!, 0.03)
        }
    }

    /** Which noses the pilot sees over the glare shield, looking straight ahead from the seat. */
    @Test
    fun theNoseShowsWhereItShould() {
        for (spec in Aircraft.all) {
            val plan = Cockpits.of(spec)
            val lip = Math.toDegrees(kotlin.math.atan2(0.186 + plan.low, 0.795))
            // The flying wing has none: its nose falls away faster than the pilot can look down past the glass.
            val prow = AircraftModels.build(spec).parts.firstOrNull { it.kind == PartKind.PROW }?.mesh ?: FloatArray(0)
            val highest = prow.indices.step(10).map { i ->
                val d = Vec3(prow[i].toDouble(), prow[i + 1].toDouble(), prow[i + 2].toDouble()) - spec.cockpit
                if (d.x < 1.0 || abs(d.y / d.x) > 0.3) 90.0 else Math.toDegrees(kotlin.math.atan2(d.z, kotlin.math.hypot(d.x, d.y)))
            }.minOrNull() ?: 90.0
            println("[${spec.name}] the glare shield ends %.1f degrees below level, the nose %.1f; ${prow.size / 30} triangles".format(lip, highest))
            assertTrue("${spec.name}: the nose rises to $highest degrees below level and hides the runway", highest > 5.0)
            if (spec.id in setOf("asf", "swb", "m3r", "m3b")) assertTrue("${spec.name}: the nose is out of sight", highest < lip - 1.0)
        }
    }

    /** From 3 degrees up to 6 down, either side of any middle post, there is only glass. */
    @Test
    fun nothingStandsInFrontOfThePilot() {
        for (spec in Aircraft.all) {
            val mesh = meshOf(spec, PartKind.COCKPIT)
            for (side in listOf(-7.0, 7.0)) for (down in listOf(-3.0, 0.0, 3.0, 6.0)) {
                val a = Math.toRadians(side); val b = Math.toRadians(down)
                val ray = Vec3(kotlin.math.cos(a) * kotlin.math.cos(b), kotlin.math.sin(a) * kotlin.math.cos(b), kotlin.math.sin(b))
                val hit = mesh.indices.step(30).firstOrNull { i ->
                    val (p, q, r) = corners(mesh, i, spec.cockpit)
                    val s = listOf((p cross q) dot ray, (q cross r) dot ray, (r cross p) dot ray)
                    (s.all { it > 0 } || s.all { it < 0 }) && ((p + q + r) dot ray) > 0
                }
                assertNull("${spec.name}: something $side degrees right and $down down, at ${hit?.let { corners(mesh, it, spec.cockpit) }}", hit)
            }
        }
    }

    /** From 1.5 degrees above the windscreen's foot, once something solid is reached no daylight comes after it. The rocket plane had a slit there. */
    @Test
    fun noDaylightUnderTheWindows() {
        val gaps = ArrayList<String>()
        for (spec in Aircraft.all) {
            val mesh = meshOf(spec, PartKind.COCKPIT)
            val plan = CockpitWindows.of(spec)
            val shapes = mesh.indices.step(30).map { corners(mesh, it, spec.cockpit) }.filter { t -> t.any { it.x > 0.3 } && t.any { it.z > 0.0 } }
            for (side in -24..24) {
                val a = Math.toRadians(side + 0.37)
                // A flight deck's middle post slants: glass shows under it.
                if (plan.deck != null && abs(kotlin.math.atan2(-spec.cockpit.y, plan.foot[0].x) - a) < 0.05) continue
                // The foot in this direction; none so far to the side means the side window, which slants.
                val foot = (0..400).map { CockpitWindows.footAt(plan, plan.foot.last().y * (it / 200.0 - 1)) - Vec3(0.0, spec.cockpit.y, 0.0) }
                    .minByOrNull { abs(kotlin.math.atan2(it.y, it.x) - a) }!!
                if (abs(kotlin.math.atan2(foot.y, foot.x) - a) > 0.01) continue
                val from = Math.toDegrees(kotlin.math.atan2(foot.z, kotlin.math.hypot(foot.x, foot.y)))
                var solid = false
                for (tenth in (from * 10).toInt() - 15..300) {
                    val b = Math.toRadians(tenth / 10.0)
                    val ray = Vec3(kotlin.math.cos(a) * kotlin.math.cos(b), kotlin.math.sin(a) * kotlin.math.cos(b), kotlin.math.sin(b))
                    val hit = shapes.any { (p, q, r) ->
                        val s0 = (p cross q) dot ray; val s1 = (q cross r) dot ray; val s2 = (r cross p) dot ray
                        ((s0 >= 0 && s1 >= 0 && s2 >= 0) || (s0 <= 0 && s1 <= 0 && s2 <= 0)) && ((p + q + r) dot ray) > 0
                    }
                    if (solid && !hit) { gaps += "${spec.name} at $side degrees right, ${tenth / 10.0} down"; break }
                    solid = solid || hit
                }
            }
        }
        assertTrue("daylight: $gaps", gaps.isEmpty())
    }

    /** The three single-seaters shared one canopy frame until 2026-12-24, and felt like one aircraft. */
    @Test
    fun everyAircraftHasItsOwnWindows() {
        fun frame(spec: AircraftSpec) = MeshBuilder().also { CockpitWindows.build(it, spec, Vec3.ZERO, floatArrayOf(0.2f, 0.2f, 0.2f, 0.1f)) }.build()
        val frames = Aircraft.all.map { it to frame(it) }
        for ((i, a) in frames.withIndex()) {
            assertTrue("${a.first.name}: no window frame", a.second.isNotEmpty() && a.second.all { it.isFinite() })
            for (b in frames.drop(i + 1)) assertTrue("${a.first.name} and ${b.first.name} have the same frame", !a.second.contentEquals(b.second))
        }
    }

    /** Everything ahead of the pilot is left out in the cockpit view, or it comes up through the floor. */
    @Test
    fun noHullInsideTheCockpit() {
        for (spec in Aircraft.all) {
            val half = Cockpits.of(spec).half
            // From the aircraft's middle, not the left-hand seat, or the space reaches out through the wall.
            val middle = Vec3(spec.cockpit.x, 0.0, spec.cockpit.z)
            for (p in AircraftModels.build(spec).parts) {
                if (p.kind in setOf(PartKind.NOSE, PartKind.PILOT, PartKind.CANOPY, PartKind.COCKPIT, PartKind.STROBES, PartKind.NOZZLE_GLOW)) continue
                val inside = (p.mesh.indices step 10).count { i ->
                    val d = Vec3(p.mesh[i].toDouble(), p.mesh[i + 1].toDouble(), p.mesh[i + 2].toDouble()) - middle
                    d.x in -0.6..0.8 && abs(d.y) < half * 0.9 && d.z in -0.4..0.45
                }
                assertEquals("${spec.name}: corners of ${p.kind} inside the cockpit", 0, inside)
            }
        }
    }
}
