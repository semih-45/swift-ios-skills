package fr.borne.launcher.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import fr.borne.launcher.R
import fr.borne.launcher.sys.Apps
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Units

/**
 * Garde le GPS actif quand une autre appli est à l'écran : pour le guidage de Borne et sa voix, ou
 * pour compter les kilomètres pendant que Waze guide.
 */
class RoadService : Service() {
    private var shown = ""
    private val watcher: (Nav.State) -> Unit = { check() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        LocationHub.acquire(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Nav.stop()
            if (!needed) stopSelf()
            return START_NOT_STICKY
        }
        val notification = build(line())
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(ID, notification)
        } catch (_: RuntimeException) {
            // Localisation retirée entre-temps : le guidage continue tant que Borne est à l'écran.
            stopSelf()
        }
        // Seulement après startForeground : Android punit un service arrêté avant de s'être montré.
        if (live == null) {
            live = this
            Nav.listen(watcher)
        }
        check()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        live = null
        Nav.unlisten(watcher)
        LocationHub.release(this)
        super.onDestroy()
    }

    private fun line(): String {
        val guiding = Nav.guiding ?: return getString(if (escorting) R.string.counting else R.string.guiding)
        val p = guiding.progress ?: return getString(R.string.guiding)
        val next = p.next ?: return getString(R.string.guiding)
        return "${Units.distanceText(p.toNext)} · ${Phrases.capital(Phrases.brief(next))}"
    }

    /** Suit le guidage dans la notification, et s'arrête dès que plus personne n'a besoin de lui. */
    private fun check() {
        if (!needed) { stopSelf(); return }
        val text = line()
        if (text != shown) manager(this).notify(ID, build(text))
    }

    private fun build(text: String): Notification {
        shown = text
        val guiding = Nav.guiding
        val open = PendingIntent.getActivity(this, 0, Apps.borne(this), IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager(this).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_road), NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        if (guiding != null) {
            val stop = PendingIntent.getService(this, 1, Intent(this, RoadService::class.java).setAction(STOP), IMMUTABLE)
            @Suppress("DEPRECATION") builder.addAction(R.drawable.ic_close, getString(R.string.stop), stop)
        }
        return builder
            .setSmallIcon(if (guiding != null) R.drawable.ic_recenter else R.drawable.ic_borne)
            .setContentTitle(guiding?.to?.name ?: getString(if (escorting) R.string.trip else R.string.guiding))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(if (guiding != null) Notification.CATEGORY_NAVIGATION else Notification.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val ID = 71
        private const val CHANNEL = "guidage"
        private const val STOP = "arreter"
        private const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        private fun manager(context: Context) =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private var live: RoadService? = null

        /** Vrai pendant qu'une autre appli guide, Borne en retrait. */
        private var escorting = false
        private val needed get() = Nav.guiding != null || escorting

        /** À appeler avec Borne encore à l'écran : ensuite, Android refuserait le GPS au service. */
        fun escort(context: Context, on: Boolean) {
            if (on == escorting) return
            escorting = on
            if (on && LocationHub.granted) start(context) else live?.check()
        }

        fun start(context: Context) {
            val intent = Intent(context, RoadService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            }
        }
    }
}
