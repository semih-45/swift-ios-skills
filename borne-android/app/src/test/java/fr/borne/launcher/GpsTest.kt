package fr.borne.launcher

import android.Manifest
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.NotificationAccess
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.RoadService
import fr.borne.launcher.sys.AppEntry
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.ui.MiniBorne
import fr.borne.launcher.ui.PageId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowSettings
import java.io.IOException
import java.time.Duration

/** Waze à la place de la carte de Borne : ce qu'on lui envoie, ce qui l'accompagne, et comment on en revient. */
@Suppress("DEPRECATION") // les rôles d'essai de Robolectric
@RunWith(RobolectricTestRunner::class)
class GpsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val host get() = control.get()
    private lateinit var control: ActivityController<MainActivity>
    private lateinit var real: (String, Int) -> ByteArray
    private val roles get() = shadowOf(app.getSystemService(RoleManager::class.java))

    // Tout près du méridien de Greenwich, là où un nombre mal écrit deviendrait « 4.0E-4 ».
    private val house = Place("Maison", "3 rue du Port, 14150 Ouistreham", 49.2756, 0.0004)

    @Before fun prepare() {
        real = Http.transport
        Http.transport = { _, _ -> throw IOException("pas de réseau") }
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        LocationHub.reset()
        ShadowSettings.setCanDrawOverlays(true)
        roles.addAvailableRole(RoleManager.ROLE_HOME)
        Prefs.setupSeen = true
        Prefs.home = house
        Prefs.gps = null
        Prefs.recents = emptyList()
        RuntimeEnvironment.setQualifiers("fr-w1024dp-h600dp-land-mdpi")
    }

    @After fun restore() {
        Http.transport = real
        MiniBorne.hide()
        Nav.stop()
        if (::control.isInitialized) control.pause().stop().destroy()
    }

    private fun open(vararg guides: AppEntry) {
        Fixtures.apps(*guides)
        control = Robolectric.buildActivity(MainActivity::class.java).setup()
        rest(300)
        sent()
    }

    @Test fun carteOuvreWaze() {
        open(Fixtures.waze)
        press("Carte")
        val intent = sent()!!
        assertEquals(Fixtures.waze.component, intent.component)
        assertEquals(RoadService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }

    @Test fun maisonPartVersWazeAvecSesCoordonnees() {
        open(Fixtures.waze)
        press("Maison")
        val intent = sent()!!
        assertEquals("https://waze.com/ul?ll=49.275600,0.000400&navigate=yes", intent.dataString)
        assertEquals("com.waze", intent.`package`)
        assertEquals(listOf("Maison"), Prefs.recents.map { it.name })
        assertTrue(Nav.state is Nav.State.Idle)
    }

    @Test fun sansWazeBorneGuideElleMeme() {
        open()
        press("Maison")
        assertNull(sent())
        assertFalse(Nav.state is Nav.State.Idle)
        assertNull(mini())
    }

    /** Tablette coupée en rentrant : « Reprendre » mène déjà à la maison, le travail garde son panneau. */
    @Test fun unTrajetCoupeNAffichePasDeuxFoisLeMemeLieu() {
        Prefs.work = Place("Travail", "", 49.1829, -0.3707)
        Prefs.resume = house
        open()
        assertNotNull(find("Reprendre : Maison"))
        assertNull(find("Maison"))
        assertNotNull(find("Travail"))

        Prefs.resume = Prefs.work
        host.go(PageId.HOME, true)
        assertNotNull(find("Reprendre : Travail"))
        assertNotNull(find("Maison"))
        assertNull(find("Travail"))
    }

    @Test fun laCarteDeBorneResteUnChoix() {
        open(Fixtures.waze)
        assertEquals(Fixtures.waze, Gps.outside)
        Gps.outside = null
        press("Carte")
        assertNull(sent())
        assertNotNull(find("Où aller ?"))
        // « Installer Waze » revient au choix automatique.
        Gps.wantWaze()
        assertEquals(Fixtures.waze, Gps.outside)
        // Choisie puis désinstallée : Borne reprend la main.
        Fixtures.apps()
        assertNull(Gps.outside)
    }

    @Test fun uneAppliQuiNeSOuvrePasNeLaisseRienTrainer() {
        open(Fixtures.waze)
        shadowOf(app).checkActivities(true)
        press("Maison")
        assertNull(sent())
        assertTrue(Prefs.recents.isEmpty())
        control.pause().stop()
        assertNull(mini())
    }

    @Test fun laPetiteBorneAccompagneWazePuisSEfface() {
        open(Fixtures.waze)
        press("Carte")
        assertNull("Rien par-dessus Borne elle-même", mini())
        control.pause().stop()
        rest(200)
        val borne = mini()!!
        assertEquals(1f, borne.alpha)
        assertEquals(View.GONE, find("Lecture", borne)!!.visibility)
        MediaHub.show(Fixtures.playing())
        assertEquals(View.VISIBLE, find("Pause", borne)!!.visibility)

        sent()
        find("Revenir à Borne", borne)!!.performClick()
        assertEquals(ComponentName(app, MainActivity::class.java), sent()!!.component)
        control.restart().start().resume()
        assertNull(mini())

        // Une autre appli, elle, s'ouvre sans rien par-dessus.
        host.launch(Apps.all[0])
        control.pause().stop()
        assertNull(mini())
    }

    @Test fun laPetiteBorneSeDeplaceEtSEnSouvient() {
        open(Fixtures.waze)
        press("Carte")
        sent()
        control.pause().stop()
        rest(200)
        val borne = mini()!!
        val spot = borne.layoutParams as WindowManager.LayoutParams
        assertTrue(spot.x < 100)
        drag(borne, 700f, 500f)
        assertTrue("à droite : ${spot.x}", spot.x > 1024 - 100)
        assertTrue(Prefs.miniRight)
        assertEquals(1f, Prefs.miniHeight, 0.01f)
        assertNull("Glisser n'est pas toucher", sent())
        MiniBorne.hide()
        MiniBorne.show(app)
        rest(200)
        assertEquals(spot.x, (mini()!!.layoutParams as WindowManager.LayoutParams).x)
    }

    @Test fun borneSeRappelleParLeBoutonAccueilQuandElleLEst() {
        assertEquals(ComponentName(app, MainActivity::class.java), Apps.borne(app).component)
        roles.addHeldRole(RoleManager.ROLE_HOME)
        val home = Apps.borne(app)
        assertNull(home.component)
        assertTrue(home.hasCategory(Intent.CATEGORY_HOME))
    }

    @Test fun unAccesBloqueParAndroidSExplique() {
        open(Fixtures.waze)
        host.askMediaAccess()
        assertEquals("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", sent()!!.action)
        assertNull("Rien tant qu'on n'est pas revenu", find(blocked))
        leaveAndReturn()
        assertNotNull(find(blocked))
        press("Infos de Borne")
        val details = sent()!!
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
        assertEquals("package:${app.packageName}", details.dataString)
        leaveAndReturn()
        assertNull("Une seule fois par demande", find(blocked))

        // Android a pu fermer Borne pendant ce temps : l'explication attend quand même.
        host.askMediaAccess()
        val kept = Bundle()
        control.pause().stop().saveInstanceState(kept).destroy()
        control = Robolectric.buildActivity(MainActivity::class.java).setup(kept)
        rest(300)
        assertNotNull(find(blocked))
    }

    @Test fun unAccesAccordeNeDemandeAucuneExplication() {
        open(Fixtures.waze)
        host.askMediaAccess()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ComponentName(app, NotificationAccess::class.java).flattenToString())
        leaveAndReturn()
        assertNull(find(blocked))
        // La petite borne n'est bloquée qu'à partir d'Android 15 : ici, l'accès est simplement resté fermé.
        ShadowSettings.setCanDrawOverlays(false)
        host.askOverlay()
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, sent()!!.action)
        leaveAndReturn()
        assertNull(find(blocked))
    }

    @Test fun uneSeuleBorneALaFois() {
        open()
        val second = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertTrue(host.isFinishing)
        assertFalse(second.get().isFinishing)
        second.pause().stop().destroy()
    }

    @Test fun leGPSSeReposeVoitureGareeEcranEteint() {
        val screen = shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager)
        fun running() = Fixtures.peek(LocationHub, "running") as Boolean
        LocationHub.acquire(this)
        try {
            screen.turnScreenOn(false)
            // On roule écran éteint : le compteur continue.
            repeat(80) {
                LocationHub.publish(48.0 + it * 0.001, 2.0, 20.0, 0.0, 5.0, SystemClock.elapsedRealtime())
                rest(30_000)
            }
            assertTrue(running())
            rest(32 * 60_000L)
            assertFalse(running())
            screen.turnScreenOn(true)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
            rest(10)
            assertTrue(running())
        } finally {
            LocationHub.release(this)
        }
    }

    // ---- Outils ----------------------------------------------------------------------------

    private val blocked = "Interrupteur grisé\u00A0?"

    private fun leaveAndReturn() {
        control.pause().stop().restart().start().resume()
        rest(200)
    }

    private fun mini() = MiniBorne::class.java.getDeclaredField("up").apply { isAccessible = true }.get(null) as View?

    /** La dernière appli demandée à Android depuis la fois précédente. */
    private fun sent(): Intent? = generateSequence { shadowOf(app).nextStartedActivity }.toList().firstOrNull()

    private fun find(name: String, under: View = host.window.decorView): View? = when {
        under.contentDescription == name || (under as? TextView)?.text?.toString() == name -> under
        under is ViewGroup -> (0 until under.childCount).firstNotNullOfOrNull { find(name, under.getChildAt(it)) }
        else -> null
    }

    /** Touche ce qui porte ce nom, à l'écran ou, pour « Carte », sur la borne : l'accueil a la même. */
    private fun press(name: String) {
        val under = if (name == "Carte") Fixtures.peek(host, "dock") as View else host.window.decorView
        var view: View? = find(name, under) ?: error("absent : $name")
        while (view != null && !view.performClick()) view = view.parent as? View
        rest(200)
    }

    private fun drag(view: View, dx: Float, dy: Float) {
        val down = SystemClock.uptimeMillis()
        for (i in 0..10) {
            val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; 10 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
            view.dispatchTouchEvent(MotionEvent.obtain(down, down + i * 16, action, 39f + dx * i / 10, 39f + dy * i / 10, 0))
            rest(16)
        }
        rest(400)
    }

    private fun rest(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
}
