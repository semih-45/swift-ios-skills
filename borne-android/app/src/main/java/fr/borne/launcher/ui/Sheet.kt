package fr.borne.launcher.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import fr.borne.launcher.R

/** Un panneau posé par-dessus l'écran, refermé en touchant à côté. */
@SuppressLint("ViewConstructor")
class Sheet(context: Context, title: String, private val onClose: () -> Unit) : FrameLayout(context) {
    private val body: LinearLayout = context.column()

    init {
        setBackgroundColor(0x99000000.toInt())
        isClickable = true
        setOnClickListener { close() }
        val head = context.row()
            .put(context.text(title, 29, bold = true, lines = 2), 0, WRAP, 1f, left = 26.u, top = 18.u, bottom = 18.u)
            .put(context.iconButton(R.drawable.ic_close, "Fermer", fill = 0) { close() }, 76.u, 76.u, right = 6.u)
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        val card = context.column()
            .put(head, MATCH, WRAP)
            .put(scroll, MATCH, WRAP, 0f, left = 14.u, right = 14.u, bottom = 14.u)
        card.background = Plate(Theme.plate)
        card.isClickable = true
        put(card, 560.u, WRAP, Gravity.CENTER, 20.u, 20.u, 20.u, 20.u)
    }

    fun close() = onClose()

    /** Une ligne : icône d'appli ou pictogramme, libellé, précision éventuelle. */
    fun option(label: String, detail: String = "", icon: Int = 0, image: Drawable? = null, tint: Int = Theme.ink, onClick: () -> Unit): Sheet {
        val line = context.row().apply {
            background = Plate(Theme.well).pressable()
            setPadding(18.u, 0, 18.u, 0)
            minimumHeight = 80.u
            setOnClickListener { close(); onClick() }
            contentDescription = label
        }
        when {
            image != null -> line.put(ImageView(context).apply { setImageDrawable(image) }, 50.u, 50.u, right = 18.u)
            icon != 0 -> line.put(context.picto(icon, tint), 32.u, 32.u, left = 9.u, right = 27.u)
        }
        val words = context.column().put(context.text(label, 25, bold = true, color = tint), WRAP, WRAP)
        if (detail.isNotEmpty()) words.put(context.text(detail, 20, color = Theme.inkSoft, lines = 2), WRAP, WRAP, top = 4.u)
        line.put(words, 0, WRAP, 1f)
        body.put(line, MATCH, WRAP, bottom = 8.u)
        return this
    }

    /** Des chiffres côte à côte : valeur en grand, légende dessous. */
    fun figures(vararg cells: Pair<String, String>): Sheet {
        val row = context.row()
        cells.forEach { (value, label) ->
            row.put(
                context.column().put(context.text(value, 31, bold = true), WRAP, WRAP)
                    .put(context.text(label, 19, color = Theme.inkSoft, lines = 2), WRAP, WRAP, top = 4.u),
                0, WRAP, 1f,
            )
        }
        body.put(row, MATCH, WRAP, left = 12.u, right = 12.u, bottom = 22.u)
        return this
    }

    fun note(text: String): Sheet {
        body.put(context.text(text, 22, color = Theme.inkSoft, lines = 8), MATCH, WRAP, left = 12.u, right = 12.u, bottom = 16.u)
        return this
    }

    fun custom(view: View, height: Int = WRAP): Sheet {
        body.put(view, MATCH, height, bottom = 8.u)
        return this
    }
}
