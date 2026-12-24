package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.EngineKind
import jetsim.physics.Telemetry
import jetsim.physics.Tracer
import jetsim.physics.Vec3
import kotlin.math.abs
import kotlin.math.pow

/**
 * Contrails from the engines at high altitude, and vapour from the wingtips when
 * pulling hard. Points are dropped in the world every 50 ms and stay where they were
 * dropped, the way real trails do; the renderer draws them as camera-facing ribbons.
 * Lives on the GL thread.
 */
class Trails {
    /** [soft]: 0 at either end of a trail, rising to 1 a few points in, so it doesn't end in a hard edge. */
    private class Point(val pos: Vec3, val time: Double, val connected: Boolean, var soft: Double = 1.0)

    /** [fadeIn]: seconds a trail takes to appear, so a contrail forms behind the jet, not at the nozzle. */
    private class Emitter(val life: Double, val startWidth: Double, val endWidth: Double, val alpha: Double, val fadeIn: Double) {
        val points = ArrayDeque<Point>()
        var wasOn = false
        /** Where the trail comes out right now; joins the last point dropped to the aircraft. */
        var head = Vec3.ZERO
    }

    companion object {
        /** Points over which a trail's ends fade: 0.3 s of flight. */
        private const val SOFT_POINTS = 6
        /** How much of a round's flight its streak shows, seconds, and how wide it is drawn: never under two pixels or so. */
        private const val STREAK_S = 0.03
        private const val STREAK_M = 0.12
        private const val STREAK_SHARE = 0.0022

        /** Rounds in flight as short bright streaks, in the same form as [build]. */
        fun tracers(rounds: List<Tracer>, eye: Vec3, out: FloatArray): Int {
            var n = 0
            fun gl(v: Vec3) = Vec3(v.y, -v.z, -v.x)
            for (r in rounds) {
                if (n + 30 > out.size) break
                val head = gl(r.position - eye)
                val tail = gl(r.position - r.velocity * STREAK_S - eye)
                val side = ((head - tail) cross tail).normalized() * maxOf(STREAK_M, head.length() * STREAK_SHARE)
                fun put(v: Vec3, across: Float) {
                    out[n++] = v.x.toFloat(); out[n++] = v.y.toFloat(); out[n++] = v.z.toFloat()
                    out[n++] = 1f; out[n++] = across
                }
                put(tail + side, 1f); put(tail - side, -1f); put(head - side, -1f)
                put(tail + side, 1f); put(head - side, -1f); put(head + side, 1f)
            }
            return n
        }
    }

    private val contrails = List(4) { Emitter(life = 30.0, startWidth = 0.8, endWidth = 28.0, alpha = 0.55, fadeIn = 0.08) }
    private val vortices = List(2) { Emitter(life = 1.6, startWidth = 0.35, endWidth = 1.6, alpha = 0.5, fadeIn = 0.03) }
    /** From an aircraft shot down. Drawn apart from the others, in its own colour. */
    private val smoke = listOf(Emitter(life = 9.0, startWidth = 1.2, endWidth = 13.0, alpha = 0.85, fadeIn = 0.03))
    private val all = contrails + vortices + smoke
    private var lastEmit = -1.0
    private var lastTime = 0.0

    fun clear() {
        all.forEach { it.points.clear(); it.wasOn = false }
        lastEmit = -1.0
    }

    fun update(t: Telemetry, spec: AircraftSpec, burning: Boolean = false) {
        val smokeAt = if (burning) Vec3.ZERO else t.smokeAt
        // The clock going backwards means the flight was restarted.
        if (t.timeS < lastTime) clear()
        lastTime = t.timeS
        for (e in all) while (e.points.isNotEmpty() && t.timeS - e.points.first().time > e.life) e.points.removeFirst()
        val drop = t.timeS - lastEmit >= 0.05
        if (drop) lastEmit = t.timeS

        // Contrails form in the cold air of the upper troposphere and lower stratosphere.
        val alt = t.altitudeFt * 0.3048
        val contrailOn = !t.crashed && t.thrustN > 0 && alt in 7500.0..16500.0 && spec.engineKind == EngineKind.JET
        // Up to four trails: neighbouring engines' trails merge, so a big jet's are spread across its nozzles.
        val n = spec.nozzles.size
        val picks = if (n <= 4) spec.nozzles else spec.nozzles.sortedBy { it.y }.let { s -> listOf(s[0], s[n / 2 - 1], s[n / 2], s[n - 1]) }
        for ((i, e) in contrails.withIndex()) {
            val nozzle = picks.getOrNull(i)
            emit(e, if (nozzle == null) t.position else t.position + t.attitude.rotate(nozzle + Vec3(-2.0, 0.0, 0.0)), contrailOn && nozzle != null && spec.running(nozzle, t.engines) > 0.3, t.timeS, drop)
        }
        val vortexOn = !t.crashed && !t.onGround && t.trueKt > 150 && (t.loadFactor > maxOf(1.6, 0.5 * spec.maxLoadFactor) || abs(t.alphaDeg) > 14)
        for ((i, side) in listOf(-1.0, 1.0).withIndex()) {
            val tip = spec.wingtip
            emit(vortices[i], t.position + t.attitude.rotate(Vec3(tip.x, side * tip.y, tip.z)), vortexOn, t.timeS, drop)
        }
        emit(smoke[0], if (smokeAt == null) t.position else t.position + t.attitude.rotate(smokeAt), smokeAt != null && !t.crashed, t.timeS, drop)
    }

    private fun emit(e: Emitter, pos: Vec3, on: Boolean, time: Double, drop: Boolean) {
        e.head = pos
        if (!drop) return
        if (on) {
            val soft = if (e.wasOn) minOf(1.0, (e.points.lastOrNull()?.soft ?: 0.0) + 1.0 / SOFT_POINTS) else 0.0
            e.points.addLast(Point(pos, time, e.wasOn, soft))
        } else if (e.wasOn) {
            for (k in 0 until minOf(SOFT_POINTS, e.points.size)) {
                val p = e.points[e.points.size - 1 - k]
                p.soft = minOf(p.soft, k.toDouble() / SOFT_POINTS)
            }
        }
        e.wasOn = on
    }

    /**
     * Fills [out] with ribbon triangles in camera-relative GL coordinates, 5 floats a
     * vertex (position, opacity, across -1..1). Returns the number of floats written.
     */
    fun build(eye: Vec3, now: Double, out: FloatArray): Int = ribbons(contrails + vortices, eye, now, out)

    /** The same for the smoke. */
    fun buildSmoke(eye: Vec3, now: Double, out: FloatArray): Int = ribbons(smoke, eye, now, out)

    private fun ribbons(from: List<Emitter>, eye: Vec3, now: Double, out: FloatArray): Int {
        var n = 0
        fun gl(v: Vec3) = Vec3(v.y, -v.z, -v.x)
        for (e in from) {
            var prev: Point? = null
            // The last stretch runs to where the aircraft is now, or the trail would lag up to
            // 50 ms behind it (15 m at 600 knots) and jump forward at each new point.
            val live = if (e.wasOn) Point(e.head, now, true) else null
            for (k in 0..e.points.size) {
                val p = (if (k < e.points.size) e.points[k] else live) ?: break
                val a = prev
                prev = p
                if (a == null || !p.connected) continue
                if (n + 30 > out.size) return n
                if ((p.pos - a.pos).length() < 0.01) continue
                val r0 = gl(a.pos - eye)
                val r1 = gl(p.pos - eye)
                val side = ((r1 - r0) cross r0).normalized()
                fun width(pt: Point) = e.startWidth + (e.endWidth - e.startWidth) * ((now - pt.time) / e.life).coerceIn(0.0, 1.0).pow(0.6)
                fun alpha(pt: Point) = (e.alpha * pt.soft * ((now - pt.time) / e.fadeIn).coerceIn(0.0, 1.0) * (1 - ((now - pt.time) / e.life).coerceIn(0.0, 1.0)).pow(1.5)).toFloat()
                val w0 = width(a); val w1 = width(p)
                val a0 = r0 + side * w0; val b0 = r0 - side * w0
                val a1 = r1 + side * w1; val b1 = r1 - side * w1
                val al0 = alpha(a); val al1 = alpha(p)
                fun put(v: Vec3, alpha: Float, across: Float) {
                    out[n++] = v.x.toFloat(); out[n++] = v.y.toFloat(); out[n++] = v.z.toFloat()
                    out[n++] = alpha; out[n++] = across
                }
                put(a0, al0, 1f); put(b0, al0, -1f); put(b1, al1, -1f)
                put(a0, al0, 1f); put(b1, al1, -1f); put(a1, al1, 1f)
            }
        }
        return n
    }
}
