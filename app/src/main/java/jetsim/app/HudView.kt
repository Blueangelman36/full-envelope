package jetsim.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import jetsim.physics.AirLaunch
import jetsim.physics.Aircraft
import jetsim.physics.AircraftSpec
import jetsim.physics.Challenge
import jetsim.physics.ChallengeKind
import jetsim.physics.ChallengeState
import jetsim.physics.Dogfight
import jetsim.physics.EngineKind
import jetsim.physics.FlightSim
import jetsim.physics.MountainRun
import jetsim.physics.PilotInput
import jetsim.physics.StartPoint
import jetsim.physics.Telemetry
import jetsim.render.AirportSight
import jetsim.render.Mark
import jetsim.render.SceneRenderer
import jetsim.render.SkySight
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What the HUD's menu needs from the activity. */
interface HudHost {
    fun exit()
    fun openLink(url: String)
    /** A setting changed; the activity applies what the HUD can't (the 3D resolution). */
    fun settingsChanged()
    fun checkForUpdates()
}

/**
 * The head-up display and every on-screen control: throttle, buttons, the
 * optional touch stick, the pause menu and the settings page. Draws every display
 * frame, and on each frame hands the pilot's inputs to [FlightSession].
 */
@SuppressLint("ViewConstructor")
class HudView(
    context: Context,
    private val tilt: TiltInput,
    private val prefs: SharedPreferences,
    private val host: HudHost,
) : View(context) {

    private enum class Action { GEAR, FLAPS, BRAKE, SPEEDBRAKE, VIEW, DROP, MENU }
    private enum class Page { MAIN, SETTINGS, AIRCRAFT, CHALLENGES }
    private class Button(val action: Action, val rect: RectF)
    private class MenuItem(val label: String, val rect: RectF, val onTap: () -> Unit)
    private class Entry(val label: String, val highlight: Boolean = false, val onTap: () -> Unit)

    // Controls state (UI thread only)
    private var throttle = 0.0
    private var brakes = true
    private var speedBrake = false
    private var flaps = StartPoint.RUNWAY.flaps
    private var throttlePointer = -1
    private var stickPointer = -1
    private var firePointer = -1
    private var stickOriginX = 0f
    private var stickOriginY = 0f
    private var stickX = 0.0
    private var stickY = 0.0
    private val settings get() = FlightSession.settings
    private var page = Page.MAIN
    private var crashMenuShown = false
    /**
     * [FlightSession.resetCount] when a new flight was asked for. Until it changes, what the GL
     * thread reports is still the old flight, whose crash or finish has been dealt with.
     */
    private var asked = -1
    /** When a challenge was seen to be finished, and how it went, for the menu that follows. */
    private var finishedAt = 0L
    private var result = ""
    /** Shows "update available" over the flight once, for a few seconds, when the check finds one. */
    private var updateAnnounced = false
    private var updateBannerUntil = 0L

    // Camera gestures: one finger swings the camera round (or looks round, in the
    // cockpit), two fingers pinch to zoom, a double tap puts it back.
    private var camPointer = -1
    private var camPointer2 = -1
    private var camLastX = 0f
    private var camLastY = 0f
    private var camDownX = 0f
    private var camDownY = 0f
    private var camDownTime = 0L
    private var pinchStartDistance = 1f
    private var pinchStartZoom = 1.0
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var hintUntil = 0L

    // Layout
    private var margin = 0f
    private var insetLeft = 0f
    private var insetRight = 0f
    private val throttleRect = RectF()
    /** Centres of the speed and altitude readouts: out by the controls, clear of the aircraft. */
    private var speedX = 0f
    private var altitudeX = 0f
    private val buttons = mutableListOf<Button>()
    private val menuItems = mutableListOf<MenuItem>()
    private var unit = 10f
    /**
     * The normal HUD text size. Labels scale from this, never from the paint's current
     * size: label() sets that, so scaling from it shrank the text every frame until it
     * vanished (0.1.6, 2026-12-05).
     */
    private var baseText = 10f

    private val hudColor = Color.rgb(108, 255, 138)
    private val warnColor = Color.rgb(255, 70, 60)
    private val amberColor = Color.rgb(255, 192, 64)
    /** The airport marker's own colour, so it is never taken for a flight instrument. */
    private val airportColor = Color.rgb(96, 214, 255)
    /** The next ring's, the same as the ring itself; the opponent's; and other traffic's. */
    private val ringColor = Color.rgb(255, 190, 70)
    private val opponentColor = Color.rgb(255, 120, 96)
    private val trafficColor = Color.rgb(214, 226, 238)

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = hudColor; strokeCap = Paint.Cap.ROUND }
    private val dashed = Paint(line)
    /** Drawn under the thin HUD lines so they stay readable over snow and cloud. */
    private val halo = Paint(line).apply { color = Color.argb(70, 0, 0, 0) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = hudColor; typeface = Typeface.MONOSPACE }
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowText = Paint(text)

    init {
        isFocusable = true
        // Camera positions are kept between flights and app restarts, per view.
        val saved = mutableMapOf<CameraView, CamAdjust>()
        for (v in CameraView.entries) {
            val parts = prefs.getString("cam.${v.name}", null)?.split(",")?.mapNotNull { it.toDoubleOrNull() }
            if (parts != null && parts.size == 3) saved[v] = CamAdjust(parts[0], parts[1], parts[2])
        }
        FlightSession.camAdjust = saved
        hintUntil = System.currentTimeMillis() + 6000
        // At the very start of a flight, set the controls for the aircraft's first start point
        // (a rocket plane begins in the air, a bomber with its flaps out).
        if (FlightSession.resetCount == 0 && FlightSession.telemetry.timeS < 0.5) setControlsFor(FlightSession.sim.spec, FlightSession.sim.spec.starts.first())
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cutout = if (Build.VERSION.SDK_INT >= 28) insets.displayCutout else null
        insetLeft = (cutout?.safeInsetLeft ?: 0).toFloat()
        insetRight = (cutout?.safeInsetRight ?: 0).toFloat()
        arrange(width, height)
        return insets
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = arrange(w, h)

    private fun arrange(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        unit = min(w, h) / 24f
        margin = unit * 0.8f
        line.strokeWidth = unit * 0.075f
        halo.strokeWidth = unit * 0.2f
        dashed.strokeWidth = line.strokeWidth
        dashed.pathEffect = DashPathEffect(floatArrayOf(unit * 0.5f, unit * 0.35f), 0f)
        baseText = unit * 0.85f

        val left = margin + insetLeft
        val right = w - margin - insetRight
        throttleRect.set(left + unit * 0.3f, h * 0.30f, left + unit * 1.8f, h - margin - unit * 1.2f)

        // The buttons are drawn small, but each answers to touches out to its neighbour.
        buttons.clear()
        val bw = unit * 3.7f
        val bh = unit * 1.7f
        val gap = unit * 0.8f
        var y = h * 0.22f
        for (a in listOf(Action.GEAR, Action.FLAPS, Action.BRAKE, Action.SPEEDBRAKE, Action.VIEW, Action.DROP)) {
            buttons += Button(a, RectF(right - bw, y, right, y + bh))
            y += bh + gap
        }
        buttons += Button(Action.MENU, RectF(right - bw, margin, right, margin + bh))

        // Level with each other either side of the centre, unless a narrow screen has no room.
        speedX = (w * 0.175f).coerceAtLeast(throttleRect.right + unit * 0.7f + SPEED_BOX * unit / 2)
        altitudeX = (w * 0.825f).coerceAtMost(right - bw - unit * 0.7f - ALTITUDE_BOX * unit / 2)
    }

    private fun setControlsFor(spec: AircraftSpec, start: StartPoint) {
        throttle = FlightSim.startThrottle(spec, start)
        brakes = start.brakes
        speedBrake = false
        flaps = FlightSim.startFlaps(spec, start)
    }

    private fun applyStart(start: StartPoint) {
        setControlsFor(FlightSession.sim.spec, start)
        begin(Command.Reset(start))
    }

    /** Sends off the command for a new flight, and flies it. */
    private fun begin(c: Command) {
        tilt.calibrate()
        asked = FlightSession.resetCount
        FlightSession.commands += c
        FlightSession.paused = false
        crashMenuShown = false
        finishedAt = 0L
        page = Page.MAIN
    }

    /** Both challenges begin in the air, in the fighter; the aircraft chosen in the menu is kept for afterwards. */
    private fun startChallenge(kind: ChallengeKind) {
        throttle = Challenge.START_THROTTLE
        brakes = false
        speedBrake = false
        flaps = 0.0
        begin(Command.StartChallenge(kind))
    }

    private fun leaveChallenge() {
        val spec = Aircraft.byId(settings.aircraft)
        val start = spec.starts.first()
        setControlsFor(spec, start)
        begin(if (spec.id == FlightSession.sim.spec.id) Command.Reset(start) else Command.SelectAircraft(spec.id, start))
    }

    private val inDogfight get() = FlightSession.challenge?.kind == ChallengeKind.DOGFIGHT

    /**
     * The FIRE button: under the right thumb when tilting flies the aircraft, and beside the
     * throttle when the right thumb is on the touch stick.
     */
    private fun fireRect(): RectF {
        val w = unit * 4.4f
        val top = height * 0.72f
        val left = if (settings.touchStick) throttleRect.right + unit * 1.4f else width - margin - insetRight - w
        return RectF(left, top, left + w, top + unit * 4.0f)
    }

    /** Switches to another aircraft, at its first start point, and remembers the choice. */
    private fun selectAircraft(spec: AircraftSpec) {
        change(settings.copy(aircraft = spec.id))
        val start = spec.starts.first()
        setControlsFor(spec, start)
        begin(Command.SelectAircraft(spec.id, start))
    }

    // ---- Input ------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        val id = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> down(e, id, e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until e.pointerCount) move(e.getPointerId(p), e.getX(p), e.getY(p))
                if (camPointer >= 0 && camPointer2 >= 0) pinch(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(e, id)
            MotionEvent.ACTION_CANCEL -> {
                throttlePointer = -1; stickPointer = -1; firePointer = -1; stickX = 0.0; stickY = 0.0
                camPointer = -1; camPointer2 = -1
            }
        }
        return true
    }

    private fun pointerDistance(e: MotionEvent, a: Int, b: Int): Float? {
        val ia = e.findPointerIndex(a)
        val ib = e.findPointerIndex(b)
        if (ia < 0 || ib < 0) return null
        return kotlin.math.hypot(e.getX(ia) - e.getX(ib), e.getY(ia) - e.getY(ib)).coerceAtLeast(1f)
    }

    private fun setAdjust(a: CamAdjust) {
        val v = FlightSession.view
        FlightSession.camAdjust = FlightSession.camAdjust + (v to a)
    }

    private fun saveAdjust() {
        val v = FlightSession.view
        val a = FlightSession.adjust(v)
        prefs.edit().putString("cam.${v.name}", "${a.yawDeg},${a.pitchDeg},${a.zoom}").apply()
    }

    private fun pinch(e: MotionEvent) {
        val d = pointerDistance(e, camPointer, camPointer2) ?: return
        val a = FlightSession.adjust(FlightSession.view)
        // Spreading the fingers brings the camera closer (or narrows the lens).
        setAdjust(a.copy(zoom = (pinchStartZoom * pinchStartDistance / d).coerceIn(0.35, 4.0)))
    }

    private fun down(e: MotionEvent, id: Int, x: Float, y: Float) {
        if (FlightSession.paused) {
            menuItems.firstOrNull { it.rect.contains(x, y) }?.onTap?.invoke()
            return
        }
        if (inDogfight && RectF(fireRect()).apply { inset(-unit * 0.6f, -unit * 0.6f) }.contains(x, y)) {
            firePointer = id
            return
        }
        val grab = RectF(throttleRect).apply { inset(-unit * 2.0f, -unit) }
        if (grab.contains(x, y)) {
            throttlePointer = id
            setThrottleFrom(y)
            return
        }
        buttons.firstOrNull { !absent(it.action) && RectF(it.rect).apply { inset(-unit * 0.5f, -unit * 0.4f) }.contains(x, y) }?.let {
            press(it.action)
            return
        }
        if (settings.touchStick && x > width * 0.5f) {
            stickPointer = id
            stickOriginX = x
            stickOriginY = y
            stickX = 0.0; stickY = 0.0
            return
        }
        // Anywhere else moves the camera.
        if (camPointer < 0) {
            camPointer = id
            camLastX = x; camLastY = y
            camDownX = x; camDownY = y
            camDownTime = System.currentTimeMillis()
        } else if (camPointer2 < 0) {
            camPointer2 = id
            pinchStartDistance = pointerDistance(e, camPointer, camPointer2) ?: 1f
            pinchStartZoom = FlightSession.adjust(FlightSession.view).zoom
        }
    }

    private fun move(id: Int, x: Float, y: Float) {
        if (id == camPointer && camPointer2 < 0) {
            val dx = x - camLastX
            val dy = y - camLastY
            camLastX = x; camLastY = y
            val v = FlightSession.view
            val a = FlightSession.adjust(v)
            // Drag the picture: right swings the camera round to the aircraft's left
            // (or looks left), down raises the camera (or looks up).
            val yaw = a.yawDeg - dx / width * 220.0
            val pitch = a.pitchDeg + dy / height * 120.0
            setAdjust(
                if (v == CameraView.COCKPIT) a.copy(yawDeg = yaw.coerceIn(-160.0, 160.0), pitchDeg = pitch.coerceIn(-60.0, 80.0))
                else a.copy(yawDeg = ((yaw + 540.0) % 360.0) - 180.0, pitchDeg = pitch.coerceIn(-88.0, 66.0)),
            )
        }
        if (id == throttlePointer) setThrottleFrom(y)
        if (id == stickPointer) {
            val range = unit * 4.5f
            stickX = ((x - stickOriginX) / range).toDouble().coerceIn(-1.0, 1.0)
            stickY = (-(y - stickOriginY) / range).toDouble().coerceIn(-1.0, 1.0)
        }
    }

    private fun up(e: MotionEvent, id: Int) {
        if (id == camPointer2) {
            camPointer2 = -1
            // Carry on dragging with the remaining finger from where it is now.
            val i = e.findPointerIndex(camPointer)
            if (i >= 0) { camLastX = e.getX(i); camLastY = e.getY(i) }
            saveAdjust()
        }
        if (id == camPointer) {
            val now = System.currentTimeMillis()
            val still = kotlin.math.hypot(camLastX - camDownX, camLastY - camDownY) < unit * 0.6f
            if (camPointer2 < 0 && still && now - camDownTime < 300) {
                if (now - lastTapTime < 400 && kotlin.math.hypot(camDownX - lastTapX, camDownY - lastTapY) < unit * 3) {
                    setAdjust(CamAdjust())
                    lastTapTime = 0L
                } else {
                    lastTapTime = now
                    lastTapX = camDownX; lastTapY = camDownY
                }
            }
            camPointer = camPointer2
            camPointer2 = -1
            if (camPointer >= 0) {
                val i = e.findPointerIndex(camPointer)
                if (i >= 0) { camLastX = e.getX(i); camLastY = e.getY(i); camDownX = camLastX; camDownY = camLastY }
            }
            saveAdjust()
        }
        if (id == throttlePointer) throttlePointer = -1
        if (id == firePointer) firePointer = -1
        if (id == stickPointer) { stickPointer = -1; stickX = 0.0; stickY = 0.0 }
    }

    private fun setThrottleFrom(y: Float) {
        throttle = (1 - (y - throttleRect.top) / throttleRect.height()).toDouble().coerceIn(0.0, 1.0)
    }

    /** Controls this aircraft doesn't have: not drawn, and touches there move the camera. */
    private fun absent(a: Action): Boolean {
        val spec = FlightSession.sim.spec
        return (a == Action.FLAPS && !spec.hasFlaps) || (a == Action.SPEEDBRAKE && !spec.hasSpeedBrake) ||
            (a == Action.DROP && !FlightSession.telemetry.canDrop)
    }

    private fun press(a: Action) {
        when (a) {
            Action.GEAR -> FlightSession.commands += Command.ToggleGear
            Action.FLAPS -> flaps = when {
                flaps < 0.25 -> 0.5
                flaps < 0.75 -> 1.0
                else -> 0.0
            }
            Action.BRAKE -> brakes = !brakes
            Action.SPEEDBRAKE -> speedBrake = !speedBrake
            Action.VIEW -> {
                val all = CameraView.entries
                FlightSession.view = all[(FlightSession.view.ordinal + 1) % all.size]
                hintUntil = System.currentTimeMillis() + 3500
            }
            Action.DROP -> {
                // From the bomber's cockpit you go with the rocket plane, so its controls take over: engine off.
                if (FlightSession.sim.spec.engineKind != EngineKind.ROCKET) setControlsFor(AirLaunch.rocket, StartPoint.DROP)
                FlightSession.commands += Command.Drop
            }
            Action.MENU -> openMenu()
        }
    }

    private fun openMenu() {
        page = Page.MAIN
        firePointer = -1
        FlightSession.paused = true
    }

    /** Back opens the menu; back from Settings returns to the menu; back from the menu leaves the app. */
    fun onBack() {
        when {
            !FlightSession.paused -> openMenu()
            page != Page.MAIN -> page = Page.MAIN
            else -> host.exit()
        }
    }

    private fun change(new: Settings) {
        FlightSession.settings = new
        new.save(prefs)
        host.settingsChanged()
    }

    fun pause() {
        FlightSession.paused = true
    }

    private fun publishInput() {
        val s = settings
        val sign = if (s.invertPitch) -1.0 else 1.0
        // Pull is positive. The touch stick works like a real one: drag down (towards
        // you) to pull, up to push.
        val pull = if (s.touchStick) -stickY else tilt.pitch
        val roll = if (s.touchStick) stickX else tilt.roll
        FlightSession.input = PilotInput(
            pitch = pull * sign,
            roll = roll,
            throttle = throttle,
            brakes = brakes,
            speedBrake = speedBrake,
            flaps = flaps,
            fire = firePointer >= 0,
        )
    }

    // ---- Drawing ----------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val t = FlightSession.telemetry
        publishInput()
        val now = System.currentTimeMillis()
        val old = FlightSession.resetCount == asked
        val challenge = FlightSession.challenge?.takeUnless { old }
        if (t.crashed && !old && !crashMenuShown) {
            crashMenuShown = true
            openMenu()
        }
        if (challenge != null && challenge.finished) {
            if (finishedAt == 0L) {
                finishedAt = now
                result = record(challenge)
            } else if (finishedAt > 0 && now - finishedAt > 2500) {
                finishedAt = -1L
                if (!FlightSession.paused) openMenu()
            }
        }
        val update = FlightSession.update
        if (update is UpdateStatus.Available && !updateAnnounced) {
            updateAnnounced = true
            updateBannerUntil = now + 8000
        }

        if (FlightSession.paused) {
            // The menu needs the whole screen; the instruments behind it would only clutter it.
            drawMenu(canvas, t)
            postInvalidateOnAnimation()
            return
        }

        // From a fixed camera the pitch ladder lines up with nothing, so a small dial replaces it.
        val fixedCamera = FlightSession.view == CameraView.FLYBY || FlightSession.view == CameraView.TOWER
        val airport = FlightSession.airport?.takeIf { settings.showAirport && !t.onGround && challenge == null }
        if (airport != null) drawRunway(canvas, airport)
        val sky = FlightSession.sky?.takeUnless { old }
        if (sky != null) drawSky(canvas, sky, challenge)
        if (fixedCamera) drawAttitudeDial(canvas, t) else drawAttitude(canvas, t)
        drawHeading(canvas, t)
        if (airport != null) drawAirportPointer(canvas, t, airport)
        drawSpeedAndAltitude(canvas, t)
        if (challenge != null) drawChallenge(canvas, challenge)
        drawWarnings(canvas, t, challenge, if (fixedCamera) DIAL_BOTTOM + 1.8f else WARNINGS_Y)
        drawThrottle(canvas, t)
        drawButtons(canvas, t)
        if (settings.touchStick && stickPointer >= 0) drawStick(canvas)
        if (now < hintUntil) drawCameraHint(canvas)
        if (challenge != null && challenge.message.isNotEmpty()) {
            label(canvas, challenge.message, width / 2f, height - margin - unit * 1.6f, color = if (challenge.good) ringColor else warnColor,
                size = baseText * (if (challenge.message.length > 40) 0.8f else 1.15f))
        } else if (now < updateBannerUntil && update is UpdateStatus.Available) {
            label(canvas, "${update.release.name} is out · MENU to download it", width / 2f, height - margin - unit * 1.6f, color = amberColor, size = baseText * 0.8f)
        }
        if (t.canDrop && now >= updateBannerUntil) {
            val s = if (FlightSession.sim.spec.engineKind == EngineKind.ROCKET) "On the bomber's wing · DROP to let go, then open the throttle"
            else "Rocket plane on the right wing · DROP takes you into its cockpit"
            label(canvas, s, width / 2f, height - margin - unit * 1.6f, color = amberColor, size = baseText * 0.8f)
        }
        if (settings.showFrameRate) {
            label(canvas, "%.0f fps".format(FlightSession.frameRate), margin + insetLeft, margin + unit * 0.8f, align = Paint.Align.LEFT, size = baseText * 0.75f)
        }

        postInvalidateOnAnimation()
    }

    private fun label(canvas: Canvas, s: String, x: Float, y: Float, color: Int = hudColor, align: Paint.Align = Paint.Align.CENTER, size: Float = baseText) {
        shadowText.textAlign = align
        shadowText.textSize = size
        shadowText.color = Color.argb(150, 0, 0, 0)
        canvas.drawText(s, x + unit * 0.06f, y + unit * 0.06f, shadowText)
        text.textAlign = align
        text.textSize = size
        text.color = color
        canvas.drawText(s, x, y, text)
    }

    /** A HUD line with a soft dark edge. */
    private fun seg(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        canvas.drawLine(x0, y0, x1, y1, halo)
        canvas.drawLine(x0, y0, x1, y1, line)
    }

    /**
     * The pitch ladder, boresight and flight path marker. Seen from outside, the lower rungs
     * would lie across the aircraft, so there the ladder stops just below the boresight.
     */
    private fun drawAttitude(canvas: Canvas, t: Telemetry) {
        val cx = width / 2f
        val cy = height / 2f
        val ppd = height / SceneRenderer.FOV_Y_DEG   // pixels per degree, matches the camera
        line.color = hudColor
        dashed.color = hudColor

        // Pitch ladder, rotated with the bank angle, kept clear of the heading and warnings.
        val inside = FlightSession.view == CameraView.COCKPIT
        val top = LADDER_TOP * unit
        val bottom = if (inside) height * 0.88f else cy + unit * 1.6f
        val sinRoll = sin(Math.toRadians(t.rollDeg)).toFloat()
        val cosRoll = cos(Math.toRadians(t.rollDeg)).toFloat()
        // Whether a point of the unrotated ladder lands between top and bottom once banked.
        fun shown(x: Float, y: Float) = cy - (x - cx) * sinRoll + (y - cy) * cosRoll in top..bottom
        canvas.save()
        canvas.rotate(-t.rollDeg.toFloat(), cx, cy)
        val half = unit * 3.6f
        val gap = unit * 1.6f
        val start = (floor((t.pitchDeg - 25) / 5) * 5).toInt()
        for (k in start..start + 50 step 5) {
            if (k < -90 || k > 90) continue
            val y = cy - ((k - t.pitchDeg) * ppd).toFloat()
            if (k == 0) continue
            val tick = if (k > 0) unit * 0.4f else -unit * 0.4f
            for (side in SIDES) {
                // Each half of a rung is drawn whole or not at all.
                val outer = cx + side * half
                if (!shown(outer, y) || !shown(cx + side * gap, y)) continue
                if (k > 0) seg(canvas, outer, y, cx + side * gap, y) else canvas.drawLine(outer, y, cx + side * gap, y, dashed)
                canvas.drawLine(outer, y, outer, y + tick, line)
                if (side > 0) label(canvas, abs(k).toString(), outer + unit * 0.3f, y + unit * 0.25f, align = Paint.Align.LEFT, size = baseText * 0.7f)
            }
        }
        canvas.restore()

        // The horizon line shows wherever it is, in every view.
        val horizonY = cy + (t.pitchDeg * ppd).toFloat()
        if (horizonY > height * 0.12f && horizonY < height * 0.88f) {
            canvas.save()
            canvas.clipRect(0f, top, width.toFloat(), height.toFloat())
            canvas.rotate(-t.rollDeg.toFloat(), cx, cy)
            seg(canvas, cx - half * 2.4f, horizonY, cx - gap, horizonY)
            seg(canvas, cx + gap, horizonY, cx + half * 2.4f, horizonY)
            canvas.restore()
        }

        // In a dogfight seen from outside, the gun's cross is where the nose points on the picture
        // itself, a little higher than this: two of them would only confuse.
        if (inDogfight && !inside) return

        // Boresight: where the nose points.
        val w = unit * 0.9f
        seg(canvas, cx - w * 2, cy, cx - w, cy)
        seg(canvas, cx - w, cy, cx - w / 2, cy + w / 2)
        seg(canvas, cx - w / 2, cy + w / 2, cx, cy)
        seg(canvas, cx, cy, cx + w / 2, cy + w / 2)
        seg(canvas, cx + w / 2, cy + w / 2, cx + w, cy)
        seg(canvas, cx + w, cy, cx + w * 2, cy)

        // Flight path marker: where the aircraft is actually going.
        if (t.trueKt > 30) {
            val fx = (cx + t.betaDeg * ppd).toFloat().coerceIn(width * 0.25f, width * 0.75f)
            val fy = (cy + t.alphaDeg * ppd).toFloat().coerceIn(height * 0.15f, height * 0.85f)
            val r = unit * 0.55f
            canvas.drawCircle(fx, fy, r, halo)
            canvas.drawCircle(fx, fy, r, line)
            seg(canvas, fx - r * 2.2f, fy, fx - r, fy)
            seg(canvas, fx + r, fy, fx + r * 2.2f, fy)
            seg(canvas, fx, fy - r, fx, fy - r * 2f)
        }
    }

    /** Bank and pitch on a small dial under the heading, for the views from the ground. */
    private fun drawAttitudeDial(canvas: Canvas, t: Telemetry) {
        val cx = width / 2f
        val r = unit * DIAL_RADIUS
        val cy = unit * (DIAL_BOTTOM - DIAL_RADIUS)
        fill.color = Color.argb(90, 0, 0, 0)
        canvas.drawCircle(cx, cy, r, fill)
        // The ground: the part of the disc below the horizon, 30 degrees of pitch to the edge.
        val drop = (t.pitchDeg / 30.0).coerceIn(-0.9, 0.9)
        val edge = Math.toDegrees(asin(drop)).toFloat()
        val halfChord = (r * sqrt(1 - drop * drop)).toFloat()
        val y = cy + (r * drop).toFloat()
        canvas.save()
        canvas.rotate(-t.rollDeg.toFloat(), cx, cy)
        fill.color = Color.argb(110, 108, 255, 138)
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, edge, 180f - 2 * edge, false, fill)
        canvas.drawLine(cx - halfChord, y, cx + halfChord, y, line)
        canvas.restore()
        canvas.drawCircle(cx, cy, r, line)
        seg(canvas, cx - r * 0.55f, cy, cx - r * 0.2f, cy)
        seg(canvas, cx + r * 0.2f, cy, cx + r * 0.55f, cy)
        seg(canvas, cx, cy - r * 0.08f, cx, cy + r * 0.08f)
    }

    private fun drawHeading(canvas: Canvas, t: Telemetry) {
        val cx = width / 2f
        val top = margin + unit * 0.4f
        val span = width * TAPE_SPAN
        val ppd = unit * TAPE_DEGREE
        val base = (floor(t.headingDeg / 5) * 5).toInt()
        for (k in -8..8) {
            val hdg = base + k * 5
            val x = cx + ((hdg - t.headingDeg) * ppd).toFloat()
            if (abs(x - cx) > span) continue
            val big = hdg % 10 == 0
            seg(canvas, x, top + unit * 1.6f, x, top + unit * (if (big) 1.1f else 1.35f))
            if (hdg % 30 == 0) {
                val h = ((hdg % 360) + 360) % 360
                val name = when (h) { 0 -> "N"; 90 -> "E"; 180 -> "S"; 270 -> "W"; else -> (h / 10).toString() }
                label(canvas, name, x, top + unit * 0.8f, size = baseText * 0.8f)
            }
        }
        val hd = t.headingDeg.roundToInt() % 360
        label(canvas, "%03d".format(hd), cx, top + unit * 2.9f)
        seg(canvas, cx, top + unit * 1.75f, cx, top + unit * 2.05f)
    }

    /**
     * The runway's outline over the picture, with a caret above it while it is too small to
     * see. The word is narrow enough for the gap in the pitch ladder, where it is on final.
     */
    private fun drawRunway(canvas: Canvas, a: AirportSight) {
        val c = a.corners ?: return
        fun x(i: Int) = (c[2 * i] + 1) * width / 2
        fun y(i: Int) = (1 - c[2 * i + 1]) * height / 2
        val mx = (x(0) + x(1) + x(2) + x(3)) / 4
        val my = (y(0) + y(1) + y(2) + y(3)) / 4
        if (mx < 0 || mx > width || my < 0 || my > height) return
        path.rewind()
        path.moveTo(x(0), y(0))
        for (i in 1..3) path.lineTo(x(i), y(i))
        path.close()
        line.color = airportColor
        canvas.drawPath(path, halo)
        canvas.drawPath(path, line)
        if (a.distanceM > AIRPORT_CLOSE_M) {
            val tip = min(min(y(0), y(1)), min(y(2), y(3))) - unit * 0.25f
            caret(canvas, mx, tip, 0f, unit * 0.45f)
            // No word at the edges, where it would run under the throttle or the buttons.
            if (mx > throttleRect.right + unit * 2f && mx < buttons.first().rect.left - unit * 2f) label(canvas, "AIRPORT", mx, tip - unit * 0.95f, color = airportColor, size = baseText * 0.7f)
        }
        line.color = hudColor
    }

    /** A solid arrowhead with its point at ([x], [y]), turned [turnDeg] clockwise from pointing down. */
    private fun caret(canvas: Canvas, x: Float, y: Float, turnDeg: Float, size: Float, color: Int = airportColor) {
        canvas.save()
        canvas.rotate(turnDeg, x, y)
        path.rewind()
        path.moveTo(x, y)
        path.lineTo(x - size * 0.8f, y - size * 1.4f)
        path.lineTo(x + size * 0.8f, y - size * 1.4f)
        path.close()
        fill.color = color
        canvas.drawPath(path, halo)
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    /**
     * Which way to turn for the airport: a caret on the heading tape at its bearing, or at the
     * tape's end pointing the shorter way round when it is off the tape. Its distance is
     * beside the heading.
     */
    private fun drawAirportPointer(canvas: Canvas, t: Telemetry, a: AirportSight) {
        val cx = width / 2f
        val top = margin + unit * 0.4f
        val turn = ((a.bearingDeg - t.headingDeg + 540.0) % 360.0) - 180.0
        val offset = (turn * unit * TAPE_DEGREE).toFloat()
        val span = width * TAPE_SPAN
        if (abs(offset) <= span) caret(canvas, cx + offset, top + unit * 1.75f, 180f, unit * 0.38f)
        else if (offset < 0) caret(canvas, cx - span - unit * 1.1f, top + unit * 1.35f, 90f, unit * 0.45f)
        else caret(canvas, cx + span + unit * 1.1f, top + unit * 1.35f, -90f, unit * 0.45f)
        label(canvas, distance(a.distanceM), cx + unit * 1.6f, top + unit * 2.9f,
            color = airportColor, size = baseText * 0.8f, align = Paint.Align.LEFT)
    }

    private fun distance(m: Double): String {
        val metric = settings.units == Units.METRIC
        val far = m / (if (metric) 1000.0 else 1852.0)
        return (if (far < 9.95) "%.1f" else "%,.0f").format(far) + (if (metric) " km" else " NM")
    }

    /** Close in, where tenths of a mile are too coarse: metres or feet. */
    private fun closeDistance(m: Double): String = when {
        m > 1852 -> distance(m)
        settings.units == Units.METRIC -> "%,d m".format((m / 50).roundToInt() * 50)
        else -> "%,d ft".format((m / M_PER_FT / 100).roundToInt() * 100)
    }

    /**
     * The next ring, the opponent and other traffic, each marked where it is in the picture. A
     * ring or an opponent out of the picture gets an arrow round the middle, pointing the way.
     */
    private fun drawSky(canvas: Canvas, sky: SkySight, challenge: ChallengeState?) {
        val cx = width / 2f
        val cy = height / 2f
        for (m in sky.marks) {
            val color = when (m.kind) { Mark.Kind.RING -> ringColor; Mark.Kind.OPPONENT -> opponentColor; Mark.Kind.TRAFFIC -> trafficColor }
            val x = (m.x + 1) * cx
            val y = (1 - m.y) * cy
            if (m.ahead && abs(m.x) < 0.97f && abs(m.y) < 0.95f) {
                val r = m.size * cy
                // Plain to see by now: no mark over it.
                if (r > unit * 2.2f) continue
                val half = max(r * 1.25f, unit * 0.5f)
                // Not under the throttle or the buttons, where the words would run into theirs.
                // Nor under the heading, where the airport's distance and the warnings are.
                val underHeading = y < unit * 6.8f && abs(x - cx) < unit * 9f
                val clear = !underHeading && x > throttleRect.right + unit * 2f && x < buttons.first().rect.left - unit * 2f
                if (m.kind == Mark.Kind.TRAFFIC) {
                    if (clear) caret(canvas, x, y - half * 0.7f, 0f, unit * 0.28f, color)
                } else {
                    line.color = color
                    if (m.kind == Mark.Kind.RING) {
                        canvas.drawCircle(x, y, half, halo)
                        canvas.drawCircle(x, y, half, line)
                    } else {
                        canvas.drawRect(x - half, y - half, x + half, y + half, halo)
                        canvas.drawRect(x - half, y - half, x + half, y + half, line)
                    }
                    line.color = hudColor
                }
                if (clear) {
                    val below = m.kind != Mark.Kind.TRAFFIC
                    label(canvas, closeDistance(m.distanceM), x, if (below) y + half + unit * 0.8f else y - half * 0.7f - unit * 0.6f, color = color, size = baseText * (if (below) 0.7f else 0.6f))
                }
            } else if (m.kind != Mark.Kind.TRAFFIC) {
                // Pictures are wider than they are high, so an off-screen x counts for more.
                var dx = if (m.ahead) m.x * width / height else m.x
                var dy = -m.y
                val d = hypot(dx, dy)
                if (d < 1e-3f) { dx = 1f; dy = 0f } else { dx /= d; dy /= d }
                // Not as far up as down: the warnings are there.
                val ax = cx + dx * unit * 7.8f
                val ay = cy + dy * unit * (if (dy < 0) 4.6f else 6.2f)
                caret(canvas, ax, ay, Math.toDegrees(atan2(-dx, dy).toDouble()).toFloat(), unit * 0.75f, color)
                label(canvas, closeDistance(m.distanceM), ax, ay + unit * (1.2f + 0.7f * max(-dy, 0f)), color = color, size = baseText * 0.7f)
            }
        }
        sky.nose?.let { n ->
            val x = (n[0] + 1) * cx
            val y = (1 - n[1]) * cy
            val a = unit * 0.3f
            val b = unit * 1.0f
            seg(canvas, x - b, y, x - a, y)
            seg(canvas, x + a, y, x + b, y)
            seg(canvas, x, y - b, x, y - a)
            seg(canvas, x, y + a, x, y + b)
        }
        sky.lead?.let { l ->
            val x = (l[0] + 1) * cx
            val y = (1 - l[1]) * cy
            val ready = challenge?.onTarget == true
            line.color = if (ready) warnColor else ringColor
            canvas.drawCircle(x, y, unit * 0.5f, halo)
            canvas.drawCircle(x, y, unit * 0.5f, line)
            if (ready) {
                fill.color = warnColor
                canvas.drawCircle(x, y, unit * 0.22f, fill)
            }
            line.color = hudColor
        }
    }

    /** How the challenge is going, at the top left, above the throttle. */
    private fun drawChallenge(canvas: Canvas, c: ChallengeState) {
        val x = margin + insetLeft
        var y = margin + unit * (if (settings.showFrameRate) 1.8f else 0.8f)
        fun row(s: String, color: Int = hudColor, size: Float = 0.8f) {
            label(canvas, s, x, y, color = color, align = Paint.Align.LEFT, size = baseText * size)
            y += unit * 1.05f
        }
        row(clock(c.clockS), ringColor, 1.0f)
        if (c.kind == ChallengeKind.MOUNTAIN_RUN) {
            row("RING ${min(c.next + 1, MountainRun.GATES.size)} of ${MountainRun.GATES.size}")
            if (c.missed > 0) row("${c.missed} MISSED", amberColor)
        } else {
            row("OPPONENT ${c.round + 1} of ${Dogfight.SKILLS.size}")
            bar(canvas, x, y - unit * 0.5f, c.theirs, opponentColor)
            y += unit * 0.6f
            row("YOU")
            bar(canvas, x, y - unit * 0.5f, c.yours, if (c.yours < 0.35) warnColor else hudColor)
        }
    }

    private fun bar(canvas: Canvas, x: Float, y: Float, share: Double, color: Int) {
        val w = unit * 5f
        val h = unit * 0.36f
        fill.color = Color.argb(130, 0, 0, 0)
        canvas.drawRect(x, y - h, x + w, y, fill)
        fill.color = color
        canvas.drawRect(x, y - h, x + w * share.toFloat(), y, fill)
    }

    private fun clock(s: Double) = "%d:%04.1f".format((s / 60).toInt(), s % 60)

    /** Keeps the time if it is the best so far; what to say about it. */
    private fun record(c: ChallengeState): String {
        // To a tenth, as it is shown, so that a "new best" is never the same figure.
        val time = (c.clockS * 10).roundToInt() / 10f
        val best = best(c.kind)
        val isBest = best == null || time < best
        if (isBest) prefs.edit().putFloat("best.${c.kind.name}", time).apply()
        return "${c.kind.label.uppercase()}: ${clock(time.toDouble())}" + when {
            best == null -> ""
            isBest -> " · A NEW BEST"
            else -> " · BEST ${clock(best.toDouble())}"
        }
    }

    private fun best(kind: ChallengeKind): Float? = prefs.getFloat("best.${kind.name}", 0f).takeIf { it > 0f }

    private fun box(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        fill.color = Color.argb(90, 0, 0, 0)
        canvas.drawRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, fill)
        canvas.drawRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, line)
    }

    private fun drawSpeedAndAltitude(canvas: Canvas, t: Telemetry) {
        val cy = height / 2f
        val sx = speedX
        val ax = altitudeX
        val bw = unit * SPEED_BOX
        val bh = unit * 1.4f
        // Lines of smaller figures under each box.
        fun row(n: Int) = cy + bh / 2 + unit * (0.35f + 0.95f * n)

        val metric = settings.units == Units.METRIC
        label(canvas, if (metric) "KM/H CAS" else "KCAS", sx, cy - bh * 0.75f, size = baseText * 0.65f)
        box(canvas, sx, cy, bw, bh)
        val speed = if (metric) t.calibratedKt * KMH_PER_KT else t.calibratedKt
        label(canvas, speed.roundToInt().toString(), sx, cy + unit * 0.32f, size = baseText * 1.15f)
        label(canvas, "M %.2f".format(t.mach), sx, row(1), size = baseText * 0.85f)
        val gColor = if (t.loadFactor > FlightSession.sim.spec.maxLoadFactor) warnColor else hudColor
        label(canvas, "G %.1f".format(t.loadFactor), sx, row(2), color = gColor, size = baseText * 0.85f)
        label(canvas, "α %.0f".format(t.alphaDeg), sx, row(3), size = baseText * 0.75f)
        FlightSession.sim.spec.sweep?.let {
            val deg = it.forwardDeg + (it.aftDeg - it.forwardDeg) * t.wingSweep
            label(canvas, "WING %d°".format(deg.roundToInt()), sx, row(4), size = baseText * 0.75f)
        }

        label(canvas, if (metric) "METRES" else "FEET", ax, cy - bh * 0.75f, size = baseText * 0.65f)
        box(canvas, ax, cy, unit * ALTITUDE_BOX, bh)
        val alt = if (metric) t.altitudeFt * M_PER_FT else t.altitudeFt
        val altText = if (alt < 1000) alt.roundToInt().toString() else "%,d".format((alt / 10).roundToInt() * 10)
        label(canvas, altText, ax, cy + unit * 0.32f, size = baseText * 1.15f)
        val vsText = if (metric) {
            val ms = t.verticalSpeedFpm * M_PER_FT / 60.0
            (if (ms >= 0.05) "+" else "") + (if (abs(ms) < 10) "%.1f" else "%,.0f").format(ms) + " m/s"
        } else {
            val vs = (t.verticalSpeedFpm / 10).roundToInt() * 10
            (if (vs > 0) "+" else "") + "%,d".format(vs) + " fpm"
        }
        label(canvas, vsText, ax, row(1), size = baseText * 0.8f)
        val gs = if (metric) t.groundKt * KMH_PER_KT else t.groundKt
        label(canvas, "GS %d".format(gs.roundToInt()), ax, row(2), size = baseText * 0.75f)
        // Radar altimeter: height above the ground below, when it's close (5,000 ft, 1,500 m).
        val raM = t.heightAboveGroundM
        if (raM < 1524 && !t.onGround) {
            val ra = if (metric) raM else raM / M_PER_FT
            val step = if (metric) 5 else 10
            label(canvas, "R %,d".format((ra / step).roundToInt() * step), ax, row(3), size = baseText * 0.75f, color = if (raM < 152) amberColor else hudColor)
        }
    }

    /** One row of warnings under the heading, [yUnits] down, on dark plates; nothing over the aircraft. */
    private fun drawWarnings(canvas: Canvas, t: Telemetry, challenge: ChallengeState?, yUnits: Float) {
        // A flashing warning keeps its place while it is off, so the others don't jump about.
        val flash = (t.timeS * 3).toInt() % 2 == 0
        val warnings = mutableListOf<Pair<String, Int>>()
        fun flashing(c: Int) = if (flash) c else 0
        if (challenge?.underFire == true) warnings += "TAKING HITS" to flashing(warnColor)
        else if (challenge?.onYourTail == true) warnings += "ON YOUR TAIL" to amberColor
        if (t.stallWarning) warnings += "STALL" to flashing(warnColor)
        val sinkMs = -t.verticalSpeedFpm / 196.85
        if (!t.onGround && sinkMs > 5 && t.heightAboveGroundM / sinkMs < 8) warnings += "PULL UP" to flashing(warnColor)
        val spec = FlightSession.sim.spec
        if (t.loadFactor > spec.maxLoadFactor) warnings += "OVER-G" to warnColor
        if (t.mach > spec.maxMach || t.equivalentKt > spec.maxEquivalentKt) warnings += "OVERSPEED" to flashing(warnColor)
        if (spec.engineKind == EngineKind.ROCKET) {
            if (t.fuelKg <= 0.0 && t.timeS < 30.0 && !t.onGround) warnings += "GLIDING" to amberColor
        } else if (t.flameout) warnings += "FLAMEOUT" to warnColor
        else if (t.fuelKg < t.fuelCapacityKg * 0.15) warnings += "FUEL LOW" to amberColor
        if (t.reactionControl) warnings += "RCS" to amberColor
        if (t.gearPosition < 1.0 && t.heightAboveGroundM < 300 && t.calibratedKt < 200 && !t.onGround) warnings += "GEAR UP" to amberColor
        if (t.brakes) warnings += "BRAKES" to amberColor
        if (t.speedBrake) warnings += "SPEED BRAKE" to amberColor
        if (warnings.isEmpty()) return
        val y = unit * yUnits
        val pad = unit * 0.4f
        val gap = unit * 0.4f
        text.textSize = baseText * 0.95f
        val widths = warnings.map { text.measureText(it.first) + 2 * pad }
        var x = (width - widths.sum() - gap * (warnings.size - 1)) / 2
        for ((i, w) in warnings.withIndex()) {
            if (w.second != 0) {
                fill.color = Color.argb(150, 0, 0, 0)
                canvas.drawRoundRect(x, y - unit * 0.85f, x + widths[i], y + unit * 0.35f, unit * 0.25f, unit * 0.25f, fill)
                label(canvas, w.first, x + widths[i] / 2, y, color = w.second, size = baseText * 0.95f)
            }
            x += widths[i] + gap
        }
    }

    private fun drawThrottle(canvas: Canvas, t: Telemetry) {
        val r = throttleRect
        fill.color = Color.argb(110, 0, 0, 0)
        canvas.drawRoundRect(r, unit * 0.4f, unit * 0.4f, fill)
        val spec = FlightSession.sim.spec
        val rocket = spec.engineKind == EngineKind.ROCKET
        if (spec.hasAfterburner) {
            val abY = r.bottom - r.height() * PilotInput.AFTERBURNER_START.toFloat()
            fill.color = Color.argb(90, 255, 140, 40)
            canvas.drawRect(r.left, r.top, r.right, abY, fill)
        } else if (rocket) {
            // The bottom 5% is "off"; above it the rocket burns from its lowest setting to full.
            fill.color = Color.argb(90, 255, 140, 40)
            canvas.drawRect(r.left, r.top, r.right, r.bottom - r.height() * 0.05f, fill)
        }
        val levelY = r.bottom - r.height() * throttle.toFloat()
        fill.color = Color.argb(120, 108, 255, 138)
        canvas.drawRect(r.left, levelY, r.right, r.bottom, fill)
        line.color = hudColor
        canvas.drawRoundRect(r, unit * 0.4f, unit * 0.4f, line)
        canvas.drawLine(r.left - unit * 0.3f, levelY, r.right + unit * 0.3f, levelY, line)
        val pct = (throttle * 100).roundToInt()
        when {
            rocket -> {
                val lit = throttle >= 0.05 && t.fuelKg > 0 && !t.canDrop
                label(canvas, if (lit) "$pct%" else "OFF", r.centerX(), r.top - unit * 0.5f, color = if (lit) amberColor else hudColor)
                val burn = if (t.enduranceS.isFinite()) "BURN %d s".format(t.enduranceS.roundToInt()) else "PROP %d".format(t.fuelKg.roundToInt())
                label(canvas, burn, r.left - unit * 0.3f, r.bottom + unit * 1.0f, align = Paint.Align.LEFT, size = baseText * 0.75f)
            }
            else -> {
                val ab = throttle > PilotInput.AFTERBURNER_START
                val top = if (spec.hasAfterburner) "AB" else "MAX"
                label(canvas, if (ab) top else "$pct%", r.centerX(), r.top - unit * 0.5f, color = if (ab && spec.hasAfterburner) amberColor else hudColor)
                label(canvas, "FUEL %d".format(t.fuelKg.roundToInt()), r.left - unit * 0.3f, r.bottom + unit * 1.0f, align = Paint.Align.LEFT, size = baseText * 0.75f)
            }
        }
    }

    private fun drawButtons(canvas: Canvas, t: Telemetry) {
        for (b in buttons) {
            if (absent(b.action)) continue
            val (title, active) = when (b.action) {
                Action.GEAR -> when {
                    t.gearPosition >= 1.0 -> "GEAR DN"
                    t.gearPosition <= 0.0 -> "GEAR UP"
                    else -> "GEAR ···"
                } to t.gearDown
                Action.FLAPS -> when {
                    flaps < 0.25 -> "FLAPS UP"
                    flaps < 0.75 -> "FLAPS 1/2"
                    else -> "FLAPS DN"
                } to (flaps > 0.0)
                Action.BRAKE -> "BRAKE" to brakes
                Action.SPEEDBRAKE -> "SPD BRK" to speedBrake
                Action.VIEW -> FlightSession.view.label.uppercase() to false
                Action.DROP -> "DROP" to false
                Action.MENU -> "MENU" to false
            }
            val drop = b.action == Action.DROP
            fill.color = if (drop) Color.argb(190, 90, 64, 10) else if (active) Color.argb(170, 40, 120, 64) else Color.argb(90, 0, 0, 0)
            line.color = if (drop) amberColor else hudColor
            canvas.drawRoundRect(b.rect, unit * 0.4f, unit * 0.4f, fill)
            canvas.drawRoundRect(b.rect, unit * 0.4f, unit * 0.4f, line)
            label(canvas, title, b.rect.centerX(), b.rect.centerY() + unit * 0.25f, size = baseText * 0.72f, color = if (drop) amberColor else hudColor)
        }
        if (inDogfight) {
            val r = fireRect()
            val firing = firePointer >= 0
            fill.color = if (firing) Color.argb(200, 190, 50, 36) else Color.argb(140, 90, 24, 18)
            line.color = opponentColor
            canvas.drawRoundRect(r, unit * 0.7f, unit * 0.7f, fill)
            canvas.drawRoundRect(r, unit * 0.7f, unit * 0.7f, line)
            label(canvas, "FIRE", r.centerX(), r.centerY() + unit * 0.35f, size = baseText * 1.1f, color = Color.WHITE)
        }
        line.color = hudColor
        if (!settings.touchStick && !tilt.available) {
            label(canvas, "No tilt sensor: switch to touch stick in MENU", width / 2f, height * 0.9f, color = amberColor)
        }
    }

    private fun drawCameraHint(canvas: Canvas) {
        val s = when (FlightSession.view) {
            CameraView.COCKPIT -> "Drag to look around · double-tap to look ahead"
            CameraView.TOWER, CameraView.FLYBY -> "Pinch to zoom · double-tap to reset"
            else -> "Drag to move the camera · pinch to zoom · double-tap to reset"
        }
        label(canvas, s, width / 2f, height - margin - unit * 0.4f, size = baseText * 0.75f)
    }

    private fun drawStick(canvas: Canvas) {
        val r = unit * 4.5f
        line.color = Color.argb(140, 108, 255, 138)
        canvas.drawCircle(stickOriginX, stickOriginY, r, line)
        fill.color = Color.argb(120, 108, 255, 138)
        canvas.drawCircle(stickOriginX + (stickX * r).toFloat(), stickOriginY - (stickY * r).toFloat(), unit * 0.9f, fill)
        line.color = hudColor
    }

    private fun drawMenu(canvas: Canvas, t: Telemetry) {
        fill.color = Color.argb(190, 8, 14, 28)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)

        val challenge = FlightSession.challenge
        val title = when {
            page == Page.SETTINGS -> "SETTINGS"
            page == Page.AIRCRAFT -> "AIRCRAFT"
            page == Page.CHALLENGES -> "CHALLENGES"
            challenge?.finished == true -> result
            t.crashed && challenge?.yours == 0.0 -> "SHOT DOWN"
            t.crashed -> "CRASHED: ${t.crashReason}"
            else -> "PAUSED"
        }
        label(canvas, title, width / 2f, margin + unit * 1.6f, color = if (page != Page.MAIN) hudColor else if (challenge?.finished == true) ringColor else if (t.crashed) warnColor else hudColor, size = baseText * 1.3f)

        val entries = when (page) {
            Page.MAIN -> mainEntries(t)
            Page.SETTINGS -> settingsEntries()
            Page.AIRCRAFT -> aircraftEntries()
            Page.CHALLENGES -> challengeEntries()
        }
        menuItems.clear()
        val colW = min(width * 0.42f, unit * 26f)
        val gap = unit * 0.35f
        val rows = (entries.size + 1) / 2
        // As tall as the screen allows, up to a comfortable thumb's height; the last three
        // lines of text need 3.6 units under them.
        val rowH = min(unit * 2.7f, (height - margin * 2 - unit * 6.6f) / rows - gap)
        val left = (width - (colW * 2 + gap)) / 2
        val top = margin + unit * 3f
        for ((i, entry) in entries.withIndex()) {
            val x = left + (i / rows) * (colW + gap)
            val y = top + (i % rows) * (rowH + gap)
            val rect = RectF(x, y, x + colW, y + rowH)
            menuItems += MenuItem(entry.label, rect, entry.onTap)
            fill.color = if (entry.highlight) Color.argb(190, 90, 64, 10) else Color.argb(170, 30, 50, 70)
            canvas.drawRoundRect(rect, unit * 0.4f, unit * 0.4f, fill)
            line.color = if (entry.highlight) amberColor else hudColor
            canvas.drawRoundRect(rect, unit * 0.4f, unit * 0.4f, line)
            label(canvas, entry.label, rect.centerX(), rect.centerY() + unit * 0.3f, size = baseText * 0.95f,
                color = if (entry.highlight) amberColor else hudColor)
        }
        line.color = hudColor

        var y = min(top + rows * (rowH + gap) + unit, height - margin - unit * 2.4f)
        val note = when (page) {
            Page.CHALLENGES -> "Both are flown in the stealth fighter. Your best times are kept on this phone."
            Page.MAIN -> challenge?.kind?.how ?: "Tilt to fly · drag the picture to move the camera · Back again to quit."
            Page.SETTINGS -> "Lower graphics draw the 3D picture at lower resolution; the HUD stays sharp."
            Page.AIRCRAFT -> FlightSession.sim.spec.let { "${it.name}: ${it.description}" }
        }
        label(canvas, note, width / 2f, y, size = baseText * 0.7f)
        y = height - margin - unit * 1.1f
        val update = FlightSession.update
        label(canvas, updateText(update), width / 2f, y, size = baseText * 0.7f,
            color = if (update is UpdateStatus.Available) amberColor else hudColor)
        label(
            canvas,
            "${FlightSession.sim.spec.name} · version ${BuildConfig.VERSION_NAME}",
            width / 2f, height - margin, size = baseText * 0.7f,
        )
    }

    private fun mainEntries(t: Telemetry): List<Entry> {
        val e = mutableListOf<Entry>()
        if (!t.crashed) e += Entry("Resume") { FlightSession.paused = false }
        val spec = FlightSession.sim.spec
        val challenge = FlightSession.challenge
        if (challenge != null) {
            e += Entry("Start it again") { startChallenge(challenge.kind) }
            e += Entry("Leave the challenge") { leaveChallenge() }
            e += Entry("Centre the tilt here") { tilt.calibrate() }
            e += Entry("Settings") { page = Page.SETTINGS }
            return e
        }
        for (s in spec.starts) e += Entry(spec.startLabel(s)) { applyStart(s) }
        e += Entry("Aircraft: ${spec.name}") { page = Page.AIRCRAFT }
        e += Entry("Challenges") { page = Page.CHALLENGES }
        e += Entry("Other aircraft: ${settings.traffic.label}") { change(settings.copy(traffic = settings.traffic.next())) }
        e += Entry("Centre the tilt here") { tilt.calibrate() }
        e += Entry("Settings") { page = Page.SETTINGS }
        val update = FlightSession.update
        if (update is UpdateStatus.Available) {
            e += Entry("Download ${update.release.name}", highlight = true) { host.openLink(update.release.apkUrl) }
        }
        return e
    }

    private fun aircraftEntries(): List<Entry> {
        val current = FlightSession.sim.spec.id
        return Aircraft.all.map { a ->
            Entry(a.name, highlight = a.id == current) { if (a.id == current) page = Page.MAIN else selectAircraft(a) }
        } + Entry("Back") { page = Page.MAIN }
    }

    private fun challengeEntries(): List<Entry> = ChallengeKind.entries.map { k ->
        Entry(k.label + (best(k)?.let { " · best ${clock(it.toDouble())}" } ?: "")) { startChallenge(k) }
    } + Entry("Back") { page = Page.MAIN }

    private fun settingsEntries(): List<Entry> {
        val s = settings
        return listOf(
            Entry(if (s.touchStick) "Controls: touch stick" else "Controls: tilt") { change(s.copy(touchStick = !s.touchStick)) },
            Entry(if (s.invertPitch) "Pitch: inverted" else "Pitch: normal") { change(s.copy(invertPitch = !s.invertPitch)) },
            Entry("Tilt sensitivity: ${s.tiltSensitivity.label}") { change(s.copy(tiltSensitivity = s.tiltSensitivity.next())) },
            Entry("Graphics: ${s.graphics.label}") { change(s.copy(graphics = s.graphics.next())) },
            Entry("Time of day: ${s.timeOfDay.label}") { change(s.copy(timeOfDay = s.timeOfDay.next())) },
            Entry("Units: ${s.units.label}") { change(s.copy(units = s.units.next())) },
            Entry(if (s.showAirport) "Airport marker: on" else "Airport marker: off") { change(s.copy(showAirport = !s.showAirport)) },
            Entry(if (s.showFrameRate) "Frame rate: shown" else "Frame rate: hidden") { change(s.copy(showFrameRate = !s.showFrameRate)) },
            Entry(if (s.checkForUpdates) "Update check at start: on" else "Update check at start: off") {
                val on = !s.checkForUpdates
                change(s.copy(checkForUpdates = on))
                if (on) host.checkForUpdates()
                else if (FlightSession.update !is UpdateStatus.Available) FlightSession.update = UpdateStatus.Off
            },
            Entry("Check for updates now") { host.checkForUpdates() },
            Entry("Reset all camera views") {
                FlightSession.camAdjust = emptyMap()
                val editor = prefs.edit()
                for (v in CameraView.entries) editor.remove("cam.${v.name}")
                editor.apply()
            },
            Entry("Back") { page = Page.MAIN },
        )
    }

    private fun updateText(u: UpdateStatus): String = when (u) {
        UpdateStatus.Checking -> "Checking for a newer version…"
        UpdateStatus.Off -> "The update check is off (Settings)."
        UpdateStatus.UpToDate -> "This is the newest version."
        is UpdateStatus.Available -> "${u.release.name} is out: tap Download, then open the file to install it."
        is UpdateStatus.Unavailable -> u.reason
    }

    private companion object {
        /** Left and right halves of a ladder rung. */
        val SIDES = floatArrayOf(-1f, 1f)
        const val KMH_PER_KT = 1.852
        const val M_PER_FT = 0.3048
        // Sizes and places in units (1/24 of the screen's short side), from the top where they are heights.
        const val SPEED_BOX = 3.8f
        const val ALTITUDE_BOX = 4.6f
        const val WARNINGS_Y = 5.7f
        const val LADDER_TOP = 6.3f
        /** The heading tape: units to a degree, and how far it runs each side as a share of the width. */
        const val TAPE_DEGREE = 0.45f
        const val TAPE_SPAN = 0.18f
        /** Nearer than this the runway is plain to see, and only its outline is drawn. */
        const val AIRPORT_CLOSE_M = 3500.0
        const val DIAL_RADIUS = 1.9f
        const val DIAL_BOTTOM = 8.4f
    }
}
