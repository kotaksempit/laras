package com.kotaksempit.laras.zone

import com.kotaksempit.laras.protocol.LatLon
import com.kotaksempit.laras.protocol.SummerTime
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt

internal fun fixed(utcMinutes: Int, dstMinutes: Int): ZoneId = ZoneOffset.ofTotalSeconds((utcMinutes + dstMinutes) * 60)

/** A row of Casio's `dst_city_ht` table: home cities keyed by OS time zone id. */
data class HtCity(
    val cityNo: Int,
    val utcOffsetMinutes: Int,
    val dstDiffMinutes: Int,
    val ruleId: Int,
    val zoneId: String,
    val name: String,
    val iata: String,
) {
    internal val clock get() = Triple(utcOffsetMinutes, dstDiffMinutes, ruleId)
}

/** A row of Casio's `dst_city_wt` table: selectable world-time cities. */
data class WtCity(
    val cityNo: Int,
    val utcOffsetMinutes: Int,
    val dstDiffMinutes: Int,
    val ruleId: Int,
    val name: String,
    /** Upper-case ASCII name, as sent to watches that display it. */
    val watchName: String,
    val country: String,
    val position: LatLon?,
    val iata: String,
) {
    internal val clock get() = Triple(utcOffsetMinutes, dstDiffMinutes, ruleId)
}

class CityTables(val ht: List<HtCity>, val wt: List<WtCity>) {
    private val htByZone = ht.associateBy { it.zoneId }
    private val wtByNo = wt.associateBy { it.cityNo }
    private val htByNo = ht.associateBy { it.cityNo }
    private val wtByIata = wt.filter { it.iata.isCode() }.groupBy { it.iata }

    val selectableWt: List<WtCity> = wt.sortedBy { it.name.lowercase() }

    /** World cities whose name or country contains [query], by name. */
    fun search(query: String): List<WtCity> {
        val q = query.trim().lowercase()
        return selectableWt.filter { q in it.name.lowercase() || q in it.country.lowercase() }
    }

    fun homeCityFor(zone: ZoneId): HtCity? = htByZone[zone.id]

    /**
     * A city whose clocks go as those of [zone] do in the year from [now]: its own, or another where the table is out
     * of date. The phone's own rules decide, as they get updates.
     */
    fun clockFor(zone: ZoneId, now: Instant): HtCity? {
        val own = homeCityFor(zone) ?: return null
        val wanted = offsets(zone, now)
        fun HtCity.isRight(offsets: List<Int>) =
            offsets.toSet() == if (ruleId == 0) setOf(utcOffsetMinutes) else setOf(utcOffsetMinutes, utcOffsetMinutes + dstDiffMinutes)
        if (own.isRight(wanted)) return own
        return ht.firstOrNull { c ->
            c.isRight(wanted) && runCatching { offsets(ZoneId.of(c.zoneId), now) }.getOrNull() == wanted
        } ?: own
    }

    /** From UTC in minutes, for each day of a year. */
    private fun offsets(zone: ZoneId, from: Instant): List<Int> =
        List(366) { zone.rules.getOffset(from.plusSeconds(it * 86_400L)).totalSeconds / 60 }

    fun wtCity(cityNo: Int): WtCity? = wtByNo[cityNo]

    /** The tables have some other sign for a city without an airport. */
    private fun String.isCode() = length == 3 && all { it in 'A'..'Z' }

    private val zones: Map<Int, ZoneId> by lazy { wt.mapNotNull { c -> findZone(c)?.let { c.cityNo to it } }.toMap() }

    fun zoneFor(wt: WtCity): ZoneId? = zones[wt.cityNo]

    /** The table does not tell it. For many cities it is that of another one, as there is no zone by their name. */
    private fun findZone(c: WtCity): ZoneId? {
        val alike = ht.filter { it.clock == c.clock }
        return ownZone(c, alike)
            ?: wt.asSequence().filter { it.country == c.country && it.clock == c.clock }.firstNotNullOfOrNull { ownZone(it, alike) }
            ?: if (c.ruleId == 0) fixed(c.utcOffsetMinutes, 0) else alike.asSequence().mapNotNull(::zoneOf).firstOrNull { it.stillAs(c) }
    }

    private fun ownZone(c: WtCity, alike: List<HtCity>): ZoneId? =
        alike.filter { it.iata == c.iata && it.iata.isCode() }.ifEmpty { alike.filter { it.name == c.watchName } }.firstNotNullOfOrNull(::zoneOf)

    private fun zoneOf(row: HtCity): ZoneId? = runCatching { ZoneId.of(row.zoneId) }.getOrNull()

    /** Some places have changed their clocks since the table was made. */
    private fun ZoneId.stillAs(c: WtCity): Boolean =
        rules.getStandardOffset(Instant.now()).totalSeconds == c.utcOffsetMinutes * 60 && rules.transitionRules.isNotEmpty()

    /** Display name for any watch city number: WT table, else HT table (watches can hold HT numbers as WT). */
    fun cityName(cityNo: Int): String? = when {
        cityNo == 0 -> "UTC"
        else -> wtByNo[cityNo]?.name ?: htByNo[cityNo]?.name?.let(::titleCase)
    }

    /** Name to send to a watch that displays city names, or null when the city is in neither table. */
    fun watchCityName(cityNo: Int): String? = when {
        cityNo == 0 -> "(UTC)"
        else -> wtByNo[cityNo]?.watchName ?: htByNo[cityNo]?.name
    }

    fun zoneForCity(cityNo: Int): ZoneId? = when {
        cityNo == 0 -> ZoneId.of("UTC")
        else -> wtByNo[cityNo]?.let(::zoneFor)
            ?: htByNo[cityNo]?.let(::zoneOf)
    }

    /** The clock of a city on a dial, with its summer time as set there. Null for a city we do not know. */
    fun clockOf(cityNo: Int, summer: SummerTime): ZoneId? {
        if (summer == SummerTime.Auto || cityNo == 0) return zoneForCity(cityNo)
        val (utc, dst) = wtByNo[cityNo]?.let { it.utcOffsetMinutes to it.dstDiffMinutes }
            ?: htByNo[cityNo]?.let { it.utcOffsetMinutes to it.dstDiffMinutes } ?: return null
        return fixed(utc, if (summer == SummerTime.On) dst else 0)
    }

    fun positionFor(ht: HtCity): LatLon? = wtByIata[ht.iata]?.firstNotNullOfOrNull { it.position }
        ?: wt.firstOrNull { it.watchName == ht.name && it.clock == ht.clock }?.position

    companion object {
        fun parse(htCsv: String, wtCsv: String): CityTables = CityTables(
            ht = rows(htCsv).mapNotNull { c ->
                if (c.size < 7) return@mapNotNull null
                HtCity(
                    cityNo = c[0].toIntOrNull() ?: return@mapNotNull null,
                    utcOffsetMinutes = hoursToMinutes(c[1]) ?: return@mapNotNull null,
                    dstDiffMinutes = hoursToMinutes(c[2]) ?: 60,
                    ruleId = c[3].toIntOrNull() ?: 0,
                    zoneId = c[4],
                    name = c[5],
                    iata = c[6],
                )
            },
            wt = rows(wtCsv).mapNotNull { c ->
                if (c.size < 19) return@mapNotNull null
                val lon = c[8].toDoubleOrNull()
                val lat = c[9].toDoubleOrNull()
                WtCity(
                    cityNo = c[0].toIntOrNull() ?: return@mapNotNull null,
                    utcOffsetMinutes = hoursToMinutes(c[1]) ?: return@mapNotNull null,
                    dstDiffMinutes = hoursToMinutes(c[2]) ?: 60,
                    ruleId = c[3].toIntOrNull() ?: 0,
                    name = c[4],
                    watchName = c[5],
                    country = c[6],
                    position = if (lat != null && lon != null) LatLon(lat, lon) else null,
                    iata = c[18],
                )
            },
        )

        private fun rows(csv: String): List<List<String>> =
            csv.lineSequence().drop(1).map { it.trim() }.filter { it.isNotEmpty() }
                .map { line -> line.split(',').map { it.trim() } }.toList()

        fun titleCase(s: String): String =
            s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

        private fun hoursToMinutes(s: String): Int? = s.toDoubleOrNull()?.let { (it * 60).roundToInt() }
    }
}
