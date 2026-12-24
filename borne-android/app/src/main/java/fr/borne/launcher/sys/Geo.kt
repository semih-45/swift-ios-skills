package fr.borne.launcher.sys

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

const val EARTH_RADIUS = 6_371_008.8
const val EARTH_CIRCUMFERENCE = 40_075_016.686

data class LatLon(val lat: Double, val lon: Double)

object Geo {
    /** Mercator normalisé : le monde entier tient dans [0, 1] x [0, 1]. */
    fun mx(lon: Double) = (lon + 180.0) / 360.0

    fun my(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
        return (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0
    }

    fun lon(mx: Double) = mx * 360.0 - 180.0
    fun lat(my: Double) = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * my))))

    /** Mètres au sol pour une unité Mercator à cette latitude. */
    fun metersPerUnit(lat: Double) = EARTH_CIRCUMFERENCE * cos(Math.toRadians(lat))

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Cap de 1 vers 2, en degrés, 0 = nord. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dLon)
        return norm360(Math.toDegrees(atan2(y, x)))
    }

    fun norm360(deg: Double) = ((deg % 360.0) + 360.0) % 360.0

    /** Ramène un angle dans ]-180, 180]. */
    fun norm180(deg: Double): Double {
        val d = norm360(deg)
        return if (d > 180.0) d - 360.0 else d
    }

    fun angleGap(a: Double, b: Double) = abs(norm180(a - b))
}
