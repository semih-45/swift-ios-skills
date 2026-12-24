package fr.borne.launcher.music

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.checkCallingOrSelfPermissionCompat
import fr.borne.launcher.sys.naturally
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class Track(
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val folder: String,
    val durationMs: Long,
    /** Nom du fichier : il porte souvent le numéro de piste, donc l'ordre de l'album. */
    val file: String = "",
)

/** La musique présente sur la tablette, la carte SD et la clé USB. */
object Library {
    enum class Status { DENIED, LOADING, READY }

    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav")
    private const val MAX_FILES = 20_000

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "musique").apply { isDaemon = true } }
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    var status = Status.LOADING
        private set
    var tracks: List<Track> = emptyList()
        private set

    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    val granted get() = app.checkCallingOrSelfPermissionCompat(permission)

    fun init(context: Context) {
        app = context.applicationContext
        // Une clé branchée ou retirée : la liste se met à jour toute seule.
        val usb = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_SCANNER_FINISHED)
            addDataScheme("file")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                main.removeCallbacks(reload)
                main.postDelayed(reload, 1500)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, usb, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, usb)
        refresh()
    }

    private val reload = Runnable { refresh() }

    fun listen(listener: () -> Unit) { listeners.add(listener) }
    fun unlisten(listener: () -> Unit) { listeners.remove(listener) }

    fun refresh() {
        if (!granted && Prefs.musicTree == null) {
            status = Status.DENIED
            listeners.forEach { it() }
            return
        }
        if (tracks.isEmpty()) status = Status.LOADING
        listeners.forEach { it() }
        worker.execute {
            val found = LinkedHashMap<String, Track>()
            fun add(key: String, track: Track) { if (found.size < MAX_FILES) found.getOrPut(key.lowercase(Locale.ROOT)) { track } }
            if (granted) {
                runCatching { fromMediaStore(::add) }
                runCatching { fromMountedDrives(::add) }
            }
            Prefs.musicTree?.let { runCatching { fromTree(Uri.parse(it), ::add) } }
            val sorted = found.values.naturally { it.title }
            main.post {
                tracks = sorted
                status = Status.READY
                listeners.forEach { it() }
            }
        }
    }

    private fun fromMediaStore(add: (String, Track) -> Unit) {
        val columns = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION, @Suppress("DEPRECATION") MediaStore.Audio.Media.DATA,
        )
        app.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(5).orEmpty()
                val file = File(path)
                add(
                    keyOf(file.parentFile?.name, file.name.ifEmpty { c.getString(0) }),
                    Track(
                        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                        c.getString(1) ?: file.nameWithoutExtension,
                        known(c.getString(2)), known(c.getString(3)),
                        file.parentFile?.name ?: "Tablette", c.getLong(4), file.name,
                    ),
                )
            }
        }
    }

    /** Beaucoup de tablettes de voiture montent la clé sans l'indexer : on la parcourt nous-mêmes. */
    private fun fromMountedDrives(add: (String, Track) -> Unit) {
        val inside = listOf(Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS)
            .map { @Suppress("DEPRECATION") Environment.getExternalStoragePublicDirectory(it) }
            .filter { it.canRead() }
        val roots = inside + listOf("/storage", "/mnt/media_rw", "/mnt")
            .flatMap { File(it).listFiles().orEmpty().toList() }
            .filter { it.isDirectory && it.canRead() }
            .filterNot { it.name in setOf("emulated", "self", "runtime", "user", "secure", "asec", "obb", "sdcard", "media_rw", "expand", "appfuse") }
        for (root in roots) {
            root.walkTopDown().maxDepth(8)
                .onEnter { !it.name.startsWith(".") && it.name != "Android" }
                .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in AUDIO }
                .take(MAX_FILES)
                .forEach { file ->
                    val folder = file.parentFile?.name ?: root.name
                    val (artist, title) = split(file.nameWithoutExtension)
                    add(keyOf(folder, file.name), Track(Uri.fromFile(file), title, artist, folder, folder, 0, file.name))
                }
        }
    }

    private fun fromTree(tree: Uri, add: (String, Track) -> Unit) {
        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(DocumentsContract.getTreeDocumentId(tree) to "Clé USB")
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 4000) {
            val (id, folder) = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            app.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val child = c.getString(0)
                    val name = c.getString(1).orEmpty()
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (!name.startsWith(".")) queue.add(child to name)
                    } else if (name.substringAfterLast('.', "").lowercase(Locale.ROOT) in AUDIO) {
                        val (artist, title) = split(name.substringBeforeLast('.'))
                        add(
                            keyOf(folder, name),
                            Track(DocumentsContract.buildDocumentUriUsingTree(tree, child), title, artist, folder, folder, 0, name),
                        )
                    }
                }
            }
        }
    }

    private fun keyOf(folder: String?, file: String) = "${folder.orEmpty()}/$file"

    private fun known(value: String?) = value?.takeUnless { it.isBlank() || it == "<unknown>" }.orEmpty()

    // « 03 - », « 3. » ou « 03 » en tête : un numéro de piste. « 99 Luftballons » garde le sien.
    private val TRACK_NUMBER = Regex("^\\s*(\\d{1,3}\\s*[-.)]\\s*|0\\d{1,2}\\s+)")

    /** « 03 - Artiste - Titre » : un nom de fichier bien rangé vaut une étiquette. */
    fun split(name: String): Pair<String, String> {
        val clean = name.replace('_', ' ').replace(TRACK_NUMBER, "").trim().ifEmpty { name }
        val parts = clean.split(" - ", limit = 2)
        return if (parts.size == 2) parts[0].trim() to parts[1].trim() else "" to clean
    }
}
