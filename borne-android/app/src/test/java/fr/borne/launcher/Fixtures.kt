package fr.borne.launcher

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import fr.borne.launcher.music.Library
import fr.borne.launcher.music.NowPlaying
import fr.borne.launcher.music.Track
import fr.borne.launcher.sys.AppEntry
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Prefs
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** De quoi faire tourner l'appli sans réseau ni tablette : vraies réponses enregistrées, musique et applis inventées. */
object Fixtures {
    fun bytes(name: String): ByteArray =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream(name)) { "Fichier de test absent : $name" }.use { it.readBytes() }

    fun playing(own: Boolean = true) = NowPlaying(
        "La route est à nous", "Les Bornes", cover(), true, 74_000, 214_000, SystemClock.elapsedRealtime(), 1f,
        RuntimeEnvironment.getApplication().packageName, if (own) "" else "Radio FM", own,
    )

    private fun cover(): Bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { b ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 300f, 300f, 0xFF1B3A4B.toInt(), 0xFFE07A3F.toInt(), Shader.TileMode.CLAMP)
        Canvas(b).apply { drawPaint(paint); paint.shader = null; paint.color = 0xFFF3E9D2.toInt(); drawCircle(200f, 110f, 46f, paint) }
    }

    fun library() {
        val tracks = listOf(
            "Départ de nuit" to "Les Bornes", "La route est à nous" to "Les Bornes", "Nationale 7" to "Route bleue",
            "Aire de repos" to "Route bleue", "Péage" to "Barrière", "Sortie 14" to "Barrière", "Virages" to "Col fermé",
        ).mapIndexed { i, (title, artist) ->
            Track(Uri.parse("file:///usb/$i.mp3"), title, artist, artist, if (i < 4) "Vacances" else "Autoradio", 180_000L + i * 7000)
        }
        put(Library, "tracks", tracks)
        put(Library, "status", Library.Status.READY)
    }

    val waze = app("Waze", "com.waze", 0xFF4F7CAC)

    private fun app(label: String, name: String, color: Long) = AppEntry(
        label, ComponentName(name, "$name.Main"),
        GradientDrawable().apply { cornerRadius = 22f; setColor(color.toInt()); setSize(96, 96) },
    )

    /** [guides] : les applis de guidage installées, en plus des autres. */
    fun apps(vararg guides: AppEntry) {
        // La vraie liste, vide ici, arrive d'abord ; on la remplace ensuite.
        repeat(20) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
        val fake = listOf(
            "Bluetooth" to 0xFF1467C8, "Calculatrice" to 0xFF8A6B4F, "Caméra de recul" to 0xFF23282C, "Égaliseur" to 0xFF9C3587,
            "Fichiers" to 0xFFF0A51C, "Galerie" to 0xFF2E9E6B, "Horloge" to 0xFF3C4C8F, "Météo" to 0xFF3BA0D0, "Navigateur" to 0xFF2C7FB8,
            "Paramètres" to 0xFF59636B, "Radio FM" to 0xFF7A2E8E, "Vidéo" to 0xFFC43D3D,
        ).mapIndexed { i, (label, color) -> app(label, "test.appli$i", color) }
        put(Apps, "all", fake + guides)
        put(Apps, "guides", guides.toList())
        put(Apps, "loaded", true)
        Prefs.pinned = listOf(10, 0, 7).map { fake[it].key }
    }

    /** Force un champ privé d'un objet qui survit d'un test à l'autre. */
    fun put(owner: Any, field: String, value: Any) =
        owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(owner, value)

    fun peek(owner: Any, field: String): Any? =
        owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner)
}
