package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.EngineKind
import jetsim.physics.Telemetry
import jetsim.physics.Vec3
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Figures as instruments show them, whatever the phone's language: the pen has no other digits and no comma. */
private fun String.figures(vararg v: Any) = String.format(Locale.ROOT, this, *v)

/**
 * Draws flat shapes on a panel, as triangles for the lit shader (10 floats a vertex). [on] says
 * where the panel is; from there u runs right and v down, in metres, and everything faces the
 * pilot. [at] moves and turns what follows, clockwise, like the hand of a clock.
 *
 * It writes plain numbers into one array and makes no objects for each shape, because the
 * instruments are drawn afresh up to 30 times a second.
 */
internal class Pen(private var data: FloatArray = FloatArray(8192)) {
    var size = 0
        private set
    private var o = Vec3.ZERO
    private var r = Vec3.Y
    private var d = Vec3.Z
    private var n = Vec3.X
    private var atU = 0.0
    private var atV = 0.0
    private var c = 1.0
    private var s = 0.0
    /** How far off the panel, metres: what is drawn over something else needs more. */
    var lift = 0.0

    /** The last letter asked for that has no shape here. It is left blank; `CockpitTest` looks for it. */
    var missing: Char? = null
        private set

    val floats get() = data

    fun clear() { size = 0 }
    fun build() = data.copyOf(size)

    fun on(origin: Vec3, right: Vec3, down: Vec3) {
        o = origin; r = right; d = down; n = down cross right
        at(0.0, 0.0)
    }

    fun at(u: Double, v: Double, turn: Double = 0.0) {
        atU = u; atV = v; c = cos(turn); s = sin(turn)
    }

    private fun put(x: Double, y: Double, z: Double, nx: Double, ny: Double, nz: Double, col: FloatArray) {
        if (size + 10 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = x.toFloat(); data[size++] = y.toFloat(); data[size++] = z.toFloat()
        data[size++] = nx.toFloat(); data[size++] = ny.toFloat(); data[size++] = nz.toFloat()
        data[size++] = col[0]; data[size++] = col[1]; data[size++] = col[2]; data[size++] = col[3]
    }

    private fun corner(u0: Double, v0: Double, col: FloatArray) {
        val u = atU + u0 * c - v0 * s
        val v = atV + u0 * s + v0 * c
        put(o.x + r.x * u + d.x * v + n.x * lift, o.y + r.y * u + d.y * v + n.y * lift, o.z + r.z * u + d.z * v + n.z * lift, n.x, n.y, n.z, col)
    }

    /** Wound to face the pilot whichever way round its corners are given. */
    fun tri(u0: Double, v0: Double, u1: Double, v1: Double, u2: Double, v2: Double, col: FloatArray) {
        corner(u0, v0, col)
        if ((u1 - u0) * (v2 - v0) - (v1 - v0) * (u2 - u0) < 0) { corner(u1, v1, col); corner(u2, v2, col) }
        else { corner(u2, v2, col); corner(u1, v1, col) }
    }

    fun rect(u0: Double, v0: Double, u1: Double, v1: Double, col: FloatArray) {
        tri(u0, v0, u1, v0, u1, v1, col)
        tri(u0, v0, u1, v1, u0, v1, col)
    }

    /** The outline of a rectangle, [w] wide, inside it. */
    fun frame(u0: Double, v0: Double, u1: Double, v1: Double, w: Double, col: FloatArray) {
        rect(u0, v0, u1, v0 + w, col); rect(u0, v1 - w, u1, v1, col)
        rect(u0, v0 + w, u0 + w, v1 - w, col); rect(u1 - w, v0 + w, u1, v1 - w, col)
    }

    /** A line [w] wide, tapering to [w1] at its far end. */
    fun line(u0: Double, v0: Double, u1: Double, v1: Double, w: Double, col: FloatArray, w1: Double = w) {
        val l = hypot(u1 - u0, v1 - v0)
        if (l < 1e-9) return
        val a = -(v1 - v0) / l / 2; val b = (u1 - u0) / l / 2
        tri(u0 + a * w, v0 + b * w, u0 - a * w, v0 - b * w, u1 - a * w1, v1 - b * w1, col)
        tri(u0 + a * w, v0 + b * w, u1 - a * w1, v1 - b * w1, u1 + a * w1, v1 + b * w1, col)
    }

    /** From [r0] to [r1] out from the middle, between two angles clockwise from the top. */
    fun ring(r0: Double, r1: Double, col: FloatArray, from: Double = 0.0, to: Double = 2 * PI, segments: Int = 28) {
        val steps = ceil(segments * abs(to - from) / (2 * PI)).toInt().coerceAtLeast(1)
        for (i in 0 until steps) {
            val a = from + (to - from) * i / steps; val b = from + (to - from) * (i + 1) / steps
            tri(r1 * sin(a), -r1 * cos(a), r1 * sin(b), -r1 * cos(b), r0 * sin(b), -r0 * cos(b), col)
            if (r0 > 0) tri(r1 * sin(a), -r1 * cos(a), r0 * sin(b), -r0 * cos(b), r0 * sin(a), -r0 * cos(a), col)
        }
    }

    /** A mark from [r0] to [r1] out from the middle, at an angle clockwise from the top. */
    fun ray(angle: Double, r0: Double, r1: Double, w: Double, col: FloatArray, w1: Double = w) =
        line(r0 * sin(angle), -r0 * cos(angle), r1 * sin(angle), -r1 * cos(angle), w, col, w1)

    private val poly = DoubleArray(96)

    /**
     * The part of a shape ([outline]: u, v, u, v ...) below the line [drop] under its middle, that
     * line turned by [turn]: the ground on an attitude indicator.
     */
    fun below(outline: DoubleArray, drop: Double, turn: Double, col: FloatArray) {
        val nu = -sin(turn); val nv = cos(turn)
        fun side(i: Int) = outline[2 * i] * nu + outline[2 * i + 1] * nv - drop
        val count = outline.size / 2
        var k = 0
        for (i in 0 until count) {
            val j = (i + 1) % count
            val a = side(i); val b = side(j)
            if (a >= 0) { poly[k++] = outline[2 * i]; poly[k++] = outline[2 * i + 1] }
            if ((a >= 0) != (b >= 0)) {
                val f = a / (a - b)
                poly[k++] = outline[2 * i] + (outline[2 * j] - outline[2 * i]) * f
                poly[k++] = outline[2 * i + 1] + (outline[2 * j + 1] - outline[2 * i + 1]) * f
            }
        }
        for (i in 1 until k / 2 - 1) tri(poly[0], poly[1], poly[2 * i], poly[2 * i + 1], poly[2 * i + 2], poly[2 * i + 3], col)
    }

    /** Capitals and figures [h] tall, their middle at (u, v); [align] -1 starts there, 1 ends there. */
    fun text(words: String, u: Double, v: Double, h: Double, col: FloatArray, align: Int = 0) {
        val k = h / 6
        var x = u - (words.length * 5.6 - 1.6) * k * (align + 1) / 2
        val y = v - h / 2
        for (ch in words) {
            val g = glyph(ch) ?: "".also { missing = ch }
            var i = 0
            while (i + 3 < g.length) {
                if (g[i] == ' ') { i++; continue }
                if (g[i + 2] == ' ') { i += 3; continue }
                val x0 = (g[i] - '0').toDouble(); val y0 = (g[i + 1] - '0').toDouble()
                val x1 = (g[i + 2] - '0').toDouble(); val y1 = (g[i + 3] - '0').toDouble()
                // Each stroke reaches half its width past its ends, so that corners are square.
                val l = hypot(x1 - x0, y1 - y0) / 0.42
                val ex = (x1 - x0) / l; val ey = (y1 - y0) / l
                line(x + (x0 - ex) * k, y + (y0 - ey) * k, x + (x1 + ex) * k, y + (y1 + ey) * k, 0.84 * k, col)
                i += 2
            }
            x += 5.6 * k
        }
    }

    /** A square bar from [a] to [b] in the aircraft's own frame, [half] of its width: a stick, a lever. */
    fun bar(a: Vec3, b: Vec3, half: Double, col: FloatArray) {
        val along = (b - a).normalized()
        val p = (along cross Vec3.Y).normalized() * half
        val q = Vec3.Y * half
        fun face(m: Vec3, side: Vec3) {
            val out = m.normalized()
            val flip = ((side cross along) dot out) < 0
            val i = if (flip) side * -1.0 else side
            for (v in listOf(a + m - i, a + m + i, b + m + i, a + m - i, b + m + i, b + m - i)) put(v.x, v.y, v.z, out.x, out.y, out.z, col)
        }
        face(p, q); face(p * -1.0, q); face(q, p); face(q * -1.0, p)
        for (v in listOf(b - p - q, b + p - q, b + p + q, b - p - q, b + p + q, b - p + q).let { if ((((p * 2.0) cross (q * 2.0)) dot along) < 0) it.reversed() else it }) put(v.x, v.y, v.z, along.x, along.y, along.z, col)
    }

    companion object {
        /**
         * Letters as lines on a grid 4 wide and 6 high, from the top left: each pair of figures is
         * a corner, and a space lifts the pen.
         */
        private fun glyph(c: Char) = when (c) {
            '0', 'O' -> "0040460600"
            '1' -> "112026"
            '2' -> "004043030646"
            '3' -> "00404606 0343"
            '4' -> "000343 4046"
            '5', 'S' -> "400003434606"
            '6' -> "400006464303"
            '7' -> "004026"
            '8' -> "0040460600 0343"
            '9' -> "430300404606"
            'A' -> "0602204246 0444"
            'B' -> "00063645443303 0030414233"
            'C' -> "40000646"
            'D' -> "00062644422000"
            'E' -> "40000646 0333"
            'F' -> "400006 0333"
            'G' -> "400006464323"
            'H' -> "0006 4046 0343"
            'I' -> "2026"
            'K' -> "0006 400346"
            'L' -> "000646"
            'M' -> "0600224046"
            'N' -> "06004640"
            'P' -> "0600404303"
            'R' -> "0600404303 2346"
            'T' -> "0040 2026"
            'U' -> "00064640"
            'V' -> "002640"
            'W' -> "0006244640"
            'X' -> "0046 4006"
            'Y' -> "002240 2226"
            '-' -> "1333"
            '+' -> "0343 2125"
            '.' -> "2526"
            '/' -> "4006"
            '%' -> "4006 0011 3546"
            ' ' -> ""
            else -> null
        }
    }
}

/** The kinds of instrument on a panel. The last four are screens. */
internal enum class Dial { AIRSPEED, MACH, ALTITUDE, CLIMB, ATTITUDE, COMPASS, LOAD, ALPHA, THRUST, FUEL, GEAR, FLIGHT_SCREEN, MAP_SCREEN, ENGINE_SCREEN, SYSTEMS_SCREEN }

/** An instrument with its middle [u] right of the pilot and [v] down the panel, [r] metres from there to its edge. */
internal class Gauge(val dial: Dial, val u: Double, val v: Double, val r: Double)

/** How the crew sits: under one clear canopy, under a framed one, or side by side on a flight deck. */
internal enum class Shell { BUBBLE, FRAMED, DECK }

/**
 * The inside of one aircraft's cockpit: its [shell], [half] its width, the colours of its panel
 * and walls, and its instruments. [hud]: it has a head-up display, a glass in front of the pilot.
 */
internal class CockpitPlan(val shell: Shell, val half: Double, val panel: FloatArray, val wall: FloatArray, val gauges: List<Gauge>, val hud: Boolean = false)

/**
 * The cockpits, for the cockpit view. The glass-cockpit aircraft have screens, the older ones
 * round dials, laid out roughly as in the real ones, and every one of them shows the flight as
 * it is. What never changes (panel, dial faces, window frames) is one mesh made with the model;
 * hands, screens' contents, stick and throttle are drawn by [live] into another.
 *
 * Positions are from the pilot's eye (x forward, y right, z down), so they fit any aircraft.
 */
internal object Cockpits {
    /** How far below straight ahead the pilot looks, degrees: enough to see the panel and the sky. */
    const val LOOK_DOWN_DEG = 7.0
    const val FOV_DEG = 60f
    /** Room for everything [live] draws; `CockpitTest` prints what each aircraft needs. */
    const val LIVE_FLOATS = 150000

    /** The head-up display's glass, from the eye: how far ahead, half its width, its top and its bottom. */
    const val GLASS_X = 0.84
    const val GLASS_HALF = 0.19
    const val GLASS_TOP = -0.135
    const val GLASS_BOTTOM = 0.165

    private fun rgb(r: Double, g: Double, b: Double, gloss: Double = 0.1) = floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat(), gloss.toFloat())
    /** Something that glows, whatever the light. */
    private fun lit(r: Double, g: Double, b: Double) = rgb(r, g, b, -1.0)

    /** The middle of the panel's top edge, from the eye, and which way down it is. */
    private val PANEL_AT = Vec3(0.83, 0.0, 0.212)
    private val PANEL_DOWN = Vec3(-0.25, 0.0, 1.0).normalized()

    private val black = rgb(0.035, 0.035, 0.04, 0.12)
    private val dark = rgb(0.075, 0.075, 0.08)
    private val bezel = rgb(0.13, 0.135, 0.14, 0.2)
    private val greyKnob = rgb(0.42, 0.43, 0.43, 0.15)
    private val white = lit(0.80, 0.81, 0.78)
    private val faint = lit(0.44, 0.46, 0.45)
    private val amber = lit(0.95, 0.62, 0.16)
    private val red = lit(0.86, 0.16, 0.10)
    private val green = lit(0.30, 0.82, 0.42)
    private val cyan = lit(0.36, 0.76, 0.88)
    private val screen = lit(0.012, 0.018, 0.022)
    private val sky = lit(0.17, 0.36, 0.55)
    private val earth = lit(0.34, 0.23, 0.13)
    private val shut = lit(0.10, 0.10, 0.10)

    /** Six flight instruments in two rows round the attitude indicator, the middle one [u] right of the pilot. */
    private fun six(u: Double, r: Double = 0.052, step: Double = 0.118): List<Gauge> = listOf(
        Gauge(Dial.AIRSPEED, u - step, 0.075, r), Gauge(Dial.ATTITUDE, u, 0.080, r * 1.15), Gauge(Dial.ALTITUDE, u + step, 0.075, r),
        Gauge(Dial.MACH, u - step, 0.195, r), Gauge(Dial.COMPASS, u, 0.205, r * 1.15), Gauge(Dial.CLIMB, u + step, 0.195, r),
    )

    /** One small dial for each engine, in [rows] rows. */
    private fun engines(n: Int, u: Double, v: Double, r: Double, rows: Int = 1): List<Gauge> {
        val across = (n + rows - 1) / rows
        return (0 until n).map { Gauge(Dial.THRUST, u + (it % across - (across - 1) / 2.0) * r * 2.25, v + (it / across) * r * 2.3, r) }
    }

    private val plans = HashMap<String, CockpitPlan>()

    @Synchronized
    fun of(spec: AircraftSpec): CockpitPlan = plans.getOrPut(spec.id) {
        // On a flight deck the eye is left of the middle by this, and the other pilot as far right of it.
        val mid = -spec.cockpit.y
        val grey = rgb(0.34, 0.365, 0.37)
        val coal = rgb(0.16, 0.167, 0.175)
        when (spec.id) {
            "asf" -> CockpitPlan(Shell.BUBBLE, 0.43, coal, rgb(0.33, 0.345, 0.355), listOf(
                Gauge(Dial.SYSTEMS_SCREEN, -0.255, 0.115, 0.086), Gauge(Dial.MAP_SCREEN, 0.0, 0.140, 0.108), Gauge(Dial.ENGINE_SCREEN, 0.255, 0.115, 0.086),
                Gauge(Dial.ATTITUDE, -0.255, 0.265, 0.042), Gauge(Dial.GEAR, 0.255, 0.255, 0.035)), hud = true)
            "swb" -> CockpitPlan(Shell.DECK, 1.02, grey, rgb(0.37, 0.395, 0.395), listOf(
                Gauge(Dial.FLIGHT_SCREEN, 0.0, 0.098, 0.082), Gauge(Dial.MAP_SCREEN, 0.0, 0.275, 0.082),
                Gauge(Dial.AIRSPEED, -0.150, 0.080, 0.048), Gauge(Dial.MACH, -0.150, 0.190, 0.048), Gauge(Dial.ALTITUDE, 0.150, 0.080, 0.048), Gauge(Dial.CLIMB, 0.150, 0.190, 0.048),
                Gauge(Dial.FLIGHT_SCREEN, 2 * mid, 0.098, 0.082), Gauge(Dial.MAP_SCREEN, 2 * mid, 0.275, 0.082),
                Gauge(Dial.AIRSPEED, 2 * mid - 0.150, 0.080, 0.048), Gauge(Dial.ALTITUDE, 2 * mid + 0.150, 0.080, 0.048),
                Gauge(Dial.FUEL, mid, 0.235, 0.040), Gauge(Dial.GEAR, mid - 0.74, 0.090, 0.034)) + engines(4, mid, 0.060, 0.034, 2))
            "fwb" -> CockpitPlan(Shell.DECK, 1.10, coal, rgb(0.33, 0.345, 0.35), listOf(0.0, 2 * mid).flatMap { u -> listOf(
                Gauge(Dial.FLIGHT_SCREEN, u - 0.092, 0.100, 0.084), Gauge(Dial.MAP_SCREEN, u + 0.092, 0.100, 0.084),
                Gauge(Dial.SYSTEMS_SCREEN, u - 0.092, 0.282, 0.084), Gauge(Dial.ENGINE_SCREEN, u + 0.092, 0.282, 0.084)) } +
                listOf(Gauge(Dial.FUEL, mid, 0.075, 0.045), Gauge(Dial.GEAR, mid, 0.190, 0.034), Gauge(Dial.ALTITUDE, -0.245, 0.075, 0.045), Gauge(Dial.AIRSPEED, -0.245, 0.185, 0.045)))
            "m3r" -> CockpitPlan(Shell.FRAMED, 0.43, rgb(0.15, 0.155, 0.16), rgb(0.30, 0.315, 0.315), six(0.0) + listOf(
                Gauge(Dial.ALPHA, -0.232, 0.075, 0.042), Gauge(Dial.LOAD, -0.232, 0.180, 0.042), Gauge(Dial.GEAR, -0.342, 0.090, 0.034)) +
                engines(4, 0.262, 0.195, 0.034, 2) + Gauge(Dial.FUEL, 0.250, 0.075, 0.042))
            "m3b" -> CockpitPlan(Shell.DECK, 1.05, rgb(0.40, 0.43, 0.435), rgb(0.40, 0.44, 0.44), six(0.0) + six(2 * mid) + engines(6, mid, 0.060, 0.030, 2) + listOf(
                Gauge(Dial.FUEL, mid, 0.225, 0.042), Gauge(Dial.ALPHA, -0.232, 0.075, 0.042), Gauge(Dial.LOAD, -0.232, 0.185, 0.042), Gauge(Dial.GEAR, -0.342, 0.090, 0.034)))
            "hb" -> CockpitPlan(Shell.DECK, 1.08, rgb(0.31, 0.335, 0.33), rgb(0.35, 0.39, 0.37), six(0.0) + six(2 * mid) + engines(8, mid, 0.055, 0.0275, 2) + listOf(
                Gauge(Dial.FUEL, mid, 0.225, 0.042), Gauge(Dial.LOAD, -0.232, 0.075, 0.042), Gauge(Dial.ALPHA, -0.232, 0.180, 0.042), Gauge(Dial.GEAR, -0.342, 0.090, 0.034)))
            else -> CockpitPlan(Shell.FRAMED, 0.38, rgb(0.37, 0.39, 0.39), rgb(0.40, 0.42, 0.41), six(0.0) + listOf(
                Gauge(Dial.ALPHA, -0.228, 0.075, 0.042), Gauge(Dial.LOAD, -0.228, 0.180, 0.042), Gauge(Dial.THRUST, 0.228, 0.075, 0.042), Gauge(Dial.FUEL, 0.228, 0.180, 0.042), Gauge(Dial.GEAR, 0.320, 0.085, 0.030)))
        }
    }

    /** Puts [pen] on the instrument panel in front of an eye at [e]. */
    fun onPanel(pen: Pen, e: Vec3) = pen.on(e + PANEL_AT, Vec3.Y, PANEL_DOWN)

    // ---- The parts that never move -------------------------------------------------------------

    /** The mesh of everything that stays as it is, round an eye at [e]. */
    fun build(spec: AircraftSpec, e: Vec3): Part {
        val plan = of(spec)
        val deck = plan.shell == Shell.DECK
        val wall = plan.wall.shade(1.4f)
        val panel = plan.panel.shade(1.35f)
        val m = MeshBuilder()
        val w = plan.half
        val mid = if (deck) 0.0 else e.y
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, y, e.z + z)
        /** A flat piece whose lit side is towards the pilot. */
        fun MeshBuilder.inner(a: Vec3, b: Vec3, c: Vec3, d: Vec3, col: FloatArray) {
            val facing = ((b - a) cross (c - a)) dot (e + Vec3(0.0, 0.0, 0.1) - a)
            if (facing >= 0) quad(a, b, c, d, col) else quad(a, d, c, b, col)
        }

        // Glare shield: black, arched a little, from its lip out to where the nose would show.
        val strips = if (deck) 16 else 10
        fun arch(k: Int) = (2.0 * k / strips - 1).let { y -> Pair(mid + y * w, 0.018 * (if (deck) y * y * y * y else y * y)) }
        for (k in 0 until strips) {
            val (y0, z0) = arch(k); val (y1, z1) = arch(k + 1)
            m.inner(p(0.795, y0, 0.186 + z0), p(0.795, y1, 0.186 + z1), p(1.25, y1, 0.246 + z1), p(1.25, y0, 0.246 + z0), black)
            m.inner(p(0.795, y0, 0.186 + z0), p(0.795, y1, 0.186 + z1), p(0.80, y1, 0.206 + z1), p(0.80, y0, 0.206 + z0), rgb(0.06, 0.06, 0.065))
        }
        // Panel, the space for the legs under it, floor, walls and the bulkhead behind.
        m.inner(p(0.832, mid - w, 0.20), p(0.832, mid + w, 0.20), p(0.735, mid + w, 0.592), p(0.735, mid - w, 0.592), panel)
        m.inner(p(0.735, mid - w, 0.592), p(0.735, mid + w, 0.592), p(1.05, mid + w, 0.95), p(1.05, mid - w, 0.95), black)
        m.inner(p(1.05, mid - w, 0.95), p(1.05, mid + w, 0.95), p(-0.7, mid + w, 0.95), p(-0.7, mid - w, 0.95), dark)
        m.inner(p(-0.7, mid - w, 0.15), p(-0.7, mid + w, 0.15), p(-0.7, mid + w, 0.95), p(-0.7, mid - w, 0.95), wall)
        val sill = wall.shade(0.8f)
        for (s in listOf(-1.0, 1.0)) {
            val y = mid + s * w
            m.inner(p(0.80, y, 0.185), p(-0.7, y, 0.150), p(-0.7, y, 0.95), p(0.80, y, 0.95), wall)
            m.inner(p(1.25, y, 0.265), p(0.80, y, 0.205), p(0.80, y, 0.95), p(1.25, y, 0.95), wall)
            // The rail the canopy or the window sits on.
            m.box(p(0.05, y + s * 0.01, 0.174), Vec3(0.75, 0.030, 0.018), sill)
            if (!deck || s < 0) console(m, p(0.05, y - s * 0.085, 0.50), 0.50, 0.082, wall)
        }
        if (deck) {
            console(m, p(0.32, 0.0, 0.50), 0.36, 0.15, wall)
            flightDeck(m, e, w, wall)
        } else {
            // The headrest, for when the pilot looks round.
            m.box(p(-0.36, e.y, 0.02), Vec3(0.06, 0.13, 0.14), black)
            m.box(p(-0.42, e.y, 0.50), Vec3(0.07, 0.22, 0.40), dark)
        }
        if (plan.shell == Shell.FRAMED) framedCanopy(m, e, w, wall.shade(0.62f))
        if (plan.shell == Shell.BUBBLE) {
            val hoop = (0..10).map { val a = PI * it / 10; p(-0.42, e.y - w * cos(a), 0.15 - 0.62 * sin(a)) }
            for (i in 0 until 10) m.cylinder(hoop[i], hoop[i + 1], 0.024, dark, 6)
        }
        if (plan.hud) {
            // The head-up display's glass, held at its sides, over its projector.
            val rim = rgb(0.055, 0.06, 0.06, 0.2)
            for (s in listOf(-1.0, 1.0)) m.cylinder(p(GLASS_X + 0.06, e.y + s * GLASS_HALF, 0.20), p(GLASS_X, e.y + s * GLASS_HALF, GLASS_TOP), 0.0045, rim, 6)
            m.cylinder(p(GLASS_X, e.y - GLASS_HALF, GLASS_TOP), p(GLASS_X, e.y + GLASS_HALF, GLASS_TOP), 0.0025, rim, 6)
            m.box(p(0.90, e.y, 0.195), Vec3(0.10, 0.125, 0.020), rim)
        }

        val pen = Pen(FloatArray(200000))
        onPanel(pen, e)
        // Shade under the glare shield, and the joints between the panel's plates.
        pen.lift = 0.001
        for (i in 0..3) pen.rect(mid - e.y - w, 0.0, mid - e.y + w, 0.030 - 0.007 * i, panel.shade(0.80f - 0.14f * i)).also { pen.lift += 0.0004 }
        for (g in plan.gauges) face(pen, spec, g)
        return Part(PartKind.COCKPIT, m.build() + pen.build())
    }

    /** A box of switches with its middle at [c]: along the cockpit's side, or between the seats. */
    private fun console(m: MeshBuilder, c: Vec3, long: Double, half: Double, wall: FloatArray) {
        m.box(c + Vec3(0.0, 0.0, 0.2), Vec3(long, half, 0.2), wall.shade(0.8f))
        val rows = (long / 0.075).toInt()
        val across = if (half > 0.1) 4 else 2
        for (i in 0 until rows) {
            val x = c.x - long + (i + 0.5) * 2 * long / rows
            m.box(Vec3(x, c.y, c.z - 0.002), Vec3(long / rows * 0.92, half * 0.92, 0.003), dark)
            for (j in 0 until across) for (k in -1..1) {
                val y = c.y + (j + 0.5 - across / 2.0) * 2 * half / across
                val pick = (i * 7 + j * 5 + k * 3 + 9) % 6
                if (pick == 0) continue
                val at = Vec3(x + k * long / rows * 0.55, y, c.z - 0.012)
                if (pick < 3) m.cylinder(at + Vec3(0.0, 0.0, 0.008), at, 0.009, greyKnob, 8)
                else m.box(at, Vec3(0.004, 0.004, 0.010), if (pick == 5) greyKnob else bezel)
            }
        }
    }

    /** Window posts and roof of a flight deck, whose middle is at y = 0. */
    private fun flightDeck(m: MeshBuilder, e: Vec3, w: Double, wall: FloatArray) {
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, y, e.z + z)
        val post = wall.shade(0.72f)
        // Along the foot of the windows and along their tops: middle, front corner, side, back.
        val foot = listOf(p(1.12, 0.0, 0.225), p(0.80, 0.93 * w, 0.185), p(0.16, w, 0.17), p(-0.32, w, 0.16))
        val top = listOf(p(0.76, 0.0, -0.330), p(0.60, 0.80 * w, -0.315), p(0.13, 0.86 * w, -0.33), p(-0.32, 0.86 * w, -0.33))
        fun Vec3.other() = Vec3(x, -y, z)
        for (i in 0..3) {
            m.cylinder(foot[i], top[i], if (i == 0) 0.017 else 0.022, post, 8)
            if (i > 0) m.cylinder(foot[i].other(), top[i].other(), 0.022, post, 8)
            if (i < 3) for (mirror in listOf(false, true)) {
                val a = top[i].let { if (mirror) it.other() else it }; val b = top[i + 1].let { if (mirror) it.other() else it }
                m.cylinder(a, b, 0.026, post, 8)
                // The roof over it, up to the middle.
                val za = e.z - 0.42 - 0.02 * i; val zb = za - 0.02
                val a1 = Vec3(a.x - 0.10, a.y * 0.55, za); val b1 = Vec3(b.x - 0.10, b.y * 0.55, zb)
                roof(m, a, b, b1, a1, wall.shade(0.75f))
                roof(m, a1, b1, Vec3(b1.x, 0.0, zb - 0.01), Vec3(a1.x, 0.0, za - 0.01), wall.shade(0.75f))
            }
        }
        for (s in listOf(-1.0, 1.0)) roof(m, p(-0.32, s * 0.86 * w, -0.33), p(-0.70, s * 0.86 * w, -0.44), p(-0.70, 0.0, -0.49), p(-0.42, s * 0.473 * w, -0.48), wall.shade(0.75f))
        roof(m, p(-0.42, -0.473 * w, -0.48), p(-0.42, 0.0, -0.49), p(-0.70, 0.0, -0.49), p(-0.42, 0.473 * w, -0.48), wall.shade(0.75f))
        for (s in listOf(-1.0, 1.0)) roof(m, p(-0.32, s * w, 0.17), p(-0.70, s * w, 0.17), p(-0.70, s * 0.86 * w, -0.44), p(-0.32, s * 0.86 * w, -0.33), wall)
        roof(m, p(-0.70, -w, 0.16), p(-0.70, w, 0.16), p(-0.70, w, -0.50), p(-0.70, -w, -0.50), wall)
        // The overhead panel, between the seats.
        m.box(p(0.28, 0.0, -0.40), Vec3(0.24, 0.22, 0.022), dark)
        for (i in 0..6) for (j in 0..7) if ((i * 5 + j * 3) % 4 != 0) m.box(p(0.08 + 0.065 * i, -0.175 + 0.05 * j, -0.370), Vec3(0.005, 0.005, 0.010), greyKnob)
    }

    /** A flat piece facing down and in, towards someone in the seat. */
    private fun roof(m: MeshBuilder, a: Vec3, b: Vec3, c: Vec3, d: Vec3, col: FloatArray) {
        val inside = Vec3((a.x + c.x) / 2 * 0.5 + 0.5 * a.x, 0.0, max(a.z, c.z) + 0.6)
        if ((((b - a) cross (c - a)) dot (inside - a)) >= 0) m.quad(a, b, c, d, col) else m.quad(a, d, c, b, col)
    }

    /** The vee of a high-speed aircraft's windscreen, and the hoop where the canopy shuts against it. */
    private fun framedCanopy(m: MeshBuilder, e: Vec3, w: Double, col: FloatArray) {
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, e.y + y, e.z + z)
        val hoop = (0..10).map { val a = PI * it / 10; val up = sin(a); p(0.46 - 0.10 * up, -w * cos(a) * (1 - 0.12 * up), 0.16 - 0.50 * up) }
        for (i in 0 until 10) m.cylinder(hoop[i], hoop[i + 1], 0.015, col, 8)
        m.cylinder(p(1.20, 0.0, 0.24), hoop[5], 0.009, col, 8)
        for (s in listOf(-1.0, 1.0)) m.cylinder(p(1.20, 0.0, 0.24), p(0.46, s * w, 0.165), 0.012, col, 8)
        val back = (0..10).map { val a = PI * it / 10; p(-0.42, -w * cos(a), 0.15 - 0.56 * sin(a)) }
        for (i in 0 until 10) m.cylinder(back[i], back[i + 1], 0.024, col, 8)
        for (i in listOf(3, 7)) m.cylinder(hoop[i], back[i], 0.018, col, 8)
    }

    // ---- Dials -----------------------------------------------------------------------------------

    /** What a round dial reads: from [lo] to [hi] over the angles [from] to [to], numbered every [step], numbers divided by [per]. */
    private class Scale(val lo: Double, val hi: Double, val step: Double, val name: String, val per: Double = 1.0, val from: Double = -2.4, val to: Double = 2.4, val limit: Double = Double.MAX_VALUE) {
        fun angle(v: Double) = from + (to - from) * ((v - lo) / (hi - lo)).coerceIn(-0.01, 1.01)
    }

    private val scales = HashMap<Pair<String, Dial>, Scale?>()

    private fun scale(spec: AircraftSpec, d: Dial): Scale? = synchronized(scales) {
        scales.getOrPut(spec.id to d) {
            when (d) {
                Dial.AIRSPEED -> Scale(0.0, ceil(spec.maxEquivalentKt * 1.1 / 100) * 100, 100.0, "KNOTS", 100.0, limit = spec.maxEquivalentKt)
                Dial.MACH -> if (spec.maxMach < 1.5) Scale(0.0, 1.4, 0.2, "MACH", limit = spec.maxMach) else ceil(spec.maxMach + 0.2).let { Scale(0.0, it, if (it > 2.5) 1.0 else 0.5, "MACH", limit = spec.maxMach) }
                Dial.CLIMB -> Scale(-6000.0, 6000.0, 2000.0, "CLIMB", 1000.0, from = -PI / 2 - 2.6, to = -PI / 2 + 2.6)
                Dial.LOAD -> Scale(-2.0, ceil(spec.maxLoadFactor) + 1, 1.0, "G", limit = spec.maxLoadFactor)
                Dial.ALPHA -> Scale(-5.0, 25.0, 5.0, "ALPHA")
                Dial.THRUST -> Scale(0.0, 100.0, 20.0, "THRUST", 10.0)
                Dial.FUEL -> Scale(0.0, 100.0, 20.0, if (spec.engineKind == EngineKind.ROCKET) "PROP" else "FUEL", 10.0)
                else -> null
            }
        }
    }

    private fun figure(v: Double) = if (abs(v - v.roundToInt()) < 0.01) v.roundToInt().toString() else "%.1f".figures(v).removePrefix("0")

    /** What doesn't move on an instrument: its case, its face, its figures. */
    private fun face(pen: Pen, spec: AircraftSpec, g: Gauge) {
        val r = g.r
        pen.at(g.u, g.v)
        if (g.dial >= Dial.FLIGHT_SCREEN) {
            pen.lift = 0.003
            pen.rect(-r * 1.13, -r * 1.13, r * 1.13, r * 1.13, bezel)
            pen.lift = 0.004
            // The keys round a screen's edge.
            for (i in -2..2) for (s in listOf(-1.0, 1.0)) {
                pen.rect(i * r * 0.36 - r * 0.10, s * r * 1.075 - r * 0.028, i * r * 0.36 + r * 0.10, s * r * 1.075 + r * 0.028, dark)
                pen.rect(s * r * 1.075 - r * 0.028, i * r * 0.36 - r * 0.10, s * r * 1.075 + r * 0.028, i * r * 0.36 + r * 0.10, dark)
            }
            pen.rect(-r, -r, r, r, screen)
            return
        }
        if (g.dial == Dial.GEAR) {
            pen.lift = 0.003
            pen.rect(-r, -r * 1.25, r, r * 1.1, dark)
            pen.lift = 0.004
            pen.text("GEAR", 0.0, -r * 0.95, r * 0.34, white)
            return
        }
        pen.lift = 0.003
        pen.ring(0.0, r * 1.10, bezel)
        pen.lift = 0.004
        pen.ring(0.0, r, black)
        for (a in listOf(PI / 4, 3 * PI / 4, 5 * PI / 4, 7 * PI / 4)) {
            pen.at(g.u + 1.16 * r * sin(a), g.v - 1.16 * r * cos(a), a)
            pen.ring(0.0, r * 0.05, greyKnob, segments = 6)
        }
        pen.at(g.u, g.v)
        pen.lift = 0.005
        val small = r < 0.036
        if (g.dial == Dial.ALTITUDE) {
            for (i in 0 until 50) pen.ray(2 * PI * i / 50, r * (if (i % 5 == 0) 0.80 else 0.88), r * 0.96, r * (if (i % 5 == 0) 0.035 else 0.02), white)
            for (i in 0..9) { val a = 2 * PI * i / 10; pen.text("$i", 0.64 * r * sin(a), -0.64 * r * cos(a), r * 0.21, white) }
            pen.text("ALT", 0.0, -r * 0.30, r * 0.13, faint)
        }
        val s = scale(spec, g.dial) ?: return
        val steps = ((s.hi - s.lo) / s.step).roundToInt()
        for (i in 0..steps) {
            val v = s.lo + i * s.step
            val a = s.angle(v)
            pen.ray(a, r * 0.78, r * 0.96, r * 0.045, white)
            if (i < steps && !small) for (k in 1..4) pen.ray(s.angle(v + s.step * k / 5), r * 0.88, r * 0.96, r * 0.022, white)
            // Every other figure where they would touch.
            val crowded = steps > 9
            if (small && i % 5 != 0 || crowded && i % 2 == 1) continue
            pen.text(figure(v / s.per), 0.58 * r * sin(a), -0.58 * r * cos(a), r * (if (small) 0.28 else 0.20), white)
        }
        if (s.limit < s.hi) pen.ring(r * 0.90, r * 0.98, red, s.angle(s.limit), s.angle(s.hi))
        if (g.dial == Dial.CLIMB) pen.text("CLIMB", r * 0.30, 0.0, r * 0.13, faint)
        else pen.text(s.name, 0.0, r * (if (small) 0.72 else 0.66), r * (if (small) 0.20 else 0.14), faint)
    }

    // ---- What moves --------------------------------------------------------------------------------

    /**
     * Draws every hand and screen as [t] has them, and the stick and throttle, for an eye at [e].
     * Instruments whose place (from the eye) isn't [seen] are left out: the other pilot's, mostly.
     */
    fun live(spec: AircraftSpec, t: Telemetry, e: Vec3, pen: Pen, seen: (Vec3) -> Boolean = { true }) {
        val plan = of(spec)
        pen.clear()
        onPanel(pen, e)
        for (g in plan.gauges) if (seen(PANEL_AT + Vec3.Y * g.u + PANEL_DOWN * g.v)) show(pen, spec, t, g)
        controls(pen, spec, t, e, plan)
    }

    private fun value(d: Dial, spec: AircraftSpec, t: Telemetry) = when (d) {
        Dial.AIRSPEED -> t.calibratedKt
        Dial.MACH -> t.mach
        Dial.CLIMB -> t.verticalSpeedFpm
        Dial.LOAD -> t.loadFactor
        Dial.ALPHA -> t.alphaDeg
        Dial.THRUST -> thrust(spec, t)
        Dial.FUEL -> 100 * t.fuelKg / t.fuelCapacityKg
        else -> 0.0
    }

    /** Percent of the most the engines give at sea level. */
    private fun thrust(spec: AircraftSpec, t: Telemetry) = (100 * t.thrustN / spec.thrustWetN).coerceIn(0.0, 130.0)

    private fun show(pen: Pen, spec: AircraftSpec, t: Telemetry, g: Gauge) {
        val r = g.r
        pen.at(g.u, g.v)
        pen.lift = 0.006
        when (g.dial) {
            Dial.ATTITUDE -> {
                attitude(pen, t, circle, r * 0.92, g)
                pen.lift = 0.009
                pen.at(g.u, g.v)
                for (deg in listOf(-60, -30, 0, 30, 60)) pen.ray(Math.toRadians(deg.toDouble()), r * 0.92, r * 1.02, r * 0.05, white)
                pen.at(g.u, g.v, -Math.toRadians(t.rollDeg))
                pen.tri(0.0, -r * 0.90, -r * 0.09, -r * 0.72, r * 0.09, -r * 0.72, white)
            }
            Dial.COMPASS -> compass(pen, t, g, r * 0.95, faint)
            Dial.ALTITUDE -> {
                val ft = max(t.altitudeFt, 0.0)
                pen.rect(-r * 0.42, r * 0.17, r * 0.42, r * 0.47, dark)
                pen.lift = 0.007
                pen.text(((ft / 10).toInt() * 10).toString(), r * 0.36, r * 0.32, r * 0.19, white, align = 1)
                pen.ray(2 * PI * (ft % 100000) / 100000, 0.0, r * 0.45, r * 0.09, white, r * 0.05)
                pen.lift = 0.008
                pen.ray(2 * PI * (ft % 1000) / 1000, -r * 0.15, r * 0.88, r * 0.06, white, r * 0.02)
                pen.ring(0.0, r * 0.08, bezel, segments = 10)
            }
            Dial.GEAR -> for (leg in legs) {
                // One lamp a leg: green locked down, red on the way, out when up.
                pen.at(g.u + leg.first * r, g.v + leg.second * r)
                pen.ring(0.0, r * 0.22, if (t.gearPosition >= 1.0) green else if (t.gearPosition <= 0.0) shut else red, segments = 12)
            }
            Dial.FLIGHT_SCREEN -> flightScreen(pen, t, g)
            Dial.MAP_SCREEN -> mapScreen(pen, t, g)
            Dial.ENGINE_SCREEN -> engineScreen(pen, spec, t, g)
            Dial.SYSTEMS_SCREEN -> systemsScreen(pen, spec, t, g)
            else -> {
                val s = scale(spec, g.dial) ?: return
                pen.ray(s.angle(value(g.dial, spec, t)), -r * 0.18, r * 0.86, r * 0.07, white, r * 0.02)
                pen.lift = 0.007
                pen.ring(0.0, r * 0.10, bezel, segments = 10)
            }
        }
    }

    private val legs = listOf(0.0 to -0.35, -0.5 to 0.45, 0.5 to 0.45)
    private val circle = DoubleArray(56) { val a = 2 * PI * (it / 2) / 28; if (it % 2 == 0) sin(a) else -cos(a) }
    private val square = doubleArrayOf(-1.0, -1.0, 1.0, -1.0, 1.0, 1.0, -1.0, 1.0)
    private val scaled = HashMap<Int, DoubleArray>()

    /** Sky over ground in a shape [size] times [outline], with a pitch ladder; 30 degrees from the middle to the edge. */
    private fun attitude(pen: Pen, t: Telemetry, outline: DoubleArray, size: Double, g: Gauge) {
        val shape = scaled.getOrPut(outline.size * 100000 + (size * 10000).roundToInt()) { DoubleArray(outline.size) { outline[it] * size } }
        val roll = -Math.toRadians(t.rollDeg)
        val perDeg = size / 30
        pen.at(g.u, g.v)
        pen.below(shape, -9.0, 0.0, sky)
        pen.lift += 0.001
        // Nose up, and the horizon goes down the picture.
        pen.below(shape, (t.pitchDeg * perDeg).coerceIn(-size * 0.88, size * 0.88), roll, earth)
        pen.lift += 0.001
        pen.at(g.u, g.v, roll)
        for (deg in -90..90 step 5) {
            val v = (t.pitchDeg - deg) * perDeg
            if (abs(v) > size * 0.80) continue
            val reach = sqrt(size * size * 0.88 - v * v)
            val long = when { deg == 0 -> size; deg % 10 == 0 -> size * 0.34; else -> size * 0.16 }
            val u = min(long, reach)
            pen.line(-u, v, u, v, size * 0.022, white)
        }
        pen.lift += 0.0006
        pen.at(g.u, g.v)
        // The aircraft: fixed, while the world moves behind it.
        for (s in SIDES) { pen.line(s * size * 0.62, 0.0, s * size * 0.24, 0.0, size * 0.055, amber); pen.line(s * size * 0.24, 0.0, s * size * 0.12, size * 0.13, size * 0.045, amber) }
        pen.rect(-size * 0.03, -size * 0.03, size * 0.03, size * 0.03, amber)
    }

    private val SIDES = doubleArrayOf(-1.0, 1.0)
    private val POINTS = arrayOf("N", "3", "6", "E", "12", "15", "S", "21", "24", "W", "30", "33")

    /** Which way the airfield is from the nose, radians clockwise, and how far, metres. */
    private fun home(t: Telemetry): Pair<Double, Double> {
        val way = AirportSight.CENTRE - t.position
        return atan2(way.y, way.x) - Math.toRadians(t.headingDeg) to hypot(way.x, way.y)
    }

    /** A compass card that turns under a fixed mark, with a hand to the airfield. */
    private fun compass(pen: Pen, t: Telemetry, g: Gauge, r: Double, marks: FloatArray) {
        val base = pen.lift
        for (i in 0 until 36) {
            val a = Math.toRadians(i * 10 - t.headingDeg)
            pen.at(g.u, g.v)
            pen.ray(a, r * (if (i % 3 == 0) 0.82 else 0.89), r * 0.97, r * 0.022, if (i % 3 == 0) white else marks)
            if (i % 3 != 0) continue
            pen.at(g.u + r * 0.68 * sin(a), g.v - r * 0.68 * cos(a), a)
            pen.text(POINTS[i / 3], 0.0, 0.0, r * 0.17, white)
        }
        pen.lift = base + 0.001
        pen.at(g.u, g.v, home(t).first)
        pen.line(0.0, r * 0.50, 0.0, -r * 0.38, r * 0.045, cyan)
        pen.tri(0.0, -r * 0.56, -r * 0.09, -r * 0.36, r * 0.09, -r * 0.36, cyan)
        pen.lift = base + 0.002
        pen.at(g.u, g.v)
        pen.line(0.0, -r * 1.0, 0.0, -r * 0.80, r * 0.05, amber)
        pen.line(0.0, -r * 0.14, 0.0, r * 0.20, r * 0.05, amber)
        pen.line(-r * 0.16, 0.0, r * 0.16, 0.0, r * 0.05, amber)
        pen.line(-r * 0.07, r * 0.17, r * 0.07, r * 0.17, r * 0.04, amber)
    }

    private fun flightScreen(pen: Pen, t: Telemetry, g: Gauge) {
        val r = g.r
        attitude(pen, t, square, r * 0.98, g)
        pen.at(g.u, g.v)
        pen.lift = 0.0094
        val back = screen
        pen.rect(-r * 0.98, -r * 0.13, -r * 0.52, r * 0.13, back); pen.rect(r * 0.42, -r * 0.13, r * 0.98, r * 0.13, back)
        pen.rect(-r * 0.24, -r * 0.98, r * 0.24, -r * 0.74, back)
        pen.rect(-r * 0.98, r * 0.76, r * 0.98, r * 0.98, back)
        pen.lift = 0.0100
        val h = r * 0.17
        pen.text(t.calibratedKt.roundToInt().toString(), -r * 0.56, 0.0, h, white, 1)
        pen.text(t.altitudeFt.roundToInt().toString(), r * 0.95, 0.0, if (t.altitudeFt > 99999) h * 0.8 else h, white, 1)
        pen.text("%03d".figures(t.headingDeg.roundToInt() % 360), 0.0, -r * 0.86, h, white)
        pen.text("M%.2f".figures(t.mach), -r * 0.92, r * 0.87, h * 0.85, green, -1)
        pen.text("%+d".figures((t.verticalSpeedFpm / 100).roundToInt() * 100), r * 0.92, r * 0.87, h * 0.85, green, 1)
    }

    private fun mapScreen(pen: Pen, t: Telemetry, g: Gauge) {
        val r = g.r
        val rose = r * 0.80
        val v0 = g.v + r * 0.08
        compass(pen, t, Gauge(g.dial, g.u, v0, r), rose, faint)
        val (turn, away) = home(t)
        // The smallest range that has the airfield on the map.
        val nm = away / 1852
        val range = RANGES.firstOrNull { it > nm } ?: RANGES.last()
        pen.at(g.u, v0)
        pen.lift = 0.006
        pen.ring(rose * 0.40, rose * 0.415, faint)
        // The runway, north and south, where it is on the map.
        val out = rose * 0.80 * min(nm / range, 1.0)
        pen.at(g.u + out * sin(turn), v0 - out * cos(turn), -Math.toRadians(t.headingDeg))
        pen.lift = 0.009
        pen.rect(-r * 0.03, -r * 0.09, r * 0.03, r * 0.09, green)
        pen.at(g.u, g.v)
        val h = r * 0.125
        pen.rect(-r * 0.20, -r * 0.98, r * 0.20, -r * 0.80, screen)
        pen.lift = 0.0095
        pen.text("%03d".figures(t.headingDeg.roundToInt() % 360), 0.0, -r * 0.88, h, white)
        pen.text("HOME", -r * 0.94, -r * 0.88, h * 0.8, cyan, -1)
        pen.text((if (nm < 100) "%.1f" else "%.0f").figures(nm), -r * 0.94, -r * 0.70, h, cyan, -1)
        pen.text("RNG", r * 0.94, -r * 0.88, h * 0.8, faint, 1)
        pen.text(range.toString(), r * 0.94, -r * 0.70, h, white, 1)
        pen.text("GS", -r * 0.94, r * 0.72, h * 0.8, faint, -1)
        pen.text(t.groundKt.roundToInt().toString(), -r * 0.94, r * 0.89, h, white, -1)
    }

    private val RANGES = intArrayOf(5, 10, 20, 40, 80, 160, 320, 640)

    private fun engineScreen(pen: Pen, spec: AircraftSpec, t: Telemetry, g: Gauge) {
        val r = g.r
        val h = r * 0.15
        val power = thrust(spec, t)
        pen.text("THRUST", 0.0, -r * 0.86, h * 0.8, faint)
        val n = spec.engineCount
        val room = r * 1.7 / n
        for (i in 0 until n) {
            pen.at(g.u + (i + 0.5 - n / 2.0) * room, g.v - r * 0.36)
            val rad = min(room * 0.40, r * 0.36)
            pen.ring(rad * 0.86, rad, faint, -2.2, 2.2)
            pen.ring(rad * 0.62, rad * 0.84, if (t.afterburner > 0.05) amber else green, -2.2, -2.2 + 4.4 * min(power / 100, 1.0))
            pen.text(power.roundToInt().toString(), 0.0, rad * 0.62, max(rad * 0.42, h * 0.7), white)
        }
        pen.at(g.u, g.v)
        row(pen, r, 0.24, "FUEL", "%.0f".figures(t.fuelKg), if (t.fuelKg < 0.15 * t.fuelCapacityKg) amber else white)
        pen.frame(-r * 0.90, r * 0.38, r * 0.90, r * 0.50, r * 0.012, faint)
        pen.rect(-r * 0.88, r * 0.40, -r * 0.88 + r * 1.76 * (t.fuelKg / t.fuelCapacityKg).coerceIn(0.0, 1.0), r * 0.48, green)
        row(pen, r, 0.68, "BURNER", if (t.afterburner > 0.05) "ON" else "OFF", if (t.afterburner > 0.05) amber else white)
        row(pen, r, 0.88, "MACH", "%.2f".figures(t.mach), white)
    }

    private fun systemsScreen(pen: Pen, spec: AircraftSpec, t: Telemetry, g: Gauge) {
        val r = g.r
        val gear = when { t.gearPosition >= 1.0 -> "DOWN"; t.gearPosition <= 0.0 -> "UP"; else -> "MOVING" }
        row(pen, r, -0.84, "GEAR", gear, if (t.gearPosition >= 1.0) green else if (t.gearPosition <= 0.0) white else amber)
        row(pen, r, -0.60, "FLAPS", if (t.flapPosition < 0.02) "UP" else "%.0f%%".figures(100 * t.flapPosition), if (t.flapPosition < 0.02) white else green)
        row(pen, r, -0.36, "BRAKE", if (t.brakes) "ON" else "OFF", if (t.brakes) amber else white)
        row(pen, r, -0.12, "AIRBRK", if (t.speedBrakePosition > 0.02) "OUT" else "IN", if (t.speedBrakePosition > 0.02) amber else white)
        row(pen, r, 0.16, "G", "%.1f".figures(t.loadFactor), if (t.loadFactor > spec.maxLoadFactor) red else white)
        row(pen, r, 0.40, "ALPHA", "%.0f".figures(t.alphaDeg), if (t.stallWarning) red else white)
        row(pen, r, 0.64, "CLIMB", "%+d".figures((t.verticalSpeedFpm / 100).roundToInt() * 100), white)
        row(pen, r, 0.88, "RADAR", if (t.heightAboveGroundM < 1524) "%.0f".figures(t.heightAboveGroundM / 0.3048) else "----", white)
    }

    private fun row(pen: Pen, r: Double, v: Double, name: String, value: String, col: FloatArray) {
        pen.text(name, -r * 0.92, r * v, r * 0.125, faint, -1)
        pen.text(value, r * 0.92, r * v, r * 0.145, col, 1)
    }

    /** The stick moves with the controls, and the throttle with the engines. */
    private fun controls(pen: Pen, spec: AircraftSpec, t: Telemetry, e: Vec3, plan: CockpitPlan) {
        val back = -t.elevatorRad / spec.elevatorMax * 0.05
        val side = t.aileronRad / spec.aileronMax * 0.05
        val grip = black
        fun stick(foot: Vec3, high: Double, move: Double) {
            val top = foot + Vec3(-back * move, side * move, -high)
            pen.bar(foot, top, 0.010, bezel)
            pen.bar(top, top + (top - foot).normalized() * 0.11, 0.019, grip)
        }
        if (plan.shell == Shell.BUBBLE) stick(e + Vec3(0.22, plan.half - 0.09, 0.50), 0.05, 0.4)
        else stick(e + Vec3(0.40, 0.0, 0.92), 0.40, 1.0)
        // Levers: one, or one for each two engines, on the left console or between the seats.
        val levers = if (plan.shell == Shell.DECK) (spec.engineCount + 1) / 2 else 1
        val at = if (plan.shell == Shell.DECK) Vec3(e.x + 0.35, 0.0, e.z + 0.49) else e + Vec3(0.20, -plan.half + 0.085, 0.49)
        val lean = (t.throttle - 0.5) * 1.1
        for (i in 0 until levers) {
            val foot = at + Vec3(0.0, (i - (levers - 1) / 2.0) * 0.045, 0.0)
            val top = foot + Vec3(sin(lean), 0.0, -cos(lean)) * 0.12
            pen.bar(foot, top, 0.006, bezel)
            pen.bar(top - Vec3(0.022, 0.0, 0.0), top + Vec3(0.022, 0.0, 0.0), 0.017, grip)
        }
    }
}
