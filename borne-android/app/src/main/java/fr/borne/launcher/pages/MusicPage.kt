package fr.borne.launcher.pages

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.music.Library
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.NowPlaying
import fr.borne.launcher.music.Player
import fr.borne.launcher.music.Track
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.Units
import fr.borne.launcher.sys.naturally
import fr.borne.launcher.ui.Cover
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.RoadBar
import fr.borne.launcher.ui.Scale
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.WRAP
import fr.borne.launcher.ui.button
import fr.borne.launcher.ui.centered
import fr.borne.launcher.ui.clear
import fr.borne.launcher.ui.column
import fr.borne.launcher.ui.icon
import fr.borne.launcher.ui.iconButton
import fr.borne.launcher.ui.pressable
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.row
import fr.borne.launcher.ui.segments
import fr.borne.launcher.ui.set
import fr.borne.launcher.ui.show
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u

/** À gauche ce qui joue, à droite la musique de la tablette et de la clé USB. */
class MusicPage(host: MainActivity) : Page(host) {
    private enum class Tab { FOLDERS, ARTISTS, TITLES }

    private sealed interface Row {
        class Group(val name: String, val tracks: List<Track>) : Row
        class Song(val track: Track, val index: Int, val from: List<Track>) : Row
    }

    private val cover = Cover(host)
    private val title = host.text("", 28, bold = true, lines = 2)
    private val artist = host.text("", 23, color = Theme.inkSoft)
    private val elapsed = host.text("", 19, color = Theme.inkSoft)
    private val total = host.text("", 19, color = Theme.inkSoft)
    private val bar = RoadBar(host, Theme.inkSoft, Theme.cap) { f -> MediaHub.now?.let { MediaHub.seek((it.durationMs * f).toLong()) } }
    private val toggle = host.iconButton(R.drawable.ic_play, "Lecture", Theme.ink, Theme.plate, pad = 24) { play() }
    private val shuffle = host.iconButton(R.drawable.ic_shuffle, "Lecture aléatoire", fill = 0, pad = 21) { switchShuffle() }
    private val source: LinearLayout = host.row()

    private val body = FrameLayout(host)
    private val back = host.row()
    private val backName = host.text("", 25, bold = true)
    private val tabs: LinearLayout
    private val list = ListView(host)
    private val adapter = Rows()
    private var rows: List<Row> = emptyList()
    private var tab = Tab.FOLDERS
    private var opened: Row.Group? = null

    override val view: View

    init {
        val now = host.column().apply { background = Plate(Theme.plate); setPadding(20.u, 20.u, 20.u, 18.u) }
        if (Scale.portrait) {
            val words = host.column().put(title, MATCH, WRAP).put(artist, MATCH, WRAP, top = 6.u).put(source, MATCH, WRAP, top = 8.u)
            now.put(host.row().put(cover, 160.u, 160.u, right = 20.u).put(words, 0, WRAP, 1f), MATCH, WRAP, bottom = 10.u)
        } else {
            now.put(cover, 218.u, 218.u, gravity = Gravity.CENTER_HORIZONTAL)
            now.put(title, MATCH, WRAP, top = 18.u)
            now.put(artist, MATCH, WRAP, top = 6.u)
            now.put(source, MATCH, WRAP, top = 6.u)
            now.put(View(host), 1, 0, 1f)
        }
        now.put(bar, MATCH, 36.u)
        now.put(host.row().put(elapsed, 0, WRAP, 1f).put(total, WRAP, WRAP), MATCH, WRAP, bottom = 12.u)
        now.put(
            host.row()
                .put(host.iconButton(R.drawable.ic_prev, "Précédent", Theme.well, pad = 26) { MediaHub.previous() }, 0, 84.u, 1f, right = 8.u)
                .put(toggle, 0, 84.u, 1.2f, right = 8.u)
                .put(host.iconButton(R.drawable.ic_next, "Suivant", Theme.well, pad = 26) { MediaHub.next() }, 0, 84.u, 1f),
            MATCH, WRAP,
        )

        tabs = host.segments(
            listOf(Tab.FOLDERS to "Dossiers", Tab.ARTISTS to "Artistes", Tab.TITLES to "Titres"), tab,
        ) { tab = it; opened = null; fill() }
        back.put(host.iconButton(R.drawable.ic_back, "Retour", fill = 0) { opened = null; fill() }, 72.u, 72.u).put(backName, 0, WRAP, 1f)
        val head = host.row()
            .put(FrameLayout(host).put(tabs, WRAP, WRAP, Gravity.CENTER_VERTICAL).put(back, MATCH, 72.u), 0, 72.u, 1f)
            .put(shuffle, 72.u, 72.u)

        list.adapter = adapter
        list.divider = null
        list.isVerticalScrollBarEnabled = false
        list.setSelector(android.R.color.transparent)
        list.setOnItemClickListener { _, _, i, _ -> choose(rows[i]) }
        val library = host.column().apply { background = Plate(Theme.plate); setPadding(14.u, 10.u, 14.u, 0) }
        library.put(head, MATCH, WRAP, bottom = 6.u).put(body, MATCH, 0, 1f)

        view = if (Scale.portrait) host.column().put(now, MATCH, WRAP, bottom = 12.u).put(library, MATCH, 0, 1f)
        else host.row().put(now, 330.u, MATCH, right = 12.u).put(library, 0, MATCH, 1f)
        paintShuffle()
    }

    override fun onShow() {
        MediaHub.listen(onNow)
        Library.listen(onLibrary)
        MediaHub.refresh()
        onNow(MediaHub.now)
        if (Library.status == Library.Status.DENIED && Library.granted) Library.refresh()
        fill()
    }

    override fun onHide() {
        MediaHub.unlisten(onNow)
        Library.unlisten(onLibrary)
    }

    override fun onBack(): Boolean {
        if (opened == null) return false
        opened = null
        fill()
        return true
    }

    override fun onTick() {
        val now = MediaHub.now
        val known = now != null && now.durationMs > 0
        bar.fraction = if (known) now.position.toFloat() / now.durationMs else 0f
        elapsed.set(if (known) Units.track(now.position) else "")
        total.set(if (known) Units.track(now.durationMs) else "")
    }

    private var paintedSource = ""

    private val onNow: (NowPlaying?) -> Unit = { now ->
        cover.show(now?.art, R.drawable.ic_album)
        title.set(now?.title ?: "Rien à l'écoute")
        artist.set(now?.artist.orEmpty())
        artist.show(!now?.artist.isNullOrEmpty())
        val playing = now?.playing == true
        toggle.icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        toggle.contentDescription = if (playing) "Pause" else "Lecture"
        val key = "${now?.packageName}|${MediaHub.granted}"
        if (key != paintedSource) {
            paintedSource = key
            source.clear()
            if (now != null && !now.own) {
                source.put(host.button("Ouvrir ${now.source}", size = 20) { if (!Apps.openPackage(host, now.packageName)) host.toast("Cette appli ne s'ouvre pas") }.apply { minimumHeight = 56.u }, WRAP, 56.u)
            } else if (!MediaHub.granted) {
                source.put(host.button("Contrôler Spotify, Deezer…", size = 18) { host.askMediaAccess() }.apply { minimumHeight = 56.u; setPadding(14.u, 0, 14.u, 0) }, WRAP, 56.u)
            }
        }
        onTick()
        adapter.notifyDataSetChanged()
    }

    private val onLibrary: () -> Unit = { fill() }

    private fun play() {
        if (MediaHub.now != null) MediaHub.toggle()
        else if (Library.tracks.isNotEmpty()) Player.play(Library.tracks, 0)
    }

    private fun switchShuffle() {
        Player.setShuffle(!Prefs.shuffle)
        paintShuffle()
        host.toast(if (Prefs.shuffle) "Lecture aléatoire" else "Lecture dans l'ordre")
    }

    private fun paintShuffle() {
        shuffle.background = Plate(if (Prefs.shuffle) Theme.ink else 0).pressable()
        shuffle.imageTintList = android.content.res.ColorStateList.valueOf(if (Prefs.shuffle) Theme.plate else Theme.ink)
    }

    // ---- Bibliothèque ----------------------------------------------------------------------

    private fun fill() {
        val group = opened
        tabs.show(group == null)
        back.show(group != null)
        backName.set(group?.name.orEmpty())
        body.removeAllViews()
        val tracks = Library.tracks
        when {
            Library.status == Library.Status.DENIED -> empty(
                "Autorisez l'accès à la musique pour lire les morceaux de la tablette et des clés USB.",
                "Autoriser" to { host.askMusic() }, "Choisir un dossier" to { host.pickMusicFolder() },
            )
            Library.status == Library.Status.LOADING -> empty("Recherche de la musique…")
            tracks.isEmpty() -> empty(
                "Aucune musique trouvée. Branchez une clé USB puis touchez Actualiser. Si elle n'apparaît pas, choisissez son dossier.",
                "Actualiser" to { Library.refresh() }, "Choisir un dossier" to { host.pickMusicFolder() },
            )
            else -> {
                rows = if (group != null) songs(group.tracks.naturally { if (tab == Tab.ARTISTS) "${it.album} ${it.file}" else it.file }) else when (tab) {
                    Tab.TITLES -> songs(tracks)
                    Tab.FOLDERS -> groups(tracks) { it.folder }
                    Tab.ARTISTS -> groups(tracks) { it.artist.ifEmpty { "Artiste inconnu" } }
                }
                adapter.notifyDataSetChanged()
                body.put(list, MATCH, MATCH)
                list.setSelection(0)
            }
        }
    }

    private fun songs(tracks: List<Track>) = tracks.mapIndexed { i, t -> Row.Song(t, i, tracks) }

    private fun groups(tracks: List<Track>, by: (Track) -> String) =
        tracks.groupBy(by).map { Row.Group(it.key, it.value) }.naturally { it.name }

    private fun choose(row: Row) {
        when (row) {
            is Row.Group -> { opened = row; fill() }
            is Row.Song -> Player.play(row.from, row.index)
        }
    }

    private fun empty(message: String, vararg actions: Pair<String, () -> Unit>) {
        val box = host.column().apply { gravity = Gravity.CENTER }
        box.put(host.text(message, 24, lines = 6).centered(), 420.u, WRAP, bottom = 22.u)
        actions.forEachIndexed { i, (label, act) ->
            box.put(
                host.button(label, if (i == 0) Theme.ink else Theme.well, if (i == 0) Theme.plate else Theme.ink) { act() },
                320.u, 76.u, bottom = 10.u,
            )
        }
        body.put(box, MATCH, MATCH)
    }

    private inner class Rows : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val line = old as? Line ?: Line(host)
            when (val row = rows[i]) {
                is Row.Group -> line.bind(row.name, if (row.tracks.size == 1) "1 titre" else "${row.tracks.size} titres", false, true)
                is Row.Song -> line.bind(
                    row.track.title, row.track.artist.ifEmpty { row.track.folder },
                    MediaHub.now?.own == true && Player.current?.uri == row.track.uri, false,
                )
            }
            return line
        }
    }

    private class Line(context: Context) : LinearLayout(context) {
        private val name = context.text("", 25, bold = true)
        private val detail: TextView = context.text("", 20, color = Theme.inkSoft)
        private val mark = View(context)
        private val arrow = context.text("›", 34, color = Theme.inkSoft)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 80.u
            background = Plate(0).pressable()
            put(mark, 6.u, 46.u, left = 4.u, right = 14.u)
            put(context.column(name, detail).also { (detail.layoutParams as LayoutParams).topMargin = 4.u }, 0, WRAP, 1f)
            put(arrow, WRAP, WRAP, left = 10.u, right = 14.u)
        }

        fun bind(title: String, info: String, current: Boolean, group: Boolean) {
            name.set(title)
            detail.set(info)
            mark.setBackgroundColor(if (current) Theme.cap else 0)
            arrow.show(group)
        }
    }
}
