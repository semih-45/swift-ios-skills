package fr.borne.launcher.map

import kotlin.math.pow

/** Les couleurs et les largeurs de la carte. Même hiérarchie que les cartes routières françaises. */
class MapStyle private constructor(
    val land: Int,
    val areas: IntArray,
    val buildingEdge: Int,
    val waterway: Int,
    val fills: IntArray,
    val casings: IntArray,
    val rail: Int,
    val border: Int,
    val placeInk: Int,
    val roadInk: Int,
    val halo: Int,
    val route: Int,
    val routeCasing: Int,
    val routeDone: Int,
) {
    companion object {
        private fun c(vararg v: Long) = IntArray(v.size) { v[it].toInt() }

        val DAY = MapStyle(
            land = 0xFFECEDE6.toInt(),
            //        habité      herbe       bois        sable       parc        civique     industrie   eau         quai        bâtiment
            areas = c(0xFFE4E4DF, 0xFFD8E4C7, 0xFFC5D9B3, 0xFFF0E6C8, 0xFFD3E3C1, 0xFFEAE3DC, 0xFFE2DFE2, 0xFFA8CCE3, 0xFFE4E4DF, 0xFFD6D5CE),
            buildingEdge = 0xFFC4C3BB.toInt(),
            waterway = 0xFF9CC4DE.toInt(),
            //        chemin      desserte    rue         tertiaire   secondaire  primaire    nationale   autoroute
            fills = c(0xFFB5AE9B, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFE9A6, 0xFFFBD24E, 0xFFF08A5D, 0xFFE0523F),
            casings = c(0x00000000, 0xFFCDCFC9, 0xFFBFC1BB, 0xFFABADA6, 0xFFC9A94A, 0xFFBD9114, 0xFFB5532A, 0xFF9C281B),
            rail = 0xFF9A9D98.toInt(),
            border = 0xFF7E6B90.toInt(),
            placeInk = 0xFF1F2122.toInt(),
            roadInk = 0xFF333736.toInt(),
            halo = 0xF2F7F7F3.toInt(),
            route = 0xFF0A62C4.toInt(),
            routeCasing = 0xFFFFFFFF.toInt(),
            routeDone = 0xFF8FA0AE.toInt(),
        )

        val NIGHT = MapStyle(
            land = 0xFF15181A.toInt(),
            areas = c(0xFF1A1D1F, 0xFF182019, 0xFF17211A, 0xFF211F19, 0xFF182219, 0xFF1E1D1F, 0xFF1B1B1F, 0xFF102A3D, 0xFF1A1D1F, 0xFF23282A),
            buildingEdge = 0xFF2D3335.toInt(),
            waterway = 0xFF14354B.toInt(),
            fills = c(0xFF4A4A40, 0xFF33393B, 0xFF3D4446, 0xFF495153, 0xFF675D39, 0xFF87722D, 0xFF925237, 0xFFA33C2F),
            casings = c(0x00000000, 0xFF0D0F10, 0xFF0D0F10, 0xFF0D0F10, 0xFF0D0F10, 0xFF0D0F10, 0xFF0D0F10, 0xFF0D0F10),
            rail = 0xFF4A5052.toInt(),
            border = 0xFF7C6C8A.toInt(),
            placeInk = 0xFFECEBE4.toInt(),
            roadInk = 0xFFC3C8C5.toInt(),
            halo = 0xE6101213.toInt(),
            route = 0xFF4C9DF5.toInt(),
            routeCasing = 0xFF0B1D30.toInt(),
            routeDone = 0xFF46525C.toInt(),
        )

        fun of(night: Boolean) = if (night) NIGHT else DAY

        // Couples (zoom, largeur) pour une tuile de 512 unités.
        private val WIDTHS = arrayOf(
            floatArrayOf(15f, 0.9f, 17f, 2.2f, 19f, 5f),
            floatArrayOf(14f, 1f, 15f, 2.4f, 16f, 5f, 17f, 9f, 19f, 24f),
            floatArrayOf(12f, 0.7f, 13f, 1.5f, 14f, 3f, 15f, 6f, 16f, 11f, 17f, 19f, 19f, 48f),
            floatArrayOf(10f, 0.7f, 12f, 1.9f, 14f, 5f, 15f, 8f, 16f, 14f, 17f, 23f, 19f, 56f),
            floatArrayOf(9f, 0.8f, 12f, 2.6f, 14f, 6.4f, 15f, 9.5f, 16f, 16f, 17f, 26f, 19f, 60f),
            floatArrayOf(7f, 0.8f, 10f, 1.9f, 12f, 3.4f, 14f, 7.5f, 15f, 11f, 16f, 18f, 17f, 29f, 19f, 66f),
            floatArrayOf(5f, 0.8f, 8f, 1.7f, 10f, 2.6f, 12f, 4.2f, 14f, 8.5f, 15f, 12f, 16f, 19f, 17f, 30f, 19f, 68f),
            floatArrayOf(4f, 0.8f, 8f, 2.1f, 10f, 3.2f, 12f, 5f, 14f, 9.5f, 15f, 13f, 16f, 20f, 17f, 32f, 19f, 70f),
        )
        private val MIN_ZOOM = intArrayOf(16, 14, 12, 10, 9, 7, 5, 4)

        fun visible(road: Int, zoom: Int) = zoom >= MIN_ZOOM[road]

        fun width(road: Int, zoom: Float): Float {
            val stops = WIDTHS[road]
            if (zoom <= stops[0]) return stops[1]
            var i = 2
            while (i < stops.size) {
                if (zoom <= stops[i]) {
                    val t = (zoom - stops[i - 2]) / (stops[i] - stops[i - 2])
                    return stops[i - 1] * (stops[i + 1] / stops[i - 1]).pow(t)
                }
                i += 2
            }
            return stops[stops.size - 1]
        }
    }
}
