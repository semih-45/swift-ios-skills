package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import fr.borne.launcher.map.RoadName
import fr.borne.launcher.map.Shield
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Units

/** Vitesse mesurée par le GPS. */
@SuppressLint("ViewConstructor")
class SpeedPlate(context: Context) : LinearLayout(context) {
    private val value = context.text("0", 50, bold = true)
    private val unit = context.text(Units.speedUnit, 18, color = Theme.inkSoft)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        background = floating()
        setPadding(14.u, 10.u, 14.u, 12.u)
        minimumWidth = 126.u
        put(value, WRAP, WRAP)
        put(unit, WRAP, WRAP)
    }

    fun update() {
        val fix = LocationHub.last
        value.set(if (fix != null && LocationHub.live) "${Units.speed(fix.speed)}" else "–")
        unit.set(Units.speedUnit)
    }
}

/** Le nom de la voie sur sa plaque émaillée, bleue à liseré vert, avec le numéro de route en cartouche. */
@SuppressLint("ViewConstructor")
class StreetPlaque(context: Context) : View(context) {
    private var name = ""
    private var ref: String? = null
    private var road = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    fun update(found: RoadName?) {
        val n = found?.name.orEmpty()
        val r = found?.ref
        if (n == name && r == ref) return
        name = n; ref = r; road = found?.road ?: 0
        contentDescription = listOfNotNull(r, n).joinToString(" ")
        show(n.isNotEmpty() || r != null)
        requestLayout()
        invalidate()
    }

    private fun refWidth(): Float {
        val r = ref ?: return 0f
        ink.typeface = Type.bold
        ink.textSize = 21.uf
        return ink.measureText(r) + 20.uf
    }

    private fun nameWidth(): Float {
        if (name.isEmpty()) return 0f
        ink.typeface = Type.bold
        ink.textSize = 22.uf
        return ink.measureText(name) + 36.uf
    }

    override fun onMeasure(w: Int, h: Int) {
        val gap = if (ref != null && name.isNotEmpty()) 8.uf else 0f
        val wish = (refWidth() + gap + nameWidth()).toInt() + 1
        val max = MeasureSpec.getSize(w)
        setMeasuredDimension(if (MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED) wish else minOf(wish, max), 48.u)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        var x = 0f
        ref?.let { r ->
            val w = refWidth()
            val (back, front) = Shield.colors(r, road)
            box.set(0f, 0f, w, h)
            paint.color = front
            canvas.drawRoundRect(box, 7.uf, 7.uf, paint)
            box.inset(2.5f.uf, 2.5f.uf)
            paint.color = back
            canvas.drawRoundRect(box, 5.uf, 5.uf, paint)
            ink.typeface = Type.bold
            ink.textSize = 21.uf
            ink.color = front
            canvas.drawText(r, 10.uf, h / 2 + 7.5f.uf, ink)
            x = w + 8.uf
        }
        if (name.isEmpty()) return
        box.set(x, 0f, width.toFloat(), h)
        paint.color = if (Theme.night) 0xFF1E5C46.toInt() else 0xFF14694B.toInt()
        canvas.drawRoundRect(box, 6.uf, 6.uf, paint)
        box.inset(4.uf, 4.uf)
        paint.color = if (Theme.night) 0xFF14386F.toInt() else 0xFF17458C.toInt()
        canvas.drawRoundRect(box, 3.uf, 3.uf, paint)
        ink.typeface = Type.bold
        ink.textSize = 22.uf
        ink.color = 0xFFFFFFFF.toInt()
        val shown = TextUtils.ellipsize(name, ink, box.width() - 24.uf, TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, box.left + 14.uf, h / 2 + 8.uf, ink)
    }
}

/** Centre la plaque de rue sous la voiture ; un nom trop long s'écarte de ce qui occupe la gauche. */
@SuppressLint("ViewConstructor")
class PlaqueSpot(private val plaque: StreetPlaque) : FrameLayout(plaque.context) {
    /** Largeur prise à gauche, par la vitesse. */
    var taken = 0
        set(value) {
            if (value == field) return
            field = value
            requestLayout()
        }

    init { addView(plaque, WRAP, WRAP) }

    override fun onMeasure(w: Int, h: Int) {
        val room = maxOf(0, MeasureSpec.getSize(w) - taken)
        plaque.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(MeasureSpec.getSize(w), plaque.measuredHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val left = maxOf(taken, (r - l - plaque.measuredWidth) / 2)
        plaque.layout(left, 0, left + plaque.measuredWidth, plaque.measuredHeight)
    }
}

/** La progression du morceau, en marquage au sol : tirets devant, ligne continue derrière. */
@SuppressLint("ViewConstructor")
class RoadBar(context: Context, private val ink: Int, private val played: Int, private val onSeek: ((Float) -> Unit)? = null) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var drag: Float? = null
    var fraction = 0f
        set(value) { if (kotlin.math.abs(field - value) > 0.001f) { field = value; if (drag == null) invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val h = 6.uf
        val y = (height - h) / 2
        val at = (drag ?: fraction).coerceIn(0f, 1f) * width
        paint.color = ink
        paint.alpha = 110
        val dash = 18.uf
        val gap = 12.uf
        var x = 0f
        while (x < width) {
            val from = maxOf(x, at)
            val to = minOf(x + dash, width.toFloat())
            if (to > from) canvas.drawRect(from, y, to, y + h, paint)
            x += dash + gap
        }
        paint.color = played
        canvas.drawRect(0f, y, at, y + h, paint)
        if (onSeek != null) canvas.drawRect(at - 3.uf, y - 9.uf, at + 3.uf, y + h + 9.uf, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val seek = onSeek ?: return false
        val f = (event.x / width).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); drag = f }
            MotionEvent.ACTION_MOVE -> drag = f
            MotionEvent.ACTION_UP -> { drag = null; fraction = f; seek(f) }
            MotionEvent.ACTION_CANCEL -> drag = null
        }
        invalidate()
        return true
    }
}
