package fr.borne.launcher.music

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import java.util.concurrent.CopyOnWriteArrayList

/** Ce qui joue en ce moment, quelle que soit l'appli. */
class NowPlaying(
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean,
    private val positionMs: Long,
    val durationMs: Long,
    private val updatedAt: Long,
    private val speed: Float,
    val packageName: String,
    val source: String,
    val own: Boolean,
) {
    val position: Long
        get() {
            val moved = if (playing) ((SystemClock.elapsedRealtime() - updatedAt) * speed).toLong() else 0L
            val at = positionMs + moved
            return if (durationMs > 0) at.coerceIn(0, durationMs) else at.coerceAtLeast(0)
        }
}

/**
 * Réunit le lecteur intégré et les autres applis musicales (Spotify, Deezer, radio…). Android
 * n'ouvre ces dernières qu'aux applis à qui l'on a donné « l'accès aux notifications ».
 */
object MediaHub {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(NowPlaying?) -> Unit>()
    private val component get() = ComponentName(app, NotificationAccess::class.java)
    private val manager get() = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private var watching = false
    private var controllers: List<MediaController> = emptyList()
    private var chosen: MediaController? = null

    var now: NowPlaying? = null
        private set

    val granted: Boolean
        get() = Settings.Secure.getString(app.contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { ComponentName.unflattenFromString(it)?.packageName == app.packageName } ?: false

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = update()
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { use(it.orEmpty()) }

    fun init(context: Context) {
        app = context.applicationContext
        refresh()
    }

    fun listen(listener: (NowPlaying?) -> Unit) { listeners.add(listener) }
    fun unlisten(listener: (NowPlaying?) -> Unit) { listeners.remove(listener) }

    fun refresh() {
        var others = emptyList<MediaController>()
        if (granted) {
            try {
                if (!watching) {
                    manager.addOnActiveSessionsChangedListener(sessionsChanged, component, main)
                    watching = true
                }
                others = manager.getActiveSessions(component)
            } catch (_: SecurityException) {
                watching = false
            }
        }
        use(others)
    }

    private fun use(active: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(callback) }
        controllers = active.filter { it.packageName != app.packageName } + Player.session.controller
        controllers.forEach { it.registerCallback(callback, main) }
        update()
    }

    private fun update() {
        val busy = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_BUFFERING }
            ?: chosen?.let { old -> controllers.firstOrNull { it.sessionToken == old.sessionToken && it.metadata != null } }
            ?: controllers.firstOrNull { it.metadata.title().isNotEmpty() }
        chosen = busy
        show(busy?.let(::describe))
    }

    internal fun show(value: NowPlaying?) {
        now = value
        listeners.forEach { it(value) }
    }

    private fun MediaMetadata?.title(): String =
        this?.let { it.getText(MediaMetadata.METADATA_KEY_TITLE) ?: it.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }?.toString().orEmpty()

    private fun describe(c: MediaController): NowPlaying? {
        val data = c.metadata
        val state = c.playbackState
        val title = data.title()
        if (title.isEmpty() && state?.state != PlaybackState.STATE_PLAYING) return null
        val own = c.packageName == app.packageName
        val label = if (own) "" else runCatching {
            app.packageManager.run { getApplicationLabel(getApplicationInfo(c.packageName, 0)).toString() }
        }.getOrDefault("")
        return NowPlaying(
            title.ifEmpty { label },
            (data?.getText(MediaMetadata.METADATA_KEY_ARTIST) ?: data?.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))?.toString().orEmpty(),
            data?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: data?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: data?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING,
            state?.position ?: 0L,
            data?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0L,
            state?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
            state?.playbackSpeed ?: 1f,
            c.packageName, label, own,
        )
    }

    fun toggle() {
        val c = chosen ?: return
        if (now?.playing == true) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() { chosen?.transportControls?.skipToNext() }
    fun previous() { chosen?.transportControls?.skipToPrevious() }
    fun seek(ms: Long) { chosen?.transportControls?.seekTo(ms) }
}

/** Vide : sa seule présence donne le droit de voir et de piloter les lecteurs. Aucune notification n'est lue. */
class NotificationAccess : NotificationListenerService() {
    override fun onListenerConnected() = MediaHub.refresh()
}
