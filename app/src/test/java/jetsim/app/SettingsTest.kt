package jetsim.app

import android.content.SharedPreferences
import jetsim.physics.Airport
import jetsim.physics.Weather
import jetsim.physics.WeatherKind
import jetsim.render.TimeOfDay
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

/** What the phone remembers: the weather and the hour, and settings from older versions. */
class SettingsTest {
    /** Preferences kept in a map. */
    private fun prefs(kept: MutableMap<String, Any?>): SharedPreferences {
        val loader = javaClass.classLoader
        val editor = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { self, m, a ->
            if (m.name.startsWith("put")) { kept[a[0] as String] = a[1]; self } else null
        }
        return Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            when {
                m.name == "edit" -> editor
                m.name.startsWith("get") -> if (kept.containsKey(a[0])) kept[a[0]] else a[1]
                else -> null
            }
        } as SharedPreferences
    }

    @Test
    fun whatIsSavedComesBack() {
        for (kind in WeatherKind.entries) {
            val kept = HashMap<String, Any?>()
            val s = Settings(hour = 17.5, weather = kind.weather, surpriseFailure = true, takeOffFrom = Airport.LAKE, landAt = Airport.STRIP)
            s.save(prefs(kept))
            val back = Settings.load(prefs(kept))
            assertEquals(s, back)
            assertEquals("the menu no longer knows it", kind, WeatherKind.of(back.weather))
        }
    }

    @Test
    fun anUpdateKeepsTheTimeOfDay() {
        for (t in TimeOfDay.entries) assertEquals(t.hour, Settings.load(prefs(hashMapOf("timeOfDay" to t.name))).hour, 0.0)
        assertEquals(TimeOfDay.MIDDAY.hour, Settings.load(prefs(HashMap())).hour, 0.0)
        assertEquals(WeatherKind.FAIR.weather, Settings.load(prefs(HashMap())).weather)
    }

    @Test
    fun nonsenseIsBroughtWithinLimits() {
        val s = Settings.load(prefs(hashMapOf("hour" to -3f, "weather.windKt" to 900f, "weather.baseM" to -5f, "weather.cover" to 2f)))
        assertEquals(TimeOfDay.FIRST, s.hour, 0.0)
        assertEquals(Weather(cover = 1.0, baseM = Settings.MIN_BASE_M, windKt = Settings.MAX_WIND_KT, turbulence = 0.1), s.weather)
    }
}
