package fr.borne.launcher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import fr.borne.launcher.R
import fr.borne.launcher.music.MediaHub
import fr.borne.launcher.music.NowPlaying
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.Prefs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * La petite borne posée par-dessus Waze : la calotte ramène à Borne, la pierre commande la musique.
 * On la fait glisser là où elle ne gêne pas ; elle s'y retrouve au trajet suivant.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class MiniBorne(context: Context) : LinearLayout(context) {
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val play = key(R.drawable.ic_play, "Lecture") { MediaHub.toggle() }
    private val next = key(R.drawable.ic_next, "Titre suivant") { MediaHub.next() }
    private val onMusic: (NowPlaying?) -> Unit = ::update

    @Suppress("DEPRECATION") // TYPE_PHONE : le seul admis avant Android 8
    private val spot = WindowManager.LayoutParams(
        WRAP, WRAP,
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "Petite borne"
    }

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        val cap = key(R.drawable.ic_borne, "Revenir à Borne", Theme.onCap) { Apps.start(context, Apps.borne(context)) }
        cap.setPadding(19.u, 24.u, 19.u, 14.u)
        put(cap, WIDE.u, CAP.u)
        put(play, WIDE.u, KEY.u, top = GROOVE.u)
        put(next, WIDE.u, KEY.u)
        update(MediaHub.now)
        alpha = 0f // le temps de trouver sa place
    }

    private fun key(icon: Int, name: String, tint: Int = Theme.stoneInk, onClick: () -> Unit) = context.picto(icon, tint).apply {
        contentDescription = name
        background = Plate(0).pressable()
        setPadding(20.u, 14.u, 20.u, 14.u)
        setOnClickListener { onClick() }
    }

    /** Sans musique, il ne reste qu'un bout de pierre sous la calotte. */
    fun update(now: NowPlaying?) {
        play.show(now != null)
        next.show(now != null)
        play.icon(if (now?.playing == true) R.drawable.ic_pause else R.drawable.ic_play)
        play.contentDescription = if (now?.playing == true) "Pause" else "Lecture"
        setPadding(0, 0, 0, if (now == null) 26.u else 6.u)
    }

    // ---- Dessin ----------------------------------------------------------------------------

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        val edge = RIM.uf / 2
        val box = RectF(edge, edge, w - edge, h - edge)
        val round = box.width() / 2
        val foot = 12.uf
        shape.rewind()
        shape.addRoundRect(box, floatArrayOf(round, round, round, round, foot, foot, foot, foot), Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.color = Theme.stone
        canvas.drawPath(shape, paint)
        canvas.save()
        canvas.clipRect(0, 0, width, CAP.u)
        paint.color = Theme.cap
        canvas.drawPath(shape, paint)
        canvas.restore()
        paint.color = Theme.ground
        canvas.drawRect(0f, CAP.uf, width.toFloat(), (CAP + GROOVE).uf, paint)
        // Sur la carte claire ou sombre de l'autre appli, un filet la détache toujours.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = RIM.uf
        paint.color = if (Theme.night) 0xFF5A6162.toInt() else 0xFF2A292A.toInt()
        canvas.drawPath(shape, paint)
    }

    // ---- Glisser ---------------------------------------------------------------------------

    private var fromX = 0
    private var fromY = 0
    private var fingerX = 0f
    private var fingerY = 0f
    private var dragging = false

    override fun onInterceptTouchEvent(e: MotionEvent) = drag(e)
    override fun onTouchEvent(e: MotionEvent): Boolean { drag(e); return true }

    private fun drag(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                fromX = spot.x; fromY = spot.y
                fingerX = e.rawX; fingerY = e.rawY
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - fingerX
                val dy = e.rawY - fingerY
                if (hypot(dx, dy) > 16.uf) dragging = true
                if (dragging) move(fromX + dx.roundToInt(), fromY + dy.roundToInt())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; settle(); return true }
        }
        return dragging
    }

    /** La place laissée par les barres d'Android. */
    private fun room() = Rect().also(::getWindowVisibleDisplayFrame)

    private fun move(x: Int, y: Int) {
        val room = room()
        spot.x = x.coerceIn(0, (room.width() - width).coerceAtLeast(0))
        spot.y = y.coerceIn(0, (room.height() - height).coerceAtLeast(0))
        if (isAttachedToWindow) windows.updateViewLayout(this, spot)
    }

    /** Lâchée, elle rejoint le bord le plus proche : au milieu, elle cacherait la route. */
    private fun settle() {
        val room = room()
        val right = spot.x + width / 2 > room.width() / 2
        Prefs.miniRight = right
        Prefs.miniHeight = spot.y.toFloat() / (room.height() - height).coerceAtLeast(1)
        ValueAnimator.ofInt(spot.x, if (right) room.width() - width - EDGE.u else EDGE.u).setDuration(140).apply {
            addUpdateListener { move(it.animatedValue as Int, spot.y) }
        }.start()
    }

    // ---- Fenêtre ---------------------------------------------------------------------------

    /** Elle change de hauteur avec la musique : on la replace à chaque fois. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed && !dragging) post(::place)
    }

    override fun onConfigurationChanged(now: Configuration?) {
        super.onConfigurationChanged(now)
        post(::place)
    }

    private fun place() {
        val room = room()
        move(if (Prefs.miniRight) room.width() - width - EDGE.u else EDGE.u, ((room.height() - height) * Prefs.miniHeight).roundToInt())
        alpha = 1f
    }

    private val sunset = object : Runnable {
        override fun run() {
            val before = Theme.night
            Theme.refresh()
            if (before == Theme.night) postDelayed(this, 60_000) else { hide(); show(context) }
        }
    }

    companion object {
        private const val WIDE = 78
        private const val CAP = 78
        private const val KEY = 66
        private const val GROOVE = 3
        private const val RIM = 2
        private const val EDGE = 8

        @SuppressLint("StaticFieldLeak") // vit avec l'application, pas avec un écran
        private var up: MiniBorne? = null

        /** Android 10 et plus refuse ce droit aux tablettes à petite mémoire (« Android Go »). */
        fun possible(context: Context) = Build.VERSION.SDK_INT < 29 ||
            !(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice

        fun allowed(context: Context) = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)

        /** Sans l'autorisation d'Android, rien ne s'affiche et l'autre appli s'ouvre quand même. */
        fun show(context: Context) {
            if (up != null || !Prefs.miniBorne) return
            val borne = MiniBorne(context.applicationContext)
            try {
                borne.windows.addView(borne, borne.spot)
            } catch (_: RuntimeException) {
                return
            }
            up = borne
            MediaHub.listen(borne.onMusic)
            borne.postDelayed(borne.sunset, 60_000)
        }

        fun hide() {
            val borne = up ?: return
            up = null
            MediaHub.unlisten(borne.onMusic)
            borne.removeCallbacks(borne.sunset)
            runCatching { borne.windows.removeViewImmediate(borne) }
        }
    }
}
