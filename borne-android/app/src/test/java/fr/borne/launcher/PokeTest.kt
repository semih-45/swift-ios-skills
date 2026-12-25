package fr.borne.launcher

import android.Manifest
import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import fr.borne.launcher.music.Library
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.Player
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.Route
import fr.borne.launcher.sys.AppEntry
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.HttpError
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.ui.MiniBorne
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowMediaPlayer.MediaInfo
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowTextToSpeech
import java.io.IOException
import java.time.Duration
import java.util.Collections
import java.util.Locale
import kotlin.random.Random

/**
 * Un enfant à l'avant : des centaines d'appuis au hasard sur tous les écrans, en roulant, avec un réseau
 * qui coupe et des morceaux illisibles. Rien ne doit planter. -Ppoke=20000 pour insister.
 */
@RunWith(RobolectricTestRunner::class)
class PokeTest {
    private val steps = System.getProperty("borne.poke").orEmpty().toIntOrNull() ?: 600
    private val app get() = RuntimeEnvironment.getApplication()
    private val host get() = control.get()
    private lateinit var control: ActivityController<MainActivity>
    private lateinit var real: (String, Int) -> ByteArray
    private val route = Route.parse(JSONObject(String(Fixtures.bytes("paris-versailles.json"))))!!
    private val trip = Fixtures.bytes("paris-versailles.json")
    private val tile = Fixtures.bytes("tuile-12-2074-1409.pbf")
    private val broken = Collections.synchronizedList(ArrayList<Throwable>())
    private val history = ArrayDeque<String>()
    private var along = 0.0
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before fun prepare() {
        real = Http.transport
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> broken.add(e) }
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_MEDIA_AUDIO)
        shadowOf(app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        LocationHub.reset()
        ShadowTextToSpeech.addLanguageAvailability(Locale.FRANCE)
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After fun restore() {
        Http.transport = real
        ShadowMediaPlayer.resetStaticState()
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        Player.pause()
        MiniBorne.hide()
        Nav.stop()
        control.pause().stop().destroy()
    }

    @Test fun paysage() = poke(1024, 600, 1)
    @Test fun petitEcran() = poke(800, 480, 2)
    @Test fun portrait() = poke(768, 1024, 3)
    @Test fun paysageAvecWaze() = poke(1024, 600, 4, Fixtures.waze)
    @Test fun portraitAvecWaze() = poke(768, 1024, 5, Fixtures.waze)
    @Test fun portraitEtroit() = poke(600, 1024, 6)

    private fun poke(w: Int, h: Int, seed: Int, vararg guides: AppEntry) {
        Fixtures.apps(*guides)
        val dice = Random(seed)
        val net = Random(seed)
        Http.transport = { url, _ -> reply(url, synchronized(net) { net.nextInt(12) }) }
        ShadowMediaPlayer.setMediaInfoProvider { source ->
            if ("3.mp3" in "$source") throw IllegalArgumentException("illisible") else MediaInfo(20_000, 40)
        }
        RuntimeEnvironment.setQualifiers("fr-w${w}dp-h${h}dp-${if (w > h) "land" else "port"}-mdpi")
        control = Robolectric.buildActivity(MainActivity::class.java).setup()
        val screen = Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))
        repeat(steps) { step ->
            try {
                if (step % 50 == 0) Fixtures.library()
                history.addLast("$step : ${act(dice)}")
                if (history.size > 30) history.removeFirst()
                rest(dice.nextLong(20, 500))
                if (step % 4 == 0) host.window.decorView.draw(screen)
                Thread.sleep(1)
                broken.firstOrNull()?.let { throw it }
            } catch (e: Throwable) {
                throw AssertionError("Planté après :\n" + history.joinToString("\n"), e)
            }
        }
    }

    private fun act(dice: Random): String = when (dice.nextInt(100)) {
        in 0..39 -> onView(dice, 60)
        in 40..45 -> onView(dice, 800)
        in 46..51 -> { val (x, y) = anywhere(dice); touch(x to y, x to y, 60); "appui en $x, $y" }
        in 52..56 -> { val from = anywhere(dice); val to = anywhere(dice); touch(from, to, 300); "glissé $from → $to" }
        in 57..58 -> { pinch(anywhere(dice), anywhere(dice)); "pincement" }
        in 59..65 -> { @Suppress("DEPRECATION") host.onBackPressed(); "retour" }
        in 66..80 -> drive(dice)
        in 81..86 -> type(dice)
        in 87..88 -> { control.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); "bouton accueil" }
        89 -> elsewhere(dice)
        90 -> { control.recreate(); "écran recréé" }
        91 -> { MediaHub.show(if (dice.nextBoolean()) Fixtures.playing(own = false) else null); "autre lecteur" }
        92 -> permission(dice)
        93 -> { app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND); "mémoire basse" }
        94 -> answer(dice)
        95 -> voice(dice)
        96 -> { Library.refresh(); Fixtures.library(); "clé rebranchée" }
        else -> { rest(dice.nextLong(1_000, 20_000)); "attente" }
    }

    /** Une autre appli devant, puis retour ; si c'est Waze, la petite borne reçoit aussi des appuis. */
    private fun elsewhere(dice: Random): String {
        Gps.outside?.let(host::launch)
        control.pause().stop()
        rest(dice.nextLong(0, 90_000))
        val mini = MiniBorne::class.java.getDeclaredField("up").apply { isAccessible = true }.get(null) as MiniBorne?
        if (mini != null) repeat(dice.nextInt(6)) {
            val down = SystemClock.uptimeMillis()
            val (x, y) = dice.nextInt(78).toFloat() to dice.nextInt(mini.height.coerceAtLeast(1)).toFloat()
            val (dx, dy) = if (dice.nextBoolean()) 0f to 0f else dice.nextInt(-900, 900).toFloat() to dice.nextInt(-900, 900).toFloat()
            for (i in 0..4) {
                val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; 4 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
                mini.dispatchTouchEvent(MotionEvent.obtain(down, down + i * 20, action, x + dx * i / 4, y + dy * i / 4, 0))
                rest(20)
            }
            MediaHub.show(if (dice.nextBoolean()) Fixtures.playing(own = false) else null)
            if (dice.nextBoolean()) drive(dice)
            rest(dice.nextLong(0, 400))
        }
        control.restart().start().resume()
        return "autre appli puis retour" + if (mini != null) ", petite borne" else ""
    }

    // ---- Doigts ----------------------------------------------------------------------------

    private fun onView(dice: Random, ms: Long): String {
        val views = ArrayList<View>()
        fun walk(v: View) {
            if (!v.isShown) return
            if (v.isClickable && v.width > 0) views += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(host.window.decorView)
        val view = views.randomOrNull(dice) ?: return "rien à toucher"
        val at = IntArray(2).also(view::getLocationInWindow)
        val spot = at[0] + view.width / 2 to at[1] + view.height / 2
        val name = view.contentDescription ?: (view as? TextView)?.text ?: view.javaClass.simpleName
        touch(spot, spot, ms)
        return (if (ms > 500) "appui long sur " else "appui sur ") + "« $name »"
    }

    private fun anywhere(dice: Random): Pair<Int, Int> =
        host.window.decorView.let { dice.nextInt(it.width.coerceAtLeast(1)) to dice.nextInt(it.height.coerceAtLeast(1)) }

    private fun touch(from: Pair<Int, Int>, to: Pair<Int, Int>, ms: Long) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, at: Pair<Int, Int>) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.first.toFloat(), at.second.toFloat(), 0)
            host.dispatchTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from)
        if (from == to) rest(ms) else for (i in 1..6) {
            rest(ms / 6)
            send(MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * i / 6 to from.second + (to.second - from.second) * i / 6)
        }
        send(MotionEvent.ACTION_UP, to)
        rest(20)
    }

    private fun pinch(a: Pair<Int, Int>, b: Pair<Int, Int>) {
        val down = SystemClock.uptimeMillis()
        val ids = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, count: Int, spread: Float) {
            val at = Array(2) { i ->
                val p = if (i == 0) a else b
                MotionEvent.PointerCoords().apply { x = p.first * spread; y = p.second * spread; pressure = 1f; size = 1f }
            }
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, ids, at, 0, 0, 1f, 1f, 0, 0, 0, 0)
            host.dispatchTouchEvent(event)
            event.recycle()
            rest(20)
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 1f)
        send(MotionEvent.ACTION_POINTER_DOWN or second, 2, 1f)
        for (i in 1..5) send(MotionEvent.ACTION_MOVE, 2, 1f - i * 0.12f)
        send(MotionEvent.ACTION_POINTER_UP or second, 2, 0.4f)
        send(MotionEvent.ACTION_UP, 1, 0.4f)
    }

    private fun type(dice: Random): String {
        fun find(v: View): EditText? = when {
            !v.isShown -> null
            v is EditText -> v
            v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        val field = find(host.window.decorView) ?: return "pas de champ"
        val text = listOf("ga", "gare de lyon", "10 rue de l'été ; ? & %", "   ", "zzzz", "Boulevard du Général Martial Valin").random(dice)
        field.setText(text)
        if (dice.nextInt(3) == 0) field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) else rest(400)
        return "saisie « $text »"
    }

    // ---- Le monde autour -------------------------------------------------------------------

    private fun drive(dice: Random): String {
        val speed = dice.nextDouble(0.0, 36.0)
        along = (along + speed * dice.nextInt(1, 40)) % route.length
        val (lat, lon, course) = route.pointAt(if (dice.nextInt(30) == 0) route.length else along)
        val lost = if (dice.nextInt(10) == 0) 0.004 else 0.0
        LocationHub.publish(
            lat + lost, lon, speed.takeIf { dice.nextInt(5) > 0 }, course.takeIf { dice.nextInt(5) > 0 },
            dice.nextDouble(3.0, 60.0), SystemClock.elapsedRealtime(),
        )
        return "position à $along m, $speed m/s" + if (lost > 0) ", hors du trajet" else ""
    }

    private fun permission(dice: Random): String {
        val name = if (dice.nextBoolean()) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.READ_MEDIA_AUDIO
        val yes = dice.nextInt(3) > 0
        if (yes) shadowOf(app).grantPermissions(name) else shadowOf(app).denyPermissions(name)
        host.onRequestPermissionsResult(
            if (name == Manifest.permission.READ_MEDIA_AUDIO) 2 else 1, arrayOf(name),
            intArrayOf(if (yes) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED),
        )
        return "$name : $yes"
    }

    /** Réponse des écrans d'Android ouverts depuis Borne : dossier choisi, écran d'accueil… */
    private fun answer(dice: Random): String {
        val asked = shadowOf(host).nextStartedActivityForResult ?: return "aucune question posée"
        if ("REQUEST_PERMISSIONS" in "${asked.intent.action}") return permission(dice)
        val data = Intent().setData(Uri.parse("content://cle.usb/tree/primary%3AMusique"))
        shadowOf(host).receiveResult(asked.intent, if (dice.nextBoolean()) Activity.RESULT_OK else Activity.RESULT_CANCELED, data)
        return "réponse à ${asked.intent.action}"
    }

    private fun voice(dice: Random): String {
        val engine = ShadowTextToSpeech.getLastTextToSpeechInstance() ?: return "pas de voix"
        val status = if (dice.nextInt(3) > 0) TextToSpeech.SUCCESS else TextToSpeech.ERROR
        shadowOf(engine).onInitListener?.onInit(status)
        return "voix : $status"
    }

    private fun reply(url: String, luck: Int): ByteArray = when {
        luck == 0 -> throw IOException("réseau coupé")
        luck == 1 -> throw HttpError(503)
        luck == 2 -> "<html>Connectez-vous au Wi-Fi</html>".toByteArray()
        "/route" in url -> trip
        "/geocodage/" in url -> BAN.toByteArray()
        "nominatim" in url -> (if ("/reverse" in url) OSM else "[$OSM]").toByteArray()
        url.endsWith(".pbf") -> tile
        else -> """{"tiles":["https://exemple.invalid/{z}/{x}/{y}.pbf"]}""".toByteArray()
    }

    private fun rest(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private companion object {
        const val BAN = """{"features":[
            {"geometry":{"coordinates":[2.2771,48.8382]},"properties":{"score":0.9,"type":"street","name":"Boulevard du Général Martial Valin","postcode":"75015","city":"Paris"}},
            {"geometry":{"coordinates":[2.1204,48.8049]},"properties":{"score":0.6,"type":"municipality","name":"Versailles","context":"78, Yvelines, Île-de-France"}}]}"""
        const val OSM = """{"lat":"48.8443","lon":"2.3743","name":"Gare de Lyon","display_name":"Gare de Lyon, Paris","address":{"road":"Place Louis-Armand","city":"Paris","postcode":"75012","country_code":"fr"}}"""
    }
}
