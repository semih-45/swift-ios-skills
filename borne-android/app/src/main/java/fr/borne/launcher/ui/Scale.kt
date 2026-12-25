package fr.borne.launcher.ui

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unité de dessin « u » : 1/600 de la hauteur en paysage, 1/600 de la largeur en portrait.
 *
 * Les tablettes de voiture annoncent souvent une densité fantaisiste. On ignore donc les dp et on
 * dessine en proportion de l'écran : l'interface garde la même allure de 800x480 à 2000x1200.
 */
object Scale {
    var k = 1f
        private set
    var portrait = false
        private set
    /** Tablette debout et étroite, 16:10 ou plus allongée : la barre du trajet y prend toute la largeur. */
    var narrow = false
        private set

    fun update(width: Int, height: Int) {
        portrait = height > width
        k = if (portrait) min(width / 600f, height / 1000f) else min(height / 600f, width / 960f)
        if (k <= 0f) k = 1f
        narrow = portrait && width / k < 700f
    }
}

val Number.uf: Float get() = toFloat() * Scale.k
val Number.u: Int get() = (toFloat() * Scale.k).roundToInt()
