package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.EngineKind
import jetsim.physics.PilotInput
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

/**
 * The kinds of instrument on a panel: round dials first, then from [GEAR] on the square ones, the
 * last five of which are screens. SWITCHES, KEYS and FIRE never change; the rest show the flight.
 */
internal enum class Dial {
    AIRSPEED, MACH, ALTITUDE, CLIMB, ATTITUDE, COMPASS, LOAD, ALPHA, THRUST, FUEL, RPM, TEMP, FLOW, SWEEP, PRESSURE, HEIGHT, VELOCITY, CLOCK,
    GEAR, CAPTIONS, SPEED_TAPE, HEIGHT_TAPE, ENGINE_TAPES, FIGURES, SWITCHES, KEYS, FIRE,
    FLIGHT_SCREEN, GREEN_SCREEN, MAP_SCREEN, ENGINE_SCREEN, SYSTEMS_SCREEN;

    val square get() = this >= GEAR
    val isScreen get() = this >= FLIGHT_SCREEN
}

/** An instrument with its middle [u] right of the pilot and [v] down the panel, [r] metres from there to its sides and [h] to its top. */
internal class Gauge(val dial: Dial, val u: Double, val v: Double, val r: Double, val h: Double = r)

/** How the crew sits: under one clear canopy, under a framed one, or side by side on a flight deck. */
internal enum class Shell { BUBBLE, FRAMED, DECK }

/** What the pilot holds. */
internal enum class Grip { SIDE_STICK, STICK, YOKE }

/**
 * The inside of one aircraft's cockpit: its [shell], [half] its width, the colours of its panel
 * and walls, and its instruments. [hud]: it has a head-up display, a glass in front of the pilot.
 * [arch]: the panel's top is a round arch instead of nearly straight. [knobs]: the colour of the
 * throttles' ends. [plates]: the panel's separate plates (left, top, right, bottom).
 */
internal class CockpitPlan(
    val shell: Shell, val half: Double, val panel: FloatArray, val wall: FloatArray, val gauges: List<Gauge>, val grip: Grip,
    val knobs: FloatArray, val plates: List<DoubleArray> = emptyList(), val hud: Boolean = false, val arch: Boolean = false,
)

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
    private val ink = lit(0.02, 0.02, 0.02)
    private val phosphor = lit(0.42, 0.78, 0.45)
    private val phosphorDark = lit(0.035, 0.085, 0.05)
    private val phosphorGround = lit(0.065, 0.16, 0.085)
    private val screenKey = rgb(0.26, 0.265, 0.27)

    /** Rows of small engine dials, one column for each of [n] engines and one row for each of [kinds], [r] in size. */
    private fun engines(n: Int, u: Double, v: Double, r: Double, vararg kinds: Dial): List<Gauge> =
        kinds.indices.flatMap { row -> (0 until n).map { Gauge(kinds[row], u + (it - (n - 1) / 2.0) * r * 2.25, v + row * r * 2.3, r) } }

    private fun plate(u0: Double, v0: Double, u1: Double, v1: Double) = doubleArrayOf(u0, v0, u1, v1)

    private val plans = HashMap<String, CockpitPlan>()

    /**
     * Laid out from photographs of the real panels (looked at on 2026-12-23): NASA's X-15 and XB-70,
     * the Air Force's B-52H, B-1B, B-2 and an F-22 simulator, and a museum's SR-71. What each
     * instrument reads is this simulator's own.
     */
    @Synchronized
    fun of(spec: AircraftSpec): CockpitPlan = plans.getOrPut(spec.id) {
        // On a flight deck the eye is left of the middle by this, and the other pilot as far right of it.
        val mid = -spec.cockpit.y
        val seats = listOf(0.0, 2 * mid)
        when (spec.id) {
            // All glass: the main screen in the middle, two beside it, one between the knees, and a keypad between two small ones under the head-up display.
            "asf" -> CockpitPlan(Shell.BUBBLE, 0.43, rgb(0.10, 0.103, 0.11), rgb(0.27, 0.285, 0.30), listOf(
                Gauge(Dial.KEYS, 0.0, 0.049, 0.050, 0.030), Gauge(Dial.FIGURES, -0.103, 0.050, 0.040, 0.030), Gauge(Dial.ATTITUDE, 0.100, 0.052, 0.033),
                Gauge(Dial.MAP_SCREEN, 0.0, 0.197, 0.096), Gauge(Dial.SYSTEMS_SCREEN, -0.212, 0.190, 0.080), Gauge(Dial.ENGINE_SCREEN, 0.212, 0.190, 0.080),
                Gauge(Dial.CAPTIONS, 0.0, 0.352, 0.070, 0.024), Gauge(Dial.GEAR, -0.352, 0.120, 0.030), Gauge(Dial.SWITCHES, 0.352, 0.130, 0.036, 0.055)),
                Grip.SIDE_STICK, black, listOf(plate(-0.155, 0.012, 0.155, 0.088), plate(-0.31, 0.095, 0.31, 0.30)), hud = true)
            // Pale blue-grey, two tall screens to a seat with standby dials between them, engine tapes in the middle.
            "swb" -> CockpitPlan(Shell.DECK, 1.02, rgb(0.50, 0.545, 0.56), rgb(0.42, 0.45, 0.46), seats.flatMap { u -> listOf(
                Gauge(Dial.FLIGHT_SCREEN, u - 0.122, 0.138, 0.071, 0.108), Gauge(Dial.MAP_SCREEN, u + 0.122, 0.138, 0.071, 0.108),
                Gauge(Dial.ATTITUDE, u, 0.056, 0.034), Gauge(Dial.AIRSPEED, u, 0.138, 0.036), Gauge(Dial.ALTITUDE, u, 0.222, 0.036)) } + listOf(
                Gauge(Dial.ENGINE_TAPES, mid - 0.090, 0.108, 0.098, 0.082), Gauge(Dial.SWITCHES, mid + 0.100, 0.108, 0.076, 0.082),
                Gauge(Dial.CAPTIONS, mid, 0.262, 0.165, 0.040),
                Gauge(Dial.SWEEP, -0.262, 0.080, 0.044), Gauge(Dial.LOAD, -0.262, 0.185, 0.044), Gauge(Dial.FUEL, -0.368, 0.080, 0.044), Gauge(Dial.GEAR, -0.368, 0.185, 0.034)),
                Grip.STICK, rgb(0.33, 0.34, 0.34), listOf(plate(-0.215, 0.014, 0.215, 0.268), plate(mid - 0.200, 0.014, mid + 0.200, 0.312), plate(-0.425, 0.014, -0.225, 0.268)))
            // Dark grey, four square screens to a seat: engines, flight, systems, and the map under them, with a keypad and switches beside it.
            "fwb" -> CockpitPlan(Shell.DECK, 1.10, rgb(0.135, 0.145, 0.16), rgb(0.27, 0.285, 0.30), seats.flatMap { u -> listOf(
                Gauge(Dial.ENGINE_SCREEN, u - 0.182, 0.106, 0.079), Gauge(Dial.FLIGHT_SCREEN, u, 0.106, 0.079), Gauge(Dial.SYSTEMS_SCREEN, u + 0.182, 0.106, 0.079),
                Gauge(Dial.MAP_SCREEN, u, 0.290, 0.079), Gauge(Dial.KEYS, u + 0.170, 0.268, 0.060, 0.055), Gauge(Dial.SWITCHES, u - 0.170, 0.268, 0.060, 0.055)) } + listOf(
                Gauge(Dial.ATTITUDE, mid - 0.055, 0.075, 0.044), Gauge(Dial.AIRSPEED, mid + 0.055, 0.075, 0.044), Gauge(Dial.ALTITUDE, mid - 0.055, 0.180, 0.044), Gauge(Dial.FUEL, mid + 0.055, 0.180, 0.044),
                Gauge(Dial.CAPTIONS, mid, 0.268, 0.105, 0.030), Gauge(Dial.GEAR, -0.325, 0.090, 0.034)),
                Grip.STICK, black, listOf(plate(-0.280, 0.012, 0.280, 0.195), plate(mid - 0.118, 0.014, mid + 0.118, 0.310)))
            // Black, crowded with dials, a column of them for each engine, and three red figures: speed, height, Mach.
            "m3r" -> CockpitPlan(Shell.FRAMED, 0.43, rgb(0.085, 0.087, 0.092), rgb(0.24, 0.27, 0.295), listOf(
                Gauge(Dial.ATTITUDE, 0.0, 0.088, 0.062), Gauge(Dial.COMPASS, 0.0, 0.224, 0.060),
                Gauge(Dial.AIRSPEED, -0.128, 0.080, 0.050), Gauge(Dial.MACH, -0.128, 0.194, 0.050), Gauge(Dial.ALTITUDE, 0.128, 0.080, 0.050), Gauge(Dial.CLIMB, 0.128, 0.194, 0.050),
                Gauge(Dial.LOAD, -0.234, 0.083, 0.042), Gauge(Dial.ALPHA, -0.234, 0.183, 0.042), Gauge(Dial.GEAR, -0.338, 0.090, 0.032), Gauge(Dial.FUEL, -0.335, 0.188, 0.042),
                Gauge(Dial.FIGURES, 0.357, 0.086, 0.046, 0.045), Gauge(Dial.CLOCK, 0.357, 0.186, 0.038),
                Gauge(Dial.CAPTIONS, 0.0, 0.325, 0.150, 0.024), Gauge(Dial.SWITCHES, -0.255, 0.300, 0.075, 0.045), Gauge(Dial.SWITCHES, 0.255, 0.320, 0.075, 0.030)) +
                engines(2, 0.248, 0.052, 0.0265, Dial.RPM, Dial.TEMP, Dial.THRUST, Dial.FLOW),
                Grip.STICK, rgb(0.05, 0.05, 0.055), listOf(plate(-0.182, 0.012, 0.182, 0.295), plate(-0.392, 0.030, -0.188, 0.240), plate(0.188, 0.016, 0.308, 0.275)))
            // Pale grey, tapes either side of each pilot's attitude ball, eighteen engine dials under a row of warning lights.
            "m3b" -> CockpitPlan(Shell.DECK, 1.05, rgb(0.62, 0.62, 0.59), rgb(0.48, 0.50, 0.48), seats.flatMap { u -> listOf(
                Gauge(Dial.ATTITUDE, u, 0.086, 0.062), Gauge(Dial.COMPASS, u, 0.222, 0.060), Gauge(Dial.SPEED_TAPE, u - 0.118, 0.115, 0.036, 0.095), Gauge(Dial.HEIGHT_TAPE, u + 0.118, 0.115, 0.036, 0.095),
                Gauge(Dial.MACH, u - 0.212, 0.076, 0.043), Gauge(Dial.ALPHA, u - 0.212, 0.178, 0.043), Gauge(Dial.CLIMB, u + 0.212, 0.076, 0.043), Gauge(Dial.LOAD, u + 0.212, 0.178, 0.043)) } +
                engines(6, mid, 0.092, 0.0265, Dial.RPM, Dial.TEMP, Dial.FLOW) + listOf(
                Gauge(Dial.CAPTIONS, mid, 0.040, 0.178, 0.016), Gauge(Dial.FUEL, mid - 0.110, 0.292, 0.042), Gauge(Dial.SWEEP, mid, 0.292, 0.042), Gauge(Dial.THRUST, mid + 0.110, 0.292, 0.042),
                Gauge(Dial.GEAR, -0.322, 0.090, 0.034), Gauge(Dial.SWITCHES, -0.420, 0.110, 0.045, 0.070)),
                Grip.YOKE, rgb(0.62, 0.62, 0.60), listOf(plate(-0.268, 0.014, 0.268, 0.292), plate(mid - 0.192, 0.014, mid + 0.192, 0.345)))
            // Pale grey, a green screen in front of each pilot, thirty-two engine dials with the eight fire handles over them.
            "hb" -> CockpitPlan(Shell.DECK, 1.08, rgb(0.60, 0.60, 0.555), rgb(0.41, 0.44, 0.40), seats.flatMap { u -> listOf(
                Gauge(Dial.GREEN_SCREEN, u + 0.020, 0.112, 0.090), Gauge(Dial.ATTITUDE, u - 0.142, 0.080, 0.054), Gauge(Dial.COMPASS, u - 0.142, 0.200, 0.054),
                Gauge(Dial.AIRSPEED, u - 0.250, 0.078, 0.047), Gauge(Dial.MACH, u - 0.250, 0.186, 0.047), Gauge(Dial.ALTITUDE, u + 0.172, 0.080, 0.048), Gauge(Dial.CLIMB, u + 0.172, 0.188, 0.048),
                Gauge(Dial.LOAD, u - 0.030, 0.260, 0.042), Gauge(Dial.ALPHA, u + 0.070, 0.260, 0.042)) } +
                engines(8, mid, 0.098, 0.0215, Dial.THRUST, Dial.RPM, Dial.TEMP, Dial.FLOW) + listOf(
                Gauge(Dial.FIRE, mid, 0.044, 0.195, 0.022), Gauge(Dial.CAPTIONS, mid - 0.055, 0.302, 0.130, 0.024), Gauge(Dial.FUEL, mid + 0.135, 0.312, 0.042), Gauge(Dial.GEAR, -0.345, 0.090, 0.034)),
                Grip.YOKE, rgb(0.72, 0.72, 0.70), listOf(plate(-0.305, 0.012, 0.228, 0.312), plate(mid - 0.208, 0.012, mid + 0.208, 0.362)))
            // White under a round top, black dials: how hard the air pushes, height and speed by the inertial platform.
            else -> CockpitPlan(Shell.FRAMED, 0.38, rgb(0.56, 0.565, 0.55), rgb(0.20, 0.205, 0.21), listOf(
                Gauge(Dial.CLOCK, 0.0, -0.002, 0.026), Gauge(Dial.ATTITUDE, 0.0, 0.108, 0.066), Gauge(Dial.COMPASS, 0.0, 0.248, 0.058),
                Gauge(Dial.ALPHA, -0.132, 0.092, 0.046), Gauge(Dial.MACH, -0.132, 0.198, 0.046), Gauge(Dial.PRESSURE, 0.132, 0.092, 0.046), Gauge(Dial.CLIMB, 0.132, 0.198, 0.046),
                Gauge(Dial.AIRSPEED, -0.236, 0.122, 0.046), Gauge(Dial.ALTITUDE, -0.236, 0.226, 0.046), Gauge(Dial.HEIGHT, 0.236, 0.122, 0.046), Gauge(Dial.VELOCITY, 0.236, 0.226, 0.046),
                Gauge(Dial.LOAD, -0.120, 0.298, 0.042), Gauge(Dial.THRUST, 0.105, 0.296, 0.034), Gauge(Dial.FUEL, 0.182, 0.312, 0.034),
                Gauge(Dial.GEAR, -0.322, 0.185, 0.030), Gauge(Dial.CAPTIONS, 0.322, 0.215, 0.030, 0.075)),
                Grip.STICK, rgb(0.70, 0.70, 0.68), arch = true)
        }
    }

    /** How far down the panel its top edge is, [u] right of the pilot, whose eye is [aside] of the middle. */
    fun topEdge(plan: CockpitPlan, u: Double, aside: Double): Double {
        val x = ((u + aside) / plan.half).coerceIn(-1.0, 1.0)
        return when {
            plan.arch -> -0.045 + 0.125 * (1 - sqrt(1 - 0.97 * x * x)) / 0.827
            plan.shell == Shell.DECK -> 0.018 * x * x * x * x
            else -> 0.018 * x * x
        }
    }

    /** Puts [pen] on the instrument panel in front of an eye at [e]. */
    fun onPanel(pen: Pen, e: Vec3) = pen.on(e + PANEL_AT, Vec3.Y, PANEL_DOWN)

    // ---- The parts that never move -------------------------------------------------------------

    /** The mesh of everything that stays as it is, round an eye at [e]. */
    fun build(spec: AircraftSpec, e: Vec3): Part {
        val plan = of(spec)
        val deck = plan.shell == Shell.DECK
        val wall = plan.wall.shade(1.6f)
        val panel = plan.panel.shade(1.4f)
        val m = MeshBuilder()
        val w = plan.half
        val mid = if (deck) 0.0 else e.y
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, y, e.z + z)
        /** A flat piece whose lit side is towards the pilot. */
        fun MeshBuilder.inner(a: Vec3, b: Vec3, c: Vec3, d: Vec3, col: FloatArray) {
            val facing = ((b - a) cross (c - a)) dot (e + Vec3(0.0, 0.0, 0.1) - a)
            if (facing >= 0) quad(a, b, c, d, col) else quad(a, d, c, b, col)
        }

        // Glare shield, black, from its lip out to where the nose would show, and the panel under it.
        val strips = if (deck) 16 else 18
        fun edge(k: Int) = (mid + (2.0 * k / strips - 1) * w).let { y -> Pair(y, topEdge(plan, y - e.y, e.y - mid)) }
        val foot = 0.40
        for (k in 0 until strips) {
            val (y0, z0) = edge(k); val (y1, z1) = edge(k + 1)
            m.inner(p(0.795, y0, 0.186 + z0), p(0.795, y1, 0.186 + z1), p(1.25, y1, 0.246 + z1), p(1.25, y0, 0.246 + z0), black)
            m.inner(p(0.795, y0, 0.186 + z0), p(0.795, y1, 0.186 + z1), p(0.80, y1, 0.206 + z1), p(0.80, y0, 0.206 + z0), rgb(0.06, 0.06, 0.065))
            fun q(y: Double, v: Double) = PANEL_AT.let { a -> p(a.x + PANEL_DOWN.x * v, y, a.z + PANEL_DOWN.z * v) }
            m.inner(q(y0, z0 - 0.012), q(y1, z1 - 0.012), q(y1, foot), q(y0, foot), panel)
        }
        // The space for the legs under it, floor, walls and the bulkhead behind.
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
            // Between the seats: switches, then the throttles where they meet the panel.
            console(m, p(0.12, 0.0, 0.53), 0.22, 0.15, wall)
            m.box(p(0.540, 0.0, 0.72), Vec3(0.200, 0.16, 0.210), wall.shade(0.9f))
            m.box(p(0.540, 0.0, 0.508), Vec3(0.195, 0.155, 0.003), black)
            val n = spec.engineCount
            for (i in 0..n) m.box(p(0.52, (i - n / 2.0) * leverStep(n), 0.503), Vec3(0.10, 0.0025, 0.004), dark)
            flightDeck(m, e, w, wall, spec.id)
        } else {
            // The rocket plane's panel comes down between the pilot's knees.
            if (plan.arch) m.box(p(0.72, e.y, 0.75), Vec3(0.05, 0.075, 0.18), panel)
            // The headrest, for when the pilot looks round.
            m.box(p(-0.36, e.y, 0.02), Vec3(0.06, 0.13, 0.14), black)
            m.box(p(-0.42, e.y, 0.50), Vec3(0.07, 0.22, 0.40), dark)
        }
        // Rudder pedals, and on a flight deck the other pilot's seat.
        for (y in if (deck) listOf(e.y, -e.y) else listOf(e.y)) for (s in listOf(-1.0, 1.0)) {
            m.box(p(0.93, y + s * 0.115, 0.70), Vec3(0.012, 0.050, 0.075), greyKnob.shade(0.6f))
            m.box(p(0.97, y + s * 0.115, 0.74), Vec3(0.030, 0.012, 0.012), dark)
        }
        if (deck) {
            val seat = rgb(0.17, 0.18, 0.165)
            m.box(p(0.02, -e.y, 0.66), Vec3(0.23, 0.22, 0.06), seat)
            m.box(p(-0.26, -e.y, 0.36), Vec3(0.06, 0.23, 0.36), seat)
            m.box(p(-0.26, -e.y, -0.07), Vec3(0.05, 0.13, 0.09), dark)
            for (s in listOf(-1.0, 1.0)) m.box(p(-0.19, -e.y + s * 0.09, 0.32), Vec3(0.012, 0.022, 0.32), greyKnob.shade(0.55f))
        }
        if (plan.shell == Shell.FRAMED) framedCanopy(m, e, w, if (plan.arch) rgb(0.12, 0.122, 0.128) else rgb(0.13, 0.137, 0.145), plan.arch)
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

        val pen = Pen(FloatArray(300000))
        for (s in listOf(-1.0, 1.0)) sideWall(pen, e, mid + s * w, s, wall)
        if (spec.id == "hb") overhead(pen, e, w)
        onPanel(pen, e)
        // Shade under the glare shield, and the joints between the panel's plates.
        pen.lift = 0.001
        for (i in 0..3) {
            for (k in 0 until strips) {
                val (y0, z0) = edge(k); val (y1, z1) = edge(k + 1); val deep = 0.030 - 0.007 * i
                val c = panel.shade(0.80f - 0.14f * i)
                pen.tri(y0 - e.y, z0, y1 - e.y, z1, y1 - e.y, z1 + deep, c); pen.tri(y0 - e.y, z0, y1 - e.y, z1 + deep, y0 - e.y, z0 + deep, c)
            }
            pen.lift += 0.0004
        }
        for (b in plan.plates) plate(pen, b, panel)
        for (g in plan.gauges) face(pen, spec, g)
        return Part(PartKind.COCKPIT, m.build() + pen.build())
    }

    /** One of the panel's plates: a dark joint round it, light along its top, and a screw in each corner. */
    private fun plate(pen: Pen, b: DoubleArray, panel: FloatArray) {
        val (u0, v0, u1, v1) = b
        pen.at(0.0, 0.0)
        pen.lift = 0.0026
        pen.frame(u0, v0, u1, v1, 0.0022, panel.shade(0.42f))
        pen.frame(u0 + 0.0022, v0 + 0.0022, u1 - 0.0022, v1 - 0.0022, 0.0014, panel.shade(1.22f))
        for (u in listOf(u0 + 0.0085, u1 - 0.0085)) for (v in listOf(v0 + 0.0085, v1 - 0.0085)) {
            pen.at(u, v)
            pen.ring(0.0, 0.0034, panel.shade(0.55f), segments = 8)
        }
        pen.at(0.0, 0.0)
    }

    /** The side of the cockpit at [y] ([s]: -1 left, 1 right): ribs, a box of circuit breakers, a lamp and a run of cable. */
    private fun sideWall(pen: Pen, e: Vec3, y: Double, s: Double, wall: FloatArray) {
        // Seen from the seat, forward is to the right on the left wall and to the left on the right one.
        pen.on(Vec3(e.x, y - s * 0.001, e.z), Vec3.X * -s, Vec3.Z)
        fun rect(x0: Double, z0: Double, x1: Double, z1: Double, c: FloatArray) = pen.rect(min(-s * x0, -s * x1), z0, max(-s * x0, -s * x1), z1, c)
        pen.lift = 0.004
        rect(-0.65, 0.262, 0.80, 0.270, wall.shade(0.62f))
        for (x in listOf(-0.40, -0.12, 0.17, 0.46, 0.74)) { rect(x, 0.20, x + 0.018, 0.92, wall.shade(1.12f)); rect(x + 0.018, 0.20, x + 0.024, 0.92, wall.shade(0.55f)) }
        for (x in listOf(0.215, 0.505)) {
            pen.lift = 0.006
            rect(x, 0.288, x + 0.20, 0.408, dark)
            pen.lift = 0.007
            for (i in 0..6) for (j in 0..3) {
                if ((i * 3 + j * 5) % 11 == 4) continue
                rect(x + 0.016 + i * 0.026, 0.302 + j * 0.027, x + 0.027 + i * 0.026, 0.313 + j * 0.027, if ((i + j * 2) % 5 == 0) greyKnob else bezel)
                rect(x + 0.014 + i * 0.026, 0.3175 + j * 0.027, x + 0.029 + i * 0.026, 0.3195 + j * 0.027, rgb(0.30, 0.30, 0.29))
            }
        }
        pen.lift = 0.009
        rect(-0.10, 0.232, 0.74, 0.241, black)
        rect(-0.10, 0.246, 0.74, 0.252, black)
    }

    /** The heavy bomber's row of small dials over the windscreen, with the compass in the middle. */
    private fun overhead(pen: Pen, e: Vec3, w: Double) {
        pen.on(Vec3(e.x + 0.700, 0.0, e.z - 0.290), Vec3.Y, Vec3.Z)
        for (i in -6..6) {
            val r = if (i == 0) 0.030 else 0.022
            pen.at(i * 0.105 * w / 1.08, 0.0)
            pen.lift = 0.002; pen.ring(0.0, r * 1.12, bezel, segments = 18)
            pen.lift = 0.003; pen.ring(0.0, r, black, segments = 18)
            pen.lift = 0.004
            for (k in 0..7) pen.ray(-2.3 + 4.6 * k / 7, r * 0.72, r * 0.94, r * 0.07, white)
            pen.ray(-1.9 + (i * i * 5 % 7) * 0.45, -r * 0.15, r * 0.80, r * 0.09, white)
        }
    }

    /** How far apart the throttles of [n] engines are. */
    private fun leverStep(n: Int) = min(0.052, 0.27 / n)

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
    private fun flightDeck(m: MeshBuilder, e: Vec3, w: Double, wall: FloatArray, id: String) {
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, y, e.z + z)
        val post = wall.shade(0.66f)
        val heavy = id == "hb"
        // Along the foot of the windows and along their tops: middle, front corner, side, back.
        val foot = listOf(p(1.12, 0.0, 0.225), p(0.80, 0.93 * w, 0.185), p(0.16, w, 0.17), p(-0.32, w, 0.16))
        val top = listOf(p(0.76, 0.0, -0.330), p(0.60, 0.80 * w, -0.315), p(0.13, 0.86 * w, -0.33), p(-0.32, 0.86 * w, -0.33))
        fun Vec3.other() = Vec3(x, -y, z)
        for (i in 0..3) {
            if (i == 0 && heavy) {
                // Two middle posts leaning together, and the box of dials over the windscreen.
                for (s in listOf(-1.0, 1.0)) m.cylinder(foot[0] + Vec3(-0.02, s * 0.13, 0.0), top[0] + Vec3(0.0, s * 0.07, 0.0), 0.020, post, 8)
                m.box(p(0.735, 0.0, -0.292), Vec3(0.033, 0.80 * w, 0.040), post)
            } else m.cylinder(foot[i], top[i], if (i == 0) 0.026 else 0.030, post, 10)
            if (i > 0) m.cylinder(foot[i].other(), top[i].other(), 0.030, post, 10)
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
    private fun framedCanopy(m: MeshBuilder, e: Vec3, w: Double, col: FloatArray, metal: Boolean) {
        fun p(x: Double, y: Double, z: Double) = Vec3(e.x + x, e.y + y, e.z + z)
        val hoop = (0..20).map { val a = PI * it / 20; val up = sin(a); p(0.46 - 0.10 * up, -w * cos(a) * (1 - 0.12 * up), 0.16 - 0.50 * up) }
        for (i in 0 until 20) m.cylinder(hoop[i], hoop[i + 1], if (metal) 0.027 else 0.020, col, 12)
        val nose = p(1.20, 0.0, if (metal) 0.19 else 0.24)
        m.cylinder(nose, hoop[10], if (metal) 0.018 else 0.011, col, 8)
        for (s in listOf(-1.0, 1.0)) m.cylinder(nose, p(0.46, s * w, 0.165), if (metal) 0.022 else 0.014, col, 8)
        val back = (0..10).map { val a = PI * it / 10; p(-0.42, -w * cos(a), 0.15 - 0.56 * sin(a)) }
        for (i in 0 until 10) m.cylinder(back[i], back[i + 1], 0.024, col, 8)
        for (i in listOf(3, 7)) m.cylinder(hoop[2 * i], back[i], 0.018, col, 8)
        // The rocket plane's canopy is metal, with only a window each side.
        if (metal) for (i in 3..6) roof(m, hoop[2 * i], hoop[2 * i + 2], back[i + 1], back[i], col)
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
                Dial.RPM -> Scale(0.0, 110.0, 10.0, "RPM", 10.0, limit = 104.0)
                Dial.TEMP -> Scale(0.0, 1000.0, 200.0, "TEMP", 100.0, limit = 950.0)
                Dial.FLOW -> Scale(0.0, 100.0, 20.0, "FLOW", 10.0)
                Dial.SWEEP -> Scale(0.0, 80.0, 20.0, if (spec.sweep?.foldingTips == true) "TIPS" else "SWEEP")
                Dial.PRESSURE -> Scale(0.0, 2500.0, 500.0, "PRESS", 100.0, limit = 2200.0)
                Dial.HEIGHT -> Scale(0.0, 400.0, 100.0, "HEIGHT", 10.0)
                Dial.VELOCITY -> Scale(0.0, 7.0, 1.0, "SPEED")
                Dial.CLOCK -> Scale(0.0, 60.0, 15.0, "SEC", from = 0.0, to = 2 * PI)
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
        val h = g.h
        if (g.dial.isScreen) {
            pen.lift = 0.003
            val b = r * 0.13
            pen.rect(-r - b, -h - b, r + b, h + b, if (g.dial == Dial.GREEN_SCREEN) rgb(0.16, 0.165, 0.165, 0.2) else bezel)
            pen.lift = 0.004
            // The keys round a screen's edge.
            if (g.dial != Dial.GREEN_SCREEN) {
                for (i in -2..2) for (s in listOf(-1.0, 1.0)) pen.rect(i * r * 0.36 - r * 0.09, s * (h + b * 0.55) - r * 0.034, i * r * 0.36 + r * 0.09, s * (h + b * 0.55) + r * 0.034, screenKey)
                val down = (h / (r * 0.40)).toInt()
                for (i in -down..down) for (s in listOf(-1.0, 1.0)) pen.rect(s * (r + b * 0.55) - r * 0.034, i * r * 0.36 - r * 0.09, s * (r + b * 0.55) + r * 0.034, i * r * 0.36 + r * 0.09, screenKey)
            }
            pen.rect(-r, -h, r, h, screen)
            return
        }
        when (g.dial) {
            Dial.CAPTIONS -> {
                pen.lift = 0.003
                pen.rect(-r - 0.004, -h - 0.004, r + 0.004, h + 0.004, bezel)
                caption(g) { i, u, v, w2, h2 ->
                    pen.at(g.u + u, g.v + v)
                    pen.lift = 0.004
                    pen.rect(-w2, -h2, w2, h2, black)
                    pen.lift = 0.005
                    pen.text(CAPTIONS[i], 0.0, 0.0, letters(CAPTIONS[i], w2, h2), shut)
                }
                return
            }
            Dial.SPEED_TAPE, Dial.HEIGHT_TAPE, Dial.FIGURES, Dial.ENGINE_TAPES -> {
                pen.lift = 0.003
                pen.rect(-r - 0.005, -h - 0.005, r + 0.005, h + 0.005, bezel)
                pen.lift = 0.004
                pen.rect(-r, -h, r, h, black)
                if (g.dial == Dial.ENGINE_TAPES) {
                    pen.lift = 0.005
                    tapes(spec, g) { group, u, wide ->
                        pen.rect(u - wide, -h * 0.70, u + wide, h * 0.86, dark)
                        pen.rect(u + wide, -h * 0.70, u + wide * 1.35, -h * 0.55, red)
                        pen.rect(u + wide, -h * 0.55, u + wide * 1.35, if (group == 0) h * 0.20 else h * 0.45, green)
                    }
                    for (i in 0..2) pen.text(TAPES[i], r * (i - 1) * 0.66, -h * 0.85, h * 0.13, white)
                }
                return
            }
            Dial.SWITCHES -> {
                pen.lift = 0.003
                pen.rect(-r, -h, r, h, dark)
                val across = max(2, (r / 0.0125).roundToInt()); val down = max(2, (h / 0.0145).roundToInt())
                for (i in 0 until across) for (j in 0 until down) {
                    val u = r * ((2 * i + 1.0) / across - 1); val v = h * ((2 * j + 1.0) / down - 1)
                    val kind = (i * 7 + j * 4) % 9
                    pen.at(g.u + u, g.v + v)
                    pen.lift = 0.004
                    pen.rect(-0.0065, -0.0105, 0.0065, -0.0085, rgb(0.62, 0.62, 0.60))
                    if (kind == 5) { pen.ring(0.0, 0.0075, greyKnob, segments = 12); pen.lift = 0.005; pen.ray(0.7, 0.0, 0.007, 0.0016, black); continue }
                    pen.ring(0.0, 0.0050, bezel, segments = 8)
                    pen.lift = 0.012
                    pen.line(0.0, 0.0, 0.0, if ((i + j) % 3 == 0) 0.0075 else -0.0075, 0.0028, if (kind == 2) red.shade(0.5f).also { it[3] = 0.1f } else rgb(0.85, 0.86, 0.84, 0.3), 0.0045)
                }
                return
            }
            Dial.KEYS -> {
                pen.lift = 0.003
                pen.rect(-r, -h, r, h, dark)
                val across = (r / 0.0100).roundToInt(); val down = max(2, (h / 0.0100).roundToInt())
                for (i in 0 until across) for (j in 0 until down) {
                    pen.at(g.u + r * ((2 * i + 1.0) / across - 1), g.v + h * ((2 * j + 1.0) / down - 1))
                    pen.lift = 0.005
                    pen.rect(-0.0074, -0.0070, 0.0074, 0.0070, rgb(0.23, 0.235, 0.24))
                    pen.lift = 0.006
                    if (i < 3 && j < 3) pen.text("${j * 3 + i + 1}", 0.0, 0.0, 0.0072, white) else pen.rect(-0.0045, -0.0010, 0.0045, 0.0010, faint)
                }
                return
            }
            Dial.FIRE -> {
                pen.lift = 0.003
                pen.rect(-r, -h, r, h, dark)
                val n = spec.engineCount
                for (i in 0 until n) {
                    pen.at(g.u + r * ((2 * i + 1.0) / n - 1), g.v)
                    pen.lift = 0.006
                    pen.rect(-r / n * 0.70, -h * 0.60, r / n * 0.70, h * 0.10, rgb(0.42, 0.035, 0.03, 0.2))
                    pen.rect(-r / n * 0.18, h * 0.10, r / n * 0.18, h * 0.62, rgb(0.30, 0.03, 0.025, 0.2))
                    pen.lift = 0.007
                    pen.text("${i + 1}", 0.0, -h * 0.25, h * 0.45, white)
                }
                return
            }
            else -> Unit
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
        // The smallest have room for a scale and a hand, but not for figures.
        val tiny = r < 0.030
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
            if (tiny) continue
            if (i < steps && !small) for (k in 1..4) pen.ray(s.angle(v + s.step * k / 5), r * 0.88, r * 0.96, r * 0.022, white)
            // Every other figure where they would touch.
            val crowded = steps > 9 || s.step < 0.3
            if (small && steps > 3 && i % 5 != 0 || crowded && i % 2 == 1) continue
            if (g.dial == Dial.CLOCK && i == steps) continue
            pen.text(figure(v / s.per), 0.58 * r * sin(a), -0.58 * r * cos(a), r * (if (small) 0.28 else 0.20), white)
        }
        if (s.limit < s.hi) pen.ring(r * 0.90, r * 0.98, red, s.angle(s.limit), s.angle(s.hi))
        if (tiny) return
        if (g.dial == Dial.CLIMB) pen.text("CLIMB", r * 0.30, 0.0, r * 0.13, faint)
        else pen.text(s.name, 0.0, r * (if (small) 0.72 else 0.66), r * (if (small) 0.20 else 0.14), faint)
    }

    /**
     * The warning lights, in the order they fill a caption panel. The first [LIT] light up with the
     * flight ([alight]); the rest are for systems this simulator doesn't have, and stay dark.
     */
    private val CAPTIONS = arrayOf(
        "STALL", "OVER G", "SPEED", "FUEL LO", "ENG OUT", "GEAR", "BRAKE", "AIRBRK", "BURNER", "FLAPS", "THRUST", "DROP",
        "OIL P", "HYD 1", "HYD 2", "GEN 1", "GEN 2", "BLEED", "CABIN", "OXY", "ICE", "DOOR", "TRIM", "PITOT", "BATT", "AC BUS", "DC BUS", "APU", "RADAR", "ANTISKD")
    private const val LIT = 12

    /** Calls [cell] with each light of a caption panel: its number, its middle from the panel's, half its width and height. */
    private inline fun caption(g: Gauge, cell: (Int, Double, Double, Double, Double) -> Unit) {
        val across = max(1, (g.r / 0.0225).roundToInt())
        val down = max(1, (g.h / 0.0085).roundToInt())
        for (i in 0 until min(across * down, CAPTIONS.size)) {
            val u = g.r * ((2 * (i % across) + 1.0) / across - 1); val v = g.h * ((2 * (i / across) + 1.0) / down - 1)
            cell(i, u, v, g.r / across * 0.92, g.h / down * 0.88)
        }
    }

    /** How tall [words] can be in a light half [w] wide and [h] high. */
    private fun letters(words: String, w: Double, h: Double) = min(h * 1.05, w * 1.72 * 6 / (words.length * 5.6 - 1.6))

    /** What light number [i] shows: null when it is out. */
    private fun alight(i: Int, spec: AircraftSpec, t: Telemetry): FloatArray? = when (i) {
        0 -> if (t.stallWarning) red else null
        1 -> if (t.loadFactor > spec.maxLoadFactor) red else null
        2 -> if (t.equivalentKt > spec.maxEquivalentKt || t.mach > spec.maxMach) red else null
        3 -> if (t.fuelKg < 0.15 * t.fuelCapacityKg) amber else null
        4 -> if (t.flameout) red else null
        5 -> if (t.gearPosition > 0.0 && t.gearPosition < 1.0) red else null
        6 -> if (t.brakes) amber else null
        7 -> if (t.speedBrakePosition > 0.02) amber else null
        8 -> if (t.afterburner > 0.05) green else null
        9 -> if (t.flapPosition > 0.02) green else null
        10 -> if (t.reactionControl) amber else null
        11 -> if (t.canDrop) green else null
        else -> null
    }

    private val TAPES = arrayOf("RPM", "TEMP", "FLOW")
    private val TAPE_DIALS = arrayOf(Dial.RPM, Dial.TEMP, Dial.FLOW)

    /** Calls [tape] for every engine in each of the three groups: the group, its middle and half its width. */
    private inline fun tapes(spec: AircraftSpec, g: Gauge, tape: (Int, Double, Double) -> Unit) {
        val n = spec.engineCount
        for (group in 0..2) for (i in 0 until n) tape(group, g.r * ((group - 1) * 0.66 + (i - (n - 1) / 2.0) * 0.54 / n), g.r * 0.15 / n)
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
        // The simulator has no turbines to ask, so these follow the throttle and the fuel really burnt.
        Dial.RPM -> if (t.flameout) 12.0 else 62 + 38 * dry(t)
        Dial.TEMP -> if (t.flameout) 90.0 else 380 + 420 * dry(t) + 80 * t.afterburner
        Dial.FLOW -> 100 * t.fuelKg / t.enduranceS / (spec.tsfcWet * spec.thrustWetN)
        Dial.SWEEP -> spec.sweep?.let { it.forwardDeg + (it.aftDeg - it.forwardDeg) * t.wingSweep } ?: 0.0
        // Pounds a square foot, thousands of feet, thousands of feet a second: what its pilots flew by.
        Dial.PRESSURE -> (t.equivalentKt * 0.514444).let { 0.5 * 1.225 * it * it / 47.88 }
        Dial.HEIGHT -> t.altitudeFt / 1000
        Dial.VELOCITY -> t.trueKt * 1.68781 / 1000
        Dial.CLOCK -> t.timeS % 60
        else -> 0.0
    }

    /** How far up its range without afterburner the throttle is, 0 to 1. */
    private fun dry(t: Telemetry) = (t.throttle / PilotInput.AFTERBURNER_START).coerceIn(0.0, 1.0)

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
            Dial.CAPTIONS -> caption(g) { i, u, v, w, h ->
                val c = if (i < LIT) alight(i, spec, t) else null
                if (c != null) {
                    pen.at(g.u + u, g.v + v)
                    pen.lift = 0.006
                    pen.rect(-w, -h, w, h, c)
                    pen.lift = 0.007
                    pen.text(CAPTIONS[i], 0.0, 0.0, letters(CAPTIONS[i], w, h), ink)
                }
            }
            Dial.SPEED_TAPE -> tape(pen, g, t.calibratedKt, 10.0, 5)
            Dial.HEIGHT_TAPE -> tape(pen, g, t.altitudeFt, 100.0, 5)
            Dial.ENGINE_TAPES -> tapes(spec, g) { group, u, wide ->
                val s = scale(spec, TAPE_DIALS[group])
                if (s != null) {
                    val part = ((value(TAPE_DIALS[group], spec, t) - s.lo) / (s.hi - s.lo)).coerceIn(0.0, 1.0)
                    pen.rect(u - wide, g.h * (0.86 - 1.56 * part), u + wide, g.h * 0.86, white)
                }
            }
            Dial.FIGURES -> {
                // Two or three plain figures: the fighter's are pale green, the Mach 3 jet's red.
                val col = if (spec.id == "asf") green else red
                val h = g.h * 0.44
                for (i in 0..2) {
                    val v = g.h * (i - 1) * 0.62
                    val value = when (i) { 0 -> "%.0f".figures(t.calibratedKt); 1 -> "%.0f".figures(t.altitudeFt); else -> "%.2f".figures(t.mach) }
                    pen.text(when (i) { 0 -> "KT"; 1 -> "FT"; else -> "M" }, -r * 0.92, v, min(h * 0.72, r * 0.22), faint, -1)
                    pen.text(value, r * 0.92, v, min(h, r * 1.30 * 6 / (value.length * 5.6)), col, 1)
                }
            }
            Dial.SWITCHES, Dial.KEYS, Dial.FIRE -> Unit
            Dial.GREEN_SCREEN -> greenScreen(pen, t, g)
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

    /** A strip of figures that runs past a fixed mark, one line every [step] and a figure every [every] lines. */
    private fun tape(pen: Pen, g: Gauge, value: Double, step: Double, every: Int) {
        val gap = g.h / 8.5
        val first = ceil(value / step - 7.4).toInt()
        for (i in first..first + 14) {
            val v = (value / step - i) * gap
            if (abs(v) > g.h * 0.88 || i < 0) continue
            pen.line(g.r * 0.95, v, g.r * (if (i % every == 0) 0.55 else 0.72), v, 0.0011, white)
            if (i % every == 0 && abs(v) > g.h * 0.16) pen.text((i * step).roundToInt().toString(), g.r * 0.46, v, min(g.r * 0.30, g.r * 1.36 * 6 / (((i * step).roundToInt().toString().length) * 5.6)), white, 1)
        }
        pen.lift = 0.007
        pen.rect(-g.r, -g.h * 0.11, g.r, g.h * 0.11, dark)
        pen.frame(-g.r, -g.h * 0.11, g.r, g.h * 0.11, 0.0011, amber)
        pen.lift = 0.008
        val now = value.roundToInt().toString()
        pen.text(now, g.r * 0.88, 0.0, min(g.h * 0.13, g.r * 1.70 * 6 / (now.length * 5.6)), white, 1)
    }

    /** A television picture in one colour: the horizon, height, speed and heading, as on the heavy bomber. */
    private fun greenScreen(pen: Pen, t: Telemetry, g: Gauge) {
        val r = g.r
        pen.lift = 0.0045
        pen.rect(-r * 0.96, -r * 0.96, r * 0.96, r * 0.96, phosphorDark)
        pen.lift = 0.0055
        val roll = -Math.toRadians(t.rollDeg)
        val shape = scaled.getOrPut(-1000000 - (r * 10000).roundToInt()) { DoubleArray(square.size) { square[it] * r * 0.96 } }
        pen.below(shape, (t.pitchDeg * r / 30).coerceIn(-r * 0.90, r * 0.90), roll, phosphorGround)
        pen.lift = 0.0065
        pen.at(g.u, g.v, roll)
        for (deg in -90..90 step 10) {
            val v = (t.pitchDeg - deg) * r / 30
            if (abs(v) > r * 0.55) continue
            val u = if (deg == 0) r * 0.66 else r * 0.24
            pen.line(-u, v, -r * 0.10, v, r * 0.018, phosphor); pen.line(r * 0.10, v, u, v, r * 0.018, phosphor)
        }
        pen.at(g.u, g.v)
        pen.frame(-r * 0.045, -r * 0.045, r * 0.045, r * 0.045, r * 0.016, phosphor)
        val h = r * 0.14
        pen.text(t.calibratedKt.roundToInt().toString(), -r * 0.88, -r * 0.82, h, phosphor, -1)
        pen.text("%03d".figures(t.headingDeg.roundToInt() % 360), 0.0, -r * 0.82, h, phosphor)
        pen.text(t.altitudeFt.roundToInt().toString(), r * 0.88, -r * 0.82, h, phosphor, 1)
        pen.text("M%.2f".figures(t.mach), -r * 0.88, r * 0.82, h * 0.85, phosphor, -1)
        val (turn, away) = home(t)
        pen.text("%.0f".figures(away / 1852), r * 0.88, r * 0.82, h * 0.85, phosphor, 1)
        // A mark along the bottom towards the airfield, at the edge when it is off to the side.
        val aside = (atan2(sin(turn), cos(turn)) / (PI / 4)).coerceIn(-1.0, 1.0) * r * 0.80
        pen.tri(aside, r * 0.56, aside - r * 0.05, r * 0.66, aside + r * 0.05, r * 0.66, phosphor)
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

    /** A tall screen has a square picture at its top and rows of figures under it: this is the square. */
    private fun squareOf(g: Gauge) = if (g.h > g.r * 1.2) Gauge(g.dial, g.u, g.v - g.h + g.r, g.r) else g

    private fun flightScreen(pen: Pen, t: Telemetry, whole: Gauge) {
        val g = squareOf(whole)
        val r = g.r
        if (g !== whole) {
            pen.at(g.u, g.v)
            row(pen, r, 1.18, "G", "%.1f".figures(t.loadFactor), white)
            row(pen, r, 1.40, "ALPHA", "%.0f".figures(t.alphaDeg), if (t.stallWarning) red else white)
            row(pen, r, 1.62, "FLAPS", if (t.flapPosition < 0.02) "UP" else "%.0f%%".figures(100 * t.flapPosition), if (t.flapPosition < 0.02) white else green)
            row(pen, r, 1.84, "RADAR", if (t.heightAboveGroundM < 1524) "%.0f".figures(t.heightAboveGroundM / 0.3048) else "----", white)
        }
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

    private fun mapScreen(pen: Pen, t: Telemetry, whole: Gauge) {
        val g = squareOf(whole)
        val r = g.r
        if (g !== whole) {
            pen.at(g.u, g.v)
            row(pen, r, 1.18, "TAS", "%.0f".figures(t.trueKt), white)
            row(pen, r, 1.40, "TRACK", "%03d".figures(Math.toDegrees(atan2(t.velocity.y, t.velocity.x)).roundToInt().mod(360)), white)
            row(pen, r, 1.62, "FUEL", "%.0f".figures(t.fuelKg), if (t.fuelKg < 0.15 * t.fuelCapacityKg) amber else white)
            row(pen, r, 1.84, "MINUTES", if (t.enduranceS < 59940) "%.0f".figures(t.enduranceS / 60) else "----", white)
        }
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
        // The wind up here: where it is from over how strong it is.
        val wind = kotlin.math.hypot(t.wind.x, t.wind.y) * 1.943844
        if (wind > 0.5) {
            pen.text("WIND", r * 0.94, r * 0.72, h * 0.8, faint, 1)
            pen.text("%03d/%02d".figures(Math.toDegrees(atan2(-t.wind.y, -t.wind.x)).roundToInt().mod(360), wind.roundToInt()), r * 0.94, r * 0.89, h, white, 1)
        }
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
        fun stick(foot: Vec3, high: Double, move: Double) {
            val top = foot + Vec3(-back * move, side * move, -high)
            pen.bar(foot, top, 0.010, bezel)
            pen.bar(top, top + (top - foot).normalized() * 0.11, 0.019, black)
        }
        fun yoke(foot: Vec3) {
            // A column from the floor; the wheel on it turns with the ailerons.
            val hub = foot + Vec3(-0.12 - back, 0.0, -0.49)
            val c = cos(side * 14); val s = sin(side * 14)
            fun on(y: Double, up: Double) = hub + Vec3(-0.02, y * c + up * s, y * s - up * c)
            pen.bar(foot, hub, 0.017, bezel)
            pen.bar(on(-0.12, 0.0), on(0.12, 0.0), 0.015, black)
            for (h in SIDES) { pen.bar(on(h * 0.12, -0.02), on(h * 0.145, 0.085), 0.014, black); pen.bar(on(h * 0.145, 0.085), on(h * 0.115, 0.105), 0.012, black) }
            pen.bar(on(-0.035, 0.0) - Vec3(0.012, 0.0, 0.0), on(0.035, 0.0) - Vec3(0.012, 0.0, 0.0), 0.022, dark)
        }
        val seats = if (plan.shell == Shell.DECK) 2 else 1
        for (i in 0 until seats) {
            val seat = e + Vec3(0.0, -2 * spec.cockpit.y * i, 0.0)
            when (plan.grip) {
                Grip.SIDE_STICK -> stick(seat + Vec3(0.22, plan.half - 0.09, 0.50), 0.05, 0.4)
                Grip.STICK -> stick(seat + Vec3(0.40, 0.0, 0.92), 0.40, 1.0)
                Grip.YOKE -> yoke(seat + Vec3(0.62, 0.0, 0.94))
            }
        }
        // The rocket plane has another at each side, for when the pilot is pushed back in the seat or steers by thrusters.
        if (plan.arch) stick(e + Vec3(0.22, plan.half - 0.09, 0.50), 0.05, 0.4)
        // A lever for each engine between the seats, or for all of them on the left console.
        val levers = if (plan.shell == Shell.DECK) spec.engineCount else 1
        val at = if (plan.shell == Shell.DECK) Vec3(e.x + 0.52, 0.0, e.z + 0.508) else e + Vec3(0.20, -plan.half + 0.085, 0.49)
        val lean = (t.throttle - 0.5) * 1.1
        val apart = leverStep(levers)
        val thick = min(0.017, apart * 0.36)
        for (i in 0 until levers) {
            val foot = at + Vec3(0.0, (i - (levers - 1) / 2.0) * apart, 0.0)
            val top = foot + Vec3(sin(lean), 0.0, -cos(lean)) * 0.12
            pen.bar(foot, top, 0.005, plan.knobs)
            pen.bar(top - Vec3(0.022, 0.0, 0.0), top + Vec3(0.022, 0.0, 0.0), thick, plan.knobs)
        }
    }
}
