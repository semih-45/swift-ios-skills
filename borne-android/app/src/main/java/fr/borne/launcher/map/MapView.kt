package fr.borne.launcher.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import fr.borne.launcher.nav.Kind
import fr.borne.launcher.nav.Maneuver
import fr.borne.launcher.nav.Route
import fr.borne.launcher.sys.Fix
import fr.borne.launcher.sys.Geo
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.ui.Theme
import fr.borne.launcher.ui.Type
import fr.borne.launcher.ui.u
import fr.borne.launcher.ui.uf
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * La carte. Pose des images de tuiles déjà peintes, puis par-dessus l'itinéraire, les noms (toujours
 * droits) et la voiture. Tout passe par Canvas : aucune exigence sur la puce graphique.
 */
@SuppressLint("ViewConstructor")
class MapView(context: Context, private val interactive: Boolean) : View(context), TileRepo.Client {

    interface Listener {
        fun onFollowChanged(following: Boolean) = Unit
        fun onLongPress(at: LatLon) = Unit
    }

    var listener: Listener? = null

    // Caméra affichée, et cible vers laquelle elle glisse.
    private var cx = Geo.mx(2.45)
    private var cy = Geo.my(46.7)
    private var zoom = 5.2
    private var bearing = 0.0
    private var focusX = 0f
    private var focusY = 0f
    private var goalX = cx
    private var goalY = cy
    private var goalZoom = zoom
    private var goalBearing = 0.0
    private var placed = false

    /** Parties de la carte couvertes par des panneaux. */
    private val cover = Rect()

    /** Vues posées sur la carte : aucun nom ne se glisse dessous. */
    var overlays: List<View> = emptyList()

    var following = true
        private set
    private var flying = false
    private var zoomBias = 0.0
    private var touchedAt = 0L

    // Voiture : dernière position reçue, prolongée à l'estime entre deux secondes de GPS.
    private var hasCar = false
    private var carX = 0.0
    private var carY = 0.0
    private var carBearing = 0.0
    private var fixX = 0.0
    private var fixY = 0.0
    private var fixVx = 0.0
    private var fixVy = 0.0
    private var fixAt = 0L
    private var fixBearing: Double? = null
    private var fixSpeed = 0.0
    var live = false
        set(value) { if (field != value) { field = value; invalidate() } }

    var route: Route? = null
        set(value) { if (field !== value) { field = value; invalidate() } }
    var routeAlong = 0.0
    var nextManeuver: Maneuver? = null
    var pins: List<LatLon> = emptyList()
        set(value) { field = value; invalidate() }

    private val tilePx get() = 512.0 * tileScale()
    private var labels: List<Label> = emptyList()
    private var labelsAt = 0L
    private var labelsBusy = false
    private var labelCamera: Camera? = null
    @Volatile private var visible: Set<Long> = emptySet()
    private val visibleData = LinkedHashSet<Triple<Int, Int, Int>>()

    private var frameAt = 0L
    private val main = Handler(Looper.getMainLooper())

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val box = RectF()
    private val part = Rect()

    init {
        contentDescription = "Carte"
        Prefs.lastPosition?.let { place(it.lat, it.lon, 14.0) }
    }

    /** Écrans très denses : on limite la taille des images pour ménager la mémoire. */
    private fun tileScale(): Double = 1.0.uf.toDouble().coerceIn(0.75, 2.2)

    private fun place(lat: Double, lon: Double, z: Double) {
        cx = Geo.mx(lon); cy = Geo.my(lat); zoom = z
        goalX = cx; goalY = cy; goalZoom = z
        placed = true
    }

    // ---- Commandes -------------------------------------------------------------------------

    fun setCover(left: Int, top: Int, right: Int, bottom: Int) {
        if (cover.left == left && cover.top == top && cover.right == right && cover.bottom == bottom) return
        cover.set(left, top, right, bottom)
        invalidate()
    }

    fun onFix(fix: Fix, snapped: LatLon? = null, course: Double? = null) {
        val lat = snapped?.lat ?: fix.lat
        val lon = snapped?.lon ?: fix.lon
        val heading = course ?: fix.bearing
        fixX = Geo.mx(lon)
        fixY = Geo.my(lat)
        fixAt = SystemClock.uptimeMillis()
        fixSpeed = fix.speed
        fixBearing = heading
        val unitsPerSecond = fix.speed / Geo.metersPerUnit(lat)
        val rad = Math.toRadians(heading ?: 0.0)
        fixVx = if (heading == null) 0.0 else Math.sin(rad) * unitsPerSecond
        fixVy = if (heading == null) 0.0 else -Math.cos(rad) * unitsPerSecond
        val first = !hasCar
        val jump = hypot(fixX - carX, fixY - carY) * Geo.metersPerUnit(lat)
        if (first || jump > 400) {
            carX = fixX; carY = fixY
            carBearing = heading ?: 0.0
            hasCar = true
            if (following) { place(lat, lon, driveZoom()); bearing = driveBearing() }
        }
        live = true
        invalidate()
    }

    fun follow() {
        following = true
        flying = false
        zoomBias = 0.0
        listener?.onFollowChanged(true)
        invalidate()
    }

    fun zoomBy(delta: Double) {
        touchedAt = SystemClock.uptimeMillis()
        if (following) zoomBias = (zoomBias + delta).coerceIn(-8.0, 4.0)
        else { goalZoom = (goalZoom + delta).coerceIn(MIN_ZOOM, MAX_ZOOM); flying = true }
        invalidate()
    }

    fun flyTo(at: LatLon, z: Double) {
        release()
        goalX = Geo.mx(at.lon); goalY = Geo.my(at.lat); goalZoom = z; goalBearing = 0.0
        flying = true
        invalidate()
    }

    /** Montre tout l'itinéraire dans la partie dégagée de l'écran. */
    fun fit(route: Route) {
        release()
        if (width == 0) { post { fit(route) }; return }
        val x0 = route.mx.min(); val x1 = route.mx.max()
        val y0 = route.my.min(); val y1 = route.my.max()
        val w = (width - cover.left - cover.right - 90.u).coerceAtLeast(80.u)
        val h = (height - cover.top - cover.bottom - 90.u).coerceAtLeast(80.u)
        val world = min(w / max(x1 - x0, 1e-9), h / max(y1 - y0, 1e-9))
        goalX = (x0 + x1) / 2; goalY = (y0 + y1) / 2
        goalZoom = (ln(world / tilePx) / ln(2.0)).coerceIn(MIN_ZOOM, 16.5)
        goalBearing = 0.0
        flying = true
        invalidate()
    }

    private fun release() {
        if (following) { following = false; listener?.onFollowChanged(false) }
    }

    val idleMs get() = SystemClock.uptimeMillis() - touchedAt

    // ---- Animation -------------------------------------------------------------------------

    /** Plus on roule vite, plus on voit loin ; on se rapproche avant une manœuvre. */
    private fun driveZoom(): Double {
        val kmh = fixSpeed * 3.6
        var z = when {
            kmh < 35 -> 16.6
            kmh < 60 -> 16.6 - (kmh - 35) / 25 * 0.6
            kmh < 100 -> 16.0 - (kmh - 60) / 40 * 1.0
            else -> 15.0 - ((kmh - 100) / 30).coerceAtMost(1.0) * 0.6
        }
        val next = nextManeuver
        if (route != null && next != null && next.kind != Kind.DEPART) {
            val gap = next.along - routeAlong
            if (gap < 350) z = max(z, 16.7 - (gap / 350).coerceAtLeast(0.0) * 0.5)
        }
        return (z + zoomBias).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    private fun driveBearing() = if (Prefs.headingUp) fixBearing ?: carBearing else 0.0

    /** Avance d'une image. Renvoie vrai s'il faut en redemander une. */
    private fun step(): Boolean {
        val now = SystemClock.uptimeMillis()
        val dt = if (frameAt == 0L) 0.016 else ((now - frameAt) / 1000.0).coerceIn(0.0, 0.2)
        frameAt = now
        var moving = false
        fun ease(tau: Double) = 1 - exp(-dt / tau)

        if (hasCar) {
            val age = ((now - fixAt) / 1000.0).coerceIn(0.0, 1.6)
            val tx = fixX + fixVx * age
            val ty = fixY + fixVy * age
            carX += (tx - carX) * ease(0.28)
            carY += (ty - carY) * ease(0.28)
            fixBearing?.let { carBearing = Geo.norm360(carBearing + Geo.norm180(it - carBearing) * ease(0.25)) }
            if (live && (fixSpeed > 0.5 && age < 1.6 || hypot(tx - carX, ty - carY) * worldPx() > 0.4)) moving = true
        }

        val left = cover.left.toFloat()
        val right = (width - cover.right).toFloat()
        val top = cover.top.toFloat()
        val bottom = (height - cover.bottom).toFloat()
        val driving = following && hasCar
        val fx = (left + right) / 2
        val fy = if (driving && Prefs.headingUp) top + (bottom - top) * 0.66f else (top + bottom) / 2
        if (focusX == 0f && focusY == 0f) { focusX = fx; focusY = fy }
        focusX += (fx - focusX) * ease(0.25).toFloat()
        focusY += (fy - focusY) * ease(0.25).toFloat()
        if (abs(fx - focusX) + abs(fy - focusY) > 0.5f) moving = true

        if (driving) {
            goalX = carX; goalY = carY
            goalZoom = driveZoom()
            goalBearing = driveBearing()
        }
        if (driving || flying) {
            val soft = if (driving) 0.18 else 0.3
            cx += (goalX - cx) * ease(soft)
            cy += (goalY - cy) * ease(soft)
            zoom += (goalZoom - zoom) * ease(if (driving) 0.7 else 0.35)
            val turn = Geo.norm180(goalBearing - bearing)
            bearing = Geo.norm360(bearing + turn * ease(0.4))
            val rest = hypot(goalX - cx, goalY - cy) * worldPx()
            if (rest > 0.4 || abs(goalZoom - zoom) > 0.004 || abs(turn) > 0.15) moving = true else flying = false
        }
        return moving
    }

    private fun worldPx() = tilePx * 2.0.pow(zoom)

    private fun camera() = Camera(cx, cy, zoom, bearing, focusX, focusY, width, height, tilePx)

    // ---- Dessin ----------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val again = step() or fling()
        val style = MapStyle.of(Theme.night)
        val camera = camera()
        canvas.drawColor(style.land)

        canvas.save()
        canvas.translate(focusX, focusY)
        canvas.rotate(-bearing.toFloat())
        drawTiles(canvas, camera)
        route?.let { drawRoute(canvas, camera, it, style) }
        canvas.restore()

        layoutLabels(camera)
        // Après un saut de zoom, les noms de l'ancienne échelle s'empileraient : on attend les nouveaux.
        if (abs((labelCamera?.zoom ?: 0.0) - zoom) < 1) for (label in labels) drawLabel(canvas, camera, label, style)
        for (pin in pins) drawPin(canvas, camera, pin)
        if (hasCar) drawCar(canvas, camera)
        drawCredits(canvas, style)
        if (again) postInvalidateDelayed(12)
    }

    private fun drawTiles(canvas: Canvas, c: Camera) {
        val rz = floor(zoom + 0.4).toInt().coerceIn(3, 18)
        val n = 1 shl rz
        val edge = c.world / n // taille d'une tuile à l'écran
        val reach = hypot(max(focusX, width - focusX), max(focusY, height - focusY)) + edge * 0.72
        val span = (reach / edge).toInt() + 1
        val tx = floor(cx * n).toInt()
        val ty = floor(cy * n).toInt()
        val size = tilePx.toInt()
        val night = Theme.night
        val wanted = HashSet<Long>()
        val missing = ArrayList<IntArray>()
        visibleData.clear()
        val dz = min(rz, TileRepo.MAX_DATA_ZOOM)

        for (y in (ty - span)..(ty + span)) {
            if (y < 0 || y >= n) continue
            for (x in (tx - span)..(tx + span)) {
                if (x < 0 || x >= n) continue
                val left = ((x.toDouble() / n - cx) * c.world).toFloat()
                val top = ((y.toDouble() / n - cy) * c.world).toFloat()
                val half = (edge / 2).toFloat()
                if (!onScreen(c, left + half, top + half, half * 1.42f)) continue
                val key = TileRepo.key(rz, x, y, night, size)
                wanted.add(key)
                visibleData.add(Triple(dz, x shr (rz - dz), y shr (rz - dz)))
                box.set(left, top, left + edge.toFloat(), top + edge.toFloat())
                val bitmap = TileRepo.bitmap(key)
                if (bitmap != null) {
                    val g = TileRenderer.GUTTER * (edge / size).toFloat()
                    box.inset(-g, -g)
                    canvas.drawBitmap(bitmap, null, box, bitmapPaint)
                } else {
                    missing.add(intArrayOf(x, y))
                    drawParent(canvas, rz, x, y, night, size)
                }
            }
        }
        visible = wanted
        // Du bord vers le centre : la dernière demandée est servie la première.
        missing.sortByDescending { hypot(it[0] + 0.5 - cx * n, it[1] + 0.5 - cy * n) }
        for (t in missing) TileRepo.request(rz, t[0], t[1], night, size)
    }

    private fun onScreen(c: Camera, rx: Float, ry: Float, radius: Float): Boolean {
        val sx = focusX + (rx * c.cosB + ry * c.sinB).toFloat()
        val sy = focusY + (-rx * c.sinB + ry * c.cosB).toFloat()
        return sx > -radius && sx < width + radius && sy > -radius && sy < height + radius
    }

    /** En attendant la bonne tuile, l'agrandissement d'une plus large déjà en mémoire. */
    private fun drawParent(canvas: Canvas, z: Int, x: Int, y: Int, night: Boolean, size: Int) {
        for (up in 1..4) {
            if (z - up < 3) return
            val bitmap = TileRepo.bitmap(TileRepo.key(z - up, x shr up, y shr up, night, size)) ?: continue
            val cell = size shr up
            val px = TileRenderer.GUTTER + (x and ((1 shl up) - 1)) * cell
            val py = TileRenderer.GUTTER + (y and ((1 shl up) - 1)) * cell
            part.set(px, py, px + cell, py + cell)
            canvas.drawBitmap(bitmap, part, box, bitmapPaint)
            return
        }
    }

    private fun drawRoute(canvas: Canvas, c: Camera, route: Route, style: MapStyle) {
        val width = (MapStyle.width(Road.PRIMARY, zoom.toFloat()) * 0.72f).coerceIn(8f, 22f).uf
        val done = routeAlong
        if (done > 5) {
            trace(route, c, max(0.0, done - 1500), done)
            line.color = style.routeDone
            line.strokeWidth = width * 0.8f
            canvas.drawPath(path, line)
        }
        trace(route, c, done, route.length)
        line.color = style.routeCasing
        line.strokeWidth = width + 5.uf
        canvas.drawPath(path, line)
        line.color = style.route
        line.strokeWidth = width
        canvas.drawPath(path, line)

        // Une flèche blanche sur la prochaine manœuvre.
        val next = nextManeuver ?: return
        if (zoom < 14.6 || next.kind == Kind.ARRIVE || next.kind == Kind.DEPART) return
        val metersPerPx = Geo.metersPerUnit(Geo.lat(cy)) / c.world
        val reach = 34.uf * metersPerPx
        val to = min(next.along + reach, route.length)
        trace(route, c, max(done, next.along - reach), to)
        line.color = 0xFFFFFFFF.toInt()
        line.strokeWidth = width * 0.5f
        canvas.drawPath(path, line)
        val (lat, lon, course) = route.pointAt(to)
        val x = ((Geo.mx(lon) - cx) * c.world).toFloat()
        val y = ((Geo.my(lat) - cy) * c.world).toFloat()
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(course.toFloat())
        val s = width * 0.85f
        path.rewind()
        path.moveTo(0f, -s * 1.1f); path.lineTo(s, s * 0.5f); path.lineTo(-s, s * 0.5f); path.close()
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    /** Construit le tracé entre deux distances, sans les points hors de l'écran ni les détails invisibles. */
    private fun trace(route: Route, c: Camera, from: Double, to: Double) {
        path.rewind()
        val reach = (hypot(max(focusX, width - focusX), max(focusY, height - focusY)) + 40.uf).toDouble()
        val limit = reach / c.world
        var i = route.along.binarySearch(from)
        if (i < 0) i = -i - 1
        val (startLat, startLon) = route.pointAt(from)
        var px = Geo.mx(startLon) - cx
        var py = Geo.my(startLat) - cy
        var pen = false
        var lastX = 0f
        var lastY = 0f
        while (true) {
            val last = i >= route.size || route.along[i] >= to
            val x: Double
            val y: Double
            if (last) {
                val (lat, lon) = route.pointAt(to)
                x = Geo.mx(lon) - cx; y = Geo.my(lat) - cy
            } else {
                x = route.mx[i] - cx; y = route.my[i] - cy
            }
            val away = max(px, x) < -limit || min(px, x) > limit || max(py, y) < -limit || min(py, y) > limit
            if (away) {
                pen = false
                px = x; py = y
            } else {
                if (!pen) {
                    lastX = (px * c.world).toFloat(); lastY = (py * c.world).toFloat()
                    path.moveTo(lastX, lastY)
                    pen = true
                }
                val sx = (x * c.world).toFloat()
                val sy = (y * c.world).toFloat()
                if (last || abs(sx - lastX) + abs(sy - lastY) > 1.5f) {
                    path.lineTo(sx, sy)
                    lastX = sx; lastY = sy
                }
                px = x; py = y
            }
            if (last) return
            i++
        }
    }

    // ---- Noms ------------------------------------------------------------------------------

    private fun layoutLabels(c: Camera) {
        val now = SystemClock.uptimeMillis()
        val old = labelCamera
        val stale = old == null || abs(old.zoom - c.zoom) > 0.05 || Geo.angleGap(old.bearing, c.bearing) > 4 ||
            hypot(old.cx - c.cx, old.cy - c.cy) * c.world > 40.uf || labelsAt == 0L
        if (!stale || labelsBusy || now - labelsAt < 280) return
        val data = visibleData.mapNotNull { (z, x, y) ->
            TileRepo.data(z, x, y) ?: run { TileRepo.requestData(z, x, y); null }
        }
        if (data.isEmpty()) return
        labelsBusy = true
        val reserved = ArrayList<RectF>()
        if (cover.left > 0) reserved.add(RectF(0f, 0f, cover.left.toFloat(), height.toFloat()))
        if (cover.right > 0) reserved.add(RectF((width - cover.right).toFloat(), 0f, width.toFloat(), height.toFloat()))
        if (cover.top > 0) reserved.add(RectF(0f, 0f, width.toFloat(), cover.top.toFloat()))
        if (cover.bottom > 0) reserved.add(RectF(0f, (height - cover.bottom).toFloat(), width.toFloat(), height.toFloat()))
        for (view in overlays) {
            if (!view.isShown || view.width == 0) continue
            part.set(0, 0, view.width, view.height)
            (parent as ViewGroup).offsetDescendantRectToMyCoords(view, part)
            reserved.add(RectF(part).apply { inset(-4.uf, -4.uf) })
        }
        for (pin in pins) {
            val x = c.screenX(Geo.mx(pin.lon), Geo.my(pin.lat))
            val y = c.screenY(Geo.mx(pin.lon), Geo.my(pin.lat))
            reserved.add(RectF(x - 24.uf, y - 58.uf, x + 24.uf, y))
        }
        ink.typeface = Type.regular
        ink.textSize = CREDITS_SIZE.uf
        val end = (width - cover.right).toFloat()
        reserved.add(RectF(end - ink.measureText(CREDITS) - 16.uf, height - 24.uf, end, height.toFloat()))
        if (hasCar) {
            val x = c.screenX(carX, carY)
            val y = c.screenY(carX, carY)
            reserved.add(RectF(x - 34.uf, y - 34.uf, x + 34.uf, y + 34.uf))
        }
        workers.execute {
            val result = runCatching { LabelLayout.place(c, data, reserved) }.getOrDefault(emptyList())
            main.post {
                labels = result
                labelCamera = c
                labelsAt = SystemClock.uptimeMillis()
                labelsBusy = false
                invalidate()
            }
        }
    }

    private fun drawLabel(canvas: Canvas, c: Camera, label: Label, style: MapStyle) {
        val x = c.screenX(label.mx, label.my)
        val y = c.screenY(label.mx, label.my)
        if (x < -80 || y < -40 || x > width + 80 || y > height + 40) return
        ink.typeface = if (label.bold) Type.bold else Type.regular
        ink.textSize = label.size
        if (label.kind == Label.SHIELD) {
            val (back, front) = Shield.colors(label.text, label.road)
            val w = ink.measureText(label.text) / 2 + 7.uf
            box.set(x - w, y - 11.5f.uf, x + w, y + 11.5f.uf)
            fill.color = front
            canvas.drawRoundRect(box, 4.uf, 4.uf, fill)
            box.inset(1.6f.uf, 1.6f.uf)
            fill.color = back
            canvas.drawRoundRect(box, 3.uf, 3.uf, fill)
            ink.style = Paint.Style.FILL
            ink.color = front
            canvas.drawText(label.text, x, y + label.size * 0.36f, ink)
            return
        }
        var angle = 0f
        if (label.kind == Label.ROAD) {
            angle = Geo.norm180(label.angle - bearing).toFloat()
            if (angle > 90) angle -= 180 else if (angle < -90) angle += 180
        }
        canvas.save()
        canvas.translate(x, y)
        if (angle != 0f) canvas.rotate(angle)
        val base = label.size * 0.36f
        ink.style = Paint.Style.STROKE
        ink.strokeJoin = Paint.Join.ROUND
        ink.strokeWidth = 4.uf
        ink.color = style.halo
        canvas.drawText(label.text, 0f, base, ink)
        ink.style = Paint.Style.FILL
        ink.color = if (label.kind == Label.PLACE) style.placeInk else style.roadInk
        canvas.drawText(label.text, 0f, base, ink)
        canvas.restore()
    }

    private fun drawCredits(canvas: Canvas, style: MapStyle) {
        ink.typeface = Type.regular
        ink.textSize = CREDITS_SIZE.uf
        val x = width - cover.right - ink.measureText(CREDITS) / 2 - 10.uf
        val y = height - 9.uf
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 3.uf
        ink.color = style.halo
        canvas.drawText(CREDITS, x, y, ink)
        ink.style = Paint.Style.FILL
        ink.color = Theme.inkSoft
        canvas.drawText(CREDITS, x, y, ink)
    }

    // ---- Repères ---------------------------------------------------------------------------

    private fun drawCar(canvas: Canvas, c: Camera) {
        val x = c.screenX(carX, carY)
        val y = c.screenY(carX, carY)
        val r = 25.uf
        fill.color = 0x33000000
        canvas.drawCircle(x, y + 2.uf, r + 2.uf, fill)
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x, y, r, fill)
        fill.color = if (live) Theme.cap else 0xFF8F9695.toInt()
        canvas.save()
        canvas.translate(x, y)
        if (fixBearing == null) {
            canvas.drawCircle(0f, 0f, r * 0.55f, fill)
        } else {
            canvas.rotate(Geo.norm180(carBearing - bearing).toFloat())
            path.rewind()
            path.moveTo(0f, -r * 0.72f)
            path.lineTo(r * 0.55f, r * 0.56f)
            path.lineTo(0f, r * 0.28f)
            path.lineTo(-r * 0.55f, r * 0.56f)
            path.close()
            canvas.drawPath(path, fill)
        }
        canvas.restore()
    }

    private fun drawPin(canvas: Canvas, c: Camera, at: LatLon) {
        val x = c.screenX(Geo.mx(at.lon), Geo.my(at.lat))
        val y = c.screenY(Geo.mx(at.lon), Geo.my(at.lat))
        val r = 17.uf
        path.rewind()
        path.moveTo(x, y)
        path.lineTo(x - r * 0.72f, y - r * 1.5f)
        path.lineTo(x + r * 0.72f, y - r * 1.5f)
        path.close()
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x, y - r * 2f, r + 3.uf, fill)
        fill.color = Theme.red
        canvas.drawPath(path, fill)
        canvas.drawCircle(x, y - r * 2f, r, fill)
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x, y - r * 2f, r * 0.38f, fill)
    }

    // ---- Gestes ----------------------------------------------------------------------------

    private var flingX = 0f
    private var flingY = 0f
    private var flingAt = 0L

    private fun pan(dx: Float, dy: Float) {
        val c = camera()
        cx = (cx - (dx * c.cosB - dy * c.sinB) / c.world).coerceIn(0.0, 1.0)
        cy = (cy - (dx * c.sinB + dy * c.cosB) / c.world).coerceIn(0.0, 1.0)
        goalX = cx; goalY = cy
    }

    private fun fling(): Boolean {
        if (flingX == 0f && flingY == 0f) return false
        val now = SystemClock.uptimeMillis()
        val dt = ((now - flingAt) / 1000f).coerceIn(0f, 0.1f)
        flingAt = now
        pan(flingX * dt, flingY * dt)
        val decay = exp(-dt / 0.28f)
        flingX *= decay; flingY *= decay
        if (hypot(flingX, flingY) < 25.uf) { flingX = 0f; flingY = 0f }
        return true
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            flingX = 0f; flingY = 0f
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            free()
            pan(-dx, -dy)
            invalidate()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            flingX = vx; flingY = vy; flingAt = SystemClock.uptimeMillis()
            invalidate()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean { zoomBy(1.0); return true }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean = performClick()

        override fun onLongPress(e: MotionEvent) {
            val c = camera()
            val rx = e.x - focusX
            val ry = e.y - focusY
            val mx = cx + (rx * c.cosB - ry * c.sinB) / c.world
            val my = cy + (rx * c.sinB + ry * c.cosB) / c.world
            listener?.onLongPress(LatLon(Geo.lat(my), Geo.lon(mx)))
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            free()
            val delta = ln(d.scaleFactor.toDouble()) / ln(2.0)
            val next = (zoom + delta).coerceIn(MIN_ZOOM, MAX_ZOOM)
            // Le point entre les doigts reste sous les doigts.
            pan(focusX - d.focusX, focusY - d.focusY)
            zoom = next; goalZoom = next
            pan(d.focusX - focusX, d.focusY - focusY)
            invalidate()
            return true
        }
    })

    private fun free() {
        touchedAt = SystemClock.uptimeMillis()
        flying = false
        if (following) {
            goalZoom = zoom
            goalBearing = bearing
            release()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return super.onTouchEvent(event)
        pinch.onTouchEvent(event)
        if (!pinch.isInProgress) gestures.onTouchEvent(event)
        return true
    }

    // ---- Cycle de vie ----------------------------------------------------------------------

    override fun wants(key: Long) = key in visible

    override fun onTiles() {
        labelsAt = 0L
        postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        TileRepo.attach(this)
        frameAt = 0L
    }

    override fun onDetachedFromWindow() {
        TileRepo.detach(this)
        visible = emptySet()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val MIN_ZOOM = 3.5
        private const val MAX_ZOOM = 18.4
        private const val CREDITS = "OpenFreeMap © OpenMapTiles © OpenStreetMap"
        private const val CREDITS_SIZE = 11.5f
        private val workers = Executors.newSingleThreadExecutor { Thread(it, "noms").apply { isDaemon = true } }
    }
}
