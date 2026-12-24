package fr.borne.launcher.pages

import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.music.Library
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.MiniBorne
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.WRAP
import fr.borne.launcher.ui.button
import fr.borne.launcher.ui.clear
import fr.borne.launcher.ui.column
import fr.borne.launcher.ui.picto
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.row
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u

/** Première ouverture : ce que Borne demande, pourquoi, et où l'on en est. */
class SetupPage(host: MainActivity) : Page(host) {
    private val steps: LinearLayout = host.column()

    override val view: View = host.column().apply {
        val head = host.row()
            .put(host.text("Mise en route", 32, bold = true), 0, WRAP, 1f, left = 8.u)
            .put(host.button("Terminer", Theme.green, Theme.ON_SIGN, size = 25) { Prefs.setupSeen = true; host.go(PageId.HOME) }, WRAP, 72.u)
        put(head, MATCH, WRAP, bottom = 4.u)
        put(host.text("À faire une fois, voiture à l'arrêt.", 23), MATCH, WRAP, left = 8.u, bottom = 14.u)
        put(ScrollView(host).apply { isVerticalScrollBarEnabled = false; addView(steps) }, MATCH, 0, 1f)
    }

    override fun onShow() { Apps.listen(onApps); fill() }
    override fun onHide() = Apps.unlisten(onApps)

    /** Waze vient peut-être de s'installer. */
    private val onApps: () -> Unit = ::fill

    /** Rappelé au retour d'un réglage Android. */
    fun fill() {
        steps.clear()
        step(R.drawable.ic_recenter, "Position", "Pour la carte, le guidage et la vitesse", LocationHub.granted, "Autoriser") { host.askLocation() }
        if (Gps.wantsWaze) step(R.drawable.ic_map, "Waze", waze(), Gps.hasWaze, "Installer") { host.installWaze() }
        Gps.outside?.takeIf { Prefs.miniBorne && Build.VERSION.SDK_INT >= 23 && MiniBorne.possible(host) }?.let {
            step(R.drawable.ic_pin, "Petite borne", "Reste posée sur ${it.label} pour revenir ici et commander la musique. Dans la liste, activez Borne.", MiniBorne.allowed(host), "Autoriser") { host.askOverlay() }
        }
        step(R.drawable.ic_music, "Musique", "Pour lire la tablette et les clés USB", Library.granted, "Autoriser") { host.askMusic() }
        step(R.drawable.ic_album, "Autres applis musicales", "Pour piloter Spotify, Deezer ou la radio depuis l'accueil. Dans la liste, activez Borne.", MediaHub.granted, "Autoriser") { host.askMediaAccess() }
        step(R.drawable.ic_borne, "Ouvrir au démarrage", "Choisissez Borne comme écran d'accueil : elle s'affichera dès que la tablette s'allume.", Apps.isHome(host), "Choisir") { host.askHome() }
        step(R.drawable.ic_house, "Maison", "Pour rentrer en deux touches", Prefs.home != null, "Ajouter") { host.openSearch(MapPage.Target.HOME) }
    }

    private fun waze(): String {
        val own = "Sans elle, Borne guide avec sa propre carte."
        return if (Gps.hasWaze) "Guide avec le trafic et les alertes"
        else if (Build.VERSION.SDK_INT >= Gps.WAZE_SINCE) "Pour guider avec le trafic et les alertes. $own"
        else "Waze demande Android 10, cette tablette a Android ${Build.VERSION.RELEASE}. $own"
    }

    private fun step(icon: Int, title: String, why: String, done: Boolean, action: String, onClick: () -> Unit) {
        val words = host.column()
            .put(host.text(title, 26, bold = true), WRAP, WRAP)
            .put(host.text(why, 20, color = Theme.inkSoft, lines = 3), WRAP, WRAP, top = 5.u)
        val line = host.row().apply {
            background = Plate(Theme.plate)
            setPadding(22.u, 12.u, 14.u, 12.u)
            minimumHeight = 92.u
            put(host.picto(icon, Theme.ink), 38.u, 38.u, right = 22.u)
            put(words, 0, WRAP, 1f, right = 16.u)
        }
        if (done) {
            val ok = host.row().put(host.picto(R.drawable.ic_check, Theme.good), 34.u, 34.u, right = 10.u)
                .put(host.text("Fait", 24, bold = true, color = Theme.good), WRAP, WRAP)
            ok.gravity = Gravity.CENTER
            line.put(ok, 170.u, 72.u)
        } else {
            line.put(host.button(action, Theme.ink, Theme.plate, size = 23) { onClick() }, 170.u, 72.u)
        }
        steps.put(line, MATCH, WRAP, bottom = 10.u)
    }
}
