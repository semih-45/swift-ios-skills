package fr.borne.launcher.nav

import fr.borne.launcher.sys.Units
import java.util.Locale

/** Les instructions en français, à l'écran et à la voix. */
object Phrases {
    /** Ordre complet, sans la distance : « tournez à droite dans la rue Soufflot ». */
    fun order(m: Maneuver): String {
        val side = side(m.turn)
        val where = onto(m)
        return when (m.kind) {
            Kind.DEPART -> "suivez l'itinéraire"
            Kind.TURN -> (if (m.endOfRoad) "au bout de la route, " else "") + turn(m.turn) + where
            Kind.FORK -> if (m.turn == 0) "continuez tout droit$where" else "restez à $side$where"
            Kind.MERGE -> "insérez-vous$where"
            Kind.RAMP -> (if (m.turn == 0) "prenez la bretelle" else "prenez la bretelle à $side") + direction(m)
            Kind.EXIT -> (m.exitRef?.let { "prenez la sortie $it" } ?: "prenez la sortie") + direction(m)
            Kind.ROUNDABOUT -> "au rond-point, " +
                (if (m.exit > 0) "prenez la ${ordinal(m.exit)} sortie" else roundaboutSide(m.turn)) + where
            Kind.ARRIVE -> "vous arriverez à destination"
        }
    }

    /** Version brève, pour le dernier moment. */
    fun brief(m: Maneuver): String = when (m.kind) {
        Kind.TURN -> turn(m.turn)
        Kind.ROUNDABOUT -> if (m.exit > 0) "prenez la ${ordinal(m.exit)} sortie" else roundaboutSide(m.turn)
        Kind.ARRIVE -> "vous arrivez à destination"
        else -> order(m)
    }

    /** Ce que l'on lit en gros sur le panneau : la voie à prendre. */
    fun title(m: Maneuver): String = when (m.kind) {
        Kind.ARRIVE -> "Arrivée"
        Kind.EXIT -> listOfNotNull(m.exitRef?.let { "Sortie $it" }, m.toward ?: m.ref ?: m.name.ifEmpty { null })
            .joinToString(" · ").ifEmpty { "Sortie" }
        Kind.RAMP, Kind.FORK, Kind.MERGE -> m.toward ?: m.ref ?: m.name.ifEmpty { capital(brief(m)) }
        else -> m.name.ifEmpty { m.ref ?: m.toward ?: capital(brief(m)) }
    }

    fun ahead(m: Maneuver, meters: Double) = "Dans ${Units.spokenDistance(meters)}, ${order(m)}"

    fun capital(s: String) = s.replaceFirstChar { it.titlecase(Locale.FRANCE) }

    private fun side(turn: Int) = if (turn < 0) "gauche" else "droite"

    private fun turn(turn: Int): String {
        val side = side(turn)
        return when (kotlin.math.abs(turn)) {
            0 -> "continuez tout droit"
            in 1..60 -> "tournez légèrement à $side"
            in 61..112 -> "tournez à $side"
            in 113..160 -> "tournez franchement à $side"
            else -> "faites demi-tour"
        }
    }

    private fun roundaboutSide(turn: Int) = when {
        kotlin.math.abs(turn) < 35 -> "continuez tout droit"
        kotlin.math.abs(turn) > 160 -> "faites demi-tour"
        else -> "sortez à ${side(turn)}"
    }

    fun ordinal(n: Int) = if (n == 1) "1re" else "${n}e"

    private fun direction(m: Maneuver) = m.toward?.let { ", direction $it" } ?: onto(m)

    private fun onto(m: Maneuver): String = when {
        m.kind == Kind.ARRIVE -> ""
        m.name.isNotEmpty() -> " " + street(m.name)
        m.ref != null -> " " + road(m.ref)
        m.toward != null -> ", direction ${m.toward}"
        else -> ""
    }

    private fun road(ref: String): String {
        val letter = ref.firstOrNull()?.uppercaseChar()
        return when (letter) {
            'A', 'E' -> "sur l'$ref"
            'N', 'D', 'M' -> "sur la $ref"
            else -> "sur $ref"
        }
    }

    private val DANS_LA = setOf("rue", "ruelle", "montée", "venelle", "cité", "villa", "résidence", "grande", "grand'rue")
    private val DANS_LE = setOf("passage", "square", "faubourg", "chemin", "clos", "lotissement", "hameau")
    private val DANS_L = setOf("allée", "impasse")
    private val SUR_LA = setOf("place", "route", "promenade", "rocade", "voie", "chaussée", "corniche", "bretelle", "placette", "pénétrante")
    private val SUR_LE = setOf("boulevard", "quai", "pont", "cours", "rond-point", "mail", "parvis", "sentier", "viaduc", "tunnel")
    private val SUR_L = setOf("avenue", "autoroute", "esplanade")

    /** « Rue de Rivoli » devient « dans la rue de Rivoli » ; la voix y gagne beaucoup. */
    fun street(name: String): String {
        val first = name.substringBefore(' ')
        val low = first.lowercase(Locale.FRANCE)
        val rest = name.substring(first.length)
        return when (low) {
            in DANS_LA -> "dans la $low$rest"
            in DANS_LE -> "dans le $low$rest"
            in DANS_L -> "dans l'$low$rest"
            in SUR_LA -> "sur la $low$rest"
            in SUR_LE -> "sur le $low$rest"
            in SUR_L -> "sur l'$low$rest"
            else -> "sur $name"
        }
    }
}
