package fr.borne.launcher.pages

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.map.MapView
import fr.borne.launcher.map.RoadFinder
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.NowPlaying
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Fix
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.ui.EtaStrip
import fr.borne.launcher.ui.GuidePlate
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.MusicCard
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.Scale
import fr.borne.launcher.ui.SignView
import fr.borne.launcher.ui.SpeedPlate
import fr.borne.launcher.ui.StreetPlaque
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.WRAP
import fr.borne.launcher.ui.button
import fr.borne.launcher.ui.clear
import fr.borne.launcher.ui.column
import fr.borne.launcher.ui.floating
import fr.borne.launcher.ui.iconButton
import fr.borne.launcher.ui.picto
import fr.borne.launcher.ui.pressable
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.row
import fr.borne.launcher.ui.show
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u

/** L'accueil : la carte, la musique, les destinations habituelles et quatre applis. */
class HomePage(host: MainActivity) : Page(host) {
    private val map = MapView(host, interactive = false)
    private val speed = SpeedPlate(host)
    private val plaque = StreetPlaque(host)
    private val notice = GpsNotice(host)
    private val outside: LinearLayout = host.row()
    private val guide = GuidePlate(host)
    private val music = MusicCard(host, wide = Scale.portrait) { host.go(PageId.MUSIC) }
    private val lower: LinearLayout = host.column()
    private val shortcuts: LinearLayout = host.row()
    private val eta = EtaStrip(host)
    private val signs = ArrayList<Pair<SignView, Place>>()
    private var wasGuiding: Boolean? = null

    override val view: View = build()

    private fun build(): View {
        val card = FrameLayout(host).apply {
            roundCorners()
            contentDescription = "Carte"
            setOnClickListener { host.openMap() }
        }
        card.put(map, MATCH, MATCH)
        map.overlays = listOf(speed, plaque)
        card.put(guide, MATCH, WRAP, Gravity.TOP, 10.u, 10.u, 10.u)
        card.put(notice.view, WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 14.u, 14.u, 14.u)
        card.put(outside, WRAP, 72.u, Gravity.TOP or Gravity.RIGHT, top = 10.u, right = 10.u)
        outside.background = floating().pressable()
        outside.setPadding(14.u, 0, 20.u, 0)
        outside.setOnClickListener { host.openMap() }
        card.put(speed, WRAP, WRAP, Gravity.BOTTOM or Gravity.LEFT, left = 12.u, bottom = 24.u)
        card.put(plaque, WRAP, WRAP, Gravity.BOTTOM or Gravity.RIGHT, left = 142.u, right = 12.u, bottom = 28.u)

        // En portrait tout se couche sous la carte, qui garde la moitié de l'écran.
        val side = host.column()
            .put(music, MATCH, if (Scale.portrait) WRAP else 0, if (Scale.portrait) 0f else 1f)
            .put(lower, MATCH, WRAP, top = GAP.u)
            .put(shortcuts, MATCH, 112.u, top = GAP.u)
        return if (Scale.portrait) {
            lower.orientation = LinearLayout.HORIZONTAL
            host.column().put(card, MATCH, 0, 1f).put(side, MATCH, WRAP, top = GAP.u)
        } else {
            val width = (host.stageWidth * 0.42f).toInt().coerceIn(364.u, 470.u)
            host.row().put(card, 0, MATCH, 1f, right = GAP.u).put(side, width, MATCH)
        }
    }

    override fun onShow() {
        LocationHub.listen(onFix)
        Nav.listen(onNav)
        MediaHub.listen(onMusic)
        Apps.listen(onApps)
        map.follow()
        wasGuiding = null
        onNav(Nav.state)
        onMusic(MediaHub.now)
        onApps()
        LocationHub.last?.let(onFix)
        onTick()
    }

    override fun onHide() {
        LocationHub.unlisten(onFix)
        Nav.unlisten(onNav)
        MediaHub.unlisten(onMusic)
        Apps.unlisten(onApps)
    }

    override fun onTick() {
        notice.update()
        speed.update()
        map.live = LocationHub.live
        music.tick()
    }

    private val onFix: (Fix) -> Unit = { fix ->
        map.follow(fix)
        speed.update()
        plaque.update(RoadFinder.at(fix.lat, fix.lon, fix.bearing))
        signs.forEach { (sign, place) -> sign.update(fix.lat, fix.lon, fix.bearing, place.lat, place.lon) }
    }

    private val onMusic: (NowPlaying?) -> Unit = { music.update(it) }

    private val onNav: (Nav.State) -> Unit = { state ->
        val guiding = state as? Nav.State.Guiding
        guide.show(guiding != null)
        if (guiding != null) {
            guide.update(guiding)
            eta.update(guiding)
        } else {
            map.route = null
        }
        map.pins = guiding?.let { listOf(fr.borne.launcher.sys.LatLon(it.to.lat, it.to.lon)) }.orEmpty()
        map.setCover(0, if (guiding != null) 144.u else 0, 0, if (guiding != null) 60.u else 0)
        if (wasGuiding != (guiding != null)) {
            wasGuiding = guiding != null
            fillLower(guiding)
            showOutside()
        }
    }

    /** Le plan de l'accueil n'est qu'un aperçu : la plaque dit quelle appli s'ouvre quand on le touche. */
    private fun showOutside() {
        val app = Gps.outside.takeIf { Nav.guiding == null }
        outside.clear()
        outside.show(app != null)
        if (app != null) {
            outside.contentDescription = "Ouvrir ${app.label}"
            outside.put(ImageView(host).apply { setImageDrawable(app.icon) }, 46.u, 46.u, right = 12.u)
            outside.put(host.text(app.label, 26, bold = true), WRAP, WRAP)
            outside.measure(0, 0)
        }
        (notice.view.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = Gravity.TOP or if (app == null) Gravity.CENTER_HORIZONTAL else Gravity.LEFT
            rightMargin = if (app == null) 14.u else outside.measuredWidth + 22.u
        }
        notice.view.requestLayout()
    }

    /** Sous la musique : le trajet en cours, ou les panneaux de destination. */
    private fun fillLower(guiding: Nav.State.Guiding?) {
        lower.clear()
        signs.clear()
        music.compact(guiding != null && !Scale.portrait)
        if (guiding != null) {
            (eta.parent as? android.view.ViewGroup)?.removeView(eta)
            val panel = host.column()
                .put(host.text(guiding.to.name, 25, bold = true), MATCH, WRAP)
                .put(eta, MATCH, WRAP, top = 10.u)
            panel.background = Plate(Theme.plate).pressable()
            panel.setPadding(20.u, 16.u, 20.u, 16.u)
            panel.setOnClickListener { host.go(PageId.MAP) }
            if (Scale.portrait) {
                lower.put(panel, 0, WRAP, 1f)
                lower.put(host.iconButton(R.drawable.ic_close, "Arrêter le guidage", Theme.red, Theme.ON_SIGN, pad = 36) { Nav.stop() }, 104.u, MATCH, left = 8.u)
            } else {
                lower.put(panel, MATCH, WRAP)
                lower.put(host.button("Arrêter le guidage", Theme.red, Theme.ON_SIGN, R.drawable.ic_close, 23) { Nav.stop() }, MATCH, 66.u, top = 8.u)
            }
            return
        }
        val resume = Prefs.resume
        // Un trajet coupé en rentrant mène déjà à la maison : la seconde place revient au travail.
        val homeward = resume != null && Prefs.home?.near(resume) == true
        if (resume != null) sign(resume.name, R.drawable.ic_flag, resume, null)
        if (!homeward) sign("Maison", R.drawable.ic_house, Prefs.home, MapPage.Target.HOME)
        if (resume == null || homeward) sign("Travail", R.drawable.ic_work, Prefs.work, MapPage.Target.WORK)
    }

    private fun sign(name: String, icon: Int, place: Place?, target: MapPage.Target?) {
        if (place == null) {
            val label = if (target == MapPage.Target.HOME) "Ajouter la maison" else "Ajouter le travail"
            val sign = SignView(host, label, icon, empty = true)
            sign.setOnClickListener { host.openSearch(target ?: MapPage.Target.GO) }
            stack(sign)
            return
        }
        val sign = SignView(host, name, icon, over = if (target == null) "Reprendre" else null)
        sign.setOnClickListener { host.guide(place) }
        sign.setOnLongClickListener {
            host.sheet(name) {
                if (place.address.isNotEmpty()) note(place.address)
                if (target != null) option("Changer l'adresse", icon = R.drawable.ic_search) { host.openSearch(target) }
                option(if (target == null) "Oublier ce trajet" else "Supprimer", icon = R.drawable.ic_trash) {
                    when (target) {
                        MapPage.Target.HOME -> Prefs.home = null
                        MapPage.Target.WORK -> Prefs.work = null
                        else -> Prefs.resume = null
                    }
                    fillLower(null)
                }
            }
            true
        }
        stack(sign)
        signs.add(sign to place)
        val fix = LocationHub.last
        sign.update(fix?.lat ?: Prefs.lastLat, fix?.lon ?: Prefs.lastLon, fix?.bearing, place.lat, place.lon)
    }

    private fun stack(sign: SignView) {
        val gap = if (lower.childCount > 0) 10.u else 0
        if (Scale.portrait) lower.put(sign, 0, WRAP, 1f, left = gap) else lower.put(sign, MATCH, WRAP, top = gap)
    }

    private val onApps: () -> Unit = {
        showOutside()
        shortcuts.clear()
        val pinned = Apps.pinned()
        for (i in 0 until 4) {
            val entry = pinned.getOrNull(i)
            val cell = host.column().apply {
                gravity = Gravity.CENTER
                background = Plate(Theme.plate).pressable()
            }
            if (entry != null) {
                cell.put(ImageView(host).apply { setImageDrawable(entry.icon) }, 58.u, 58.u)
                cell.put(host.text(entry.label, 16), WRAP, WRAP, top = 8.u, left = 5.u, right = 5.u)
                cell.contentDescription = entry.label
                cell.setOnClickListener { host.launch(entry) }
                cell.setOnLongClickListener { host.appMenu(entry); true }
            } else if (Apps.loaded) {
                cell.alpha = 0.55f
                cell.put(host.picto(R.drawable.ic_plus, Theme.inkSoft), 34.u, 34.u)
                cell.contentDescription = "Ajouter une appli"
                cell.setOnClickListener { host.pickShortcut() }
            }
            shortcuts.put(cell, 0, MATCH, 1f, left = if (i == 0) 0 else 8.u)
        }
    }

    private companion object { const val GAP = 12 }
}
