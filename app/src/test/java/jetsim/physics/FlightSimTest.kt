package jetsim.physics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Handling checks. Each flies the simulator with scripted inputs and prints what
 * happened, so a CI log shows how the aircraft actually behaved.
 */
class FlightSimTest {
    private fun sim(start: StartPoint) = FlightSim(Aircraft.stealthFighter).also { it.reset(start) }

    private fun FlightSim.fly(seconds: Double, pilot: (Telemetry) -> PilotInput) {
        val steps = (seconds / FlightSim.STEP).toInt()
        for (i in 0 until steps) {
            if (crashed) return
            if (i % 12 == 0) setInput(pilot(telemetry()))
            step()
        }
    }

    private fun Telemetry.summary() =
        "t=%.1fs alt=%.0fft cas=%.0fkt M%.2f vs=%.0ffpm pitch=%.1f roll=%.1f hdg=%.1f aoa=%.1f nz=%.2f fuel=%.0fkg ground=%s crashed=%s %s"
            .format(timeS, altitudeFt, calibratedKt, mach, verticalSpeedFpm, pitchDeg, rollDeg, headingDeg, alphaDeg, loadFactor, fuelKg, onGround, crashed, crashReason)

    @Test
    fun sitsStillOnTheRunway() {
        val s = sim(StartPoint.RUNWAY)
        s.fly(20.0) { PilotInput(throttle = 0.0, brakes = true) }
        val t = s.telemetry()
        println("rest: ${t.summary()}")
        assertFalse(t.crashed)
        assertTrue("should be on its wheels", t.onGround)
        assertTrue("should not roll with brakes on, ground speed ${t.groundKt} kt", t.groundKt < 0.5)
        assertTrue("should sit level, pitch ${t.pitchDeg}", abs(t.pitchDeg) < 2.0)
        assertTrue("should sit level, roll ${t.rollDeg}", abs(t.rollDeg) < 0.5)
        assertTrue("struts should hold the aircraft up, cg at ${t.heightAboveGroundM} m", t.heightAboveGroundM in 1.75..2.0)
    }

    @Test
    fun takesOffWithAfterburner() {
        val s = sim(StartPoint.RUNWAY)
        var liftOff = -1.0
        var liftOffDistance = 0.0
        s.fly(60.0) { t ->
            if (liftOff < 0 && !t.onGround && t.heightAboveGroundM > 5) {
                liftOff = t.timeS
                liftOffDistance = t.position.x - 150.0
            }
            val pitch = if (t.calibratedKt * 0.5144 < Aircraft.stealthFighter.rotateSpeedMs) 0.0
            else ((12.0 - t.pitchDeg) / 8.0).coerceIn(-1.0, 1.0)
            PilotInput(throttle = 1.0, pitch = pitch)
        }
        val t = s.telemetry()
        println("take-off: lift-off at ${"%.1f".format(liftOff)} s after ${"%.0f".format(liftOffDistance)} m; ${t.summary()}")
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("should have lifted off", liftOff > 0)
        assertTrue("lift-off should use less than the 3000 m runway, used $liftOffDistance", liftOffDistance < 2800)
        assertTrue("should be climbing away, altitude ${t.altitudeFt} ft", t.altitudeFt > 1500)
        assertTrue("should stay on the runway heading, ${t.headingDeg}", t.headingDeg < 5 || t.headingDeg > 355)
    }

    @Test
    fun handsOffFlightStaysUnderControl() {
        val s = sim(StartPoint.AIR_LOW)
        val start = s.telemetry()
        s.fly(60.0) { PilotInput(throttle = 0.45) }
        val t = s.telemetry()
        println("hands off: start ${start.summary()}\n           end   ${t.summary()}")
        assertFalse(t.crashed)
        assertTrue("wings should stay level, roll ${t.rollDeg}", abs(t.rollDeg) < 10)
        assertTrue("attitude should hold, pitch ${t.pitchDeg}", abs(t.pitchDeg - start.pitchDeg) < 10)
        assertTrue("altitude should not run away: ${start.altitudeFt} -> ${t.altitudeFt}", abs(t.altitudeFt - start.altitudeFt) < 5000)
    }

    @Test
    fun stickRightRollsRight() {
        val s = sim(StartPoint.AIR_LOW)
        s.fly(1.0) { PilotInput(throttle = 0.45, roll = 1.0) }
        val t = s.telemetry()
        println("roll: ${t.summary()}")
        assertTrue("one second of full right stick should roll well right, got ${t.rollDeg}", t.rollDeg > 60)
        // And stop when the stick is centred.
        val before = s.telemetry().rollDeg
        s.fly(2.0) { PilotInput(throttle = 0.45) }
        val after = s.telemetry().rollDeg
        println("roll after release: $before -> $after")
        assertTrue("roll should stop with the stick centred ($before -> $after)", abs(wrapPi((after - before).rad())).deg() < 40)
    }

    @Test
    fun pullingRaisesTheNoseWithinTheGLimit() {
        val s = sim(StartPoint.AIR_LOW)
        var maxG = 0.0
        s.fly(3.0) { t ->
            maxG = maxOf(maxG, t.loadFactor)
            PilotInput(throttle = 0.45, pitch = 1.0)
        }
        val t = s.telemetry()
        println("pull: max ${"%.2f".format(maxG)} g; ${t.summary()}")
        assertTrue("nose should come up, pitch ${t.pitchDeg}", t.pitchDeg > 25)
        assertTrue("load factor should reach several g, got $maxG", maxG > 4.0)
        assertTrue("load factor should stay near the 9 g limit, got $maxG", maxG < 10.5)
    }

    @Test
    fun goesSupersonicInLevelFlight() {
        val s = sim(StartPoint.HIGH_FAST)
        s.fly(180.0) { t ->
            // A crude altitude hold: pitch rate in proportion to climb rate.
            val pitch = (-t.verticalSpeedFpm / 2000.0 - (t.altitudeFt - 45000) / 20000.0).coerceIn(-0.4, 0.4)
            PilotInput(throttle = 1.0, pitch = pitch)
        }
        val t = s.telemetry()
        println("dash: ${t.summary()}")
        assertFalse(t.crashed)
        assertTrue("full afterburner should pass Mach 1.7, got ${t.mach}", t.mach > 1.7)
        assertTrue("drag and intake losses should cap it below Mach 2.6, got ${t.mach}", t.mach < 2.6)
    }

    @Test
    fun supercruisesWithoutAfterburner() {
        val s = sim(StartPoint.HIGH_FAST)
        s.fly(120.0) { t ->
            val pitch = (-t.verticalSpeedFpm / 2000.0 - (t.altitudeFt - 45000) / 20000.0).coerceIn(-0.4, 0.4)
            PilotInput(throttle = PilotInput.AFTERBURNER_START, pitch = pitch)
        }
        val t = s.telemetry()
        println("supercruise: ${t.summary()}")
        assertTrue("but not reach afterburner speeds, got ${t.mach}", t.mach < 1.95)
        assertTrue("full dry thrust should hold above Mach 1.3 at 45,000 ft, got ${t.mach}", t.mach > 1.3)
    }

    @Test
    fun divingIntoTheGroundCrashes() {
        val s = sim(StartPoint.AIR_LOW)
        // Hold a 30-degree dive. (Holding the stick forward would fly an outside loop:
        // the stick commands a pitch rate, not an angle.)
        s.fly(120.0) { t -> PilotInput(throttle = 0.45, pitch = ((-30 - t.pitchDeg) / 10).coerceIn(-1.0, 1.0)) }
        val t = s.telemetry()
        println("dive: ${t.summary()}")
        assertTrue("should have crashed", t.crashed)
    }

    @Test
    fun noNumericalBlowUpInATailSlide() {
        val s = sim(StartPoint.AIR_LOW)
        // Pull to the vertical with the engine at idle and let it fall.
        s.fly(40.0) { t -> PilotInput(throttle = 0.0, pitch = if (t.pitchDeg < 80) 1.0 else 0.0) }
        val t = s.telemetry()
        println("tail slide: ${t.summary()}")
        assertTrue(t.position.isFinite())
        assertFalse(t.crashReason == "Simulation fault")
    }

    @Test
    fun landsFromTheApproach() {
        val s = sim(StartPoint.APPROACH)
        var touchdownSink = 0.0
        var touched = false
        // About 125 s to the touchdown point at 75 m/s, then the roll-out.
        s.fly(200.0) { t ->
            if (!touched && t.onGround) {
                touched = true
                touchdownSink = t.verticalSpeedFpm
            }
            if (touched) {
                PilotInput(throttle = 0.0, brakes = t.groundKt < 140, pitch = 0.0, flaps = 1.0)
            } else {
                // Follow a 3-degree path to the runway threshold at x = 0, then flare.
                val distance = -t.position.x + 300
                val targetAlt = maxOf(0.0, distance * 0.0524) + 2.3
                val altErr = targetAlt - t.heightAboveGroundM
                val flare = t.heightAboveGroundM < 12
                val wantVs = if (flare) -1.0 else (altErr * 0.15 - 4.4)
                val vs = t.verticalSpeedFpm / 196.85
                val pitch = ((wantVs - vs) * 0.08).coerceIn(-0.5, 0.5)
                val speedErr = 75.0 - t.calibratedKt * 0.5144
                val throttle = (0.4 + speedErr * 0.05).coerceIn(0.1, 0.84)
                PilotInput(throttle = if (flare) 0.2 else throttle, pitch = pitch, roll = (-t.rollDeg / 20.0).coerceIn(-0.3, 0.3), flaps = 1.0)
            }
        }
        val t = s.telemetry()
        println("landing: touched down at ${"%.0f".format(touchdownSink)} fpm; ${t.summary()}")
        assertTrue("should have touched down", touched)
        assertFalse("crashed: ${t.crashReason}", t.crashed)
        assertTrue("should stop, ground speed ${t.groundKt} kt", t.groundKt < 5)
        assertTrue("should stop on the runway, at ${t.position.x} m", t.position.x in 0.0..FlightSim.RUNWAY_LENGTH_M)
        assertTrue("touchdown should be gentle, $touchdownSink fpm", touchdownSink > -600)
    }

    @Test
    fun afterburnerEmptiesTheTanksFast() {
        fun burn(throttle: Double): Pair<Double, Double> {
            val s = sim(StartPoint.AIR_LOW)
            s.fly(10.0) { PilotInput(throttle = throttle) }
            val before = s.fuelKg
            s.fly(5.0) { PilotInput(throttle = throttle) }
            return Pair((before - s.fuelKg) / 5, s.telemetry().thrustN)
        }
        val (dryFlow, dryThrust) = burn(PilotInput.AFTERBURNER_START)
        val (wetFlow, wetThrust) = burn(1.0)
        println("fuel at 10,000 ft: %.1f kg/s for %.0f kN dry, %.1f kg/s for %.0f kN with afterburner".format(dryFlow, dryThrust / 1000, wetFlow, wetThrust / 1000))
        assertTrue("afterburner should add about half to the thrust", wetThrust / dryThrust in 1.3..1.7)
        assertTrue("and burn three to five times the fuel, got ${wetFlow / dryFlow}", wetFlow / dryFlow in 3.0..5.0)
    }

    @Test
    fun gearTakesSecondsToTravel() {
        val s = sim(StartPoint.AIR_LOW)
        assertTrue("air start should have the gear up", s.telemetry().gearPosition == 0.0)
        s.toggleGear()
        s.fly(2.0) { PilotInput(throttle = 0.45) }
        val half = s.telemetry().gearPosition
        s.fly(3.0) { PilotInput(throttle = 0.45) }
        val done = s.telemetry().gearPosition
        println("gear: ${"%.2f".format(half)} after 2 s, ${"%.2f".format(done)} after 5 s")
        assertTrue("gear should be on its way after 2 s, at $half", half in 0.3..0.6)
        assertTrue("gear should be down after 5 s, at $done", done == 1.0)
    }

    @Test
    fun flapsBlowBackAtHighSpeed() {
        val s = sim(StartPoint.AIR_LOW)   // about 430 kt
        s.fly(5.0) { PilotInput(throttle = 0.45, flaps = 1.0) }
        val fast = s.telemetry().flapPosition
        val s2 = sim(StartPoint.APPROACH) // about 165 kt
        s2.fly(5.0) { PilotInput(throttle = 0.45, flaps = 1.0) }
        val slow = s2.telemetry().flapPosition
        println("flaps: ${"%.2f".format(fast)} at 430 kt, ${"%.2f".format(slow)} at 165 kt")
        assertTrue("flaps should stay up at 430 kt, at $fast", fast < 0.01)
        assertTrue("flaps should be down at 165 kt, at $slow", slow > 0.99)
    }

    @Test
    fun hillsAreSolid() {
        // Find a hill well away from the airfield and fly into its side.
        var east = 0.0
        var north = 0.0
        var best = 0.0
        for (e in -20 .. 20) for (n in -20..20) {
            val x = e * 1000.0
            val y = n * 1000.0
            if (Terrain.distanceToRunway(x, y) < 15000) continue
            val h = Terrain.height(x, y)
            if (h > best) { best = h; east = x; north = y }
        }
        val s = FlightSim(Aircraft.stealthFighter)
        s.place(Vec3(north - 3000.0, east, -(best - 40.0)), Vec3(150.0, 0.0, 0.0), Quat.fromEuler(0.0, 2.0.rad(), 0.0), 0.45)
        s.fly(40.0) { t -> PilotInput(throttle = 0.45, pitch = ((-t.verticalSpeedFpm / 1000.0)).coerceIn(-0.3, 0.3)) }
        val t = s.telemetry()
        println("hill: top ${"%.0f".format(best)} m at ($east, $north); ${t.summary()}")
        assertTrue("flying level into a ${"%.0f".format(best)} m hill 40 m below its top should crash", t.crashed)
        assertTrue("the crash should be at the hill, not at sea level: ${t.altitudeFt} ft", t.altitudeFt * 0.3048 > best * 0.3)
    }
}
