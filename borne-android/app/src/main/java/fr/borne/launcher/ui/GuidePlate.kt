package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import fr.borne.launcher.map.Shield
import fr.borne.launcher.nav.Kind
import fr.borne.launcher.nav.Nav
import fr.borne.launcher.nav.Phrases
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Units
import kotlin.math.abs

/** Le panneau de la prochaine manœuvre : bleu vers une autoroute, vert vers une nationale, blanc sinon. */
@SuppressLint("ViewConstructor")
class GuidePlate(context: Context) : LinearLayout(context) {
    private val icon = ManeuverIcon(context)
    private val distance = context.text("", 46, bold = true)
    private val street = context.text("", STREET, bold = true, lines = 2)
    private val then = ManeuverIcon(context)
    private val thenLabel = context.text("puis", 20)
    private val thenBox = context.row(thenLabel, then).apply { gravity = Gravity.CENTER_VERTICAL }
    private var colors = 0 to 0

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(18.u, 16.u, 20.u, 16.u)
        minimumHeight = 124.u
        put(icon, 88.u, 88.u, right = 16.u)
        then.layoutParams = LayoutParams(36.u, 36.u).apply { leftMargin = 6.u }
        val top = context.row().put(distance, 0, WRAP, 1f).put(thenBox, WRAP, WRAP)
        put(context.column().put(top, MATCH, WRAP).put(street, WRAP, WRAP, top = 6.u), 0, WRAP, 1f)
    }

    /** « Rouen, St Germain en L. » : on rétrécit un peu plutôt que de laisser « L. » seul à la ligne. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val room = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight - 104.u
        val name = street.text.toString()
        val probe = Paint(street.paint).apply { textSize = STREET.uf }
        val wide = probe.measureText(name)
        var size = STREET.uf
        if (name.substringAfterLast(' ').length <= 3 && wide > room && wide < room * 1.22f) {
            size *= room / wide
            // Aux petites tailles, les lettres s'arrondissent au pixel : on vérifie au lieu de calculer.
            while (probe.apply { textSize = size }.measureText(name) > room - 2) size -= 0.5f
        }
        if (abs(size - street.textSize) > 0.5f) street.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        super.onMeasure(widthSpec, heightSpec)
    }

    fun update(state: Nav.State.Guiding) {
        val p = state.progress
        val next = p?.next
        val status = when {
            state.rerouting -> "Nouvel itinéraire…"
            p == null || !LocationHub.live -> "Recherche du signal GPS…"
            else -> null
        }
        paint(if (status == null && next?.kind != Kind.ARRIVE) Shield.panel(next?.ref) else Theme.plate to Theme.ink)
        icon.maneuver = next ?: state.route.maneuvers.firstOrNull()
        icon.alpha = if (status == null) 1f else 0.35f
        if (status != null || next == null) {
            distance.show(false)
            street.set(status ?: "Suivez l'itinéraire")
            thenBox.show(false)
            return
        }
        distance.show(true)
        distance.set(Units.distanceText(p.toNext))
        street.set(Phrases.title(next))
        val after = p.then?.takeIf { it.along - next.along < 180 && next.kind != Kind.ARRIVE }
        thenBox.show(after != null)
        if (after != null) then.maneuver = after
    }

    private fun paint(next: Pair<Int, Int>) {
        if (next == colors) return
        colors = next
        val (back, ink) = next
        background = Plate(back, if (ink == Theme.ON_SIGN) Theme.ON_SIGN else Theme.plateEdge)
        listOf(distance, street, thenLabel).forEach { it.setTextColor(ink) }
        icon.ink = ink
        then.ink = ink
    }

    private companion object {
        const val STREET = 27
    }
}

/** Arrivée, distance et temps restants, sur une ligne. */
@SuppressLint("ViewConstructor")
class EtaStrip(context: Context, gap: Int = 26) : LinearLayout(context) {
    private val arrival = context.text("", 32, bold = true)
    private val distance = context.text("", 26, bold = true)
    private val time = context.text("", 26, bold = true)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.BOTTOM
        fun cell(value: android.widget.TextView, label: String) =
            context.column().put(value, WRAP, WRAP).put(context.text(label, 18, color = Theme.inkSoft), WRAP, WRAP, top = 3.u)
        put(cell(arrival, "arrivée"), WRAP, WRAP, right = gap.u)
        put(cell(time, "restant"), WRAP, WRAP, right = gap.u)
        put(cell(distance, "à parcourir"), WRAP, WRAP)
    }

    fun update(state: Nav.State.Guiding) {
        val seconds = state.progress?.seconds ?: state.route.duration
        val meters = state.progress?.remaining ?: state.route.length
        arrival.set(Units.clock(System.currentTimeMillis() + (seconds * 1000).toLong()))
        time.set(Units.duration(seconds))
        distance.set(Units.distanceText(meters))
    }
}
