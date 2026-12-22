package jetsim.physics

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AeroTest {
    private val spec = Aircraft.stealthFighter

    @Test
    fun liftRisesThenStalls() {
        val m = 0.3
        val stall = Aero.stallAngle(spec, m)
        var last = -1.0
        var a = 0.0
        while (a < stall - 0.01) {
            val (cl, _) = Aero.liftCoefficient(spec, a, m)
            assertTrue("lift fell before the stall at ${a.deg()} deg", cl > last)
            last = cl
            a += 0.01
        }
        val (atStall, _) = Aero.liftCoefficient(spec, stall, m)
        val (past, s) = Aero.liftCoefficient(spec, stall + 0.25, m)
        assertTrue("lift should drop after the stall: $atStall -> $past", past < atStall)
        assertTrue("stall fraction should be 1 well past the stall, got $s", s > 0.99)
    }

    @Test
    fun waveDragIsContinuousAndPeaksNearMachOne() {
        var m = 0.5
        var last = Aero.waveDrag(spec, m)
        while (m < 3.5) {
            m += 0.001
            val d = Aero.waveDrag(spec, m)
            assertTrue("wave drag jumps at Mach $m: $last -> $d", abs(d - last) < 0.002)
            last = d
        }
        assertTrue(Aero.waveDrag(spec, 0.7) == 0.0)
        assertTrue(Aero.waveDrag(spec, 1.05) > Aero.waveDrag(spec, 2.0))
        assertTrue(Aero.waveDrag(spec, 2.0) > 0.0)
    }

    @Test
    fun waveDragFallsSlowlyPastItsPeak() {
        val left = Aero.waveDrag(spec, 2.0) / Aero.waveDrag(spec, 1.2)
        println("wave drag at Mach 2 is %.2f of Mach 1.2's".format(left))
        assertTrue("got $left", left in 0.6..0.85)
    }

    @Test
    fun theGroundTakesInducedDragAwayFromLowWings() {
        for (s in Aircraft.all) {
            val wheels = s.gear.maxOf { it.position.z }
            println("[${s.name}] induced drag left at touchdown height: %.2f, one span up: %.3f".format(Aero.groundEffect(s, wheels), Aero.groundEffect(s, s.spanM)))
            assertTrue(Aero.groundEffect(s, wheels) in 0.2..0.98)
            assertTrue(Aero.groundEffect(s, s.spanM) > 0.99)
        }
    }

    @Test
    fun liftSlopeRisesToMachOneThenFallsWithoutJumps() {
        for (s in Aircraft.all.flatMap { listOf(it, it.swept(1.0)) }) {
            var m = 0.0
            var last = Aero.liftSlopeFactor(s, 0.0)
            var most = last
            while (m < 7.0) {
                m += 0.005
                val f = Aero.liftSlopeFactor(s, m)
                assertTrue("${s.name}: factor $f at Mach $m", f.isFinite() && f > 0.08 && f < 1.8)
                assertTrue("${s.name}: jumps at Mach $m, $last -> $f", abs(f - last) < 0.06)
                last = f
                most = maxOf(most, f)
            }
            println("[${s.name}] span ${s.spanM} m: lift slope peaks at %.2f of low speed, %.2f at Mach 2, %.2f at Mach 6".format(most, Aero.liftSlopeFactor(s, 2.0), Aero.liftSlopeFactor(s, 6.0)))
            assertTrue(Aero.liftSlopeFactor(s, 0.0) > 0.999 && Aero.liftSlopeFactor(s, 2.0) < 1.0)
        }
    }

    @Test
    fun forcesPointTheRightWay() {
        val atm = Atmosphere.at(0.0)
        // 5 degrees nose above the flight path at 150 m/s.
        val alpha = 5.0.rad()
        val v = Vec3(150.0 * kotlin.math.cos(alpha), 0.0, 150.0 * kotlin.math.sin(alpha))
        val r = Aero.compute(spec, v, Vec3.ZERO, atm, Surfaces(0.0, 0.0, 0.0), gear = 0.0, speedBrake = 0.0)
        assertTrue("lift should push up (negative body z): ${r.forceBody}", r.forceBody.z < 0)
        assertTrue("drag should push back: ${r.forceBody}", r.forceBody.x < 0 || r.cl * kotlin.math.sin(alpha) > r.cd)
        assertTrue("positive alpha should pitch the nose down (stable): ${r.momentBody}", r.momentBody.y < 0)

        val up = Aero.compute(spec, v, Vec3.ZERO, atm, Surfaces(-0.2, 0.0, 0.0), 0.0, 0.0)
        assertTrue("trailing edge up should pitch the nose up", up.momentBody.y > r.momentBody.y)
        val right = Aero.compute(spec, v, Vec3.ZERO, atm, Surfaces(0.0, 0.2, 0.0), 0.0, 0.0)
        assertTrue("positive aileron should roll right", right.momentBody.x > 0)
        val yaw = Aero.compute(spec, v, Vec3.ZERO, atm, Surfaces(0.0, 0.0, 0.2), 0.0, 0.0)
        assertTrue("positive rudder should yaw right", yaw.momentBody.z > 0)
    }

    @Test
    fun anyAttitudeGivesFiniteNumbers() {
        val atm = Atmosphere.at(5000.0)
        for (deg in -180..180 step 5) {
            val a = deg.toDouble().rad()
            val v = Vec3(60 * kotlin.math.cos(a), 10.0, 60 * kotlin.math.sin(a))
            val r = Aero.compute(spec, v, Vec3(1.0, -1.0, 0.5), atm, Surfaces(0.1, -0.1, 0.1), 1.0, 1.0, 1.0)
            assertTrue("NaN at alpha $deg", r.forceBody.isFinite() && r.momentBody.isFinite())
        }
    }

    @Test
    fun flapsAddLiftAndDrag() {
        val atm = Atmosphere.at(0.0)
        val v = Vec3(80.0 * kotlin.math.cos(0.12), 0.0, 80.0 * kotlin.math.sin(0.12))
        val clean = Aero.compute(spec, v, Vec3.ZERO, atm, Surfaces(0.0, 0.0, 0.0), 1.0, 0.0, 0.0)
        val flaps = Aero.compute(spec, v, Vec3.ZERO, atm, Surfaces(0.0, 0.0, 0.0), 1.0, 0.0, 1.0)
        println("flaps at 7 deg: cl ${clean.cl} -> ${flaps.cl}, cd ${clean.cd} -> ${flaps.cd}")
        assertTrue("flaps should add lift", flaps.cl > clean.cl + 0.3)
        assertTrue("flaps should add drag", flaps.cd > clean.cd)
    }
}
