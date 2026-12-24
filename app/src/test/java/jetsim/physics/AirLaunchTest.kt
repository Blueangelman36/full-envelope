package jetsim.physics

import jetsim.render.AircraftModels
import jetsim.render.PartKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rocket plane under the heavy bomber's wing, and the drop, from either cockpit. */
class AirLaunchTest {
    private fun FlightSim.fly(seconds: Double, input: (Telemetry) -> PilotInput) {
        repeat((seconds / FlightSim.STEP).toInt()) { i ->
            if (i % 24 == 0) setInput(input(telemetry()))
            step()
        }
    }

    private fun mated(spec: AircraftSpec, weather: Weather = Weather.STILL) = FlightSim(spec).also { it.air.weather = weather; it.reset(StartPoint.MATED) }

    @Test
    fun theRocketPlaneRidesOnTheWingUntilItIsDropped() {
        val s = mated(Aircraft.rocketPlane)
        // Everything the pilot can do short of pressing DROP.
        s.fly(30.0) { PilotInput(pitch = 1.0, roll = -1.0, throttle = 1.0) }
        s.toggleGear()
        val t = s.telemetry()
        val c = t.companion!!
        println("under the wing: %.0f ft, Mach %.2f, nose %.1f deg up, x %.0f".format(t.altitudeFt, t.mach, t.pitchDeg, t.position.x))
        assertTrue(c.attached && t.canDrop)
        assertEquals("on the pylon", 0.0, (c.position + c.attitude.rotate(AirLaunch.HANG) - t.position).length(), 1e-6)
        assertEquals("level", 45000.0, t.altitudeFt, 60.0)
        assertEquals("no propellant used", Aircraft.rocketPlane.fuelCapacityKg, t.fuelKg, 0.0)
        assertEquals("1 g", 1.0, t.loadFactor, 0.01)
        assertFalse("the gear stays up", t.gearDown)
        assertFalse(t.stallWarning)
    }

    /**
     * Whatever the pilot does with the stick and throttle, the rocket plane falls clear: no
     * point of it comes back up to where it hung while any of the bomber is above it.
     */
    @Test
    fun itFallsClearOfTheBomber() {
        clearOfTheBomber(Weather.STILL, "calm")
    }

    /** With the wind across them and gusts from the first moment, the way down must still be clear. */
    @Test
    fun itFallsClearInRoughAirToo() {
        for (from in listOf(270.0, 90.0)) clearOfTheBomber(Weather(windKt = 20.0, windFromDeg = from, turbulence = 0.75), "severe, wind from %.0f".format(from))
    }

    private fun clearOfTheBomber(weather: Weather, air: String) {
        val spec = Aircraft.rocketPlane
        for ((how, input) in listOf(
            "hands off" to PilotInput(),
            "stick back" to PilotInput(pitch = 1.0),
            "stick back, throttle open" to PilotInput(pitch = 1.0, throttle = 1.0),
            "rolling left, towards the body" to PilotInput(roll = -1.0),
            "rolling right, towards the engines" to PilotInput(roll = 1.0),
        )) {
            val name = "$air, $how"
            val s = mated(spec, weather)
            s.fly(1.0) { input }
            s.drop()
            assertFalse(s.telemetry().canDrop)
            var highest = -1e9
            val fallen = mutableListOf<Double>()
            for (step in 1..720) {
                s.setInput(input); s.step()
                val c = s.telemetry().companion!!
                val at = c.attitude.inverseRotate(s.position - c.position)
                val turn = c.attitude.conj() * s.attitude
                for (p in spec.structurePoints) {
                    val now = at + turn.rotate(p)
                    // Under the bomber: its length and span, about its centre of gravity.
                    if (now.x > 21 || now.x < -27.5) continue
                    highest = maxOf(highest, (AirLaunch.HANG.z + p.z) - now.z)
                }
                if (step % 240 == 0) fallen += at.z - AirLaunch.HANG.z
            }
            println("drop, $name: below the pylon %.1f m after 1 s, %.1f m after 2 s, %.1f m after 3 s; highest point %.2f m above where it hung".format(fallen[0], fallen[1], fallen[2], highest))
            assertTrue("$name: a point rose $highest m towards the bomber", highest < 0.25)
            assertTrue("$name: only ${fallen[1]} m clear after 2 s", fallen[1] > 4.0)
        }
    }

    @Test
    fun theRocketLightsAfterTheDrop() {
        val s = mated(Aircraft.rocketPlane)
        s.drop()
        s.fly(0.9) { PilotInput(throttle = 1.0) }
        assertEquals("not beside the bomber", 0.0, s.telemetry().thrustN, 0.0)
        s.fly(40.0) { t -> PilotInput(throttle = 1.0, pitch = ((25.0 - t.pitchDeg) * 0.08).coerceIn(-1.0, 1.0)) }
        val t = s.telemetry()
        println("40 s after the drop: Mach %.2f at %.0f ft".format(t.mach, t.altitudeFt))
        assertTrue("Mach ${t.mach} after 40 s of rocket", t.mach > 2.0)
    }

    @Test
    fun theBomberTurnsForHome() {
        val s = mated(Aircraft.rocketPlane)
        s.drop()
        s.fly(4.0) { PilotInput() }
        assertEquals("straight on at first", 0.0, s.telemetry().companion!!.attitude.roll().deg(), 0.5)
        s.fly(10.0) { PilotInput() }
        assertEquals("then banked left, away from the rocket plane", -25.0, s.telemetry().companion!!.attitude.roll().deg(), 0.5)
        val c = Carrier(Vec3(0.0, 0.0, -13716.0), Vec3(236.0, 0.0, 0.0), Quat.IDENTITY)
        repeat(240 * 240) { c.step(FlightSim.STEP, it * FlightSim.STEP) }
        assertEquals("home is the other way", -1.0, c.velocity.normalized().x, 0.01)
        assertEquals("level again", 0.0, c.attitude.roll().deg(), 0.5)
        assertEquals(13716.0, -c.position.z, 1.0)
        // Dropped low, it climbs over the hills instead of flying through them.
        val low = Carrier(Vec3(0.0, 0.0, -600.0), Vec3(150.0, 0.0, 0.0), Quat.IDENTITY)
        repeat(300 * 240) { low.step(FlightSim.STEP, it * FlightSim.STEP) }
        assertTrue("only ${-low.position.z} m up", -low.position.z > Terrain.MAX_HEIGHT_M)
    }

    @Test
    fun theBomberCanFlyItThereAndDropIt() {
        val s = mated(Aircraft.heavyBomber)
        assertEquals(Aircraft.heavyBomber.emptyMassKg + 40000.0 + 15000.0, s.massKg, 1.0)
        val throttle = FlightSim.startThrottle(Aircraft.heavyBomber, StartPoint.MATED)
        s.fly(60.0) { t ->
            val vs = ((13716.0 - t.altitudeFt * 0.3048) * 0.1).coerceIn(-10.0, 10.0)
            PilotInput(throttle = throttle, pitch = ((vs - t.verticalSpeedFpm / 196.85) * 0.05 - (t.pitchDeg - 1.0) * 0.02).coerceIn(-1.0, 1.0), roll = (-t.rollDeg * 0.04).coerceIn(-1.0, 1.0))
        }
        val b = s.telemetry()
        println("carrying it for a minute: %.0f ft, Mach %.2f, throttle %.2f, aoa %.1f".format(b.altitudeFt, b.mach, throttle, b.alphaDeg))
        assertEquals("holds the height", 45000.0, b.altitudeFt, 500.0)
        assertTrue("holds the speed, Mach ${b.mach}", b.mach > 0.76)
        assertTrue(b.canDrop && b.companion!!.attached && b.companion.spec.id == "rp")

        val r = s.dropRocket()
        assertNotNull(r)
        val t = r!!.telemetry()
        assertEquals("rp", r.spec.id)
        assertEquals("starts where it hung", 0.0, (t.position - b.companion!!.position).length(), 0.01)
        assertEquals("at the bomber's speed", b.trueKt, t.trueKt, 0.5)
        assertEquals("the clock carries on", b.timeS, t.timeS, 1e-9)
        assertEquals("the bomber is where it was", 0.0, (t.companion!!.position - b.position).length(), 0.01)
        assertFalse(t.canDrop || t.companion.attached)
        assertNull("there is only one", r.dropRocket())
        r.fly(2.0) { PilotInput() }
        assertTrue("it falls", r.telemetry().position.z > t.position.z + 4.0)
    }

    @Test
    fun otherFlightsHaveNothingToDrop() {
        for (spec in Aircraft.all) for (start in spec.starts) if (start != StartPoint.MATED) {
            val t = FlightSim(spec).also { it.reset(start) }.telemetry()
            assertTrue("${spec.name}, $start", t.companion == null && !t.canDrop)
        }
        // And starting again after a drop takes the bomber away.
        val s = mated(Aircraft.rocketPlane)
        s.drop()
        s.reset(StartPoint.DROP)
        assertNull(s.telemetry().companion)
    }

    private fun triangles(spec: AircraftSpec, leave: Set<PartKind>) = AircraftModels.build(spec).parts.filter { it.kind !in leave }
        .flatMap { p -> (p.mesh.indices step 30).map { i -> List(3) { k -> Vec3(p.mesh[i + 10 * k].toDouble(), p.mesh[i + 10 * k + 1].toDouble(), p.mesh[i + 10 * k + 2].toDouble()) } } }

    /** Whether the line from [a] to [b] goes through the triangle [t]. */
    private fun pierces(a: Vec3, b: Vec3, t: List<Vec3>): Boolean {
        val d = b - a; val e1 = t[1] - t[0]; val e2 = t[2] - t[0]
        val p = d cross e2; val det = e1 dot p
        if (kotlin.math.abs(det) < 1e-12) return false
        val s = a - t[0]; val u = (s dot p) / det
        if (u < 0 || u > 1) return false
        val q = s cross e1; val v = (d dot q) / det
        return v >= 0 && u + v <= 1 && ((e2 dot q) / det) in 0.0..1.0
    }

    /** The fin stands in the slot in the bomber's flap, not through the wing, while it hangs there and as it falls away. */
    @Test
    fun theFinClearsTheWing() {
        val moving = setOf(PartKind.NOSE_GEAR, PartKind.MAIN_GEAR, PartKind.NOSE_DOOR, PartKind.MAIN_DOOR, PartKind.COCKPIT, PartKind.STROBES, PartKind.NOZZLE_GLOW, PartKind.PYLON, PartKind.FLAP_PLUG)
        val rocket = triangles(Aircraft.rocketPlane, moving)
        val wing = triangles(Aircraft.heavyBomber, moving).filter { t -> t.any { it.y > 2.0 && it.y < 8.0 } && t.all { it.z < AirLaunch.HANG.z - 0.75 } }
        // With the plug in, the same check must find the fin, or it isn't looking.
        val plug = AircraftModels.build(Aircraft.heavyBomber).parts.single { it.kind == PartKind.FLAP_PLUG }.mesh
        val plugged = (plug.indices step 30).map { i -> List(3) { k -> Vec3(plug[i + 10 * k].toDouble(), plug[i + 10 * k + 1].toDouble(), plug[i + 10 * k + 2].toDouble()) } }
        fun touching(at: Vec3, turn: Quat, skin: List<List<Vec3>>): Int {
            val there = rocket.map { t -> t.map { at + turn.rotate(it) } }
            val top = there.minOf { t -> t.minOf { it.z } }
            val low = skin.filter { t -> t.any { it.z > top } }
            val wingLow = skin.maxOf { t -> t.maxOf { it.z } }
            return there.filter { t -> t.any { it.z < wingLow } }.count { t -> low.any { w -> (0..2).any { k -> pierces(t[k], t[(k + 1) % 3], w) || pierces(w[k], w[(k + 1) % 3], t) } } }
        }
        assertTrue(touching(AirLaunch.HANG, Quat.IDENTITY, plugged) > 0)
        assertEquals("hanging", 0, touching(AirLaunch.HANG, Quat.IDENTITY, wing))
        // Falling with the stick hard over either way, or pulled, as well as left alone.
        for ((how, stick) in listOf("hands off" to PilotInput(), "rolling left" to PilotInput(roll = -1.0), "rolling right" to PilotInput(roll = 1.0), "pulling" to PilotInput(pitch = 1.0), "pushing" to PilotInput(pitch = -1.0))) {
            val s = mated(Aircraft.rocketPlane)
            s.drop()
            for (i in 1..12) {
                s.fly(0.1) { stick }
                val t = s.telemetry(); val m = t.companion!!
                assertEquals("$how, %.2f s after the drop".format(i * 0.1), 0, touching(m.attitude.inverseRotate(t.position - m.position), m.attitude.conj() * t.attitude, wing))
            }
        }
    }

    /** Hanging there, the two models touch only at the pylon. */
    @Test
    fun itFitsUnderTheWing() {
        fun corners(spec: AircraftSpec, at: Vec3, leave: Set<PartKind>) = AircraftModels.build(spec).parts.filter { it.kind !in leave }
            .flatMap { p -> (p.mesh.indices step 10).map { i -> Vec3(p.mesh[i].toDouble(), p.mesh[i + 1].toDouble(), p.mesh[i + 2].toDouble()) + at } }
        val gear = setOf(PartKind.NOSE_GEAR, PartKind.MAIN_GEAR, PartKind.NOSE_DOOR, PartKind.MAIN_DOOR, PartKind.COCKPIT, PartKind.STROBES, PartKind.PYLON)
        val rocket = corners(Aircraft.rocketPlane, AirLaunch.HANG, gear)
        val bomber = corners(Aircraft.heavyBomber, Vec3.ZERO, gear)
        // Slice both along the length and compare what is level with the rocket plane's body and wings.
        val x = rocket.minOf { it.x }..rocket.maxOf { it.x }
        val beside = bomber.filter { it.x in x && it.y > 0 && it.z > AirLaunch.HANG.z - 0.6 && it.z < AirLaunch.HANG.z + 1.2 }
        val inner = rocket.minOf { it.y } - beside.filter { it.y < AirLaunch.HANG.y }.maxOf { it.y }
        val outer = beside.filter { it.y > AirLaunch.HANG.y }.minOf { it.y } - rocket.maxOf { it.y }
        println("beside the rocket plane's wingtips: %.2f m to the bomber's body, %.2f m to its engines".format(inner, outer))
        assertTrue("wingtip in the bomber's body: $inner m", inner > 0.1)
        assertTrue("wingtip in the engines: $outer m", outer > 0.1)
    }
}
