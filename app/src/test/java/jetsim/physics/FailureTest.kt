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
import kotlin.math.tan
import kotlin.random.Random

/** Every aircraft with something broken: it must stay flyable, and feel as it should. */
@RunWith(Parameterized::class)
class FailureTest(named: AircraftTest.Named) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun aircraft(): List<Array<Any>> = Aircraft.all.map { arrayOf<Any>(AircraftTest.Named(it)) }
    }

    private val spec = named.spec
    private val rocket = spec.engineKind == EngineKind.ROCKET
    private fun log(what: String) = println("[${spec.name}] $what")
    private fun sim(start: StartPoint) = FlightSim(spec).also { it.air.weather = Weather.STILL; it.reset(start) }

    private fun FlightSim.fly(seconds: Double, pilot: (Telemetry) -> PilotInput) {
        val end = time + seconds
        while (time < end && !crashed) {
            setInput(pilot(telemetry()))
            repeat(6) { step() }
        }
    }

    private fun level(t: Telemetry) = PilotInput(throttle = t.throttle, pitch = ((-t.verticalSpeedFpm / 196.85) * 0.03).coerceIn(-0.4, 0.4), roll = (-t.rollDeg / 20).coerceIn(-0.4, 0.4))

    @Test
    fun enginesArePlacedFromTheLeft() {
        assertEquals(spec.engineCount, spec.engineAt.size)
        assertEquals("not balanced", 0.0, spec.engineAt.sumOf { it.y }, 1e-9)
        assertEquals(spec.engineAt.map { it.y }, spec.engineAt.map { it.y }.sorted())
        log("engines at " + spec.engineAt.joinToString { "%.1f".format(it.y) })
        // Only what is behind the dead engine goes out.
        val out = List(spec.engineCount) { if (it == 0) 0.0 else 1.0 }
        val dark = spec.nozzles.count { spec.running(it, out) == 0.0 }
        assertEquals(if (spec.nozzles.size == spec.engineCount) 1 else 0, dark)
    }

    /** Losing the outer engine at full power swings the nose towards it, and then the rudder holds it. */
    @Test
    fun anEngineOutYawsTheAircraft() {
        assumeTrue(!rocket)
        for ((start, power) in listOf(StartPoint.AIR_LOW to 1.0, StartPoint.HIGH_FAST to 1.0)) {
            val s = sim(start)
            s.fly(15.0) { level(it).copy(throttle = power) }
            val before = s.telemetry()
            s.failEngine(0)
            var swing = 0.0; var bank = 0.0; var slip = 0.0
            s.fly(12.0) { t ->
                swing = max(swing, abs(t.betaDeg)); bank = max(bank, abs(t.rollDeg)); slip = t.betaDeg
                PilotInput(throttle = power)
            }
            val t = s.telemetry()
            var turned = t.headingDeg - before.headingDeg
            if (turned > 180) turned -= 360; if (turned < -180) turned += 360
            log("$start, left engine out: slips up to %.1f deg, %.2f after 12 s; hands off it banks %.0f deg and turns %.0f; rudder %.0f%%; thrust %.0f to %.0f kN".format(
                swing, slip, bank, turned, 100 * t.rudderRad / spec.rudderMax, before.thrustN / 1000, t.thrustN / 1000))
            assertFalse("crashed: ${t.crashReason}", t.crashed)
            assertTrue("nothing to feel", swing > 0.1)
            assertTrue("$swing degrees of slip", swing < 14)
            assertTrue("still slipping $slip", abs(slip) < 3)
            assertTrue("banked $bank with nobody touching it", bank < 45)
            assertEquals("thrust", (spec.engineCount - 1.0) / spec.engineCount, t.thrustN / before.thrustN, 0.12)
        }
    }

    /** Banks towards the runway's middle line. */
    private fun steer(t: Telemetry, most: Double): Double {
        val track = Math.toDegrees(kotlin.math.atan2(t.velocity.y, max(t.velocity.x, 1.0)))
        val bank = (((-t.position.y * 0.04).coerceIn(-15.0, 15.0) - track) * 2.0).coerceIn(-most, most)
        return ((bank - t.rollDeg) / 20.0).coerceIn(-0.5, 0.5)
    }

    /** One of the Mach 3 jet's two engines can't lift it, and its rudder can't hold the other at that speed: it must stop. */
    @Test
    fun stopsWhenAnEngineFailsOnTheRunway() {
        assumeTrue(!rocket)
        val s = sim(StartPoint.RUNWAY)
        var failed = 0.0
        var aside = 0.0
        s.fly(120.0) { t ->
            if (failed == 0.0 && t.calibratedKt * 0.5144 > spec.rotateSpeedMs - 15) { failed = t.timeS; s.failEngine(spec.engineCount - 1) }
            aside = max(aside, abs(t.position.y))
            // A second and a half to notice.
            val stop = failed > 0 && t.timeS > failed + 1.5
            val head = if (t.headingDeg > 180) t.headingDeg - 360 else t.headingDeg
            PilotInput(throttle = if (stop) 0.0 else 1.0, brakes = stop, flaps = 0.5, roll = (-t.position.y * 0.02 - head * 0.08).coerceIn(-0.3, 0.3))
        }
        val t = s.telemetry()
        log("right engine out at %.0f kt, stopped at %.0f m, up to %.0f m off the middle".format((spec.rotateSpeedMs - 15) * 1.944, t.position.x, aside))
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("$aside m off the middle", aside < FlightSim.RUNWAY_WIDTH_M / 2)
        assertTrue("ran off the end", t.position.x < FlightSim.RUNWAY_LENGTH_M && t.groundKt < 5)
    }

    /** It must be possible to go on with the take-off. */
    @Test
    fun anEngineFailsAtTakeOff() {
        assumeTrue(!rocket && spec.id != "m3r")
        val s = sim(StartPoint.RUNWAY)
        var power = 1.0
        var aside = 0.0
        var failed = false
        var leastPower = 1.0
        s.fly(120.0) { t ->
            if (!failed && t.onGround && t.calibratedKt * 0.5144 > spec.rotateSpeedMs - 8) { failed = true; s.failEngine(spec.engineCount - 1) }
            if (t.onGround) aside = max(aside, abs(t.position.y))
            if (!t.onGround && t.heightAboveGroundM > 60 && t.gearDown) s.toggleGear()
            // Past what the rudder can hold, the only cure is less power on the other side.
            if (failed && abs(t.rudderRad) > 0.97 * spec.rudderMax) power = max(0.8, power - 0.03)
            leastPower = minOf(leastPower, power)
            val rotate = t.calibratedKt * 0.5144 > spec.rotateSpeedMs + 5
            val head = if (t.headingDeg > 180) t.headingDeg - 360 else t.headingDeg
            // On the ground a pilot steers for the middle; from the pull on, keeps the wings level.
            val steer = if (!rotate) (-t.position.y * 0.02 - head * 0.08).coerceIn(-0.3, 0.3) else steer(t, if (t.onGround) 3.0 else 10.0)
            PilotInput(throttle = power, flaps = if (spec.hasFlaps) 0.5 else 0.0, roll = steer,
                pitch = if (!rotate) 0.0 else ((spec.climbPitchDeg * 0.8 - t.pitchDeg) / 8 * kotlin.math.sqrt(0.6 / spec.maxPitchRate)).coerceIn(-1.0, 1.0))
        }
        val t = s.telemetry()
        log("right engine out at take-off, power down to %.0f%%: up to %.0f m off the middle, after 2 minutes %.0f ft up at %.0f kt, %.0f ft/min".format(100 * leastPower, aside, t.altitudeFt, t.calibratedKt, t.verticalSpeedFpm))
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("$aside m off the middle", aside < FlightSim.RUNWAY_WIDTH_M / 2)
        assertTrue("only ${t.altitudeFt} ft", t.altitudeFt > 700)
    }

    /** Lands with what [broken] breaks, and says how it went. */
    private fun land(what: String, broken: (FlightSim) -> Unit): Telemetry {
        val s = sim(StartPoint.APPROACH)
        if (rocket) s.reset(StartPoint.APPROACH)
        broken(s)
        val wheel = spec.gear.maxOf { it.position.z }
        val c = FlightSim.startConditions(spec, StartPoint.APPROACH)
        val base = FlightSim.trimThrottle(spec, c.altM, spec.approachSpeedMs, s.massKg, FlightSim.startFlaps(spec, StartPoint.APPROACH), 1.0, -spec.approachGlideDeg)
        val gain = 0.08 * kotlin.math.sqrt(0.6 / spec.maxPitchRate)
        var down: Telemetry? = null
        s.fly(260.0) { t ->
            if (down == null && t.onGround) down = t
            if (down != null) PilotInput(throttle = 0.0, brakes = t.pitchDeg < 1.5, pitch = if (t.gearPosition < 1) 0.0 else -((t.pitchDeg - 1.0) / 8.0).coerceIn(0.0, 0.6), roll = (-t.rollDeg / 20).coerceIn(-0.4, 0.4), flaps = 1.0)
            else {
                val target = max(0.0, (300 - t.position.x) * tan(spec.approachGlideDeg.rad())) + wheel
                val flare = t.heightAboveGroundM < 12 + wheel
                val want = if (flare) -0.8 else (target - t.altitudeFt * 0.3048) * 0.15 - t.groundKt * 0.5144 * spec.approachGlideDeg.rad()
                val slow = spec.approachSpeedMs - t.calibratedKt * 0.5144
                PilotInput(throttle = if (flare) 0.5 * base else (base + slow * 0.05).coerceIn(0.05, 0.84), pitch = ((want - t.verticalSpeedFpm / 196.85) * gain).coerceIn(-0.8, 0.8),
                    roll = steer(t, if (flare) 5.0 else 20.0), flaps = 1.0)
            }
        }
        val t = s.telemetry()
        log("$what: " + (down?.let { "down at %.0f m, %.1f m off the middle, %.0f ft/min, %.0f kt; ".format(it.position.x, it.position.y, it.verticalSpeedFpm, it.calibratedKt) } ?: "never down; ") +
            (if (t.crashed) "CRASHED: ${t.crashReason}" else "stopped at %.0f m, %.0f kt".format(t.position.x, t.groundKt)))
        return t
    }

    @Test
    fun landsWithAnEngineOut() {
        assumeTrue(!rocket)
        assertFalse(land("landing, one engine out") { it.failEngine(0) }.crashed)
    }

    /** Without wheels it slides to a stop, if it is put down gently. */
    @Test
    fun landsOnItsBelly() {
        assumeTrue(!rocket)
        val t = land("landing, wheels up") { it.toggleGear(); it.fly(20.0) { t -> level(t) }; it.fail(FailureKind.GEAR); it.toggleGear() }
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertEquals(0.0, t.gearPosition, 0.0)
        assertTrue(t.gearDown && t.groundKt < 5)
    }

    @Test
    fun jammedThingsStayWhereTheyWere() {
        val s = sim(StartPoint.AIR_LOW)
        s.fail(FailureKind.FLAPS); s.fail(FailureKind.GEAR); s.fail(FailureKind.AIR_DATA)
        s.toggleGear()
        s.fly(20.0) { level(it).copy(flaps = 1.0, throttle = 0.3) }
        var t = s.telemetry()
        assertEquals(0.0, t.flapPosition, 0.0); assertEquals(0.0, t.gearPosition, 0.0)
        assertTrue(t.failures.gear && t.failures.flaps && t.failures.airData)
        s.mend()
        s.fly(20.0) { level(it).copy(flaps = 1.0, throttle = 0.3) }
        t = s.telemetry()
        assertEquals("the wheels don't come down once mended", 1.0, t.gearPosition, 0.0)
        assertFalse(t.failures.any)
        s.fail(FailureKind.GEAR); s.reset(StartPoint.AIR_LOW)
        assertFalse("a new flight begins broken", s.failures.any)
    }

    @Test
    fun allEnginesOutIsAGlider() {
        val s = sim(spec.starts.first { it == StartPoint.HIGH_FAST })
        repeat(spec.engineCount + 2) { s.fail(FailureKind.ENGINE, Random(it)) }
        s.fly(8.0) { level(it).copy(throttle = 1.0) }
        var t = s.telemetry()
        assertEquals(0.0, t.thrustN, 0.0); assertEquals(0.0, t.afterburner, 0.0)
        assertTrue(t.flameout)
        s.mend(FailureKind.ENGINE)
        s.fly(12.0) { level(it).copy(throttle = 1.0) }
        t = s.telemetry()
        assertTrue("doesn't start again", rocket || t.thrustN > 1000)
        assertTrue("still counted as broken", t.engines.isEmpty())
    }

    /** Once a flight, and never what wouldn't be noticed. */
    @Test
    fun theSurpriseComesOnce() {
        val seen = HashMap<FailureKind, Int>()
        for (seed in 0 until 40) {
            val s = sim(StartPoint.AIR_LOW.takeIf { it in spec.starts } ?: StartPoint.HIGH_FAST)
            s.fly(2.0) { level(it) }
            val surprise = Surprise(Random(seed))
            var at = 0.0
            for (k in 0 until 400) {
                surprise.step(1.0, s)
                if (s.failures.any && at == 0.0) at = k + 1.0
            }
            val f = s.failures
            assertTrue("at $at", at in Surprise.EARLIEST_S..Surprise.LATEST_S + 1)
            assertEquals("more than one thing", 1, f.engines.size + (if (f.gear) 1 else 0) + (if (f.flaps) 1 else 0) + (if (f.airData) 1 else 0))
            seen.merge(if (f.gear) FailureKind.GEAR else if (f.flaps) FailureKind.FLAPS else if (f.airData) FailureKind.AIR_DATA else FailureKind.ENGINE, 1, Int::plus)
        }
        log("40 surprises: $seen")
        assertEquals(spec.hasFlaps, FailureKind.FLAPS in seen)
        assertEquals("an engine with no fuel", sim(StartPoint.HIGH_FAST).fuelKg > 0, FailureKind.ENGINE in seen)
        assertTrue(FailureKind.GEAR in seen && FailureKind.AIR_DATA in seen)
        val parked = sim(spec.starts.first())
        val surprise = Surprise(Random(1))
        if (!rocket) { repeat(400) { surprise.step(1.0, parked) }; assertFalse("it broke on the runway", parked.failures.any) }
    }
}
