package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import fr.borne.launcher.nav.Kind
import fr.borne.launcher.nav.Maneuver
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Dessine la flèche d'une manœuvre avec son angle réel, sur une grille de 48. */
@SuppressLint("ViewConstructor")
class ManeuverIcon(context: Context) : View(context) {
    var maneuver: Maneuver? = null
        set(value) { if (field !== value) { field = value; invalidate() } }
    var ink = Theme.ink
        set(value) { if (field != value) { field = value; invalidate() } }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val digit = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val m = maneuver ?: return
        val s = minOf(width, height) / 48f
        canvas.save()
        canvas.translate((width - 48 * s) / 2, (height - 48 * s) / 2)
        canvas.scale(s, s)
        stroke.color = ink
        fill.color = ink
        stroke.strokeWidth = 6.4f
        when (m.kind) {
            Kind.ARRIVE -> flag(canvas)
            Kind.ROUNDABOUT -> roundabout(canvas, m)
            Kind.FORK, Kind.EXIT, Kind.RAMP -> branch(canvas, m.turn)
            Kind.MERGE -> merge(canvas, m.turn)
            else -> turn(canvas, m.turn)
        }
        canvas.restore()
    }

    private fun turn(canvas: Canvas, angle: Int) {
        val side = if (angle < 0) -1f else 1f
        path.rewind()
        when (abs(angle)) {
            0 -> { path.moveTo(24f, 44f); path.lineTo(24f, 18f); finish(canvas, 24f, 18f, 0f) }
            in 1..60 -> {
                val x = 24 - side * 6
                path.moveTo(x, 44f); path.lineTo(x, 28f)
                path.quadTo(x, 24f, x + side * 3f, 21f)
                path.lineTo(x + side * 9f, 15f)
                finish(canvas, x + side * 9f, 15f, side * 45f)
            }
            in 61..112 -> {
                val x = 24 - side * 9
                path.moveTo(x, 44f); path.lineTo(x, 26f)
                path.quadTo(x, 18f, x + side * 8f, 18f)
                path.lineTo(x + side * 13f, 18f)
                finish(canvas, x + side * 13f, 18f, side * 90f)
            }
            in 113..160 -> {
                val x = 24 - side * 9
                path.moveTo(x, 44f); path.lineTo(x, 13f)
                path.lineTo(x + side * 14f, 27f)
                finish(canvas, x + side * 14f, 27f, side * 135f)
            }
            else -> {
                path.moveTo(34f, 44f); path.lineTo(34f, 20f)
                path.arcTo(RectF(14f, 9f, 34f, 29f), 0f, -180f)
                path.lineTo(14f, 27f)
                finish(canvas, 14f, 27f, 180f)
            }
        }
    }

    /** Une voie qui se détache : la branche suivie est pleine, l'autre s'efface. */
    private fun branch(canvas: Canvas, angle: Int) {
        val side = if (angle < 0) -1f else 1f
        val x = 24 - side * 7
        stroke.alpha = 90
        path.rewind()
        path.moveTo(x, 30f); path.lineTo(x, 6f)
        canvas.drawPath(path, stroke)
        stroke.color = ink
        path.rewind()
        path.moveTo(x, 44f); path.lineTo(x, 32f)
        path.quadTo(x, 26f, x + side * 5f, 22f)
        path.lineTo(x + side * 12f, 15f)
        finish(canvas, x + side * 12f, 15f, side * 45f)
    }

    private fun merge(canvas: Canvas, angle: Int) {
        val side = if (angle < 0) 1f else -1f // on arrive du côté opposé à celui où l'on se rabat
        stroke.alpha = 90
        path.rewind()
        path.moveTo(24f, 44f); path.lineTo(24f, 30f)
        canvas.drawPath(path, stroke)
        stroke.color = ink
        path.rewind()
        path.moveTo(24 + side * 13f, 43f)
        path.quadTo(24 + side * 11f, 32f, 24 + side * 4f, 28f)
        path.quadTo(24f, 25f, 24f, 18f)
        finish(canvas, 24f, 18f, 0f)
    }

    private fun roundabout(canvas: Canvas, m: Maneuver) {
        // On entre par le bas et l'on tourne dans le sens inverse des aiguilles.
        val r = 10.5f
        val cy = 25f
        stroke.strokeWidth = 5.4f
        stroke.alpha = 90
        canvas.drawCircle(24f, cy, r, stroke)
        stroke.color = ink
        val out = m.turn.toFloat()
        val sweep = (180f - out).let { if (it < 25f) it + 360f else it }
        path.rewind()
        path.moveTo(24f, 46f)
        path.lineTo(24f, cy + r)
        path.arcTo(RectF(24 - r, cy - r, 24 + r, cy + r), 90f, -sweep.coerceAtMost(359f))
        val rad = Math.toRadians(out.toDouble())
        val dx = sin(rad).toFloat()
        val dy = -cos(rad).toFloat()
        val ex = 24 + dx * (r + 3.5f)
        val ey = cy + dy * (r + 3.5f)
        path.lineTo(ex, ey)
        finish(canvas, ex, ey, out, 7.4f)
        if (m.exit > 0) {
            digit.typeface = Type.bold
            digit.color = ink
            digit.textSize = 11f
            canvas.drawText("${m.exit}", 24f, cy + 4f, digit)
        }
    }

    private fun flag(canvas: Canvas) {
        canvas.drawRect(11f, 6f, 15.5f, 44f, fill)
        path.rewind()
        path.moveTo(18f, 7f); path.lineTo(41f, 7f); path.lineTo(35f, 16f); path.lineTo(41f, 25f); path.lineTo(18f, 25f)
        path.close()
        canvas.drawPath(path, fill)
    }

    /** Trace la tige puis pose la pointe, orientée de [angle] degrés. */
    private fun finish(canvas: Canvas, x: Float, y: Float, angle: Float, size: Float = 9.6f) {
        canvas.drawPath(path, stroke)
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        path.rewind()
        path.moveTo(0f, -size * 1.25f)
        path.lineTo(size, size * 0.12f)
        path.lineTo(-size, size * 0.12f)
        path.close()
        canvas.drawPath(path, fill)
        canvas.restore()
    }
}
