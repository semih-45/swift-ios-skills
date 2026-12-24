package fr.borne.launcher.sys

import java.text.Normalizer
import java.util.Locale

/** Range comme on le ferait à la main : « 2 » avant « 10 », « Été » parmi les E. */
class NaturalKey(text: String) : Comparable<NaturalKey> {
    private val s = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

    override fun compareTo(other: NaturalKey): Int {
        val t = other.s
        var i = 0
        var j = 0
        while (i < s.length && j < t.length) {
            if (s[i] in '0'..'9' && t[j] in '0'..'9') {
                val a = number(s, i)
                val b = number(t, j)
                i += a.length
                j += b.length
                val x = a.trimStart('0')
                val y = b.trimStart('0')
                val order = if (x.length != y.length) x.length - y.length else x.compareTo(y)
                if (order != 0) return order
            } else {
                if (s[i] != t[j]) return s[i].compareTo(t[j])
                i++
                j++
            }
        }
        return (s.length - i) - (t.length - j)
    }

    private fun number(text: String, from: Int): String {
        var to = from
        while (to < text.length && text[to] in '0'..'9') to++
        return text.substring(from, to)
    }

    private companion object { val MARKS = Regex("\\p{Mn}+") }
}

fun <T> Collection<T>.naturally(name: (T) -> String): List<T> =
    map { NaturalKey(name(it)) to it }.sortedBy { it.first }.map { it.second }
