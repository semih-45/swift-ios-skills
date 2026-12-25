package fr.borne.launcher.sys

import android.content.Context
import android.content.SharedPreferences
import fr.borne.launcher.ui.CapColor
import fr.borne.launcher.ui.ThemeMode
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Une destination : ce que l'on affiche, et où c'est. */
data class Place(val name: String, val address: String, val lat: Double, val lon: Double) {
    /** Le même endroit, même si les deux adresses ont été trouvées à quelques mètres l'une de l'autre. */
    fun near(other: Place) = Geo.distance(lat, lon, other.lat, other.lon) < 40

    fun toJson(): JSONObject = JSONObject().put("n", name).put("a", address).put("y", lat).put("x", lon)

    companion object {
        fun of(json: JSONObject) =
            Place(json.getString("n"), json.optString("a"), json.getDouble("y"), json.getDouble("x"))
    }
}

/** Tous les réglages, conservés sur la tablette uniquement. */
object Prefs {
    private lateinit var store: SharedPreferences
    private lateinit var bulk: SharedPreferences

    fun init(context: Context) {
        store = context.getSharedPreferences("borne", Context.MODE_PRIVATE)
        bulk = context.getSharedPreferences("file", Context.MODE_PRIVATE)
    }

    private fun put(block: SharedPreferences.Editor.() -> Unit) = store.edit().apply(block).apply()

    var themeMode: ThemeMode
        get() = enumOf(store.getString("theme", null), ThemeMode.AUTO)
        set(v) = put { putString("theme", v.name) }

    var cap: CapColor
        get() = enumOf(store.getString("cap", null), CapColor.NATIONALE)
        set(v) = put { putString("cap", v.name) }

    var miles by flag("miles", false)
    var voice by flag("voice", true)
    var fullscreen by flag("fullscreen", true)
    var keepAwake by flag("keepAwake", true)
    var dockRight by flag("dockRight", false)
    var avoidTolls by flag("avoidTolls", false)
    var avoidMotorways by flag("avoidMotorways", false)
    var shuffle by flag("shuffle", false)
    var headingUp by flag("headingUp", true)
    /** Mise en route terminée. Une nouvelle étape à montrer après une mise à jour ? Changer la clé. */
    var setupSeen by flag("setupSeen.waze", false)

    /** Qui guide, voir [Gps] : un paquet, ou rien pour « Waze si elle est là ». */
    var gps: String? by nullable("gps")

    /** La petite borne posée sur l'appli de guidage : affichée ou non, de quel côté, à quelle hauteur (0 en haut, 1 en bas). */
    var miniBorne by flag("miniBorne", true)
    var miniRight: Boolean
        get() = store.getBoolean("miniRight", dockRight)
        set(v) = put { putBoolean("miniRight", v) }
    var miniHeight: Float
        get() = store.getFloat("miniHeight", 0.45f)
        set(v) = put { putFloat("miniHeight", v) }

    var home: Place? by place("home")
    var work: Place? by place("work")

    var recents: List<Place>
        get() = places("recents")
        set(v) = put { putString("recents", JSONArray(v.take(12).map { it.toJson() }).toString()) }

    fun remember(place: Place) {
        recents = listOf(place) + recents.filterNot { it.near(place) }
    }

    /** Appli de téléphone et raccourcis d'accueil, sous la forme « paquet/classe ». */
    var phoneApp: String? by nullable("phoneApp")
    var pinned: List<String>
        get() = store.getString("pinned", null)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
        set(v) = put { putString("pinned", v.joinToString("\n")) }
    val pinnedChosen get() = store.contains("pinned")

    /** Dossier de musique choisi à la main (clé USB via le sélecteur Android). */
    var musicTree: String? by nullable("musicTree")

    /** La file de lecture a son propre fichier : le reste s'enregistre souvent et ne doit pas la réécrire. */
    var queue: String?
        get() = bulk.getString("queue", null)
        set(v) = bulk.edit().putString("queue", v).apply()
    var queueIndex: Int
        get() = store.getInt("queueIndex", 0)
        set(v) = put { putInt("queueIndex", v) }
    var queuePosition: Int
        get() = store.getInt("queuePosition", 0)
        set(v) = put { putInt("queuePosition", v) }

    var tileTemplate: String? by nullable("tileTemplate")

    val lastLat: Double? get() = lastPosition?.lat
    val lastLon: Double? get() = lastPosition?.lon
    var lastPosition: LatLon?
        get() = if (!store.contains("lat")) null
        else LatLon(Double.fromBits(store.getLong("lat", 0)), Double.fromBits(store.getLong("lon", 0)))
        set(v) = put {
            if (v == null) { remove("lat"); remove("lon") }
            else { putLong("lat", v.lat.toRawBits()); putLong("lon", v.lon.toRawBits()) }
        }

    var trip: String? by nullable("trip")

    /** Destination en cours, pour reprendre le guidage après un arrêt qui a coupé la tablette. */
    var resume: Place?
        get() = if (System.currentTimeMillis() - store.getLong("resumeAt", 0) > 4 * 3600_000L) null else resumePlace
        set(v) { resumePlace = v; put { putLong("resumeAt", System.currentTimeMillis()) } }
    private var resumePlace: Place? by place("resume")

    private inline fun <reified T : Enum<T>> enumOf(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    private fun places(key: String): List<Place> = try {
        val array = JSONArray(store.getString(key, "[]"))
        List(array.length()) { Place.of(array.getJSONObject(it)) }
    } catch (_: JSONException) {
        emptyList()
    }

    private fun flag(key: String, default: Boolean) = Pref({ store.getBoolean(key, default) }) { v -> put { putBoolean(key, v) } }

    private fun nullable(key: String) = Pref<String?>({ store.getString(key, null) }) { v -> put { putString(key, v) } }

    private fun place(key: String) = Pref<Place?>(
        read = { store.getString(key, null)?.let { runCatching { Place.of(JSONObject(it)) }.getOrNull() } },
        write = { v -> put { putString(key, v?.toJson()?.toString()) } },
    )

    class Pref<T>(private val read: () -> T, private val write: (T) -> Unit) {
        operator fun getValue(owner: Any?, property: Any?): T = read()
        operator fun setValue(owner: Any?, property: Any?, value: T) = write(value)
    }
}
