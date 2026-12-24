package jetsim.render

import jetsim.physics.Airport
import jetsim.physics.FlightSim
import jetsim.physics.Terrain
import jetsim.physics.Vec3
import jetsim.physics.Storms
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Triangles with per-vertex normal and colour: 10 floats a vertex (position, normal,
 * colour with gloss in the fourth channel; see Shaders.LIT_FS).
 */
class MeshBuilder {
    private var data = FloatArray(4096)
    private var size = 0

    private fun put(v: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    fun vertex(p: Vec3, n: Vec3, c: FloatArray) {
        put(p.x.toFloat()); put(p.y.toFloat()); put(p.z.toFloat())
        put(n.x.toFloat()); put(n.y.toFloat()); put(n.z.toFloat())
        put(c[0]); put(c[1]); put(c[2]); put(c[3])
    }

    /** A flat-shaded triangle. */
    fun tri(a: Vec3, b: Vec3, c: Vec3, color: FloatArray) {
        val n = ((b - a) cross (c - a)).normalized()
        if (!n.isFinite() || n.length() < 0.5) return
        vertex(a, n, color); vertex(b, n, color); vertex(c, n, color)
    }

    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, color: FloatArray) {
        tri(a, b, c, color)
        tri(a, c, d, color)
    }

    /** A smooth-shaded quad: each corner has its own normal. */
    fun quadN(a: Vec3, na: Vec3, b: Vec3, nb: Vec3, c: Vec3, nc: Vec3, d: Vec3, nd: Vec3, color: FloatArray) {
        triN(a, na, b, nb, c, nc, color, color, color)
        triN(a, na, c, nc, d, nd, color, color, color)
    }

    /**
     * A smooth-shaded triangle, wound to agree with its normals. The lit shader turns the
     * normal round on a back face, so a mirrored panel wound the other way was lit from
     * underneath: the right half of every aircraft was dark until 2026-12-22. Each corner
     * has its own colour.
     */
    fun triN(a: Vec3, na: Vec3, b: Vec3, nb: Vec3, c: Vec3, nc: Vec3, ca: FloatArray, cb: FloatArray, cc: FloatArray) {
        val backwards = (((b - a) cross (c - a)) dot (na + nb + nc)) < 0
        vertex(a, na, ca)
        if (backwards) { vertex(c, nc, cc); vertex(b, nb, cb) } else { vertex(b, nb, cb); vertex(c, nc, cc) }
    }

    /** A round disc facing back along -x, shading from [middle] to [rim]. */
    fun disc(center: Vec3, radius: Double, middle: FloatArray, rim: FloatArray, segments: Int = 14) {
        val back = Vec3(-1.0, 0.0, 0.0)
        fun p(i: Int): Vec3 { val a = 2 * PI * i / segments; return center + Vec3(0.0, radius * cos(a), radius * sin(a)) }
        for (i in 0 until segments) { vertex(center, back, middle); vertex(p(i + 1), back, rim); vertex(p(i), back, rim) }
    }

    /** Axis-aligned box in the mesh's own frame. */
    fun box(center: Vec3, half: Vec3, color: FloatArray) {
        fun p(sx: Int, sy: Int, sz: Int) = Vec3(center.x + sx * half.x, center.y + sy * half.y, center.z + sz * half.z)
        quad(p(1, -1, -1), p(1, 1, -1), p(1, 1, 1), p(1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1), color)
        quad(p(-1, 1, -1), p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), color)
        quad(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1), color)
        quad(p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1), p(1, -1, -1), color)
        quad(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1), color)
    }

    /** A cone-roofed tree standing on [base] (z down). */
    fun tree(base: Vec3, radius: Double, height: Double, color: FloatArray) {
        val top = base + Vec3(0.0, 0.0, -height)
        val ring = (0 until 6).map { k ->
            val a = 2 * PI * k / 6
            base + Vec3(radius * cos(a), radius * sin(a), -height * 0.25)
        }
        for (i in 0 until 6) tri(ring[i], ring[(i + 1) % 6], top, color)
        for (i in 0 until 6) tri(ring[(i + 1) % 6], ring[i], base, color.shade(0.7f))
    }

    /** A smooth cylinder from [a] to [b], capped. */
    fun cylinder(a: Vec3, b: Vec3, r: Double, color: FloatArray, segments: Int = 10, cap: FloatArray = color) {
        val axis = (b - a).normalized()
        val ref = if (abs(axis.z) < 0.9) Vec3.Z else Vec3.X
        val u = (axis cross ref).normalized()
        val v = axis cross u
        fun dir(k: Int): Vec3 {
            val t = 2 * PI * k / segments
            return u * cos(t) + v * sin(t)
        }
        for (k in 0 until segments) {
            val d0 = dir(k); val d1 = dir(k + 1)
            quadN(a + d0 * r, d0, b + d0 * r, d0, b + d1 * r, d1, a + d1 * r, d1, color)
            tri(b, b + d1 * r, b + d0 * r, cap)
            tri(a, a + d0 * r, a + d1 * r, cap)
        }
    }

    /** A smooth sphere. */
    fun sphere(c: Vec3, r: Double, color: FloatArray, stacks: Int = 8, slices: Int = 12) {
        fun p(i: Int, j: Int): Vec3 {
            val th = PI * i / stacks
            val ph = 2 * PI * j / slices
            return Vec3(sin(th) * cos(ph), sin(th) * sin(ph), cos(th))
        }
        for (i in 0 until stacks) for (j in 0 until slices) {
            val a = p(i, j); val b = p(i + 1, j); val d = p(i + 1, j + 1); val e = p(i, j + 1)
            quadN(c + a * r, a, c + b * r, b, c + d * r, d, c + e * r, e, color)
        }
    }

    fun build(): FloatArray = data.copyOf(size)
}

/** Colour with gloss (0 matt .. 1 glass; below 0 = a light, unlit). */
fun rgb(r: Float, g: Float, b: Float, gloss: Float = 0.08f) = floatArrayOf(r, g, b, gloss)

fun FloatArray.shade(f: Float) = floatArrayOf(this[0] * f, this[1] * f, this[2] * f, this[3])

/** Which way a part of the aircraft moves, and what moves it; see SceneRenderer.partAngle. */
enum class PartKind {
    BODY, CANOPY, PILOT, COCKPIT,
    /** The fuselage around and ahead of the cockpit: left out in the cockpit view, where the camera is inside it. */
    NOSE,
    /** A copy of what the pilot sees of it over the panel: drawn in the cockpit view only. */
    PROW,
    STAB, FLAPERON, AILERON, LEADING_EDGE_FLAP, RUDDER, SPEED_BRAKE,
    FLAP, ELEVON, ELEVATOR,
    /** The outer wing of an aircraft whose tips fold down: it turns with the "sweep". */
    WINGTIP,
    SPOILER, DRAG_RUDDER_UPPER, DRAG_RUDDER_LOWER,
    NOSE_GEAR, MAIN_GEAR, NOSE_DOOR, MAIN_DOOR,
    STROBES, NOZZLE_GLOW,
    /** What a bomber carries the rocket plane on: only there on a wing drop. */
    PYLON,
    /** The piece of the heavy bomber's flap that is cut away for the rocket plane's fin: only there when it carries nothing. */
    FLAP_PLUG,
}

/**
 * A piece of the aircraft model that moves as one: it rotates by an angle about [axis]
 * through [pivot] (body frame). [side] is -1 left, +1 right, 0 centre; [leg] is the
 * landing-gear leg it belongs to, for strut travel. [travel] is how far a gear leg or
 * door turns when fully up (radians). A part on a swing wing also turns about
 * [swingPivot] (about +z, by side x the sweep) before its own hinge.
 */
class Part(
    val kind: PartKind,
    val mesh: FloatArray,
    val pivot: Vec3 = Vec3.ZERO,
    val axis: Vec3 = Vec3.Y,
    val side: Double = 0.0,
    val leg: Int = -1,
    val travel: Double = 0.0,
    val swingPivot: Vec3? = null,
)

object Meshes {
    /**
     * A ring to fly through, [radius] metres to its inside, facing along x. Its colour is a light
     * (gloss below zero), so it shows as well at dusk as at midday.
     */
    fun ring(radius: Double, colour: FloatArray): FloatArray {
        val m = MeshBuilder()
        val round = 48
        val thick = 6
        val half = 3.5
        fun out(s: Int): Vec3 { val a = 2 * PI * s / round; return Vec3(0.0, cos(a), sin(a)) }
        fun face(s: Int, k: Int): Vec3 { val b = 2 * PI * k / thick; return out(s) * cos(b) + Vec3(sin(b), 0.0, 0.0) }
        fun at(s: Int, k: Int) = out(s) * (radius + half) + face(s, k) * half
        for (s in 0 until round) for (k in 0 until thick) {
            m.quadN(at(s, k), face(s, k), at(s + 1, k), face(s + 1, k), at(s + 1, k + 1), face(s + 1, k + 1), at(s, k + 1), face(s, k + 1), colour)
        }
        return m.build()
    }

    /**
     * The afterburner plume, one unit long, pointing back along -x: rings whose radius and
     * brightness pulse four times along its length (shock diamonds). The fourth colour
     * channel is opacity here, fading to nothing at the tail. Colours and normals are per
     * vertex, so it shades smoothly and the shader can soften its outline.
     */
    fun flame(): FloatArray {
        val m = MeshBuilder()
        val rings = 28
        val segments = 14
        fun ring(k: Int): Pair<List<Vec3>, FloatArray> {
            val x = k.toDouble() / rings
            val diamond = 0.5 + 0.5 * cos(x * 2 * PI * 4)
            val r = 0.40 * (1 - 0.6 * x) * (1 + 0.16 * diamond)
            val pts = (0 until segments).map { s ->
                val a = 2 * PI * s / segments
                Vec3(-x, r * cos(a) * 1.15, r * sin(a) * 0.8)
            }
            val hotness = (1 - x).toFloat()
            val glow = (0.75 + 0.25 * diamond).toFloat()
            val color = floatArrayOf(
                1.0f * glow,
                (0.35f + 0.55f * hotness * hotness) * glow,
                (0.10f + 0.55f * hotness * hotness * hotness) * glow,
                (1 - x).toFloat() * (0.55f + 0.45f * diamond.toFloat()),
            )
            return Pair(pts, color)
        }
        for (k in 0 until rings) {
            val (a, ca) = ring(k)
            val (b, cb) = ring(k + 1)
            fun n(s: Int): Vec3 { val t = 2 * PI * s / segments; return Vec3(0.0, cos(t), sin(t)) }
            for (s in 0 until segments) {
                val t = (s + 1) % segments
                m.vertex(a[s], n(s), ca); m.vertex(b[s], n(s), cb); m.vertex(b[t], n(t), cb)
                m.vertex(a[s], n(s), ca); m.vertex(b[t], n(t), cb); m.vertex(a[t], n(t), ca)
            }
        }
        return m.build()
    }

    /** Ground height under a north/east point, as a z (down) coordinate. */
    private fun groundZ(north: Double, east: Double) = -Terrain.height(east, north)

    /**
     * An airport's buildings and what stands about on its apron, in the airport's own frame.
     * All on the level ground round the runway, so they can throw shadows on it.
     */
    fun buildings(field: Field): FloatArray {
        val m = MeshBuilder()
        val wall = rgb(0.62f, 0.60f, 0.55f)
        val roof = rgb(0.46f, 0.49f, 0.52f, 0.30f)
        val door = rgb(0.36f, 0.40f, 0.43f, 0.15f)
        val dark = rgb(0.10f, 0.11f, 0.12f)
        val concrete = rgb(0.58f, 0.58f, 0.55f)
        val white = rgb(0.84f, 0.84f, 0.82f, 0.2f)
        val glass = rgb(0.16f, 0.24f, 0.29f, 0.9f)
        val window = rgb(0.16f, 0.24f, 0.29f, -2f)
        val light = rgb(1.0f, 0.96f, 0.82f, -1f)

        // Hangars: straight walls under an arched roof, with sliding doors towards the apron.
        for ((i, x) in field.hangars.withIndex()) {
            val front = 140.0
            val back = 200.0
            m.box(Vec3(x, 170.0, -4.5), Vec3(44.0, 30.0, 4.5), wall)
            val arcs = 14
            fun rim(k: Int): Pair<Vec3, Vec3> {
                val a = PI * (0.12 + 0.76 * k / arcs)
                val r = 44.0 / cos(PI * 0.12)
                return Vec3(x - r * cos(a), 0.0, -9.0 - (sin(a) - sin(PI * 0.12)) * r * 0.42) to Vec3(-cos(a) * 0.42, 0.0, -sin(a)).normalized()
            }
            for (k in 0 until arcs) {
                val (p, np) = rim(k)
                val (q, nq) = rim(k + 1)
                val out = Vec3(0.0, 1.0, 0.0)
                m.quadN(p + out * (front - 1.0), np, p + out * (back + 1.0), np, q + out * (back + 1.0), nq, q + out * (front - 1.0), nq, roof)
                for (y in listOf(front, back)) m.tri(Vec3(x, y, -9.0), p + out * y, q + out * y, if (y == front) wall.shade(0.92f) else wall)
            }
            for (k in 0 until 8) m.box(Vec3(x - 31.5 + 9.0 * k, front - 0.25 - 0.25 * (k % 2), -4.6), Vec3(4.4, 0.2, 4.6), door.shade(if (k % 2 == 0) 1f else 0.88f))
            m.box(Vec3(x, front - 0.6, -9.5), Vec3(38.0, 0.5, 0.35), dark)
            if (i == 1) m.box(Vec3(x + 4.5, front - 0.75, -4.4), Vec3(8.6, 0.2, 4.4), dark)   // one stands open
        }
        // Control tower.
        val foot = field.tower
        val up = field.towerM
        fun over(z: Double) = foot + Vec3(0.0, 0.0, -up - z)
        m.box(foot + Vec3(0.0, 0.0, -up / 2), Vec3(4.0, 4.0, up / 2), concrete)
        m.box(over(-0.7), Vec3(7.2, 7.2, 0.4), concrete.shade(0.8f))
        m.box(over(2.0), Vec3(6.0, 6.0, 2.5), glass)
        for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) m.box(over(2.0) + Vec3(6.0 * sx, 6.0 * sy, 0.0), Vec3(0.2, 0.2, 2.6), white)
        m.box(over(4.8), Vec3(6.6, 6.6, 0.3), roof)
        // Terminal: two rows of windows, a canopy over the doors, plant on the roof.
        val (at, half) = field.terminal
        if (half > 0) {
            m.box(Vec3(at, 175.0, -5.0), Vec3(half, 25.0, 5.0), concrete)
            for (z in listOf(-2.6, -7.2)) m.box(Vec3(at, 149.95, z), Vec3(half - 4, 0.15, 1.3), window)
            for (k in 0 until (half / 4).toInt()) m.box(Vec3(at - half + 4 + 8.0 * k, 149.85, -4.9), Vec3(0.25, 0.25, 4.9), white)
            m.box(Vec3(at, 146.0, -4.8), Vec3(16.0, 4.0, 0.25), white)
            m.box(Vec3(at, 175.0, -10.3), Vec3(half + 1, 26.0, 0.3), roof)
            for (k in 0 until (half / 20).toInt()) m.box(Vec3(at - 0.625 * half + 32.0 * k, 180.0, -11.8), Vec3(5.0, 3.5, 1.3), wall.shade(0.8f))
        }
        // Fuel tanks in their bund, and what goes round the apron.
        for (k in 0 until field.tanks) {
            val c = Vec3(600.0 - k * 30.0, 260.0, 0.0)
            m.cylinder(c, c + Vec3(0.0, 0.0, -9.0), 9.0, white, 20)
            m.cylinder(c + Vec3(0.0, 0.0, -9.0), c + Vec3(0.0, 0.0, -9.6), 7.0, white.shade(0.9f), 20)
        }
        fun truck(x: Double, y: Double, body: FloatArray, tank: Boolean) {
            m.box(Vec3(x + 3.4, y, -1.6), Vec3(1.1, 1.2, 1.1), body)
            m.box(Vec3(x + 4.45, y, -2.0), Vec3(0.1, 1.05, 0.45), glass)
            if (tank) m.cylinder(Vec3(x - 4.0, y, -1.9), Vec3(x + 2.0, y, -1.9), 1.15, white, 12) else m.box(Vec3(x - 1.0, y, -1.5), Vec3(3.0, 1.2, 0.9), body)
            for (wx in listOf(-3.0, -1.7, 3.3)) m.cylinder(Vec3(x + wx, y - 1.25, -0.5), Vec3(x + wx, y + 1.25, -0.5), 0.5, dark, 10)
        }
        for (t in field.trucks) truck(t.x, t.y, t.colour, t.tanker)
        for (x in field.masts) {
            m.cylinder(Vec3(x, 138.0, 0.0), Vec3(x, 138.0, -20.0), 0.25, concrete, 8)
            m.box(Vec3(x, 137.4, -20.0), Vec3(2.2, 0.3, 0.5), light)
        }
        // The windsock's pole; the sock turns, so it is drawn by itself.
        m.cylinder(Field.SOCK_AT.copy(z = 0.0), Field.SOCK_AT.copy(z = -7.0), 0.12, white, 8)
        return m.build()
    }

    /** The windsock, streaming along +x from its ring; the tip sags a little. */
    fun windsock(): FloatArray {
        val m = MeshBuilder()
        for (k in 0..3) m.cylinder(Vec3(k.toDouble(), 0.0, 0.05 * k * k), Vec3(k + 1.0, 0.0, 0.05 * (k + 1) * (k + 1)), 0.55 - 0.08 * k, if (k % 2 == 0) rgb(0.95f, 0.38f, 0.08f) else rgb(0.93f, 0.93f, 0.91f), 10)
        return m.build()
    }

    /** A disc of radius 1 for the layer of cloud: rings each a third wider than the last, so near and far are alike in the picture. */
    fun deckDisc(): Pair<FloatArray, ShortArray> {
        val round = 48
        val rings = 33
        val at = ArrayList<Float>()
        val idx = ArrayList<Short>()
        for (k in 0 until rings) for (s in 0 until round) {
            val r = 1.35.pow(k - (rings - 1))
            val a = 2 * PI * s / round
            at += (r * cos(a)).toFloat(); at += (r * sin(a)).toFloat()
        }
        at += 0f; at += 0f
        val middle = rings * round
        for (s in 0 until round) {
            val t = (s + 1) % round
            idx += listOf(middle, s, t).map { it.toShort() }
            for (k in 0 until rings - 1) {
                val i = k * round
                idx += listOf(i + s, i + round + s, i + round + t, i + s, i + round + t, i + t).map { it.toShort() }
            }
        }
        return Pair(at.toFloatArray(), idx.toShortArray())
    }

    /** What stands beside an airport's runway: its lights and their posts, in the airport's own frame. */
    fun runwayside(field: Field): FloatArray {
        val m = MeshBuilder()
        val length = field.airport.lengthM
        val concrete = rgb(0.58f, 0.58f, 0.55f)
        val light = rgb(1.0f, 0.96f, 0.82f, -1f)
        val red = rgb(1.0f, 0.15f, 0.10f, -1f)
        val green = rgb(0.2f, 1.0f, 0.35f, -1f)

        // Runway edge lights every 60 m, threshold lights, and the approach light bars.
        val hw = FlightSim.RUNWAY_WIDTH_M / 2 + 1.0
        var x = 0.0
        while (x <= length) {
            for (s in listOf(-1.0, 1.0)) m.box(Vec3(x, s * hw, -0.3), Vec3(0.25, 0.25, 0.3), light)
            x += 60.0
        }
        for (y in -20..20 step 4) {
            m.box(Vec3(-2.0, y.toDouble(), -0.25), Vec3(0.3, 0.3, 0.25), green)
            m.box(Vec3(length + 2.0, y.toDouble(), -0.25), Vec3(0.3, 0.3, 0.25), red)
        }
        for (k in 1..field.bars) {
            val ax = -60.0 * k
            m.box(Vec3(ax, 0.0, -1.5), Vec3(0.12, 0.12, 1.5), concrete)
            m.box(Vec3(ax, 0.0, -3.1), Vec3(0.4, 2.5, 0.25), light)
            if (k == 5) m.box(Vec3(ax, 0.0, -3.1), Vec3(0.4, 15.0, 0.25), light)
        }
        // The glide-slope lights' housings, left of the touchdown zone at each end; the lamps are NightLights.glideSlope.
        for (k in NightLights.GLIDE_SLOPE.indices) for ((px, side) in listOf(field.aim to -1.0, length - field.aim to 1.0))
            m.box(Vec3(px, side * NightLights.papiY(k), -0.6), Vec3(0.6, 1.5, 0.6), rgb(0.80f, 0.42f, 0.10f, 0.2f))

        return m.build()
    }

    /**
     * The trees and villages round an airport, standing on the terrain: metres north and east of the
     * airport's place, along the world's axes, and z from sea level. Fixed seed: the same country every flight.
     */
    fun country(airport: Airport): FloatArray {
        val m = MeshBuilder()
        // Trees in clumps around the airfield; in the mountains, thickest along the edge of the clearing.
        val rnd = Random(2009)
        val strip = airport == Airport.STRIP
        val treeColors = listOf(rgb(0.13f, 0.24f, 0.11f), rgb(0.16f, 0.28f, 0.12f), rgb(0.11f, 0.20f, 0.10f), rgb(0.20f, 0.27f, 0.12f))
        repeat(110) {
            val cx = if (strip) rnd.nextDouble(-900.0, 2400.0) else rnd.nextDouble(-6000.0, 9000.0)
            val cy = if (strip) rnd.nextDouble(380.0, 1100.0) * (if (it % 2 == 0) 1 else -1) else rnd.nextDouble(-6000.0, 6000.0)
            if (cy in -450.0..450.0 && cx in -1200.0..3400.0 && !strip) return@repeat
            repeat(rnd.nextInt(10, 36)) {
                // Laid out along the runway, whichever way that runs.
                val p = airport.place(Vec3(cx + rnd.nextDouble(-140.0, 140.0), cy + rnd.nextDouble(-140.0, 140.0), 0.0))
                if (Terrain.lakeMask(p.y, p.x) > 0.4 && Terrain.distanceToRunway(p.y, p.x) > 5000) return@repeat
                val h = rnd.nextDouble(8.0, 20.0)
                m.tree(Vec3(p.x - airport.north, p.y - airport.east, groundZ(p.x, p.y) + 0.5), h * 0.33, h, treeColors[rnd.nextInt(treeColors.size)])
            }
        }

        Villages.build(m, airport, ::groundZ)
        return m.build()
    }

    /**
     * Runway, taxiways and apron: 6 floats a vertex (position in the airport's own frame, local along/across
     * coordinates for the markings, surface kind: 0 runway, 1 taxiway, 2 apron).
     */
    fun airfield(field: Field): FloatArray {
        val out = ArrayList<Float>()
        fun rect(x0: Double, x1: Double, y0: Double, y1: Double, kind: Int, local: (Double, Double) -> Pair<Double, Double>) {
            fun v(x: Double, y: Double) {
                val (a, b) = local(x, y)
                out += listOf(x.toFloat(), y.toFloat(), 0f, a.toFloat(), b.toFloat(), kind.toFloat())
            }
            v(x0, y0); v(x1, y0); v(x1, y1)
            v(x0, y0); v(x1, y1); v(x0, y1)
        }
        val hw = FlightSim.RUNWAY_WIDTH_M / 2
        // Drawn in this order, later over earlier: apron and taxiways first, runway on top.
        rect(field.apron.start, field.apron.endInclusive, 101.0, 140.0, 2) { x, y -> Pair(x, y) }
        if (field.taxiway) rect(-20.0, field.airport.lengthM + 20.0, 78.5, 101.5, 1) { x, y -> Pair(x, y - 90.0) }
        for (c in field.links) {
            rect(c - 11.5, c + 11.5, 20.0, if (field.taxiway) 80.0 else 101.5, 1) { x, y -> Pair(y, x - c) }
        }
        rect(-60.0, field.airport.lengthM + 60.0, -hw, hw, 0) { x, y -> Pair(x, y) }
        return out.toFloatArray()
    }

    /**
     * Terrain grids: (2n+1)^2 vertices of integer grid coordinates, and indices for
     * either the whole square or a ring with a hole of [hole] cells either side of the
     * centre (where a finer grid draws instead). 2 floats a vertex.
     */
    fun terrainGrid(n: Int): FloatArray {
        val out = FloatArray((2 * n + 1) * (2 * n + 1) * 2)
        var k = 0
        for (j in -n..n) for (i in -n..n) {
            out[k++] = i.toFloat(); out[k++] = j.toFloat()
        }
        return out
    }

    fun terrainIndices(n: Int, hole: Int): ShortArray {
        val side = 2 * n + 1
        val out = ArrayList<Short>()
        fun idx(i: Int, j: Int) = ((j + n) * side + (i + n)).toShort()
        for (j in -n until n) for (i in -n until n) {
            if (hole > 0 && i >= -hole && i < hole && j >= -hole && j < hole) continue
            val a = idx(i, j); val b = idx(i + 1, j); val c = idx(i + 1, j + 1); val d = idx(i, j + 1)
            // Alternate the diagonal, so slopes don't all crease the same way.
            if ((i + j) and 1 == 0) out += listOf(a, b, c, a, c, d) else out += listOf(a, b, d, b, c, d)
        }
        return out.toShortArray()
    }

    const val CLOUD_TILE_M = 32000.0

    /** Floats in a vertex of [cloudTile]: centre, corner, size with seed and rise, outward direction. */
    const val CLOUD_FLOATS = 11
    /** [cloudOrders] has an order for this many directions of view. */
    const val CLOUD_VIEWS = 16

    /**
     * One square tile of cumulus, [CLOUD_TILE_M] on a side, in the world frame; the renderer
     * repeats it around the camera. Mostly small fair-weather clouds, some broad ones and a
     * few that tower. Each is a heap of camera-facing puffs on a flat base, four vertices a
     * puff; see Shaders.CLOUD_VS.
     *
     * [cover] is how much of the sky is cloud: none at 0, the number above at 0.3, more up to a half.
     * Past that a layer covers the sky (DECK_VS) and hides most of them, so there are fewer again.
     * More cover keeps the clouds of less and adds to them. With [storms], the towers of [Storms] too.
     */
    fun cloudTile(cover: Double = 0.3, storms: Boolean = false): FloatArray {
        val out = ArrayList<Float>()
        var rnd = Random(1903)
        val many = if (cover <= 0.5) cover / 0.3 else 1.67 - 1.0 * min(1.0, (cover - 0.5) / 0.3)
        var wanted = true
        fun puff(n: Double, e: Double, base: Double, rise: Double, r: Double, k: Int, lump: Vec3) {
            for ((s, t) in listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)) {
                out += listOf(n.toFloat(), e.toFloat(), -(base + rise).toFloat(), s, t, r.toFloat(), (k % 64) / 64f + 0.004f, rise.toFloat(), lump.x.toFloat(), lump.y.toFloat(), lump.z.toFloat())
            }
        }
        fun cloud(size: Double, height: Double, puffs: Int) {
            val cx = rnd.nextDouble(0.0, CLOUD_TILE_M)
            val cy = rnd.nextDouble(0.0, CLOUD_TILE_M)
            val base = rnd.nextDouble(1850.0, 2150.0)
            val turn = rnd.nextDouble(0.0, PI)
            // Where its towers stand: heaps of different heights, not one dome.
            val towers = List(2 + puffs / 14) { Triple(rnd.nextDouble(-0.6, 0.6), rnd.nextDouble(-0.4, 0.4), rnd.nextDouble(0.45, 1.0)) }
            repeat(puffs) {
                val a = rnd.nextDouble(0.0, 2 * PI)
                val d = sqrt(rnd.nextDouble())
                val u = cos(a) * d
                val v = sin(a) * d * 0.62
                val top = towers.maxOf { (tu, tv, h) -> h * (1 - ((u - tu) * (u - tu) + (v - tv) * (v - tv)) * 2.6) }.coerceAtLeast(0.06)
                val up = top * sqrt(rnd.nextDouble())
                // Big puffs low down and in the middle, small ones on the tops and at the edges.
                val r = size * rnd.nextDouble(0.17, 0.30) * (if (size < 600) 1.35 else 1.0) * (1.15 - 0.35 * d - 0.25 * up)
                val rise = up * height + r * 0.45
                val n = cx + (u * cos(turn) - v * sin(turn)) * size
                val e = cy + (u * sin(turn) + v * cos(turn)) * size
                val lump = Vec3((n - cx) / size, (e - cy) / size, -(rise / (height + size * 0.2) - 0.25) * 1.3)
                if (wanted) puff(n, e, base, rise, r, it, lump)
            }
        }
        for (more in 0..1) {
            if (more == 1) rnd = Random(1904)
            fun some(n: Int, make: () -> Unit) = repeat(n) { wanted = it < Math.round((many - more) * n); make() }
            some(34) { cloud(rnd.nextDouble(260.0, 560.0), rnd.nextDouble(90.0, 260.0), rnd.nextInt(9, 15)) }
            some(17) { cloud(rnd.nextDouble(650.0, 1250.0), rnd.nextDouble(280.0, 620.0), rnd.nextInt(20, 32)) }
            some(4) { cloud(rnd.nextDouble(1300.0, 1900.0), rnd.nextDouble(1100.0, 1900.0), rnd.nextInt(48, 64)) }
        }
        if (storms) for (s in Storms.ALL) repeat(92) {
            // Few and big: they lie one behind another, and each is a layer more to draw (190 added 20 to 30 ms a frame on a laptop, these 13 to 17).
            // A column narrowing a little to two thirds of its height, under a wide flat anvil blown downwind.
            val anvil = it >= 60
            val up = if (anvil) rnd.nextDouble(0.86, 0.96) else (it / 60.0) * 0.88
            val wide = s.radius * if (anvil) 1.9 else (0.95 - 0.42 * up)
            val a = rnd.nextDouble(0.0, 2 * PI)
            val d = sqrt(rnd.nextDouble(if (anvil) 0.15 else 0.5, 1.0))
            val r = s.radius * (if (anvil) rnd.nextDouble(0.38, 0.54) * (1.15 - 0.45 * d) else rnd.nextDouble(0.30, 0.42))
            val n = wide * d * cos(a) + if (anvil) -0.5 * s.radius else 0.0
            val e = wide * d * sin(a) + if (anvil) 0.3 * s.radius else 0.0
            puff(s.north + n, s.east + e, 2000.0, up * Storms.HEIGHT_M + r * 0.4, r, it, Vec3(d * cos(a) * 0.9, d * sin(a) * 0.9, if (anvil) -0.55 else 0.05))
        }
        return out.toFloatArray()
    }

    /**
     * The puffs of [tile] from far to near, for each of [CLOUD_VIEWS] directions of view (0
     * north, then clockwise), so that near ones cover those behind: indices for all of them,
     * one after another.
     */
    fun cloudOrders(tile: FloatArray): ShortArray {
        val stride = 4 * CLOUD_FLOATS
        val puffs = tile.size / stride
        val out = ShortArray(CLOUD_VIEWS * puffs * 6)
        var k = 0
        for (view in 0 until CLOUD_VIEWS) {
            val a = 2 * PI * view / CLOUD_VIEWS
            val ahead = { p: Int -> tile[p * stride] * cos(a) + tile[p * stride + 1] * sin(a) }
            for (p in (0 until puffs).sortedByDescending(ahead)) for (corner in intArrayOf(0, 1, 2, 0, 2, 3)) out[k++] = (p * 4 + corner).toShort()
        }
        return out
    }

    /** Entries along a side of [noiseTable]. The ground's fine pattern sizes are 200 m / n because of it (see TERRAIN_FS). */
    const val NOISE_N = 240

    /** Random numbers for the ground's patterns: four to an entry, the same every run. */
    fun noiseTable(): FloatArray = Random(1066).let { rnd -> FloatArray(NOISE_N * NOISE_N * 4) { rnd.nextFloat() } }

    /** Dots along a side of [treetops], and the metres they cover (a whole number of them in 48 km). */
    const val TREES_N = 512
    const val TREES_M = 240.0

    /**
     * A wood seen from above, four values a dot, 0 to 1: how far the crown there leans east and
     * south (0.5 is straight up), its height, and the tone of its tree. Repeats in both
     * directions. The height averages 0.5, so a wood is as bright from afar as up close.
     */
    fun treetops(): FloatArray {
        val rnd = Random(1215)
        val n = TREES_N
        val m = TREES_M / n
        val high = FloatArray(n * n)
        val out = FloatArray(n * n * 4) { if (it % 4 == 2) 0f else 0.5f }
        repeat(2600) {
            val x = rnd.nextDouble(0.0, n.toDouble())
            val y = rnd.nextDouble(0.0, n.toDouble())
            val r = rnd.nextDouble(2.2, 5.2) / m
            val top = rnd.nextDouble(0.55, 1.0)
            val tone = rnd.nextFloat()
            for (j in floor(y - r).toInt()..ceil(y + r).toInt()) for (i in floor(x - r).toInt()..ceil(x + r).toInt()) {
                val u = (i - x) / r
                val v = (j - y) / r
                // Leaves in clumps, so that a crown isn't a ball.
                val d2 = (u * u + v * v) * (1 + 0.35 * sin(5 * atan2(v, u) + tone * 40))
                if (d2 >= 1) continue
                val h = (top * sqrt(1 - d2 * 0.85)).toFloat()
                val at = Math.floorMod(j, n) * n + Math.floorMod(i, n)
                if (h <= high[at]) continue
                high[at] = h
                out[at * 4] = (0.5 + 0.5 * u * 0.9).toFloat().coerceIn(0f, 1f)
                out[at * 4 + 1] = (0.5 + 0.5 * v * 0.9).toFloat().coerceIn(0f, 1f)
                out[at * 4 + 3] = tone
            }
        }
        val scale = 0.5f / high.average().toFloat()
        for (k in high.indices) out[k * 4 + 2] = (high[k] * scale).coerceIn(0f, 1f)
        return out
    }

    /** Texels along a side of [cloudShadows]; each covers 125 m. */
    const val CLOUD_MAP_N = 256

    /** How much sun each part of the [tile] from [cloudTile] stops, 0 to 1: rows run north, columns east. */
    fun cloudShadows(tile: FloatArray): FloatArray {
        val out = FloatArray(CLOUD_MAP_N * CLOUD_MAP_N)
        val m = CLOUD_TILE_M / CLOUD_MAP_N
        for (k in tile.indices step 4 * CLOUD_FLOATS) {   // a puff
            val r = tile[k + 5] * 1.05
            val n = tile[k] / m - 0.5
            val e = tile[k + 1] / m - 0.5
            val w = max(r / m, 1.0)   // at least a texel, or the smallest puffs would miss them all
            for (i in floor(n - w).toInt()..ceil(n + w).toInt()) for (j in floor(e - w).toInt()..ceil(e + w).toInt()) {
                val d2 = ((i - n) * (i - n) + (j - e) * (j - e)) / (w * w)
                if (d2 >= 1) continue
                val at = Math.floorMod(i, CLOUD_MAP_N) * CLOUD_MAP_N + Math.floorMod(j, CLOUD_MAP_N)
                out[at] = 1 - (1 - out[at]) * (1 - 0.75 * (1 - d2)).toFloat()
            }
        }
        return out
    }
}
