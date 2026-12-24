package fr.borne.launcher.sys

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

/**
 * Qui guide ? Waze dès qu'elle est installée, la carte de Borne sinon, ou l'appli choisie d'un appui
 * long sur « Carte ». Une appli désinstallée rend la main à Borne.
 */
object Gps {
    const val WAZE = "com.waze"
    private const val MAPS = "com.google.android.apps.maps"
    private const val OWN = "borne"

    /** Android 10 : le minimum annoncé par l'aide de Waze (support.google.com/waze/answer/6071125). */
    const val WAZE_SINCE = 29

    private val wish: String get() = Prefs.gps ?: WAZE

    /** Les applis de guidage installées, Waze en tête. */
    val apps: List<AppEntry> get() = Apps.guides

    /** Celle qui guide à la place de Borne ; null quand Borne guide elle-même. */
    var outside: AppEntry?
        get() = apps.firstOrNull { it.packageName == wish }
        set(app) { Prefs.gps = app?.packageName ?: OWN }

    val wantsWaze: Boolean get() = wish == WAZE
    fun wantWaze() { Prefs.gps = null }
    val hasWaze: Boolean get() = apps.any { it.packageName == WAZE }

    /** Amène [app] à l'écran, déjà en route vers [to] s'il est donné. */
    fun open(context: Context, app: AppEntry, to: Place?): Boolean {
        val sent = to != null && links(app.packageName, to).any { link ->
            Apps.start(
                context,
                Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return sent || Apps.launch(context, app)
    }

    /** Les adresses comprises par chaque appli, de la meilleure à la plus commune. */
    private fun links(name: String, to: Place): List<String> {
        // Près du méridien de Greenwich, un nombre écrit sans format deviendrait « 4.0E-4 ».
        val at = String.format(Locale.ROOT, "%.6f,%.6f", to.lat, to.lon)
        val geo = "geo:$at?q=$at(${Uri.encode(to.name)})"
        return when (name) {
            WAZE -> listOf("https://waze.com/ul?ll=$at&navigate=yes", "waze://?ll=$at&navigate=yes", geo)
            MAPS -> listOf("google.navigation:q=$at", geo)
            else -> listOf(geo)
        }
    }
}
