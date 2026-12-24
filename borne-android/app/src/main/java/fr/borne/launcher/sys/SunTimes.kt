package fr.borne.launcher.sys

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Jour ou nuit d'après la hauteur du soleil, sans réseau. */
object SunTimes {
    // Le soleil disparaît à -0,83° ; on bascule au début de la pénombre, quand on allume les feux.
    private const val SWITCH_ELEVATION = -3.0

    fun isNight(now: Long, lat: Double?, lon: Double?): Boolean {
        if (lat == null || lon == null) {
            val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
            return hour < 7 || hour >= 20
        }
        return elevation(now, lat, lon) < SWITCH_ELEVATION
    }

    /** Hauteur du soleil en degrés (formules simplifiées de la NOAA, précision d'environ 0,5°). */
    fun elevation(now: Long, lat: Double, lon: Double): Double {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }
        val hour = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0
        val g = 2 * PI / 365.0 * (c.get(Calendar.DAY_OF_YEAR) - 1 + (hour - 12) / 24)
        val equationOfTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) -
            0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val declination = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) +
            0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val solarMinutes = hour * 60 + equationOfTime + 4 * lon
        val hourAngle = Math.toRadians(solarMinutes / 4 - 180)
        val phi = Math.toRadians(lat)
        val sinElevation = sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)
        return Math.toDegrees(asin(sinElevation.coerceIn(-1.0, 1.0)))
    }
}
