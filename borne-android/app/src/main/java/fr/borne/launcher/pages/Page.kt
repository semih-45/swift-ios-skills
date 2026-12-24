package fr.borne.launcher.pages

import android.content.Context
import android.content.Intent
import android.graphics.Outline
import android.provider.Settings
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.TextView
import fr.borne.launcher.MainActivity
import fr.borne.launcher.map.MapView
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Fix
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.centered
import fr.borne.launcher.ui.pressable
import fr.borne.launcher.ui.set
import fr.borne.launcher.ui.show
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u
import fr.borne.launcher.ui.uf

/** Un des écrans accessibles depuis la borne. */
abstract class Page(protected val host: MainActivity) {
    abstract val view: View
    open fun onShow() = Unit
    open fun onHide() = Unit

    /** Chaque seconde tant que l'écran est affiché. */
    open fun onTick() = Unit

    /** Vrai si l'écran a consommé le retour. */
    open fun onBack() = false
}

fun View.roundCorners(radius: Number = 12) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius.uf)
    }
    clipToOutline = true
}

/** Place la voiture : sur le tracé pendant le guidage, à la position brute sinon. */
fun MapView.follow(fix: Fix) {
    val guiding = Nav.guiding
    val p = guiding?.progress
    route = guiding?.route ?: (Nav.state as? Nav.State.Preview)?.route
    if (p != null) {
        routeAlong = p.along
        nextManeuver = p.next
    } else {
        routeAlong = 0.0
        nextManeuver = null
    }
    if (p != null && !p.offRoute && p.offset < 30 && fix.speed > 0.5) onFix(fix, LatLon(p.lat, p.lon), p.bearing)
    else onFix(fix)
}

/** Dit pourquoi la position manque, et mène au bon réglage. */
class GpsNotice(private val host: MainActivity) {
    val view: TextView = host.text("", 22, bold = true, color = Theme.ON_YELLOW, lines = 2).centered().apply {
        background = Plate(Theme.yellow, Theme.ON_YELLOW).pressable()
        setPadding(24.u, 16.u, 24.u, 16.u)
        minimumHeight = 64.u
        setOnClickListener { fix() }
    }

    fun update() {
        val message = when {
            !LocationHub.granted -> "Autoriser la position"
            !LocationHub.gpsEnabled -> "Activer le GPS de la tablette"
            !LocationHub.live -> "Recherche du signal GPS…"
            else -> null
        }
        view.show(message != null)
        if (message != null) view.set(message)
    }

    private fun fix() {
        when {
            !LocationHub.granted -> host.askLocation()
            !LocationHub.gpsEnabled ->
                Apps.start(host as Context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
