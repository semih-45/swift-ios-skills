package fr.borne.launcher.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.SunTimes

enum class ThemeMode(val label: String) { AUTO("Auto"), DAY("Jour"), NIGHT("Nuit") }

/** Le code couleur réel des bornes kilométriques françaises. */
enum class CapColor(val label: String, val code: String, val day: Int, val night: Int, val ink: Int) {
    NATIONALE("Nationale", "N", 0xFFC1121C.toInt(), 0xFFA50F18.toInt(), Color.WHITE),
    DEPARTEMENTALE("Départementale", "D", 0xFFF7B500.toInt(), 0xFFD29A00.toInt(), 0xFF1F2122.toInt()),
    FORESTIERE("Forestière", "RF", 0xFF007A4D.toInt(), 0xFF00663F.toInt(), Color.WHITE),
    METROPOLITAINE("Métropolitaine", "M", 0xFF00679F.toInt(), 0xFF005788.toInt(), Color.WHITE),
}

/** Couleurs « trafic » du nuancier RAL, celles de la peinture routière. */
object Theme {
    var night = false
        private set

    fun refresh() {
        night = when (Prefs.themeMode) {
            ThemeMode.DAY -> false
            ThemeMode.NIGHT -> true
            ThemeMode.AUTO -> SunTimes.isNight(System.currentTimeMillis(), Prefs.lastLat, Prefs.lastLon)
        }
    }

    private fun pick(day: Long, dark: Long) = (if (night) dark else day).toInt()

    val ground get() = pick(0xFFC4C9C6, 0xFF0E1011)
    val plate get() = pick(0xFFF7F7F3, 0xFF1C1F20)
    val plateEdge get() = pick(0xFF2A292A, 0xFF4B5152)
    val plateDown get() = pick(0x22000000, 0x33FFFFFF)
    val ink get() = pick(0xFF1F2122, 0xFFECEBE4)
    val inkSoft get() = pick(0xFF565C5B, 0xFFA3A9A7)
    val line get() = pick(0xFFD5D9D5, 0xFF2F3435)
    val well get() = pick(0xFFE7E9E4, 0xFF2A2E2F)

    val green get() = pick(0xFF007A4D, 0xFF00663F)

    /** Le même vert pour un dessin ou un mot : la nuit, celui des panneaux serait illisible sur fond sombre. */
    val good get() = pick(0xFF007A4D, 0xFF45B98A)
    val blue get() = pick(0xFF00558C, 0xFF004B7C)
    val red get() = pick(0xFFC1121C, 0xFFC0262E)
    val yellow get() = pick(0xFFF7B500, 0xFFD29A00)
    const val ON_SIGN = Color.WHITE
    const val ON_YELLOW = 0xFF1F2122.toInt()

    val cap get() = Prefs.cap.let { if (night) it.night else it.day }
    val onCap get() = Prefs.cap.ink

    /** Le corps de la borne : blanc le jour, assombri la nuit pour ne pas éblouir. */
    val stone get() = pick(0xFFF7F7F3, 0xFF25292A)
    val stoneInk get() = pick(0xFF1F2122, 0xFFECEBE4)
}

object Type {
    lateinit var regular: Typeface
        private set
    lateinit var bold: Typeface
        private set

    fun init(context: Context) {
        regular = load(context, "fonts/B612-Regular.otf", Typeface.DEFAULT)
        bold = load(context, "fonts/B612-Bold.otf", Typeface.DEFAULT_BOLD)
    }

    // Un micrologiciel qui refuse la police ne doit pas empêcher l'écran de démarrer.
    private fun load(context: Context, path: String, fallback: Typeface): Typeface =
        try {
            Typeface.createFromAsset(context.assets, path)
        } catch (_: RuntimeException) {
            fallback
        }
}
