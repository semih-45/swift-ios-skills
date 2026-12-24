package fr.borne.launcher.music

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

/** Empêche Android de couper la musique quand Borne n'est plus à l'écran. */
class PlayerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        live = this
    }

    override fun onDestroy() {
        live = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            TOGGLE -> Player.toggle()
            NEXT -> Player.next()
            PREVIOUS -> Player.previous()
        }
        show()
        if (!Player.active) stopSelf()
        return START_NOT_STICKY
    }

    private fun show() {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, build())
        } catch (_: RuntimeException) {
            stopSelf()
        }
    }

    private fun build(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_music), NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        fun action(icon: Int, label: Int, name: String, code: Int) {
            @Suppress("DEPRECATION")
            builder.addAction(
                icon, getString(label),
                PendingIntent.getService(this, code, Intent(this, PlayerService::class.java).setAction(name), IMMUTABLE),
            )
        }
        action(R.drawable.ic_prev, R.string.previous, PREVIOUS, 1)
        action(R.drawable.ic_pause, R.string.pause, TOGGLE, 2)
        action(R.drawable.ic_next, R.string.next, NEXT, 3)
        return builder
            .setSmallIcon(R.drawable.ic_music)
            .setContentTitle(Player.current?.title)
            .setContentText(Player.current?.artist)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setStyle(Notification.MediaStyle().setMediaSession(Player.session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    companion object {
        private const val ID = 72
        private const val CHANNEL = "musique"
        private const val TOGGLE = "lecture"
        private const val NEXT = "suivant"
        private const val PREVIOUS = "precedent"
        private const val IMMUTABLE = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        private var live: PlayerService? = null

        fun start(context: Context) {
            live?.let { it.show(); return }
            val intent = Intent(context, PlayerService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            }
        }

        /** Un service demandé mais pas encore créé s'arrêtera de lui-même : Android punit l'inverse. */
        fun stop() { live?.stopSelf() }
    }
}
