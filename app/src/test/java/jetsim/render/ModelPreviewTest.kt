package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws every aircraft model in software (no GPU) from four sides, at rest and with
 * everything moved (gear up, flaps and brakes out, wings swept, surfaces deflected), into
 * build/model-previews. CI keeps the pictures with each run, so the models can be
 * checked by eye without a phone. Only looks; asserts nothing.
 */
class ModelPreviewTest {
    private class Pose(val name: String, val gear: Double, val flaps: Double, val brake: Double, val sweep: Double, val elevator: Double, val aileron: Double, val rudder: Double)

    private val rest = Pose("at rest", 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
    private val moved = Pose("gear up, flaps and brakes out, wings back or folded, stick back and right", 0.0, 1.0, 1.0, 1.0, -0.25, 0.2, 0.2)

    /** Turns [p] about the axis [axis] through [pivot] by [angle] radians (right-hand rule). */
    private fun rotate(p: Vec3, pivot: Vec3, axis: Vec3, angle: Double): Vec3 {
        val k = axis.normalized()
        val v = p - pivot
        val c = cos(angle); val s = sin(angle)
        return pivot + v * c + (k cross v) * s + k * ((k dot v) * (1 - c))
    }

    /** The same angles SceneRenderer.partAngle gives, for a pose. */
    private fun angle(part: Part, spec: AircraftSpec, pose: Pose): Double? {
        val side = part.side
        val rollShare = (side * pose.aileron / spec.aileronMax).coerceIn(0.0, 1.0)
        val yawShare = (side * pose.rudder / spec.rudderMax).coerceIn(0.0, 1.0)
        val beak = Math.toRadians(35.0) * max(pose.brake, yawShare)
        val retract = 1 - pose.gear
        return when (part.kind) {
            PartKind.STAB -> pose.elevator - side * 0.5 * pose.aileron
            PartKind.FLAPERON -> Math.toRadians(30.0) * pose.flaps - side * 0.6 * pose.aileron
            PartKind.AILERON -> -side * pose.aileron
            PartKind.LEADING_EDGE_FLAP -> -Math.toRadians(12.0 * pose.flaps)
            PartKind.FLAP, PartKind.FLAP_PLUG -> Math.toRadians(30.0) * pose.flaps
            PartKind.ELEVON -> pose.elevator - side * pose.aileron
            PartKind.ELEVATOR -> pose.elevator
            PartKind.SPOILER -> -Math.toRadians(45.0 * rollShare + 40.0 * pose.brake).coerceAtMost(Math.toRadians(60.0))
            PartKind.DRAG_RUDDER_UPPER -> -beak
            PartKind.DRAG_RUDDER_LOWER -> beak
            PartKind.RUDDER -> -pose.rudder
            PartKind.WINGTIP -> side * spec.sweep!!.let { Math.toRadians((it.aftDeg - it.forwardDeg) * pose.sweep) }
            PartKind.SPEED_BRAKE -> -Math.toRadians(55.0) * pose.brake
            PartKind.NOSE_GEAR, PartKind.MAIN_GEAR -> if (pose.gear < 0.01) null else part.travel * retract
            PartKind.NOSE_DOOR, PartKind.MAIN_DOOR -> part.travel * min(1.0, pose.gear * 5)
            PartKind.STROBES, PartKind.NOZZLE_GLOW, PartKind.COCKPIT, PartKind.PROW, PartKind.PYLON -> null
            else -> 0.0
        }
    }

    private class Tri(val a: Vec3, val b: Vec3, val c: Vec3, val color: FloatArray)

    private fun triangles(spec: AircraftSpec, pose: Pose, cockpitView: Boolean = false): List<Tri> {
        val sweep = spec.sweep?.let { Math.toRadians((it.aftDeg - it.forwardDeg) * pose.sweep) } ?: 0.0
        val out = ArrayList<Tri>()
        for (part in AircraftModels.build(spec).parts) {
            // As SceneRenderer draws them: the cockpit interior only from inside, the nose,
            // canopy and pilot only from outside.
            val inside = part.kind == PartKind.COCKPIT || part.kind == PartKind.PROW
            val outside = part.kind == PartKind.NOSE || part.kind == PartKind.CANOPY || part.kind == PartKind.PILOT
            if ((cockpitView && outside) || (!cockpitView && inside)) continue
            val ang = (if (inside) 0.0 else angle(part, spec, pose)) ?: continue
            fun place(v: Vec3): Vec3 {
                var p = if (ang != 0.0) rotate(v, part.pivot, part.axis, ang) else v
                val sp = part.swingPivot
                if (sp != null && sweep != 0.0) p = rotate(p, sp, Vec3.Z, part.side * sweep)
                return p
            }
            val m = part.mesh
            var i = 0
            while (i + 30 <= m.size) {
                fun v(k: Int) = place(Vec3(m[i + k * 10].toDouble(), m[i + k * 10 + 1].toDouble(), m[i + k * 10 + 2].toDouble()))
                out += Tri(v(0), v(1), v(2), floatArrayOf(m[i + 6], m[i + 7], m[i + 8], m[i + 9]))
                i += 30
            }
        }
        return out
    }

    /**
     * Draws [tris] seen from the direction ([azDeg] round from the nose towards the right
     * wing, [elDeg] above the horizon) into a [w] x [h] tile of [img] at [ox], [oy].
     */
    private fun draw(img: BufferedImage, tris: List<Tri>, azDeg: Double, elDeg: Double, ox: Int, oy: Int, w: Int, h: Int, span: Double) {
        val az = Math.toRadians(azDeg); val el = Math.toRadians(elDeg)
        // Body frame: x forward, y right, z down. toCamera points from the model to the eye.
        val toCamera = Vec3(cos(el) * cos(az), cos(el) * sin(az), -sin(el))
        val forward = toCamera * -1.0
        val up0 = Vec3(0.0, 0.0, -1.0)
        var right = (forward cross up0)
        right = if (right.length() < 1e-6) Vec3.Y else right.normalized()
        val up = (right cross forward).normalized()
        val light = (toCamera + up * 0.8 + right * -0.4).normalized()
        val scale = min(w, h) * 0.92 / span
        val depth = DoubleArray(w * h) { Double.MAX_VALUE }
        fun sx(p: Vec3) = w / 2 + (p dot right) * scale
        fun sy(p: Vec3) = h / 2 - (p dot up) * scale
        for (t in tris) {
            val ax = sx(t.a); val ay = sy(t.a); val bx = sx(t.b); val by = sy(t.b); val cx = sx(t.c); val cy = sy(t.c)
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (kotlin.math.abs(area) < 1e-9) continue
            val n = ((t.b - t.a) cross (t.c - t.a)).normalized()
            if (!n.isFinite()) continue
            val facing = if ((n dot toCamera) < 0) n * -1.0 else n
            val col = t.color
            val lightness = if (col[3] < 0) 1.0 else 0.35 + 0.65 * max(0.0, facing dot light)
            val rgb = Color(
                (col[0] * lightness).toFloat().coerceIn(0f, 1f),
                (col[1] * lightness).toFloat().coerceIn(0f, 1f),
                (col[2] * lightness).toFloat().coerceIn(0f, 1f),
            ).rgb
            val da = t.a dot forward; val db = t.b dot forward; val dc = t.c dot forward
            val x0 = max(0, minOf(ax, bx, cx).toInt()); val x1 = min(w - 1, maxOf(ax, bx, cx).toInt() + 1)
            val y0 = max(0, minOf(ay, by, cy).toInt()); val y1 = min(h - 1, maxOf(ay, by, cy).toInt() + 1)
            for (y in y0..y1) for (x in x0..x1) {
                val px = x + 0.5; val py = y + 0.5
                val w0 = ((bx - px) * (cy - py) - (cx - px) * (by - py)) / area
                val w1 = ((cx - px) * (ay - py) - (ax - px) * (cy - py)) / area
                val w2 = 1 - w0 - w1
                if (w0 < 0 || w1 < 0 || w2 < 0) continue
                val d = w0 * da + w1 * db + w2 * dc
                val k = y * w + x
                if (d < depth[k]) {
                    depth[k] = d
                    img.setRGB(ox + x, oy + y, rgb)
                }
            }
        }
    }

    /** The cockpit view: perspective from the pilot's eye, looking ahead, 60 degrees tall. */
    private fun drawCockpit(img: BufferedImage, tris: List<Tri>, eye: Vec3, ox: Int, oy: Int, w: Int, h: Int) {
        val g = img.createGraphics()
        g.color = Color(150, 172, 120)
        g.fillRect(ox, oy + h / 2, w, h / 2)
        g.dispose()
        val f = (h / 2) / kotlin.math.tan(Math.toRadians(30.0))
        val depth = DoubleArray(w * h) { Double.MAX_VALUE }
        val light = Vec3(-0.5, -0.3, -0.8).normalized()
        for (t in tris) {
            val pts = listOf(t.a, t.b, t.c).map { it - eye }
            if (pts.any { it.x < 0.05 }) continue
            val xs = pts.map { w / 2 + it.y / it.x * f }
            val ys = pts.map { h / 2 + it.z / it.x * f }
            val area = (xs[1] - xs[0]) * (ys[2] - ys[0]) - (xs[2] - xs[0]) * (ys[1] - ys[0])
            if (kotlin.math.abs(area) < 1e-9) continue
            val n = ((t.b - t.a) cross (t.c - t.a)).normalized()
            if (!n.isFinite()) continue
            val col = t.color
            val lightness = if (col[3] < 0) 1.0 else 0.35 + 0.65 * kotlin.math.abs(n dot light)
            val rgb = Color((col[0] * lightness).toFloat().coerceIn(0f, 1f), (col[1] * lightness).toFloat().coerceIn(0f, 1f), (col[2] * lightness).toFloat().coerceIn(0f, 1f)).rgb
            val x0 = max(0, xs.min().toInt()); val x1 = min(w - 1, xs.max().toInt() + 1)
            val y0 = max(0, ys.min().toInt()); val y1 = min(h - 1, ys.max().toInt() + 1)
            for (y in y0..y1) for (x in x0..x1) {
                val px = x + 0.5; val py = y + 0.5
                val w0 = ((xs[1] - px) * (ys[2] - py) - (xs[2] - px) * (ys[1] - py)) / area
                val w1 = ((xs[2] - px) * (ys[0] - py) - (xs[0] - px) * (ys[2] - py)) / area
                val w2 = 1 - w0 - w1
                if (w0 < 0 || w1 < 0 || w2 < 0) continue
                val d = w0 * pts[0].x + w1 * pts[1].x + w2 * pts[2].x
                val k = y * w + x
                if (d < depth[k]) { depth[k] = d; img.setRGB(ox + x, oy + y, rgb) }
            }
        }
    }

    @Test
    fun drawEveryModel() {
        val dir = File("build/model-previews").apply { mkdirs() }
        val tile = 560
        for (spec in Aircraft.all) {
            val img = BufferedImage(tile * 4, tile * 3 + 40, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.color = Color(200, 214, 228)
            g.fillRect(0, 0, img.width, img.height)
            // The pictures are centred on the centre of gravity, which can be far from the middle.
            val span = max(max(spec.lengthM, spec.spanM), 2 * spec.structurePoints.maxOf { abs(it.x) }) * 1.08
            for ((row, pose) in listOf(rest, moved).withIndex()) {
                val tris = triangles(spec, pose)
                val views = listOf(-35.0 to 25.0, -90.0 to 0.0, 0.0 to 89.9, 180.0 to 8.0)
                for ((col, v) in views.withIndex()) draw(img, tris, v.first, v.second, col * tile, 40 + row * tile, tile, tile, span)
            }
            // Third row: the cockpit view, ahead and 60 degrees to each side.
            val inside = triangles(spec, rest, cockpitView = true)
            for ((col, yawDeg) in listOf(0.0, -60.0, 60.0).withIndex()) {
                val yaw = Math.toRadians(yawDeg)
                val turned = inside.map { t ->
                    fun r(p: Vec3): Vec3 { val d = p - spec.cockpit; return spec.cockpit + Vec3(d.x * cos(yaw) + d.y * sin(yaw), -d.x * sin(yaw) + d.y * cos(yaw), d.z) }
                    Tri(r(t.a), r(t.b), r(t.c), t.color)
                }
                drawCockpit(img, turned, spec.cockpit, col * tile, 40 + 2 * tile, tile, tile)
            }
            g.color = Color.BLACK
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 22)
            g.drawString("${spec.name}: top row ${rest.name}; middle row ${moved.name}; bottom row the cockpit view ahead, left, right", 12, 28)
            g.dispose()
            ImageIO.write(img, "png", File(dir, "${spec.id}.png"))
        }
        println("model previews in ${dir.absolutePath}")
    }
}
