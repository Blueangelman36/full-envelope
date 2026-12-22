package jetsim.render

import jetsim.physics.Aircraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** The light and the generated maps the ground is drawn with. */
class SceneryTest {
    @Test
    fun middayLeavesColoursAsTheyWereChosen() {
        // The ground shader multiplies every colour by this; at midday it has to be about 1.
        val g = TimeOfDay.MIDDAY.light.onLevelGround()
        println("midday light on level ground: ${g.joinToString { "%.3f".format(it) }}")
        for (v in g) assertEquals(1f, v, 0.08f)
    }

    @Test
    fun everyTimeOfDayCanBeFlown() {
        for (t in TimeOfDay.entries) {
            val l = t.light
            assertEquals(1f, sqrt(l.sun[0] * l.sun[0] + l.sun[1] * l.sun[1] + l.sun[2] * l.sun[2]), 1e-4f)
            assertTrue("$t: the sun is below the horizon", l.sun[1] > 0)
            val g = l.onLevelGround().average()
            println("$t: light on level ground %.2f".format(g))
            assertTrue("$t: too dark to see the ground", g > 0.35)
        }
    }

    @Test
    fun cloudShadowsLeaveMostOfTheGroundInSun() {
        val map = Meshes.cloudShadows(Meshes.cloudTile())
        assertEquals(Meshes.CLOUD_MAP_N * Meshes.CLOUD_MAP_N, map.size)
        val shaded = map.count { it > 0.5f }.toDouble() / map.size
        println("cloud shadow over %.1f%% of the ground".format(shaded * 100))
        assertTrue(map.all { it in 0f..1f })
        assertTrue("shade over $shaded", shaded in 0.02..0.35)
    }

    /** The middle of the cloud map's first cloud has to be in its own shadow map. */
    @Test
    fun shadowsLieUnderTheirClouds() {
        val tile = Meshes.cloudTile()
        val map = Meshes.cloudShadows(tile)
        val m = Meshes.CLOUD_TILE_M / Meshes.CLOUD_MAP_N
        for (k in tile.indices step 42) {
            val row = Math.floorMod((tile[k] / m).toInt(), Meshes.CLOUD_MAP_N)
            val col = Math.floorMod((tile[k + 1] / m).toInt(), Meshes.CLOUD_MAP_N)
            assertTrue("puff at row $row column $col", map[row * Meshes.CLOUD_MAP_N + col] > 0.1f)
        }
    }

    /** Fine noise on the wrapped position must repeat a whole number of times in 48 km. */
    @Test
    fun groundPatternsRepeatWithTheWrap() {
        val sizes = Regex("tnoise\\(p / ([0-9.]+)\\)").findAll(Shaders.TERRAIN_FS).map { it.groupValues[1].toDouble() }.toSet()
        println("fine noise sizes: $sizes")
        assertTrue(sizes.isNotEmpty())
        for (s in sizes) {
            val repeats = 48000.0 / (s * Meshes.NOISE_N)
            assertEquals("$s m does not repeat in 48 km", Math.rint(repeats), repeats, 1e-9)
        }
    }

    /** The flames, the eye and the wingtips are placed by the spec; the model has to be there. */
    @Test
    fun flamesComeOutOfTheTailOfTheModel() {
        for (spec in Aircraft.all) {
            val solid = AircraftModels.build(spec).parts.filter { it.kind == PartKind.BODY }
            for (n in spec.nozzles) {
                val near = solid.minOf { p -> (p.mesh.indices step 10).minOf { i ->
                    val dx = p.mesh[i] - n.x; val dy = p.mesh[i + 1] - n.y; val dz = p.mesh[i + 2] - n.z
                    sqrt(dx * dx + dy * dy + dz * dz)
                } }
                assertTrue("${spec.id}: nearest metal is $near m from the nozzle at $n", near < 1.6)
            }
        }
    }
}
