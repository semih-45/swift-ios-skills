package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import fr.borne.launcher.R
import fr.borne.launcher.sys.Trip
import fr.borne.launcher.sys.Units

enum class PageId { HOME, MAP, MUSIC, PHONE, APPS, SETTINGS, SETUP }

/**
 * La barre latérale est une borne kilométrique plantée au bord de l'écran : l'heure sur la calotte
 * de couleur, les écrans sur la pierre, et tout en bas les kilomètres du trajet.
 * En portrait elle se couche le long du bas.
 */
@SuppressLint("ViewConstructor")
class Dock(
    context: Context,
    private val onSelect: (PageId) -> Unit,
    onMapHold: () -> Unit,
    onPhoneHold: () -> Unit,
    onTrip: () -> Unit,
) : FrameLayout(context) {
    private val lying = Scale.portrait
    private val capSize = if (lying) 134 else 116
    private val clock: TextView = context.text("", if (lying) 30 else 31, bold = true, color = Theme.onCap)
    private val km: TextView = context.text("", 23, bold = true, color = Theme.stoneInk)
    private val kmUnit: TextView = context.text("", 17, color = Theme.inkSoft)
    private val items = LinkedHashMap<PageId, ImageView>()
    private var current = PageId.HOME

    init {
        setWillNotDraw(false)
        val stack = LinearLayout(context).apply { orientation = if (lying) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val cap = FrameLayout(context).put(clock, WRAP, WRAP, Gravity.CENTER, top = if (lying) 0 else 22.u, left = if (lying) 8.u else 0)
        if (lying) stack.put(cap, capSize.u, MATCH) else stack.put(cap, MATCH, capSize.u)

        item(R.drawable.ic_borne, "Accueil", PageId.HOME)
        item(R.drawable.ic_map, "Carte", PageId.MAP).setOnLongClickListener { onMapHold(); true }
        item(R.drawable.ic_music, "Musique", PageId.MUSIC)
        item(R.drawable.ic_phone, "Téléphone", PageId.PHONE).setOnLongClickListener { onPhoneHold(); true }
        item(R.drawable.ic_apps, "Applications", PageId.APPS)
        items.values.forEach { if (lying) stack.put(it, 0, MATCH, 1f) else stack.put(it, MATCH, 0, 1f) }

        val trip = context.column().put(km, WRAP, WRAP).put(kmUnit, WRAP, WRAP).apply {
            gravity = Gravity.CENTER
            contentDescription = "Compteur du trajet"
            background = Plate(0).pressable()
            setOnClickListener { onTrip() }
        }
        if (lying) stack.put(trip, 92.u, MATCH) else stack.put(trip, MATCH, 74.u)
        put(stack, MATCH, MATCH)
        select(PageId.HOME)
        tick()
    }

    private fun item(icon: Int, label: String, id: PageId): ImageView = context.picto(icon, Theme.stoneInk).apply {
        contentDescription = label
        val side = if (Scale.narrow) 11 else 24
        setPadding(side.u, 0, side.u, 0)
        setOnClickListener { onSelect(id) }
        items[id] = this
    }

    fun select(id: PageId) {
        current = id
        items.forEach { (page, view) ->
            val on = page == id
            view.isSelected = on
            view.imageTintList = android.content.res.ColorStateList.valueOf(if (on) Theme.stone else Theme.stoneInk)
            view.background = Plate(0).pressable()
        }
        invalidate()
    }

    /** Heure et kilomètres ; appelé chaque seconde par l'activité. */
    fun tick() {
        clock.set(Units.clock(System.currentTimeMillis()))
        val (value, unit) = Units.distance(Trip.meters)
        km.set(if (Trip.meters < 50) "0" else value)
        kmUnit.set(if (Trip.meters < 50) (if (unit == "m") "km" else unit) else unit)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        val fw = w.toFloat()
        val fh = h.toFloat()
        shape.rewind()
        if (lying) {
            val r = fh / 2
            shape.moveTo(fw, 0f)
            shape.lineTo(r, 0f)
            shape.arcTo(android.graphics.RectF(0f, 0f, fh, fh), 270f, -180f)
            shape.lineTo(fw, fh)
        } else {
            val r = fw / 2
            shape.moveTo(0f, fh)
            shape.lineTo(0f, r)
            shape.arcTo(android.graphics.RectF(0f, 0f, fw, fw), 180f, 180f)
            shape.lineTo(fw, fh)
        }
        shape.close()
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = Theme.stone
        canvas.drawPath(shape, paint)
        canvas.save()
        if (lying) canvas.clipRect(0, 0, capSize.u, height) else canvas.clipRect(0, 0, width, capSize.u)
        paint.color = Theme.cap
        canvas.drawPath(shape, paint)
        canvas.restore()
        // Le trait creux entre la calotte et la pierre.
        paint.color = Theme.ground
        if (lying) canvas.drawRect(capSize.uf, 0f, capSize.uf + 4.uf, height.toFloat(), paint)
        else canvas.drawRect(0f, capSize.uf, width.toFloat(), capSize.uf + 4.uf, paint)

        // L'écran affiché : une bande peinte en travers de la borne.
        items[current]?.let { view ->
            paint.color = Theme.stoneInk
            val parent = view.parent as View
            val x = (parent.left + view.left).toFloat()
            val y = (parent.top + view.top).toFloat()
            if (lying) canvas.drawRect(x, 0f, x + view.width, height.toFloat(), paint)
            else canvas.drawRect(0f, y, width.toFloat(), y + view.height, paint)
        }
    }

    companion object {
        const val THICKNESS = 104
    }
}
