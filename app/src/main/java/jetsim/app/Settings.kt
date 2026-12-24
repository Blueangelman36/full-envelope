package jetsim.app

import android.content.SharedPreferences
import jetsim.physics.TrafficMode
import jetsim.render.TimeOfDay

/** How much the phone draws. Lower settings draw the 3D picture at a lower resolution. */
enum class Graphics(val label: String, val renderScale: Float) {
    HIGH("High", 1f),
    MEDIUM("Medium", 0.8f),
    LOW("Low (faster)", 0.6f),
}

enum class Units(val label: String) {
    IMPERIAL("knots, feet"),
    METRIC("km/h, metres"),
}

/** How far the phone must be tilted for full stick: smaller angles are more sensitive. */
enum class TiltSensitivity(val label: String, val rollFullDeg: Double, val pitchFullDeg: Double) {
    LOW("low", 45.0, 32.0),
    NORMAL("normal", 35.0, 25.0),
    HIGH("high", 26.0, 19.0),
}

/**
 * Everything the user sets on the Settings page, kept between launches. Immutable and
 * replaced whole, so the GL thread always reads a consistent copy from [FlightSession].
 */
data class Settings(
    val touchStick: Boolean = false,
    val invertPitch: Boolean = false,
    val tiltSensitivity: TiltSensitivity = TiltSensitivity.NORMAL,
    val graphics: Graphics = Graphics.HIGH,
    val timeOfDay: TimeOfDay = TimeOfDay.MIDDAY,
    val units: Units = Units.IMPERIAL,
    val showFrameRate: Boolean = false,
    /** Marks the runway on the HUD, with its distance and which way to turn. */
    val showAirport: Boolean = true,
    /** The pitch ladder and flight path over the view from behind; the cockpit's head-up display always has them. */
    val outsideSymbols: Boolean = false,
    val checkForUpdates: Boolean = true,
    /** Other aircraft in the sky, and where. */
    val traffic: TrafficMode = TrafficMode.OFF,
    /** The aircraft flown last ([jetsim.physics.AircraftSpec.id]); an unknown id means the fighter. */
    val aircraft: String = "asf",
) {
    fun save(prefs: SharedPreferences) {
        prefs.edit()
            // The first two keys predate this class; they keep their names so nothing is lost.
            .putBoolean("touchStick", touchStick)
            .putBoolean("invertPitch", invertPitch)
            .putString("tiltSensitivity", tiltSensitivity.name)
            .putString("graphics", graphics.name)
            .putString("timeOfDay", timeOfDay.name)
            .putString("units", units.name)
            .putBoolean("showFrameRate", showFrameRate)
            .putBoolean("showAirport", showAirport)
            .putBoolean("outsideSymbols", outsideSymbols)
            .putBoolean("checkForUpdates", checkForUpdates)
            .putString("traffic", traffic.name)
            .putString("aircraft", aircraft)
            .apply()
    }

    companion object {
        fun load(prefs: SharedPreferences): Settings {
            val d = Settings()
            return Settings(
                touchStick = prefs.getBoolean("touchStick", d.touchStick),
                invertPitch = prefs.getBoolean("invertPitch", d.invertPitch),
                tiltSensitivity = enumOr(prefs.getString("tiltSensitivity", null), d.tiltSensitivity),
                graphics = enumOr(prefs.getString("graphics", null), d.graphics),
                timeOfDay = enumOr(prefs.getString("timeOfDay", null), d.timeOfDay),
                units = enumOr(prefs.getString("units", null), d.units),
                showFrameRate = prefs.getBoolean("showFrameRate", d.showFrameRate),
                showAirport = prefs.getBoolean("showAirport", d.showAirport),
                outsideSymbols = prefs.getBoolean("outsideSymbols", d.outsideSymbols),
                checkForUpdates = prefs.getBoolean("checkForUpdates", d.checkForUpdates),
                traffic = enumOr(prefs.getString("traffic", null), d.traffic),
                aircraft = prefs.getString("aircraft", null) ?: d.aircraft,
            )
        }

        /** A saved name from an older or newer version that no longer exists falls back to the default. */
        private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}

/** The next value in the enum's list, wrapping round: what tapping a setting does. */
inline fun <reified E : Enum<E>> E.next(): E = enumValues<E>().let { it[(ordinal + 1) % it.size] }
