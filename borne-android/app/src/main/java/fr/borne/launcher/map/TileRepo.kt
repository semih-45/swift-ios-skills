package fr.borne.launcher.map

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.HttpError
import fr.borne.launcher.sys.Prefs
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Les tuiles de la carte : mémoire, puis disque, puis réseau.
 *
 * Tout ce qui a été affiché une fois reste sur la tablette ; un trajet habituel fonctionne donc
 * sans connexion.
 */
object TileRepo {
    const val MAX_DATA_ZOOM = 14
    private const val SOURCE = "https://tiles.openfreemap.org/planet"
    private const val RETRY_MS = 12_000L
    private const val REFRESH_MS = 60L * 24 * 3600 * 1000
    private const val DISK_LIMIT = 400L * 1024 * 1024

    private lateinit var dir: File
    private val main = Handler(Looper.getMainLooper())
    private val clients = CopyOnWriteArraySet<Client>()
    private val inflight = Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    private val failedAt = ConcurrentHashMap<Long, Long>()
    private val locks = Array(32) { Any() }
    private val sequence = AtomicLong()
    @Volatile private var template: String? = null
    @Volatile private var templateTriedAt = 0L

    private val bitmaps = object : LruCache<Long, Bitmap>(budgetKb()) {
        override fun sizeOf(key: Long, value: Bitmap) = value.byteCount / 1024
    }
    private val tiles = LruCache<Long, DataTile>(18)

    /** Les demandes les plus récentes passent devant : ce sont celles qu'on regarde. */
    private val pool = ThreadPoolExecutor(4, 4, 20, TimeUnit.SECONDS, PriorityBlockingQueue<Runnable>()) { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            task.run()
        }, "tuiles")
    }.apply { allowCoreThreadTimeOut(true) }

    interface Client {
        /** Vrai si cette tuile est encore à l'écran. */
        fun wants(key: Long): Boolean
        fun onTiles()
    }

    fun init(context: Context) {
        dir = File(context.cacheDir, "tuiles")
        submit { trim() }
    }

    fun attach(client: Client) { clients.add(client) }
    fun detach(client: Client) { clients.remove(client) }

    fun key(z: Int, x: Int, y: Int, night: Boolean, size: Int): Long =
        (z.toLong() shl 57) or (x.toLong() shl 37) or (y.toLong() shl 17) or
            ((size and 0xFFFF).toLong() shl 1) or (if (night) 1L else 0L)

    private fun dataKey(z: Int, x: Int, y: Int): Long = (z.toLong() shl 48) or (x.toLong() shl 24) or y.toLong()

    fun bitmap(key: Long): Bitmap? = bitmaps.get(key)

    /** Les données déjà décodées, sans jamais attendre. */
    fun data(z: Int, x: Int, y: Int): DataTile? = tiles.get(dataKey(z, x, y))

    fun request(z: Int, x: Int, y: Int, night: Boolean, size: Int) {
        val key = key(z, x, y, night, size)
        if (bitmaps.get(key) != null) return
        failedAt[key]?.let { if (System.currentTimeMillis() - it < RETRY_MS) return }
        if (!inflight.add(key)) return
        submit {
            try {
                if (clients.any { it.wants(key) }) {
                    val tile = nearest(z, x, y)
                    if (tile == null) {
                        failedAt[key] = System.currentTimeMillis()
                    } else {
                        bitmaps.put(key, TileRenderer.render(tile, z, x, y, size, night))
                        failedAt.remove(key)
                        // Un fond grossier en attendant mieux : on retentera la vraie tuile.
                        if (tile.z < minOf(z, MAX_DATA_ZOOM)) main.postDelayed({ bitmaps.remove(key); notifyClients() }, 30_000)
                    }
                }
            } catch (_: OutOfMemoryError) {
                bitmaps.evictAll()
            } finally {
                inflight.remove(key)
                notifyClients()
            }
        }
    }

    /** Charge des données sans rien peindre : pour les noms de rues et la recherche de la voie. */
    fun requestData(z: Int, x: Int, y: Int) {
        val key = dataKey(z, x, y)
        if (tiles.get(key) != null) return
        val mark = key.inv() // distinct des clés d'images, toujours positives
        failedAt[mark]?.let { if (System.currentTimeMillis() - it < RETRY_MS) return }
        if (!inflight.add(mark)) return
        submit {
            try {
                if (load(z, x, y, true) == null) failedAt[mark] = System.currentTimeMillis() else failedAt.remove(mark)
            } finally {
                inflight.remove(mark)
                notifyClients()
            }
        }
    }

    /** La tuile demandée ou, hors connexion, la plus précise de ses parentes présentes sur le disque. */
    private fun nearest(z: Int, x: Int, y: Int): DataTile? {
        val dz = minOf(z, MAX_DATA_ZOOM)
        val shift = z - dz
        load(dz, x shr shift, y shr shift, true)?.let { return it }
        for (pz in dz - 1 downTo maxOf(4, dz - 6)) {
            load(pz, x shr (z - pz), y shr (z - pz), false)?.let { return it }
        }
        return null
    }

    private fun load(z: Int, x: Int, y: Int, network: Boolean): DataTile? {
        val key = dataKey(z, x, y)
        tiles.get(key)?.let { return it }
        // Quatre tuiles d'écran partagent souvent la même tuile de données : une seule la charge.
        synchronized(locks[((key xor (key ushr 24)) and 31).toInt()]) {
            tiles.get(key)?.let { return it }
            val file = File(dir, "$z/$x/$y.pbf")
            val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < REFRESH_MS
            if (!fresh && network) {
                download(z, x, y)?.let { bytes ->
                    decode(bytes, z, x, y)?.let { tile ->
                        store(file, bytes)
                        tiles.put(key, tile)
                        return tile
                    }
                }
            }
            if (!file.exists()) return null
            val tile = runCatching { file.readBytes() }.getOrNull()?.let { decode(it, z, x, y) }
            if (tile == null) file.delete() else tiles.put(key, tile)
            return tile
        }
    }

    private fun decode(bytes: ByteArray, z: Int, x: Int, y: Int): DataTile? =
        try {
            VectorTile.decode(bytes, z, x, y)
        } catch (_: BadTile) {
            null
        }

    private fun store(file: File, bytes: ByteArray) {
        try {
            file.parentFile?.mkdirs()
            val part = File(file.path + "." + sequence.incrementAndGet())
            part.writeBytes(bytes)
            if (!part.renameTo(file)) part.delete()
        } catch (_: IOException) {
            // Mémoire pleine : la carte marche quand même, sans cache.
        }
    }

    private fun download(z: Int, x: Int, y: Int): ByteArray? {
        val source = template() ?: return null
        val url = source.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
        return try {
            Http.get(url)
        } catch (e: HttpError) {
            // Le serveur a publié une nouvelle édition de la carte : l'ancienne adresse n'existe plus.
            if (e.code == 404) { template = null }
            null
        } catch (_: IOException) {
            null
        }
    }

    private fun template(): String? {
        template?.let { return it }
        synchronized(this) {
            template?.let { return it }
            val now = System.currentTimeMillis()
            if (now - templateTriedAt < RETRY_MS) return Prefs.tileTemplate
            templateTriedAt = now
            return try {
                val json = JSONObject(String(Http.get(SOURCE)))
                json.getJSONArray("tiles").getString(0).also { template = it; Prefs.tileTemplate = it }
            } catch (_: Exception) {
                Prefs.tileTemplate
            }
        }
    }

    private fun notifyClients() = main.post { clients.forEach { it.onTiles() } }

    private fun submit(block: () -> Unit) = pool.execute(Task(sequence.incrementAndGet(), block))

    private class Task(val order: Long, val block: () -> Unit) : Runnable, Comparable<Task> {
        override fun run() = block()
        override fun compareTo(other: Task) = other.order.compareTo(order)
    }

    fun diskSize(): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    fun clearDisk() {
        dir.deleteRecursively()
        tiles.evictAll()
        bitmaps.evictAll()
        failedAt.clear()
        notifyClients()
    }

    fun trimMemory() { bitmaps.trimToSize(budgetKb() / 3) }

    private fun trim() {
        var total = diskSize()
        if (total < DISK_LIMIT) return
        for (file in dir.walkBottomUp().filter { it.isFile }.sortedBy { it.lastModified() }.toList()) {
            if (total < DISK_LIMIT * 3 / 4) break
            total -= file.length()
            file.delete()
        }
    }

    private fun budgetKb(): Int = (Runtime.getRuntime().maxMemory() / 1024 / 3).coerceIn(24_000L, 96_000L).toInt()
}
