package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.EngineKind
import jetsim.physics.Telemetry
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
    private class Point(val pos: Vec3, val time: Double, val connected: Boolean)

    private class Emitter(val life: Double, val startWidth: Double, val endWidth: Double, val alpha: Double) {
        val points = ArrayDeque<Point>()
        var wasOn = false
    }

    private val contrails = List(4) { Emitter(life = 30.0, startWidth = 1.5, endWidth = 28.0, alpha = 0.7) }
    private val vortices = List(2) { Emitter(life = 1.6, startWidth = 0.35, endWidth = 1.6, alpha = 0.5) }
    private val all = contrails + vortices
    private var lastEmit = -1.0
    private var lastTime = 0.0

    fun clear() {
        all.forEach { it.points.clear(); it.wasOn = false }
        lastEmit = -1.0
    }

    fun update(t: Telemetry, spec: AircraftSpec) {
        // The clock going backwards means the flight was restarted.
        if (t.timeS < lastTime) clear()
        lastTime = t.timeS
        for (e in all) while (e.points.isNotEmpty() && t.timeS - e.points.first().time > e.life) e.points.removeFirst()
        if (t.timeS - lastEmit < 0.05) return
        lastEmit = t.timeS

        // Contrails form in the cold air of the upper troposphere and lower stratosphere.
        val alt = t.altitudeFt * 0.3048
        val contrailOn = !t.crashed && t.thrustN > 0 && alt in 7500.0..16500.0 && spec.engineKind == EngineKind.JET
        // Up to four trails: neighbouring engines' trails merge, so a big jet's are spread across its nozzles.
        val n = spec.nozzles.size
        val picks = if (n <= 4) spec.nozzles else spec.nozzles.sortedBy { it.y }.let { s -> listOf(s[0], s[n / 2 - 1], s[n / 2], s[n - 1]) }
        for ((i, e) in contrails.withIndex()) {
            val nozzle = picks.getOrNull(i)
            emit(e, if (nozzle == null) t.position else t.position + t.attitude.rotate(nozzle + Vec3(-2.0, 0.0, 0.0)), contrailOn && nozzle != null, t.timeS)
        }
        val vortexOn = !t.crashed && !t.onGround && t.trueKt > 150 && (t.loadFactor > maxOf(1.6, 0.5 * spec.maxLoadFactor) || abs(t.alphaDeg) > 14)
        for ((i, side) in listOf(-1.0, 1.0).withIndex()) {
            val tip = spec.wingtip
            emit(vortices[i], t.position + t.attitude.rotate(Vec3(tip.x, side * tip.y, tip.z)), vortexOn, t.timeS)
        }
    }

    private fun emit(e: Emitter, pos: Vec3, on: Boolean, time: Double) {
        if (on) e.points.addLast(Point(pos, time, e.wasOn))
        e.wasOn = on
    }

    /**
     * Fills [out] with ribbon triangles in camera-relative GL coordinates, 5 floats a
     * vertex (position, opacity, across -1..1). Returns the number of floats written.
     */
    fun build(eye: Vec3, now: Double, out: FloatArray): Int {
        var n = 0
        fun gl(v: Vec3) = Vec3(v.y, -v.z, -v.x)
        for (e in all) {
            var prev: Point? = null
            for (p in e.points) {
                val a = prev
                prev = p
                if (a == null || !p.connected) continue
                if (n + 30 > out.size) return n
                val r0 = gl(a.pos - eye)
                val r1 = gl(p.pos - eye)
                val side = ((r1 - r0) cross r0).normalized()
                fun width(pt: Point) = e.startWidth + (e.endWidth - e.startWidth) * ((now - pt.time) / e.life).coerceIn(0.0, 1.0).pow(0.6)
                fun alpha(pt: Point) = (e.alpha * (1 - ((now - pt.time) / e.life).coerceIn(0.0, 1.0)).pow(1.5)).toFloat()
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
