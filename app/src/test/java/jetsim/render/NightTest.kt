package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.FlightSim
import jetsim.physics.Terrain
import jetsim.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.hypot

/** Flying at night: the light, and every lamp that has to be where something else says it is. */
class NightTest {
    private class Lamp(val at: Vec3, val red: Float, val green: Float, val blue: Float, val strength: Float, val north: Float, val east: Float, val angle: Float)
    private fun lamps(d: FloatArray) = (d.indices step Lamps.FLOATS).map { Lamp(Vec3(d[it].toDouble(), d[it + 1].toDouble(), d[it + 2].toDouble()), d[it + 3], d[it + 4], d[it + 5], d[it + 6], d[it + 7], d[it + 8], d[it + 9]) }

    @Test
    fun lampsAreOutByDayAndLitAtNight() {
        for (h in listOf(9.0, 12.0, 13.5, 16.5, 18.5)) TimeOfDay.at(h).let { assertEquals("lamps at $h", 0f, it.lamps, 0f); assertEquals("brightness at $h", 1f, it.bright, 0f) }
        for (h in listOf(0.0, 3.0, 4.5, 21.5, 23.5)) TimeOfDay.at(h).let { assertEquals("lamps at $h", 1f, it.lamps, 0f); assertTrue("too bright at $h", it.bright < 0.4f) }
        val night = TimeOfDay.at(0.0).onLevelGround().average(); val day = TimeOfDay.at(13.5).onLevelGround().average()
        println("light on level ground: midnight %.2f, midday %.2f".format(night, day))
        assertTrue("night is as bright as day", night < 0.35 * day)
    }

    /** On a 3 degree approach two lights must be white and two red; too low, all red; too high, all white. */
    @Test
    fun theGlideSlopeLightsShowTheGlideSlope() {
        assertTrue("LAMP_VS no longer reads the angle", Shaders.LAMP_VS.contains("smoothstep(aHow.z - 0.0008, aHow.z + 0.0008, to.y)"))
        for (field in Field.ALL) lamps(NightLights.glideSlope(field)).let { all -> for ((end0, end, way) in listOf(Triple("start", all.filter { it.north < 0 }, -1.0), Triple("far end", all.filter { it.north > 0 }, 1.0))) {
            val name = "${field.airport.label}, from the $end0"
            assertEquals(4, end.size)
            val whites = listOf(2.0, 3.0, 4.0).map { deg ->
                val aim = end.map { it.at.x }.average()
                val eye = Vec3(aim + way * 4000.0, 0.0, -4000.0 * Math.tan(Math.toRadians(deg)))
                end.count { l -> val d = l.at - eye; d.z / d.length() > l.angle }
            }
            println("$name: $whites white at 2, 3 and 4 degrees")
            assertEquals(name, listOf(0, 2, 4), whites)
            // They stand on the left of whoever is landing, and clear of the runway.
            for (l in end) assertTrue("$name: on the wrong side", l.at.y * way > FlightSim.RUNWAY_WIDTH_M / 2 + 5)
        } }
    }

    /** Every lamp of an airport is over level ground: the approach lights reach the furthest out. */
    @Test
    fun noLampIsInAHillside() {
        for (f in Field.ALL) for (l in lamps(NightLights.field(f)) + lamps(NightLights.beacon(f, true))) {
            val p = f.airport.place(l.at)
            assertEquals("${f.airport.label}: a lamp at ${l.at}", f.airport.elevationM, Terrain.height(p.y, p.x), 1e-6)
        }
    }

    @Test
    fun theRunwaysLightsAreOnTheRunwaysEdge() {
        val all = lamps(NightLights.field(Field.HOME))
        println("${all.size} lamps on the airfield")
        val edge = all.filter { it.blue < 0.9f && abs(abs(it.at.y) - FlightSim.RUNWAY_WIDTH_M / 2 - 1) < 0.01 }
        assertEquals("edge lights", 51 * 2 * 2, edge.size)
        // Nothing but the edge and the ends may stand on the runway itself.
        for (l in all) if (abs(l.at.y) < FlightSim.RUNWAY_WIDTH_M / 2) assertTrue("a lamp on the runway at ${l.at}", l.at.x < 0 || l.at.x > FlightSim.RUNWAY_LENGTH_M)
        // Landing north you see green ends and white edges first, amber at the far end.
        val seen = edge.filter { it.north < 0 }
        assertTrue(seen.filter { it.at.x > 2450 }.all { it.green < 0.7f } && seen.filter { it.at.x < 2350 }.all { it.green > 0.9f })
    }

    /** Red on the left wing, green on the right, and a strobe, on every aircraft. */
    @Test
    fun everyAircraftHasItsLights() {
        for (spec in Aircraft.all) {
            val m = AircraftModels.build(spec)
            val steady = m.parts.filter { it.kind !in setOf(PartKind.STROBES, PartKind.NOZZLE_GLOW, PartKind.COCKPIT, PartKind.PROW) }.flatMap { lamps(NightLights.of(it, 1.0)) }
            val strobes = m.parts.filter { it.kind == PartKind.STROBES }.flatMap { lamps(NightLights.of(it, 1.0)) }
            println("${spec.id}: ${steady.size} steady, ${strobes.size} strobes; ${steady.joinToString { "(%.1f, %.1f, %.1f)".format(it.at.x, it.at.y, it.at.z) }}")
            assertTrue("${spec.id}: no strobe", strobes.isNotEmpty())
            assertTrue("${spec.id}: no red on the left", steady.any { it.red > 0.7f && it.green < 0.4f && it.at.y < -2 })
            assertTrue("${spec.id}: no green on the right", steady.any { it.green > 0.6f && it.red < 0.4f && it.at.y > 2 })
            assertTrue("${spec.id}: ${steady.size} lamps, so something that isn't one was taken for one", steady.size <= 8)
        }
    }

    /** The ground shader paints a pool of light under each street lamp: the lamps must hang over them. */
    @Test
    fun streetLampsHangOverTheirPools() {
        for (part in listOf("fract(w / 48.0 + 0.5) - 0.5) * 48.0", "fract(w / 96.0 + 0.5) - 0.5) * 96.0")) assertTrue("the shader has no $part", Shaders.TERRAIN_FS.contains(part))
        assertEquals(48.0, Towns.STEP_M, 0.0); assertEquals(96.0, Towns.LANES_M, 0.0)
        var villages = 0; var count = 0
        // Round the home field and, further south, the lake's.
        for (cx in -7..7) for (cy in -7..15) {
            val v = Towns.village(cx, cy)
            if (v.isEmpty()) continue
            villages++; count += v.size
            for (p in v) {
                // Back to the straight pattern of roads, as vBend does.
                val x = p.y; val y = -p.x
                val wx = x + (Terrain.noise(x / 2400.0 + 311.0, y / 2400.0 + 311.0) - 0.5) * Villages.BEND_M
                val wy = y + (Terrain.noise(x / 2400.0 + 157.0, y / 2400.0 + 157.0) - 0.5) * Villages.BEND_M
                fun off(a: Double, s: Double) = abs(a / s - Math.rint(a / s)) * s
                val pool = minOf(hypot(off(wx, 96.0), off(wy, 48.0)), hypot(off(wy, 96.0), off(wx, 48.0)))
                assertTrue("a lamp %.1f m from its pool".format(pool), pool < 3.0)
                assertEquals("a lamp in the air or underground", Terrain.height(p.y, p.x) + 6.0, -p.z, 0.01)
                assertTrue("a street lamp by the runway", Terrain.clearing(p.y, p.x) > 1000)
            }
        }
        println("$villages villages, $count street lamps")
        assertTrue(villages > 20 && count > 500)
    }

    @Test
    fun theTownsKeepUpWithTheCamera() {
        val t = Towns()
        var frames = 0
        var eye = Vec3(-3000.0, 500.0, -800.0)
        while (t.update(eye)) frames++
        val n = t.floats / Lamps.FLOATS
        println("$n street lamps in reach after $frames frames, room for ${t.data.size / Lamps.FLOATS}")
        assertTrue("$frames frames to light the country", frames < 40)
        assertTrue("no room for more", t.floats < t.data.size - 10 * Lamps.FLOATS)
        eye += Vec3(40000.0, -30000.0, 0.0)
        while (t.update(eye)) Unit
        // None left behind, and all of them within reach of where they are measured from.
        for (i in 0 until t.floats step Lamps.FLOATS) assertTrue(hypot(t.data[i], t.data[i + 1]) < Towns.REACH_M + 2 * Villages.ROADS_M + 5000)
        assertTrue("the lamps are measured from ${t.origin}", (t.origin - Vec3(eye.x, eye.y, 0.0)).length() < 2 * Villages.ROADS_M)
    }

    @Test
    fun theFloodlightsAreWhereTheMastsAre() {
        // The shader is told where they are along the runway (uMasts), and has how far aside itself.
        assertTrue(Shaders.LAMPS_GLSL.contains("q.x - uMasts") && Shaders.LAMPS_GLSL.contains("q.y - 116.0"))
        for (f in Field.ALL) { assertEquals(3, f.masts.size); assertTrue(f.masts.all { it in f.apron }) }
        // The beacon: a flash every 2.5 s, white and green in turn.
        val flashes = (0 until 1000).map { NightLights.beaconAt(it * 0.01) }
        val lit = flashes.count { it.first > 0 } / 1000.0
        println("the beacon shows %.0f%% of the time".format(lit * 100))
        assertTrue(lit in 0.05..0.3)
        assertTrue(flashes.any { it.first > 0.9 && it.second } && flashes.any { it.first > 0.9 && !it.second })
    }

    @Test
    fun starsAreAllOverTheSky() {
        val s = NightLights.stars()
        val n = s.size / 7
        var east = 0; var high = 0
        for (i in s.indices step 7) {
            assertEquals(1.0, Math.sqrt((s[i] * s[i] + s[i + 1] * s[i + 1] + s[i + 2] * s[i + 2]).toDouble()), 1e-3)
            assertTrue(s[i + 6] in 0.01f..1f)
            if (s[i] > 0) east++
            if (asin(s[i + 1].toDouble()) > 0.5) high++
        }
        println("$n stars, $east in the east, $high more than 30 degrees up, ${s.size * 4 / 1024} KB")
        assertTrue(n in 1500..4000 && east in (n * 35 / 100)..(n * 65 / 100) && high > 300)
    }
}
