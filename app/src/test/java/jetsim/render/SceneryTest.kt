package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.Airport
import jetsim.physics.Terrain
import jetsim.physics.Vec3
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
            assertTrue("$t: too dark to see the ground", g > if (l.lamps > 0.5f) 0.2 else 0.35)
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
        for (k in tile.indices step 4 * Meshes.CLOUD_FLOATS) {
            val row = Math.floorMod((tile[k] / m).toInt(), Meshes.CLOUD_MAP_N)
            val col = Math.floorMod((tile[k + 1] / m).toInt(), Meshes.CLOUD_MAP_N)
            assertTrue("puff at row $row column $col", map[row * Meshes.CLOUD_MAP_N + col] > 0.1f)
        }
    }

    /** Fine noise on the wrapped position must repeat a whole number of times in 48 km. */
    @Test
    fun groundPatternsRepeatWithTheWrap() {
        val sizes = Regex("(?:tnoise\\(p / |onFace\\(p, [^v]*vHeight \\* 1.5, across, vec2\\()([0-9.]+)").findAll(Shaders.TERRAIN_FS).map { it.groupValues[1].toDouble() }.toSet()
        println("fine noise sizes: $sizes")
        assertTrue(sizes.isNotEmpty())
        for (s in sizes) {
            val repeats = 48000.0 / (s * Meshes.NOISE_N)
            assertEquals("$s m does not repeat in 48 km", Math.rint(repeats), repeats, 1e-9)
        }
    }

    /** The houses that stand up must be the ones painted on the ground, on dry land clear of the runway. */
    @Test
    fun villagesAreWhereTheyArePainted() {
        val fs = Shaders.TERRAIN_FS
        for (part in listOf("pick < ${Villages.SHARE}", "step(h1, ${Villages.HOUSES})", "fract(w / ${Villages.PLOT_M})", "floor(w / ${Villages.ROADS_M} + 0.5)", "mod(cross2, 20.0) + 61.0", "id + 5.0", "id + 91.0", "tnoise(land / 150.0)"))
            assertTrue("the ground shader has no $part", fs.contains(part))
        assertTrue(Shaders.TERRAIN_VS.contains("* ${Villages.BEND_M}"))
        for (airport in Airport.entries) {
            val villages = Villages.near(airport)
            val houses = villages.flatten()
            println("${airport.label}: ${villages.size} villages, ${houses.size} houses; its country ${Meshes.country(airport).size / 30} triangles")
            if (airport == Airport.STRIP) assertTrue("a village in the mountains", villages.isEmpty()) else assertTrue(villages.size in 6..40)
            for (h in houses) {
                assertTrue("a house by the runway", Terrain.clearing(h.east, h.north) > 1500)
                assertTrue("a house in a lake", Terrain.lakeMask(h.east, h.north) < 0.42 || Terrain.distanceToRunway(h.east, h.north) < 5400)
            }
        }
    }

    /** As bright from afar as up close, or a wood has a hard edge where the treetops fade out. */
    @Test
    fun treetopsAverageOutAndRepeat() {
        val map = Meshes.treetops()
        assertEquals(Meshes.TREES_N * Meshes.TREES_N * 4, map.size)
        assertTrue(map.all { it in 0f..1f })
        val mean = (0..3).map { c -> (c until map.size step 4).map { map[it] }.average() }
        println("treetops average: lean %.3f %.3f, height %.3f, tone %.3f".format(mean[0], mean[1], mean[2], mean[3]))
        for (m in mean) assertEquals(0.5, m, 0.03)
        val repeats = 48000 / Meshes.TREES_M
        assertEquals(Math.rint(repeats), repeats, 1e-9)
        assertTrue("the shader has another size", Shaders.TERRAIN_FS.contains("texture(uTrees, p / ${Meshes.TREES_M})"))
    }

    /** Every order draws every puff once, the farthest first. */
    @Test
    fun cloudsAreDrawnFarToNear() {
        val tile = Meshes.cloudTile()
        val stride = 4 * Meshes.CLOUD_FLOATS
        val puffs = tile.size / stride
        assertTrue("$puffs puffs are too many for 16-bit indices", puffs * 4 <= 65536)
        val orders = Meshes.cloudOrders(tile)
        assertEquals(Meshes.CLOUD_VIEWS * puffs * 6, orders.size)
        println("$puffs puffs of cloud")
        for (view in 0 until Meshes.CLOUD_VIEWS) {
            val a = 2 * Math.PI * view / Meshes.CLOUD_VIEWS
            val drawn = (0 until puffs).map { (orders[(view * puffs + it) * 6].toInt() and 0xffff) / 4 }
            assertEquals(puffs, drawn.toSet().size)
            val ahead = drawn.map { tile[it * stride] * Math.cos(a) + tile[it * stride + 1] * Math.sin(a) }
            for (i in 1 until puffs) assertTrue("view $view: a near puff is drawn before a far one", ahead[i] <= ahead[i - 1] + 1e-6)
        }
    }

    /** Wheels on the concrete, and nothing of one aircraft in another, a truck, a mast or a hangar. */
    @Test
    fun parkedAircraftStandClearOnTheirWheels() {
        class Box(val name: String, val lo: Vec3, val hi: Vec3) {
            fun meets(o: Box) = lo.x < o.hi.x && o.lo.x < hi.x && lo.y < o.hi.y && o.lo.y < hi.y && lo.z < o.hi.z && o.lo.z < hi.z
        }
        fun box(name: String, p: List<Vec3>) = Box(name, Vec3(p.minOf { it.x }, p.minOf { it.y }, p.minOf { it.z }), Vec3(p.maxOf { it.x }, p.maxOf { it.y }, p.maxOf { it.z }))
        fun points(mesh: FloatArray) = (mesh.indices step 10).map { Vec3(mesh[it].toDouble(), mesh[it + 1].toDouble(), mesh[it + 2].toDouble()) }
        for (field in Field.ALL) {
        val planes = field.parked.map { (id, north, east) ->
            val spec = Aircraft.byId(id)
            val (z, attitude) = AircraftModels.stance(spec)
            val b = box(id, points(AircraftModels.solid(AircraftModels.build(spec), wheels = true)).map { Vec3(north, east, z) + attitude.rotate(it) })
            println("$id parked: north %.1f to %.1f, east %.1f to %.1f, lowest %.3f m".format(b.lo.x, b.hi.x, b.lo.y, b.hi.y, b.hi.z))
            assertEquals("$id: its wheels are not on the ground", 0.0, b.hi.z, 0.06)
            assertTrue("$id sticks out over the taxiway", b.lo.y > 101)
            b
        }
        for (i in planes.indices) for (j in 0 until i) assertTrue("${planes[i].name} $i touches ${planes[j].name} $j", !planes[i].meets(planes[j]))
        val buildings = points(Meshes.buildings(field)).chunked(3).map { box("a building", it) }
        for (p in planes) assertTrue("${p.name} runs into something on the apron", buildings.none { it.meets(p) })
        assertTrue("a building on the taxiway or the runway", buildings.none { it.lo.y < 61 })
        }
    }

    @Test
    fun buildingsAreWoundTheWayTheirNormalsPoint() {
        for (field in Field.ALL) {
        val m = Meshes.buildings(field)
        println("${field.airport.label}: buildings of ${m.size / 30} triangles")
        var backwards = 0
        for (i in m.indices step 30) {
            fun v(vertex: Int, at: Int) = (i + vertex * 10 + at).let { Vec3(m[it].toDouble(), m[it + 1].toDouble(), m[it + 2].toDouble()) }
            val face = (v(1, 0) - v(0, 0)) cross (v(2, 0) - v(0, 0))
            if (face.length() > 1e-9 && (face dot (v(0, 3) + v(1, 3) + v(2, 3))) < 0) backwards++
        }
        assertEquals(0, backwards)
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
