package jetsim.app

import android.content.SharedPreferences
import jetsim.physics.Airport
import jetsim.physics.Route
import jetsim.physics.TrafficMode
import jetsim.physics.Weather
import jetsim.physics.WeatherKind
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
    /** The time the flight is at, in hours: 13.5 is half past one. It stands still while you fly. */
    val hour: Double = TimeOfDay.MIDDAY.hour,
    val weather: Weather = WeatherKind.FAIR.weather,
    val units: Units = Units.IMPERIAL,
    val showFrameRate: Boolean = false,
    /** Marks the runway on the HUD, with its distance and which way to turn. */
    val showAirport: Boolean = true,
    /** The pitch ladder and flight path over the view from behind; the cockpit's head-up display always has them. */
    val outsideSymbols: Boolean = false,
    val checkForUpdates: Boolean = true,
    /** Other aircraft in the sky, and where. */
    val traffic: TrafficMode = TrafficMode.OFF,
    /** One thing goes wrong on every flight, and which isn't said beforehand ([jetsim.physics.Surprise]). */
    val surpriseFailure: Boolean = false,
    /** Where flights take off, and the airport to land at. */
    val takeOffFrom: Airport = Airport.HOME,
    val landAt: Airport = Airport.HOME,
    /** The aircraft flown last ([jetsim.physics.AircraftSpec.id]); an unknown id means the fighter. */
    val aircraft: String = "asf",
) {
    val route get() = Route(takeOffFrom, landAt)

    fun save(prefs: SharedPreferences) {
        prefs.edit()
            // The first two keys predate this class; they keep their names so nothing is lost.
            .putBoolean("touchStick", touchStick)
            .putBoolean("invertPitch", invertPitch)
            .putString("tiltSensitivity", tiltSensitivity.name)
            .putString("graphics", graphics.name)
            .putFloat("hour", hour.toFloat())
            .putFloat("weather.cover", weather.cover.toFloat())
            .putFloat("weather.baseM", weather.baseM.toFloat())
            .putFloat("weather.rain", weather.rain.toFloat())
            .putBoolean("weather.thunder", weather.thunder)
            .putFloat("weather.windKt", weather.windKt.toFloat())
            .putFloat("weather.windFromDeg", weather.windFromDeg.toFloat())
            .putFloat("weather.turbulence", weather.turbulence.toFloat())
            .putString("units", units.name)
            .putBoolean("showFrameRate", showFrameRate)
            .putBoolean("showAirport", showAirport)
            .putBoolean("outsideSymbols", outsideSymbols)
            .putBoolean("checkForUpdates", checkForUpdates)
            .putString("traffic", traffic.name)
            .putBoolean("surpriseFailure", surpriseFailure)
            .putString("takeOffFrom", takeOffFrom.name)
            .putString("landAt", landAt.name)
            .putString("aircraft", aircraft)
            .apply()
    }

    companion object {
        const val MAX_WIND_KT = 40.0
        const val MIN_BASE_M = 300.0
        const val MAX_BASE_M = 4600.0

        /** A saved number, kept within its limits. Saved as a float, so it is rounded back to what was set. */
        private fun SharedPreferences.number(key: String, default: Double, least: Double, most: Double): Double =
            (Math.round(getFloat(key, default.toFloat()) * 1000.0) / 1000.0).coerceIn(least, most)

        fun load(prefs: SharedPreferences): Settings {
            val d = Settings()
            return Settings(
                touchStick = prefs.getBoolean("touchStick", d.touchStick),
                invertPitch = prefs.getBoolean("invertPitch", d.invertPitch),
                tiltSensitivity = enumOr(prefs.getString("tiltSensitivity", null), d.tiltSensitivity),
                graphics = enumOr(prefs.getString("graphics", null), d.graphics),
                // Up to 0.1.44 there was a time of day by name.
                hour = prefs.number("hour", enumOr(prefs.getString("timeOfDay", null), TimeOfDay.MIDDAY).hour, TimeOfDay.FIRST, TimeOfDay.LAST),
                weather = Weather(
                    cover = prefs.number("weather.cover", d.weather.cover, 0.0, 1.0),
                    baseM = prefs.number("weather.baseM", d.weather.baseM, MIN_BASE_M, MAX_BASE_M),
                    rain = prefs.number("weather.rain", d.weather.rain, 0.0, 1.0),
                    thunder = prefs.getBoolean("weather.thunder", d.weather.thunder),
                    windKt = prefs.number("weather.windKt", d.weather.windKt, 0.0, MAX_WIND_KT),
                    windFromDeg = prefs.number("weather.windFromDeg", d.weather.windFromDeg, 0.0, 360.0),
                    turbulence = prefs.number("weather.turbulence", d.weather.turbulence, 0.0, 1.0),
                ),
                units = enumOr(prefs.getString("units", null), d.units),
                showFrameRate = prefs.getBoolean("showFrameRate", d.showFrameRate),
                showAirport = prefs.getBoolean("showAirport", d.showAirport),
                outsideSymbols = prefs.getBoolean("outsideSymbols", d.outsideSymbols),
                checkForUpdates = prefs.getBoolean("checkForUpdates", d.checkForUpdates),
                traffic = enumOr(prefs.getString("traffic", null), d.traffic),
                surpriseFailure = prefs.getBoolean("surpriseFailure", d.surpriseFailure),
                takeOffFrom = enumOr(prefs.getString("takeOffFrom", null), d.takeOffFrom),
                landAt = enumOr(prefs.getString("landAt", null), d.landAt),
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
