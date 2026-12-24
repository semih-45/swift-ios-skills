package fr.borne.launcher.ui

import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import fr.borne.launcher.R

const val MATCH = MATCH_PARENT
const val WRAP = WRAP_CONTENT

fun Context.text(
    value: CharSequence = "",
    size: Number = 24,
    bold: Boolean = false,
    color: Int = Theme.ink,
    lines: Int = 1,
): TextView = TextView(this).apply {
    typeface = if (bold) Type.bold else Type.regular
    setTextSize(TypedValue.COMPLEX_UNIT_PX, size.uf)
    setTextColor(color)
    includeFontPadding = false
    maxLines = lines
    ellipsize = TextUtils.TruncateAt.END
    // Sur une ligne, on coupe à la lettre et non au mot : « Boulevard du Général Mart… » dit encore quelque chose.
    if (lines > 1) setLineSpacing(0f, 1.08f) else setHorizontallyScrolling(true)
    text = tied(value)
}

fun TextView.centered(): TextView = apply {
    gravity = Gravity.CENTER
    setHorizontallyScrolling(false)
}

/** Un guillemet ou un deux-points ne doit jamais se retrouver seul en bout ou en début de ligne. */
private fun tied(value: CharSequence): CharSequence =
    if (value !is String || LOOSE.none { it in value }) value
    else value.replace("« ", "«\u00A0").replace(" »", "\u00A0»").replace(" : ", "\u00A0: ").replace(" ; ", "\u00A0; ")
        .replace(" ?", "\u00A0?").replace(" !", "\u00A0!")

private const val LOOSE = "«»:;?!"

fun Context.row(vararg children: View): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    children.forEach { addView(it) }
}

fun Context.column(vararg children: View): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    children.forEach { addView(it) }
}

fun Context.picto(icon: Int, tint: Int = Theme.ink): ImageView = ImageView(this).apply {
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(tint)
    scaleType = ImageView.ScaleType.FIT_CENTER
}

/** Bouton à pictogramme ; la description sert aux lecteurs d'écran. */
fun Context.iconButton(
    icon: Int,
    description: String,
    fill: Int = Theme.plate,
    tint: Int = Theme.ink,
    edge: Int = 0,
    pad: Number = 22,
    onClick: (View) -> Unit,
): ImageView = picto(icon, tint).apply {
    background = Plate(fill, edge).pressable(if (fill == Theme.plate || fill == 0) Theme.plateDown else 0x33FFFFFF)
    setPadding(pad.u, pad.u, pad.u, pad.u)
    contentDescription = description
    setOnClickListener(onClick)
}

fun ImageView.icon(icon: Int) = setImageResource(icon)

/** Bouton avec un mot, éventuellement précédé d'un pictogramme. */
fun Context.button(
    label: String,
    fill: Int = Theme.well,
    ink: Int = Theme.ink,
    icon: Int = 0,
    size: Number = 25,
    onClick: (View) -> Unit,
): LinearLayout = row().apply {
    gravity = Gravity.CENTER
    background = Plate(fill).pressable(if (ink == Theme.ink) Theme.plateDown else 0x33FFFFFF)
    setPadding(22.u, 0, 22.u, 0)
    minimumHeight = 76.u
    if (icon != 0) put(picto(icon, ink), 32.u, 32.u, right = 14.u)
    put(text(label, size, bold = true, color = ink), WRAP, WRAP)
    contentDescription = label
    isClickable = true
    setOnClickListener(onClick)
}

fun LinearLayout.put(
    view: View, w: Int, h: Int, weight: Float = 0f,
    left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0, gravity: Int = -1,
): LinearLayout {
    addView(view, LinearLayout.LayoutParams(w, h, weight).apply {
        setMargins(left, top, right, bottom)
        this.gravity = gravity
    })
    return this
}

fun FrameLayout.put(
    view: View, w: Int, h: Int, gravity: Int = Gravity.TOP or Gravity.LEFT,
    left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0,
): FrameLayout {
    addView(view, FrameLayout.LayoutParams(w, h, gravity).apply { setMargins(left, top, right, bottom) })
    return this
}

fun Context.divider(): View = View(this).apply { setBackgroundColor(Theme.line) }

fun ViewGroup.clear() = removeAllViews()

fun View.show(visible: Boolean) {
    val target = if (visible) View.VISIBLE else View.GONE
    if (visibility != target) visibility = target
}

/** Ne réécrit le texte que s'il change : évite de relancer une mise en page à chaque position GPS. */
fun TextView.set(value: CharSequence) {
    val shown = tied(value)
    if (!TextUtils.equals(text, shown)) text = shown
}

/** Interrupteur de réglage. */
class Toggle(context: Context, initial: Boolean, private val onChange: (Boolean) -> Unit) : View(context) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    var checked = initial
        set(value) { field = value; invalidate(); describe() }

    init {
        isClickable = true
        isFocusable = true
        describe()
        setOnClickListener { checked = !checked; onChange(checked) }
    }

    private fun describe() { contentDescription = context.getString(if (checked) R.string.on else R.string.off) }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(92.u, 52.u)

    override fun onDraw(canvas: android.graphics.Canvas) {
        val r = height / 2f
        paint.color = if (checked) Theme.green else Theme.inkSoft
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(if (checked) width - r else r, r, r - 6.uf, paint)
    }
}

/** Choix exclusif sur une ligne : Auto | Jour | Nuit. */
fun <T> Context.segments(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit): LinearLayout {
    val bar = row().apply {
        background = Plate(Theme.well)
        setPadding(5.u, 5.u, 5.u, 5.u)
    }
    fun fill(current: T) {
        bar.clear()
        options.forEach { (value, label) ->
            val on = value == current
            val cell = text(label, 22, bold = on, color = if (on) Theme.plate else Theme.ink).centered().apply {
                setPadding(20.u, 0, 20.u, 0)
                background = Plate(if (on) Theme.ink else Theme.well, radius = 9.uf).pressable()
                isSelected = on
                setOnClickListener { if (value != current) { fill(value); onPick(value) } }
            }
            bar.put(cell, WRAP, 62.u)
        }
    }
    fill(selected)
    return bar
}
