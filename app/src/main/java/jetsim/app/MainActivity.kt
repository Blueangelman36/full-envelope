package jetsim.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.hardware.SensorManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import jetsim.physics.Aircraft
import jetsim.physics.Airport
import jetsim.physics.FlightSim
import jetsim.render.SceneRenderer
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MainActivity : Activity(), HudHost {
    private lateinit var glView: GLSurfaceView
    private lateinit var hud: HudView
    private lateinit var tilt: TiltInput
    /** The surface size last asked for; (0, 0) means "the view's own size". */
    private var appliedSurface = Pair(0, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        FlightSession.settings = Settings.load(prefs)
        // On a cold start (nothing flown yet, the GL thread not yet running), begin in the
        // aircraft flown last time, at the airport chosen last.
        val last = Aircraft.byId(FlightSession.settings.aircraft)
        if (FlightSession.resetCount == 0 && FlightSession.telemetry.timeS == 0.0 && (FlightSession.sim.spec.id != last.id || FlightSession.settings.takeOffFrom != Airport.HOME)) {
            FlightSession.sim = FlightSim(last).also { it.route = FlightSession.settings.route; it.reset(last.starts.first()) }
            FlightSession.telemetry = FlightSession.sim.telemetry()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        tilt = TiltInput(getSystemService(Context.SENSOR_SERVICE) as SensorManager) { displayRotation() }

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(MultisampleConfigChooser())
            preserveEGLContextOnPause = true
            setRenderer(SceneRenderer())
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        // Lower graphics settings draw the 3D picture into a smaller surface, which the
        // system scales up to the screen; the HUD, a separate view, stays sharp.
        glView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> glView.post { applyGraphics() } }
        hud = HudView(this, tilt, prefs, this)

        setContentView(FrameLayout(this).apply {
            addView(glView)
            addView(hud)
        })

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { hud.onBack() }
        }

        if (FlightSession.settings.checkForUpdates) checkForUpdates() else FlightSession.update = UpdateStatus.Off
    }

    // ---- HudHost: what the HUD's menu asks of the activity -----------------------------

    override fun exit() = finish()

    override fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            FlightSession.update = UpdateStatus.Unavailable("No app on this phone opens web links. Download it from: $url")
        }
    }

    override fun settingsChanged() = applyGraphics()

    override fun checkForUpdates() {
        FlightSession.update = UpdateStatus.Checking
        thread(isDaemon = true, name = "update-check") {
            FlightSession.update = UpdateCheck.check(BuildConfig.RELEASES_API, BuildConfig.VERSION_CODE, BuildConfig.APK_NAME)
        }
    }

    private fun applyGraphics() {
        val w = glView.width
        val h = glView.height
        if (w == 0 || h == 0) return
        val scale = FlightSession.settings.graphics.renderScale
        val size = if (scale >= 1f) Pair(0, 0) else Pair((w * scale).roundToInt(), (h * scale).roundToInt())
        if (size == appliedSurface) return
        appliedSurface = size
        if (scale >= 1f) glView.holder.setSizeFromLayout() else glView.holder.setFixedSize(size.first, size.second)
    }

    @Deprecated("Used only before Android 13; newer versions use the OnBackInvokedCallback.")
    override fun onBackPressed() {
        hud.onBack()
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= 30) display?.rotation ?: 0 else windowManager.defaultDisplay.rotation

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        glView.onResume()
        tilt.start()
    }

    override fun onPause() {
        // Pause the flight: coming back to an aircraft that flew itself into the ground is no fun.
        hud.pause()
        tilt.stop()
        glView.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }
}

/**
 * 4x anti-aliasing and an 8-bit stencil buffer where the GPU offers them (the terrain and
 * the aircraft's shadow use the stencil); less where it doesn't.
 */
private class MultisampleConfigChooser : GLSurfaceView.EGLConfigChooser {
    private val esThreeBit = 0x40 // EGL_OPENGL_ES3_BIT_KHR

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val attempts = listOf(
            intArrayOf(EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, 4, EGL10.EGL_DEPTH_SIZE, 24, EGL10.EGL_STENCIL_SIZE, 8),
            intArrayOf(EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, 4, EGL10.EGL_DEPTH_SIZE, 24),
            intArrayOf(EGL10.EGL_DEPTH_SIZE, 24, EGL10.EGL_STENCIL_SIZE, 8),
            intArrayOf(EGL10.EGL_DEPTH_SIZE, 24),
            intArrayOf(EGL10.EGL_DEPTH_SIZE, 16),
        )
        for (extra in attempts) {
            val attribs = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_RENDERABLE_TYPE, esThreeBit,
            ) + extra + intArrayOf(EGL10.EGL_NONE)
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (egl.eglChooseConfig(display, attribs, configs, 1, count) && count[0] > 0) {
                return configs[0]!!
            }
        }
        throw IllegalStateException("No OpenGL ES 3 configuration on this device")
    }
}
