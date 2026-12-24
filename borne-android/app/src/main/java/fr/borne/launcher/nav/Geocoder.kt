package fr.borne.launcher.nav

import fr.borne.launcher.sys.Geo
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.Place
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/**
 * Recherche d'adresses. La Base Adresse Nationale connaît chaque numéro de rue français ;
 * OpenStreetMap apporte les lieux (gare, magasin, hôtel) et le reste du monde.
 */
object Geocoder {
    private const val BAN = "https://data.geopf.fr/geocodage"
    private const val OSM = "https://nominatim.openstreetmap.org"

    private class Hit(val place: Place, val sure: Boolean)

    /** @throws IOException si aucun des deux services ne répond. */
    fun search(query: String, near: LatLon?): List<Place> {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val addresses = pool.submit(Callable { ban(query, near) })
            val places = pool.submit(Callable { osm(query, near) })
            var failures = 0
            val a = try { addresses.get() } catch (_: ExecutionException) { failures++; emptyList() }
            val b = try { places.get() } catch (_: ExecutionException) { failures++; emptyList() }
            if (failures == 2) throw IOException("Recherche injoignable")
            return merge(a, b, near)
        } finally {
            pool.shutdown()
        }
    }

    /** Propositions pendant la frappe. Seul le service français accepte des demandes aussi rapprochées. */
    fun suggest(query: String, near: LatLon?): List<Place> =
        try {
            ban(query, near).map { it.place }
        } catch (_: IOException) {
            emptyList()
        } catch (_: JSONException) {
            emptyList()
        }

    private fun merge(addresses: List<Hit>, places: List<Hit>, near: LatLon?): List<Place> {
        val ordered = (addresses.filter { it.sure } + places + addresses.filterNot { it.sure }).map { it.place }
        val out = ArrayList<Place>()
        for (p in ordered) {
            if (out.any { Geo.distance(it.lat, it.lon, p.lat, p.lon) < 70 }) continue
            out.add(p)
        }
        // À nom égal, on veut presque toujours celui d'à côté : les résultats très lointains passent après.
        if (near == null) return out.take(8)
        val (close, far) = out.partition { Geo.distance(near.lat, near.lon, it.lat, it.lon) < 150_000 }
        return (close + far).take(8)
    }

    private fun ban(query: String, near: LatLon?): List<Hit> {
        val bias = near?.let { "&lat=${f(it.lat)}&lon=${f(it.lon)}" }.orEmpty()
        val json = JSONObject(String(Http.get("$BAN/search?limit=5&q=${enc(query)}$bias")))
        val features = json.getJSONArray("features")
        return (0 until features.length()).mapNotNull { i ->
            val feature = features.getJSONObject(i)
            val p = feature.getJSONObject("properties")
            val score = p.optDouble("score", 0.0)
            if (score < 0.5) return@mapNotNull null
            Hit(banPlace(feature), score > 0.7 && p.optString("type") != "municipality")
        }
    }

    private fun banPlace(feature: JSONObject): Place {
        val p = feature.getJSONObject("properties")
        val c = feature.getJSONObject("geometry").getJSONArray("coordinates")
        val town = p.optString("type") == "municipality"
        return Place(
            p.optString("name"),
            if (town) p.optString("context") else "${p.optString("postcode")} ${p.optString("city")}".trim(),
            c.getDouble(1), c.getDouble(0),
        )
    }

    private fun osm(query: String, near: LatLon?): List<Hit> {
        val box = near?.let {
            "&viewbox=${f(it.lon - 0.6)},${f(it.lat + 0.4)},${f(it.lon + 0.6)},${f(it.lat - 0.4)}"
        }.orEmpty()
        val url = "$OSM/search?format=jsonv2&addressdetails=1&limit=6&accept-language=fr&q=${enc(query)}$box"
        val array = JSONArray(String(Http.get(url)))
        return List(array.length()) { Hit(osmPlace(array.getJSONObject(it)), true) }
    }

    /** L'adresse d'un point touché sur la carte, ou null si l'on est hors connexion. */
    fun reverse(at: LatLon): Place? {
        runCatching {
            val json = JSONObject(String(Http.get("$BAN/reverse?limit=1&lat=${f(at.lat)}&lon=${f(at.lon)}")))
            json.getJSONArray("features").optJSONObject(0)?.let(::banPlace)
        }.getOrNull()?.let { if (Geo.distance(it.lat, it.lon, at.lat, at.lon) < 80) return it.copy(lat = at.lat, lon = at.lon) }
        return runCatching {
            val url = "$OSM/reverse?format=jsonv2&addressdetails=1&accept-language=fr&lat=${f(at.lat)}&lon=${f(at.lon)}"
            val json = JSONObject(String(Http.get(url)))
            if (json.has("error")) null else osmPlace(json).copy(lat = at.lat, lon = at.lon)
        }.getOrNull()
    }

    private fun osmPlace(r: JSONObject): Place {
        val a = r.optJSONObject("address") ?: JSONObject()
        fun pick(vararg keys: String) = keys.firstNotNullOfOrNull { k -> a.optString(k).ifEmpty { null } }
        val road = pick("road", "pedestrian", "footway")
        val street = listOfNotNull(pick("house_number"), road).joinToString(" ").ifEmpty { null }
        val city = pick("city", "town", "village", "municipality", "county")
        val country = pick("country")?.takeIf { a.optString("country_code") != "fr" }
        val name = r.optString("name").ifEmpty { street ?: city ?: r.optString("display_name").substringBefore(',') }
        val address = listOfNotNull(
            street?.takeIf { it != name },
            listOfNotNull(pick("postcode"), city).joinToString(" ").ifEmpty { null },
            country,
        ).joinToString(", ")
        return Place(name, address, r.getString("lat").toDouble(), r.getString("lon").toDouble())
    }

    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
    private fun f(v: Double) = String.format(Locale.US, "%.5f", v)
}
