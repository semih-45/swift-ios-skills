package fr.borne.launcher.pages

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.ui.MATCH
import fr.borne.launcher.ui.PageId
import fr.borne.launcher.ui.Plate
import fr.borne.launcher.ui.Scale
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.WRAP
import fr.borne.launcher.ui.button
import fr.borne.launcher.ui.column
import fr.borne.launcher.ui.pressable
import fr.borne.launcher.ui.put
import fr.borne.launcher.ui.row
import fr.borne.launcher.ui.set
import fr.borne.launcher.ui.text
import fr.borne.launcher.ui.u

/** Toutes les applis de la tablette, en grand. */
class AppsPage(host: MainActivity) : Page(host) {
    private val grid = GridView(host)
    private val hint = host.text("", if (Scale.narrow) 18 else 20, color = Theme.ink, lines = if (Scale.narrow) 2 else 1)
    private val adapter = Cells()
    private var picking = false

    override val view: View = host.column().apply {
        val head = host.row()
            .put(host.text("Applis", 32, bold = true), WRAP, WRAP, left = 8.u, right = 20.u)
            .put(hint, 0, WRAP, 1f)
            .put(host.button("Réglages", Theme.plate, Theme.ink, R.drawable.ic_settings, 23) { host.go(PageId.SETTINGS) }, WRAP, 72.u)
        put(head, MATCH, WRAP, bottom = 12.u)
        grid.adapter = adapter
        grid.numColumns = (host.stageWidth / 148.u).coerceIn(3, 9)
        grid.verticalSpacing = 10.u
        grid.horizontalSpacing = 10.u
        grid.isVerticalScrollBarEnabled = false
        grid.setSelector(android.R.color.transparent)
        grid.setOnItemClickListener { _, _, i, _ ->
            val entry = Apps.all[i]
            if (picking) { Apps.togglePin(entry); host.go(PageId.HOME) } else host.launch(entry)
        }
        grid.setOnItemLongClickListener { _, _, i, _ -> host.appMenu(Apps.all[i]); true }
        put(grid, MATCH, 0, 1f)
    }

    /** Ouvre la grille pour choisir un raccourci d'accueil. */
    fun pick() { picking = true; label() }

    private fun label() = hint.set(if (picking) "Touchez l'appli à mettre sur l'accueil" else "Appui long : mettre sur l'accueil")

    override fun onShow() { Apps.listen(refresh); label(); refresh() }
    override fun onHide() { Apps.unlisten(refresh); picking = false }

    override fun onBack(): Boolean {
        if (!picking) return false
        host.go(PageId.HOME)
        return true
    }

    private val refresh: () -> Unit = { adapter.notifyDataSetChanged() }

    private inner class Cells : BaseAdapter() {
        override fun getCount() = Apps.all.size
        override fun getItem(i: Int) = Apps.all[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val cell = old as? LinearLayout ?: host.column().apply {
                gravity = Gravity.CENTER
                background = Plate(Theme.plate).pressable()
                minimumHeight = 142.u
                put(ImageView(host), 74.u, 74.u, top = 14.u)
                put(host.text("", 19), WRAP, WRAP, left = 8.u, top = 10.u, right = 8.u, bottom = 14.u)
            }
            val entry = Apps.all[i]
            (cell.getChildAt(0) as ImageView).setImageDrawable(entry.icon)
            (cell.getChildAt(1) as TextView).text = entry.label
            cell.contentDescription = entry.label
            return cell
        }
    }
}
