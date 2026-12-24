package jetsim.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import jetsim.app.CameraView
import jetsim.app.Command
import jetsim.app.FlightSession
import jetsim.app.Graphics
import jetsim.physics.Aircraft
import jetsim.physics.AircraftSpec
import jetsim.physics.Airport
import jetsim.physics.ChallengeState
import jetsim.physics.EngineKind
import jetsim.physics.FlightSim
import jetsim.physics.Flyer
import jetsim.physics.LaunchMate
import jetsim.physics.MountainRun
import jetsim.physics.OtherAircraft
import jetsim.physics.Quat
import jetsim.physics.Storms
import jetsim.physics.Telemetry
import jetsim.physics.Terrain
import jetsim.physics.Traffic
import jetsim.physics.Vec3
import jetsim.physics.Weather
import jetsim.physics.smoothstep
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Steps the flight model and draws the world, once per display frame, on the GL thread.
 *
 * Everything is drawn relative to the camera: positions are subtracted in double
 * precision before they become floats, so nothing jitters 300 km from the runway.
 * Coordinates: the simulation's NED frame (x north, y east, z down) maps to GL as
 * x = east, y = up, z = south.
 *
 * Draw order: the shadow map; terrain (nested grids, finest first, the stencil buffer keeping
 * each coarser grid out of where a finer one drew); airfield; the aircraft's shadow; solid
 * objects; the sky, where nothing else is; then the see-through things: clouds, trails, canopy, flame.
 */
class SceneRenderer : GLSurfaceView.Renderer {
    companion object {
        const val FOV_Y_DEG = 50f
        private const val PATTERN_PERIOD = 48000.0   // multiple of every ground pattern size
        private const val TRAIL_FLOATS = 120000
        private const val PANEL_HZ = 30
        private const val EARTH_RADIUS = 6371000.0

        // Terrain grids: each a square of 2N cells a side, spacing doubling from level to level.
        private const val GRID_N = 32
        private const val GRID_HOLE = 14
        private const val GRID_S0 = 8.0
        /** Enough grids to reach the horizon from a rocket plane's 100 km. */
        private const val GRID_LEVELS = 14
        /** The ground and sky reach at least this far (metres); further when the horizon does. */
        private const val MIN_REACH = 500000.0

        /** Default chase camera: 30.8 m from the jet, 13 degrees above its tail. */
        private const val CHASE_DISTANCE = 30.8
        private const val CHASE_ELEVATION_DEG = 13.1
        /** How much lower it looks from while the rocket plane hangs under the bomber's wing. */
        private const val PAIR_LOWER_DEG = 25.0
        /** The other aircraft of a wing drop is under a pixel across by here (metres). */
        private const val COMPANION_REACH = 60000.0
        /** Side of the map of the aircraft's shadows on itself; LIT_FS has the number too. */
        private const val SHADOW_N = 1024

        /** Within this of an airport's apron its buildings are drawn, and their shadows (metres). */
        private const val NEAR_FIELD = 15000.0
        /** Beyond this the parked aircraft are only a few dots each, and not drawn (metres). */
        private const val PARKED_REACH = 6000.0
        /** Beyond this another aircraft in flight is under a pixel, and not drawn (metres). */
        private const val PASSING_REACH = 25000.0

        /** How strong an aircraft's own lights are, for LAMP_VS. */
        private const val WINGTIP_LIGHT = 0.55
        private const val STROBE = 5.0
        /** How strong the landing lights and the apron's floodlights are on what they fall on: about midday's light close by. */
        private const val BEAM = 1.15f
        private const val FLOOD = 0.62f
        /** Parts whose bright corners aren't lamps. */
        private val UNLIT = setOf(PartKind.STROBES, PartKind.NOZZLE_GLOW, PartKind.COCKPIT, PartKind.PROW)
        /** The light on a cockpit's panel at night: red in the older ones, dim white in the glass cockpits. */
        private val RED_CABIN = floatArrayOf(0.34f, 0.105f, 0.055f)
        private val WHITE_CABIN = floatArrayOf(0.15f, 0.17f, 0.18f)
        private val OLD_COCKPITS = setOf("m3r", "m3b", "hb", "rp")

        private val VAPOUR = floatArrayOf(0.97f, 0.98f, 1.0f)
        private val BOLT = floatArrayOf(1.6f, 1.55f, 1.9f)
        private val SMOKE = floatArrayOf(0.16f, 0.15f, 0.15f)
        private val YOUR_TRACER = floatArrayOf(1.0f, 0.86f, 0.45f)
        private val THEIR_TRACER = floatArrayOf(1.0f, 0.36f, 0.22f)
    }

    private var skyProgram = 0
    private var terrainProgram = 0
    private var flatProgram = 0
    private var litProgram = 0
    private var shadowProgram = 0
    private var cloudProgram = 0
    private var trailProgram = 0
    private var depthProgram = 0
    private var deckProgram = 0
    private var lampProgram = 0
    private var starProgram = 0
    /** The shadow map's texture and framebuffer; null on a phone that can't draw one. */
    private var shadowMap: Pair<Int, Int>? = null
    private val toLight = FloatArray(16)
    private lateinit var skyMesh: Gl.Mesh
    private lateinit var terrainFull: Gl.IndexedMesh
    private lateinit var terrainRing: Gl.IndexedMesh
    private var places = emptyList<Place>()
    /** An airport ready to draw: what is in its own frame, and [country], which lies along the world's axes from its place. */
    private class Place(
        val field: Field, val surface: Gl.Mesh, val runwayside: Gl.Mesh, val buildings: Gl.Mesh, val country: Gl.Mesh,
        val middle: Vec3, val radius: Double, val lamps: Gl.Mesh, val glideSlope: Gl.Mesh, val beacon: List<Gl.Mesh>,
    ) {
        /** How much lower the curve of the Earth puts it than flat ground would, as TERRAIN_VS lowers the ground; 0 beside its runway. */
        var sunk = 0.0
        /** From the camera to the airport's place, for this frame. */
        var at = Vec3.ZERO
        var near = false
    }
    private lateinit var flameMesh: Gl.Mesh
    /** The kinds of aircraft in [Field.parked], the mesh, its paint, and its place on its wheels. */
    private val parked = HashMap<String, Parked>()
    /** Aircraft of the traffic, one mesh each: by [AircraftSpec.id] and whether the wheels are down. */
    private val passing = HashMap<Pair<String, Boolean>, Passing>()
    private class Passing(val mesh: Gl.Mesh, val lights: Gl.Mesh?, val lamps: Gl.Mesh, val strobes: Gl.Mesh, val skin: SkinStyle, val radius: Double)
    private lateinit var nextRingMesh: Gl.Mesh
    private lateinit var ringMesh: Gl.Mesh
    private class Parked(val mesh: Gl.Mesh, val skin: SkinStyle, val radius: Double, val height: Double, val attitude: Quat)
    private lateinit var sockMesh: Gl.Mesh
    private lateinit var landingLamp: Gl.Mesh
    private lateinit var starMesh: Gl.Mesh
    private lateinit var townMesh: Gl.DynamicMesh
    private var towns = Towns()
    private lateinit var deckMesh: Gl.IndexedMesh
    private var cloudMesh: Gl.IndexedMesh? = null
    /** The cover and storms [cloudMesh] was made for, and when; it is made again when they change. */
    private var cloudsFor: Pair<Int, Boolean>? = null
    private var cloudsAt = 0L
    private lateinit var trailMesh: Gl.DynamicMesh
    /** The hands, screens and controls in the cockpit, drawn afresh [PANEL_HZ] times a second. */
    private lateinit var panelMesh: Gl.DynamicMesh
    private val pen = Pen(FloatArray(Cockpits.LIVE_FLOATS))
    private var panelAt = 0L
    private var panelFor = ""
    /** How far the pilot's head has moved from where it rests, metres in the aircraft's own axes. */
    private var head = Vec3.ZERO
    /** Each aircraft's model and its GL meshes, made the first time it is drawn. */
    private val models = HashMap<String, Pair<AircraftModel, List<Drawn>>>()
    /** A part with its mesh, and the lights on it if it has any. */
    private data class Drawn(val part: Part, val mesh: Gl.Mesh, val lamps: Gl.Mesh?)
    /** An aircraft to draw this frame: its shape, where its parts are, and where it is from the camera. */
    private class Craft(val spec: AircraftSpec, val shape: AircraftModel, val parts: List<Drawn>, val t: Telemetry, val rel: Vec3) {
        val sweepRad = spec.sweep?.let { Math.toRadians((it.aftDeg - it.forwardDeg) * t.wingSweep) } ?: 0.0
    }
    /** How far the outside camera has moved back to take in both aircraft of a wing drop: 0 not at all .. 1. */
    private var pairView = 0.0
    private var stencil = false

    private var trails = Trails()
    /** The bomber's, once you have left it in the rocket plane. */
    private var companionTrails = Trails()
    /** The opponent's in a dogfight, and which opponent they belong to. */
    private val foeTrails = Trails()
    private var foeRound = -1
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
    private var rateStart = 0L
    private var rateFrames = 0
    private var chaseAttitude = Quat.IDENTITY
    private var flybyEye: Vec3? = null

    // Per-frame atmosphere, shared by every shader that fogs.
    private val horizon = FloatArray(3)
    private val zenith = FloatArray(3)
    private val sunGlow = FloatArray(3)
    private val horizonSun = FloatArray(3)
    /** The layer of cloud's noise. */
    private val layer = Overcast(Meshes.noiseTable())
    /** What the weather does to this frame, and the light it leaves. */
    private var sky = Overhead(TimeOfDay.MIDDAY.light, Weather.STILL, Vec3.ZERO, Vec3.ZERO, 0.0, layer)
    private val light get() = sky.light
    private var cloudMap = 0
    private var noiseMap = 0
    private var treeMap = 0
    private lateinit var cloudShade: FloatArray
    private var dip = 0f
    private var camY = 0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        skyProgram = Gl.program(Shaders.SKY_VS, Shaders.SKY_FS)
        terrainProgram = Gl.program(Shaders.TERRAIN_VS, Shaders.TERRAIN_FS)
        flatProgram = Gl.program(Shaders.FLAT_VS, Shaders.FLAT_FS)
        litProgram = Gl.program(Shaders.LIT_VS, Shaders.LIT_FS)
        shadowProgram = Gl.program(Shaders.SHADOW_VS, Shaders.SHADOW_FS)
        cloudProgram = Gl.program(Shaders.CLOUD_VS, Shaders.CLOUD_FS)
        trailProgram = Gl.program(Shaders.TRAIL_VS, Shaders.TRAIL_FS)
        depthProgram = Gl.program(Shaders.DEPTH_VS, Shaders.DEPTH_FS)
        deckProgram = Gl.program(Shaders.DECK_VS, Shaders.DECK_FS)
        lampProgram = Gl.program(Shaders.LAMP_VS, Shaders.LAMP_FS)
        starProgram = Gl.program(Shaders.STAR_VS, Shaders.STAR_FS)
        shadowMap = Gl.shadowMap(SHADOW_N)

        val lit = intArrayOf(3, 3, 4)
        skyMesh = Gl.Mesh(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f), intArrayOf(2))
        val grid = Meshes.terrainGrid(GRID_N)
        terrainFull = Gl.IndexedMesh(grid, intArrayOf(2), Meshes.terrainIndices(GRID_N, 0))
        terrainRing = Gl.IndexedMesh(grid, intArrayOf(2), Meshes.terrainIndices(GRID_N, GRID_HOLE))
        flameMesh = Gl.Mesh(Meshes.flame(), lit)
        sockMesh = Gl.Mesh(Meshes.windsock(), lit)
        fun lamps(data: FloatArray) = Gl.Mesh(data, Lamps.LAYOUT, GLES30.GL_POINTS)
        places = Field.ALL.map { f ->
            val a = f.airport
            val country = Meshes.country(a)
            val middle = Vec3(a.north, a.east, -a.elevationM)
            Place(f, Gl.Mesh(Meshes.airfield(f), intArrayOf(3, 2, 1)), Gl.Mesh(Meshes.runwayside(f), lit), Gl.Mesh(Meshes.buildings(f), lit), Gl.Mesh(country, lit), middle,
                (country.indices step 10).maxOf { (Vec3(country[it].toDouble() + a.north, country[it + 1].toDouble() + a.east, country[it + 2].toDouble()) - middle).length() },
                lamps(NightLights.field(f)), lamps(NightLights.glideSlope(f)), listOf(false, true).map { lamps(NightLights.beacon(f, it)) })
        }
        landingLamp = lamps(Lamps().apply { add(Vec3.ZERO, Lamps.WHITE, 9.0, north = 1.0) }.build())
        starMesh = Gl.Mesh(NightLights.stars(), intArrayOf(3, 4), GLES30.GL_POINTS)
        townMesh = Gl.DynamicMesh(Towns().data.size, Lamps.LAYOUT, GLES30.GL_POINTS)
        towns = Towns()
        deckMesh = Meshes.deckDisc().let { (at, idx) -> Gl.IndexedMesh(at, intArrayOf(2), idx) }
        nextRingMesh = Gl.Mesh(Meshes.ring(MountainRun.RADIUS_M, floatArrayOf(1.0f, 0.72f, 0.16f, -1f)), lit)
        ringMesh = Gl.Mesh(Meshes.ring(MountainRun.RADIUS_M, floatArrayOf(0.80f, 0.90f, 1.0f, -1f)), lit)
        parked.clear()
        passing.clear()
        cloudMesh = null   // it went with the old GL context
        cloudsFor = null
        makeClouds()
        noiseMap = Gl.repeatingMap(Meshes.noiseTable(), Meshes.NOISE_N, rgba = true, shrinks = false)
        treeMap = Gl.repeatingMap(Meshes.treetops(), Meshes.TREES_N, rgba = true)
        trailMesh = Gl.DynamicMesh(TRAIL_FLOATS, intArrayOf(3, 2))
        panelMesh = Gl.DynamicMesh(Cockpits.LIVE_FLOATS, intArrayOf(3, 3, 4))
        panelFor = ""
        models.clear()   // a new GL context: the old meshes are gone
        locations.clear()
        modelOf(FlightSession.sim.spec)
        // Now, not when first seen: making one takes long enough to notice in flight.
        for (f in Field.ALL) for (s in f.parked) if (s.id !in parked) parked[s.id] = park(s.id)

        val bits = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_STENCIL_BITS, bits, 0)
        stencil = bits[0] >= 8
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        lastNanos = 0L
    }

    /** Makes the clouds for the weather, if they aren't those already. A few times a second at most, while a finger drags the setting. */
    private fun makeClouds() {
        val w = FlightSession.sim.air.weather
        val key = Pair(round(w.cover * 20).toInt(), w.thunder)
        val now = System.nanoTime()
        if (key == cloudsFor || (cloudsFor != null && now - cloudsAt < 250_000_000L)) return
        val first = cloudsFor == null
        cloudsFor = key
        cloudsAt = now
        val clouds = Meshes.cloudTile(key.first / 20.0, key.second)
        cloudMesh?.delete()
        cloudMesh = Gl.IndexedMesh(clouds, intArrayOf(3, 2, 3, 3), Meshes.cloudOrders(clouds))
        cloudShade = Meshes.cloudShadows(clouds)
        if (!first) GLES30.glDeleteTextures(1, intArrayOf(cloudMap), 0)
        cloudMap = Gl.repeatingMap(cloudShade, Meshes.CLOUD_MAP_N)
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
        rateFrames++
        if (rateStart == 0L) rateStart = now
        if (now - rateStart > 500_000_000L) {
            FlightSession.frameRate = rateFrames * 1e9 / (now - rateStart)
            rateStart = now
            rateFrames = 0
        }

        // Challenges are always flown in the same fair weather, or their best times would mean nothing.
        fun weather() = if (FlightSession.world.challenge != null) Weather.STILL else FlightSession.settings.weather
        FlightSession.sim.air.weather = weather()
        FlightSession.sim.route = FlightSession.settings.route
        while (true) {
            when (val c = FlightSession.commands.poll() ?: break) {
                is Command.Reset -> {
                    FlightSession.sim.air.weather = FlightSession.settings.weather
                    FlightSession.sim.reset(c.start)
                    FlightSession.world.clear(FlightSession.sim)
                    restarted()
                }
                is Command.SelectAircraft -> {
                    val spec = Aircraft.byId(c.id)
                    if (spec.id != FlightSession.sim.spec.id) {
                        val air = FlightSession.sim.air
                        FlightSession.sim = FlightSim(spec).also {
                            it.air.follow(air)
                            it.route = FlightSession.settings.route
                            it.air.weather = FlightSession.settings.weather
                            it.reset(c.start ?: spec.starts.first())
                        }
                        FlightSession.world.clear(FlightSession.sim)
                        restarted()
                    }
                }
                is Command.StartChallenge -> {
                    val spec = Aircraft.stealthFighter
                    val air = FlightSession.sim.air
                    if (FlightSession.sim.spec.id != spec.id) FlightSession.sim = FlightSim(spec).also { it.air.follow(air) }
                    FlightSession.sim.air.weather = Weather.STILL
                    FlightSession.world.start(c.kind, FlightSession.sim)
                    restarted()
                }
                Command.ToggleGear -> FlightSession.sim.toggleGear()
                is Command.Fail -> FlightSession.sim.fail(c.kind)
                is Command.Mend -> FlightSession.sim.mend(c.kind)
                Command.Drop -> {
                    FlightSession.sim.drop()
                    FlightSession.sim.dropRocket()?.let {
                        FlightSession.sim = it
                        // The trails behind the bomber stay with the bomber.
                        trails = companionTrails.also { companionTrails = trails }
                        trails.clear()
                    }
                }
            }
        }
        val sim = FlightSession.sim
        makeClouds()
        sim.setInput(FlightSession.input)
        if (!FlightSession.paused) sim.advance(dt)
        val world = FlightSession.world
        val mode = FlightSession.settings.traffic
        world.step(sim, mode, FlightSession.settings.surpriseFailure)
        val t = sim.telemetry()
        FlightSession.telemetry = t
        val challenge = world.challenge?.state()
        FlightSession.challenge = challenge
        // One a frame, from when the traffic is turned on in the menu: making them all at once would be a long stop.
        Traffic.kinds(mode).firstOrNull { it !in passing }?.let { passing[it] = pass(it.first, it.second) }
        trails.update(t, sim.spec)
        val other = t.companion?.let { cruising(t, it) }
        if (other != null) companionTrails.update(other, t.companion.spec)

        val others = challenge?.let { listOfNotNull(it.opponent) } ?: world.others()
        val foe = others.firstOrNull { !it.traffic }
        if (challenge?.round != foeRound) { foeTrails.clear(); foeRound = challenge?.round ?: -1 }
        val foeNow = foe?.let { flying(t, it.position, it.attitude, it.velocity, it.load, if (it.falling) 1.0 else it.afterburner) }
        if (foeNow != null) foeTrails.update(foeNow, foe.spec, foe.falling)

        draw(t, other, others, challenge, foeNow, dt)
    }

    private fun modelOf(spec: AircraftSpec) = models.getOrPut(spec.id) {
        val lit = intArrayOf(3, 3, 4)
        val m = AircraftModels.build(spec)
        m to m.parts.filter { it.mesh.isNotEmpty() }.map { p ->
            val lamps = when (p.kind) { PartKind.STROBES -> NightLights.of(p, STROBE); in UNLIT -> FloatArray(0); else -> NightLights.of(p, WINGTIP_LIGHT) }
            Drawn(p, Gl.Mesh(p.mesh, lit), if (lamps.isEmpty()) null else Gl.Mesh(lamps, Lamps.LAYOUT, GLES30.GL_POINTS))
        }
    }

    private fun park(id: String): Parked {
        val spec = Aircraft.byId(id)
        val shape = modelOf(spec).first
        val stance = AircraftModels.stance(spec)
        return Parked(Gl.Mesh(AircraftModels.solid(shape, wheels = true), intArrayOf(3, 3, 4)), shape.skin, shape.radius, stance.first, stance.second)
    }

    private fun pass(id: String, wheels: Boolean): Passing {
        val lit = intArrayOf(3, 3, 4)
        val shape = models[id]?.first ?: AircraftModels.build(Aircraft.byId(id))
        val lights = shape.parts.filter { it.kind == PartKind.STROBES && it.mesh.isNotEmpty() }.map { it.mesh }
        return Passing(Gl.Mesh(AircraftModels.solid(shape, wheels), lit), if (lights.isEmpty()) null else Gl.Mesh(lights.reduce { a, b -> a + b }, lit),
            lampsOf(shape, false), lampsOf(shape, true), shape.skin, shape.radius)
    }

    /** The wingtip lights, or the [strobes], of a whole aircraft with its wings forward. */
    private fun lampsOf(shape: AircraftModel, strobes: Boolean): Gl.Mesh {
        val all = shape.parts.filter { if (strobes) it.kind == PartKind.STROBES else it.kind !in UNLIT }.map { NightLights.of(it, if (strobes) STROBE else WINGTIP_LIGHT) }
        return Gl.Mesh(all.fold(FloatArray(0)) { a, b -> a + b }, Lamps.LAYOUT, GLES30.GL_POINTS)
    }

    /** Runs [each] for the traffic that can be seen, with the model matrix set for it. */
    private fun forPassing(others: List<OtherAircraft>, eye: Vec3, cam: Camera, each: (OtherAircraft, Passing) -> Unit) {
        for (o in others) {
            if (!o.traffic) continue
            val p = passing[o.spec.id to o.gearDown] ?: continue
            val at = o.position - eye
            if (at.length() > PASSING_REACH || !visible(at, p.radius, cam)) continue
            worldModel(at, o.attitude)
            each(o, p)
        }
    }

    /** Runs [each] for the aircraft parked at [place] that can be seen, with the model matrix set for it. */
    private fun forParked(place: Place, eye: Vec3, cam: Camera, each: (Parked) -> Unit) {
        val f = place.field
        if ((f.middle - eye).length() > PARKED_REACH) return
        for (s in f.parked) {
            val p = parked[s.id] ?: continue
            val at = place.at + f.airport.turned(Vec3(s.x, s.y, p.height))
            if (!visible(at, p.radius * 1.5, cam)) continue
            worldModel(at, f.airport.attitude * p.attitude)
            each(p)
        }
    }

    /** The model matrix for what is made in [place]'s own frame. */
    private fun fieldModel(place: Place) = worldModel(place.at, place.field.airport.attitude)

    /** The other aircraft of a wing drop, with its engines at cruise. */
    private fun cruising(t: Telemetry, c: LaunchMate) = flying(t, c.position, c.attitude, c.velocity, 1.0, 0.0)

    /** An aircraft that isn't simulated, as a snapshot to draw: gear and flaps up, controls centred. */
    private fun flying(t: Telemetry, position: Vec3, attitude: Quat, velocity: Vec3, load: Double, burner: Double) = t.copy(
        position = position, attitude = attitude, velocity = velocity, altitudeFt = -position.z * 3.28084,
        gearDown = false, gearPosition = 0.0, flapPosition = 0.0, speedBrakePosition = 0.0, strutCompressionM = emptyList(), wingSweep = 0.0,
        elevatorRad = 0.0, aileronRad = 0.0, rudderRad = 0.0, alphaDeg = 3.0 * (load - 1), loadFactor = load, afterburner = burner, thrustN = 1.0,
        trueKt = velocity.length() * 1.943844, onGround = false, crashed = false,
    )

    private fun restarted() {
        chaseAttitude = FlightSession.sim.attitude
        flybyEye = null
        trails.clear()
        companionTrails.clear()
        foeTrails.clear()
        pairView = if (FlightSession.sim.canDrop) 1.0 else 0.0
        FlightSession.resetCount++
    }

    private class Camera(val eye: Vec3, val forward: Vec3, val up: Vec3, val fovDeg: Float, val near: Float)

    private fun camera(t: Telemetry, dt: Double): Camera {
        val spec = FlightSession.sim.spec
        val v = FlightSession.view
        val adj = FlightSession.adjust(v)
        val pairWanted = if (t.companion?.attached == true) 1.0 else 0.0
        pairView += (pairWanted - pairView) * (1 - exp(-dt / 1.2))
        chaseAttitude = chaseAttitude.nlerp(t.attitude, 1 - exp(-dt / 0.25))
        return when (v) {
            CameraView.CHASE, CameraView.LOCKED -> {
                // Orbit round the aircraft in its own frame (smoothed for chase, rigid for locked).
                val frame = if (v == CameraView.CHASE) chaseAttitude else t.attitude
                // With the rocket plane under a bomber's wing, look at the two of them from
                // below, where it can be seen; after the drop, move in on the rocket plane.
                val pair = t.companion?.takeIf { pairView > 0.001 }
                val size = if (pair == null) spec.lengthM else spec.lengthM + (max(pair.spec.lengthM, spec.lengthM) - spec.lengthM) * pairView
                val middle = if (pair == null) t.position else t.position + (pair.position - t.position) * (0.5 * pairView)
                // Further back for a bigger aircraft, so it fills the screen about the same.
                val dist = CHASE_DISTANCE * adj.zoom * (size / 19.0).coerceIn(0.8, 2.6)
                val yaw = Math.toRadians(adj.yawDeg)
                val el = Math.toRadians((CHASE_ELEVATION_DEG - PAIR_LOWER_DEG * pairView + adj.pitchDeg).coerceIn(-75.0, 80.0))
                val offset = Vec3(-cos(el) * cos(yaw), cos(el) * sin(yaw), -sin(el)) * dist
                val eye = middle + frame.rotate(offset)
                // Aim a little above the jet, so it sits below the HUD's centre.
                val target = middle + frame.rotate(Vec3(0.0, 0.0, -0.11 * dist))
                Camera(eye, (target - eye).normalized(), frame.rotate(Vec3(0.0, 0.0, -1.0)), FOV_Y_DEG, (0.03 * dist).toFloat().coerceIn(0.3f, 2f))
            }
            CameraView.COCKPIT -> {
                val yaw = Math.toRadians(adj.yawDeg)
                val pitch = Math.toRadians(adj.pitchDeg - Cockpits.LOOK_DOWN_DEG)
                moveHead(t, spec, dt)
                val dir = Vec3(cos(pitch) * cos(yaw), cos(pitch) * sin(yaw), -sin(pitch))
                val up = Vec3(sin(pitch) * cos(yaw), sin(pitch) * sin(yaw), -cos(pitch))
                val fov = (Cockpits.FOV_DEG * adj.zoom.toFloat()).coerceIn(25f, 75f)
                Camera(t.position + t.attitude.rotate(spec.cockpit + head), t.attitude.rotate(dir), t.attitude.rotate(up), fov, 0.15f)
            }
            CameraView.FLYBY -> {
                val speed = t.velocity.length()
                var eye = flybyEye
                val away = eye == null || (eye - t.position).length() > 2.5 * max(speed * 4.0, 150.0) ||
                    (((eye - t.position) dot t.velocity) < 0 && (eye - t.position).length() > max(speed * 3.0, 200.0))
                if (eye == null || away) {
                    // Somewhere ahead on the flight path, off to one side and a little above.
                    val heading = if (speed > 5) t.velocity.normalized() else t.attitude.rotate(Vec3.X)
                    val side = (heading cross Vec3.Z).let { if (it.length() < 0.1) Vec3.Y else it.normalized() }
                    val ahead = max(speed * 4.0, 150.0).coerceAtMost(2500.0)
                    val size = (spec.lengthM / 19.0).coerceIn(0.8, 2.6)
                    eye = t.position + heading * ahead + side * ((25.0 * adj.zoom + 10.0) * size) + Vec3(0.0, 0.0, -8.0 * size)
                    flybyEye = eye
                }
                val toPlane = t.position - eye
                Camera(eye, if (toPlane.length() > 1) toPlane.normalized() else Vec3.X, Vec3(0.0, 0.0, -1.0), (zoomFor(toPlane.length(), 120.0) * adj.zoom.toFloat()).coerceIn(1f, 70f), nearFor(toPlane.length()))
            }
            CameraView.TOWER -> {
                val eye = Field.of(Airport.nearest(t.position)).towerEye
                val toPlane = t.position - eye
                Camera(eye, if (toPlane.length() > 1) toPlane.normalized() else Vec3.X, Vec3(0.0, 0.0, -1.0), (zoomFor(toPlane.length(), 300.0) * adj.zoom.toFloat()).coerceIn(1f, 70f), nearFor(toPlane.length()))
            }
        }
    }

    /**
     * The pilot's head sinks under g and leans out of a sideslip, on a soft neck; near the stall, on
     * the ground at speed and with the speed brake out, everything shakes. A few millimetres, so
     * the panel stays readable, but without it the cockpit looks nailed to the camera.
     */
    private fun moveHead(t: Telemetry, spec: AircraftSpec, dt: Double) {
        if (t.crashed) return
        val rest = Vec3(0.0, (t.betaDeg * 0.002).coerceIn(-0.015, 0.015), ((t.loadFactor - 1) * 0.006).coerceIn(-0.015, 0.035))
        head += (rest - head) * (1 - exp(-dt / 0.18))
        if (FlightSession.paused) return
        val rough = (if (t.stallWarning) 0.5 else 0.0) + t.stall.coerceIn(0.0, 1.0) +
            (if (t.onGround) (t.groundKt / 160).coerceIn(0.0, 0.8) else 0.0) + 0.35 * t.speedBrakePosition * (t.equivalentKt / 400).coerceIn(0.0, 1.0)
        val big = 0.0011 * rough.coerceAtMost(1.6)
        head += Vec3(0.0, sin(t.timeS * 71.0) * sin(t.timeS * 13.0) * 0.6, sin(t.timeS * 93.0) * cos(t.timeS * 17.0)) * big
    }

    /** Narrows a fixed camera's view as the aircraft gets further away, like a zoom lens. */
    private fun zoomFor(distance: Double, wideUntil: Double): Float =
        (FOV_Y_DEG * (wideUntil / max(distance, wideUntil)).pow(0.8)).toFloat().coerceIn(1.5f, FOV_Y_DEG)

    /**
     * How near a fixed camera starts to see: further out the further it is zoomed. Depth is finest
     * close to that distance, and at 1 m the paint on an aircraft 1 km away flickered through its skin.
     */
    private fun nearFor(distance: Double): Float = (0.01 * distance).toFloat().coerceIn(1f, 15f)

    private fun setAtmosphere(altitude: Double) {
        val h = altitude / 1000.0
        val t1 = (h / 15.0).coerceIn(0.0, 1.0) * (1 - sky.veiled)
        val t2 = ((h - 15.0) / 20.0).coerceIn(0.0, 1.0)
        fun mix3(out: FloatArray, a: FloatArray, b: DoubleArray, c: DoubleArray) {
            for (i in 0..2) {
                val ab = a[i] + (b[i] * light.high - a[i]) * t1
                out[i] = (ab + (c[i] * light.high - ab) * t2).toFloat()
            }
        }
        mix3(zenith, light.zenith, doubleArrayOf(0.07, 0.15, 0.42), doubleArrayOf(0.01, 0.02, 0.08))
        mix3(horizon, light.horizon, doubleArrayOf(0.58, 0.69, 0.86), doubleArrayOf(0.40, 0.54, 0.80))
        // The band towards the sun keeps its colour further up.
        for (i in 0..2) horizonSun[i] = (light.horizonSun[i] + (horizon[i] - light.horizonSun[i]) * 0.7 * t1).toFloat()
        for (i in 0..2) sunGlow[i] = (light.glow[i] * (1 - 0.5 * t1)).toFloat()
        // How far the horizon sits below level, from the Earth's curvature.
        dip = sin(sqrt(2 * max(altitude, 0.0) / EARTH_RADIUS)).toFloat()
        camY = altitude.toFloat()
    }

    private fun atmosphere(program: Int) {
        GLES30.glUniform3fv(loc(program, "uSunDir"), 1, light.sun, 0)
        GLES30.glUniform3fv(loc(program, "uHorizon"), 1, horizon, 0)
        GLES30.glUniform3fv(loc(program, "uZenith"), 1, zenith, 0)
        GLES30.glUniform3fv(loc(program, "uSunGlow"), 1, sunGlow, 0)
        GLES30.glUniform1f(loc(program, "uDip"), dip)
        GLES30.glUniform1f(loc(program, "uCamY"), camY)
        GLES30.glUniform1f(loc(program, "uFogDensity"), light.haze)
        GLES30.glUniform3fv(loc(program, "uHorizonSun"), 1, horizonSun, 0)
        GLES30.glUniform3fv(loc(program, "uSunCol"), 1, light.sunColour, 0)
        GLES30.glUniform3fv(loc(program, "uSkyLight"), 1, light.skyLight, 0)
        GLES30.glUniform1f(loc(program, "uBright"), light.bright)
    }

    /** Where the aircraft's landing lights are from the camera and the way they point, GL axes; [beam] is how strong they are. */
    private val beamAt = FloatArray(3)
    private val beamWay = FloatArray(3)
    private var beam = 0f
    /** The airport nearest the camera: the start of its runway from there, GL axes, and how strong its floodlights are. */
    private var field = Field.HOME
    private val fieldAt = FloatArray(3)
    private var flood = 0f

    /** For LAMPS_GLSL. */
    private fun lampsOn(program: Int) {
        GLES30.glUniform4f(loc(program, "uBeam"), beamAt[0], beamAt[1], beamAt[2], beam)
        GLES30.glUniform3fv(loc(program, "uBeamWay"), 1, beamWay, 0)
        GLES30.glUniform4f(loc(program, "uField"), fieldAt[0], fieldAt[1], fieldAt[2], flood)
        val way = field.airport.turned(Vec3.X)
        GLES30.glUniform2f(loc(program, "uFieldWay"), way.y.toFloat(), way.x.toFloat())
        GLES30.glUniform3f(loc(program, "uMasts"), field.masts[0].toFloat(), field.masts[1].toFloat(), field.masts[2].toFloat())
        GLES30.glUniform1f(loc(program, "uLamps"), light.lamps)
    }

    /** The light inside the cockpit, for what is drawn next; none for the world outside. */
    private fun cabin(spec: AircraftSpec?) {
        val c = if (spec == null) null else if (spec.id in OLD_COCKPITS) RED_CABIN else WHITE_CABIN
        val k = light.lamps
        // The instruments are turned down at night, or they would dazzle.
        GLES30.glUniform4f(loc(litProgram, "uCabin"), k * (c?.get(0) ?: 0f), k * (c?.get(1) ?: 0f), k * (c?.get(2) ?: 0f), if (c == null) 1f else 1f - 0.30f * k)
    }

    /** How much of the sun reaches [pos] past the clouds: the same map and sum as CLOUD_SHADE_GLSL. */
    private fun sunThroughClouds(pos: Vec3): Double {
        val height = -pos.z - (sky.weather.baseM - 2000)
        val up = max(2100.0 - height, 0.0) / max(light.sun[1].toDouble(), 0.12)
        val drift = sky.drift
        val m = Meshes.CLOUD_TILE_M / Meshes.CLOUD_MAP_N
        val n = (pos.x - drift.x - light.sun[2] * up) / m - 0.5
        val e = (pos.y - drift.y + light.sun[0] * up) / m - 0.5
        val fn = n - floor(n)
        val fe = e - floor(e)
        fun at(i: Int, j: Int) = cloudShade[Math.floorMod(floor(n).toInt() + i, Meshes.CLOUD_MAP_N) * Meshes.CLOUD_MAP_N + Math.floorMod(floor(e).toInt() + j, Meshes.CLOUD_MAP_N)].toDouble()
        val shade = (at(0, 0) * (1 - fe) + at(0, 1) * fe) * (1 - fn) + (at(1, 0) * (1 - fe) + at(1, 1) * fe) * fn
        return 1.0 - 0.8 * shade * (1.0 - smoothstep(1500.0, 2100.0, height))
    }

    private fun draw(t: Telemetry, other: Telemetry?, others: List<OtherAircraft>, challenge: ChallengeState?, foeNow: Telemetry?, dt: Double) {
        val cameraView = FlightSession.view
        val cam = camera(t, dt)
        val spec = FlightSession.sim.spec

        // Never look from underground.
        val groundUnderEye = Terrain.height(cam.eye.y, cam.eye.x)
        val eye = if (-cam.eye.z < groundUnderEye + 1.5) Vec3(cam.eye.x, cam.eye.y, -(groundUnderEye + 1.5)) else cam.eye
        val altitude = -eye.z
        val air = FlightSession.sim.air
        val weather = air.weather
        val drift = air.drift
        sky = Overhead(TimeOfDay.at(FlightSession.settings.hour), weather, drift, eye, t.timeS, layer)
        setAtmosphere(altitude)
        FlightSession.airport = if (!FlightSession.settings.showAirport) null
        else AirportSight.from(t.airport, t.position, eye, cam.forward, cam.up, cam.fovDeg.toDouble(), width.toDouble() / height)

        val picture = Picture(eye, cam.forward, cam.up, cam.fovDeg.toDouble(), width.toDouble() / height)
        FlightSession.sky = SkySight.from(t.position, t.attitude.rotate(Vec3.X), others, challenge, picture)
        FlightSession.glass = GlassSight.from(picture, t, spec, cam.fovDeg.toDouble(), cameraView == CameraView.COCKPIT, head)

        // Out to the horizon, which is over 1,000 km away from a rocket plane's peak.
        val reach = max(MIN_REACH, 1.15 * sqrt(2 * EARTH_RADIUS * max(altitude, 0.0)))
        Matrix.perspectiveM(proj, 0, cam.fovDeg, width.toFloat() / height, cam.near, (reach * 1.2).toFloat())
        val f = toGl(cam.forward)
        val u = toGl(cam.up)
        Matrix.setLookAtM(view, 0, 0f, 0f, 0f, f[0], f[1], f[2], u[0], u[1], u[2])
        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)
        Matrix.invertM(invViewProj, 0, viewProj, 0)

        // Lights: the pilot's come on with the wheels.
        val nose = spec.gear.maxBy { it.position.x }.position
        val lampAt = nose + Vec3(0.3, 0.0, -0.6)
        val beamDown = Math.toRadians(6.0)
        beam = if (t.crashed) 0f else BEAM * light.lamps * smoothstep(0.8, 1.0, t.gearPosition).toFloat()
        toGl(t.position + t.attitude.rotate(lampAt) - eye).copyInto(beamAt)
        toGl(t.attitude.rotate(Vec3(cos(beamDown), 0.0, sin(beamDown)))).copyInto(beamWay)
        for (p in places) {
            val a = p.field.airport
            p.sunk = a.distance(eye.y, eye.x).let { it * it } / (2 * EARTH_RADIUS)
            p.at = a.place(Vec3(0.0, 0.0, p.sunk)) - eye
            p.near = (p.field.middle - eye).length() < NEAR_FIELD
        }
        val nearest = places.minBy { (it.field.middle - eye).length() }
        field = nearest.field
        toGl(nearest.at).copyInto(fieldAt)
        flood = if ((field.middle - eye).length() < 25000.0) FLOOD * light.lamps else 0f

        // The aircraft, and the shadows it throws on itself, before the picture is begun:
        // phones draw in tiles, and going back to one already begun is slow.
        val rel = t.position - eye
        fun craft(s: AircraftSpec, at: Telemetry) = modelOf(s).let { (m, p) -> Craft(s, m, p, at, at.position - eye) }
        val own = craft(spec, t)
        val companion = t.companion
        val mate = if (other == null || companion == null || (other.position - eye).length() > COMPANION_REACH) null else craft(companion.spec, other)
        val airLaunch = companion != null
        val opponent = others.firstOrNull { !it.traffic }
        val foe = if (opponent == null || foeNow == null || (foeNow.position - eye).length() > PASSING_REACH) null else craft(opponent.spec, foeNow)
        val inCockpit = cameraView == CameraView.COCKPIT
        val shadowTexel = drawShadowMap(own, mate?.takeIf { companion?.attached == true }, inCockpit)

        GLES30.glClearColor(horizon[0], horizon[1], horizon[2], 1f)
        GLES30.glClearStencil(0)
        GLES30.glStencilMask(0xff)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)

        // 1. Terrain. In the cockpit, first the cockpit's depth alone, a hair further off than it is
        // drawn later: it hides nearly half the ground, which then costs nothing.
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        if (inCockpit) {
            GLES30.glColorMask(false, false, false, false)
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(2f, 4f)
            GLES30.glUseProgram(depthProgram)
            GLES30.glUniformMatrix4fv(loc(depthProgram, "uLight"), 1, false, viewProj, 0)
            drawParts(depthProgram, own) { it == PartKind.COCKPIT || it == PartKind.PROW }
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glColorMask(true, true, true, true)
        }
        drawTerrain(eye, altitude - groundUnderEye, reach)

        // 2. Airfields, pulled just in front of the level ground they lie on.
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(-2f, -8f)
        GLES30.glUseProgram(flatProgram)
        atmosphere(flatProgram)
        GLES30.glUniform1i(loc(flatProgram, "uClouds"), 0)
        cloudsAt(flatProgram)
        lampsOn(flatProgram)
        for (p in places) {
            val f = p.field
            val (first, last) = f.airport.numbers
            fun stand(k: Int) = f.parked[min(k, f.parked.size - 1)].x.toFloat()
            GLES30.glUniform3f(loc(flatProgram, "uEye"), eye.y.toFloat(), eye.x.toFloat(), f.airport.elevationM.toFloat())
            GLES30.glUniform2f(loc(flatProgram, "uRunway"), f.airport.lengthM.toFloat(), f.aim.toFloat())
            GLES30.glUniform2i(loc(flatProgram, "uNumbers"), first, last)
            GLES30.glUniform4f(loc(flatProgram, "uStands"), stand(0), stand(1), stand(2), stand(3))
            fieldModel(p)
            setMatrices(flatProgram)
            p.surface.draw()
        }

        // 3. The aircraft's shadow on the ground below it.
        val agl = t.heightAboveGroundM
        val sunOnJet = sunThroughClouds(t.position)
        val sunny = sky.sunny
        // With the sun on the horizon there is no shadow worth drawing: it would reach for miles.
        if (((agl < 300 && !t.crashed) || nearest.near) && light.sun[1] > 0.08 && sunny > 0.1) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            if (stencil) {
                GLES30.glEnable(GLES30.GL_STENCIL_TEST)
                GLES30.glStencilMask(0x80)
                GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 0x80, 0x80)
                GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_REPLACE)
            }
            GLES30.glUseProgram(shadowProgram)
            GLES30.glUniformMatrix4fv(loc(shadowProgram, "uViewProj"), 1, false, viewProj, 0)
            GLES30.glUniform3fv(loc(shadowProgram, "uSunDir"), 1, light.sun, 0)
            if (nearest.near) {
                // The buildings' and parked aircraft's, on the airfield, which is level.
                GLES30.glUniform1f(loc(shadowProgram, "uPlaneY"), (-nearest.at.z).toFloat())
                GLES30.glUniform1f(loc(shadowProgram, "uAlpha"), (0.5 * sunny * (sunThroughClouds(field.middle) * 1.25 - 0.25).coerceIn(0.0, 1.0)).toFloat())
                fieldModel(nearest)
                setMatrices(shadowProgram)
                nearest.buildings.draw()
                forParked(nearest, eye, cam) { setMatrices(shadowProgram); it.mesh.draw() }
            }
            if (nearest.near && field === Field.HOME) {
                // Low traffic goes past beside the home field's runway, over the same flat ground.
                val low = others.filter { it.traffic && -it.position.z < 300 && Terrain.height(it.position.y, it.position.x) == 0.0 }
                forPassing(low, eye, cam) { o, p ->
                    GLES30.glUniform1f(loc(shadowProgram, "uAlpha"), (0.5 * sunny * (1 + o.position.z / 300) * (sunThroughClouds(o.position) * 1.25 - 0.25).coerceIn(0.0, 1.0)).toFloat())
                    setMatrices(shadowProgram)
                    p.mesh.draw()
                }
            }
            GLES30.glUniform1f(loc(shadowProgram, "uPlaneY"), (t.groundHeightM - altitude).toFloat())
            GLES30.glUniform1f(loc(shadowProgram, "uAlpha"), (0.5 * sunny * (1 - agl / 300) * (sunOnJet * 1.25 - 0.25).coerceIn(0.0, 1.0)).toFloat())
            // Once dropped, the bomber is miles up while the rocket plane lands: no shadow of it.
            if (agl < 300 && !t.crashed) for (c in listOfNotNull(own, mate?.takeIf { companion?.attached == true })) drawParts(shadowProgram, c) { it != PartKind.STROBES && it != PartKind.NOZZLE_GLOW && it != PartKind.COCKPIT && (it != PartKind.PYLON || airLaunch) && (it != PartKind.FLAP_PLUG || !airLaunch) }
            GLES30.glDisable(GLES30.GL_STENCIL_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)

        // 4. Solid objects.
        GLES30.glDepthMask(true)
        GLES30.glUseProgram(litProgram)
        atmosphere(litProgram)
        lampsOn(litProgram)
        cabin(null)
        // Light coming back up off sunlit fields.
        val g = light.onLevelGround()
        GLES30.glUniform3f(loc(litProgram, "uGround"), 0.20f * g[0], 0.23f * g[1], 0.14f * g[2])
        GLES30.glUniform1i(loc(litProgram, "uUnlit"), 0)
        GLES30.glUniform1i(loc(litProgram, "uDetail"), 0)
        GLES30.glUniform1f(loc(litProgram, "uAlpha"), 1f)
        GLES30.glUniform1i(loc(litProgram, "uShadow"), 2)
        GLES30.glUniformMatrix4fv(loc(litProgram, "uLight"), 1, false, toLight, 0)
        GLES30.glUniform1f(loc(litProgram, "uShadowTexel"), 0f)
        // Buildings and trees round each airport; from 90 km off they are under a pixel.
        for (p in places) {
            val a = p.field.airport
            if ((p.middle - eye).length() > 90000.0 || !visible(p.middle - eye, p.radius, cam)) continue
            worldModel(Vec3(a.north, a.east, 0.0) - eye, Quat.IDENTITY)
            setMatrices(litProgram)
            p.country.draw()
            fieldModel(p)
            setMatrices(litProgram)
            p.runwayside.draw()
            if (p.near) p.buildings.draw()
        }
        val sock = nearest.at + field.airport.turned(Field.SOCK_AT)
        if (sock.length() < 5000.0) {
            // It streams out level in 15 knots, and hangs down in none.
            val kt = weather.windKt * (1 + 0.6 * weather.turbulence * sin(t.timeS * 1.7) * sin(t.timeS * 0.61))
            val droop = Math.toRadians(80 * (1 - kt / 15).coerceIn(0.03, 1.0))
            worldModel(sock, Quat.fromEuler(0.0, -droop, Math.toRadians(weather.windFromDeg + 180 + 4 * weather.turbulence * sin(t.timeS * 2.3))))
            setMatrices(litProgram)
            sockMesh.draw()
        }

        challenge?.gates?.let { gates ->
            // The next, and two more to see where it goes from there; far to near makes no difference to solid things.
            for ((i, g) in gates.take(3).withIndex()) {
                val at = g.position - eye
                if (!visible(at, MountainRun.RADIUS_M + 10.0, cam)) continue
                val down = -Flyer.level(g.way)
                worldModel(at, Quat.fromAxes(g.way, down cross g.way, down))
                setMatrices(litProgram)
                (if (i == 0) nextRingMesh else ringMesh).draw()
            }
        }

        val strobeOn = (t.timeS % 1.3).let { it < 0.06 || (it > 0.16 && it < 0.22) } && !t.crashed
        GLES30.glUniform1i(loc(litProgram, "uDetail"), 1)
        fun paint(skin: SkinStyle) {
            GLES30.glUniform4f(loc(litProgram, "uSkin"), skin.panelM, skin.sweep, skin.gloss, skin.wear)
            GLES30.glUniform1f(loc(litProgram, "uTwoGreys"), if (skin.twoGreys) 1f else 0f)
        }
        forParked(nearest, eye, cam) { paint(it.skin); setMatrices(litProgram); it.mesh.draw() }
        forPassing(others, eye, cam) { _, p ->
            paint(p.skin)
            setMatrices(litProgram)
            p.mesh.draw()
            if (strobeOn) p.lights?.draw()
        }
        // The aircraft dims as it flies under a cloud.
        val s = sunOnJet.toFloat()
        GLES30.glUniform3f(loc(litProgram, "uSunCol"), light.sunColour[0] * s, light.sunColour[1] * s, light.sunColour[2] * s)
        for (c in listOfNotNull(own, mate, foe)) {
            val inside = inCockpit && c === own
            GLES30.glUniform1f(loc(litProgram, "uShadowTexel"), if (c === own || companion?.attached == true) shadowTexel else 0f)
            paint(c.shape.skin)
            drawParts(litProgram, c) { k ->
                when (k) {
                    PartKind.CANOPY, PartKind.NOZZLE_GLOW -> false
                    PartKind.PILOT, PartKind.NOSE -> !inside
                    PartKind.PROW -> inside
                    PartKind.COCKPIT -> false   // below, in its own light
                    PartKind.STROBES -> strobeOn
                    PartKind.PYLON -> airLaunch
                    PartKind.FLAP_PLUG -> !airLaunch
                    else -> true
                }
            }
        }
        GLES30.glUniform1i(loc(litProgram, "uDetail"), 0)
        if (inCockpit) {
            GLES30.glUniform1f(loc(litProgram, "uShadowTexel"), shadowTexel)
            cabin(spec)
            drawParts(litProgram, own) { it == PartKind.COCKPIT }
            val now = System.nanoTime()
            if (now - panelAt > 1_000_000_000L / PANEL_HZ || panelFor != spec.id) {
                panelAt = now
                panelFor = spec.id
                Cockpits.live(spec, t, spec.cockpit, pen) { visible(t.attitude.rotate(it), 0.14, cam) }
                panelMesh.update(pen.floats, pen.size)
            }
            worldModel(rel, t.attitude)
            setMatrices(litProgram)
            panelMesh.draw()
            cabin(null)
        }
        GLES30.glUniform1f(loc(litProgram, "uShadowTexel"), 0f)

        // 5. Sky, at infinity, behind all of that: no time spent on sky that would be drawn over.
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(skyProgram)
        GLES30.glUniformMatrix4fv(loc(skyProgram, "uInvViewProj"), 1, false, invViewProj, 0)
        GLES30.glUniform1i(loc(skyProgram, "uNoise"), 1)
        GLES30.glUniform2f(loc(skyProgram, "uCamEn"), eye.y.toFloat(), eye.x.toFloat())
        GLES30.glUniform2f(loc(skyProgram, "uHigh"), sky.cirrus.toFloat(), ((1 - sky.veiled).coerceAtLeast(0.0)).toFloat())
        atmosphere(skyProgram)
        GLES30.glUniform1f(loc(skyProgram, "uMoon"), smoothstep(0.85, 1.0, light.lamps.toDouble()).toFloat())
        skyMesh.draw()

        // 6. See-through things: no depth writes, so they don't hide each other.
        GLES30.glEnable(GLES30.GL_BLEND)
        val dotPx = height / 1080f
        val dark = smoothstep(0.75, 1.0, light.lamps.toDouble()) * (1 - sky.veiled)
        if (dark > 0.01) {
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            GLES30.glUseProgram(starProgram)
            GLES30.glUniformMatrix4fv(loc(starProgram, "uViewProj"), 1, false, viewProj, 0)
            GLES30.glUniform4f(loc(starProgram, "uShow"), dark.toFloat(), dotPx, dip, 0f)
            starMesh.draw()
        }
        // Lamps on the ground, before the clouds, which hide them.
        val magnified = (tan(Math.toRadians(FOV_Y_DEG / 2.0)) / tan(Math.toRadians(cam.fovDeg / 2.0))).toFloat()
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glUseProgram(lampProgram)
        atmosphere(lampProgram)
        GLES30.glUniformMatrix4fv(loc(lampProgram, "uViewProj"), 1, false, viewProj, 0)
        fun show(how: Double, reach: Double) = GLES30.glUniform4f(loc(lampProgram, "uShow"), how.toFloat(), dotPx, reach.toFloat(), magnified)
        val lit = light.lamps.toDouble()
        if (lit > 0) {
            if (towns.update(eye)) townMesh.update(towns.data, towns.floats)
            show(lit, Towns.REACH_M)
            worldModel(towns.origin - eye, Quat.IDENTITY)
            setModel(lampProgram)
            townMesh.draw()
        }
        for (p in places) if ((p.field.middle - eye).length() < 60000.0) {
            fieldModel(p)
            setModel(lampProgram)
            show(0.6 + 0.4 * lit, 30000.0)
            p.glideSlope.draw()
            if (lit > 0) {
                show(lit, 45000.0)
                p.lamps.draw()
                val (flash, green) = NightLights.beaconAt(t.timeS)
                if (flash > 0) { show(lit * flash, 60000.0); p.beacon[if (green) 1 else 0].draw() }
            }
        }
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        if (weather.layer > 0) {
            GLES30.glUseProgram(deckProgram)
            atmosphere(deckProgram)
            GLES30.glUniform1i(loc(deckProgram, "uNoise"), 1)
            GLES30.glUniformMatrix4fv(loc(deckProgram, "uViewProj"), 1, false, viewProj, 0)
            GLES30.glUniform1f(loc(deckProgram, "uReach"), reach.toFloat())
            GLES30.glUniform1f(loc(deckProgram, "uHeight"), sky.deckHeight.toFloat())
            GLES30.glUniform4f(loc(deckProgram, "uDeck"), floorMod(eye.y - drift.y, Overcast.PERIOD).toFloat(), floorMod(eye.x - drift.x, Overcast.PERIOD).toFloat(), weather.layer.toFloat(), if (sky.above) 1f else 0f)
            deckMesh.draw()
        }

        val lift = weather.baseM - 2000
        GLES30.glUseProgram(cloudProgram)
        atmosphere(cloudProgram)
        GLES30.glUniform3f(loc(cloudProgram, "uDeckAt"), sky.deckHeight.toFloat(), smoothstep(0.1, 0.6, weather.layer).toFloat(), if (sky.above) 1f else -1f)
        GLES30.glUniform1f(loc(cloudProgram, "uDark"), (if (sky.above) (if (weather.thunder) 0.14 else 0.0) else 0.5 * sky.dark).toFloat())
        GLES30.glUniformMatrix4fv(loc(cloudProgram, "uView"), 1, false, view, 0)
        GLES30.glUniformMatrix4fv(loc(cloudProgram, "uProj"), 1, false, proj, 0)
        GLES30.glUniform1i(loc(cloudProgram, "uNoise"), 1)
        val sunView = FloatArray(4)
        Matrix.multiplyMV(sunView, 0, view, 0, floatArrayOf(light.sun[0], light.sun[1], light.sun[2], 0f), 0)
        GLES30.glUniform3f(loc(cloudProgram, "uSunView"), sunView[0], sunView[1], sunView[2])
        val tile = Meshes.CLOUD_TILE_M
        val tx = floor((eye.x - drift.x) / tile)
        val ty = floor((eye.y - drift.y) / tile)
        // Fair-weather clouds are 2 km deep at most; storms reach far above them.
        val middle = lift + if (weather.thunder) 2000 + Storms.HEIGHT_M / 2 else 2800.0
        val beyond = if (weather.thunder) Storms.HEIGHT_M else 1500.0
        val tiles = if (altitude > 5000 && FlightSession.settings.graphics != Graphics.LOW) 2 else 1
        // Far to near, tiles and the puffs in them, by the way the camera faces.
        val facing = Math.floorMod(round(atan2(cam.forward.y, cam.forward.x) / (2 * PI) * Meshes.CLOUD_VIEWS).toInt(), Meshes.CLOUD_VIEWS)
        val corners = (-tiles..tiles).flatMap { i -> (-tiles..tiles).map { j -> Vec3((tx + i) * tile + drift.x, (ty + j) * tile + drift.y, -lift) - eye } }
        for (corner in corners.sortedByDescending { it.x * cam.forward.x + it.y * cam.forward.y }) {
            // Most tiles are behind the camera or off to the side.
            if (!visible(corner + Vec3(tile / 2, tile / 2, lift - middle), 0.75 * tile + beyond, cam)) continue
            worldModel(corner, Quat.IDENTITY)
            GLES30.glUniformMatrix4fv(loc(cloudProgram, "uModel"), 1, false, model, 0)
            cloudMesh?.draw(facing, Meshes.CLOUD_VIEWS)
        }

        fun ribbons(floats: Int, colour: FloatArray, haze: Float = 1f) {
            if (floats == 0) return
            trailMesh.update(trailData, floats)
            GLES30.glUseProgram(trailProgram)
            atmosphere(trailProgram)
            if (haze != 1f) GLES30.glUniform1f(loc(trailProgram, "uFogDensity"), light.haze * haze)
            // What doesn't glow is only as bright as the light on it.
            val b = if (colour === VAPOUR || colour === SMOKE) light.bright else 1f
            GLES30.glUniform3f(loc(trailProgram, "uColour"), colour[0] * b, colour[1] * b, colour[2] * b)
            GLES30.glUniformMatrix4fv(loc(trailProgram, "uViewProj"), 1, false, viewProj, 0)
            trailMesh.draw()
        }
        sky.strike?.takeIf { it.bolt.isNotEmpty() }?.let {
            ribbons(Lightning.build(it, eye, trailData), BOLT, haze = 0.2f)
        }
        ribbons(trails.build(eye, t.timeS, trailData), VAPOUR)
        if (mate != null) ribbons(companionTrails.build(eye, t.timeS, trailData), VAPOUR)
        ribbons(trails.buildSmoke(eye, t.timeS, trailData), SMOKE)
        if (challenge != null) {
            ribbons(foeTrails.build(eye, t.timeS, trailData), VAPOUR)
            ribbons(foeTrails.buildSmoke(eye, t.timeS, trailData), SMOKE)
            ribbons(Trails.tracers(challenge.tracers.filter { it.yours }, eye, trailData), YOUR_TRACER)
            ribbons(Trails.tracers(challenge.tracers.filter { !it.yours }, eye, trailData), THEIR_TRACER)
        }

        GLES30.glUseProgram(litProgram)
        GLES30.glUniform1f(loc(litProgram, "uAlpha"), 1f)
        for (c in listOfNotNull(own, mate, foe)) if (!inCockpit || c !== own) drawParts(litProgram, c) { it == PartKind.CANOPY }

        for (c in listOfNotNull(own, foe)) if (c.t.afterburner > 0.05 && !c.t.crashed) {
            val burning = if (c === foe && opponent?.falling == true) 2.5 else 1.0
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
            GLES30.glUseProgram(litProgram)
            GLES30.glUniform1i(loc(litProgram, "uUnlit"), 1)
            GLES30.glUniform1f(loc(litProgram, "uAlpha"), c.t.afterburner.toFloat())
            // One part for all the nozzles, so it is left out with an engine out: the flames cover it anyway.
            if (c.t.engines.isEmpty()) drawParts(litProgram, c) { it == PartKind.NOZZLE_GLOW }
            GLES30.glUniform1f(loc(litProgram, "uAlpha"), (0.35 + 0.65 * c.t.afterburner).toFloat())
            val flicker = 1.0 + 0.06 * sin(t.timeS * 47.0)
            // A rocket's plume balloons out as the air thins.
            val spread = if (c.spec.engineKind == EngineKind.ROCKET) 1.0 + 3.0 * smoothstep(15000.0, 60000.0, altitude) else 1.0
            val length = ((2.0 + 5.0 * c.t.afterburner) * flicker * burning * c.shape.flameLength * (0.6 + 0.4 * spread)).toFloat()
            val width = (c.shape.flameWidth * spread * burning).toFloat()
            if (!inCockpit || c !== own) for (n in c.spec.nozzles) if (c.spec.running(n, c.t.engines) > 0.5) {
                worldModel(c.rel + c.t.attitude.rotate(n), c.t.attitude, length, width)
                setMatrices(litProgram)
                flameMesh.draw()
            }
            GLES30.glUniform1i(loc(litProgram, "uUnlit"), 0)
        }

        // The aircraft's own lights, after the clouds, which are nearly always beyond them.
        if (lit > 0) {
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            GLES30.glUseProgram(lampProgram)
            atmosphere(lampProgram)
            show(lit, PASSING_REACH)
            forPassing(others, eye, cam) { _, p ->
                setModel(lampProgram)
                p.lamps.draw()
                if (strobeOn) p.strobes.draw()
            }
            for (c in listOfNotNull(own, mate, foe)) {
                if (c.t.crashed || (inCockpit && c === own)) continue
                drawParts(lampProgram, c, lamps = true) { if (it == PartKind.STROBES) strobeOn else it !in UNLIT }
            }
            if (beam > 0 && !inCockpit) {
                worldModel(rel + t.attitude.rotate(lampAt), t.attitude)
                setModel(lampProgram)
                landingLamp.draw()
            }
        }

        if (sky.rain > 0.02) {
            // The fly-by and tower cameras stand still; the others go with the aircraft.
            val moving = if (cameraView == CameraView.FLYBY || cameraView == CameraView.TOWER) Vec3.ZERO else t.velocity
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            val g2 = 1.25f * (light.horizon[0] + light.horizon[1] + light.horizon[2]) / 3
            ribbons(Rain.build(sky.rain, eye, eye + cam.forward * 15.0, moving, t.wind, t.timeS, trailData), floatArrayOf(g2, g2 * 1.01f, g2 * 1.03f))
        }

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
    }

    /** Where the wind and the weather have put the clouds, for CLOUD_SHADE_GLSL. */
    private fun cloudsAt(program: Int) {
        val m = Meshes.CLOUD_TILE_M
        GLES30.glUniform3f(loc(program, "uCloudsAt"), floorMod(sky.drift.y, m).toFloat(), floorMod(sky.drift.x, m).toFloat(), (sky.weather.baseM - 2000).toFloat())
    }

    /**
     * Draws [own], and the aircraft joined to it, as the sun sees them into the shadow map, and
     * sets [toLight]. Returns how much one dot of the map covers (metres), or 0 without a map.
     */
    private fun drawShadowMap(own: Craft, joined: Craft?, inCockpit: Boolean): Float {
        val (map, frame) = shadowMap ?: return 0f
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, map)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        if (FlightSession.settings.graphics == Graphics.LOW) return 0f
        // A square round the bigger of them, seen along the sunlight, its side lined up with
        // the aircraft so that the shadows' edges keep still on it.
        val big = if (joined != null && joined.shape.radius > own.shape.radius) joined else own
        val small = if (big === own) joined else own
        val r = max(big.shape.radius, small?.let { (it.rel - big.rel).length() + it.shape.radius } ?: 0.0) * 1.02
        val sun = Vec3(-light.sun[2].toDouble(), light.sun[0].toDouble(), -light.sun[1].toDouble())
        val nose = big.t.attitude.rotate(if (abs(big.t.attitude.rotate(Vec3.X) dot sun) < 0.95) Vec3.X else Vec3.Y)
        val u = (nose - sun * (nose dot sun)).normalized()
        val v = sun cross u
        for ((row, axis) in listOf(u, v, -sun).withIndex()) {
            val a = toGl(axis)
            for (i in 0..2) toLight[i * 4 + row] = (a[i] / r).toFloat()
            toLight[12 + row] = (-(axis dot big.rel) / r).toFloat()
        }
        toLight[3] = 0f; toLight[7] = 0f; toLight[11] = 0f; toLight[15] = 1f

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame)
        GLES30.glViewport(0, 0, SHADOW_N, SHADOW_N)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(1.5f, 2f)
        GLES30.glUseProgram(depthProgram)
        GLES30.glUniformMatrix4fv(loc(depthProgram, "uLight"), 1, false, toLight, 0)
        for (c in listOfNotNull(own, joined)) drawParts(depthProgram, c) { k ->
            when (k) {
                PartKind.CANOPY, PartKind.STROBES, PartKind.NOZZLE_GLOW -> false
                PartKind.PILOT, PartKind.NOSE -> !(inCockpit && c === own)
                PartKind.COCKPIT, PartKind.PROW -> inCockpit && c === own
                PartKind.PYLON -> joined != null
                PartKind.FLAP_PLUG -> joined == null
                else -> true
            }
        }
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        return (2 * r / SHADOW_N).toFloat()
    }

    /**
     * The ground: [GRID_LEVELS] square grids centred on the camera, each snapped to its own
     * spacing (so heights don't swim as the camera moves) and twice as coarse as the last.
     * High up, the finest grids would be wasted, so they are skipped. With a stencil
     * buffer, each grid draws only where no finer grid already has.
     */
    private fun drawTerrain(eye: Vec3, heightAboveGround: Double, reach: Double) {
        val east = eye.y
        val south = -eye.x
        val first = if (heightAboveGround < GRID_N * GRID_S0) 0
        else ceil(ln(heightAboveGround * 0.5 / (GRID_N * GRID_S0)) / ln(2.0)).toInt().coerceIn(0, GRID_LEVELS - 1)

        GLES30.glUseProgram(terrainProgram)
        atmosphere(terrainProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, noiseMap)
        GLES30.glUniform1i(loc(terrainProgram, "uNoise"), 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, treeMap)
        GLES30.glUniform1i(loc(terrainProgram, "uTrees"), 3)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, cloudMap)
        GLES30.glUniform1i(loc(terrainProgram, "uClouds"), 0)
        cloudsAt(terrainProgram)
        lampsOn(terrainProgram)
        GLES30.glUniformMatrix4fv(loc(terrainProgram, "uViewProj"), 1, false, viewProj, 0)
        if (stencil) {
            GLES30.glEnable(GLES30.GL_STENCIL_TEST)
            GLES30.glStencilMask(0x7f)
            GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_REPLACE)
        }
        // Coarse grids are needed only as far as the horizon.
        var last = first
        while (last < GRID_LEVELS - 1 && GRID_N * GRID_S0 * (1 shl last) < reach) last++
        for (k in first..last) {
            val s = GRID_S0 * (1 shl k)
            val cx = round(east / (2 * s)) * 2 * s
            val cz = round(south / (2 * s)) * 2 * s
            GLES30.glUniform2f(loc(terrainProgram, "uCenterRel"), (cx - east).toFloat(), (cz - south).toFloat())
            GLES30.glUniform2f(loc(terrainProgram, "uCenterWorld"), cx.toFloat(), (-cz).toFloat())
            GLES30.glUniform2f(loc(terrainProgram, "uCenterWrap"), floorMod(cx, PATTERN_PERIOD).toFloat(), floorMod(cz, PATTERN_PERIOD).toFloat())
            GLES30.glUniform1f(loc(terrainProgram, "uSpacing"), s.toFloat())
            // Finer grids get higher stencil values; a grid draws where the value is not above its own.
            if (stencil) GLES30.glStencilFunc(GLES30.GL_GEQUAL, 127 - k, 0x7f)
            if (k == first) terrainFull.draw() else terrainRing.draw()
            if (k == last) break
        }
        GLES30.glDisable(GLES30.GL_STENCIL_TEST)
    }

    /** Draws the aircraft's parts for which [include] is true, each moved to where it is now; or, with [lamps], the lights on them. */
    private fun drawParts(program: Int, craft: Craft, lamps: Boolean = false, include: (PartKind) -> Boolean) {
        val t = craft.t
        val sweepRad = craft.sweepRad
        for ((part, mesh, lights) in craft.parts) {
            if (!include(part.kind)) continue
            val shown = (if (lamps) lights else mesh) ?: continue
            val angle = partAngle(part, craft) ?: continue
            worldModel(craft.rel, t.attitude)
            val sp = part.swingPivot
            if (sp != null && sweepRad != 0.0) {
                // A swing wing turns back about its pivot, the tip moving aft on each side.
                Matrix.setIdentityM(local, 0)
                Matrix.translateM(local, 0, sp.x.toFloat(), sp.y.toFloat(), sp.z.toFloat())
                Matrix.rotateM(local, 0, Math.toDegrees(part.side * sweepRad).toFloat(), 0f, 0f, 1f)
                Matrix.translateM(local, 0, -sp.x.toFloat(), -sp.y.toFloat(), -sp.z.toFloat())
                Matrix.multiplyMM(scratch, 0, model, 0, local, 0)
                System.arraycopy(scratch, 0, model, 0, 16)
            }
            val p = part.pivot
            val compression = if (part.leg >= 0) t.strutCompressionM.getOrElse(part.leg) { 0.0 } else 0.0
            if (angle != 0.0 || compression != 0.0) {
                Matrix.setIdentityM(local, 0)
                Matrix.translateM(local, 0, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                Matrix.rotateM(local, 0, Math.toDegrees(angle).toFloat(), part.axis.x.toFloat(), part.axis.y.toFloat(), part.axis.z.toFloat())
                Matrix.translateM(local, 0, -p.x.toFloat(), -p.y.toFloat(), (-p.z - compression).toFloat())
                Matrix.multiplyMM(scratch, 0, model, 0, local, 0)
                System.arraycopy(scratch, 0, model, 0, 16)
            }
            if (lamps) setModel(program) else setMatrices(program)
            shown.draw()
        }
    }

    /**
     * How far a part is turned about its hinge, in radians, or null to leave it out.
     * Signs: a positive turn about a +y hinge moves a trailing edge down; see Meshes.
     */
    private fun partAngle(part: Part, craft: Craft): Double? {
        val side = part.side
        val spec = craft.spec
        val t = craft.t
        val gearRetract = 1 - smoothstep(0.2, 1.0, t.gearPosition)
        val doors = (t.gearPosition * 5).coerceIn(0.0, 1.0)
        // How far each wing's spoilers or split rudders open for roll and yaw.
        val rollShare = (side * t.aileronRad / spec.aileronMax).coerceIn(0.0, 1.0)
        val yawShare = (side * t.rudderRad / spec.rudderMax).coerceIn(0.0, 1.0)
        val beak = Math.toRadians(35.0) * max(t.speedBrakePosition, yawShare)
        return when (part.kind) {
            PartKind.STAB -> t.elevatorRad - side * 0.5 * t.aileronRad
            PartKind.FLAPERON -> Math.toRadians(30.0) * t.flapPosition - side * 0.6 * t.aileronRad
            PartKind.AILERON -> -side * t.aileronRad
            PartKind.LEADING_EDGE_FLAP -> -Math.toRadians((t.alphaDeg - 3.0).coerceIn(0.0, 20.0) + 12.0 * t.flapPosition)
            PartKind.FLAP, PartKind.FLAP_PLUG -> Math.toRadians(30.0) * t.flapPosition
            PartKind.ELEVON -> t.elevatorRad - side * t.aileronRad
            PartKind.ELEVATOR -> t.elevatorRad
            PartKind.WINGTIP -> side * craft.sweepRad
            PartKind.SPOILER -> -Math.toRadians(45.0 * rollShare + 40.0 * t.speedBrakePosition).coerceAtMost(Math.toRadians(60.0))
            PartKind.DRAG_RUDDER_UPPER -> -beak
            PartKind.DRAG_RUDDER_LOWER -> beak
            PartKind.RUDDER -> -t.rudderRad
            PartKind.SPEED_BRAKE -> -Math.toRadians(55.0) * t.speedBrakePosition
            PartKind.NOSE_GEAR, PartKind.MAIN_GEAR -> if (t.gearPosition < 0.01) null else part.travel * gearRetract
            PartKind.NOSE_DOOR, PartKind.MAIN_DOOR -> part.travel * doors
            else -> 0.0
        }
    }

    private fun floorMod(v: Double, m: Double) = v - floor(v / m) * m

    /**
     * Where a uniform is. Asked of the driver once: there are 120 to 200 uniforms to set
     * every frame, and looking each one up by name every time is work for nothing.
     */
    private fun loc(program: Int, name: String): Int =
        locations.getOrPut(program) { HashMap() }.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }

    private val locations = HashMap<Int, HashMap<String, Int>>()

    /**
     * Whether a sphere (NED, [centre] from the camera) can be on screen: outside the cone
     * through the picture's corners, nothing of it is.
     */
    private fun visible(centre: Vec3, radius: Double, cam: Camera): Boolean {
        val along = centre dot cam.forward
        val across = sqrt(max((centre dot centre) - along * along, 0.0))
        val aspect = width.toDouble() / height
        val slope = tan(Math.toRadians(cam.fovDeg / 2.0)) * sqrt(1 + aspect * aspect)
        return (across - along * slope) / sqrt(1 + slope * slope) <= radius
    }

    private fun setModel(program: Int) = GLES30.glUniformMatrix4fv(loc(program, "uModel"), 1, false, model, 0)

    private fun setMatrices(program: Int) {
        Matrix.multiplyMM(mvp, 0, viewProj, 0, model, 0)
        GLES30.glUniformMatrix4fv(loc(program, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(loc(program, "uModel"), 1, false, model, 0)
    }

    /**
     * Model matrix: an NED-frame object at [relNed] from the camera, oriented by [q].
     * [lengthScale] stretches only along the object's own x axis (the flame's length),
     * [widthScale] across it.
     */
    private fun worldModel(relNed: Vec3, q: Quat, lengthScale: Float = 1f, widthScale: Float = 1f) {
        val cx = toGl(q.rotate(Vec3.X))
        val cy = toGl(q.rotate(Vec3.Y))
        val cz = toGl(q.rotate(Vec3.Z))
        val p = toGl(relNed)
        model[0] = cx[0] * lengthScale; model[1] = cx[1] * lengthScale; model[2] = cx[2] * lengthScale; model[3] = 0f
        model[4] = cy[0] * widthScale; model[5] = cy[1] * widthScale; model[6] = cy[2] * widthScale; model[7] = 0f
        model[8] = cz[0] * widthScale; model[9] = cz[1] * widthScale; model[10] = cz[2] * widthScale; model[11] = 0f
        model[12] = p[0]; model[13] = p[1]; model[14] = p[2]; model[15] = 1f
    }

    private fun toGl(v: Vec3) = floatArrayOf(v.y.toFloat(), (-v.z).toFloat(), (-v.x).toFloat())
}
