package fr.borne.launcher.nav

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import fr.borne.launcher.sys.Fix
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.Units
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** L'état du guidage, commun à l'accueil, à la carte et au service d'arrière-plan. */
object Nav {
    sealed interface State {
        data object Idle : State
        class Searching(val to: Place) : State
        class Failed(val to: Place, val reason: String) : State
        class Preview(val to: Place, val route: Route) : State
        class Guiding(val to: Place, val route: Route, val progress: Progress?, val rerouting: Boolean) : State
        class Arrived(val to: Place) : State
    }

    private const val REROUTE_EVERY_MS = 8_000L

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor { Thread(it, "itineraire").apply { isDaemon = true } }
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()
    private var follower: Follower? = null
    private var announcer: Announcer? = null
    private var ticket = 0
    private var reroutedAt = 0L

    var state: State = State.Idle
        private set(value) {
            field = value
            listeners.forEach { it(value) }
        }

    val guiding get() = state as? State.Guiding

    fun init(context: Context) {
        app = context.applicationContext
        LocationHub.listen(::onFix)
    }

    fun listen(listener: (State) -> Unit) { listeners.add(listener) }
    fun unlisten(listener: (State) -> Unit) { listeners.remove(listener) }

    fun preview(to: Place) {
        stopService()
        val from = here()
        if (from == null) {
            state = State.Failed(to, "Position inconnue : attendez que le GPS capte, à ciel ouvert.")
            return
        }
        state = State.Searching(to)
        Speaker.prepare()
        compute(from, null, to) { route, error ->
            state = if (route != null) State.Preview(to, route) else State.Failed(to, error)
        }
    }

    fun start() {
        val ready = state as? State.Preview ?: return
        Prefs.remember(ready.to)
        Prefs.resume = ready.to
        Speaker.say("En route vers ${ready.to.name}. ${Units.spokenDistance(ready.route.length)}.")
        follow(ready.to, ready.route)
        GuidanceService.start(app)
    }

    private fun follow(to: Place, route: Route) {
        follower = Follower(route)
        announcer = Announcer(route)
        state = State.Guiding(to, route, null, false)
        LocationHub.last?.takeIf { LocationHub.live }?.let(::onFix)
    }

    fun stop() {
        ticket++
        Prefs.resume = null
        follower = null
        announcer = null
        Speaker.hush()
        stopService()
        state = State.Idle
    }

    private fun stopService() = GuidanceService.stop()

    private fun onFix(fix: Fix) {
        val current = guiding ?: return
        val progress = follower?.update(fix.lat, fix.lon, fix.speed, fix.bearing, fix.accuracy) ?: return
        if (progress.arrived) {
            announcer?.next(progress, fix.speed)?.let { Speaker.say(it, interrupt = true) }
            ticket++
            Prefs.resume = null
            follower = null
            stopService()
            state = State.Arrived(current.to)
            return
        }
        state = State.Guiding(current.to, current.route, progress, current.rerouting && progress.offRoute)
        if (progress.offRoute) reroute(current.to, fix)
        else announcer?.next(progress, fix.speed)?.let { Speaker.say(it, interrupt = progress.toNext < 250) }
    }

    private fun reroute(to: Place, fix: Fix) {
        val now = SystemClock.elapsedRealtime()
        if (now - reroutedAt < REROUTE_EVERY_MS) return
        reroutedAt = now
        guiding?.let { state = State.Guiding(it.to, it.route, it.progress, true) }
        compute(LatLon(fix.lat, fix.lon), fix.bearing.takeIf { fix.speed > 3 }, to) { route, _ ->
            // Sans réseau on garde l'ancien tracé ; la prochaine position relancera le calcul.
            if (route != null && guiding != null) follow(to, route)
        }
    }

    private fun compute(from: LatLon, bearing: Double?, to: Place, done: (Route?, String) -> Unit) {
        val mine = ++ticket
        network.execute {
            var route: Route? = null
            var error = ""
            try {
                route = Router.route(from, bearing, LatLon(to.lat, to.lon))
            } catch (_: IOException) {
                error = "Itinéraire impossible à calculer. Vérifiez la connexion internet de la tablette."
            }
            main.post { if (mine == ticket) done(route, error) }
        }
    }

    private fun here(): LatLon? = LocationHub.last?.let { LatLon(it.lat, it.lon) } ?: Prefs.lastPosition
}
