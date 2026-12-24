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
import fr.borne.launcher.MainActivity
import fr.borne.launcher.R
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Units

/** Garde le GPS et la voix actifs quand une autre appli est à l'écran. */
class GuidanceService : Service() {
    private var shown = ""
    private val watcher: (Nav.State) -> Unit = { refresh() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        live = this
        LocationHub.acquire(this)
        Nav.listen(watcher)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Nav.stop()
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
        if (Nav.guiding == null) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        live = null
        Nav.unlisten(watcher)
        LocationHub.release(this)
        super.onDestroy()
    }

    private fun line(): String {
        val guiding = Nav.guiding ?: return getString(R.string.guiding)
        val p = guiding.progress ?: return getString(R.string.guiding)
        val next = p.next ?: return getString(R.string.guiding)
        return "${Units.distanceText(p.toNext)} · ${Phrases.capital(Phrases.brief(next))}"
    }

    private fun refresh() {
        if (Nav.guiding == null) return
        val text = line()
        if (text == shown) return
        manager(this).notify(ID, build(text))
    }

    private fun build(text: String): Notification {
        shown = text
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), IMMUTABLE,
        )
        val stop = PendingIntent.getService(this, 1, Intent(this, GuidanceService::class.java).setAction(STOP), IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager(this).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_guidance), NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        @Suppress("DEPRECATION")
        return builder
            .setSmallIcon(R.drawable.ic_recenter)
            .setContentTitle(Nav.guiding?.to?.name ?: getString(R.string.guiding))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .addAction(R.drawable.ic_close, getString(R.string.stop), stop)
            .build()
    }

    companion object {
        private const val ID = 71
        private const val CHANNEL = "guidage"
        private const val STOP = "arreter"
        private const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        private fun manager(context: Context) =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private var live: GuidanceService? = null

        fun start(context: Context) {
            val intent = Intent(context, GuidanceService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            }
        }

        /** Un service demandé mais pas encore créé s'arrêtera de lui-même en voyant le guidage fini. */
        fun stop() { live?.stopSelf() }
    }
}
