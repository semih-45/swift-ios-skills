package fr.borne.launcher.nav

import fr.borne.launcher.sys.EARTH_RADIUS
import fr.borne.launcher.sys.Geo
import kotlin.math.cos
import kotlin.math.hypot

/** Où l'on en est sur l'itinéraire. */
class Progress(
    val along: Double,
    val remaining: Double,
    val seconds: Double,
    val next: Maneuver?,
    val toNext: Double,
    val then: Maneuver?,
    val lat: Double,
    val lon: Double,
    val bearing: Double,
    val offset: Double,
    val offRoute: Boolean,
    val arrived: Boolean,
)

/** Recale chaque position GPS sur le tracé et détecte les sorties d'itinéraire. */
class Follower(val route: Route) {
    private var along = 0.0
    private var segment = 0
    private var astray = 0
    private var backwards = 0

    fun update(lat: Double, lon: Double, speed: Double, bearing: Double?, accuracy: Double): Progress {
        // On cherche d'abord près de la dernière position : un tracé peut se croiser lui-même.
        val ahead = 250 + speed * 12
        var hit = nearest(lat, lon, along - 60, along + ahead)
        val tolerance = maxOf(35.0, accuracy * 1.3).coerceAtMost(90.0)
        if (hit.offset > tolerance) {
            val elsewhere = nearest(lat, lon, along - 100, Double.MAX_VALUE)
            if (elsewhere.offset < 25) hit = elsewhere
        }
        val course = Geo.bearing(
            route.lats[hit.segment], route.lons[hit.segment],
            route.lats[hit.segment + 1], route.lons[hit.segment + 1],
        )
        val moving = speed > 2.0
        astray = if (hit.offset > tolerance) (if (moving) astray + 1 else astray) else 0
        backwards = if (moving && bearing != null && Geo.angleGap(bearing, course) > 125) backwards + 1 else 0
        if (hit.offset <= tolerance) {
            along = hit.along
            segment = hit.segment
        }

        val remaining = (route.length - along).coerceAtLeast(0.0)
        val nextIndex = route.maneuvers.indexOfFirst { it.kind != Kind.DEPART && it.along > along + 4 }
        val next = route.maneuvers.getOrNull(nextIndex) ?: route.maneuvers.lastOrNull()
        val then = if (nextIndex >= 0) route.maneuvers.getOrNull(nextIndex + 1) else null
        val direct = Geo.distance(lat, lon, route.lats.last(), route.lons.last())
        return Progress(
            along, remaining, route.secondsFrom(along), next,
            ((next?.along ?: route.length) - along).coerceAtLeast(0.0), then,
            hit.lat, hit.lon, course, hit.offset,
            offRoute = astray >= 3 || backwards >= 5,
            arrived = remaining < 28 || (remaining < 120 && direct < 28),
        )
    }

    private class Hit(val segment: Int, val along: Double, val offset: Double, val lat: Double, val lon: Double)

    private fun nearest(lat: Double, lon: Double, from: Double, to: Double): Hit {
        val metersLat = Math.toRadians(1.0) * EARTH_RADIUS
        val metersLon = metersLat * cos(Math.toRadians(lat))
        var best = Hit(segment.coerceAtMost(route.size - 2), along, Double.MAX_VALUE, lat, lon)
        var start = route.along.binarySearch(from.coerceAtLeast(0.0))
        if (start < 0) start = (-start - 2).coerceAtLeast(0)
        for (i in start until route.size - 1) {
            if (route.along[i] > to) break
            val ax = (route.lons[i] - lon) * metersLon
            val ay = (route.lats[i] - lat) * metersLat
            val dx = (route.lons[i + 1] - route.lons[i]) * metersLon
            val dy = (route.lats[i + 1] - route.lats[i]) * metersLat
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val offset = hypot(ax + dx * t, ay + dy * t)
            if (offset < best.offset) {
                best = Hit(
                    i, route.along[i] + (route.along[i + 1] - route.along[i]) * t, offset,
                    route.lats[i] + (route.lats[i + 1] - route.lats[i]) * t,
                    route.lons[i] + (route.lons[i + 1] - route.lons[i]) * t,
                )
            }
        }
        return best
    }
}
