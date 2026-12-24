package fr.borne.launcher

import android.net.Uri
import fr.borne.launcher.music.Library
import fr.borne.launcher.nav.Geocoder
import fr.borne.launcher.sys.Fix
import fr.borne.launcher.sys.Http
import fr.borne.launcher.sys.LatLon
import fr.borne.launcher.sys.LocationHub
import fr.borne.launcher.sys.Place
import fr.borne.launcher.sys.Prefs
import fr.borne.launcher.sys.SunTimes
import fr.borne.launcher.sys.Trip
import fr.borne.launcher.sys.Units
import fr.borne.launcher.sys.naturally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class SysTest {
    @Before fun neuf() {
        Prefs.miles = false
        LocationHub.reset()
        Trip.reset()
    }

    @Test fun distancesEtDureesALaFrancaise() {
        assertEquals("10 m", Units.distanceText(3.0))
        assertEquals("350 m", Units.distanceText(340.0))
        assertEquals("1,0 km", Units.distanceText(996.0))
        assertEquals("1,2 km", Units.distanceText(1234.0))
        assertEquals("16 km", Units.distanceText(15_600.0))
        assertEquals("un kilomètre et demi", Units.spokenDistance(1500.0))
        assertEquals("300 mètres", Units.spokenDistance(312.0))
        assertEquals("1 h 02", Units.duration(3700.0))
        assertEquals("3:34", Units.track(214_000))
        assertEquals(130, Units.speed(36.1))
        Prefs.miles = true
        assertEquals("1,2 mi", Units.distanceText(1931.0))
        assertEquals(81, Units.speed(36.1))
    }

    @Test fun leSoleilSeCoucheALHeureDeLAlmanach() {
        fun elevation(at: String, lat: Double, lon: Double) = SunTimes.elevation(Instant.parse(at).toEpochMilli(), lat, lon)
        // Couchers à Paris : 21 h 58 le 21 juin, 16 h 58 le 24 décembre (heure légale).
        assertEquals(-0.83, elevation("2026-06-21T19:58:00Z", 48.8566, 2.3522), 0.7)
        assertEquals(-0.83, elevation("2026-12-24T15:58:00Z", 48.8566, 2.3522), 0.7)
        assertEquals(64.6, elevation("2026-06-21T11:52:00Z", 48.8566, 2.3522), 0.7)
        assertTrue(SunTimes.isNight(Instant.parse("2026-12-24T17:00:00Z").toEpochMilli(), 48.8566, 2.3522))
        assertFalse(SunTimes.isNight(Instant.parse("2026-12-24T12:00:00Z").toEpochMilli(), 48.8566, 2.3522))
        // À la Réunion il fait déjà nuit à 16 h UTC.
        assertTrue(SunTimes.isNight(Instant.parse("2026-06-21T16:00:00Z").toEpochMilli(), -21.115, 55.536))
    }

    @Test fun unGPSSansVitesseNiCapResteUtilisable() {
        val step = 14.0 / 111_195 // 14 m vers le nord chaque seconde
        repeat(6) { LocationHub.publish(48.0 + it * step, 2.0, null, null, 5.0, 1000L * it) }
        assertEquals(14.0, LocationHub.last!!.speed, 0.3)
        assertEquals(0.0, LocationHub.last!!.bearing!!, 0.5)
        // À l'arrêt, le cap ne tourne pas avec le bruit.
        LocationHub.publish(48.0 + 5 * step + 0.00002, 2.00002, 0.2, 143.0, 5.0, 7000)
        assertEquals(0.0, LocationHub.last!!.bearing!!, 0.5)
        assertEquals(0.0, LocationHub.last!!.speed, 0.0)
    }

    @Test fun unSautDuGPSNAffichePasSixCentsALHeure() {
        val step = 14.0 / 111_195
        repeat(6) { LocationHub.publish(48.0 + it * step, 2.0, null, null, 5.0, 1000L * it) }
        // Sortie de tunnel : 700 m plus à l'est d'un seul coup, puis on continue vers le nord.
        LocationHub.publish(48.0 + 6 * step, 2.0095, null, null, 5.0, 6000)
        assertEquals(14.0, LocationHub.last!!.speed, 0.3)
        assertEquals(0.0, LocationHub.last!!.bearing!!, 0.5)
        repeat(3) { LocationHub.publish(48.0 + (7 + it) * step, 2.0095, null, null, 5.0, 7000L + 1000 * it) }
        assertEquals(14.0, LocationHub.last!!.speed, 0.3)
    }

    @Test fun leCompteurAdditionneLaRouteEtIgnoreLesSauts() {
        val step = 20.0 / 111_195
        fun fix(i: Int, lat: Double) = Fix(lat, 2.0, 20.0, 0.0, 5.0, 1000L * i)
        for (i in 0..50) Trip.update(fix(i, 48.0 + i * step), 1_000_000L + i * 1000)
        assertEquals(1000.0, Trip.meters, 5.0)
        assertEquals(20.0, Trip.average, 0.2)
        Trip.update(fix(51, 48.5), 1_051_000L)
        assertEquals(1000.0, Trip.meters, 5.0)
        // Reprise après une nuit au garage : le compteur repart de zéro.
        Trip.update(fix(52, 48.5 + step), 1_051_000L + 9 * 3600_000L)
        assertEquals(20.0, Trip.meters, 1.0)
    }

    @Test fun lesDernieresDestinationsNeSeRepetentPas() {
        Prefs.recents = emptyList()
        Prefs.remember(Place("Gare", "", 48.0, 2.0))
        Prefs.remember(Place("Mairie", "", 48.1, 2.0))
        Prefs.remember(Place("Gare centrale", "", 48.0001, 2.0001))
        assertEquals(listOf("Gare centrale", "Mairie"), Prefs.recents.map { it.name })
        Prefs.home = Place("Maison", "1 rue des Lilas", 48.2, 2.2)
        assertEquals("1 rue des Lilas", Prefs.home!!.address)
        Prefs.home = null
        assertNull(Prefs.home)
    }

    @Test fun unNomDeFichierDonneArtisteEtTitre() {
        assertEquals("Artiste" to "Titre", Library.split("03 - Artiste - Titre"))
        assertEquals("" to "Nationale 7", Library.split("01. Nationale 7"))
        assertEquals("Artiste" to "Titre long", Library.split("04_Artiste_-_Titre_long"))
        assertEquals("" to "99 Luftballons", Library.split("99 Luftballons"))
        assertEquals("" to "07", Library.split("07"))
    }

    @Test fun laRechercheMeleAdressesEtLieuxSansDoublon() {
        val keep = Http.transport
        try {
            Http.transport = { url, _ ->
                if ("geocodage" in url) BAN.toByteArray() else OSM.toByteArray()
            }
            val found = Geocoder.search("12 rue victor hugo", LatLon(45.75, 4.83))
            assertEquals(listOf("12 Rue Victor Hugo", "Café Victor Hugo"), found.map { it.name })
            assertEquals("69002 Lyon", found[0].address)
            // Un seul service en panne : l'autre suffit.
            Http.transport = { url, _ -> if ("geocodage" in url) throw IOException("coupé") else OSM.toByteArray() }
            assertEquals(listOf("12 Rue Victor Hugo", "Café Victor Hugo"), Geocoder.search("victor hugo", null).map { it.name })
            Http.transport = { _, _ -> throw IOException("coupé") }
            assertThrows(IOException::class.java) { Geocoder.search("victor hugo", null) }
            assertTrue(Geocoder.suggest("victor", null).isEmpty())
        } finally {
            Http.transport = keep
        }
    }

    @Test fun uneAdresseSurvitALEcriture() {
        val place = Place("L'Été « bleu »", "3 rue de l'Œuvre", 45.1234567, 4.7654321)
        assertEquals(place, Place.of(place.toJson()))
        assertEquals("file:///a%20b.mp3", Uri.parse("file:///a%20b.mp3").toString())
    }

    private companion object {
        const val BAN = """{"type":"FeatureCollection","features":[
            {"type":"Feature","geometry":{"type":"Point","coordinates":[4.829,45.7549]},"properties":{"label":"12 Rue Victor Hugo 69002 Lyon","score":0.97,"type":"housenumber","name":"12 Rue Victor Hugo","postcode":"69002","city":"Lyon"}},
            {"type":"Feature","geometry":{"type":"Point","coordinates":[2.1,48.1]},"properties":{"label":"Rue Hugo","score":0.31,"type":"street","name":"Rue Hugo","postcode":"91000","city":"Loin"}}]}"""
        const val OSM = """[
            {"lat":"45.75492","lon":"4.82903","name":"","display_name":"12, Rue Victor Hugo, Lyon","address":{"house_number":"12","road":"Rue Victor Hugo","city":"Lyon","postcode":"69002","country":"France","country_code":"fr"}},
            {"lat":"45.7601","lon":"4.8331","name":"Café Victor Hugo","display_name":"Café Victor Hugo, Lyon","address":{"road":"Place des Terreaux","city":"Lyon","postcode":"69001","country":"France","country_code":"fr"}}]"""
    }

    @Test fun rangeCommeALaMain() {
        val files = listOf("10 - Fin.mp3", "Été.mp3", "2 - Milieu.mp3", "01 - Début.mp3", "fable.mp3", "Eau.mp3")
        assertEquals(
            listOf("01 - Début.mp3", "2 - Milieu.mp3", "10 - Fin.mp3", "Eau.mp3", "Été.mp3", "fable.mp3"),
            files.naturally { it },
        )
    }
}
