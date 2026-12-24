package fr.borne.launcher.nav

import android.util.Log
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.HttpError
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.Prefs
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Calcul d'itinéraire par des services libres fondés sur OpenStreetMap, réservés à un usage personnel. */
object Router {
    private val OSRM = listOf(
        "https://router.project-osrm.org",
        "https://routing.openstreetmap.de/routed-car",
    )
    private const val VALHALLA = "https://valhalla1.openstreetmap.de/route"

    /** [bearing] : cap actuel si l'on roule, pour ne pas proposer un départ à contresens. */
    @Throws(IOException::class)
    fun route(from: LatLon, bearing: Double?, to: LatLon): Route {
        var failure = IOException("Aucun itinéraire")
        for (attempt in attempts(from, bearing, to)) {
            try {
                Route.parse(JSONObject(String(Http.get(attempt, 15_000))))?.let { return it }
            } catch (e: HttpError) {
                failure = e // 400 : point introuvable avec ce cap, ou service en maintenance
            } catch (e: IOException) {
                failure = e
            } catch (e: JSONException) {
                failure = IOException(e)
            }
            Log.w("Borne", "${URL(attempt).host} : $failure")
        }
        throw failure
    }

    private fun attempts(from: LatLon, bearing: Double?, to: LatLon): List<String> = buildList {
        // Seul Valhalla sait éviter les péages et les autoroutes.
        if (Prefs.avoidTolls || Prefs.avoidMotorways) add(valhalla(from, bearing, to))
        if (bearing != null) add(osrm(OSRM[0], from, bearing, to))
        OSRM.forEach { add(osrm(it, from, null, to)) }
        if (!Prefs.avoidTolls && !Prefs.avoidMotorways) add(valhalla(from, bearing, to))
    }

    private fun osrm(base: String, from: LatLon, bearing: Double?, to: LatLon): String {
        val heading = bearing?.let { "&bearings=${it.toInt() % 360},50;" }.orEmpty()
        return "$base/route/v1/driving/${f(from.lon)},${f(from.lat)};${f(to.lon)},${f(to.lat)}" +
            "?overview=false&geometries=polyline6&steps=true$heading"
    }

    private fun valhalla(from: LatLon, bearing: Double?, to: LatLon): String {
        val start = JSONObject().put("lat", from.lat).put("lon", from.lon)
        if (bearing != null) start.put("heading", bearing.toInt()).put("heading_tolerance", 60)
        val options = JSONObject()
        if (Prefs.avoidTolls) options.put("use_tolls", 0)
        if (Prefs.avoidMotorways) options.put("use_highways", 0)
        val query = JSONObject()
            .put("locations", JSONArray().put(start).put(JSONObject().put("lat", to.lat).put("lon", to.lon)))
            .put("costing", "auto")
            .put("costing_options", JSONObject().put("auto", options))
            .put("format", "osrm")
            .put("language", "fr-FR")
        return "$VALHALLA?json=" + URLEncoder.encode(query.toString(), "UTF-8")
    }

    private fun f(v: Double) = String.format(Locale.US, "%.6f", v)
}
