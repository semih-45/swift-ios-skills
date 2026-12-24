package fr.borne.launcher.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint

/** Peint une tuile dans une image. Tourne en arrière-plan ; l'affichage ne fait que poser les images. */
object TileRenderer {
    /** Marge peinte autour de la tuile pour que les raccords disparaissent quand la carte pivote. */
    const val GUTTER = 1

    fun render(data: DataTile, z: Int, x: Int, y: Int, size: Int, night: Boolean): Bitmap {
        val style = MapStyle.of(night)
        val bitmap = Bitmap.createBitmap(size + 2 * GUTTER, size + 2 * GUTTER, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(style.land)

        // Au-delà du dernier niveau de données, on agrandit la partie utile de la tuile parente.
        val depth = z - data.z
        val scale = size * (1 shl depth) / DataTile.EXTENT
        val dx = GUTTER - (x - (data.x shl depth)).toFloat() * size
        val dy = GUTTER - (y - (data.y shl depth)).toFloat() * size
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        val margin = 40f / scale
        val left = (-dx) / scale - margin
        val top = (-dy) / scale - margin
        val right = left + (size + 2 * GUTTER) / scale + 2 * margin
        val bottom = top + (size + 2 * GUTTER) / scale + 2 * margin
        fun seen(b: Shape) = b.right >= left && b.left <= right && b.bottom >= top && b.top <= bottom

        val unit = size / 512f / scale // une unité de style, en unités de tuile
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }

        for (area in data.areas) {
            if (area.kind == Area.BUILDING && z < 15) continue
            if (!seen(area)) continue
            fill.color = style.areas[area.kind]
            canvas.drawPath(area.path, fill)
            if (area.kind == Area.BUILDING && z >= 16) {
                stroke.color = style.buildingEdge
                stroke.strokeWidth = 0f // un pixel : bien moins coûteux qu'un vrai contour
                canvas.drawPath(area.path, stroke)
            }
        }

        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = style.waterway
        stroke.strokeWidth = unit * (if (z >= 14) 3f else 1.4f)
        for (line in data.waterways) if (seen(line)) canvas.drawPath(line.path, stroke)

        if (z >= 11) {
            stroke.strokeCap = Paint.Cap.BUTT
            stroke.color = style.rail
            stroke.strokeWidth = unit * (if (z >= 15) 2.4f else 1.2f)
            for (line in data.rails) if (seen(line)) canvas.drawPath(line.path, stroke)
        }

        stroke.strokeCap = Paint.Cap.ROUND
        roads(canvas, data, z, unit, style, stroke, ::seen)

        if (data.borders.isNotEmpty()) {
            stroke.strokeCap = Paint.Cap.BUTT
            stroke.color = style.border
            stroke.strokeWidth = 1.8f * unit
            stroke.pathEffect = DashPathEffect(floatArrayOf(9 * unit, 4 * unit, 2 * unit, 4 * unit), 0f)
            for (line in data.borders) if (seen(line)) canvas.drawPath(line.path, stroke)
        }
        return bitmap
    }

    /** Tunnels, puis sol, puis ponts ; à chaque étage, tous les bords avant tous les remplissages. */
    private fun roads(
        canvas: Canvas, data: DataTile, z: Int, unit: Float, style: MapStyle, paint: Paint, seen: (Shape) -> Boolean,
    ) {
        for (level in -1..1) {
            val shown = data.roads.filter { it.level == level && MapStyle.visible(it.road, z) && seen(it) }
            if (shown.isEmpty()) continue
            for (road in shown) {
                if (road.road == Road.PATH || z < 12) continue
                val width = width(road, z)
                if (width < 2f && level < 1) continue
                paint.pathEffect = if (level < 0) DashPathEffect(floatArrayOf(5 * unit, 3 * unit), 0f) else null
                paint.strokeCap = if (level == 0) Paint.Cap.ROUND else Paint.Cap.BUTT
                paint.color = style.casings[road.road]
                paint.strokeWidth = (width + if (z >= 15) 2.6f else 1.8f) * unit
                canvas.drawPath(road.path, paint)
            }
            for (road in shown) {
                val path = road.road == Road.PATH
                paint.strokeCap = if (path) Paint.Cap.BUTT else Paint.Cap.ROUND
                paint.pathEffect = if (path) DashPathEffect(floatArrayOf(5 * unit, 2.5f * unit), 0f) else null
                paint.color = style.fills[road.road]
                paint.alpha = if (level < 0) 130 else 255
                paint.strokeWidth = width(road, z) * unit
                canvas.drawPath(road.path, paint)
            }
            paint.alpha = 255
            paint.pathEffect = null
        }
    }

    private fun width(road: RoadShape, z: Int): Float =
        MapStyle.width(road.road, z.toFloat()) * if (road.ramp) 0.62f else 1f
}
