package fr.borne.launcher.nav

import fr.borne.launcher.sys.Geo
import org.json.JSONObject

enum class Kind { DEPART, TURN, FORK, MERGE, RAMP, EXIT, ROUNDABOUT, ARRIVE }

/**
 * Une manœuvre à annoncer. [turn] : angle en degrés, négatif à gauche, 180 pour un demi-tour.
 * [along] : distance depuis le départ, en mètres.
 */
class Maneuver(
    val kind: Kind,
    val turn: Int,
    val exit: Int,
    val name: String,
    val ref: String?,
    val toward: String?,
    val exitRef: String?,
    val endOfRoad: Boolean,
    val along: Double,
    val index: Int,
)

class Route(
    val lats: DoubleArray,
    val lons: DoubleArray,
    val maneuvers: List<Maneuver>,
    val duration: Double,
    /** Distance et durée restantes à l'entrée de chaque étape brute, pour estimer l'arrivée. */
    private val legStart: DoubleArray,
    private val legSeconds: DoubleArray,
) {
    val size get() = lats.size
    val mx = DoubleArray(size) { Geo.mx(lons[it]) }
    val my = DoubleArray(size) { Geo.my(lats[it]) }

    /** Distance cumulée à chaque point. */
    val along = DoubleArray(size).also { d ->
        for (i in 1 until size) d[i] = d[i - 1] + Geo.distance(lats[i - 1], lons[i - 1], lats[i], lons[i])
    }
    val length get() = along[size - 1]

    fun secondsFrom(at: Double): Double {
        var left = 0.0
        for (i in legStart.indices) {
            val end = if (i + 1 < legStart.size) legStart[i + 1] else length
            if (at >= end) continue
            val part = if (at <= legStart[i] || end <= legStart[i]) 1.0 else (end - at) / (end - legStart[i])
            left += legSeconds[i] * part
        }
        return left
    }

    /** Point situé à [at] mètres du départ. */
    fun pointAt(at: Double): Triple<Double, Double, Double> {
        var i = along.binarySearch(at.coerceIn(0.0, length))
        if (i < 0) i = -i - 2
        i = i.coerceIn(0, size - 2)
        val span = along[i + 1] - along[i]
        val t = if (span <= 0) 0.0 else ((at - along[i]) / span).coerceIn(0.0, 1.0)
        return Triple(
            lats[i] + (lats[i + 1] - lats[i]) * t,
            lons[i] + (lons[i + 1] - lons[i]) * t,
            Geo.bearing(lats[i], lons[i], lats[i + 1], lons[i + 1]),
        )
    }

    companion object {
        /** Lit une réponse au format OSRM, que Valhalla sait aussi produire. */
        fun parse(json: JSONObject): Route? {
            if (json.optString("code") != "Ok") return null
            val route = json.getJSONArray("routes").optJSONObject(0) ?: return null
            val lats = ArrayList<Double>()
            val lons = ArrayList<Double>()
            val raw = ArrayList<Step>()
            val legs = route.getJSONArray("legs")
            for (l in 0 until legs.length()) {
                val steps = legs.getJSONObject(l).getJSONArray("steps")
                for (s in 0 until steps.length()) {
                    val step = steps.getJSONObject(s)
                    val points = polyline6(step.getString("geometry"))
                    var from = 0
                    if (lats.isNotEmpty() && points.isNotEmpty() &&
                        lats.last() == points[0].first && lons.last() == points[0].second
                    ) from = 1
                    val index = (lats.size - from).coerceAtLeast(0)
                    for (i in from until points.size) { lats.add(points[i].first); lons.add(points[i].second) }
                    raw.add(Step(step, index))
                }
            }
            if (lats.size < 2) return null
            val la = lats.toDoubleArray()
            val lo = lons.toDoubleArray()
            val along = DoubleArray(la.size)
            for (i in 1 until la.size) along[i] = along[i - 1] + Geo.distance(la[i - 1], lo[i - 1], la[i], lo[i])
            return Route(
                la, lo, maneuvers(raw, along), route.getDouble("duration"),
                DoubleArray(raw.size) { along[raw[it].index.coerceAtMost(la.size - 1)] },
                DoubleArray(raw.size) { raw[it].duration },
            )
        }

        fun polyline6(text: String): List<Pair<Double, Double>> {
            val out = ArrayList<Pair<Double, Double>>(text.length / 4)
            var i = 0
            var lat = 0L
            var lon = 0L
            fun next(): Long {
                var shift = 0
                var result = 0L
                while (i < text.length) {
                    val b = text[i++].code - 63
                    result = result or ((b and 0x1F).toLong() shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            }
            while (i < text.length) {
                lat += next()
                lon += next()
                out.add(lat / 1e6 to lon / 1e6)
            }
            return out
        }

        private class Step(json: JSONObject, val index: Int) {
            private val maneuver = json.getJSONObject("maneuver")
            val type: String = maneuver.optString("type")
            val modifier: String = maneuver.optString("modifier")
            val exit = maneuver.optInt("exit", 0)
            val before = maneuver.optDouble("bearing_before", 0.0)
            val after = maneuver.optDouble("bearing_after", 0.0)
            val duration = json.optDouble("duration", 0.0)
            val name = json.optString("name").trim()
            val ref = first(json.optString("ref"))
            val exits = first(json.optString("exits"))
            val toward = toward(json.optString("destinations"))

            private fun first(v: String) = v.substringBefore(';').trim().ifEmpty { null }

            /** « A 86: Versailles, Vélizy » devient « Versailles, Vélizy » ; deux noms suffisent. */
            private fun toward(v: String): String? {
                if (v.isBlank()) return null
                val cities = v.substringAfter(": ", v).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                return cities.take(2).joinToString(", ").ifEmpty { null }
            }
        }

        private fun angle(modifier: String) = when (modifier) {
            "uturn" -> 180
            "sharp right" -> 135
            "right" -> 90
            "slight right" -> 40
            "slight left" -> -40
            "left" -> -90
            "sharp left" -> -135
            else -> 0
        }

        private fun maneuvers(raw: List<Step>, along: DoubleArray): List<Maneuver> {
            val out = ArrayList<Maneuver>()
            raw.forEachIndexed { i, s ->
                val turn = angle(s.modifier)
                val kind = when (s.type) {
                    "depart" -> Kind.DEPART
                    "arrive" -> Kind.ARRIVE
                    "roundabout", "rotary" -> Kind.ROUNDABOUT
                    "roundabout turn", "turn", "end of road", "continue" -> if (turn == 0) return@forEachIndexed else Kind.TURN
                    "fork" -> Kind.FORK
                    "merge" -> Kind.MERGE
                    "on ramp" -> Kind.RAMP
                    "off ramp" -> Kind.EXIT
                    // Un simple changement de nom, un avis : rien à faire pour le conducteur.
                    else -> return@forEachIndexed
                }
                var angle = turn
                var next = s
                if (kind == Kind.ROUNDABOUT) {
                    // Le cap de sortie est porté par l'étape suivante, quand le service la fournit.
                    val exit = raw.getOrNull(i + 1)?.takeIf { it.type.startsWith("exit ro") }
                    val outBearing = exit?.after ?: s.after
                    angle = Geo.norm180(outBearing - s.before).toInt()
                    if (exit != null) next = exit
                }
                val index = s.index.coerceAtMost(along.size - 1)
                out.add(
                    Maneuver(
                        kind, angle, s.exit,
                        next.name.ifEmpty { s.name }, next.ref ?: s.ref, next.toward ?: s.toward, s.exits,
                        s.type == "end of road", along[index], index,
                    ),
                )
            }
            return out
        }
    }
}
