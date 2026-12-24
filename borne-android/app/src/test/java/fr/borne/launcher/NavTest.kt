package fr.borne.launcher

import fr.borne.launcher.nav.Announcer
import fr.borne.launcher.nav.Follower
import fr.borne.launcher.nav.Kind
import fr.borne.launcher.nav.Maneuver
import fr.borne.launcher.nav.Phrases
import fr.borne.launcher.nav.Route
import fr.borne.launcher.sys.EARTH_RADIUS
import fr.borne.launcher.sys.Prefs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Un trajet réel, Paris - Versailles, rejoué mètre par mètre. */
@RunWith(RobolectricTestRunner::class)
class NavTest {
    private val route = Route.parse(JSONObject(String(Fixtures.bytes("paris-versailles.json"))))!!

    @Before fun kilometres() { Prefs.miles = false }

    @Test fun litDistanceDureeEtManoeuvres() {
        assertEquals(22_114.0, route.length, 100.0)
        assertEquals(2323.5, route.duration, 0.1)
        assertEquals(Kind.DEPART, route.maneuvers.first().kind)
        assertEquals(Kind.ARRIVE, route.maneuvers.last().kind)
        assertEquals(route.length, route.maneuvers.last().along, 1.0)
        // Un changement de nom n'est pas un ordre.
        assertTrue(route.maneuvers.none { it.name == "Pont Notre-Dame" })
        assertTrue(route.maneuvers.zipWithNext().all { (a, b) -> a.along <= b.along })
    }

    @Test fun comprendSortieBretelleEtRondPoint() {
        val exit = route.maneuvers.single { it.kind == Kind.EXIT }
        assertEquals("prenez la sortie 2, direction Versailles-centre, Versailles-Porchefontaine", Phrases.order(exit))
        val ramp = route.maneuvers.single { it.kind == Kind.RAMP }
        assertEquals("prenez la bretelle, direction Versailles, Vélizy centre", Phrases.order(ramp))
        val merge = route.maneuvers.single { it.kind == Kind.MERGE }
        assertEquals("insérez-vous sur l'A 86", Phrases.order(merge))
        val round = route.maneuvers.single { it.kind == Kind.ROUNDABOUT }
        assertEquals("au rond-point, prenez la 3e sortie sur l'avenue Jean Moulin", Phrases.order(round))
    }

    @Test fun leTempsRestantDecroitJusquAZero() {
        assertEquals(route.duration, route.secondsFrom(0.0), 1.0)
        assertEquals(0.0, route.secondsFrom(route.length), 0.01)
        val samples = (0..100).map { route.secondsFrom(route.length * it / 100) }
        assertTrue(samples.zipWithNext().all { (a, b) -> b <= a })
    }

    @Test fun suitLeTrajetMalgreUnGPSImprecis() {
        val follower = Follower(route)
        val noise = Random(7)
        var at = 0.0
        while (at < route.length - 40) {
            val (lat, lon, course) = route.pointAt(at)
            val (y, x) = shift(lat, lon, noise.nextDouble(-7.0, 7.0), noise.nextDouble(-7.0, 7.0))
            val p = follower.update(y, x, 12.0, course, 8.0)
            assertFalse("hors itinéraire à $at", p.offRoute)
            assertEquals(at, p.along, 25.0)
            at += 12
        }
        val (lat, lon) = route.pointAt(route.length)
        assertTrue(follower.update(lat, lon, 1.0, null, 8.0).arrived)
    }

    @Test fun detecteUneSortieDItineraireEnQuelquesSecondes() {
        val follower = Follower(route)
        val (lat, lon, course) = route.pointAt(9_000.0)
        repeat(3) { follower.update(lat, lon, 12.0, course, 6.0) }
        val away = Math.toRadians(course + 90)
        val seconds = (1..20).first { t ->
            val (y, x) = shift(lat, lon, cos(away) * 12 * t, sin(away) * 12 * t)
            follower.update(y, x, 12.0, course + 90, 6.0).offRoute
        }
        assertTrue("détecté en $seconds s", seconds in 3..8)
    }

    @Test fun detecteUnTrajetPrisAContresens() {
        val follower = Follower(route)
        val back = (0..12).map { t ->
            val (lat, lon, course) = route.pointAt(9_000.0 - t * 12)
            follower.update(lat, lon, 12.0, course + 180, 6.0).offRoute
        }
        assertFalse(back[2])
        assertTrue(back.last())
    }

    @Test fun aLArretUnGPSQuiDeriveNeRelancePasLeCalcul() {
        val follower = Follower(route)
        val (lat, lon, course) = route.pointAt(9_000.0)
        follower.update(lat, lon, 12.0, course, 6.0)
        val (y, x) = shift(lat, lon, 60.0, 0.0)
        assertTrue((1..30).none { follower.update(y, x, 0.0, null, 10.0).offRoute })
    }

    @Test fun annonceChaqueManoeuvreATempsSansBavardage() {
        val follower = Follower(route)
        val announcer = Announcer(route)
        val said = ArrayList<Pair<Double, String>>()
        var at = 0.0
        while (at <= route.length) {
            val fast = at in 13_500.0..19_500.0
            val speed = if (fast) 29.0 else 11.0
            val (lat, lon, course) = route.pointAt(at)
            announcer.next(follower.update(lat, lon, speed, course, 5.0), speed)?.let { said.add(at to it) }
            at += speed
        }
        if (System.getProperty("borne.screens").orEmpty().isNotEmpty()) said.forEach { println("%6.0f  %s".format(it.first, it.second)) }

        // Chaque manœuvre isolée reçoit son ordre dans les derniers mètres.
        val orders = route.maneuvers.filter { it.kind != Kind.DEPART && it.kind != Kind.ARRIVE }
        val alone = orders.filterIndexed { i, m -> i == 0 || m.along - orders[i - 1].along > 200 }
        for (m in alone) {
            val brief = Phrases.capital(Phrases.brief(m))
            assertTrue("« $brief » à ${m.along}", said.any { (where, text) -> text.startsWith(brief) && m.along - where in 0.0..140.0 })
        }
        assertTrue("trop de phrases : ${said.size}", said.size <= orders.size * 3)
        assertEquals("Vous êtes à destination. Elle se trouve sur la gauche.", said.last().second)
        assertEquals(1, said.count { it.second.startsWith("Vous êtes à destination") })
    }

    @Test fun previentDePlusLoinSurVoieRapide() {
        val ramp = route.maneuvers.single { it.kind == Kind.EXIT }
        fun firstCall(speed: Double): Double {
            val follower = Follower(route)
            val announcer = Announcer(route)
            var at = ramp.along - 1100
            while (at < ramp.along) {
                val (lat, lon, course) = route.pointAt(at)
                val text = announcer.next(follower.update(lat, lon, speed, course, 5.0), speed)
                if (text != null && "sortie" in text) return ramp.along - at
                at += speed
            }
            return 0.0
        }
        assertTrue(firstCall(30.0) > firstCall(10.0) + 200)
    }

    @Test fun parleUnFrancaisNaturel() {
        assertEquals("dans la rue de Rivoli", Phrases.street("Rue de Rivoli"))
        assertEquals("sur l'avenue de Paris", Phrases.street("Avenue de Paris"))
        assertEquals("sur le quai de la Rapée", Phrases.street("Quai de la Rapée"))
        assertEquals("dans l'allée des Tilleuls", Phrases.street("Allée des Tilleuls"))
        assertEquals("sur le rond-point du Général Leclerc", Phrases.street("Rond-Point du Général Leclerc"))
        assertEquals("sur Périphérique Intérieur", Phrases.street("Périphérique Intérieur"))
        assertEquals("Dans 300 mètres, tournez à gauche dans la rue de Rivoli", Phrases.ahead(turn(-90, "Rue de Rivoli"), 310.0))
        assertEquals("tournez légèrement à droite sur la D 906", Phrases.order(turn(40, "", "D 906")))
        assertEquals("faites demi-tour", Phrases.brief(turn(180, "")))
    }

    @Test fun refuseUneReponseSansItineraire() {
        assertNull(Route.parse(JSONObject("""{"code":"NoRoute","message":"Impossible route between points"}""")))
        assertNull(Route.parse(JSONObject("""{"code":"Ok","routes":[]}""")))
    }

    private fun turn(angle: Int, name: String, ref: String? = null) =
        Maneuver(Kind.TURN, angle, 0, name, ref, null, null, false, 500.0, 0)

    private fun shift(lat: Double, lon: Double, north: Double, east: Double): Pair<Double, Double> {
        val metre = Math.toDegrees(1 / EARTH_RADIUS)
        return lat + north * metre to lon + east * metre / cos(Math.toRadians(lat))
    }
}
