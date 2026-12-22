package jetsim.render

import jetsim.physics.AircraftSpec
import jetsim.physics.Vec3

/**
 * How an aircraft's paint is drawn close up (see the skin part of Shaders.LIT_FS): the size
 * of its panels in metres, how far its wings sweep (metres back per metre out, so the panel
 * lines follow them), how shiny it is, how much its paint is weathered, and whether it
 * wears the fighter's two greys.
 */
class SkinStyle(val panelM: Float, val sweep: Float, val gloss: Float, val wear: Float, val twoGreys: Boolean = false)

/**
 * An aircraft's 3D model: its moving parts, its [skin], and the size of its exhaust flame
 * ([flameWidth] across, [flameLength] along, relative to the fighter's).
 */
class AircraftModel(
    val parts: List<Part>,
    val skin: SkinStyle,
    val flameWidth: Double = 1.0,
    val flameLength: Double = 1.0,
)

object AircraftModels {
    /** The model for [spec], about its centre of gravity. */
    fun build(spec: AircraftSpec): AircraftModel {
        val m = onDrawing(spec.onDrawing())
        return AircraftModel(m.parts.map { it.movedBy(-spec.cgOnDrawing) }, m.skin, m.flameWidth, m.flameLength)
    }

    private fun Part.movedBy(d: Vec3): Part {
        for (i in mesh.indices step 10) {
            mesh[i] += d.x.toFloat()
            mesh[i + 1] += d.y.toFloat()
            mesh[i + 2] += d.z.toFloat()
        }
        return Part(kind, mesh, pivot + d, axis, side, leg, travel, swingPivot?.plus(d))
    }

    private fun onDrawing(spec: AircraftSpec): AircraftModel = when (spec.id) {
        "swb" -> AircraftModel(ModelBombers.swingWing(spec), SkinStyle(2.2f, 0.27f, 0.22f, 1.0f), flameWidth = 1.3, flameLength = 1.3)
        "fwb" -> AircraftModel(ModelBombers.flyingWing(spec), SkinStyle(3.4f, 0.69f, 0.26f, 0.8f))
        "m3r" -> AircraftModel(ModelHighSpeed.mach3(spec), SkinStyle(1.9f, 0.0f, 0.20f, 1.3f), flameWidth = 1.7, flameLength = 1.8)
        "m3b" -> AircraftModel(ModelMach3Bomber.build(spec), SkinStyle(2.6f, 0.0f, 0.26f, 0.45f), flameWidth = 1.35, flameLength = 1.7)
        "hb" -> AircraftModel(ModelBombers.heavy(spec), SkinStyle(2.4f, 0.74f, 0.18f, 1.2f))
        "rp" -> AircraftModel(ModelHighSpeed.rocket(spec), SkinStyle(1.0f, 0.62f, 0.24f, 1.1f), flameWidth = 1.1, flameLength = 2.2)
        else -> AircraftModel(ModelFighter.build(spec), SkinStyle(1.5f, 0.88f, 0.24f, 0.7f, twoGreys = true))
    }
}
