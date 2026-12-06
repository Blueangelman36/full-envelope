package jetsim.physics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class TerrainTest {
    @Test
    fun theAirfieldIsFlatAtSeaLevel() {
        var checked = 0
        for (n in -5000..8000 step 250) for (e in -5000..5000 step 250) {
            if (Terrain.distanceToRunway(e.toDouble(), n.toDouble()) > 5000.0) continue
            assertEquals("ground at ($e, $n)", 0.0, Terrain.height(e.toDouble(), n.toDouble()), 0.0)
            checked++
        }
        assertTrue("should have checked the whole airfield area, checked $checked points", checked > 1500)
    }

    @Test
    fun nothingHighNearTheAirfield() {
        var highest = 0.0
        for (k in 0 until 720) for (r in 1..25) {
            val a = k * Math.PI / 360
            highest = maxOf(highest, Terrain.height(r * 1000.0 * sin(a), r * 1000.0 * cos(a)))
        }
        println("highest ground within 25 km: %.0f m".format(highest))
        assertTrue("hills within 25 km should stay low, found $highest m", highest < 600)
    }

    @Test
    fun mountainsToTheNorthEast() {
        var highest = 0.0
        for (e in 0..60) for (n in 30..100) highest = maxOf(highest, Terrain.height(e * 1000.0, n * 1000.0))
        println("highest ground 0-60 km east, 30-100 km north: %.0f m".format(highest))
        assertTrue("there should be mountains above 2,000 m, found $highest m", highest > 2000)
        assertTrue("the ground must stay under MAX_HEIGHT_M, found $highest m", highest < Terrain.MAX_HEIGHT_M)
    }

    @Test
    fun noCliffs() {
        // Steepest slope between points 20 m apart over a 100 km strip through the mountains.
        var steepest = 0.0
        var e = -10000.0
        while (e < 90000.0) {
            val n = 55000.0 + 0.3 * e
            val a = Terrain.height(e, n)
            val b = Terrain.height(e + 20.0, n)
            steepest = maxOf(steepest, abs(b - a) / 20.0)
            e += 20.0
        }
        println("steepest slope: %.2f".format(steepest))
        assertTrue("no cliffs: slope $steepest", steepest < 3.0)
    }

    @Test
    fun fewerDetailsForACoarseGridButTheSameShape() {
        // The renderer drops fine octaves for distant, coarse grids; the big shapes must stay.
        var diff = 0.0
        for (k in 0 until 200) {
            val e = 20000.0 + k * 300.0
            val n = 60000.0
            diff = maxOf(diff, abs(Terrain.height(e, n, 512.0) - Terrain.height(e, n)))
        }
        println("largest difference with a 512 m grid: %.0f m".format(diff))
        assertTrue("a coarse grid should change heights by less than 600 m, $diff", diff < 600)
    }

    @Test
    fun latticeIsStable() {
        // These numbers are also what the GPU's copy of the hash must give (see Shaders.kt).
        println("lattice(0,0)=${Terrain.lattice(0, 0)} lattice(-7,12)=${Terrain.lattice(-7, 12)}")
        assertTrue(Terrain.lattice(0, 0) in 0.0..1.0)
        assertEquals(Terrain.lattice(-7, 12), Terrain.lattice(-7, 12), 0.0)
    }
}
