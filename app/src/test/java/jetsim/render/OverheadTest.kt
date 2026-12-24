package jetsim.render

import jetsim.physics.Storms
import jetsim.physics.Vec3
import jetsim.physics.Weather
import jetsim.physics.WeatherKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** The weather in the picture: clouds, the closed layer, the light under and over it, rain and lightning. */
class OverheadTest {
    private val layer = Overcast(Meshes.noiseTable())
    private fun over(w: Weather, height: Double, hour: Double = 13.5, north: Double = 8000.0, east: Double = 3000.0, time: Double = 1.0) =
        Overhead(TimeOfDay.at(hour), w, Vec3.ZERO, Vec3(north, east, -height), time, layer)

    private fun puffs(tile: FloatArray) = tile.size / (4 * Meshes.CLOUD_FLOATS)

    @Test
    fun moreCoverMeansMoreCloud() {
        assertEquals("a clear sky has cloud", 0, puffs(Meshes.cloudTile(0.0)))
        var last = -1
        for (k in 0..10) {
            val n = puffs(Meshes.cloudTile(k * 0.05))
            assertTrue("fewer puffs at ${k * 5}%", n >= last)
            last = n
        }
        for (k in 0..20) for (storm in listOf(false, true)) {
            val tile = Meshes.cloudTile(k * 0.05, storm)
            // The draw order is in shorts: 65,535 corners at most.
            assertTrue("${puffs(tile)} puffs", puffs(tile) < 16383)
            assertEquals("the orders don't match the puffs", puffs(tile) * 6 * Meshes.CLOUD_VIEWS, Meshes.cloudOrders(tile).size)
        }
        println("puffs at 0, 30, 50, 80, 100%%: %s; storms add %d".format(listOf(0.0, 0.3, 0.5, 0.8, 1.0).map { puffs(Meshes.cloudTile(it)) }, puffs(Meshes.cloudTile(0.8, true)) - puffs(Meshes.cloudTile(0.8))))
    }

    /** The air is roughest at [Storms.ALL]: that is where the towers must stand. */
    @Test
    fun stormCloudsStandWhereTheAirIsRough() {
        val calm = Meshes.cloudTile(0.85)
        val storm = Meshes.cloudTile(0.85, true)
        val added = (calm.size until storm.size step 4 * Meshes.CLOUD_FLOATS).map { Vec3(storm[it].toDouble(), storm[it + 1].toDouble(), storm[it + 2].toDouble()) }
        for (s in Storms.ALL) {
            val mine = added.filter { hypot(it.x - s.north, it.y - s.east) < 2.6 * s.radius }
            val low = mine.filter { -it.z < 6000 }
            assertTrue("no tower", low.size > 20)
            assertEquals("tower north", s.north, low.map { it.x }.average(), 0.25 * s.radius)
            assertEquals("tower east", s.east, low.map { it.y }.average(), 0.25 * s.radius)
            assertTrue("only ${mine.maxOf { -it.z }} m high", mine.maxOf { -it.z } > 9000)
        }
    }

    /** DECK_FS and [Overcast] work the same layer out: one draws it, the other says when you are in it. */
    @Test
    fun theLayerIsWhereItIsDrawn() {
        val fs = Shaders.DECK_FS
        for (part in listOf("0.50 * tnoise(at / 4800.0).x + 0.32 * tnoise(at / 1200.0).y + 0.18 * tnoise(at / 400.0).z", "0.74 - 0.66 * uDeck.z", "smoothstep(cut - 0.05, cut + 0.09"))
            assertTrue("the shader has no $part", fs.contains(part))
        val sizes = Regex("tnoise\\(at / ([0-9.]+)").findAll(fs).map { it.groupValues[1].toDouble() }.toSet()
        assertTrue(sizes.size >= 3)
        for (s in sizes) {
            val repeats = Overcast.PERIOD / (s * Meshes.NOISE_N)
            assertEquals("$s m does not repeat in ${Overcast.PERIOD} m", Math.rint(repeats), repeats, 1e-9)
        }
        for ((n, e) in listOf(100.0 to 200.0, -7000.0 to 91000.0)) assertEquals(layer.thickness(e, n), layer.thickness(e + Overcast.PERIOD, n - Overcast.PERIOD), 1e-6)
        // How much of the sky it shuts at each setting.
        var last = -1.0
        for (cover in listOf(0.5, 0.6, 0.7, 0.8, 0.9, 1.0)) {
            val w = Weather(cover = cover)
            var sum = 0.0
            for (i in 0 until 100) for (j in 0 until 100) sum += layer.solid(i * 731.0, j * 613.0, w.layer)
            val share = sum / 10000
            println("cover %.0f%%: the layer is closed over %.0f%%".format(cover * 100, share * 100))
            assertTrue("no thicker at $cover", share > last || share == 0.0)
            last = share
        }
        assertTrue("holes in a full overcast: $last", last > 0.97)
    }

    @Test
    fun cloudShutsOutTheSunBelowAndNotAbove() {
        for (kind in WeatherKind.entries) for (h in listOf(2.0, 500.0, 5000.0)) {
            val o = over(kind.weather, h)
            println("%-7s %5.0f m: ground light %.2f, sun %.2f, rain %.2f".format(kind, h, o.light.onLevelGround().average(), o.sunny, o.rain))
        }
        assertEquals("a fair day is dimmed", 1.0, over(WeatherKind.FAIR.weather, 2.0).sunny, 0.0)
        assertTrue("sun under an overcast", over(WeatherKind.RAIN.weather, 2.0).sunny < 0.1)
        assertEquals("no sun above it", 1.0, over(WeatherKind.RAIN.weather, 5000.0).sunny, 1e-6)
        assertEquals("rain above the cloud", 0.0, over(WeatherKind.RAIN.weather, 5000.0).rain, 0.0)
        assertTrue("no rain below it", over(WeatherKind.RAIN.weather, 2.0).rain > 0.4)
        // In the layer it is white; below and above it isn't.
        val w = WeatherKind.RAIN.weather
        val middle = w.baseM + Overcast.ABOVE_BASE_M + Overcast.DEEP_M / 2
        assertEquals(1.0, over(w, middle).white, 0.05)
        assertEquals(0.0, over(w, w.baseM).white, 0.0)
        assertEquals(0.0, over(w, middle + Overcast.DEEP_M).white, 0.0)
    }

    /** Every weather at every hour has to leave enough light to fly by. */
    @Test
    fun itIsNeverTooDarkToFly() {
        var darkest = 9.0; var at = ""
        for (kind in WeatherKind.entries) for (k in 0..27) {
            val hour = TimeOfDay.FIRST + k * 0.5
            val o = over(kind.weather, 2.0, hour)
            assertTrue("$kind at $hour: the sun is below the horizon", o.light.sun[1] > 0)
            assertEquals(1f, sqrt(o.light.sun[0] * o.light.sun[0] + o.light.sun[1] * o.light.sun[1] + o.light.sun[2] * o.light.sun[2]), 1e-3f)
            val g = o.light.onLevelGround().average()
            if (g < darkest) { darkest = g; at = "$kind at $hour" }
        }
        println("darkest: %s, %.2f on level ground".format(at, darkest))
        assertTrue("$at is too dark: $darkest", darkest > 0.2)
    }

    /** Sliding the time must not make the light jump. */
    @Test
    fun theDayPassesSmoothly() {
        for (t in TimeOfDay.entries) assertEquals("$t", t.light.onLevelGround().average(), TimeOfDay.at(t.hour).onLevelGround().average(), 1e-6)
        for (k in 0 until 27 * 6) {
            val a = TimeOfDay.at(TimeOfDay.FIRST + k / 12.0).onLevelGround().average()
            val b = TimeOfDay.at(TimeOfDay.FIRST + (k + 1) / 12.0).onLevelGround().average()
            assertTrue("a jump at ${TimeOfDay.FIRST + k / 12.0}: $a to $b", abs(a - b) < 0.05)
        }
    }

    @Test
    fun lightningComesNowAndThen() {
        val eye = Vec3(4000.0, 6000.0, -900.0)
        var strikes = 0; var bolts = 0; var lit = false; var bolt = false
        val step = 1 / 60.0
        for (i in 0 until 600 * 60) {
            val s = Lightning.at(i * step, eye, Vec3.ZERO, 1100.0)
            if (s != null && !lit) strikes++
            lit = s != null
            val b = s != null && s.bolt.isNotEmpty()
            if (b && !bolt) bolts++
            bolt = b
            if (s == null) continue
            assertTrue("flash ${s.flash}", s.flash in 0.0..1.0)
            for ((from, to) in s.bolt) {
                assertTrue("a bolt going up", to.z > from.z)
                assertTrue("into the ground", to.z < 1.0)
            }
            if (b) assertEquals("it stops short of the ground", 0.0, s.bolt.maxOf { it.second.z }, 0.5)
        }
        println("in ten minutes: $strikes flashes, $bolts of them with a bolt in sight")
        assertTrue("$strikes flashes in ten minutes", strikes in 80..177)
        assertTrue("$bolts bolts", bolts in strikes / 4..strikes)
        // The same time gives the same flash, so a paused flight holds still.
        val t = (0..2000).map { it * 0.05 }.first { Lightning.at(it, eye, Vec3.ZERO, 1100.0)?.bolt?.isNotEmpty() == true }
        assertEquals(Lightning.at(t, eye, Vec3.ZERO, 1100.0)!!.bolt, Lightning.at(t, eye, Vec3.ZERO, 1100.0)!!.bolt)
        assertEquals("lightning without thunder", null, over(WeatherKind.RAIN.weather, 100.0, time = t).strike)
    }

    @Test
    fun rainStaysOutOfTheCockpit() {
        val out = FloatArray(200000)
        val eye = Vec3(1000.0, 500.0, -300.0)
        for (moving in listOf(Vec3.ZERO, Vec3(80.0, 0.0, 0.0), Vec3(300.0, 0.0, 0.0))) {
            val n = Rain.build(1.0, eye, eye + Vec3(15.0, 0.0, 0.0), moving, Vec3(-8.0, 3.0, 0.0), 12.3, out)
            assertEquals(0, n % 30)
            println("at %.0f m/s: %d streaks".format(moving.x, n / 30))
            assertTrue("${n / 30} streaks", n / 30 > 300)
            for (k in 0 until n step 5) assertTrue("a drop in the cockpit", sqrt(out[k] * out[k] + out[k + 1] * out[k + 1] + out[k + 2] * out[k + 2]) > 2.5f)
        }
        assertTrue("light rain is as heavy", Rain.build(0.1, eye, eye, Vec3.ZERO, Vec3.ZERO, 1.0, out) < Rain.build(1.0, eye, eye, Vec3.ZERO, Vec3.ZERO, 1.0, out))
        assertFalse("rain when it is dry", over(WeatherKind.CLOUDY.weather, 100.0).rain > 0)
    }
}
