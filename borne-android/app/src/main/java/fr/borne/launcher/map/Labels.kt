package fr.borne.launcher.map

import android.graphics.Paint
import android.graphics.RectF
import fr.borne.launcher.ui.Type
import fr.borne.launcher.ui.uf
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Un texte posé sur la carte, ancré à un point du monde. [angle] est l'angle de la voie, carte au nord. */
class Label(
    val text: String,
    val mx: Double,
    val my: Double,
    val angle: Float,
    val size: Float,
    val bold: Boolean,
    val kind: Int,
    val road: Int = 0,
) {
    companion object {
        const val ROAD = 0
        const val SHIELD = 1
        const val PLACE = 2
    }
}

/** Instantané de la caméra, pour calculer hors du fil d'affichage. */
class Camera(
    val cx: Double, val cy: Double, val zoom: Double, val bearing: Double,
    val focusX: Float, val focusY: Float, val width: Int, val height: Int, val tilePx: Double,
) {
    val world = tilePx * Math.pow(2.0, zoom)
    val cosB = cos(Math.toRadians(bearing))
    val sinB = sin(Math.toRadians(bearing))

    fun screenX(mx: Double, my: Double): Float {
        val dx = (mx - cx) * world
        val dy = (my - cy) * world
        return (focusX + dx * cosB + dy * sinB).toFloat()
    }

    fun screenY(mx: Double, my: Double): Float {
        val dx = (mx - cx) * world
        val dy = (my - cy) * world
        return (focusY - dx * sinB + dy * cosB).toFloat()
    }
}

/** Choisit les noms à afficher : les plus utiles d'abord, jamais deux l'un sur l'autre. */
object LabelLayout {
    private const val MAX_ROADS = 22
    private const val BEND = 14f

    fun place(camera: Camera, tiles: List<DataTile>, reserved: List<RectF>): List<Label> {
        val out = ArrayList<Label>()
        val taken = ArrayList(reserved)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val screen = RectF(0f, 0f, camera.width.toFloat(), camera.height.toFloat())

        fun free(box: RectF) = taken.none { RectF.intersects(it, box) }

        places(camera, tiles, paint, screen, out, taken, ::free)
        shields(camera, tiles, paint, screen, out, taken, ::free)
        if (camera.zoom >= 13.5) roads(camera, tiles, paint, screen, out, taken, ::free)
        return out
    }

    private fun wanted(kind: String, rank: Int, zoom: Double): Float = when (kind) {
        "city" -> if (zoom < 14.5 && (zoom > 7 || rank <= 8)) 26f else 0f
        "town" -> if (zoom in 8.0..15.0 && (zoom > 9.5 || rank <= 11)) 21f else 0f
        "village" -> if (zoom in 10.5..16.0) 18f else 0f
        "suburb", "quarter" -> if (zoom in 12.5..15.6) 16f else 0f
        "hamlet", "neighbourhood", "isolated_dwelling" -> if (zoom in 13.6..17.0) 15f else 0f
        else -> 0f
    }

    private fun places(
        c: Camera, tiles: List<DataTile>, paint: Paint, screen: RectF,
        out: MutableList<Label>, taken: MutableList<RectF>, free: (RectF) -> Boolean,
    ) {
        class Candidate(val place: PlaceName, val mx: Double, val my: Double, val size: Float)
        val all = ArrayList<Candidate>()
        for (tile in tiles) {
            val n = (1 shl tile.z).toDouble()
            for (p in tile.places) {
                val size = wanted(p.kind, p.rank, c.zoom)
                if (size == 0f) continue
                all.add(Candidate(p, (tile.x + p.x / DataTile.EXTENT) / n, (tile.y + p.y / DataTile.EXTENT) / n, size))
            }
        }
        all.sortWith(compareBy({ -it.size }, { it.place.rank }))
        val seen = HashSet<String>()
        for (candidate in all) {
            if (out.size >= 26) break
            val x = c.screenX(candidate.mx, candidate.my)
            val y = c.screenY(candidate.mx, candidate.my)
            if (!screen.contains(x, y) || !seen.add(candidate.place.name)) continue
            val bold = candidate.size >= 21f
            paint.typeface = if (bold) Type.bold else Type.regular
            paint.textSize = candidate.size.uf
            val w = paint.measureText(candidate.place.name) / 2 + 8.uf
            val h = candidate.size.uf * 0.75f
            val box = RectF(x - w, y - h, x + w, y + h)
            if (!free(box)) continue
            taken.add(box)
            out.add(Label(candidate.place.name, candidate.mx, candidate.my, 0f, candidate.size.uf, bold, Label.PLACE))
        }
    }

    private fun shields(
        c: Camera, tiles: List<DataTile>, paint: Paint, screen: RectF,
        out: MutableList<Label>, taken: MutableList<RectF>, free: (RectF) -> Boolean,
    ) {
        val lowest = when {
            c.zoom < 9 -> Road.MOTORWAY
            c.zoom < 11 -> Road.TRUNK
            c.zoom < 13 -> Road.PRIMARY
            else -> Road.SECONDARY
        }
        val placed = ArrayList<Triple<String, Float, Float>>()
        paint.typeface = Type.bold
        paint.textSize = 15.uf
        for (tile in tiles) {
            val t = Projector(c, tile)
            for (name in tile.names) {
                if (name.road < lowest) break // triées de la plus importante à la plus petite
                val ref = name.ref ?: continue
                if (placed.size >= 12) return
                val i = name.xs.size / 2
                val x = t.x(name.xs[i], name.ys[i])
                val y = t.y(name.xs[i], name.ys[i])
                if (!screen.contains(x, y)) continue
                if (placed.any { it.first == ref && hypot(it.second - x, it.third - y) < 330.uf }) continue
                val w = paint.measureText(ref) / 2 + 10.uf
                val box = RectF(x - w, y - 14.uf, x + w, y + 14.uf)
                if (!free(box)) continue
                taken.add(box)
                placed.add(Triple(ref, x, y))
                out.add(Label(ref, t.mx(name.xs[i]), t.my(name.ys[i]), 0f, 15.uf, true, Label.SHIELD, name.road))
            }
        }
    }

    private fun roads(
        c: Camera, tiles: List<DataTile>, paint: Paint, screen: RectF,
        out: MutableList<Label>, taken: MutableList<RectF>, free: (RectF) -> Boolean,
    ) {
        val placed = ArrayList<Triple<String, Float, Float>>()
        paint.typeface = Type.regular
        val lowest = if (c.zoom < 14.6) Road.TERTIARY else if (c.zoom < 15.6) Road.MINOR else Road.SERVICE
        for (road in Road.MOTORWAY downTo lowest) {
            val size = if (road >= Road.TERTIARY) 17.uf else 15.uf
            paint.textSize = size
            for (tile in tiles) {
                val t = Projector(c, tile)
                for (name in tile.names) {
                    if (name.road != road || name.name.isEmpty()) continue
                    if (placed.size >= MAX_ROADS) return
                    val need = paint.measureText(name.name) + 10.uf
                    val run = longestRun(name, t, screen, need) ?: continue
                    if (placed.any { it.first == name.name && hypot(it.second - run.x, it.third - run.y) < 380.uf }) continue
                    val a = Math.toRadians(run.angle.toDouble())
                    val hw = (abs(cos(a)) * need + abs(sin(a)) * size * 1.5).toFloat() / 2
                    val hh = (abs(sin(a)) * need + abs(cos(a)) * size * 1.5).toFloat() / 2
                    val box = RectF(run.x - hw, run.y - hh, run.x + hw, run.y + hh)
                    if (!free(box)) continue
                    taken.add(box)
                    placed.add(Triple(name.name, run.x, run.y))
                    out.add(
                        Label(
                            name.name, t.mx(run.tx), t.my(run.ty),
                            (run.angle + c.bearing).toFloat(), size, false, Label.ROAD, road,
                        ),
                    )
                }
            }
        }
    }

    private class Run(val x: Float, val y: Float, val tx: Float, val ty: Float, val angle: Float)

    /** Le plus long tronçon presque droit et visible, s'il est assez long pour porter le nom. */
    private fun longestRun(name: RoadName, t: Projector, screen: RectF, need: Float): Run? {
        val n = name.xs.size
        var start = -1
        var heading = 0f
        var length = 0f
        var bestStart = -1
        var bestEnd = -1
        var best = need
        var px = t.x(name.xs[0], name.ys[0])
        var py = t.y(name.xs[0], name.ys[0])
        for (i in 1 until n) {
            val x = t.x(name.xs[i], name.ys[i])
            val y = t.y(name.xs[i], name.ys[i])
            val inside = screen.contains((px + x) / 2, (py + y) / 2)
            val angle = Math.toDegrees(atan2((y - py).toDouble(), (x - px).toDouble())).toFloat()
            val step = hypot(x - px, y - py)
            if (!inside) {
                start = -1
            } else if (start < 0 || turn(angle, heading) > BEND) {
                start = i - 1
                heading = angle
                length = step
            } else {
                length += step
            }
            if (start >= 0 && length >= best) {
                best = length
                bestStart = start
                bestEnd = i
            }
            px = x
            py = y
        }
        if (bestStart < 0) return null
        // Le milieu du tronçon, en restant sur la voie.
        var left = best / 2
        for (i in bestStart until bestEnd) {
            val x0 = t.x(name.xs[i], name.ys[i])
            val y0 = t.y(name.xs[i], name.ys[i])
            val x1 = t.x(name.xs[i + 1], name.ys[i + 1])
            val y1 = t.y(name.xs[i + 1], name.ys[i + 1])
            val step = hypot(x1 - x0, y1 - y0)
            if (step >= left || i == bestEnd - 1) {
                val f = if (step == 0f) 0f else (left / step).coerceIn(0f, 1f)
                val x = x0 + (x1 - x0) * f
                val y = y0 + (y1 - y0) * f
                if (!screen.contains(x, y)) return null
                return Run(
                    x, y,
                    name.xs[i] + (name.xs[i + 1] - name.xs[i]) * f,
                    name.ys[i] + (name.ys[i + 1] - name.ys[i]) * f,
                    Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat(),
                )
            }
            left -= step
        }
        return null
    }

    private fun turn(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    /** Coordonnées de tuile vers écran. */
    private class Projector(c: Camera, private val tile: DataTile) {
        private val n = (1 shl tile.z).toDouble()
        private val s = c.world / n / DataTile.EXTENT
        private val ox = (tile.x / n - c.cx) * c.world
        private val oy = (tile.y / n - c.cy) * c.world
        private val fx = c.focusX
        private val fy = c.focusY
        private val cosB = c.cosB
        private val sinB = c.sinB

        fun x(tx: Float, ty: Float) = (fx + (ox + tx * s) * cosB + (oy + ty * s) * sinB).toFloat()
        fun y(tx: Float, ty: Float) = (fy - (ox + tx * s) * sinB + (oy + ty * s) * cosB).toFloat()
        fun mx(tx: Float) = (tile.x + tx / DataTile.EXTENT) / n
        fun my(ty: Float) = (tile.y + ty / DataTile.EXTENT) / n
    }
}
