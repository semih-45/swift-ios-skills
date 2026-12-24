package fr.borne.launcher.pages

import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.borne.launcher.BuildConfig
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.map.TileRepo
import fr.borne.launcher.nav.Speaker
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Gps
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.ui.CapColor
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.MiniBorne
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.Scale
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.ThemeMode
import fr.borne.launcher.ui.Toggle
import fr.borne.launcher.ui.WRAP
import fr.borne.launcher.ui.button
import fr.borne.launcher.ui.centered
import fr.borne.launcher.ui.column
import fr.borne.launcher.ui.divider
import fr.borne.launcher.ui.iconButton
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.row
import fr.borne.launcher.ui.segments
import fr.borne.launcher.ui.set
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u
import java.util.concurrent.Executors

class SettingsPage(host: MainActivity) : Page(host) {
    private val body: LinearLayout = host.column()
    private val voiceNote = host.text("", 20, color = Theme.inkSoft, lines = 3)
    private val cache = host.text("", 20, color = Theme.inkSoft)
    private val gps = Gps.outside
    private val mini = Toggle(host, false) { on ->
        Prefs.miniBorne = on
        if (on && !MiniBorne.allowed(host)) host.askOverlay()
    }

    override val view: View = host.column().apply {
        val head = host.row()
            .put(host.iconButton(R.drawable.ic_back, "Retour") { host.go(PageId.APPS) }, 72.u, 72.u, right = 16.u)
            .put(host.text("Réglages", 32, bold = true), 0, WRAP, 1f)
            .put(host.button("Mise en route", Theme.plate, Theme.ink, R.drawable.ic_check, 23) { host.go(PageId.SETUP) }, WRAP, 72.u)
        put(head, MATCH, WRAP, bottom = 12.u)
        put(ScrollView(host).apply { isVerticalScrollBarEnabled = false; addView(body) }, MATCH, 0, 1f)
    }

    init {
        section(
            "Affichage",
            line("Couleurs", "Auto suit le lever et le coucher du soleil", host.segments(ThemeMode.entries.map { it to it.label }, Prefs.themeMode) { Prefs.themeMode = it; host.restyle() }),
            line("Couleur de la borne", null, capPicker()),
            line("Borne à droite", "Pour une conduite à droite", Toggle(host, Prefs.dockRight) { Prefs.dockRight = it; host.restyle() }),
            line("Plein écran", "Cache les barres d'Android ; un glissement depuis le bord les fait revenir", Toggle(host, Prefs.fullscreen) { Prefs.fullscreen = it; host.applySystemBars() }),
            line("Écran toujours allumé", null, Toggle(host, Prefs.keepAwake) { Prefs.keepAwake = it; host.applySystemBars() }),
        )
        // Quand Waze guide, les péages et la voix se règlent dans Waze.
        val guiding = when {
            gps == null -> arrayOf(
                line("Éviter les péages", null, Toggle(host, Prefs.avoidTolls) { Prefs.avoidTolls = it }),
                line("Éviter les autoroutes", null, Toggle(host, Prefs.avoidMotorways) { Prefs.avoidMotorways = it }),
                liveLine("Voix du guidage", voiceNote, Toggle(host, Prefs.voice) { Prefs.voice = it }),
                line("Essayer la voix", null, host.button("Écouter", size = 22) { trySpeak() }),
            )
            MiniBorne.possible(host) -> arrayOf(line("Petite borne", "Posée sur ${gps.label}, pour revenir ici et commander la musique", mini))
            else -> emptyArray()
        }
        section(
            "Conduite",
            line("Carte et guidage", gps?.label ?: "Carte de Borne", host.button("Choisir", size = 22) { host.chooseGps { host.go(PageId.SETTINGS, true) } }),
            *guiding,
            line("Carte dans le sens de la marche", "Sinon, le nord reste en haut", Toggle(host, Prefs.headingUp) { Prefs.headingUp = it }),
            line("Unités", null, host.segments(listOf(false to "km/h", true to "mph"), Prefs.miles) { Prefs.miles = it }),
        )
        section(
            "Tablette",
            line("Appli de téléphone", Apps.find(Prefs.phoneApp)?.label ?: "Pas encore choisie", host.button("Choisir", size = 22) { host.choosePhone { host.go(PageId.SETTINGS, true) } }),
            liveLine("Carte enregistrée", cache, host.button("Vider", size = 22) { TileRepo.clearDisk(); cache.set("0 Mo") }),
        )
        section(
            "À propos",
            host.text(
                "Borne ${BuildConfig.VERSION_NAME}. Application personnelle, indépendante de tout constructeur.\n" +
                    "Carte : OpenFreeMap, © OpenMapTiles, données © contributeurs OpenStreetMap (ODbL).\n" +
                    "Adresses : Base Adresse Nationale, Nominatim. Itinéraires : OSRM, Valhalla, FOSSGIS.\n" +
                    "Police B612 : Airbus, licence SIL OFL 1.1.",
                19, color = Theme.inkSoft, lines = 12,
            ).apply { setPadding(22.u, 18.u, 22.u, 20.u) },
        )
    }

    override fun onShow() {
        mini.checked = Prefs.miniBorne && MiniBorne.allowed(host)
        if (gps == null) {
            Speaker.onVoiceKnown = ::describeVoice
            Speaker.recheck()
            describeVoice()
        }
        worker.execute {
            val size = TileRepo.diskSize() / 1_048_576
            host.runOnUiThread { cache.set("$size Mo, utilisable sans connexion") }
        }
    }

    override fun onHide() { Speaker.onVoiceKnown = null }

    override fun onBack(): Boolean { host.go(PageId.APPS); return true }

    private fun describeVoice() = voiceNote.set(
        when (Speaker.voice) {
            Speaker.Voice.UNKNOWN -> "Recherche d'une voix française…"
            Speaker.Voice.READY -> "Voix française prête"
            Speaker.Voice.MISSING -> "Aucune voix française sur la tablette : un signal sonore la remplace. Installez « Synthèse vocale Google »."
        },
    )

    private fun trySpeak() {
        if (!Prefs.voice) host.toast("La voix est coupée")
        Speaker.say("Dans 300 mètres, tournez à droite sur l'avenue de la République.", interrupt = true)
    }

    private fun capPicker(): View {
        val row = host.row()
        val portrait = Scale.portrait
        CapColor.entries.forEach { cap ->
            val on = cap == Prefs.cap
            val chip = host.text(if (portrait) cap.code else cap.label, if (portrait) 24 else 19, bold = true, color = cap.ink).centered().apply {
                background = Plate(if (Theme.night) cap.night else cap.day, if (on) cap.ink else 0, stroke = 3f * Scale.k)
                contentDescription = cap.label
                isSelected = on
                setOnClickListener { Prefs.cap = cap; host.restyle() }
                setPadding(14.u, 0, 14.u, 0)
            }
            row.put(chip, if (portrait) 62.u else WRAP, 62.u, left = 6.u)
        }
        return row
    }

    private fun section(title: String, vararg lines: View) {
        body.put(host.text(title, 24, bold = true), WRAP, WRAP, left = 8.u, top = if (body.childCount == 0) 4.u else 24.u, bottom = 10.u)
        val card = host.column().apply { background = Plate(Theme.plate) }
        lines.forEachIndexed { i, line ->
            if (i > 0) card.put(host.divider(), MATCH, 2.u, left = 22.u, right = 22.u)
            card.put(line, MATCH, WRAP)
        }
        body.put(card, MATCH, WRAP)
    }

    private fun line(name: String, detail: String?, control: View) =
        liveLine(name, detail?.let { host.text(it, 20, color = Theme.inkSoft, lines = 3) }, control)

    /** Même ligne, avec un détail que l'écran met à jour lui-même. */
    private fun liveLine(name: String, detail: TextView?, control: View): View {
        val words = host.column().put(host.text(name, 25, bold = true, lines = 2), WRAP, WRAP)
        detail?.let { words.put(it, WRAP, WRAP, top = 5.u) }
        return host.row().apply {
            setPadding(22.u, 12.u, 18.u, 12.u)
            minimumHeight = 88.u
            put(words, 0, WRAP, 1f, right = 18.u)
            put(control, WRAP, WRAP)
        }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor { Thread(it, "reglages").apply { isDaemon = true } }
    }
}
