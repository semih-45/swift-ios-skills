package fr.borne.launcher.sys

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import fr.borne.launcher.MainActivity
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class AppEntry(val label: String, val component: ComponentName, val icon: Drawable) {
    val key: String get() = component.flattenToString()
    val packageName: String get() = component.packageName
}

/** Les applis installées sur la tablette. */
object Apps {
    // Proposées d'office sur l'accueil si elles sont présentes, dans cet ordre.
    private val FAVOURITES = listOf(
        "com.spotify.music", "deezer.android.app", "com.google.android.apps.youtube.music",
        "com.google.android.apps.maps", "com.whatsapp", "net.osmand", "app.organicmaps", "com.amazon.mp3",
        "com.radio.fmradio", "com.google.android.youtube",
    )
    private val PHONE = Regex("t[ée]l[ée]phone|phone|bluetooth|\\bbt\\b|dialer|appels|calls?", RegexOption.IGNORE_CASE)

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "applis").apply { isDaemon = true } }
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    var all: List<AppEntry> = emptyList()
        private set

    /** Parmi elles, celles qui savent guider vers un lieu, Waze en tête. */
    var guides: List<AppEntry> = emptyList()
        private set
    var loaded = false
        private set

    fun init(context: Context) {
        app = context.applicationContext
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = reload()
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, changes, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, changes)
        reload()
    }

    fun listen(listener: () -> Unit) { listeners.add(listener) }
    fun unlisten(listener: () -> Unit) { listeners.remove(listener) }

    fun reload() = worker.execute {
        val pm = app.packageManager
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != app.packageName }
            .map {
                AppEntry(
                    it.loadLabel(pm).toString().trim(),
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name),
                    it.loadIcon(pm),
                )
            }
            .distinctBy { it.component }
            .naturally { it.label }
        val drivers = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=0,0")), PackageManager.MATCH_DEFAULT_ONLY)
            .mapTo(hashSetOf(Gps.WAZE)) { it.activityInfo.packageName }
        val able = list.filter { it.packageName in drivers }.distinctBy { it.packageName }.sortedBy { it.packageName != Gps.WAZE }
        main.post {
            all = list
            guides = able
            loaded = true
            listeners.forEach { it() }
        }
    }

    fun find(key: String?): AppEntry? = key?.let { k -> all.firstOrNull { it.key == k } }

    /** Raccourcis de l'accueil : ceux choisis, sinon les applis connues, sinon rien. */
    fun pinned(): List<AppEntry> =
        if (Prefs.pinnedChosen) Prefs.pinned.mapNotNull(::find)
        else FAVOURITES.mapNotNull { name -> all.firstOrNull { it.packageName == name } }.take(4)

    fun togglePin(entry: AppEntry) {
        val now = pinned().map { it.key }
        Prefs.pinned = if (entry.key in now) now - entry.key else (now + entry.key).takeLast(4)
        listeners.forEach { it() }
    }

    fun isPinned(entry: AppEntry) = pinned().any { it.key == entry.key }

    /** Les applis qui ont l'air de téléphoner, pour les proposer en tête. */
    fun phoneCandidates(): List<AppEntry> =
        all.filter { PHONE.containsMatchIn(it.label) || PHONE.containsMatchIn(it.packageName.replace('.', ' ')) }

    fun launch(context: Context, entry: AppEntry): Boolean = start(
        context,
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(entry.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
    )

    fun openPackage(context: Context, name: String): Boolean =
        app.packageManager.getLaunchIntentForPackage(name)?.let { start(context, it) } ?: false

    fun details(context: Context, entry: AppEntry): Boolean = start(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", entry.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    fun start(context: Context, intent: Intent): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }

    // ---- Borne elle-même -------------------------------------------------------------------

    fun isHome(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            context.getSystemService(RoleManager::class.java)?.takeIf { it.isRoleAvailable(RoleManager.ROLE_HOME) }
                ?.let { return it.isRoleHeld(RoleManager.ROLE_HOME) }
        }
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName
    }

    /**
     * Ramène Borne à l'écran. Si elle est l'écran d'accueil, il faut passer par le bouton Accueil
     * d'Android : appelée par son nom, elle s'ouvrirait une seconde fois à côté de la première.
     */
    fun borne(context: Context): Intent {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (isHome(context)) home else home.setClass(context, MainActivity::class.java)
    }
}
