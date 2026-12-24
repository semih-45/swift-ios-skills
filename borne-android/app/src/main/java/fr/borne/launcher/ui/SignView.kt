package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import fr.borne.launcher.sys.Geo
import fr.borne.launcher.sys.Units
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sin

/**
 * Un panneau de direction. Sa pointe indique de quel côté se trouve la destination par rapport à la
 * voiture, sa couleur l'éloignement : blanc pour le voisinage, vert au-delà, bleu pour les grands trajets.
 */
@SuppressLint("ViewConstructor")
class SignView(
    context: Context,
    private val name: String,
    icon: Int,
    private val empty: Boolean = false,
    private val over: String? = null,
) : View(context) {
    private enum class Side { LEFT, AHEAD, RIGHT }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { pathEffect = CornerPathEffect(9.uf) }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f.uf
        pathEffect = CornerPathEffect(6.uf)
    }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val picto: Drawable = resources.getDrawable(icon, null).mutate()
    private var meters: Double? = null
    private var side = Side.RIGHT
    private var down = false

    init {
        isClickable = true
        isFocusable = true
        contentDescription = spoken
    }

    private val spoken get() = listOfNotNull(over, name).joinToString(" : ")

    /** [bearing] : cap de la voiture, ou null à l'arrêt. */
    fun update(lat: Double?, lon: Double?, bearing: Double?, toLat: Double, toLon: Double) {
        val before = side to label()
        if (lat == null || lon == null) {
            meters = null
        } else {
            meters = Geo.distance(lat, lon, toLat, toLon)
            if (bearing != null) {
                val angle = Geo.norm180(Geo.bearing(lat, lon, toLat, toLon) - bearing)
                // Une marge évite que le panneau batte d'un côté à l'autre dans les virages.
                val limit = if (side == Side.AHEAD) 34.0 else 24.0
                side = if (abs(angle) < limit) Side.AHEAD else if (angle < 0) Side.LEFT else Side.RIGHT
            }
        }
        if (before != side to label()) {
            contentDescription = "$spoken, ${label().ifEmpty { "distance inconnue" }}"
            invalidate()
        }
    }

    private fun label() = meters?.let { Units.distanceText(it) }.orEmpty()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), HEIGHT.u)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val tip = h * 0.38f
        val m = meters
        val (back, ink) = when {
            empty -> 0 to Theme.ink
            m == null || m < 10_000 -> Theme.plate to Theme.ink
            m < 60_000 -> Theme.green to Theme.ON_SIGN
            else -> Theme.blue to Theme.ON_SIGN
        }
        if (empty) {
            outline(w, h, tip, 2.uf)
            fill.color = if (down) Theme.plateDown else Theme.plate
            fill.alpha = if (Theme.night) 120 else 150
            canvas.drawPath(path, fill)
            rim.color = Theme.inkSoft
            rim.pathEffect = DashPathEffect(floatArrayOf(9.uf, 6.uf), 0f)
            canvas.drawPath(path, rim)
        } else {
            outline(w, h, tip, 0f)
            fill.color = back
            canvas.drawPath(path, fill)
            outline(w, h, tip, 5.uf)
            rim.color = if (ink == Theme.ON_SIGN) Theme.ON_SIGN else Theme.plateEdge
            canvas.drawPath(path, rim)
            if (down) {
                outline(w, h, tip, 0f)
                fill.color = if (ink == Theme.ON_SIGN) 0x33FFFFFF else Theme.plateDown
                canvas.drawPath(path, fill)
            }
        }

        val mid = h / 2
        var x = when (if (empty) Side.RIGHT else side) { Side.LEFT -> tip + 10.uf; else -> 20.uf }
        var end = w - if (side == Side.RIGHT || empty) tip + 8.uf else 20.uf
        if (side == Side.AHEAD && !empty) {
            arrowUp(canvas, x + 13.uf, mid, ink)
            x += 40.uf
        }
        val s = 30.u
        picto.setTint(ink)
        picto.setBounds(x.toInt(), (mid - s / 2).toInt(), x.toInt() + s, (mid + s / 2).toInt())
        picto.draw(canvas)
        x += s + 14.uf

        text.color = ink
        if (m != null && !empty) {
            val (value, unit) = Units.distance(m)
            val line = if (over == null) mid + 10.uf else mid - 10.uf
            text.typeface = Type.regular
            text.textSize = if (over == null) 20.uf else 18.uf
            text.textAlign = Paint.Align.RIGHT
            canvas.drawText(unit, end, line, text)
            val left = end - text.measureText(unit) - 6.uf
            text.typeface = Type.bold
            text.textSize = if (over == null) 30.uf else 22.uf
            canvas.drawText(value, left, line, text)
            // Sur deux lignes, le nom passe sous la distance et garde toute la largeur.
            if (over == null) end = left - text.measureText(value) - 12.uf
        }
        text.textAlign = Paint.Align.LEFT
        var base = mid + 9.uf
        if (over != null) {
            text.typeface = Type.regular
            text.textSize = 18.uf
            canvas.drawText(over, x, mid - 10.uf, text)
            base = mid + 20.uf
        }
        text.typeface = if (empty) Type.regular else Type.bold
        var size = if (empty) 23 else 26
        text.textSize = size.uf
        while (size > 19 && text.measureText(name) > end - x) text.textSize = (--size).uf
        val shown = TextUtils.ellipsize(name, text, end - x, TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, x, base, text)
    }

    /** Contour en retrait de [d], pointe à gauche, à droite, ou rectangle pour « tout droit ». */
    private fun outline(w: Float, h: Float, tip: Float, d: Float) {
        path.rewind()
        val shape = if (empty) Side.RIGHT else side
        if (shape == Side.AHEAD) {
            path.addRect(d, d, w - d, h - d, Path.Direction.CW)
            return
        }
        val half = h / 2
        val point = d / sin(atan(half / tip))
        val shoulder = point + (half - d) * tip / half
        fun x(v: Float) = if (shape == Side.RIGHT) w - v else v
        val far = if (shape == Side.RIGHT) d else w - d
        path.moveTo(far, d)
        path.lineTo(x(shoulder), d)
        path.lineTo(x(point), half)
        path.lineTo(x(shoulder), h - d)
        path.lineTo(far, h - d)
        path.close()
    }

    private fun arrowUp(canvas: Canvas, cx: Float, cy: Float, ink: Int) {
        path.rewind()
        path.moveTo(cx, cy - 19.uf)
        path.lineTo(cx + 13.uf, cy - 3.uf)
        path.lineTo(cx + 4.uf, cy - 3.uf)
        path.lineTo(cx + 4.uf, cy + 18.uf)
        path.lineTo(cx - 4.uf, cy + 18.uf)
        path.lineTo(cx - 4.uf, cy - 3.uf)
        path.lineTo(cx - 13.uf, cy - 3.uf)
        path.close()
        val effect = fill.pathEffect
        fill.pathEffect = null
        fill.color = ink
        canvas.drawPath(path, fill)
        fill.pathEffect = effect
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { down = true; invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { down = false; invalidate() }
        }
        return super.onTouchEvent(event)
    }

    companion object { const val HEIGHT = 78 }
}
