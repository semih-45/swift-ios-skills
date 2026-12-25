package fr.borne.launcher.pages

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.map.MapView
import fr.borne.launcher.map.RoadFinder
import fr.borne.launcher.nav.Geocoder
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.Speaker
import fr.borne.launcher.sys.AppEntry
import fr.borne.launcher.sys.Fix
import fr.borne.launcher.sys.Geo
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.Units
import fr.borne.launcher.ui.EtaStrip
import fr.borne.launcher.ui.GuidePlate
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.PlaqueSpot
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.Scale
import fr.borne.launcher.ui.SpeedPlate
import fr.borne.launcher.ui.StreetPlaque
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.Type
import fr.borne.launcher.ui.WRAP
import fr.borne.launcher.ui.button
import fr.borne.launcher.ui.clear
import fr.borne.launcher.ui.column
import fr.borne.launcher.ui.floating
import fr.borne.launcher.ui.icon
import fr.borne.launcher.ui.iconButton
import fr.borne.launcher.ui.picto
import fr.borne.launcher.ui.pressable
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.row
import fr.borne.launcher.ui.show
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u
import fr.borne.launcher.ui.uf
import java.io.IOException
import java.util.concurrent.Executors

/** La carte plein écran : recherche, aperçu du trajet, guidage. */
class MapPage(host: MainActivity) : Page(host) {
    /** À quoi servira l'adresse choisie. */
    enum class Target { GO, HOME, WORK }

    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor { Thread(it, "recherche").apply { isDaemon = true } }

    private val map = MapView(host, interactive = true)
    private val speed = SpeedPlate(host)
    private val plaque = StreetPlaque(host)
    private val plaqueSpot = PlaqueSpot(plaque)
    private val notice = GpsNotice(host)
    private val guide = GuidePlate(host)
    private val eta = EtaStrip(host, if (Scale.narrow) 18 else 26)
    private val voice = host.iconButton(R.drawable.ic_volume, "Voix", fill = Theme.well) { toggleVoice() }
    private val find = host.button("Où aller ?", Theme.plate, Theme.ink, R.drawable.ic_search, 26) { openSearch(Target.GO) }
    private val recenter = host.iconButton(R.drawable.ic_recenter, "Recentrer", Theme.ink, Theme.plate) { map.follow() }
    private val trip: LinearLayout
    private val panel: LinearLayout = host.column()
    private val results: LinearLayout = host.column()
    private val field = EditText(host)

    private var bar: View? = null
    private var list: ScrollView? = null
    private var typing: Rect? = null

    private var searching = false
    private var target = Target.GO
    @Volatile private var request = 0
    private var shownState: Any? = null

    override val view: FrameLayout = FrameLayout(host)

    init {
        view.roundCorners()
        view.put(map, MATCH, MATCH)

        val closer = host.iconButton(R.drawable.ic_plus, "Zoomer") { map.zoomBy(0.8) }
        val wider = host.iconButton(R.drawable.ic_minus, "Dézoomer") { map.zoomBy(-0.8) }
        listOf(closer, wider, find).forEach { it.background = floating().pressable() }
        val zoom = host.column()
            .put(recenter, BUTTON.u, BUTTON.u, bottom = 10.u)
            .put(closer, BUTTON.u, BUTTON.u, bottom = 10.u)
            .put(wider, BUTTON.u, BUTTON.u)
        view.put(zoom, WRAP, WRAP, Gravity.TOP or Gravity.RIGHT, top = 12.u, right = 12.u)
        view.put(find, WRAP, BUTTON.u, Gravity.TOP or Gravity.LEFT, left = 12.u, top = 12.u)
        view.put(guide, if (Scale.portrait) MATCH else SIDE.u, WRAP, Gravity.TOP or Gravity.LEFT, 12.u, 12.u, if (Scale.portrait) 100.u else 0)
        // En portrait la largeur manque pour l'avis et le bouton « Où aller ? » côte à côte.
        view.put(notice.view, WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 14.u, if (Scale.portrait) (BUTTON + 26).u else 14.u, 14.u)

        trip = host.row().apply {
            background = floating()
            setPadding(22.u, 0, 14.u, 0)
        }
        trip.put(eta, 0, WRAP, 1f)
        trip.put(voice, BUTTON.u, BUTTON.u, right = 10.u)
        trip.put(host.iconButton(R.drawable.ic_close, "Arrêter le guidage", Theme.red, Theme.ON_SIGN) { Nav.stop() }, BUTTON.u, BUTTON.u)
        view.put(trip, MATCH, BAR.u, Gravity.BOTTOM, if (Scale.narrow) 12.u else 150.u, 0, 12.u, 24.u)
        view.put(speed, WRAP, BAR.u, Gravity.BOTTOM or Gravity.LEFT, left = 12.u, bottom = 24.u)
        view.put(plaqueSpot, MATCH, WRAP, Gravity.BOTTOM)
        map.overlays = listOf(zoom, find, speed, plaque)

        panel.background = floating()
        panel.isClickable = true
        // En portrait le panneau prend la hauteur de son contenu : la carte s'ajuste une fois celle-ci connue.
        panel.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (Scale.portrait && bottom - top != oldBottom - oldTop) view.post { cover(); frame() }
        }
        view.put(
            panel, if (Scale.portrait) MATCH else SIDE.u, if (Scale.portrait) WRAP else MATCH,
            Gravity.TOP or Gravity.LEFT, 12.u, 12.u, if (Scale.portrait) 12.u else 0, if (Scale.portrait) 0 else 12.u,
        )

        map.listener = object : MapView.Listener {
            override fun onFollowChanged(following: Boolean) = recenter.show(!following && !searching)
            override fun onLongPress(at: LatLon) = goTo(at)
        }
        recenter.visibility = View.GONE
        setupField()
    }

    private fun setupField() = field.apply {
        typeface = Type.regular
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 26.uf)
        setTextColor(Theme.ink)
        setHintTextColor(Theme.inkSoft)
        background = Plate(Theme.well)
        setPadding(20.u, 0, 20.u, 0)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
        // Sans ces drapeaux, le clavier Android remplace tout l'écran en paysage.
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        setOnEditorActionListener { _, _, _ -> search("$text"); true }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                main.removeCallbacks(typed)
                if (searching) main.postDelayed(typed, 350)
            }
        })
    }

    private val typed = Runnable { suggest() }

    /**
     * Clavier ouvert en paysage, il reste à peine le tiers de l'écran : les réponses passent à
     * droite du champ et le panneau tient dans ce qui reste visible, barres d'Android comprises.
     */
    private val onKeyboard = ViewTreeObserver.OnGlobalLayoutListener {
        val seen = Rect().also(view::getWindowVisibleDisplayFrame)
        val (left, top) = IntArray(2).also(view::getLocationOnScreen)
        seen.offset(-left, -top)
        val open = view.height > 0 && seen.bottom < view.height * 0.8f
        seen.intersect(0, 0, view.width, view.height)
        arrange(if (open && searching && !Scale.portrait) seen else null)
    }

    private fun arrange(room: Rect?) {
        if (room == typing) return
        typing = room
        val field = bar ?: return
        val answers = list ?: return
        panel.orientation = if (room == null) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        (panel.layoutParams as FrameLayout.LayoutParams).apply {
            width = if (room == null) SIDE.u else MATCH
            leftMargin = (room?.left ?: 0) + 12.u
            topMargin = (room?.top ?: 0) + 12.u
            rightMargin = if (room == null) 0 else view.width - room.right + 12.u
            height = if (room == null) MATCH else room.height() - 24.u
        }
        (field.layoutParams as LinearLayout.LayoutParams).apply { width = if (room == null) MATCH else 0; weight = if (room == null) 0f else 1f }
        (answers.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (room == null) MATCH else 0
            height = if (room == null) 0 else MATCH
            topMargin = if (room == null) 0 else 10.u
            weight = 1f
        }
        panel.requestLayout()
    }

    // ---- Cycle -----------------------------------------------------------------------------

    override fun onShow() {
        LocationHub.listen(onFix)
        Nav.listen(onNav)
        host.window.decorView.viewTreeObserver.addOnGlobalLayoutListener(onKeyboard)
        shownState = null
        onNav(Nav.state)
        LocationHub.last?.let(onFix)
        onTick()
    }

    override fun onHide() {
        LocationHub.unlisten(onFix)
        Nav.unlisten(onNav)
        host.window.decorView.viewTreeObserver.removeOnGlobalLayoutListener(onKeyboard)
        hideKeyboard()
        if (searching) closeSearch()
        // Quitter un aperçu sans démarrer, c'est y renoncer.
        if (Nav.state is Nav.State.Preview || Nav.state is Nav.State.Failed || Nav.state is Nav.State.Arrived) Nav.stop()
    }

    override fun onTick() {
        speed.update()
        map.live = LocationHub.live
        notice.update()
        if (searching || Nav.state !is Nav.State.Idle) notice.view.show(false)
        if (Nav.guiding != null && !map.following && map.idleMs > 15_000) map.follow()
    }

    override fun onBack(): Boolean {
        if (searching) { closeSearch(); return true }
        if (Nav.state is Nav.State.Preview || Nav.state is Nav.State.Failed || Nav.state is Nav.State.Searching) {
            Nav.stop()
            return true
        }
        return false
    }

    private val onFix: (Fix) -> Unit = { fix ->
        map.follow(fix)
        speed.update()
        plaque.update(RoadFinder.at(fix.lat, fix.lon, fix.bearing))
    }

    private val onNav: (Nav.State) -> Unit = { state ->
        val guiding = state as? Nav.State.Guiding
        if (guiding != null) {
            guide.update(guiding)
            eta.update(guiding)
        }
        // Le guidage change d'état à chaque seconde ; on ne reconstruit l'écran qu'aux vraies étapes.
        val step: Any = if (guiding != null) guiding.route else state
        if (step != shownState) {
            shownState = step
            present(state)
        }
    }

    private fun present(state: Nav.State) {
        val guiding = state is Nav.State.Guiding
        guide.show(guiding)
        trip.show(guiding)
        voice.icon(if (Prefs.voice) R.drawable.ic_volume else R.drawable.ic_mute)
        val destination = when (state) {
            is Nav.State.Guiding -> state.to
            is Nav.State.Preview -> state.to
            is Nav.State.Searching -> state.to
            is Nav.State.Failed -> state.to
            else -> null
        }
        map.pins = destination?.let { listOf(LatLon(it.lat, it.lon)) }.orEmpty()
        map.route = (state as? Nav.State.Guiding)?.route ?: (state as? Nav.State.Preview)?.route
        if (searching && state !is Nav.State.Idle) searching = false
        if (!searching) when (state) {
            is Nav.State.Searching -> { showPreview(state.to, null, null); map.flyTo(LatLon(state.to.lat, state.to.lon), 13.0) }
            is Nav.State.Failed -> showPreview(state.to, null, state.reason)
            is Nav.State.Preview -> { showPreview(state.to, state, null); cover(); frame() }
            is Nav.State.Arrived -> showArrived(state.to)
            else -> { panel.show(false); map.follow() }
        }
        if (guiding) map.follow()
        cover()
    }

    /** Pendant l'aperçu, tout le trajet dans la partie dégagée. */
    private fun frame() { (Nav.state as? Nav.State.Preview)?.let { map.fit(it.route) } }

    private fun cover() {
        val asking = panel.visibility == View.VISIBLE
        val side = !Scale.portrait && (asking || guide.visibility == View.VISIBLE)
        find.show(!asking && guide.visibility != View.VISIBLE)
        plaqueSpot.show(!asking)
        speed.show(!asking || !Scale.portrait)
        map.setCover(
            if (side) (SIDE + 20).u else 0,
            when {
                !Scale.portrait -> 0
                asking -> maxOf(panel.bottom, 300.u)
                guide.visibility == View.VISIBLE -> 160.u
                else -> 0
            },
            if (side) 92.u else 0,
            if (trip.visibility == View.VISIBLE) (BAR + 24).u else 0,
        )
        // Sur un écran étroit la vitesse passe au-dessus de la barre du trajet, à qui il faut toute la largeur.
        val guiding = trip.visibility == View.VISIBLE
        speed.layoutParams = (speed.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = (if (Scale.narrow && guiding) BAR + 36 else 24).u
        }
        // La plaque de rue reste sous la voiture, au milieu de ce qui est dégagé.
        plaqueSpot.taken = if (Scale.narrow) 138.u else 0
        plaqueSpot.layoutParams = (plaqueSpot.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = (if (side) SIDE + 20 else if (Scale.narrow) 12 else 150).u
            rightMargin = (if (side) 92 else if (Scale.narrow) 12 else 150).u
            bottomMargin = (if (guiding) BAR + 36 else 28).u
        }
        recenter.show(!map.following && !asking)
    }

    private fun toggleVoice() {
        Prefs.voice = !Prefs.voice
        if (!Prefs.voice) Speaker.hush()
        voice.icon(if (Prefs.voice) R.drawable.ic_volume else R.drawable.ic_mute)
        host.toast(if (Prefs.voice) "Voix activée" else "Voix coupée")
    }

    // ---- Recherche -------------------------------------------------------------------------

    fun openSearch(purpose: Target) {
        if (Nav.state is Nav.State.Preview || Nav.state is Nav.State.Failed) Nav.stop()
        target = purpose
        searching = true
        tall(true)
        panel.clear()
        // Le champ et la liste resservent d'une recherche à l'autre : on les détache de la précédente.
        (field.parent as? ViewGroup)?.removeView(field)
        (results.parent as? ViewGroup)?.removeView(results)
        field.setText("")
        field.hint = when (purpose) {
            Target.GO -> "Adresse, lieu, ville"
            Target.HOME -> "Adresse de la maison"
            Target.WORK -> "Adresse du travail"
        }
        val head = host.row()
            .put(host.iconButton(R.drawable.ic_back, "Fermer la recherche", fill = 0) { closeSearch() }, 64.u, BUTTON.u)
            .put(field, 0, BUTTON.u, 1f)
        if (Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(host.packageManager) != null) {
            head.put(host.iconButton(R.drawable.ic_mic, "Dicter", fill = Theme.well) { host.dictate { search(it) } }, BUTTON.u, BUTTON.u, left = 8.u)
        }
        panel.put(head, MATCH, WRAP, left = 6.u, top = 10.u, right = 10.u, bottom = 10.u)
        val scroll = ScrollView(host).apply { isVerticalScrollBarEnabled = false; addView(results) }
        panel.put(scroll, MATCH, if (Scale.portrait) 420.u else 0, if (Scale.portrait) 0f else 1f, left = 10.u, right = 10.u, bottom = 10.u)
        bar = head
        list = scroll
        suggestions()
        panel.show(true)
        cover()
        field.requestFocus()
        field.postDelayed({ if (searching) keyboard().showSoftInput(field, 0) }, 150)
    }

    private fun closeSearch() {
        request++
        main.removeCallbacks(typed)
        searching = false
        hideKeyboard()
        arrange(null)
        panel.show(false)
        shownState = null
        onNav(Nav.state)
        cover()
    }

    private fun suggestions() {
        results.clear()
        if (target != Target.GO) {
            LocationHub.last?.takeIf { LocationHub.live }?.let { fix ->
                line(R.drawable.ic_recenter, "Ici, où je suis garé", "Enregistrer la position actuelle") {
                    hideKeyboard()
                    pickPoint(LatLon(fix.lat, fix.lon))
                }
            }
            return
        }
        Prefs.home?.let { place(R.drawable.ic_house, it) }
        Prefs.work?.let { place(R.drawable.ic_work, it) }
        Prefs.recents.forEach { place(R.drawable.ic_recent, it) }
        if (results.childCount == 0) message("Vos dernières destinations s'afficheront ici. Un appui long sur la carte choisit un point.")
    }

    private fun suggest() {
        if (!searching) return
        val text = "${field.text}".trim()
        val mine = ++request
        if (text.length < 3) { suggestions(); return }
        val near = here()
        network.execute {
            if (mine != request) return@execute // une lettre de plus a déjà été tapée
            val found = Geocoder.suggest(text, near)
            main.post {
                if (mine != request || !searching) return@post
                results.clear()
                if (target == Target.GO) Prefs.recents.filter { it.name.contains(text, true) }.take(2).forEach { place(R.drawable.ic_recent, it) }
                found.forEach { place(R.drawable.ic_pin, it) }
                line(R.drawable.ic_search, "Chercher partout", "Magasins, gares, hôtels, étranger") { search(text) }
            }
        }
    }

    fun search(query: String) {
        val text = query.trim()
        if (text.isEmpty()) { suggestions(); return }
        if (field.text.toString() != query) field.setText(query)
        main.removeCallbacks(typed)
        hideKeyboard()
        results.clear()
        message("Recherche de « $text »…")
        val mine = ++request
        val near = here()
        network.execute {
            val found = try { Geocoder.search(text, near) } catch (_: IOException) { null }
            main.post {
                if (mine != request || !searching) return@post
                results.clear()
                when {
                    found == null -> message("Pas de connexion internet. La recherche d'adresse en a besoin ; vos dernières destinations restent disponibles.")
                    found.isEmpty() -> message("Aucun résultat pour « $text ». Ajoutez la ville ou vérifiez l'orthographe.")
                    else -> found.forEach { place(R.drawable.ic_pin, it) }
                }
            }
        }
    }

    private fun here(): LatLon? = LocationHub.last?.let { LatLon(it.lat, it.lon) } ?: Prefs.lastPosition

    private fun message(value: String) {
        results.put(host.text(value, 23, color = Theme.inkSoft, lines = 6), MATCH, WRAP, left = 12.u, top = 14.u, right = 12.u)
    }

    private fun place(icon: Int, place: Place) {
        val distance = here()?.let { Units.distanceText(Geo.distance(it.lat, it.lon, place.lat, place.lon)) }
        line(icon, place.name, listOfNotNull(distance, place.address.ifEmpty { null }).joinToString(" · ")) { pick(place) }
    }

    private fun line(icon: Int, title: String, detail: String, onClick: () -> Unit) {
        val words = host.column()
            .put(host.text(title, 24, bold = true, lines = 2), MATCH, WRAP)
            .put(host.text(detail, 20, color = Theme.inkSoft), MATCH, WRAP, top = 5.u)
        val line = host.row().put(host.picto(icon, Theme.inkSoft), 30.u, 30.u, left = 14.u, right = 18.u).put(words, 0, WRAP, 1f)
        line.background = Plate(0).pressable()
        line.contentDescription = title
        line.setOnClickListener { onClick() }
        line.minimumHeight = 82.u
        line.setPadding(0, 8.u, 0, 8.u)
        results.put(line, MATCH, WRAP)
    }

    private fun pick(place: Place) {
        hideKeyboard()
        when (target) {
            Target.GO -> { closeSearch(); host.guide(place) }
            Target.HOME, Target.WORK -> save(place, target)
        }
    }

    private fun save(place: Place, target: Target) {
        val name = if (target == Target.HOME) "Maison" else "Travail"
        val full = listOf(place.name, place.address).filter { it.isNotEmpty() }.joinToString(", ")
        val saved = place.copy(name = name, address = full)
        if (target == Target.HOME) Prefs.home = saved else Prefs.work = saved
        host.toast(if (target == Target.HOME) "Maison enregistrée" else "Travail enregistré")
        closeSearch()
        host.go(if (Prefs.setupSeen) PageId.HOME else PageId.SETUP)
    }

    private fun pickPoint(at: LatLon) = locate(at) { save(it, target) }

    private fun goTo(at: LatLon) {
        if (Nav.guiding != null) return
        if (searching && target != Target.GO) { pickPoint(at); return }
        locate(at) { host.guide(it) }
    }

    private fun locate(at: LatLon, done: (Place) -> Unit) = network.execute {
        val found = Geocoder.reverse(at) ?: Place("Point sur la carte", "", at.lat, at.lon)
        main.post { done(found) }
    }

    // ---- Aperçu et arrivée -----------------------------------------------------------------

    private fun showPreview(to: Place, ready: Nav.State.Preview?, error: String?) {
        arrange(null)
        tall(true)
        panel.clear()
        val head = host.row()
            .put(host.iconButton(R.drawable.ic_back, "Annuler", fill = 0) { Nav.stop() }, 64.u, BUTTON.u)
            .put(host.text(to.name, 28, bold = true, lines = 2), 0, WRAP, 1f, right = 18.u)
        panel.put(head, MATCH, WRAP, left = 6.u, top = 10.u)
        if (to.address.isNotEmpty()) {
            panel.put(host.text(to.address, 21, color = Theme.inkSoft, lines = 2), MATCH, WRAP, left = 24.u, right = 20.u, top = 2.u)
        }
        when {
            error != null -> {
                panel.put(host.text(error, 23, lines = 6), MATCH, WRAP, left = 24.u, right = 20.u, top = 24.u)
                grow()
                panel.put(host.button("Réessayer", Theme.ink, Theme.plate, R.drawable.ic_refresh) { Nav.preview(to) }, MATCH, 84.u, left = 14.u, right = 14.u, bottom = 10.u)
            }
            ready == null -> {
                panel.put(host.text("Calcul de l'itinéraire…", 24), MATCH, WRAP, left = 24.u, right = 20.u, top = 24.u)
                grow()
            }
            else -> {
                val seconds = ready.route.duration
                panel.put(host.text(Units.duration(seconds), 54, bold = true), MATCH, WRAP, left = 24.u, top = 24.u)
                val arrival = Units.clock(System.currentTimeMillis() + (seconds * 1000).toLong())
                panel.put(
                    host.text("${Units.distanceText(ready.route.length)} · arrivée à $arrival", 24),
                    MATCH, WRAP, left = 24.u, top = 8.u,
                )
                panel.put(host.text("Sans info trafic", 19, color = Theme.inkSoft), MATCH, WRAP, left = 24.u, top = 6.u)
                grow()
                panel.put(host.button("Démarrer", Theme.green, Theme.ON_SIGN, R.drawable.ic_recenter, 30) { Nav.start() }, MATCH, 96.u, left = 14.u, right = 14.u, bottom = 10.u)
            }
        }
        val others = Gps.apps
        val foot = host.row()
        if (others.isNotEmpty()) {
            foot.put(host.button(if (others.size == 1) others[0].label else "Autre GPS", size = 22) { openWith(to, others) }, 0, BUTTON.u, 1f, right = 8.u)
        }
        foot.put(host.button("Enregistrer", icon = R.drawable.ic_star, size = 22) { saveAs(to) }, 0, BUTTON.u, 1f)
        panel.put(foot, MATCH, WRAP, left = 14.u, right = 14.u, bottom = 14.u)
        panel.show(true)
    }

    private fun grow() = panel.put(View(host), 1, if (Scale.portrait) 20.u else 0, if (Scale.portrait) 0f else 1f)

    private fun openWith(to: Place, others: List<AppEntry>) {
        if (others.size == 1) { host.leaveFor(others[0], to); return }
        host.sheet("Guider avec") { others.forEach { app -> option(app.label, image = app.icon) { host.leaveFor(app, to) } } }
    }

    private fun saveAs(place: Place) = host.sheet("Enregistrer ce lieu") {
        val full = listOf(place.name, place.address).filter { it.isNotEmpty() }.joinToString(", ")
        note(full)
        option("Maison", icon = R.drawable.ic_house) { Prefs.home = place.copy(name = "Maison", address = full); host.toast("Maison enregistrée") }
        option("Travail", icon = R.drawable.ic_work) { Prefs.work = place.copy(name = "Travail", address = full); host.toast("Travail enregistré") }
    }

    /** Toute la hauteur pour chercher ou choisir ; à l'arrivée, juste le nécessaire : on regarde où se garer. */
    private fun tall(on: Boolean) {
        if (!Scale.portrait) panel.layoutParams = panel.layoutParams.apply { height = if (on) MATCH else WRAP }
    }

    private fun showArrived(to: Place) {
        arrange(null)
        tall(false)
        panel.clear()
        panel.put(host.picto(R.drawable.ic_flag, Theme.good), 64.u, 64.u, left = 24.u, top = 28.u)
        panel.put(host.text("Vous êtes à destination", 32, bold = true), MATCH, WRAP, left = 24.u, top = 20.u)
        panel.put(host.text(to.name, 25, lines = 2), MATCH, WRAP, left = 24.u, right = 20.u, top = 8.u, bottom = 26.u)
        panel.put(host.button("Terminer", Theme.ink, Theme.plate) { Nav.stop() }, MATCH, 84.u, left = 14.u, right = 14.u, bottom = 14.u)
        panel.show(true)
    }

    private fun keyboard() = host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun hideKeyboard() {
        keyboard().hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
    }

    private companion object {
        const val SIDE = 430
        const val BUTTON = 76
        const val BAR = 104
    }
}
