package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import fr.borne.launcher.R
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.NowPlaying
import fr.borne.launcher.music.Player

/** « À l'écoute » sur l'accueil : pochette, titre, et trois gros boutons. */
@SuppressLint("ViewConstructor")
class MusicCard(context: Context, private val wide: Boolean, private val onOpen: () -> Unit) : LinearLayout(context) {
    private val art = Cover(context)
    private val title = context.text("", 27, bold = true, lines = 2)
    private val artist = context.text("", 22, color = Theme.inkSoft)
    private val bar = RoadBar(context, Theme.inkSoft, Theme.cap)
    private val toggle = context.iconButton(R.drawable.ic_play, "Lecture", fill = Theme.ink, tint = Theme.plate, pad = 20) {
        if (MediaHub.now == null) onOpen() else MediaHub.toggle()
    }
    private val previous = context.iconButton(R.drawable.ic_prev, "Précédent", fill = Theme.well, pad = 23) { MediaHub.previous() }
    private val next = context.iconButton(R.drawable.ic_next, "Suivant", fill = Theme.well, pad = 23) { MediaHub.next() }

    init {
        orientation = VERTICAL
        background = Plate(Theme.plate)
        setPadding(16.u, 16.u, 16.u, 16.u)
        val words = context.column(title, artist).apply { gravity = Gravity.CENTER_VERTICAL }
        (artist.layoutParams as LayoutParams).topMargin = 7.u
        val top = context.row().put(art, 104.u, 104.u, right = 16.u).put(words, 0, WRAP, 1f)
        top.background = Plate(0).pressable()
        top.setOnClickListener { onOpen() }
        if (wide) {
            val line = context.row().put(top, 0, WRAP, 1f, right = 10.u)
                .put(previous, 72.u, 78.u, right = 6.u).put(toggle, 82.u, 78.u, right = 6.u).put(next, 72.u, 78.u)
            put(line, MATCH, WRAP)
            put(bar, MATCH, 20.u, top = 8.u)
        } else {
            put(top, MATCH, 0, 1f)
            put(bar, MATCH, 20.u, top = 8.u, bottom = 10.u)
            put(
                context.row()
                    .put(previous, 0, 78.u, 1f, right = 8.u)
                    .put(toggle, 0, 78.u, 1.25f, right = 8.u)
                    .put(next, 0, 78.u, 1f),
                MATCH, WRAP,
            )
        }
        update(MediaHub.now)
    }

    fun update(now: NowPlaying?) {
        art.show(now?.art, if (now == null) R.drawable.ic_music else R.drawable.ic_album)
        if (now == null) {
            title.set("Musique")
            artist.set("Tablette, clé USB ou applis")
        } else {
            title.set(now.title)
            artist.set(now.artist.ifEmpty { now.source.ifEmpty { Player.current?.folder.orEmpty() } })
        }
        val playing = now?.playing == true
        toggle.icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        toggle.contentDescription = if (playing) "Pause" else "Lecture"
        previous.alpha = if (now == null) 0.4f else 1f
        next.alpha = previous.alpha
        tick()
    }

    /** Pendant le guidage la carte perd en hauteur : titre sur une ligne, pochette plus petite. */
    fun compact(on: Boolean) {
        title.maxLines = if (on) 1 else 2
        title.setHorizontallyScrolling(on)
        val size = if (on) 84.u else 104.u
        if (art.layoutParams.height == size) return
        art.layoutParams.width = size
        art.layoutParams.height = size
        art.requestLayout()
        update(MediaHub.now)
    }

    fun tick() {
        val now = MediaHub.now
        bar.fraction = if (now == null || now.durationMs <= 0) 0f else now.position.toFloat() / now.durationMs
    }
}

/** Une pochette de disque aux coins de panneau. */
@SuppressLint("ViewConstructor")
class Cover(context: Context) : ImageView(context) {
    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, 8.uf)
        }
        clipToOutline = true
        setBackgroundColor(Theme.well)
    }

    fun show(bitmap: android.graphics.Bitmap?, fallback: Int) {
        if (bitmap != null) {
            scaleType = ScaleType.CENTER_CROP
            imageTintList = null
            setPadding(0, 0, 0, 0)
            setImageBitmap(bitmap)
        } else {
            val pad = (layoutParams?.height?.takeIf { it > 0 } ?: 104.u) * 3 / 10
            scaleType = ScaleType.FIT_CENTER
            imageTintList = android.content.res.ColorStateList.valueOf(Theme.inkSoft)
            setPadding(pad, pad, pad, pad)
            setImageResource(fallback)
        }
    }
}
