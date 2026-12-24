package fr.borne.launcher

import android.graphics.Color
import fr.borne.launcher.map.Area
import fr.borne.launcher.map.BadTile
import fr.borne.launcher.map.DataTile
import fr.borne.launcher.map.Road
import fr.borne.launcher.map.RoadFinder
import fr.borne.launcher.map.RoadName
import fr.borne.launcher.map.TileRenderer
import fr.borne.launcher.map.TileRepo
import fr.borne.launcher.map.VectorTile
import fr.borne.launcher.sys.Geo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Une vraie tuile OpenFreeMap : Paris, zoom 12. */
@RunWith(RobolectricTestRunner::class)
class MapTest {
    private val bytes = Fixtures.bytes("tuile-12-2074-1409.pbf")
    private val tile = VectorTile.decode(bytes, 12, 2074, 1409)

    @Test fun litRoutesEauEtVilles() {
        assertTrue(tile.roads.map { it.road }.containsAll((Road.MINOR..Road.MOTORWAY).toList()))
        // Regroupées par cases, et chaque case sait ce qu'elle couvre.
        assertTrue(tile.roads.size < 800)
        assertTrue(tile.roads.all { it.left <= it.right && it.top <= it.bottom && !it.path.isEmpty })
        assertTrue(tile.areas.any { it.kind == Area.WATER })
        assertEquals("Paris", tile.places.first { it.kind == "city" }.name)
        assertTrue(tile.names.any { it.ref == "A 6a" })
        // Les surfaces sont rangées dans l'ordre du dessin, les routes de la plus petite à la plus grande.
        assertTrue(tile.areas.zipWithNext().all { (a, b) -> a.kind <= b.kind })
    }

    @Test fun uneTuileTronqueeEstRefuseeSansPlanter() {
        for (length in listOf(1, 7, 100, 5_000, 90_001, bytes.size - 3)) {
            try {
                VectorTile.decode(bytes.copyOf(length), 12, 2074, 1409)
                fail("tuile de $length octets acceptée")
            } catch (_: BadTile) {
            }
        }
    }

    @Test fun peintJourEtNuitAuBonFormat() {
        val day = TileRenderer.render(tile, 12, 2074, 1409, 256, false)
        val night = TileRenderer.render(tile, 12, 2074, 1409, 256, true)
        assertEquals(258, day.width)
        fun light(bitmap: android.graphics.Bitmap): Float {
            var sum = 0f
            for (i in 0 until 256 step 5) for (j in 0 until 256 step 5) sum += Color.luminance(bitmap.getPixel(i, j))
            return sum / (52 * 52)
        }
        assertTrue("jour ${light(day)}", light(day) > 0.45f)
        assertTrue("nuit ${light(night)}", light(night) < 0.12f)
        // Une tuile plus fine se découpe dans la même donnée.
        assertEquals(258, TileRenderer.render(tile, 14, 2074 * 4 + 1, 1409 * 4 + 2, 256, false).width)
    }

    @Test fun reconnaitLaVoieOuLOnRoulePlutotQueCelleQuOnCroise() {
        val along = RoadName("Rue du Long", null, Road.MINOR, floatArrayOf(2048f, 2048f), floatArrayOf(0f, 4096f))
        val across = RoadName("Rue du Travers", "D 5", Road.SECONDARY, floatArrayOf(0f, 4096f), floatArrayOf(2048f, 2048f))
        val cross = DataTile(14, 0, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), listOf(across, along), emptyList())
        val metre = 0.4 // mètres par unité
        fun at(x: Double, y: Double, bearing: Double?) = RoadFinder.nearest(cross, x / 4096, y / 4096, metre, bearing)?.name
        assertEquals("Rue du Long", at(2053.0, 2049.0, 2.0))
        assertEquals("Rue du Long", at(2053.0, 2049.0, 181.0))
        assertEquals("Rue du Travers", at(2049.0, 2053.0, 90.0))
        assertNull(at(1000.0, 1000.0, 0.0))
    }

    @Test fun lesClesDeTuilesNeSeConfondentPas() {
        val keys = HashSet<Long>()
        for (z in 3..18) for (x in listOf(0, 1, (1 shl z) - 1)) for (y in listOf(0, 1, (1 shl z) - 1)) for (night in listOf(false, true)) for (size in listOf(384, 512, 1126)) {
            val key = TileRepo.key(z, x, y, night, size)
            assertTrue(key > 0)
            keys.add(key)
        }
        assertEquals(16 * 9 * 2 * 3, keys.size)
    }

    @Test fun laProjectionEstReversible() {
        for ((lat, lon) in listOf(48.8566 to 2.3522, -21.115 to 55.536, 0.0 to 0.0, 69.6 to 18.9)) {
            assertEquals(lat, Geo.lat(Geo.my(lat)), 1e-9)
            assertEquals(lon, Geo.lon(Geo.mx(lon)), 1e-9)
        }
        assertEquals(391_500.0, Geo.distance(48.8566, 2.3522, 45.7640, 4.8357), 1_000.0)
        assertEquals(90.0, Geo.bearing(0.0, 0.0, 0.0, 1.0), 1e-6)
    }
}
