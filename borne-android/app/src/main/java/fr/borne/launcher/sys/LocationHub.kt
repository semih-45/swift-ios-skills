package fr.borne.launcher.sys

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList

/** Une position utilisable : vitesse en m/s, cap en degrés ou null si l'on n'a pas encore bougé. */
data class Fix(
    val lat: Double,
    val lon: Double,
    val speed: Double,
    val bearing: Double?,
    val accuracy: Double,
    val elapsed: Long,
)

/**
 * Le GPS, partagé par toute l'application. S'appuie sur LocationManager et non sur les services
 * Google, absents de beaucoup de tablettes de voiture.
 */
object LocationHub {
    private const val STALE_MS = 12_000L
    private const val MOVING = 1.4 // m/s : en dessous, le cap du GPS tourne au hasard
    private const val LEAP = 75.0 // m/s : au-delà, c'est le GPS qui saute, pas la voiture qui roule
    private const val PARKED_MS = 30 * 60_000L

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val owners = HashSet<Any>()
    private val listeners = CopyOnWriteArrayList<(Fix) -> Unit>()
    private var running = false
    private var anchor: Fix? = null
    private val recent = ArrayDeque<Fix>()
    private var savedAt = 0L
    private var movedAt = 0L

    var last: Fix? = null
        private set

    /** Vrai tant que les positions arrivent régulièrement. */
    val live: Boolean get() = last?.let { SystemClock.elapsedRealtime() - it.elapsed < STALE_MS } ?: false

    fun init(context: Context) {
        app = context.applicationContext
        val wake = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { if (owners.isNotEmpty()) start() }
        }
        app.registerReceiver(wake, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    val granted: Boolean
        get() = app.checkCallingOrSelfPermissionCompat(Manifest.permission.ACCESS_FINE_LOCATION)

    val gpsEnabled: Boolean
        get() = runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)

    private val manager get() = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    fun listen(listener: (Fix) -> Unit) { listeners.addIfAbsent(listener) }
    fun unlisten(listener: (Fix) -> Unit) { listeners.remove(listener) }

    /** Le GPS tourne tant que quelqu'un le demande : l'écran affiché ou le guidage en cours. */
    fun acquire(owner: Any) { owners.add(owner); start() }

    fun release(owner: Any) {
        owners.remove(owner)
        if (owners.isEmpty()) stop()
    }

    @SuppressLint("MissingPermission")
    private fun start() {
        if (running || !granted) return
        val providers = runCatching { manager.allProviders }.getOrDefault(emptyList())
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (provider !in providers) continue
            try {
                manager.requestLocationUpdates(provider, 1000L, 0f, source, Looper.getMainLooper())
                running = true
                if (last == null) manager.getLastKnownLocation(provider)?.let(::seed)
            } catch (_: SecurityException) {
            } catch (_: IllegalArgumentException) {
            }
        }
        if (!running) return
        movedAt = SystemClock.elapsedRealtime()
        main.postDelayed(parked, 60_000)
    }

    private fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(parked)
        runCatching { manager.removeUpdates(source) }
    }

    /** Voiture garée et écran éteint : le GPS viderait la batterie pour rien. L'écran rallumé le relance. */
    private val parked = object : Runnable {
        override fun run() {
            val screen = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!screen.isInteractive && SystemClock.elapsedRealtime() - movedAt > PARKED_MS) stop()
            else main.postDelayed(this, 60_000)
        }
    }

    private val source = object : LocationListener {
        override fun onLocationChanged(location: Location) = accept(location)
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Suppress("OVERRIDE_DEPRECATION") // encore appelé avant Android 10
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private fun seed(location: Location) {
        if (Prefs.lastPosition == null) Prefs.lastPosition = LatLon(location.latitude, location.longitude)
    }

    private fun accept(location: Location) {
        // L'heure de la mesure plutôt que celle de sa livraison, sauf si la puce la donne de travers.
        val received = SystemClock.elapsedRealtime()
        val measured = location.elapsedRealtimeNanos / 1_000_000
        val now = if (received - measured in 0L..5_000L) measured else received
        // La position réseau ne sert qu'en l'absence de GPS : elle peut sauter de plusieurs rues.
        if (location.provider == LocationManager.NETWORK_PROVIDER && live) return
        publish(
            location.latitude, location.longitude,
            if (location.hasSpeed()) location.speed.toDouble() else null,
            // Zéro tout rond : la réponse des puces qui ne savent pas. On déduit alors le cap du déplacement.
            if (location.hasBearing() && location.bearing != 0f) location.bearing.toDouble() else null,
            if (location.hasAccuracy()) location.accuracy.toDouble() else 20.0,
            now,
        )
    }

    /** Séparé de [accept] pour que les tests puissent rejouer un trajet. */
    fun publish(lat: Double, lon: Double, speed: Double?, bearing: Double?, accuracy: Double, now: Long) {
        val previous = last
        val from = anchor
        val moved = from?.let { Geo.distance(it.lat, it.lon, lat, lon) } ?: 0.0
        // Sans vitesse donnée par la puce, on la mesure sur quelques secondes : d'un point au suivant, elle tremblerait.
        while (recent.size > 1 && now - recent.first().elapsed > 4_000) recent.removeFirst()
        val derived = recent.firstOrNull { now - it.elapsed in 300L..10_000L }
            ?.let { Geo.distance(it.lat, it.lon, lat, lon) * 1000 / (now - it.elapsed) }
        val leapt = derived != null && derived > LEAP
        if (leapt) recent.clear()
        val v = speed ?: (if (leapt) previous?.speed else derived) ?: 0.0
        val course = when {
            bearing != null && v > MOVING -> bearing
            from != null && !leapt && moved > maxOf(10.0, accuracy) -> Geo.bearing(from.lat, from.lon, lat, lon)
            else -> previous?.bearing
        }
        if (v > MOVING) movedAt = SystemClock.elapsedRealtime()
        val fix = Fix(lat, lon, if (v < 0.6) 0.0 else v, course, accuracy, now)
        if (from == null || moved > maxOf(10.0, accuracy)) anchor = fix
        last = fix
        recent.addLast(fix)
        if (now - savedAt > 30_000 || savedAt == 0L) {
            savedAt = now
            Prefs.lastPosition = LatLon(lat, lon)
        }
        Trip.update(fix)
        listeners.forEach { it(fix) }
    }

    fun reset() { last = null; anchor = null; savedAt = 0L; recent.clear() }
}

fun Context.checkCallingOrSelfPermissionCompat(permission: String): Boolean =
    if (Build.VERSION.SDK_INT >= 23) checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    else packageManager.checkPermission(permission, packageName) == PackageManager.PERMISSION_GRANTED
