package fr.borne.launcher.map

import android.graphics.Path
import kotlin.math.abs

/** Nature d'une surface, dans l'ordre du dessin. */
object Area {
    const val RESIDENTIAL = 0
    const val GRASS = 1
    const val WOOD = 2
    const val SAND = 3
    const val PARK = 4
    const val CIVIC = 5
    const val INDUSTRY = 6
    const val WATER = 7
    const val PIER = 8
    const val BUILDING = 9
}

/** Classe d'une voie, de la plus discrète à la plus importante. */
object Road {
    const val PATH = 0
    const val SERVICE = 1
    const val MINOR = 2
    const val TERTIARY = 3
    const val SECONDARY = 4
    const val PRIMARY = 5
    const val TRUNK = 6
    const val MOTORWAY = 7
    const val COUNT = 8

    fun of(name: String?): Int = when (name) {
        "motorway" -> MOTORWAY
        "trunk" -> TRUNK
        "primary" -> PRIMARY
        "secondary" -> SECONDARY
        "tertiary" -> TERTIARY
        "minor", "raceway", "busway" -> MINOR
        "service", "track" -> SERVICE
        "path" -> PATH
        else -> -1
    }
}

/** Un tracé et le rectangle qui le contient. */
open class Shape(val path: Path = Path()) {
    var left = Float.MAX_VALUE
        private set
    var top = Float.MAX_VALUE
        private set
    var right = -Float.MAX_VALUE
        private set
    var bottom = -Float.MAX_VALUE
        private set

    fun add(xs: FloatArray, ys: FloatArray, n: Int, close: Boolean) {
        for (i in 0 until n) {
            val x = xs[i]
            val y = ys[i]
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        if (close) path.close()
    }
}

class AreaShape(val kind: Int) : Shape()

/** [level] : -1 tunnel, 0 au sol, 1 pont. */
class RoadShape(val road: Int, val level: Int, val ramp: Boolean) : Shape()

/** Une voie nommée. Les points sont en unités de tuile, de 0 à [DataTile.EXTENT]. */
class RoadName(val name: String, val ref: String?, val road: Int, val xs: FloatArray, val ys: FloatArray)

class PlaceName(val name: String, val kind: String, val rank: Int, val x: Float, val y: Float)

class DataTile(
    val z: Int,
    val x: Int,
    val y: Int,
    val areas: List<AreaShape>,
    val waterways: List<Shape>,
    val rails: List<Shape>,
    val borders: List<Shape>,
    val roads: List<RoadShape>,
    val names: List<RoadName>,
    val places: List<PlaceName>,
) {
    companion object {
        const val EXTENT = 4096f
    }
}

class BadTile(message: String) : Exception(message)

/** Lecture minimale du format protobuf. */
class Pbf(private val buf: ByteArray, var pos: Int, val end: Int) {
    val more get() = pos < end

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= end || shift > 63) throw BadTile("varint tronqué")
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }

    fun int() = varint().toInt()

    fun chunk(): Pbf {
        val length = int()
        if (length < 0 || pos + length > end) throw BadTile("bloc tronqué")
        return Pbf(buf, pos, pos + length).also { pos += length }
    }

    fun string(): String = chunk().let { String(buf, it.pos, it.end - it.pos, Charsets.UTF_8) }

    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> pos += 8
            2 -> chunk()
            5 -> pos += 4
            else -> throw BadTile("type $wire")
        }
        if (pos > end) throw BadTile("champ tronqué")
    }

    fun fixed32(): Int {
        if (pos + 4 > end) throw BadTile("fixed32")
        var v = 0
        for (i in 3 downTo 0) v = (v shl 8) or (buf[pos + i].toInt() and 0xFF)
        pos += 4
        return v
    }

    fun fixed64(): Long {
        val low = fixed32().toLong() and 0xFFFFFFFFL
        return low or (fixed32().toLong() shl 32)
    }
}

/** Décode une tuile au schéma OpenMapTiles, en ne gardant que ce qui sert à conduire. */
object VectorTile {
    private val WANTED = setOf(
        "landcover", "landuse", "park", "water", "waterway", "building",
        "transportation", "transportation_name", "boundary", "place",
    )

    fun decode(bytes: ByteArray, z: Int, x: Int, y: Int): DataTile {
        val out = Builder(z)
        val tile = Pbf(bytes, 0, bytes.size)
        while (tile.more) {
            val tag = tile.int()
            if (tag == (3 shl 3 or 2)) layer(tile.chunk(), out) else tile.skip(tag and 7)
        }
        return DataTile(
            z, x, y,
            out.areas.all.sortedBy { it.kind },
            out.waterways.all, out.rails.all, out.borders.all,
            out.roads.all.sortedWith(compareBy({ it.level }, { it.road }, { if (it.ramp) 0 else 1 })),
            out.names.sortedByDescending { it.road },
            out.places.sortedBy { it.rank },
        )
    }

    /**
     * Rassemble les formes de même nature, case par case. Le serveur livre d'un bloc tous les bâtiments
     * d'un quartier : sans ce découpage, chaque image de rue redessinerait leurs cinquante mille points.
     */
    private class Cells<T : Shape>(z: Int, private val make: (Int) -> T) {
        private val across = if (z >= TileRepo.MAX_DATA_ZOOM) 8 else 4
        private val shapes = LinkedHashMap<Int, T>()
        val all get() = shapes.values.toList()

        fun at(group: Int, x: Float, y: Float): T {
            val column = (x / DataTile.EXTENT * across).toInt().coerceIn(0, across - 1)
            val row = (y / DataTile.EXTENT * across).toInt().coerceIn(0, across - 1)
            return shapes.getOrPut((group * across + row) * across + column) { make(group) }
        }
    }

    private class Builder(z: Int) {
        val areas = Cells(z, ::AreaShape)
        val waterways = Cells(z) { Shape() }
        val rails = Cells(z) { Shape() }
        val borders = Cells(z) { Shape() }
        val roads = Cells(z) { RoadShape(it / 6, it / 2 % 3 - 1, it % 2 == 1) }
        val names = ArrayList<RoadName>()
        val places = ArrayList<PlaceName>()

        /** En dessous du dernier niveau, l'écart entre deux points qu'aucun œil ne sépare. */
        val fine = if (z >= TileRepo.MAX_DATA_ZOOM) 0f else 4f
    }

    private class Feature(val tags: IntArray, val type: Int, val geometry: Pbf?)

    private fun layer(body: Pbf, out: Builder) {
        var name = ""
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<Any?>()
        val features = ArrayList<Pbf>()
        while (body.more) {
            val tag = body.int()
            when (tag shr 3) {
                1 -> { name = body.string(); if (name !in WANTED) return }
                2 -> features.add(body.chunk())
                3 -> keys.add(body.string())
                4 -> values.add(value(body.chunk()))
                5 -> extent = body.int()
                else -> body.skip(tag and 7)
            }
        }
        val scale = DataTile.EXTENT / extent
        for (raw in features) {
            val f = feature(raw)
            val geometry = f.geometry ?: continue
            fun get(key: String): Any? {
                var i = 0
                while (i + 1 < f.tags.size) {
                    if (keys.getOrNull(f.tags[i]) == key) return values.getOrNull(f.tags[i + 1])
                    i += 2
                }
                return null
            }
            add(name, f.type, geometry, scale, out) { get(it) }
        }
    }

    private fun value(v: Pbf): Any? {
        var result: Any? = null
        while (v.more) {
            val tag = v.int()
            result = when (tag shr 3) {
                1 -> v.string()
                2 -> java.lang.Float.intBitsToFloat(v.fixed32()).toDouble()
                3 -> java.lang.Double.longBitsToDouble(v.fixed64())
                4, 5 -> v.varint()
                6 -> v.varint().let { (it ushr 1) xor -(it and 1) }
                7 -> v.varint() != 0L
                else -> { v.skip(tag and 7); result }
            }
        }
        return result
    }

    private fun feature(f: Pbf): Feature {
        var tags = IntArray(0)
        var type = 0
        var geometry: Pbf? = null
        while (f.more) {
            val tag = f.int()
            when (tag shr 3) {
                2 -> {
                    val packed = f.chunk()
                    val list = IntArray(packed.end - packed.pos)
                    var n = 0
                    while (packed.more) list[n++] = packed.int()
                    tags = list.copyOf(n)
                }
                3 -> type = f.int()
                4 -> geometry = f.chunk()
                else -> f.skip(tag and 7)
            }
        }
        return Feature(tags, type, geometry)
    }

    private fun add(layer: String, type: Int, g: Pbf, s: Float, out: Builder, get: (String) -> Any?) {
        when (layer) {
            "landcover" -> area(type, g, s, out, when (get("class")) {
                "grass" -> Area.GRASS
                "wood" -> Area.WOOD
                "sand" -> Area.SAND
                else -> return
            })
            "landuse" -> area(type, g, s, out, when (get("class")) {
                "residential", "suburb", "quarter", "neighbourhood" -> Area.RESIDENTIAL
                "cemetery", "pitch", "track", "stadium", "playground", "zoo", "theme_park" -> Area.GRASS
                "school", "university", "college", "hospital", "kindergarten" -> Area.CIVIC
                "industrial", "commercial", "retail", "railway", "garages", "quarry" -> Area.INDUSTRY
                else -> return
            })
            "park" -> if (type == 3 && get("class") in PARKS) area(type, g, s, out, Area.PARK)
            "water" -> if (get("brunnel") != "tunnel") area(type, g, s, out, Area.WATER)
            "building" -> area(type, g, s, out, Area.BUILDING)
            "waterway" -> if (type == 2 && get("brunnel") != "tunnel") lines(g, s, out, out.waterways, 0)
            "boundary" -> if (type == 2 && (get("admin_level") as? Long ?: 9L) <= 2L && get("maritime") != 1L) {
                lines(g, s, out, out.borders, 0)
            }
            "transportation" -> transportation(type, g, s, out, get)
            "transportation_name" -> if (type == 2) roadName(g, s, out, get)
            "place" -> if (type == 1) place(g, s, out, get)
        }
    }

    private val PARKS = setOf("national_park", "nature_reserve", "public_park", "park")

    /** Un anneau tournant comme le premier est un contour ; en sens contraire, un trou du contour précédent. */
    private fun area(type: Int, g: Pbf, s: Float, out: Builder, kind: Int) {
        if (type != 3) return
        var outer = 0f
        var shape: Shape? = null
        strokes(g, s, out.fine) { xs, ys, n ->
            var turn = 0f
            for (i in 0 until n) {
                val j = if (i + 1 == n) 0 else i + 1
                turn += xs[i] * ys[j] - xs[j] * ys[i]
            }
            if (outer == 0f) outer = turn
            val target = shape?.takeIf { (turn < 0) != (outer < 0) } ?: out.areas.at(kind, xs[0], ys[0])
            target.add(xs, ys, n, close = true)
            shape = target
        }
    }

    private fun <T : Shape> lines(g: Pbf, s: Float, out: Builder, into: Cells<T>, group: Int) =
        strokes(g, s, out.fine) { xs, ys, n -> into.at(group, xs[0], ys[0]).add(xs, ys, n, close = false) }

    private fun transportation(type: Int, g: Pbf, s: Float, out: Builder, get: (String) -> Any?) {
        val cls = get("class") as? String ?: return
        if (type == 3) {
            if (cls == "pier" || cls == "bridge") area(type, g, s, out, Area.PIER)
            return
        }
        if (type != 2) return
        if (cls == "rail" || cls == "transit") {
            if (get("brunnel") != "tunnel" && get("service") == null) lines(g, s, out, out.rails, 0)
            return
        }
        val road = Road.of(cls)
        if (road < 0) return
        val level = when (get("brunnel")) { "tunnel" -> 0; "bridge" -> 2; else -> 1 }
        lines(g, s, out, out.roads, road * 6 + level * 2 + if (get("ramp") == 1L) 1 else 0)
    }

    private fun roadName(g: Pbf, s: Float, out: Builder, get: (String) -> Any?) {
        val road = Road.of(get("class") as? String)
        if (road < Road.SERVICE) return
        val name = (get("name:fr") ?: get("name")) as? String
        val ref = (get("ref") as? String)?.substringBefore(';')?.trim()?.ifEmpty { null }
        if (name.isNullOrBlank() && ref == null) return
        strokes(g, s, out.fine) { xs, ys, n -> out.names.add(RoadName(name.orEmpty(), ref, road, xs.copyOf(n), ys.copyOf(n))) }
    }

    private fun place(g: Pbf, s: Float, out: Builder, get: (String) -> Any?) {
        val name = (get("name:fr") ?: get("name")) as? String ?: return
        val kind = get("class") as? String ?: return
        val rank = (get("rank") as? Long)?.toInt() ?: 20
        g.int()
        out.places.add(PlaceName(name, kind, rank, zigzag(g.int()) * s, zigzag(g.int()) * s))
    }

    private fun zigzag(n: Int) = (n ushr 1) xor -(n and 1)

    /** Donne un à un les anneaux ou les lignes. Les tableaux resservent : à copier pour les garder. */
    private inline fun strokes(g: Pbf, s: Float, fine: Float, emit: (FloatArray, FloatArray, Int) -> Unit) {
        var xs = FloatArray(64)
        var ys = FloatArray(64)
        var n = 0
        var x = 0
        var y = 0
        var skipped = false
        while (g.more) {
            val command = g.int()
            val kind = command and 7
            if (kind == 7) continue
            if (kind != 1 && kind != 2) throw BadTile("commande $kind")
            repeat(command ushr 3) {
                val lastX = x * s
                val lastY = y * s
                x += zigzag(g.int())
                y += zigzag(g.int())
                if (kind == 1) {
                    // Le dernier point compte toujours : c'est lui qui rejoint le carrefour.
                    if (skipped) { xs[n] = lastX; ys[n] = lastY; n++ }
                    if (n > 1) emit(xs, ys, n)
                    n = 0
                    skipped = false
                }
                val px = x * s
                val py = y * s
                skipped = n > 0 && fine > 0f && abs(px - xs[n - 1]) + abs(py - ys[n - 1]) < fine
                if (!skipped) {
                    if (n + 2 > xs.size) { xs = xs.copyOf(n * 2); ys = ys.copyOf(n * 2) }
                    xs[n] = px
                    ys[n] = py
                    n++
                }
            }
        }
        if (skipped) { xs[n] = x * s; ys[n] = y * s; n++ }
        if (n > 1) emit(xs, ys, n)
    }
}
