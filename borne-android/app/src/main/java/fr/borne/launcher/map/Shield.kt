package fr.borne.launcher.map

import fr.borne.launcher.ui.Theme

/** Le cartouche des numéros de route, aux couleurs réglementaires françaises. */
object Shield {
    /** Fond et texte. */
    fun colors(ref: String, road: Int): Pair<Int, Int> = when (ref.firstOrNull()?.uppercaseChar()) {
        'A', 'N' -> Theme.red to Theme.ON_SIGN
        'D' -> Theme.yellow to Theme.ON_YELLOW
        'E' -> Theme.green to Theme.ON_SIGN
        'M' -> Theme.blue to Theme.ON_SIGN
        else -> if (road >= Road.TRUNK) Theme.red to Theme.ON_SIGN else 0xFFF7F7F3.toInt() to Theme.ON_YELLOW
    }

    /** Fond d'un panneau de direction : bleu vers l'autoroute, vert vers une nationale, blanc sinon. */
    fun panel(ref: String?): Pair<Int, Int> = when (ref?.firstOrNull()?.uppercaseChar()) {
        'A' -> Theme.blue to Theme.ON_SIGN
        'N' -> Theme.green to Theme.ON_SIGN
        else -> Theme.plate to Theme.ink
    }
}
