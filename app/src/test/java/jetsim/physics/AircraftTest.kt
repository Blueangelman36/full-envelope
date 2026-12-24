package jetsim.physics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The same handling checks for every aircraft, each flown with scripted inputs. Every test
 * prints what it measured, so the CI log shows how each one actually flew. Checks that
 * don't apply (a take-off for the rocket plane) are skipped.
 */
@RunWith(Parameterized::class)
class AircraftTest(named: Named) {
    private val spec = named.spec

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun aircraft(): List<Array<Any>> = Aircraft.all.map { arrayOf<Any>(Named(it)) }

        /** Top speed in level flight at the "high and fast" height, full throttle: expected Mach range. */
        val topMach = mapOf(
            "asf" to 1.7..2.6,
            "swb" to 1.05..1.6,
            "fwb" to 0.84..1.0,
            "m3r" to 2.95..3.6,
            "m3b" to 2.85..3.3,
            "hb" to 0.80..0.96,
        )

        /** The same at 1,500 ft: the fighter and the subsonic aircraft, whose real figures are known. */
        val lowMach = mapOf("asf" to 1.12..1.30, "fwb" to 0.75..0.90, "hb" to 0.75..0.87)
    }

    /** Wraps a spec so the test names read "takesOff[Heavy bomber]". */
    class Named(val spec: AircraftSpec) {
        override fun toString() = spec.name
    }

    private fun sim(start: StartPoint) = FlightSim(spec).also { it.reset(start) }

    private fun FlightSim.fly(seconds: Double, pilot: (Telemetry) -> PilotInput) {
        val steps = (seconds / FlightSim.STEP).toInt()
        for (i in 0 until steps) {
            if (crashed) return
            if (i % 12 == 0) setInput(pilot(telemetry()))
            step()
        }
    }

    private fun Telemetry.summary() =
        "t=%.1fs alt=%.0fft agl=%.0fm cas=%.0fkt M%.2f vs=%.0ffpm pitch=%.1f roll=%.1f hdg=%.1f aoa=%.1f nz=%.2f fuel=%.0fkg sweep=%.2f thrust=%.0fkN x=%.0f ground=%s crashed=%s %s"
            .format(timeS, altitudeFt, heightAboveGroundM, calibratedKt, mach, verticalSpeedFpm, pitchDeg, rollDeg, headingDeg, alphaDeg,
                loadFactor, fuelKg, wingSweep, thrustN / 1000, position.x, onGround, crashed, crashReason)

    private fun log(what: String, t: Telemetry, extra: String = "") = println("[${spec.name}] $what: $extra ${t.summary()}")

    /** A stick input that holds [target] pitch attitude, scaled to how fast this aircraft pitches. */
    private fun holdPitch(t: Telemetry, target: Double) =
        ((target - t.pitchDeg) / 8.0 * sqrt(0.6 / spec.maxPitchRate)).coerceIn(-1.0, 1.0)

    private fun holdWings(t: Telemetry) = (-t.rollDeg / 20.0).coerceIn(-0.4, 0.4)

    private fun altitudeHold(t: Telemetry, targetFt: Double) =
        ((-t.verticalSpeedFpm / 2000.0 - (t.altitudeFt - targetFt) / 20000.0) * sqrt(0.6 / spec.maxPitchRate)).coerceIn(-0.5, 0.5)

    @Test
    fun sitsStillOnTheRunway() {
        assumeTrue(spec.canTakeOff)
        val s = sim(StartPoint.RUNWAY)
        s.fly(20.0) { PilotInput(throttle = 0.0, brakes = true) }
        val t = s.telemetry()
        log("rest", t)
        assertFalse(t.crashReason, t.crashed)
        assertTrue("should be on its wheels", t.onGround)
        assertTrue("should not roll with brakes on, ground speed ${t.groundKt} kt", t.groundKt < 0.5)
        assertTrue("should sit level, pitch ${t.pitchDeg}", abs(t.pitchDeg) < 2.5)
        assertTrue("should sit level, roll ${t.rollDeg}", abs(t.rollDeg) < 0.5)
    }

    /** The centre of gravity against the wheels: a tricycle jet carries about a tenth of its weight on the nose wheel. */
    @Test
    fun wheelsShareTheWeightAsTheyShould() {
        val front = spec.gear.first().position.x
        val rear = spec.gear.first { !it.steerable }.position.x
        val share = -rear / (front - rear)
        val tail = spec.structurePoints.filter { it.x < rear - 1 }.minOf { Math.toDegrees(kotlin.math.atan2(spec.gear.maxOf { g -> g.position.z } - it.z, rear - it.x)) }
        println("[${spec.name}] wheelbase %.1f m, track %.2f m, %.0f%% on the front, tail strikes at %.1f degrees".format(front - rear, 2 * spec.gear.last { it.position.x == rear }.position.y, share * 100, tail))
        val expected = when (spec.id) { "hb" -> 0.45..0.62; "rp" -> 0.30..0.45; else -> 0.08..0.16 }
        assertTrue("share on the front $share", share in expected)
        if (spec.canTakeOff) assertTrue("the tail would strike at $tail degrees", tail > spec.climbPitchDeg)
    }

    @Test
    fun takesOff() {
        assumeTrue(spec.canTakeOff)
        val s = sim(StartPoint.RUNWAY)
        var liftOff = -1.0
        var liftOffDistance = 0.0
        var airborne = false
        s.fly(75.0) { t ->
            if (liftOff < 0 && !t.onGround && t.heightAboveGroundM > 5) {
                liftOff = t.timeS
                liftOffDistance = t.position.x - 150.0
                airborne = true
            }
            val rotate = t.calibratedKt * 0.5144 >= spec.rotateSpeedMs || airborne
            val pitch = if (rotate) holdPitch(t, spec.climbPitchDeg) else 0.0
            // Gear and flaps up once climbing away.
            if (airborne && t.gearDown && t.heightAboveGroundM > 60) s.toggleGear()
            PilotInput(throttle = 1.0, pitch = pitch, roll = if (airborne) holdWings(t) else 0.0, flaps = if (t.heightAboveGroundM > 150) 0.0 else 0.5)
        }
        val t = s.telemetry()
        log("take-off", t, "lift-off at %.1f s after %.0f m;".format(liftOff, liftOffDistance))
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("should have lifted off", liftOff > 0)
        assertTrue("lift-off should use less than the 3000 m runway, used $liftOffDistance", liftOffDistance < 2800)
        assertTrue("should be climbing away, altitude ${t.altitudeFt} ft", t.altitudeFt > 400 && t.verticalSpeedFpm > 500)
        assertTrue("should stay on the runway heading, ${t.headingDeg}", t.headingDeg < 5 || t.headingDeg > 355)
    }

    @Test
    fun handsOffFlightStaysUnderControl() {
        assumeTrue(spec.engineKind == EngineKind.JET)
        val s = sim(StartPoint.AIR_LOW)
        val start = s.telemetry()
        val throttle = s.input.throttle
        s.fly(60.0) { PilotInput(throttle = throttle) }
        val t = s.telemetry()
        log("hands off", t, "start pitch %.1f throttle %.2f; end".format(start.pitchDeg, throttle))
        assertFalse(t.crashed)
        assertTrue("wings should stay level, roll ${t.rollDeg}", abs(t.rollDeg) < 10)
        assertTrue("attitude should hold, pitch ${start.pitchDeg} -> ${t.pitchDeg}", abs(t.pitchDeg - start.pitchDeg) < 10)
        assertTrue("altitude should not run away: ${start.altitudeFt} -> ${t.altitudeFt}", abs(t.altitudeFt - start.altitudeFt) < 5000)
        assertTrue("the start throttle should hold the speed roughly: ${start.calibratedKt} -> ${t.calibratedKt}",
            abs(t.calibratedKt - start.calibratedKt) < 0.25 * start.calibratedKt)
    }

    @Test
    fun stickRightRollsRight() {
        val start = if (spec.engineKind == EngineKind.ROCKET) StartPoint.DROP else StartPoint.AIR_LOW
        val s = sim(start)
        val throttle = s.input.throttle
        // Add up the roll in small steps, so a roll past 180 degrees still counts.
        var rolled = 0.0
        var last = s.telemetry().rollDeg
        s.fly(2.0) { t ->
            rolled += wrapPi((t.rollDeg - last).rad()).deg()
            last = t.rollDeg
            PilotInput(throttle = throttle, roll = 1.0)
        }
        val t = s.telemetry()
        rolled += wrapPi((t.rollDeg - last).rad()).deg()
        val expected = Math.toDegrees(spec.maxRollRate) * 2.0 * 0.4
        log("roll", t, "rolled %.0f deg, expected more than %.0f;".format(rolled, expected))
        assertTrue("two seconds of full right stick should roll right more than $expected, rolled $rolled", rolled > expected)
        val before = t.rollDeg
        s.fly(3.0) { PilotInput(throttle = throttle) }
        val after = s.telemetry().rollDeg
        println("[${spec.name}] roll after release: $before -> $after")
        assertTrue("roll should stop with the stick centred ($before -> $after)", abs(wrapPi((after - before).rad())).deg() < 45)
    }

    @Test
    fun pullingRaisesTheNoseWithinTheGLimit() {
        val s = sim(StartPoint.AIR_LOW)
        if (spec.engineKind == EngineKind.ROCKET) {
            // Gliding just after the drop it can't pull much: try it at Mach 2, 30,000 ft.
            s.place(Vec3(0.0, 0.0, -9144.0), Vec3(600.0, 0.0, 0.0), Quat.fromEuler(0.0, 2.0.rad(), 0.0), 0.0)
        }
        val throttle = s.input.throttle
        val pitch0 = s.telemetry().pitchDeg
        var maxG = 0.0
        // The rocket plane is heavy in pitch for its size and needs longer to reach its g.
        s.fly(if (spec.engineKind == EngineKind.ROCKET) 6.0 else 4.0) { t ->
            maxG = max(maxG, t.loadFactor)
            PilotInput(throttle = throttle, pitch = 1.0)
        }
        val t = s.telemetry()
        log("pull", t, "max %.2f g (limit %.1f);".format(maxG, spec.maxLoadFactor))
        assertTrue("nose should come up, pitch $pitch0 -> ${t.pitchDeg}", t.pitchDeg > pitch0 + 5)
        assertTrue("load factor should reach well over 1 g, got $maxG", maxG > 1 + 0.44 * (spec.maxLoadFactor - 1))
        assertTrue("load factor should stay near the ${spec.maxLoadFactor} g limit, got $maxG", maxG < 1.17 * spec.maxLoadFactor)
    }

    @Test
    fun topSpeed() {
        val range = topMach[spec.id]
        assumeTrue(range != null)
        val s = sim(StartPoint.HIGH_FAST)
        val targetFt = spec.cruiseAltM * 3.28084
        val trace = StringBuilder()
        s.fly(240.0) { t ->
            if ((t.timeS * 240).toInt() % (30 * 240) == 0) trace.append("    ").append(t.summary()).append('\n')
            PilotInput(throttle = 1.0, pitch = altitudeHold(t, targetFt), roll = holdWings(t))
        }
        val t = s.telemetry()
        log("top speed", t, "expected Mach $range;")
        print(trace)
        assertFalse(t.crashed)
        assertTrue("top speed at ${targetFt.toInt()} ft should be in Mach $range, got ${t.mach}", t.mach in range!!)
        assertTrue("should have held the height: ${t.altitudeFt} ft", abs(t.altitudeFt - targetFt) < 3000)
    }

    /** Near the ground the air is thick, and hot by the time it reaches the engine. */
    @Test
    fun topSpeedLowDown() {
        val range = lowMach[spec.id]
        assumeTrue(range != null)
        val s = sim(StartPoint.AIR_LOW)
        s.place(Vec3(-60000.0, 0.0, -457.0), Vec3(240.0, 0.0, 0.0), Quat.fromEuler(0.0, 0.03, 0.0), 1.0)
        s.fly(120.0) { t -> PilotInput(throttle = 1.0, pitch = altitudeHold(t, 1500.0), roll = holdWings(t)) }
        val t = s.telemetry()
        log("top speed at 1,500 ft", t, "expected Mach $range;")
        assertFalse(t.crashReason, t.crashed)
        assertTrue("Mach ${t.mach}", t.mach in range!!)
    }

    @Test
    fun landsFromTheApproach() {
        val s = sim(StartPoint.APPROACH)
        val glider = spec.engineKind == EngineKind.ROCKET
        val glide = spec.approachGlideDeg
        // The same aim point the start uses; a powered jet aims 300 m past the threshold.
        val aim = if (glide > 6.0) -1800.0 else 300.0
        val wheelHeight = spec.gear.maxOf { it.position.z }
        val flareHeight = if (glider) 200.0 else 12.0
        val trace = StringBuilder()
        var nextTrace = 0.0
        val c = FlightSim.startConditions(spec, StartPoint.APPROACH)
        val baseThrottle = FlightSim.trimThrottle(spec, c.altM, spec.approachSpeedMs, s.massKg, FlightSim.startFlaps(spec, StartPoint.APPROACH), 1.0, -glide)
        val pitchGain = 0.08 * sqrt(0.6 / spec.maxPitchRate)
        var touchdownSink = 0.0
        var touched = false
        var minSpeed = 1e9
        s.fly(260.0) { t ->
            if (!touched && t.onGround) {
                touched = true
                touchdownSink = t.verticalSpeedFpm
            }
            if (t.timeS >= nextTrace) {
                trace.append("    ").append(t.summary()).append('\n')
                nextTrace += if (touched) 20.0 else 8.0
            }
            if (touched) {
                // Lower the nose gently (a push is a negative stick), then brake once the nose wheel is down.
                val noseUp = ((t.pitchDeg - 1.0) / 8.0).coerceIn(0.0, 0.6)
                PilotInput(throttle = 0.0, brakes = t.pitchDeg < 1.5 && t.groundKt < spec.approachSpeedMs * 1.94, pitch = -noseUp, flaps = 1.0)
            } else {
                minSpeed = minOf(minSpeed, t.calibratedKt)
                // Follow the glide path to the aim point, then flare.
                val distance = aim - t.position.x
                val targetAlt = max(0.0, distance * tan(glide.rad())) + wheelHeight
                // Height above the runway (at sea level), not above the hills under the approach.
                val altErr = targetAlt - t.altitudeFt * 0.3048
                val flare = t.heightAboveGroundM < flareHeight + wheelHeight
                val pathSink = spec.approachSpeedMs * glide.rad()
                val slow = max(0.0, spec.approachSpeedMs - 12.0 - t.calibratedKt * 0.5144)
                val wantVs = when {
                    // A glider can't add power: when slow it trades height for speed.
                    !flare && glider -> altErr * 0.15 - pathSink - slow * 1.5
                    !flare -> altErr * 0.15 - pathSink
                    glider -> -max(1.0, (t.heightAboveGroundM - wheelHeight) * pathSink / flareHeight)
                    else -> -1.0
                }
                val vs = t.verticalSpeedFpm / 196.85
                val pitch = if (glider) {
                    // Steep and fast: fly the flight-path angle that gives the wanted sink.
                    val speed = max(t.trueKt * 0.5144, 30.0)
                    val gamma = Math.toDegrees(kotlin.math.asin((wantVs / speed).coerceIn(-0.9, 0.3)))
                    holdPitch(t, gamma + t.alphaDeg).coerceIn(-0.8, 0.8)
                } else ((wantVs - vs) * pitchGain).coerceIn(-0.8, 0.8)
                val speedErr = spec.approachSpeedMs - t.calibratedKt * 0.5144
                val throttle = if (glider) 0.0 else (baseThrottle + speedErr * 0.05).coerceIn(0.05, 0.84)
                PilotInput(
                    throttle = if (flare && !glider) 0.2 * baseThrottle / 0.4 else throttle,
                    pitch = pitch, roll = holdWings(t), flaps = 1.0,
                    speedBrake = glider && !flare && speedErr < -5.0,
                )
            }
        }
        val t = s.telemetry()
        log("landing", t, "touched down at %.0f fpm, slowest %.0f kt in the air;".format(touchdownSink, minSpeed))
        print(trace)
        assertTrue("should have touched down", touched)
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("should stop, ground speed ${t.groundKt} kt", t.groundKt < 5)
        if (glider) {
            assertTrue("should stop on the airfield, at ${t.position.x} m", t.position.x in -3000.0..FlightSim.RUNWAY_LENGTH_M)
        } else {
            assertTrue("should stop on the runway, at ${t.position.x} m", t.position.x in 0.0..FlightSim.RUNWAY_LENGTH_M)
        }
        assertTrue("should stay near the centreline, ${t.position.y} m", abs(t.position.y) < 60)
        assertTrue("touchdown should be gentle, $touchdownSink fpm", touchdownSink > -700)
    }

    // ---- One aircraft each ----------------------------------------------------------------

    @Test
    fun rocketPlaneSpeedRun() {
        assumeTrue(spec.engineKind == EngineKind.ROCKET)
        val s = sim(StartPoint.DROP)
        var maxMach = 0.0
        var burnout = -1.0
        s.fly(160.0) { t ->
            maxMach = max(maxMach, t.mach)
            if (burnout < 0 && t.fuelKg <= 0.0) burnout = t.timeS
            // Climb at 10 degrees to about 100,000 ft, then level off.
            val target = if (t.altitudeFt < 95000) 10.0 else 0.0
            PilotInput(throttle = 1.0, pitch = if (t.altitudeFt < 95000) holdPitch(t, target) else altitudeHold(t, 100000.0), roll = holdWings(t))
        }
        val t = s.telemetry()
        log("speed run", t, "max Mach %.2f, burnout at %.0f s;".format(maxMach, burnout))
        assertFalse(t.crashed)
        assertTrue("the rocket should burn for 60-100 s, burned out at $burnout", burnout in 60.0..100.0)
        assertTrue("should pass Mach 4.5, got $maxMach", maxMach > 4.5)
        assertTrue("should stay under Mach 8, got $maxMach", maxMach < 8.0)
    }

    @Test
    fun rocketPlaneAltitudeRun() {
        assumeTrue(spec.engineKind == EngineKind.ROCKET)
        val s = sim(StartPoint.DROP)
        var maxAlt = 0.0
        var rcsSeen = false
        s.fly(300.0) { t ->
            maxAlt = max(maxAlt, t.altitudeFt)
            rcsSeen = rcsSeen || t.reactionControl
            // Pull up to 45 degrees and hold it while the rocket burns; then hands off.
            PilotInput(throttle = 1.0, pitch = if (t.fuelKg > 0) holdPitch(t, 45.0) else 0.0, roll = holdWings(t))
        }
        val t = s.telemetry()
        log("altitude run", t, "peak %.0f ft, reaction control used: %s;".format(maxAlt, rcsSeen))
        assertTrue("should climb above 250,000 ft, got $maxAlt", maxAlt > 250000)
        assertTrue("should not reach orbit-like heights, got $maxAlt", maxAlt < 600000)
        assertTrue("the reaction controls should take over up there", rcsSeen)
        assertTrue(t.position.isFinite())
    }

    @Test
    fun reactionControlsTurnTheNoseInSpace() {
        assumeTrue(spec.reactionControl != null)
        val s = FlightSim(spec)
        s.place(Vec3(0.0, 0.0, -90000.0), Vec3(1200.0, 0.0, 0.0), Quat.IDENTITY, 0.0)
        val p0 = s.telemetry().pitchDeg
        s.fly(3.0) { PilotInput(pitch = 1.0) }
        val p1 = s.telemetry().pitchDeg
        s.fly(4.0) { PilotInput() }
        val p2 = s.telemetry().pitchDeg
        s.fly(2.0) { PilotInput() }
        val p3 = s.telemetry().pitchDeg
        println("[${spec.name}] reaction control at 90 km: pitch $p0 -> $p1 (stick back 3 s), then $p2 -> $p3 (centred)")
        assertTrue("the nose should come up in a vacuum, $p0 -> $p1", p1 > p0 + 8)
        assertTrue("and stop when the stick is centred, $p2 -> $p3", abs(p3 - p2) < 3)
    }

    @Test
    fun rocketPlaneSurvivesReEntry() {
        assumeTrue(spec.engineKind == EngineKind.ROCKET)
        val s = sim(StartPoint.HIGH_FAST)
        var maxG = 0.0
        var maxMach = 0.0
        s.fly(240.0) { t ->
            maxG = max(maxG, t.loadFactor)
            maxMach = max(maxMach, t.mach)
            // Nose high (about 20 degrees angle of attack) coming down, until level, then hold level.
            val pullOut = t.verticalSpeedFpm < -2000
            val pitch = if (pullOut) ((20.0 - t.alphaDeg) / 10.0).coerceIn(-1.0, 1.0) else altitudeHold(t, t.altitudeFt)
            PilotInput(pitch = pitch, roll = holdWings(t))
        }
        val t = s.telemetry()
        log("re-entry", t, "max %.1f g, max Mach %.1f;".format(maxG, maxMach))
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue(t.position.isFinite())
        assertTrue("should pull out well above the ground: ${t.altitudeFt} ft", t.altitudeFt > 20000)
    }

    @Test
    fun wingsSweepBackAsSpeedRises() {
        assumeTrue(spec.sweep != null)
        val s = sim(StartPoint.AIR_LOW)
        val slow = s.telemetry().wingSweep
        s.fly(90.0) { t -> PilotInput(throttle = 1.0, pitch = altitudeHold(t, 10000.0), roll = holdWings(t)) }
        val fast = s.telemetry()
        if (spec.sweep!!.foldingTips) {
            // Folding wingtips: flat to take off, part way down near Mach 1, all the way at the Mach 3 start.
            val cruise = sim(StartPoint.HIGH_FAST).telemetry().wingSweep * 65
            println("[${spec.name}] tips down %.0f deg at the 10,000 ft start, %.0f at Mach %.2f, %.0f in the Mach 3 cruise".format(slow * 65, fast.wingSweep * 65, fast.mach, cruise))
            assertEquals("tips near Mach 1.1", 25.0, fast.wingSweep * 65, 3.0)
            assertEquals("tips at Mach 3", 65.0, cruise, 0.5)
            assertEquals("tips on the runway", 0.0, sim(StartPoint.RUNWAY).telemetry().wingSweep, 0.0)
            return
        }
        val approach = sim(StartPoint.APPROACH).telemetry().wingSweep
        println("[${spec.name}] sweep %.2f at the 10,000 ft start, %.2f at Mach %.2f, %.2f on approach".format(slow, fast.wingSweep, fast.mach, approach))
        assertTrue("wings should sweep back past Mach 0.9, at ${fast.wingSweep} (Mach ${fast.mach})", fast.mach < 0.9 || fast.wingSweep > 0.8)
        assertTrue("wings should be forward on the approach, at $approach", approach == 0.0)
    }
}
