package fr.borne.launcher.nav

import fr.borne.launcher.sys.Units

/**
 * Décide quand parler : une annonce de loin, un rappel, puis l'ordre au dernier moment.
 * Les distances s'allongent avec la vitesse pour laisser toujours à peu près le même temps.
 */
class Announcer(private val route: Route) {
    private var target: Maneuver? = null
    private var stage = 0
    private var started = false
    private var arrivedSaid = false

    /** Ce qu'il faut dire maintenant, ou null pour se taire. */
    fun next(progress: Progress, speed: Double): String? {
        if (progress.arrived) {
            if (arrivedSaid) return null
            arrivedSaid = true
            val side = route.maneuvers.lastOrNull()?.takeIf { it.kind == Kind.ARRIVE }?.turn ?: 0
            return "Vous êtes à destination." + when {
                side < 0 -> " Elle se trouve sur la gauche."
                side > 0 -> " Elle se trouve sur la droite."
                else -> ""
            }
        }
        val m = progress.next ?: return null
        val left = progress.toNext
        if (m !== target) {
            val passed = target != null
            target = m
            stage = 0
            // Longue ligne droite après une manœuvre : on rassure le conducteur.
            if (passed && left > 5000) return "Continuez pendant ${Units.spokenDistance(left)}."
        }
        val (far, near) = when {
            speed >= 25 -> 2000.0 to 700.0
            speed >= 15 -> 1000.0 to 350.0
            else -> 400.0 to 150.0
        }
        val now = speed.coerceAtLeast(4.0) * 4 + 12
        val first = !started
        val said = when {
            stage < 3 && left <= now -> { stage = 3; Phrases.capital(Phrases.brief(m)) + follow(progress) }
            stage < 2 && left <= near && left > now * 1.3 -> { stage = 2; Phrases.ahead(m, left) + follow(progress) }
            stage < 1 && left <= far && left > near * 1.4 -> { stage = 1; Phrases.ahead(m, left) + "." }
            first && left > far -> "Suivez la route pendant ${Units.spokenDistance(left)}."
            else -> null
        }
        if (said != null) started = true
        return said
    }

    /** Deux manœuvres coup sur coup s'annoncent ensemble. */
    private fun follow(p: Progress): String {
        val m = p.next ?: return "."
        val then = p.then ?: return "."
        val gap = then.along - m.along
        if (m.kind == Kind.ARRIVE || gap > 130) return "."
        if (then.kind == Kind.ARRIVE) return ", puis vous serez à destination."
        return ", puis ${Phrases.brief(then)}."
    }
}
