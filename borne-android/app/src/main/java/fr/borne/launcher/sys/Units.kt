package fr.borne.launcher.sys

import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/** Mise en forme des distances, vitesses et durées, à la française. */
object Units {
    private const val MILE = 1609.344

    fun speed(metersPerSecond: Double): Int =
        (metersPerSecond * if (Prefs.miles) 3600 / MILE else 3.6).roundToInt()

    val speedUnit get() = if (Prefs.miles) "mph" else "km/h"

    /** Valeur et unité séparées : « 1,2 » et « km ». */
    fun distance(meters: Double, miles: Boolean = Prefs.miles): Pair<String, String> {
        val m = meters.coerceAtLeast(0.0)
        if (miles) {
            val mi = m / MILE
            return if (mi < 0.19) "${roundTo(m * 3.28084, 50)}" to "ft"
            else (if (mi < 10) comma(mi) else "${mi.roundToInt()}") to "mi"
        }
        return when {
            m < 975 -> "${if (m < 100) roundTo(m, 10) else roundTo(m, 50)}" to "m"
            m < 9950 -> comma(m / 1000) to "km"
            else -> "${(m / 1000).roundToInt()}" to "km"
        }
    }

    fun distanceText(meters: Double) = distance(meters).let { "${it.first} ${it.second}" }

    /** Ce que la voix dit : « 300 mètres », « 1 kilomètre et demi ». */
    fun spokenDistance(meters: Double): String {
        if (Prefs.miles) {
            val mi = meters / MILE
            return when {
                mi < 0.19 -> "${roundTo(meters * 3.28084, 50)} pieds"
                mi < 0.3 -> "un quart de mile"
                mi < 0.7 -> "un demi-mile"
                mi < 1.25 -> "un mile"
                else -> "${mi.roundToInt()} miles"
            }
        }
        return when {
            meters < 100 -> "${roundTo(meters, 10)} mètres"
            meters < 950 -> "${roundTo(meters, 50)} mètres"
            meters < 1250 -> "un kilomètre"
            meters < 1750 -> "un kilomètre et demi"
            else -> "${(meters / 1000).roundToInt()} kilomètres"
        }
    }

    fun duration(seconds: Double): String {
        val min = (seconds / 60).roundToInt().coerceAtLeast(1)
        return if (min < 60) "$min min" else "${min / 60} h ${two(min % 60)}"
    }

    fun clock(time: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = time }
        return "${two(c.get(Calendar.HOUR_OF_DAY))}:${two(c.get(Calendar.MINUTE))}"
    }

    fun track(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "${s / 3600}:${two((s / 60 % 60).toInt())}:${two((s % 60).toInt())}"
        else "${s / 60}:${two((s % 60).toInt())}"
    }

    private fun comma(v: Double) = String.format(Locale.FRANCE, "%.1f", v)
    private fun two(v: Int) = if (v < 10) "0$v" else "$v"
    private fun roundTo(v: Double, step: Int) = ((v / step).roundToInt() * step).coerceAtLeast(step)
}
