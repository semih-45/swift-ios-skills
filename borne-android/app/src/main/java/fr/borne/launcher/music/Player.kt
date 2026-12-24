package fr.borne.launcher.music

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import fr.borne.launcher.sys.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors

/** Le lecteur de musique intégré. Continue en arrière-plan et répond aux boutons du volant. */
object Player {
    private const val MAX_SAVED = 600
    private const val KEEP_EVERY_MS = 10_000L

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "pochettes").apply { isDaemon = true } }
    private var media: MediaPlayer? = null
    private var prepared = false
    private var wantsPlay = false
    private var resumeOnFocus = false
    private var failures = 0
    private var startAt = 0
    private var lostIndex = 0
    private var lostAt = 0
    private var focus: AudioFocusRequest? = null
    private var noisy: BroadcastReceiver? = null

    lateinit var session: MediaSession
        private set

    var queue: List<Track> = emptyList()
        private set
    private var ordered: List<Track> = emptyList()
    var index = 0
        private set
    private var art: Bitmap? = null
    private var title = ""
    private var artist = ""
    private var length = 0L

    val current: Track? get() = queue.getOrNull(index)
    val playing get() = wantsPlay

    /** Vrai aussi pendant un appel qui a mis la musique en attente. */
    val active get() = wantsPlay || resumeOnFocus

    fun init(context: Context) {
        app = context.applicationContext
        session = MediaSession(app, "Borne").apply {
            @Suppress("DEPRECATION")
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onStop() = pause()
                override fun onSkipToNext() = next()
                override fun onSkipToPrevious() = previous()
                override fun onSeekTo(pos: Long) = seek(pos)
            }, main)
        }
        restore()
    }

    fun play(tracks: List<Track>, at: Int) {
        if (tracks.isEmpty()) return
        val chosen = tracks[at.coerceIn(tracks.indices)]
        ordered = tracks
        if (Prefs.shuffle) {
            queue = listOf(chosen) + (tracks - chosen).shuffled()
            index = 0
        } else {
            queue = tracks
            index = at.coerceIn(tracks.indices)
        }
        failures = 0
        startAt = 0
        save()
        open(true)
    }

    fun toggle() = if (wantsPlay) pause() else resume()

    fun resume() {
        if (current == null) return
        if (media == null) { failures = 0; open(true); return }
        if (!requestFocus()) return
        wantsPlay = true
        if (prepared) media?.start()
        started()
    }

    fun pause() {
        resumeOnFocus = false
        halt()
        abandonFocus()
        PlayerService.stop()
    }

    private fun halt() {
        wantsPlay = false
        main.removeCallbacks(keep)
        if (prepared) runCatching { media?.pause() }
        Prefs.queuePosition = position().toInt()
        publish()
        noisy?.let { runCatching { app.unregisterReceiver(it) } }
        noisy = null
    }

    /** Couper le contact éteint la tablette sans prévenir : on note régulièrement où en est le morceau. */
    private val keep = object : Runnable {
        override fun run() {
            if (prepared) Prefs.queuePosition = position().toInt()
            main.postDelayed(this, KEEP_EVERY_MS)
        }
    }

    fun next() {
        failures = 0
        skip(1)
    }

    /** Comme sur un autoradio : au-delà de trois secondes, « précédent » reprend le morceau au début. */
    fun previous() {
        failures = 0
        if (position() > 3000) seek(0) else skip(-1)
    }

    private fun skip(step: Int) {
        if (queue.isEmpty()) return
        index = Math.floorMod(index + step, queue.size)
        startAt = 0
        save()
        open(true)
    }

    fun seek(ms: Long) {
        if (!prepared) { startAt = ms.toInt(); return }
        media?.seekTo(ms.toInt())
        publish(ms)
    }

    fun position(): Long = if (prepared) runCatching { media?.currentPosition?.toLong() }.getOrNull() ?: 0L else startAt.toLong()

    fun setShuffle(on: Boolean) {
        Prefs.shuffle = on
        val now = current ?: return
        queue = if (on) listOf(now) + (queue - now).shuffled() else ordered
        index = queue.indexOf(now).coerceAtLeast(0)
        save()
    }

    private fun open(play: Boolean) {
        val track = current ?: return
        media?.release()
        media = null
        prepared = false
        describe(track)
        if (play && !requestFocus()) return
        wantsPlay = play
        val player = MediaPlayer()
        media = player
        try {
            player.setAudioAttributes(ATTRIBUTES)
            player.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
            player.setDataSource(app, track.uri)
            player.setOnPreparedListener {
                if (media !== player) return@setOnPreparedListener
                prepared = true
                failures = 0
                length = player.duration.toLong().coerceAtLeast(0)
                if (startAt > 0) player.seekTo(startAt)
                startAt = 0
                if (wantsPlay) player.start()
                publish()
            }
            player.setOnCompletionListener { if (media === player) skip(1) }
            player.setOnErrorListener { _, _, _ -> if (media === player) broken(); true }
            player.prepareAsync()
        } catch (_: IOException) {
            broken()
        } catch (_: RuntimeException) {
            broken() // accès refusé, adresse que cette tablette ne sait pas lire…
        }
        publish()
        tags(track)
        if (wantsPlay) started()
    }

    private fun describe(track: Track) {
        title = track.title
        artist = track.artist
        length = track.durationMs
        art = null
    }

    /**
     * Fichier illisible : on passe au suivant. Si rien ne se lit, c'est que la clé est retirée ou pas
     * encore reconnue : on s'arrête en gardant la place, et « lecture » reprendra au même endroit.
     */
    private fun broken() {
        if (failures == 0) {
            lostIndex = index
            lostAt = if (prepared) Prefs.queuePosition else startAt
        }
        prepared = false
        failures++
        if (wantsPlay && failures < minOf(5, queue.size)) {
            main.post { skip(1) }
            return
        }
        media?.release()
        media = null
        index = lostIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        startAt = lostAt
        current?.let(::describe)
        save(lostAt)
        pause()
    }

    private fun started() {
        if (noisy == null) {
            // Écouteurs débranchés ou Bluetooth coupé : ne pas se mettre à jouer sur la tablette.
            noisy = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = pause()
            }.also { app.registerReceiver(it, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) }
        }
        main.removeCallbacks(keep)
        main.postDelayed(keep, KEEP_EVERY_MS)
        session.isActive = true
        publish()
        PlayerService.start(app)
    }

    private fun tags(track: Track) = worker.execute {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(app, track.uri)
            val newTitle = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val newArtist = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            val picture = reader.embeddedPicture?.let(::decode)
            main.post {
                if (current !== track) return@post
                if (!newTitle.isNullOrBlank()) title = newTitle
                if (!newArtist.isNullOrBlank()) artist = newArtist
                art = picture
                publish()
            }
        } catch (_: RuntimeException) {
            // Pas d'étiquettes : le nom du fichier suffit.
        } finally {
            runCatching { reader.release() }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= 480) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun publish(at: Long = position()) {
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, current?.album.orEmpty())
                .putLong(MediaMetadata.METADATA_KEY_DURATION, length)
                .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO,
                )
                .setState(
                    if (current == null) PlaybackState.STATE_NONE
                    else if (wantsPlay) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    at, if (wantsPlay && prepared) 1f else 0f,
                )
                .build(),
        )
    }

    // ---- Partage du haut-parleur -----------------------------------------------------------

    private val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val onFocus = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                media?.let { runCatching { it.setVolume(1f, 1f) } }
                if (resumeOnFocus) { resumeOnFocus = false; resume() }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> media?.let { runCatching { it.setVolume(0.25f, 0.25f) } }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (wantsPlay) { resumeOnFocus = true; halt() }
            AudioManager.AUDIOFOCUS_LOSS -> pause()
        }
    }

    private val audio get() = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun requestFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(ATTRIBUTES).setOnAudioFocusChangeListener(onFocus, main).build().also { focus = it }
            audio.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(onFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        return result != AudioManager.AUDIOFOCUS_REQUEST_FAILED
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) focus?.let { audio.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(onFocus)
    }

    // ---- Reprise au prochain démarrage -----------------------------------------------------

    private fun save(position: Int = 0) {
        val from = (index - 50).coerceAtLeast(0)
        val part = queue.drop(from).take(MAX_SAVED)
        val offset = index - from
        val order = ordered
        worker.execute {
            val rank = HashMap<Track, Int>(order.size * 2)
            order.forEachIndexed { i, track -> rank[track] = i }
            val json = JSONArray()
            part.forEach {
                json.put(
                    JSONObject().put("u", "${it.uri}").put("t", it.title).put("a", it.artist).put("b", it.album)
                        .put("f", it.folder).put("d", it.durationMs).put("n", rank[it] ?: 0),
                )
            }
            Prefs.queue = json.toString()
            Prefs.queueIndex = offset
            Prefs.queuePosition = position
        }
    }

    private fun restore() {
        val saved = Prefs.queue ?: return
        runCatching {
            val json = JSONArray(saved)
            val rows = List(json.length()) { json.getJSONObject(it) }
            queue = rows.map { Track(Uri.parse(it.getString("u")), it.getString("t"), it.optString("a"), it.optString("b"), it.optString("f"), it.optLong("d")) }
            ordered = queue.zip(rows).sortedBy { (_, row) -> row.optInt("n") }.map { it.first }
            index = Prefs.queueIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
            startAt = Prefs.queuePosition
            current?.let { describe(it); tags(it) }
        }.onFailure { queue = emptyList(); ordered = queue; index = 0 }
        if (current == null) return
        // Le bouton « lecture » du volant doit marcher dès le démarrage.
        session.isActive = true
        publish()
    }
}
