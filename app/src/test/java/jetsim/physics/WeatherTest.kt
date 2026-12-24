package jetsim.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/** The air by itself: how the wind grows with height, and whether the gusts are as strong as the specification says. */
class WeatherTest {
    @Test
    fun windGrowsWithHeight() {
        val heights = listOf(2.0, 10.0, 100.0, 300.0, 1000.0, 9300.0, 15000.0, 40000.0)
        println("wind against 10 m: " + heights.joinToString { "%.0f m x%.2f".format(it, Air.profile(it)) })
        assertEquals(1.0, Air.profile(10.0), 1e-9)
        assertTrue((1..5).all { Air.profile(heights[it]) > Air.profile(heights[it - 1]) })
        assertEquals("no wind in space", 0.0, Air.profile(40000.0), 1e-9)
    }

    @Test
    fun windBlowsFromWhereItSays() {
        val air = Air().apply { weather = Weather(windKt = 20.0, windFromDeg = 270.0); reset() }
        val w = air.wind(Vec3(0.0, 0.0, -10.0), 10.0)
        assertEquals("a west wind goes east", 20 * 0.5144, w.y, 0.05)
        assertEquals(0.0, w.x, 0.05)
        val (ahead, right) = Weather(windKt = 20.0, windFromDeg = 90.0).onRunway(0.0)
        assertEquals(0.0, ahead, 1e-9)
        assertEquals("an east wind comes from the right on runway 36", 20.0, right, 1e-9)
    }

    @Test
    fun gustsAreAsStrongAsTheSpecificationSays() {
        // Light, moderate and severe there are the turbulence of 15, 30 and 45 knot winds.
        for ((name, amount) in listOf("light" to 0.25, "moderate" to 0.5, "severe" to 0.75)) for (h in listOf(100.0, 1500.0)) {
            val air = Air().apply { weather = Weather(turbulence = amount); reset() }
            var n = 0
            val sum = DoubleArray(3)
            repeat(240 * 1500) {
                air.step(FlightSim.STEP, Vec3(0.0, 0.0, -h), h, 120.0, 14.0)
                sum[0] += air.gust.x * air.gust.x; sum[1] += air.gust.y * air.gust.y; sum[2] += air.gust.z * air.gust.z
                n++
            }
            val rms = sum.map { sqrt(it / n) }
            val ft = h / 0.3048
            val up = if (ft < 1000) 0.1 * amount * 60 * 0.5144 else amount * 7.0
            val along = if (ft < 1000) up / Math.pow(0.177 + 0.000823 * ft, 0.4) else up
            println("$name at %.0f m: gusts %s m/s, should be %.2f along and across, %.2f up".format(h, rms.joinToString { "%.2f".format(it) }, along, up))
            assertEquals(along, rms[0], along * 0.25)
            assertEquals(along, rms[1], along * 0.25)
            assertEquals(up, rms[2], up * 0.15)
        }
    }

    @Test
    fun rainAndThunderNeedCloud() {
        val w = Weather(cover = 0.1)
        assertTrue(w.raining(0.4).cover >= Weather.RAIN_COVER)
        assertTrue(w.thundering(true).cover >= Weather.RAIN_COVER)
        val clear = w.raining(0.4).thundering(true).covered(0.2)
        assertEquals(0.0, clear.rain, 0.0)
        assertFalse(clear.thunder)
        for (k in WeatherKind.entries) {
            val v = k.weather
            assertTrue("$k", (v.rain == 0.0 && !v.thunder) || v.cover >= Weather.RAIN_COVER)
            assertEquals(k, WeatherKind.of(v))
        }
    }

    @Test
    fun stormsStandClearOfTheRunwayAndItsApproach() {
        val worst = (-9000..12000 step 250).maxOf { Storms.nearness(Vec3(it.toDouble(), 0.0, 0.0), Vec3.ZERO) }
        println("nearest a storm comes to the runway's line: %.3f of its middle".format(worst))
        assertTrue(worst < 0.05)
    }

    /** Through the middle of a storm, hands off: thrown about, and still flying. */
    @Test
    fun aStormIsRoughButCanBeFlownThrough() {
        val s = FlightSim(Aircraft.stealthFighter)
        s.air.weather = WeatherKind.STORM.weather.copy(windKt = 0.0)
        val cell = Storms.ALL[0]
        s.place(Vec3(cell.north - 9000, cell.east, -3500.0), Vec3(200.0, 0.0, 0.0), Quat.fromEuler(0.0, 0.05, 0.0), 0.5)
        var most = 1.0; var least = 1.0; var up = 0.0
        repeat(240 * 80) {
            s.step()
            val t = s.telemetry()
            most = max(most, t.loadFactor); least = min(least, t.loadFactor); up = max(up, t.verticalSpeedFpm)
        }
        println("through a storm: %.1f to %.1f g, up to %.0f ft/min; %s".format(least, most, up, s.telemetry().altitudeFt))
        assertFalse(s.crashed)
        assertTrue("should be rough: $least..$most", most - least > 1.0)
        assertTrue("should be carried up", up > 1500)
        assertTrue("shouldn't break the aircraft", most < 9.0)
    }

    /** What the sky does when the setting is changed in flight: the wind comes up over some seconds, not at once. */
    @Test
    fun aChangedWindComesUpGradually() {
        val s = FlightSim(Aircraft.stealthFighter)
        s.reset(StartPoint.AIR_LOW)
        s.air.weather = Weather(windKt = 40.0, windFromDeg = 0.0)
        val before = s.telemetry().calibratedKt
        repeat(24) { s.step() }
        val after = s.telemetry().calibratedKt
        assertTrue("airspeed jumped from $before to $after", abs(after - before) < 3)
        repeat(240 * 20) { s.step() }
        assertTrue(s.telemetry().wind.x < -30)
    }
}

/** Every aircraft taken off, flown and landed in every kind of weather by a script with a phone's controls: stick and throttle, no pedals. */
@RunWith(Parameterized::class)
class WeatherFlyingTest(private val named: AircraftTest.Named, private val kind: WeatherCase) {
    enum class WeatherCase(val weather: Weather) {
        FAIR(WeatherKind.FAIR.weather), CLOUDY(WeatherKind.CLOUDY.weather), RAIN(WeatherKind.RAIN.weather), STORM(WeatherKind.STORM.weather),
        CROSSWIND_LEFT(Weather(windKt = 20.0, windFromDeg = 270.0)), CROSSWIND_RIGHT(Weather(windKt = 20.0, windFromDeg = 90.0)),
        SEVERE(Weather(windKt = 25.0, windFromDeg = 340.0, turbulence = 0.75)),
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0} {1}")
        fun cases(): List<Array<Any>> = Aircraft.all.flatMap { a -> WeatherCase.entries.map { arrayOf<Any>(AircraftTest.Named(a), it) } }
    }

    private val spec = named.spec
    private fun log(what: String) = println("[${spec.name}, $kind] $what")

    private fun FlightSim.fly(seconds: Double, pilot: (Telemetry) -> PilotInput) {
        for (i in 0 until (seconds / FlightSim.STEP).toInt()) {
            if (crashed) return
            if (i % 12 == 0) setInput(pilot(telemetry()))
            step()
        }
    }

    /** Banks towards the runway's middle line, on the way over the ground that leads back to it. */
    private fun steer(t: Telemetry, most: Double = 20.0): Double {
        val track = Math.toDegrees(kotlin.math.atan2(t.velocity.y, max(t.velocity.x, 1.0)))
        val wantTrack = (-t.position.y * 0.04).coerceIn(-15.0, 15.0)
        val bank = ((wantTrack - track) * 2.0).coerceIn(-most, most)
        return ((bank - t.rollDeg) / 20.0).coerceIn(-0.5, 0.5)
    }

    /** On the wheels the stick turns the nose wheel. */
    private fun roll(t: Telemetry): Double {
        val track = Math.toDegrees(kotlin.math.atan2(t.velocity.y, max(t.velocity.x, 1.0)))
        return ((-t.position.y * 0.15).coerceIn(-4.0, 4.0) - track).coerceIn(-6.0, 6.0) / 8.0 - t.rollDeg / 40
    }

    @Test
    fun takesOff() {
        assumeTrue(spec.canTakeOff)
        val s = FlightSim(spec).also { it.air.weather = kind.weather; it.reset(StartPoint.RUNWAY) }
        var off: Telemetry? = null
        var aside = 0.0
        s.fly(90.0) { t ->
            if (off == null) {
                aside = max(aside, abs(t.position.y))
                if (!t.onGround && t.heightAboveGroundM > 8) off = t
            }
            if (t.heightAboveGroundM > 20 && t.gearDown) s.toggleGear()
            val up = if (t.onGround) (if (t.calibratedKt * 0.5144 > spec.rotateSpeedMs) 0.7 else 0.0) else ((9.0 - t.pitchDeg) / 12).coerceIn(-0.5, 0.5)
            PilotInput(throttle = 1.0, pitch = up, roll = if (t.onGround && t.pitchDeg < 3) roll(t) else -t.rollDeg / 25, flaps = FlightSim.startFlaps(spec, StartPoint.RUNWAY))
        }
        val t = s.telemetry()
        log("take-off after %.0f m at %.0f kt, up to %.1f m off the middle; then %.0f ft, %.0f kt".format(off?.position?.x ?: -1.0, off?.calibratedKt ?: 0.0, aside, t.altitudeFt, t.calibratedKt))
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("never left the ground", off != null)
        assertTrue("left the runway's side: $aside m", aside < FlightSim.RUNWAY_WIDTH_M / 2)
        assertTrue("used the whole runway", off!!.position.x < FlightSim.RUNWAY_LENGTH_M)
    }

    @Test
    fun fliesHandsOff() {
        val s = FlightSim(spec).also { it.air.weather = kind.weather; it.reset(if (spec.canTakeOff) StartPoint.AIR_LOW else StartPoint.DROP) }
        val throttle = s.input.throttle
        var most = 1.0; var least = 1.0; var bank = 0.0; var stalls = 0
        val from = s.telemetry()
        s.fly(40.0) { t ->
            most = max(most, t.loadFactor); least = min(least, t.loadFactor); bank = max(bank, abs(t.rollDeg)); if (t.stallWarning) stalls++
            PilotInput(throttle = throttle)
        }
        val t = s.telemetry()
        log("hands off 40 s: %.2f to %.2f g, bank up to %.0f deg, stall warnings %d, %.0f to %.0f ft".format(least, most, bank, stalls, from.altitudeFt, t.altitudeFt))
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("bank reached $bank", bank < 60)
        assertTrue("$least..$most g", most < 1 + 0.8 * (spec.maxLoadFactor - 1) + 1.0 && least > -1.5)
    }

    @Test
    fun lands() {
        assumeTrue(spec.engineKind != EngineKind.ROCKET)
        val s = FlightSim(spec).also { it.air.weather = kind.weather; it.reset(StartPoint.APPROACH) }
        val wheelHeight = spec.gear.maxOf { it.position.z }
        val c = FlightSim.startConditions(spec, StartPoint.APPROACH)
        val base = FlightSim.trimThrottle(spec, c.altM, spec.approachSpeedMs, s.massKg, FlightSim.startFlaps(spec, StartPoint.APPROACH), 1.0, -spec.approachGlideDeg)
        val gain = 0.08 * sqrt(0.6 / spec.maxPitchRate)
        var down: Telemetry? = null
        var aside = 0.0
        // Half the gusts' strength on top of the speed, as pilots do.
        val speed = spec.approachSpeedMs + 8 * kind.weather.turbulence
        s.fly(260.0) { t ->
            if (down == null && t.onGround) down = t
            if (down != null) aside = max(aside, abs(t.position.y))
            // After a bounce of more than a metre and a half, it lands again.
            if (down != null && t.heightAboveGroundM < wheelHeight + 1.5) {
                PilotInput(throttle = 0.0, brakes = t.pitchDeg < 1.5, pitch = -((t.pitchDeg - 1.0) / 8.0).coerceIn(0.0, 0.6), roll = roll(t), flaps = 1.0)
            } else {
                val target = max(0.0, (300 - t.position.x) * tan(spec.approachGlideDeg.rad())) + wheelHeight
                val flare = t.heightAboveGroundM < 12 + wheelHeight
                val want = if (flare) -1.0 else (target - t.altitudeFt * 0.3048) * 0.15 - t.groundKt * 0.5144 * spec.approachGlideDeg.rad()
                val slow = speed - t.calibratedKt * 0.5144
                PilotInput(throttle = if (flare) 0.5 * base else (base + slow * 0.05).coerceIn(0.05, 0.84), pitch = ((want - t.verticalSpeedFpm / 196.85) * gain).coerceIn(-0.8, 0.8),
                    roll = steer(t, if (flare) 5.0 else 20.0), flaps = 1.0)
            }
        }
        val t = s.telemetry()
        val d = down
        if (d != null) log("landed at %.0f m, %.1f m off the middle, %.0f ft/min, %.0f kt, nose %.1f deg off the way it went; rolled to %.0f m, up to %.1f m off".format(
            d.position.x, d.position.y, d.verticalSpeedFpm, d.calibratedKt, d.headingDeg.let { if (it > 180) it - 360 else it } - Math.toDegrees(kotlin.math.atan2(d.velocity.y, d.velocity.x)), t.position.x, aside))
        assertTrue("never touched down: ${t.crashReason}", d != null)
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("stopped at ${t.position.x} m, ${t.groundKt} kt", t.groundKt < 5 && t.position.x in 0.0..FlightSim.RUNWAY_LENGTH_M)
        assertTrue("$aside m off the middle", aside < FlightSim.RUNWAY_WIDTH_M / 2)
    }
}
