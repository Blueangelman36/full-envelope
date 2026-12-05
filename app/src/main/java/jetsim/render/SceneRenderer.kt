package jetsim.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import jetsim.app.CameraView
import jetsim.app.Command
import jetsim.app.FlightSession
import jetsim.physics.Quat
import jetsim.physics.Telemetry
import jetsim.physics.Vec3
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

/**
 * Steps the flight model and draws the world, once per display frame, on the GL thread.
 *
 * Everything is drawn relative to the camera: positions are subtracted in double
 * precision before they become floats, so nothing jitters 300 km from the runway.
 * Coordinates: the simulation's NED frame (x north, y east, z down) maps to GL as
 * x = east, y = up, z = south.
 *
 * Draw order: sky, ground, airfield and shadow (flat, no depth); solid objects (depth);
 * then the see-through things back to front as best we can: clouds, trails, flame.
 */
class SceneRenderer : GLSurfaceView.Renderer {
    companion object {
        const val FOV_Y_DEG = 50f
        private const val GROUND_RADIUS = 400000.0
        private const val PATTERN_PERIOD = 48000.0   // multiple of every ground pattern size
        private val SUN = floatArrayOf(-0.35f, 0.75f, -0.55f).let { v ->
            val l = kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
        }
        private const val TRAIL_FLOATS = 60000
    }

    private var skyProgram = 0
    private var groundProgram = 0
    private var flatProgram = 0
    private var litProgram = 0
    private var cloudProgram = 0
    private var trailProgram = 0
    private lateinit var skyMesh: Gl.Mesh
    private lateinit var groundMesh: Gl.Mesh
    private lateinit var airfieldMesh: Gl.Mesh
    private lateinit var shadowMesh: Gl.Mesh
    private lateinit var fighterMesh: Gl.Mesh
    private lateinit var stabMeshes: List<Gl.Mesh>
    private lateinit var gearMesh: Gl.Mesh
    private lateinit var flameMesh: Gl.Mesh
    private lateinit var sceneryMesh: Gl.Mesh
    private lateinit var cloudMesh: Gl.Mesh
    private lateinit var trailMesh: Gl.DynamicMesh

    private val trails = Trails()
    private val trailData = FloatArray(TRAIL_FLOATS)

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val invViewProj = FloatArray(16)
    private val model = FloatArray(16)
    private val local = FloatArray(16)
    private val scratch = FloatArray(16)
    private val mvp = FloatArray(16)

    private var width = 1
    private var height = 1
    private var lastNanos = 0L
    private var chaseAttitude = Quat.IDENTITY

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        skyProgram = Gl.program(Shaders.SKY_VS, Shaders.SKY_FS)
        groundProgram = Gl.program(Shaders.GROUND_VS, Shaders.GROUND_FS)
        flatProgram = Gl.program(Shaders.FLAT_VS, Shaders.FLAT_FS)
        litProgram = Gl.program(Shaders.LIT_VS, Shaders.LIT_FS)
        cloudProgram = Gl.program(Shaders.CLOUD_VS, Shaders.CLOUD_FS)
        trailProgram = Gl.program(Shaders.TRAIL_VS, Shaders.TRAIL_FS)

        val lit = intArrayOf(3, 3, 4)
        skyMesh = Gl.Mesh(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f), intArrayOf(2))
        groundMesh = Gl.Mesh(groundGrid(), intArrayOf(2))
        airfieldMesh = Gl.Mesh(Meshes.airfield(), intArrayOf(3, 2, 1))
        shadowMesh = Gl.Mesh(Meshes.shadow(), intArrayOf(3, 2, 1))
        fighterMesh = Gl.Mesh(Meshes.fighter(), lit)
        stabMeshes = listOf(Gl.Mesh(Meshes.stab(-1.0), lit), Gl.Mesh(Meshes.stab(1.0), lit))
        gearMesh = Gl.Mesh(Meshes.gear(FlightSession.sim.spec), lit)
        flameMesh = Gl.Mesh(Meshes.flame(), lit)
        sceneryMesh = Gl.Mesh(Meshes.scenery(), lit)
        cloudMesh = Gl.Mesh(Meshes.cloudTile(), intArrayOf(3, 2, 2))
        trailMesh = Gl.DynamicMesh(TRAIL_FLOATS, intArrayOf(3, 2))

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        lastNanos = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = max(w, 1)
        height = max(h, 1)
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0.0 else ((now - lastNanos) / 1e9).coerceIn(0.0, 0.1)
        lastNanos = now

        val sim = FlightSession.sim
        while (true) {
            when (val c = FlightSession.commands.poll() ?: break) {
                is Command.Reset -> {
                    sim.reset(c.start)
                    chaseAttitude = sim.attitude
                    trails.clear()
                    FlightSession.resetCount++
                }
                Command.ToggleGear -> sim.toggleGear()
            }
        }
        sim.setInput(FlightSession.input)
        if (!FlightSession.paused) sim.advance(dt)
        val t = sim.telemetry()
        FlightSession.telemetry = t
        trails.update(t, sim.spec)

        draw(t, dt)
    }

    private fun draw(t: Telemetry, dt: Double) {
        val spec = FlightSession.sim.spec
        val cameraView = FlightSession.view

        // Camera
        chaseAttitude = chaseAttitude.nlerp(t.attitude, 1 - exp(-dt / 0.25))
        val eye: Vec3
        val forward: Vec3
        val up: Vec3
        when (cameraView) {
            CameraView.CHASE -> {
                eye = t.position + chaseAttitude.rotate(Vec3(-30.0, 0.0, -7.0))
                forward = chaseAttitude.rotate(Vec3(1.0, 0.0, 0.12)).normalized()
                up = chaseAttitude.rotate(Vec3(0.0, 0.0, -1.0))
            }
            CameraView.COCKPIT -> {
                eye = t.position + t.attitude.rotate(spec.cockpit)
                forward = t.attitude.rotate(Vec3.X)
                up = t.attitude.rotate(Vec3(0.0, 0.0, -1.0))
            }
            CameraView.TOWER -> {
                eye = Vec3(1400.0, 130.0, -36.0)
                val toPlane = t.position - eye
                forward = if (toPlane.length() > 1) toPlane.normalized() else Vec3.X
                up = Vec3(0.0, 0.0, -1.0)
            }
        }
        // Never look from underground.
        val eyeSafe = if (eye.z > -1.0) Vec3(eye.x, eye.y, -1.0) else eye
        val altitude = -eyeSafe.z

        val near = if (cameraView == CameraView.COCKPIT) 0.3f else 1.0f
        val fov = if (cameraView == CameraView.TOWER) zoomForTower(t.position - eyeSafe) else FOV_Y_DEG
        Matrix.perspectiveM(proj, 0, fov, width.toFloat() / height, near, 600000f)
        val f = toGl(forward)
        val u = toGl(up)
        Matrix.setLookAtM(view, 0, 0f, 0f, 0f, f[0], f[1], f[2], u[0], u[1], u[2])
        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)
        Matrix.invertM(invViewProj, 0, viewProj, 0)

        val high = (altitude / 30000.0).coerceIn(0.0, 1.0)
        fun mix(a: Double, b: Double) = (a + (b - a) * high).toFloat()
        val fogColor = floatArrayOf(mix(0.74, 0.42), mix(0.83, 0.58), mix(0.93, 0.82))
        val skyColor = floatArrayOf(mix(0.42, 0.10), mix(0.58, 0.16), mix(0.86, 0.34))
        val fogDensity = (7.5e-5 / (1 + altitude / 3000.0)).toFloat()

        GLES30.glClearColor(fogColor[0], fogColor[1], fogColor[2], 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // 1. Sky, ground, airfield and shadow: flat or infinitely far, so no depth needed.
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)

        GLES30.glUseProgram(skyProgram)
        GLES30.glUniformMatrix4fv(loc(skyProgram, "uInvViewProj"), 1, false, invViewProj, 0)
        GLES30.glUniform3fv(loc(skyProgram, "uSunDir"), 1, SUN, 0)
        GLES30.glUniform1f(loc(skyProgram, "uAltitude"), altitude.toFloat())
        skyMesh.draw()

        GLES30.glUseProgram(groundProgram)
        GLES30.glUniformMatrix4fv(loc(groundProgram, "uViewProj"), 1, false, viewProj, 0)
        GLES30.glUniform1f(loc(groundProgram, "uCamAlt"), altitude.toFloat())
        GLES30.glUniform2f(
            loc(groundProgram, "uOffset"),
            floorMod(eyeSafe.y, PATTERN_PERIOD).toFloat(),
            floorMod(-eyeSafe.x, PATTERN_PERIOD).toFloat(),
        )
        GLES30.glUniform3fv(loc(groundProgram, "uFogColor"), 1, fogColor, 0)
        GLES30.glUniform1f(loc(groundProgram, "uFogDensity"), fogDensity)
        groundMesh.draw()

        GLES30.glUseProgram(flatProgram)
        GLES30.glUniform3fv(loc(flatProgram, "uFogColor"), 1, fogColor, 0)
        GLES30.glUniform1f(loc(flatProgram, "uFogDensity"), fogDensity)
        GLES30.glUniform1i(loc(flatProgram, "uMode"), 0)
        worldModel(Vec3.ZERO - eyeSafe, Quat.IDENTITY)
        setMatrices(flatProgram)
        airfieldMesh.draw()

        val agl = t.heightAboveGroundM
        if (agl < 400 && !t.crashed) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glUniform1i(loc(flatProgram, "uMode"), 1)
            GLES30.glUniform1f(loc(flatProgram, "uAlpha"), (0.5 * (1 - agl / 400)).toFloat())
            val heading = Quat.fromEuler(0.0, 0.0, Math.toRadians(t.headingDeg))
            worldModel(Vec3(t.position.x, t.position.y, -0.05) - eyeSafe, heading)
            setMatrices(flatProgram)
            shadowMesh.draw()
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        // 2. Solid objects, depth-tested.
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glUseProgram(litProgram)
        GLES30.glUniform3fv(loc(litProgram, "uSunDir"), 1, SUN, 0)
        GLES30.glUniform3fv(loc(litProgram, "uSkyColor"), 1, skyColor, 0)
        GLES30.glUniform3fv(loc(litProgram, "uFogColor"), 1, fogColor, 0)
        GLES30.glUniform1f(loc(litProgram, "uFogDensity"), fogDensity)
        GLES30.glUniform1i(loc(litProgram, "uUnlit"), 0)
        GLES30.glUniform1f(loc(litProgram, "uAlpha"), 1f)

        worldModel(Vec3.ZERO - eyeSafe, Quat.IDENTITY)
        setMatrices(litProgram)
        sceneryMesh.draw()

        val rel = t.position - eyeSafe
        val showAircraft = cameraView != CameraView.COCKPIT
        if (showAircraft) {
            worldModel(rel, t.attitude)
            setMatrices(litProgram)
            fighterMesh.draw()
            if (t.gearDown) gearMesh.draw()
            // All-moving tailplanes: together for pitch, split for roll.
            for ((i, side) in listOf(-1.0, 1.0).withIndex()) {
                val angle = t.elevatorRad - side * 0.5 * t.aileronRad
                val p = Meshes.stabPivot(side)
                Matrix.setIdentityM(local, 0)
                Matrix.translateM(local, 0, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                Matrix.rotateM(local, 0, Math.toDegrees(angle).toFloat(), 0f, 1f, 0f)
                Matrix.translateM(local, 0, -p.x.toFloat(), -p.y.toFloat(), -p.z.toFloat())
                worldModel(rel, t.attitude)
                Matrix.multiplyMM(scratch, 0, model, 0, local, 0)
                System.arraycopy(scratch, 0, model, 0, 16)
                setMatrices(litProgram)
                stabMeshes[i].draw()
            }
        }

        // 3. See-through things: no depth writes, so they don't hide each other.
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glUseProgram(cloudProgram)
        GLES30.glUniformMatrix4fv(loc(cloudProgram, "uView"), 1, false, view, 0)
        GLES30.glUniformMatrix4fv(loc(cloudProgram, "uProj"), 1, false, proj, 0)
        GLES30.glUniform3fv(loc(cloudProgram, "uFogColor"), 1, fogColor, 0)
        GLES30.glUniform1f(loc(cloudProgram, "uFogDensity"), fogDensity)
        val tile = Meshes.CLOUD_TILE_M
        val tx = floor(eyeSafe.x / tile)
        val ty = floor(eyeSafe.y / tile)
        val reach = if (altitude > 5000) 2 else 1
        for (i in -reach..reach) for (j in -reach..reach) {
            worldModel(Vec3((tx + i) * tile, (ty + j) * tile, 0.0) - eyeSafe, Quat.IDENTITY)
            GLES30.glUniformMatrix4fv(loc(cloudProgram, "uModel"), 1, false, model, 0)
            cloudMesh.draw()
        }

        val trailFloats = trails.build(eyeSafe, t.timeS, trailData)
        if (trailFloats > 0) {
            trailMesh.update(trailData, trailFloats)
            GLES30.glUseProgram(trailProgram)
            GLES30.glUniformMatrix4fv(loc(trailProgram, "uViewProj"), 1, false, viewProj, 0)
            GLES30.glUniform3fv(loc(trailProgram, "uFogColor"), 1, fogColor, 0)
            GLES30.glUniform1f(loc(trailProgram, "uFogDensity"), fogDensity)
            trailMesh.draw()
        }

        if (showAircraft && t.afterburner > 0.05 && !t.crashed) {
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
            GLES30.glUseProgram(litProgram)
            GLES30.glUniform1i(loc(litProgram, "uUnlit"), 1)
            GLES30.glUniform1f(loc(litProgram, "uAlpha"), (0.35 + 0.65 * t.afterburner).toFloat())
            val flicker = 1.0 + 0.06 * kotlin.math.sin(t.timeS * 47.0)
            for (n in spec.nozzles) {
                worldModel(rel + t.attitude.rotate(n + Vec3(-0.55, 0.0, 0.0)), t.attitude, ((2.0 + 5.0 * t.afterburner) * flicker).toFloat())
                setMatrices(litProgram)
                flameMesh.draw()
            }
            GLES30.glUniform1i(loc(litProgram, "uUnlit"), 0)
        }

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
    }

    /** Narrows the tower camera's view as the aircraft gets further away, like a zoom lens. */
    private fun zoomForTower(toPlane: Vec3): Float {
        val d = toPlane.length()
        return (FOV_Y_DEG * (300.0 / max(d, 300.0)).pow(0.8)).toFloat().coerceAtLeast(2f)
    }

    private fun floorMod(v: Double, m: Double) = v - floor(v / m) * m

    private fun loc(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)

    private fun setMatrices(program: Int) {
        Matrix.multiplyMM(mvp, 0, viewProj, 0, model, 0)
        GLES30.glUniformMatrix4fv(loc(program, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(loc(program, "uModel"), 1, false, model, 0)
    }

    /**
     * Model matrix: an NED-frame object at [relNed] from the camera, oriented by [q].
     * [lengthScale] stretches only along the object's own x axis (the flame's length).
     */
    private fun worldModel(relNed: Vec3, q: Quat, lengthScale: Float = 1f) {
        val cx = toGl(q.rotate(Vec3.X))
        val cy = toGl(q.rotate(Vec3.Y))
        val cz = toGl(q.rotate(Vec3.Z))
        val p = toGl(relNed)
        model[0] = cx[0] * lengthScale; model[1] = cx[1] * lengthScale; model[2] = cx[2] * lengthScale; model[3] = 0f
        model[4] = cy[0]; model[5] = cy[1]; model[6] = cy[2]; model[7] = 0f
        model[8] = cz[0]; model[9] = cz[1]; model[10] = cz[2]; model[11] = 0f
        model[12] = p[0]; model[13] = p[1]; model[14] = p[2]; model[15] = 1f
    }

    private fun toGl(v: Vec3) = floatArrayOf(v.y.toFloat(), (-v.z).toFloat(), (-v.x).toFloat())

    /**
     * A square grid centred on the camera, dense near it and coarse far away
     * (spacing grows with the cube of the distance), so the triangles under the
     * aircraft are small enough for float precision.
     */
    private fun groundGrid(): FloatArray {
        val n = 48
        val coords = DoubleArray(2 * n + 1) { i ->
            val t = (i - n).toDouble() / n
            kotlin.math.sign(t) * kotlin.math.abs(t).pow(3.0) * GROUND_RADIUS
        }
        val out = FloatArray(2 * n * 2 * n * 12)
        var k = 0
        for (i in 0 until 2 * n) for (j in 0 until 2 * n) {
            val x0 = coords[i].toFloat(); val x1 = coords[i + 1].toFloat()
            val z0 = coords[j].toFloat(); val z1 = coords[j + 1].toFloat()
            for (v in floatArrayOf(x0, z0, x1, z0, x1, z1, x0, z0, x1, z1, x0, z1)) out[k++] = v
        }
        return out
    }
}
