package fr.borne.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import fr.borne.launcher.music.Library
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.RoadService
import fr.borne.launcher.pages.AppsPage
import fr.borne.launcher.pages.HomePage
import fr.borne.launcher.pages.MapPage
import fr.borne.launcher.pages.MusicPage
import fr.borne.launcher.pages.Page
import fr.borne.launcher.pages.SettingsPage
import fr.borne.launcher.pages.SetupPage
import fr.borne.launcher.sys.AppEntry
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.Trip
import fr.borne.launcher.sys.Units
import fr.borne.launcher.ui.Dock
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.MiniBorne
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.Scale
import fr.borne.launcher.ui.Sheet
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.u

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var stage: FrameLayout
    private lateinit var dock: Dock
    private val pages = HashMap<PageId, Page>()
    private var page: Page? = null
    private var current = PageId.HOME
    private var sheet: Sheet? = null
    private var visible = false
    private var keyboardUp = false
    private var builtWidth = 0
    private var builtHeight = 0
    private var builtNight = false
    private var onDictated: ((String) -> Unit)? = null
    private var asked: Access? = null
    private val main = Handler(Looper.getMainLooper())

    /** Largeur offerte aux écrans, une fois la borne posée. */
    var stageWidth = 0
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        current = state?.getString("page")?.let { name -> PageId.entries.firstOrNull { it.name == name } }
            ?: if (Prefs.setupSeen) PageId.HOME else PageId.SETUP
        asked = state?.getString("asked")?.let(Access::valueOf)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // L'échelle dépend de la taille réelle : on ne construit l'interface qu'une fois celle-ci connue.
        root = object : FrameLayout(this) {
            override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
                super.onSizeChanged(w, h, oldW, oldH)
                if (w != builtWidth || h != builtHeight) main.post { build() }
            }
        }
        setContentView(root)
        root.viewTreeObserver.addOnGlobalLayoutListener(::watchKeyboard)
        applySystemBars()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("page", current.name)
        out.putString("asked", asked?.name)
        super.onSaveInstanceState(out)
    }

    // ---- Construction ----------------------------------------------------------------------

    private fun build() {
        val w = root.width - root.paddingLeft - root.paddingRight
        val h = root.height - root.paddingTop - root.paddingBottom
        if (w <= 0 || h <= 0) return
        builtWidth = root.width
        builtHeight = root.height
        Scale.update(w, h)
        Theme.refresh()
        builtNight = Theme.night
        page?.onHide()
        page = null
        pages.clear()
        sheet = null
        root.removeAllViews()
        root.setBackgroundColor(Theme.ground)

        stage = FrameLayout(this)
        dock = Dock(this, ::select, ::holdMap, ::holdPhone, ::showTrip)
        val thick = Dock.THICKNESS.u
        val gap = 12.u
        if (Scale.portrait) {
            stageWidth = w - 2 * gap
            root.put(stage, MATCH, MATCH, left = gap, top = gap, right = gap, bottom = thick + gap)
            root.put(dock, MATCH, thick, Gravity.BOTTOM, left = gap)
        } else {
            stageWidth = w - thick - 3 * gap
            val right = Prefs.dockRight
            root.put(
                stage, MATCH, MATCH, left = if (right) gap else thick + 2 * gap, top = gap,
                right = if (right) thick + 2 * gap else gap, bottom = gap,
            )
            root.put(dock, thick, MATCH, if (right) Gravity.RIGHT else Gravity.LEFT, left = gap, top = gap, right = gap)
        }
        go(current, true)
        checkAccess()
    }

    /** Reconstruit tout après un changement de couleurs. */
    fun restyle() {
        builtWidth = 0
        build()
    }

    private fun make(id: PageId): Page = when (id) {
        PageId.MAP -> MapPage(this)
        PageId.MUSIC -> MusicPage(this)
        PageId.APPS -> AppsPage(this)
        PageId.SETTINGS -> SettingsPage(this)
        PageId.SETUP -> SetupPage(this)
        else -> HomePage(this)
    }

    fun go(id: PageId, fresh: Boolean = false) {
        if (builtWidth == 0) { current = id; return }
        closeSheet()
        if (id == current && page != null && !fresh) return
        page?.onHide()
        stage.removeAllViews()
        current = id
        // Les réglages et la mise en route reflètent un état : on les refait à chaque visite.
        if (id == PageId.SETTINGS || id == PageId.SETUP || fresh) pages.remove(id)
        val next = pages.getOrPut(id) { make(id) }
        page = next
        stage.put(next.view, MATCH, MATCH)
        dock.select(if (id == PageId.SETTINGS || id == PageId.SETUP) PageId.APPS else id)
        if (visible) next.onShow()
        // À l'ouverture, l'écran est complet dès la première image : un fondu montrerait du vide sur une tablette lente.
        if (fresh) return
        next.view.alpha = 0f
        next.view.animate().alpha(1f).setDuration(140).start()
    }

    private fun select(id: PageId) = when (id) {
        PageId.PHONE -> phone()
        PageId.MAP -> openMap()
        else -> go(id)
    }

    fun openSearch(target: MapPage.Target) {
        go(PageId.MAP)
        (page as? MapPage)?.openSearch(target)
    }

    fun pickShortcut() {
        go(PageId.APPS)
        (page as? AppsPage)?.pick()
    }

    // ---- Panneaux --------------------------------------------------------------------------

    fun sheet(title: String, fill: Sheet.() -> Unit) {
        closeSheet()
        val next = Sheet(this, title, ::closeSheet).apply(fill)
        sheet = next
        root.put(next, MATCH, MATCH)
        next.alpha = 0f
        next.animate().alpha(1f).setDuration(120).start()
    }

    private fun closeSheet() {
        sheet?.let { root.removeView(it) }
        sheet = null
    }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun showTrip() = sheet("Compteur du trajet") {
        figures(
            (if (Trip.meters < 50) "0 ${Units.distance(5000.0).second}" else Units.distanceText(Trip.meters)) to "parcourus",
            (if (Trip.movingSeconds < 1) "0 min" else Units.duration(Trip.movingSeconds)) to "de route",
            "${Units.speed(Trip.average)} ${Units.speedUnit}" to "de moyenne",
        )
        option("Remettre à zéro", icon = R.drawable.ic_refresh) { Trip.reset(); dock.tick() }
    }

    // ---- Guidage ---------------------------------------------------------------------------

    private var leaving = false

    /** La carte de l'appli qui guide ; celle de Borne sans elle, ou si un trajet y est déjà en cours. */
    fun openMap() {
        val gps = Gps.outside
        if (gps == null || Nav.state !is Nav.State.Idle) go(PageId.MAP) else leaveFor(gps)
    }

    fun guide(to: Place) {
        val gps = Gps.outside
        if (gps != null) { leaveFor(gps, to); return }
        Nav.preview(to)
        go(PageId.MAP)
    }

    /** Passe la main à une appli de guidage. La petite borne et le compteur du trajet l'accompagnent. */
    fun leaveFor(gps: AppEntry, to: Place? = null) {
        RoadService.escort(this, true)
        if (!Gps.open(this, gps, to)) {
            RoadService.escort(this, false)
            toast("${gps.label} ne s'ouvre pas")
            return
        }
        leaving = true
        if (to != null) {
            Prefs.remember(to)
            Nav.stop() // deux voix qui guident, c'est une de trop
        }
    }

    fun chooseGps(then: () -> Unit) {
        val now = Gps.outside
        sheet("Carte et guidage") {
            Gps.apps.forEach { app -> option(app.label, if (app == now) "Utilisée en ce moment" else "", image = app.icon) { Gps.outside = app; then() } }
            if (!Gps.hasWaze) option("Installer Waze", "Trafic et alertes en direct", R.drawable.ic_plus) { Gps.wantWaze(); installWaze() }
            option("Carte de Borne", if (now == null) "Utilisée en ce moment" else "Sans info trafic", R.drawable.ic_borne) { Gps.outside = null; then() }
        }
    }

    private fun holdMap() = chooseGps(::openMap)

    fun installWaze() {
        val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${Gps.WAZE}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!Apps.start(this, store)) toast("Cette tablette n'a pas de magasin d'applis")
    }

    // ---- Applis ----------------------------------------------------------------------------

    fun launch(entry: AppEntry) {
        if (Gps.apps.any { it.packageName == entry.packageName }) leaveFor(entry)
        else if (!Apps.launch(this, entry)) toast("${entry.label} ne s'ouvre pas")
    }

    fun appMenu(entry: AppEntry) = sheet(entry.label) {
        val pinned = Apps.isPinned(entry)
        option(if (pinned) "Retirer de l'accueil" else "Mettre sur l'accueil", icon = R.drawable.ic_star) { Apps.togglePin(entry) }
        option("Utiliser pour téléphoner", icon = R.drawable.ic_phone) { Prefs.phoneApp = entry.key; toast("Téléphone : ${entry.label}") }
        option("Infos et désinstallation", icon = R.drawable.ic_info) { Apps.details(this@MainActivity, entry) }
    }

    private fun phone() {
        val chosen = Apps.find(Prefs.phoneApp)
        if (chosen != null) launch(chosen) else choosePhone { Apps.find(Prefs.phoneApp)?.let(::launch) }
    }

    private fun holdPhone() = choosePhone {}

    /** Chaque tablette a son appli de téléphone Bluetooth : on la fait choisir une fois. */
    fun choosePhone(then: () -> Unit) {
        val likely = Apps.phoneCandidates()
        sheet("Appli de téléphone") {
            note("Choisissez l'appli qui gère les appels sur votre tablette, souvent « Bluetooth » ou « Téléphone ». Un appui long sur le combiné permet d'en changer.")
            (likely + (Apps.all - likely.toSet())).forEach { app ->
                option(app.label, image = app.icon) { Prefs.phoneApp = app.key; then() }
            }
        }
    }

    // ---- Autorisations ---------------------------------------------------------------------

    fun askLocation() {
        val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        ask(wanted, ASK_LOCATION)
    }

    fun askMusic() = ask(listOf(Library.permission), ASK_MUSIC)

    private fun ask(wanted: List<String>, code: Int) {
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(wanted.toTypedArray(), code)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        val granted = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
        if (code == ASK_LOCATION && granted) LocationHub.acquire(this)
        if (code == ASK_MUSIC && granted) Library.refresh()
        // Après deux refus, Android n'affiche plus rien : seule la fiche de l'appli permet de revenir dessus.
        if (!granted && names.isNotEmpty() && Build.VERSION.SDK_INT >= 23 && !shouldShowRequestPermissionRationale(names[0])) {
            openDetails()
        }
        (page as? SetupPage)?.fill()
    }

    private val own get() = Uri.fromParts("package", packageName, null)
    private fun openDetails() = Apps.start(this, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own))

    /** Les accès qui se donnent dans les réglages d'Android, et la version qui les bloque aux applis venues d'une clé USB. */
    private enum class Access(val lockedSince: Int) { MEDIA(33), OVERLAY(35) }

    fun askMediaAccess() = ask(Access.MEDIA, Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))

    /** Le droit de poser la petite borne par-dessus les autres applis. */
    fun askOverlay() {
        if (Build.VERSION.SDK_INT < 23) return
        ask(Access.OVERLAY, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, own), Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
    }

    private fun ask(access: Access, vararg doors: Intent) {
        if (doors.any { Apps.start(this, it) }) asked = access else toast("Cette tablette ne propose pas ce réglage")
    }

    /** Revenu sans l'accès demandé ? Android l'a sans doute bloqué, et sa fenêtre ne dit pas comment l'ouvrir. */
    private fun checkAccess() {
        val access = asked ?: return
        if (!visible || builtWidth == 0) return
        asked = null
        val granted = if (access == Access.MEDIA) MediaHub.granted else MiniBorne.allowed(this)
        if (granted || Build.VERSION.SDK_INT < access.lockedSince) return
        sheet("Interrupteur grisé ?") {
            note("Android bloque ce réglage aux applis venues d'une clé USB. À vous de l'ouvrir, une fois pour toutes.")
            note("Dans les infos de Borne, touchez les trois points en haut à droite, puis « Autoriser les paramètres restreints ». Revenez ici et recommencez.")
            note("Pas de points ? Touchez d'abord l'interrupteur grisé, puis OK.")
            option("Infos de Borne", icon = R.drawable.ic_info) { openDetails() }
        }
    }

    @SuppressLint("InlinedApi")
    fun askHome() {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                runCatching { startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), ASK_HOME) }.onSuccess { return }
            }
        }
        if (Apps.start(this, Intent(Settings.ACTION_HOME_SETTINGS))) return
        // Sans page de réglage, appuyer sur Accueil fait apparaître le choix d'Android.
        Apps.start(this, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun pickMusicFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        runCatching { startActivityForResult(intent, PICK_FOLDER) }
            .onFailure { toast("Cette tablette n'a pas de sélecteur de dossiers") }
    }

    fun dictate(done: (String) -> Unit) {
        onDictated = done
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Où aller ?")
        runCatching { startActivityForResult(intent, DICTATE) }.onFailure { toast("Dictée indisponible sur cette tablette") }
    }

    @Deprecated("Suffisant sans AndroidX")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(code, result, data)
        if (result != RESULT_OK || data == null) return
        when (code) {
            PICK_FOLDER -> data.data?.let { tree ->
                runCatching { contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                Prefs.musicTree = "$tree"
                Library.refresh()
            }
            DICTATE -> data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { onDictated?.invoke(it) }
        }
    }

    // ---- Cycle de vie ----------------------------------------------------------------------

    private var ticks = 0
    private val tick = object : Runnable {
        override fun run() {
            if (builtWidth == 0) { main.postDelayed(this, 50); return }
            dock.tick()
            page?.onTick()
            if (++ticks % 60 == 0) followSun()
            main.postDelayed(this, 1000)
        }
    }

    /** Le soleil se couche pendant le trajet : on passe en nuit sans rien demander. */
    private fun followSun(): Boolean {
        Theme.refresh()
        if (Theme.night == builtNight) return false
        restyle()
        return true
    }

    override fun onStart() {
        super.onStart()
        visible = true
        front?.takeIf { it !== this }?.finishAndRemoveTask()
        front = this
        leaving = false
        MiniBorne.hide()
        LocationHub.acquire(this)
        RoadService.escort(this, false)
        MediaHub.refresh()
        if (builtWidth != 0 && !followSun()) page?.onShow()
        checkAccess()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(tick)
        if (builtWidth != 0) page?.onHide()
        LocationHub.release(this)
        // Seulement une fois l'autre appli à l'écran : posée plus tôt, elle couvrirait Borne.
        if (leaving) MiniBorne.show(this)
        super.onStop()
    }

    override fun onDestroy() {
        if (front === this) front = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Le bouton Accueil d'Android ramène toujours au premier écran.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) go(PageId.HOME)
    }

    /** Android laisse ses barres affichées une fois le clavier refermé : on les recache, sur tous les écrans. */
    private fun watchKeyboard() {
        val seen = Rect().also(root::getWindowVisibleDisplayFrame)
        val open = root.height > 0 && seen.bottom < root.height * 0.8f
        if (keyboardUp && !open) applySystemBars()
        keyboardUp = open
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) applySystemBars()
    }

    fun applySystemBars() {
        if (Prefs.keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (Prefs.fullscreen) {
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        } else View.SYSTEM_UI_FLAG_VISIBLE
    }

    @Deprecated("Suffisant sans AndroidX")
    override fun onBackPressed() {
        when {
            sheet != null -> closeSheet()
            page?.onBack() == true -> Unit
            current != PageId.HOME -> go(PageId.HOME)
            // En tant qu'écran d'accueil il n'y a rien derrière ; sinon on rend la main.
            !Apps.isHome(this) -> moveTaskToBack(true)
        }
    }

    private companion object {
        /** Devenue écran d'accueil, Borne est rouverte à part par Android : l'ancienne fenêtre s'efface alors. */
        @SuppressLint("StaticFieldLeak")
        var front: MainActivity? = null

        const val ASK_LOCATION = 1
        const val ASK_MUSIC = 2
        const val ASK_HOME = 3
        const val PICK_FOLDER = 4
        const val DICTATE = 5
    }
}
