package com.kotaksempit.laras.tide

import java.text.Normalizer
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_KM = 12_742.0 // across

/** One regular part of a port's tide; [phase] in degrees after Greenwich. */
class Tide(val heightCm: Double, val phase: Double)

/** A port with the constants its tides are worked out from. [no] stays the same in later lists. */
data class Port(
    val no: Int,
    val name: String,
    /** Where that is, as names repeat. May be empty. */
    val place: String,
    val country: String,
    val lat: Double,
    val lon: Double,
    val zone: String,
    /** Mean level above the zero of the port's charts, if known. */
    val z0Cm: Double?,
    private val constants: String,
) {
    /** By the names in `tools/tides/build.py`. */
    fun tides(): Map<String, Tide> = constants.split(';').associate {
        val (name, height, phase) = it.split(' ')
        name to Tide(height.toDouble(), phase.toDouble())
    }

    /** The four main tides together, a measure of how far the water moves. */
    fun mainTidesCm(): Double = tides().let { t -> listOf("M2", "S2", "K1", "O1").sumOf { t[it]?.heightCm ?: 0.0 } }

    /** Mean level above what heights are counted from: the zero of the charts, or about the lowest tide if that is not known. */
    fun meanLevelCm(): Double = z0Cm ?: mainTidesCm()
}

/** Every port the app knows, from `assets/tides/ports.txt`. */
class Ports(val all: List<Port>) {
    private val byNo = all.associateBy { it.no }
    private val sorted = all.map { Searchable(it, plainText(it.name).lowercase(), plainText("${it.place} ${it.country}").lowercase()) }.sortedBy { it.name }

    private class Searchable(val port: Port, val name: String, val where: String)

    private val alike = all.groupingBy { Triple(it.name, it.place, it.country) }.eachCount()

    fun find(no: Int): Port? = byNo[no]

    /** Whether another port has the same name and place, as with several gauges in one harbour. */
    fun hasTwin(p: Port): Boolean = (alike[Triple(p.name, p.place, p.country)] ?: 0) > 1

    /** Ports whose name, place or country contains [query]: names starting with it first, names containing it next. */
    fun search(query: String): List<Port> {
        val q = plainText(query.trim()).lowercase()
        return sorted.filter { q in it.name || q in it.where }
            .sortedBy { if (it.name.startsWith(q)) 0 else if (q in it.name) 1 else 2 }
            .map { it.port }
    }

    /** The [count] nearest ports with their distance in km. */
    fun nearest(lat: Double, lon: Double, count: Int = 5): List<Pair<Port, Double>> =
        all.map { it to distanceKm(lat, lon, it.lat, it.lon) }.sortedBy { it.second }.take(count)

    companion object {
        fun parse(text: String): Ports = Ports(text.lineSequence().mapNotNull(::port).toList())

        private fun port(line: String): Port? {
            val c = line.split('\t')
            if (c.size != 10) return null
            return Port(
                no = c[0].toIntOrNull() ?: return null,
                name = c[2],
                place = c[3],
                country = c[4],
                lat = c[5].toDoubleOrNull() ?: return null,
                lon = c[6].toDoubleOrNull() ?: return null,
                zone = c[7],
                z0Cm = c[8].toDoubleOrNull(),
                constants = c[9],
            )
        }
    }
}

private fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    fun half(a: Double, b: Double) = sin(Math.toRadians(b - a) / 2).pow(2)
    val h = half(lat1, lat2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * half(lon1, lon2)
    return EARTH_KM * asin(sqrt(h.coerceAtMost(1.0)))
}

private val WITHOUT_ACCENT = mapOf(
    'ø' to "o", 'Ø' to "O", 'æ' to "ae", 'Æ' to "AE", 'œ' to "oe", 'Œ' to "OE", 'ß' to "ss", 'ł' to "l", 'Ł' to "L", 'đ' to "d", 'Đ' to "D", 'ı' to "i",
    'ð' to "d", 'Ð' to "D", 'þ' to "th", 'Þ' to "Th", '’' to "'", '‘' to "'", '–' to "-",
)

/** [text] in plain ASCII letters; what has no such form is dropped. */
fun plainText(text: String): String =
    if (text.all { it.code in 32..126 }) text
    else Normalizer.normalize(text, Normalizer.Form.NFD).map { WITHOUT_ACCENT[it] ?: it.toString() }.joinToString("").filter { it.code in 32..126 }
