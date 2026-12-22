package jetsim.render

import jetsim.physics.Aircraft
import jetsim.physics.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks each aircraft's 3D model against its flight model: wheels where the physics has them. */
class AircraftModelsTest {
    /** Vertex z values (body frame, down positive) of a mesh: 10 floats a vertex, z third. */
    private fun zs(mesh: FloatArray) = (2 until mesh.size step 10).map { mesh[it].toDouble() }

    @Test
    fun everyModelBuildsWithFiniteVertices() {
        for (spec in Aircraft.all) {
            val model = AircraftModels.build(spec)
            assertTrue("${spec.name} has no parts", model.parts.isNotEmpty())
            for (p in model.parts) {
                assertEquals("${spec.name} ${p.kind}: 10 floats a vertex", 0, p.mesh.size % 10)
                assertEquals("${spec.name} ${p.kind}: whole triangles", 0, (p.mesh.size / 10) % 3)
                assertTrue("${spec.name} ${p.kind} has a non-finite number", p.mesh.all { it.isFinite() })
            }
            val triangles = model.parts.sumOf { it.mesh.size } / 30
            println("[${spec.name}] ${model.parts.size} parts, $triangles triangles")
            assertTrue("${spec.name}: $triangles triangles is a lot for a phone", triangles < 60000)
        }
    }

    /**
     * The lit shader turns the normal round on a back face, so a triangle wound against its
     * own normals is lit from the wrong side. Mirrored panels were, and the right half of
     * every aircraft was dark (found 2026-12-22).
     */
    @Test
    fun everyTriangleIsWoundTheWayItsNormalsPoint() {
        for (spec in Aircraft.all) for (p in AircraftModels.build(spec).parts) {
            var backwards = 0
            for (i in p.mesh.indices step 30) {
                fun v(vertex: Int, at: Int) = (i + vertex * 10 + at).let { Vec3(p.mesh[it].toDouble(), p.mesh[it + 1].toDouble(), p.mesh[it + 2].toDouble()) }
                val face = (v(1, 0) - v(0, 0)) cross (v(2, 0) - v(0, 0))
                if (face.length() > 1e-9 && (face dot (v(0, 3) + v(1, 3) + v(2, 3))) < 0) backwards++
            }
            assertEquals("${spec.name} ${p.kind} (side ${p.side}): triangles wound backwards", 0, backwards)
        }
    }

    @Test
    fun wheelsReachTheGroundAndNothingElseDoes() {
        for (spec in Aircraft.all) {
            val model = AircraftModels.build(spec)
            val gearKinds = setOf(PartKind.NOSE_GEAR, PartKind.MAIN_GEAR, PartKind.NOSE_DOOR, PartKind.MAIN_DOOR)
            for ((i, leg) in spec.gear.withIndex()) {
                val part = model.parts.firstOrNull { it.leg == i && it.kind in gearKinds && it.kind != PartKind.NOSE_DOOR && it.kind != PartKind.MAIN_DOOR }
                assertTrue("${spec.name}: no model for gear leg $i", part != null)
                val bottom = zs(part!!.mesh).max()
                assertTrue("${spec.name} leg $i: wheels reach z=$bottom, the flight model has ${leg.position.z}",
                    bottom in leg.position.z - 0.1..leg.position.z + 0.03)
            }
            val ground = spec.gear.maxOf { it.position.z }
            for (p in model.parts) {
                if (p.kind in gearKinds || p.mesh.isEmpty()) continue
                val low = zs(p.mesh).max()
                assertTrue("${spec.name} ${p.kind} hangs to z=$low, below the wheels at $ground", low < ground - 0.1)
            }
        }
    }

    /**
     * The flight model hits the ground with a handful of points. From any attitude an aircraft
     * could scrape in, the lowest of them must be about as low as the lowest bit of the model:
     * none hanging below it, no wingtip or tail that sinks into the runway untouched.
     */
    @Test
    fun theCrashPointsFollowTheModel() {
        val fixed = setOf(PartKind.BODY, PartKind.NOSE, PartKind.CANOPY, PartKind.STAB, PartKind.RUDDER, PartKind.AILERON, PartKind.FLAPERON, PartKind.ELEVON, PartKind.ELEVATOR, PartKind.WINGTIP)
        for (spec in Aircraft.all) {
            val skin = AircraftModels.build(spec).parts.filter { it.kind in fixed }.map { it.mesh }
            var most = 0.0
            var least = 0.0
            for (pitch in -24..24 step 6) for (roll in -60..60 step 10) {
                val p = Math.toRadians(pitch.toDouble()); val r = Math.toRadians(roll.toDouble())
                val down = Vec3(-kotlin.math.sin(p), kotlin.math.sin(r) * kotlin.math.cos(p), kotlin.math.cos(r) * kotlin.math.cos(p))
                val drawn = skin.maxOf { m -> (m.indices step 10).maxOf { m[it] * down.x + m[it + 1] * down.y + m[it + 2] * down.z } }
                val felt = spec.structurePoints.maxOf { it dot down }
                most = maxOf(most, drawn - felt)
                least = minOf(least, drawn - felt)
            }
            println("[${spec.name}] ${spec.structurePoints.size} crash points: model at most %.2f m below them, they at most %.2f m below it".format(most, -least))
            assertTrue("${spec.name}: part of the model sinks $most m into the ground", most < 0.45)
            assertTrue("${spec.name}: a crash point hangs ${-least} m below the model", least > -0.1)
        }
    }

    @Test
    fun theCockpitViewHasAnInteriorAndAHiddenNose() {
        for (spec in Aircraft.all) {
            val kinds = AircraftModels.build(spec).parts.map { it.kind }.toSet()
            assertTrue("${spec.name} has no cockpit interior", PartKind.COCKPIT in kinds)
            if (spec.id != "asf") assertTrue("${spec.name} has no nose part to hide in the cockpit view", PartKind.NOSE in kinds)
        }
    }
}
