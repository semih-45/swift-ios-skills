package fr.borne.launcher

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ScrollView
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.Route
import fr.borne.launcher.pages.MapPage
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.ui.MiniBorne
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.ThemeMode
import fr.borne.launcher.ui.u
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.security.MessageDigest
import java.time.Duration

/**
 * Pas une vérification automatique : photographie chaque écran aux tailles courantes des tablettes de
 * voiture, pour les regarder. Ne tourne qu'avec -Pscreens=/dossier.
 */
@RunWith(RobolectricTestRunner::class)
class ScreensTest {
    private val folder = File(System.getProperty("borne.screens").orEmpty())
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var control: ActivityController<MainActivity>
    private val host get() = control.get()
    private lateinit var real: (String, Int) -> ByteArray
    private val route = Route.parse(JSONObject(String(Fixtures.bytes("paris-versailles.json"))))!!
    private val versailles = Place("Château de Versailles", "Place d'Armes, 78000 Versailles", 48.8049, 2.1204)

    @Before fun prepare() {
        assumeTrue(folder.path.isNotEmpty())
        folder.mkdirs()
        real = Http.transport
        Http.transport = { url, timeout ->
            when {
                "/route/v1/driving/" in url -> Fixtures.bytes("paris-versailles.json")
                else -> cached(url) { real(url, timeout) }
            }
        }
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_781_530_320_000 - System.currentTimeMillis()))
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_MEDIA_AUDIO)
        shadowOf(app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        LocationHub.reset()
        Prefs.setupSeen = true
        Prefs.home = Place("Maison", "14 rue des Lilas, 92120 Montrouge", 48.8170, 2.3190)
        Prefs.work = Place("Travail", "3 place Bellecour, 69002 Lyon", 45.7578, 4.8320)
        Prefs.recents = listOf(versailles, Place("Gare de Lyon", "75012 Paris", 48.8443, 2.3743), Place("Forêt de Fontainebleau", "77300 Fontainebleau", 48.4180, 2.6710))
        Fixtures.apps()
    }

    @After fun restore() {
        if (::real.isInitialized) Http.transport = real
        if (::control.isInitialized) { Nav.stop(); control.pause().stop().destroy() }
    }

    @Test fun paysage1024x600jour() = tour(1024, 600, ThemeMode.DAY)
    @Test fun paysage1024x600nuit() = tour(1024, 600, ThemeMode.NIGHT)
    @Test fun petit800x480() = tour(800, 480, ThemeMode.DAY)
    @Test fun large1920x720() = tour(1920, 720, ThemeMode.NIGHT)
    @Test fun hd1280x720() = tour(1280, 720, ThemeMode.DAY)
    @Test fun portrait768x1024() = tour(768, 1024, ThemeMode.DAY)
    @Test fun portrait600x1024() = tour(600, 1024, ThemeMode.DAY)

    private fun tour(w: Int, h: Int, mode: ThemeMode) {
        Prefs.themeMode = mode
        RuntimeEnvironment.setQualifiers("fr-w${w}dp-h${h}dp-${if (w > h) "land" else "port"}-mdpi")
        val name = "${w}x$h-${mode.name.lowercase()}"
        control = Robolectric.buildActivity(MainActivity::class.java).setup()
        settle(3)

        fun at(meters: Double, speed: Double) {
            val (lat, lon, course) = route.pointAt(meters)
            repeat(3) {
                LocationHub.publish(lat, lon, speed, course, 5.0, SystemClock.elapsedRealtime())
                settle(1)
            }
        }
        fun shot(page: String, frames: Int = 40, keep: () -> Unit = {}) {
            repeat(frames) { if (it % 10 == 0) keep(); settle(1) }
            capture("$name-$page")
        }

        // Accueil, à l'arrêt puis en roulant
        at(1500.0, 9.0)
        MediaHub.show(Fixtures.playing())
        shot("1-accueil") { at(1500.0, 9.0) }

        host.go(PageId.MAP)
        shot("2-carte") { at(1500.0, 9.0) }
        host.openSearch(MapPage.Target.GO)
        shot("3-recherche", 6)
        (Class.forName("fr.borne.launcher.pages.MapPage")).getMethod("onBack").invoke(page())

        Nav.preview(versailles)
        shot("4-apercu", 60)
        Nav.start()
        shot("5-guidage-ville") { at(2250.0, 11.0) }
        shot("6-guidage-voie-rapide") { at(17_600.0, 29.0) }
        host.go(PageId.HOME)
        MediaHub.show(Fixtures.playing())
        shot("7-accueil-guidage") { at(17_600.0, 29.0) }
        host.go(PageId.MAP)
        at(route.length - 5, 3.0)
        shot("8-arrivee", 20)

        Fixtures.library()
        host.go(PageId.MUSIC)
        MediaHub.show(Fixtures.playing())
        shot("9-musique", 4)
        host.go(PageId.APPS)
        shot("10-applis", 4)
        host.appMenu(Apps.all[0])
        shot("11-menu-appli", 3)
        host.go(PageId.SETTINGS)
        shot("12-reglages", 4)
        host.go(PageId.SETUP)
        shot("13-mise-en-route", 4)

        // Les mêmes quand Waze guide
        Nav.stop()
        Fixtures.apps(Fixtures.waze)
        host.go(PageId.HOME, true)
        MediaHub.show(Fixtures.playing())
        shot("14-accueil-waze") { at(1500.0, 9.0) }
        host.chooseGps {}
        shot("15-choix-gps", 4)
        host.go(PageId.SETTINGS, true)
        settle(2)
        scroll(host.window.decorView)
        shot("16-reglages-waze", 4)
        host.go(PageId.SETUP)
        shot("17-mise-en-route-waze", 4)
        host.askMediaAccess()
        control.pause().stop().restart().start().resume()
        shot("18-acces-bloque", 4)
        host.go(PageId.MAP)
        shot("19-petite-borne", 20) { at(1500.0, 9.0) }
    }

    private fun scroll(view: View) {
        if (view is ScrollView) view.scrollTo(0, 470.u)
        else if (view is ViewGroup) for (i in 0 until view.childCount) scroll(view.getChildAt(i))
    }

    private fun page(): Any = Fixtures.peek(host, "page")!!

    /** Le temps simulé avance ; les vrais fils d'arrière-plan ont besoin d'un peu de temps réel. */
    private fun settle(frames: Int) = repeat(frames) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        val view = host.window.decorView
        if (view.width > 0) view.draw(Canvas(scratch(view.width, view.height)))
        Thread.sleep(12)
    }

    private var scratchpad: Bitmap? = null
    private fun scratch(w: Int, h: Int) =
        scratchpad?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { scratchpad = it }

    private fun capture(name: String) {
        val view = host.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val thread = HandlerThread("capture").apply { start() }
        var copied = false
        runCatching { PixelCopy.request(host.window, bitmap, { copied = it == PixelCopy.SUCCESS }, Handler(thread.looper)) }
        shadowOf(thread.looper).idle()
        if (!copied) view.draw(Canvas(bitmap))
        thread.quitSafely()
        if ("petite-borne" in name) placeMini(Canvas(bitmap))
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** La petite borne, avec et sans musique, telle qu'elle se pose sur une autre carte. */
    private fun placeMini(canvas: Canvas) {
        ShadowSettings.setCanDrawOverlays(true)
        listOf(Fixtures.playing(), null).forEach { music ->
            MediaHub.show(music)
            MiniBorne.show(app)
            settle(2)
            val mini = MiniBorne::class.java.getDeclaredField("up").apply { isAccessible = true }.get(null) as View
            val spot = mini.layoutParams as WindowManager.LayoutParams
            canvas.save()
            canvas.translate(if (music == null) canvas.width - mini.width - spot.x.toFloat() - 100.u else 160.u + spot.x.toFloat(), spot.y.toFloat())
            mini.draw(canvas)
            canvas.restore()
            MiniBorne.hide()
        }
    }

    private fun cached(url: String, load: () -> ByteArray): ByteArray {
        val hash = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(File(folder, "reseau").apply { mkdirs() }, hash)
        if (file.exists()) return file.readBytes()
        return load().also { bytes ->
            val part = File(file.path + "." + Thread.currentThread().hashCode())
            part.writeBytes(bytes)
            part.renameTo(file)
        }
    }
}
