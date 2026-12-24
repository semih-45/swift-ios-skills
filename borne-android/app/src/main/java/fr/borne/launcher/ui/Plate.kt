package fr.borne.launcher.ui

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable

/** Une plaque de signalisation : un aplat, et au besoin le listel, ce filet en retrait du bord. */
class Plate(
    private val fill: Int,
    private val edge: Int = 0,
    private val radius: Float = 12.uf,
    private val inset: Float = 4.5f.uf,
    private val stroke: Float = 2.uf,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawRoundRect(rect, radius, radius, paint)
        if (edge != 0) {
            val d = inset + stroke / 2
            rect.inset(d, d)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = edge
            val r = (radius - d).coerceAtLeast(1f)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Imposé par Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Fond des éléments posés sur la carte. La nuit, un filet les détache du plan, presque aussi sombre. */
fun floating() = Plate(Theme.plate, if (Theme.night) Theme.line else 0, inset = 0f)

/** Ajoute le retour visuel de l'appui à n'importe quel fond. */
fun Drawable.pressable(press: Int = Theme.plateDown): Drawable =
    RippleDrawable(ColorStateList.valueOf(press), this, null)
