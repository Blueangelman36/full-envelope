package jetsim.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import jetsim.physics.PilotInput
import jetsim.physics.StartPoint
import jetsim.physics.Telemetry
import jetsim.render.SceneRenderer
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The head-up display and every on-screen control: throttle, buttons, the
 * optional touch stick and the pause menu. Draws every display frame, and on
 * each frame hands the pilot's inputs to [FlightSession].
 */
@SuppressLint("ViewConstructor")
class HudView(
    context: Context,
    private val tilt: TiltInput,
    private val prefs: SharedPreferences,
    private val onExit: () -> Unit,
) : View(context) {

    private enum class Action { GEAR, BRAKE, SPEEDBRAKE, VIEW, MENU }
    private class Button(val action: Action, val rect: RectF)
    private class MenuItem(val label: String, val rect: RectF, val onTap: () -> Unit)

    // Controls state (UI thread only)
    private var throttle = 0.0
    private var brakes = true
    private var speedBrake = false
    private var throttlePointer = -1
    private var stickPointer = -1
    private var stickOriginX = 0f
    private var stickOriginY = 0f
    private var stickX = 0.0
    private var stickY = 0.0
    private var touchStick = prefs.getBoolean("touchStick", false)
    private var invertPitch = prefs.getBoolean("invertPitch", false)
    private var crashMenuShown = false

    // Layout
    private var margin = 0f
    private var insetLeft = 0f
    private var insetRight = 0f
    private val throttleRect = RectF()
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

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = hudColor; strokeCap = Paint.Cap.ROUND }
    private val dashed = Paint(line)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = hudColor; typeface = Typeface.MONOSPACE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowText = Paint(text)

    init {
        isFocusable = true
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
        line.strokeWidth = unit * 0.11f
        dashed.strokeWidth = line.strokeWidth
        dashed.pathEffect = DashPathEffect(floatArrayOf(unit * 0.5f, unit * 0.35f), 0f)
        baseText = unit * 0.85f

        val left = margin + insetLeft
        val right = w - margin - insetRight
        throttleRect.set(left, h * 0.30f, left + unit * 2.6f, h - margin - unit * 1.2f)

        buttons.clear()
        val bw = unit * 4.2f
        val bh = unit * 2.0f
        val gap = unit * 0.5f
        var y = h * 0.22f
        for (a in listOf(Action.GEAR, Action.BRAKE, Action.SPEEDBRAKE, Action.VIEW)) {
            buttons += Button(a, RectF(right - bw, y, right, y + bh))
            y += bh + gap
        }
        buttons += Button(Action.MENU, RectF(right - bw, margin, right, margin + bh * 0.9f))
    }

    private fun applyStart(start: StartPoint) {
        throttle = start.throttle
        brakes = start.brakes
        speedBrake = false
        tilt.calibrate()
        FlightSession.commands += Command.Reset(start)
        FlightSession.paused = false
        crashMenuShown = false
    }

    // ---- Input ------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        val id = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> down(id, e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) move(e.getPointerId(p), e.getX(p), e.getY(p))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(id)
            MotionEvent.ACTION_CANCEL -> { throttlePointer = -1; stickPointer = -1; stickX = 0.0; stickY = 0.0 }
        }
        return true
    }

    private fun down(id: Int, x: Float, y: Float) {
        if (FlightSession.paused) {
            menuItems.firstOrNull { it.rect.contains(x, y) }?.onTap?.invoke()
            return
        }
        val grab = RectF(throttleRect).apply { inset(-unit * 1.5f, -unit) }
        if (grab.contains(x, y)) {
            throttlePointer = id
            setThrottleFrom(y)
            return
        }
        buttons.firstOrNull { RectF(it.rect).apply { inset(-unit * 0.25f, -unit * 0.2f) }.contains(x, y) }?.let {
            press(it.action)
            return
        }
        if (touchStick && x > width * 0.3f) {
            stickPointer = id
            stickOriginX = x
            stickOriginY = y
            stickX = 0.0; stickY = 0.0
        }
    }

    private fun move(id: Int, x: Float, y: Float) {
        if (id == throttlePointer) setThrottleFrom(y)
        if (id == stickPointer) {
            val range = unit * 4.5f
            stickX = ((x - stickOriginX) / range).toDouble().coerceIn(-1.0, 1.0)
            stickY = (-(y - stickOriginY) / range).toDouble().coerceIn(-1.0, 1.0)
        }
    }

    private fun up(id: Int) {
        if (id == throttlePointer) throttlePointer = -1
        if (id == stickPointer) { stickPointer = -1; stickX = 0.0; stickY = 0.0 }
    }

    private fun setThrottleFrom(y: Float) {
        throttle = (1 - (y - throttleRect.top) / throttleRect.height()).toDouble().coerceIn(0.0, 1.0)
    }

    private fun press(a: Action) {
        when (a) {
            Action.GEAR -> FlightSession.commands += Command.ToggleGear
            Action.BRAKE -> brakes = !brakes
            Action.SPEEDBRAKE -> speedBrake = !speedBrake
            Action.VIEW -> {
                val all = CameraView.entries
                FlightSession.view = all[(FlightSession.view.ordinal + 1) % all.size]
            }
            Action.MENU -> FlightSession.paused = true
        }
    }

    /** Back opens the menu; back with the menu open leaves the app. */
    fun onBack() {
        if (FlightSession.paused) onExit() else FlightSession.paused = true
    }

    fun pause() {
        FlightSession.paused = true
    }

    private fun publishInput() {
        val sign = if (invertPitch) -1.0 else 1.0
        // Pull is positive. The touch stick works like a real one: drag down (towards
        // you) to pull, up to push.
        val pull = if (touchStick) -stickY else tilt.pitch
        val roll = if (touchStick) stickX else tilt.roll
        FlightSession.input = PilotInput(
            pitch = pull * sign,
            roll = roll,
            throttle = throttle,
            brakes = brakes,
            speedBrake = speedBrake,
        )
    }

    // ---- Drawing ----------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val t = FlightSession.telemetry
        publishInput()
        if (t.crashed && !crashMenuShown) {
            crashMenuShown = true
            FlightSession.paused = true
        }

        drawAttitude(canvas, t)
        drawHeading(canvas, t)
        drawSpeedAndAltitude(canvas, t)
        drawWarnings(canvas, t)
        drawThrottle(canvas, t)
        drawButtons(canvas, t)
        if (touchStick && stickPointer >= 0) drawStick(canvas)
        if (FlightSession.paused) drawMenu(canvas, t)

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

    private fun drawAttitude(canvas: Canvas, t: Telemetry) {
        val cx = width / 2f
        val cy = height / 2f
        val ppd = height / SceneRenderer.FOV_Y_DEG   // pixels per degree, matches the camera
        line.color = hudColor
        dashed.color = hudColor

        // Pitch ladder, rotated with the bank angle.
        canvas.save()
        canvas.rotate(-t.rollDeg.toFloat(), cx, cy)
        val half = unit * 4f
        val gap = unit * 1.6f
        val start = (floor((t.pitchDeg - 25) / 5) * 5).toInt()
        for (k in start..start + 50 step 5) {
            if (k < -90 || k > 90) continue
            val y = cy - ((k - t.pitchDeg) * ppd).toFloat()
            if (y < height * 0.12f || y > height * 0.88f) continue
            if (k == 0) {
                canvas.drawLine(cx - half * 2.5f, y, cx - gap, y, line)
                canvas.drawLine(cx + gap, y, cx + half * 2.5f, y, line)
                continue
            }
            val p = if (k > 0) line else dashed
            canvas.drawLine(cx - half, y, cx - gap, y, p)
            canvas.drawLine(cx + gap, y, cx + half, y, p)
            val tick = if (k > 0) unit * 0.5f else -unit * 0.5f
            canvas.drawLine(cx - half, y, cx - half, y + tick, line)
            canvas.drawLine(cx + half, y, cx + half, y + tick, line)
            label(canvas, abs(k).toString(), cx + half + unit * 0.3f, y + unit * 0.3f, align = Paint.Align.LEFT, size = baseText * 0.8f)
        }
        canvas.restore()

        // Boresight: where the nose points.
        val w = unit * 0.9f
        canvas.drawLine(cx - w * 2, cy, cx - w, cy, line)
        canvas.drawLine(cx - w, cy, cx - w / 2, cy + w / 2, line)
        canvas.drawLine(cx - w / 2, cy + w / 2, cx, cy, line)
        canvas.drawLine(cx, cy, cx + w / 2, cy + w / 2, line)
        canvas.drawLine(cx + w / 2, cy + w / 2, cx + w, cy, line)
        canvas.drawLine(cx + w, cy, cx + w * 2, cy, line)

        // Flight path marker: where the aircraft is actually going.
        if (t.trueKt > 30) {
            val fx = (cx + t.betaDeg * ppd).toFloat().coerceIn(width * 0.25f, width * 0.75f)
            val fy = (cy + t.alphaDeg * ppd).toFloat().coerceIn(height * 0.15f, height * 0.85f)
            val r = unit * 0.55f
            canvas.drawCircle(fx, fy, r, line)
            canvas.drawLine(fx - r * 2.2f, fy, fx - r, fy, line)
            canvas.drawLine(fx + r, fy, fx + r * 2.2f, fy, line)
            canvas.drawLine(fx, fy - r, fx, fy - r * 2f, line)
        }
    }

    private fun drawHeading(canvas: Canvas, t: Telemetry) {
        val cx = width / 2f
        val top = margin + unit * 0.4f
        val span = width * 0.18f
        val ppd = unit * 0.45f
        val base = (floor(t.headingDeg / 5) * 5).toInt()
        for (k in -8..8) {
            val hdg = base + k * 5
            val x = cx + ((hdg - t.headingDeg) * ppd).toFloat()
            if (abs(x - cx) > span) continue
            val big = hdg % 10 == 0
            canvas.drawLine(x, top + unit * 1.6f, x, top + unit * (if (big) 1.0f else 1.3f), line)
            if (hdg % 30 == 0) {
                val h = ((hdg % 360) + 360) % 360
                val name = when (h) { 0 -> "N"; 90 -> "E"; 180 -> "S"; 270 -> "W"; else -> (h / 10).toString() }
                label(canvas, name, x, top + unit * 0.8f, size = baseText * 0.85f)
            }
        }
        val hd = t.headingDeg.roundToInt() % 360
        label(canvas, "%03d".format(hd), cx, top + unit * 2.9f)
        canvas.drawLine(cx, top + unit * 1.7f, cx, top + unit * 2.1f, line)
    }

    private fun box(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        fill.color = Color.argb(90, 0, 0, 0)
        canvas.drawRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, fill)
        canvas.drawRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, line)
    }

    private fun drawSpeedAndAltitude(canvas: Canvas, t: Telemetry) {
        val cy = height / 2f
        val sx = width * 0.24f
        val ax = width * 0.73f
        val bw = unit * 4.6f
        val bh = unit * 1.5f

        label(canvas, "KCAS", sx, cy - bh, size = baseText * 0.75f)
        box(canvas, sx, cy, bw, bh)
        label(canvas, t.calibratedKt.roundToInt().toString(), sx, cy + unit * 0.32f, size = baseText * 1.15f)
        label(canvas, "M %.2f".format(t.mach), sx, cy + bh * 1.4f)
        val gColor = if (t.loadFactor > FlightSession.sim.spec.maxLoadFactor) warnColor else hudColor
        label(canvas, "G %.1f".format(t.loadFactor), sx, cy + bh * 2.3f, color = gColor)
        label(canvas, "α %.0f".format(t.alphaDeg), sx, cy + bh * 3.2f, size = baseText * 0.8f)

        label(canvas, "FEET", ax, cy - bh, size = baseText * 0.75f)
        box(canvas, ax, cy, bw * 1.15f, bh)
        val alt = t.altitudeFt
        val altText = if (alt < 1000) alt.roundToInt().toString() else "%,d".format((alt / 10).roundToInt() * 10)
        label(canvas, altText, ax, cy + unit * 0.32f, size = baseText * 1.15f)
        val vs = (t.verticalSpeedFpm / 10).roundToInt() * 10
        label(canvas, (if (vs > 0) "+" else "") + "%,d".format(vs) + " fpm", ax, cy + bh * 1.4f, size = baseText * 0.85f)
        label(canvas, "GS %d".format(t.groundKt.roundToInt()), ax, cy + bh * 2.3f, size = baseText * 0.8f)
    }

    private fun drawWarnings(canvas: Canvas, t: Telemetry) {
        val flash = (t.timeS * 3).toInt() % 2 == 0
        val warnings = mutableListOf<Pair<String, Int>>()
        if (t.stallWarning && flash) warnings += "STALL" to warnColor
        val sinkMs = -t.verticalSpeedFpm / 196.85
        if (!t.onGround && sinkMs > 5 && t.heightAboveGroundM / sinkMs < 8 && flash) warnings += "PULL UP" to warnColor
        if (t.loadFactor > FlightSession.sim.spec.maxLoadFactor) warnings += "OVER-G" to warnColor
        if (t.flameout) warnings += "FLAMEOUT" to warnColor
        else if (t.fuelKg < t.fuelCapacityKg * 0.15) warnings += "FUEL LOW" to amberColor
        if (!t.gearDown && t.altitudeFt < 1000 && t.calibratedKt < 200 && !t.onGround) warnings += "GEAR UP" to amberColor
        if (t.brakes) warnings += "BRAKES" to amberColor
        if (t.speedBrake) warnings += "SPEED BRAKE" to amberColor
        var y = height * 0.80f
        for ((s, c) in warnings) {
            label(canvas, s, width / 2f, y, color = c, size = baseText * 1.1f)
            y -= unit * 1.4f
        }
    }

    private fun drawThrottle(canvas: Canvas, t: Telemetry) {
        val r = throttleRect
        fill.color = Color.argb(110, 0, 0, 0)
        canvas.drawRoundRect(r, unit * 0.4f, unit * 0.4f, fill)
        val abY = r.bottom - r.height() * PilotInput.AFTERBURNER_START.toFloat()
        fill.color = Color.argb(90, 255, 140, 40)
        canvas.drawRect(r.left, r.top, r.right, abY, fill)
        val levelY = r.bottom - r.height() * throttle.toFloat()
        fill.color = Color.argb(120, 108, 255, 138)
        canvas.drawRect(r.left, levelY, r.right, r.bottom, fill)
        line.color = hudColor
        canvas.drawRoundRect(r, unit * 0.4f, unit * 0.4f, line)
        canvas.drawLine(r.left - unit * 0.3f, levelY, r.right + unit * 0.3f, levelY, line)
        val pct = (throttle * 100).roundToInt()
        val ab = throttle > PilotInput.AFTERBURNER_START
        label(canvas, if (ab) "AB" else "$pct%", r.centerX(), r.top - unit * 0.5f, color = if (ab) amberColor else hudColor)
        label(canvas, "FUEL %d".format(t.fuelKg.roundToInt()), r.left, r.bottom + unit * 1.0f, align = Paint.Align.LEFT, size = baseText * 0.75f)
    }

    private fun drawButtons(canvas: Canvas, t: Telemetry) {
        for (b in buttons) {
            val (title, active) = when (b.action) {
                Action.GEAR -> (if (t.gearDown) "GEAR DN" else "GEAR UP") to t.gearDown
                Action.BRAKE -> "BRAKE" to brakes
                Action.SPEEDBRAKE -> "SPD BRK" to speedBrake
                Action.VIEW -> FlightSession.view.label.uppercase() to false
                Action.MENU -> "MENU" to false
            }
            fill.color = if (active) Color.argb(150, 40, 110, 60) else Color.argb(110, 0, 0, 0)
            canvas.drawRoundRect(b.rect, unit * 0.4f, unit * 0.4f, fill)
            line.color = hudColor
            canvas.drawRoundRect(b.rect, unit * 0.4f, unit * 0.4f, line)
            label(canvas, title, b.rect.centerX(), b.rect.centerY() + unit * 0.3f, size = baseText * 0.85f)
        }
        if (!touchStick && !tilt.available) {
            label(canvas, "No tilt sensor: switch to touch stick in MENU", width / 2f, height * 0.9f, color = amberColor)
        }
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
        fill.color = Color.argb(215, 8, 14, 28)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)

        val title = if (t.crashed) "CRASHED: ${t.crashReason}" else "PAUSED"
        label(canvas, title, width / 2f, margin + unit * 1.6f, color = if (t.crashed) warnColor else hudColor, size = baseText * 1.3f)

        menuItems.clear()
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (!t.crashed) items += "Resume" to { FlightSession.paused = false }
        for (s in StartPoint.entries) items += s.label to { applyStart(s) }
        items += (if (touchStick) "Controls: touch stick (tap for tilt)" else "Controls: tilt (tap for touch stick)") to {
            touchStick = !touchStick
            prefs.edit().putBoolean("touchStick", touchStick).apply()
        }
        items += (if (invertPitch) "Pitch: inverted (tap for normal)" else "Pitch: normal (tap to invert)") to {
            invertPitch = !invertPitch
            prefs.edit().putBoolean("invertPitch", invertPitch).apply()
        }
        items += "Centre the tilt here" to { tilt.calibrate() }

        val colW = min(width * 0.42f, unit * 26f)
        val rowH = unit * 1.75f
        val gap = unit * 0.35f
        val cols = 2
        val rows = (items.size + 1) / 2
        val totalW = colW * cols + gap
        val left = (width - totalW) / 2
        var top = margin + unit * 3f
        for ((i, item) in items.withIndex()) {
            val c = i / rows
            val r = i % rows
            val x = left + c * (colW + gap)
            val y = top + r * (rowH + gap)
            val rect = RectF(x, y, x + colW, y + rowH)
            menuItems += MenuItem(item.first, rect, item.second)
            fill.color = Color.argb(170, 30, 50, 70)
            canvas.drawRoundRect(rect, unit * 0.4f, unit * 0.4f, fill)
            line.color = hudColor
            canvas.drawRoundRect(rect, unit * 0.4f, unit * 0.4f, line)
            label(canvas, item.first, rect.centerX(), rect.centerY() + unit * 0.3f, size = baseText * 0.85f)
        }
        top += rows * (rowH + gap) + unit
        label(
            canvas,
            "Tilt like a steering wheel to roll; tip the top edge away to dive. Back again to quit.",
            width / 2f, min(top, height - unit * 2.2f), size = baseText * 0.7f,
        )
        label(
            canvas,
            "${FlightSession.sim.spec.name} · version ${jetsim.app.BuildConfig.VERSION_NAME}",
            width / 2f, height - margin, size = baseText * 0.7f,
        )
    }
}
