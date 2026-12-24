package jetsim.physics

import jetsim.render.Shaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan

/** The ground the airports stand on, and what keeps clear of them. */
class AirportGroundTest {
    @Test
    fun theHomeFieldsFrameIsTheWorlds() {
        val p = Vec3(123.4, -56.7, -8.9)
        assertEquals(p, Airport.HOME.place(p)); assertEquals(p, Airport.HOME.local(p)); assertEquals(Quat.IDENTITY, Airport.HOME.attitude)
    }

    @Test
    fun placesGoThereAndBack() {
        for (a in Airport.entries) {
            val p = Vec3(400.0, -32.0, -5.0)
            assertTrue((a.local(a.place(p)) - p).length() < 1e-6)
            val along = a.attitude.rotate(Vec3.X)
            assertTrue((along - a.turned(Vec3.X)).length() < 1e-9)
            assertEquals(a.headingDeg, (Math.toDegrees(kotlin.math.atan2(along.y, along.x)) + 360) % 360, 1e-6)
            assertEquals("${a.label}: distance from beside the runway", 70.0, a.place(Vec3(500.0, 70.0, 0.0)).let { a.distance(it.y, it.x) }, 1e-6)
            assertEquals(a, Airport.nearest(a.centre))
        }
        assertEquals(36 to 18, Airport.HOME.numbers); assertEquals(8 to 26, Airport.LAKE.numbers); assertEquals(17 to 35, Airport.STRIP.numbers)
    }

    /** Level under everything that stands there, and nothing in the way of a 3 degree approach or of climbing out, from either end. */
    @Test
    fun theGroundIsLevelAndTheWayInIsClear() {
        for (a in Airport.entries) {
            fun ground(x: Double, y: Double) = a.place(Vec3(x, y, 0.0)).let { Terrain.height(it.y, it.x) } - a.elevationM
            for (x in -350..a.lengthM.toInt() + 350 step 50) for (y in -330..330 step 30)
                assertEquals("${a.label}: ground at $x, $y", 0.0, ground(x.toDouble(), y.toDouble()), 1e-6)
            // Where it was levelled: beyond that the mountains have slopes of their own.
            var steep = 0.0
            for (x in -1600..a.lengthM.toInt() + 1600 step 25) for (y in -1600..1600 step 50) if (a.place(Vec3(x.toDouble(), y.toDouble(), 0.0)).let { a.distance(it.y, it.x) } < 0.7 * a.blendM)
                steep = max(steep, abs(ground(x + 25.0, y.toDouble()) - ground(x.toDouble(), y.toDouble())) / 25)
            val clear = listOf(-1.0 to 0.0, 1.0 to a.lengthM).map { (way, end) ->
                (500..12000 step 100).minOf { d -> listOf(-200.0, 0.0, 200.0).minOf { y -> (d + 250) * tan(3.0.rad()) - ground(end + way * d, y) } }
            }
            println("%-14s %s steepest slope where it was levelled %.2f; least height over the ground on a 3 degree approach %.0f m from the start, %.0f m from the far end".format(a.label, a.numbers, steep, clear[0], clear[1]))
            assertTrue("${a.label}: hills in the approach", clear.min() > 20)
            assertTrue("${a.label}: a cliff", steep < 1.2)
        }
    }

    /** The ground is drawn from the same numbers. */
    @Test
    fun theShaderHasTheSameAirports() {
        val glsl = Shaders.TERRAIN_GLSL
        for (a in Airport.entries - Airport.HOME) {
            val way = a.turned(Vec3.X)
            val from = "distanceAlong(p, vec2(%.1f, %.1f), vec2(%.8f, %.8f), %.1f)".format(java.util.Locale.ROOT, a.east, a.north, way.y, way.x, a.lengthM)
            assertTrue("the shader has no $from", glsl.contains(from))
            val level = "h = levelled(h, %.1f, %.1f, %.1f, s, ".format(java.util.Locale.ROOT, a.elevationM, a.flatM, a.blendM - a.flatM)
            assertTrue("the shader has no $level", glsl.contains(level))
        }
        assertTrue(glsl.contains("* ${Terrain.NARROW}"))
    }

    /** The land is levelled for a coarse drawing grid too, far enough out that its triangles don't cut through the runway. */
    @Test
    fun coarseGridsAreLevelToo() {
        for (a in Airport.entries - Airport.HOME) for (s in listOf(64.0, 256.0, 512.0, 1024.0))
            for (x in 0..a.lengthM.toInt() step 100) for ((dx, dy) in listOf(0.0 to 0.0, s to 0.0, 0.0 to s, -s to 0.0, 0.0 to -s, s to s, -s to -s)) {
                val p = a.place(Vec3(x.toDouble(), 0.0, 0.0))
                assertEquals("${a.label} at spacing $s", a.elevationM, Terrain.height(p.y + dy, p.x + dx, s), 1e-6)
            }
    }

    @Test
    fun theOthersAreClearOfTheHomeFieldAndTheRings() {
        for (a in Airport.entries - Airport.HOME) {
            val rings = MountainRun.GATES.minOf { a.distance(it.position.y, it.position.x) }
            val field = Airport.HOME.distance(a.centre.y, a.centre.x)
            println("%s: %.1f km from the home field, %.1f km from the nearest ring".format(a.label, field / 1000, rings / 1000))
            assertTrue(rings > a.blendM + 2000 && field > Airport.HOME.blendM + a.blendM)
            // No lake where the ground is level: it would lie above the sea.
            for (x in -1200..a.lengthM.toInt() + 1200 step 200) for (y in -1200..1200 step 200) a.place(Vec3(x.toDouble(), y.toDouble(), 0.0)).let { p ->
                assertTrue("${a.label}: a lake at $x, $y", Terrain.lakeMask(p.y, p.x) * (1 - Terrain.mountainRegion(p.y, p.x)) < 0.05) }
        }
    }

    /** Flights that begin in the air over the strip are high enough to clear the mountains round it. */
    @Test
    fun airStartsClearTheMountains() {
        for (a in Airport.entries) {
            var top = 0.0
            for (x in 0..40000 step 200) for (y in -1500..1500 step 500) a.place(Vec3(x.toDouble(), y.toDouble(), 0.0)).let { top = max(top, Terrain.height(it.y, it.x)) }
            println("${a.label}: highest ground on the 40 km ahead of an air start %.0f m".format(top))
            assertTrue("${a.label}: $top m of ground ahead of a start at 3048 m", top < 2900)
        }
    }
}

/** Every aircraft off and onto each of the new runways. */
@RunWith(Parameterized::class)
class AirportFlightTest(private val id: String, private val at: Airport) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0} at {1}")
        fun all() = Aircraft.all.flatMap { s -> (Airport.entries - Airport.HOME).map { arrayOf<Any>(s.id, it) } }
    }

    private val spec = Aircraft.byId(id)
    private fun log(s: String) = println("%-4s %-6s %s".format(id, at.name, s))

    /** Along the runway, to its right, and the track as an angle from it. */
    private fun own(t: Telemetry): Triple<Double, Double, Double> {
        val p = at.local(t.position); val v = at.own(t.velocity)
        return Triple(p.x, p.y, Math.toDegrees(kotlin.math.atan2(v.y, max(v.x, 1.0))))
    }

    private fun along(t: Telemetry) = own(t).let { (_, y, track) -> ((-y * 0.15).coerceIn(-4.0, 4.0) - track).coerceIn(-6.0, 6.0) / 8.0 - t.rollDeg / 40 }
    private fun lined(t: Telemetry, most: Double) = own(t).let { (_, y, track) -> (((-y * 0.06).coerceIn(-12.0, 12.0) - track) * 2.0).coerceIn(-most, most) }.let { (it - t.rollDeg) / 25 }.coerceIn(-0.6, 0.6)

    private fun FlightSim.go(seconds: Double, pilot: (Telemetry) -> PilotInput) {
        while (telemetry().timeS < seconds && !crashed) { setInput(pilot(telemetry())); repeat(4) { advance(FlightSim.STEP) } }
    }

    @Test
    fun takesOff() {
        assumeTrue(spec.canTakeOff)
        val s = FlightSim(spec).also { it.route = Route(from = at); it.reset(StartPoint.RUNWAY) }
        val rest = s.telemetry()
        assertEquals("not standing on the runway", 0.0, rest.heightAboveGroundM - spec.gear.maxOf { it.position.z }, 0.3)
        var off: Double? = null
        s.go(75.0) { t ->
            if (off == null && !t.onGround && t.heightAboveGroundM > 8) off = own(t).first
            if (t.heightAboveGroundM > 20 && t.gearDown) s.toggleGear()
            val up = if (t.onGround) (if (t.calibratedKt * 0.5144 > spec.rotateSpeedMs) 0.7 else 0.0) else ((9.0 - t.pitchDeg) / 12).coerceIn(-0.5, 0.5)
            PilotInput(throttle = 1.0, pitch = up, roll = if (t.onGround && t.pitchDeg < 3) along(t) else -t.rollDeg / 25, flaps = FlightSim.startFlaps(spec, StartPoint.RUNWAY))
        }
        val t = s.telemetry()
        log("off the ground after %.0f of %.0f m; after 75 s %.0f ft, %.0f ft over the ground%s".format(off ?: -1.0, at.lengthM, t.altitudeFt, t.heightAboveGroundM * 3.28, if (t.crashed) "; CRASHED ${t.crashReason}" else ""))
        val fits = off != null && off!! < at.lengthM
        assertEquals("Airport.isLongEnoughFor, which the menu warns from, is wrong", at.isLongEnoughFor(spec), fits)
        if (fits) assertFalse("crashed: ${t.crashReason}", t.crashed)
    }

    @Test
    fun lands() {
        assumeTrue(spec.engineKind != EngineKind.ROCKET)
        val s = FlightSim(spec).also { it.route = Route(to = at); it.reset(StartPoint.APPROACH) }
        val wheels = spec.gear.maxOf { it.position.z }
        val base = FlightSim.startThrottle(spec, StartPoint.APPROACH, s.route)
        val gain = 0.08 * sqrt(0.6 / spec.maxPitchRate)
        val aim = if (at == Airport.STRIP) 100.0 else 300.0
        var down: Telemetry? = null
        s.go(200.0) { t ->
            if (down == null && t.onGround) down = t
            if (down != null && t.heightAboveGroundM < wheels + 1.5) {
                PilotInput(throttle = 0.0, brakes = t.pitchDeg < 1.5, speedBrake = true, pitch = -((t.pitchDeg - 1.0) / 8.0).coerceIn(0.0, 0.6), roll = along(t), flaps = 1.0)
            } else {
                val target = max(0.0, (aim - own(t).first) * tan(spec.approachGlideDeg.rad())) + wheels
                val flare = t.heightAboveGroundM < 12 + wheels
                val want = if (flare) -1.0 else (target - (t.altitudeFt * 0.3048 - at.elevationM)) * 0.15 - t.groundKt * 0.5144 * spec.approachGlideDeg.rad()
                val slow = spec.approachSpeedMs - t.calibratedKt * 0.5144
                PilotInput(throttle = if (flare) 0.5 * base else (base + slow * 0.05).coerceIn(0.05, 0.84), pitch = ((want - t.verticalSpeedFpm / 196.85) * gain).coerceIn(-0.8, 0.8), roll = lined(t, if (flare) 5.0 else 20.0), flaps = 1.0)
            }
        }
        val t = s.telemetry()
        val (x, y, _) = own(t)
        val d = down
        log("landed at %.0f m, %.0f ft/min, %.0f kt true; stopped at %.0f of %.0f m, %.1f m off the middle%s".format(d?.let { own(it).first } ?: -1.0, d?.verticalSpeedFpm ?: 0.0, d?.trueKt ?: 0.0, x, at.lengthM, y, if (t.crashed) "; CRASHED ${t.crashReason}" else ""))
        assertTrue("never touched down: ${t.crashReason}", d != null)
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("didn't stop", t.groundKt < 5)
        assertTrue("$y m off the middle", abs(y) < FlightSim.RUNWAY_WIDTH_M / 2)
        if (at != Airport.STRIP) assertTrue("ran off the end", x < at.lengthM)
    }
}
