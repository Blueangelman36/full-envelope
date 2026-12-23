package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.Vec3
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lettering and insignia: whole, the right way round, and on the skin rather than behind it. */
class MarkingsTest {
    private val worn = mapOf(
        "asf" to Markings.fighter(), "swb" to Markings.swingWing(), "fwb" to Markings.flyingWing(), "m3r" to Markings.mach3(),
        "m3b" to Markings.mach3Bomber(), "hb" to Markings.heavy(), "rp" to Markings.rocket(),
    )

    private fun point(m: FloatArray, at: Int) = Vec3(m[at].toDouble(), m[at + 1].toDouble(), m[at + 2].toDouble())

    /**
     * Looks at the middle of every piece of every mark, from the side it is read from. The first
     * thing in the way must be painted skin: not a gap past the edge of a fin, nor a panel that
     * covers the mark. On the first try the bomber's wing marks missed the wing altogether, a
     * tail code hung over the front of its fin, and a speed brake hid three figures of a number.
     */
    @Test
    fun everyMarkIsWholeAndInSight() {
        for (spec in Aircraft.all) {
            val marks = worn.getValue(spec.id)
            // The model is measured from the centre of gravity, the marks from the drawing's origin.
            val shift = spec.cgOnDrawing
            val parts = AircraftModels.build(spec).parts.filter { it.leg < 0 && it.kind != PartKind.PYLON && it.kind != PartKind.NOZZLE_GLOW }
            val bad = mutableMapOf<String, Int>()
            var pieces = 0
            for ((number, mark) in marks.withIndex()) {
                if (mark.shapes.size == 1) continue // A band runs off both edges of its fin on purpose.
                val right = mark.up cross mark.out
                // The triangles this mark could lie on, seen flat from in front.
                class Face(val kind: PartKind, val gloss: Float, val x: DoubleArray, val y: DoubleArray, val d: DoubleArray)
                val faces = parts.flatMap { p ->
                    (p.mesh.indices step 30).mapNotNull { i ->
                        val c = (0..2).map { point(p.mesh, i + it * 10) + shift - mark.at }
                        val d = DoubleArray(3) { c[it] dot mark.out }
                        if (d.max() > mark.depth || d.min() < -mark.depth) null
                        else Face(p.kind, p.mesh[i + 9], DoubleArray(3) { c[it] dot right }, DoubleArray(3) { c[it] dot mark.up }, d)
                    }
                }
                for (shape in mark.shapes) {
                    val x = shape.points.map { it[0] }.average(); val y = shape.points.map { it[1] }.average()
                    pieces++
                    val first = faces.mapNotNull { f ->
                        val area = (f.x[1] - f.x[0]) * (f.y[2] - f.y[0]) - (f.x[2] - f.x[0]) * (f.y[1] - f.y[0])
                        val b = ((x - f.x[0]) * (f.y[2] - f.y[0]) - (f.x[2] - f.x[0]) * (y - f.y[0])) / area
                        val c = ((f.x[1] - f.x[0]) * (y - f.y[0]) - (x - f.x[0]) * (f.y[1] - f.y[0])) / area
                        if (kotlin.math.abs(area) < 1e-9 || b < 0 || c < 0 || b + c > 1) null else f to f.d[0] * (1 - b - c) + f.d[1] * b + f.d[2] * c
                    }.maxByOrNull { it.second }?.first
                    val what = if (first == null) "nothing there" else if (first.kind !in Markings.PAINTED) "behind ${first.kind}" else if (first.gloss <= 0.25f || first.gloss >= 0.35f) "not on skin" else null
                    if (what != null) bad.merge("mark $number at ${mark.at}: $what", 1, Int::plus)
                }
            }
            println("[${spec.name}] ${marks.size} marks, $pieces pieces")
            assertTrue("${spec.name}: $bad", bad.isEmpty())
        }
    }

    /** An F on a flat panel: its upright must be on the reader's left, on either side of an aircraft. */
    @Test
    fun lettersReadTheRightWayRoundOnBothSides() {
        for (side in listOf(-1.0, 1.0)) {
            val panel = MeshBuilder()
            val out = Vec3(0.0, side, 0.0)
            val c = listOf(Vec3(1.0, side, -1.0), Vec3(-1.0, side, -1.0), Vec3(-1.0, side, 1.0), Vec3(1.0, side, 1.0))
            panel.quadN(c[0], out, c[1], out, c[2], out, c[3], out, rgb(0.5f, 0.5f, 0.5f, 0.27f))
            val blank = panel.build()
            val mark = Markings.Mark(Vec3(0.0, side, 0.0), out, Vec3(0.0, 0.0, -1.0), Markings.text("F", 1.0, rgb(0f, 0f, 0f)))
            val painted = Markings.paint(listOf(Part(PartKind.BODY, blank)), listOf(mark)).single().mesh
            var area = 0.0; var x = 0.0; var z = 0.0
            for (i in blank.size until painted.size step 30) {
                val (p, q, r) = (0..2).map { point(painted, i + it * 10) }
                val a = ((q - p) cross (r - p)).length() / 2
                area += a; x += a * (p.x + q.x + r.x) / 3; z += a * (p.z + q.z + r.z) / 3
                assertTrue("the paint must lie off the skin", listOf(p, q, r).all { side * it.y > 1.01 })
            }
            assertTrue("side $side: the F covers $area m^2", area in 0.2..0.4)
            // Someone looking at the left side has the nose on their left.
            assertTrue("side $side: the F is mirrored", x / area * -side > 0.03)
            assertTrue("side $side: the F is upside down", z / area < -0.03)
        }
    }
}
