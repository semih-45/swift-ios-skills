package fr.borne.launcher.map

import fr.borne.launcher.sys.Geo
import kotlin.math.atan2
import kotlin.math.hypot

/** Retrouve la voie sur laquelle on roule, à partir des données déjà présentes sur la tablette. */
object RoadFinder {
    private const val Z = TileRepo.MAX_DATA_ZOOM
    private const val REACH = 28.0 // mètres

    fun at(lat: Double, lon: Double, bearing: Double?): RoadName? {
        val n = 1 shl Z
        val x = Geo.mx(lon) * n
        val y = Geo.my(lat) * n
        val tile = TileRepo.data(Z, x.toInt(), y.toInt())
        if (tile == null) {
            TileRepo.requestData(Z, x.toInt(), y.toInt())
            return null
        }
        return nearest(tile, x, y, Geo.metersPerUnit(lat) / n / DataTile.EXTENT, bearing)
    }

    /** [x], [y] en nombre de tuiles ; [unit] : mètres par unité de tuile. */
    fun nearest(tile: DataTile, x: Double, y: Double, unit: Double, bearing: Double?): RoadName? {
        val px = ((x - tile.x) * DataTile.EXTENT).toFloat()
        val py = ((y - tile.y) * DataTile.EXTENT).toFloat()
        var best: RoadName? = null
        var bestScore = REACH
        for (road in tile.names) {
            for (i in 0 until road.xs.size - 1) {
                val ax = road.xs[i]
                val ay = road.ys[i]
                val dx = road.xs[i + 1] - ax
                val dy = road.ys[i + 1] - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
                var score = hypot(px - ax - dx * t, py - ay - dy * t) * unit
                if (score >= bestScore) continue
                if (bearing != null) {
                    // Une rue de travers est sûrement celle que l'on croise.
                    val heading = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble()))
                    val gap = Geo.angleGap(heading, bearing).let { if (it > 90) 180 - it else it }
                    if (gap > 35) score += 14
                }
                if (score < bestScore) {
                    bestScore = score
                    best = road
                }
            }
        }
        return best
    }
}
