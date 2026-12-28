package com.kotaksempit.laras.zone

import com.kotaksempit.laras.protocol.DstWatchState
import com.kotaksempit.laras.protocol.LatLon
import com.kotaksempit.laras.protocol.SummerTime
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.protocol.encodeCityName
import com.kotaksempit.laras.protocol.encodeDstSetting
import com.kotaksempit.laras.protocol.encodeLocationRadio
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Dummy home city used when the phone's zone is not in Casio's table (protocol §3.2). */
const val CITY_UNSUPPORTED = 0xFFFD

private const val DST_ON = 0x01
const val UTC_CITY = 0

/** Radio station by UTC offset, as Casio has it (protocol §3.2). Non-whole hours → 0. */
fun radioIdFor(utcOffsetMinutes: Int): Int {
    if (utcOffsetMinutes % 60 != 0) return 0
    return when (utcOffsetMinutes / 60) {
        0, 1, 2 -> 4
        8 -> 3
        9 -> 2
        in -8..-4 -> 1
        else -> 0
    }
}

/**
 * What to write to the watch for home and world time: `1D`, `1E 00`, `1E 01`, `24 00`, `24 01`,
 * then `1F 00` and `1F 01` on models that show city names.
 */
class ZonePlan internal constructor(val state: DstWatchState, val writes: List<ByteArray>, val zones: Zones, private val main: Dial) {
    /** What the main dial shows [now], also with summer time set by hand. */
    fun mainTime(now: Instant): LocalDateTime = LocalDateTime.ofInstant(now, main.clock())
}

/** One of the two times: how its summer time stands, and what tells the watch about it as unit 0 or 1. */
internal class Dial(val city: Int, val state: Int, private val autoBit: Int, private val zone: ZoneId?, val setting: (Int) -> ByteArray, val location: (Int) -> ByteArray) {
    val summer: SummerTime
        get() = when {
            state and autoBit != 0 -> SummerTime.Auto
            state and DST_ON != 0 -> SummerTime.On
            else -> SummerTime.Off
        }

    fun clock(): ZoneId = zone?.takeIf { summer == SummerTime.Auto } ?: setting(0).let { s ->
        fixed(s[UTC_OFFSET] * QUARTER, if (state and DST_ON != 0) s[DST_OFFSET] * QUARTER else 0)
    }
}

// In a `1E` message.
private const val UTC_OFFSET = 4
private const val DST_OFFSET = 5
private const val QUARTER = 15

/**
 * Whether the main dial shows the world city, as the owner of a watch with two dials may have swapped them on the
 * watch itself since it held [before]. No longer so once the phone is in that city: it is home then.
 */
fun worldIsOnMain(watch: DstWatchState, before: Zones?, phoneZone: ZoneId, tables: CityTables): Boolean {
    if (before == null) return false
    val (main, small) = if (before.worldOnMain) before.world to before.home else before.home to before.world
    val swapped = main != small && watch.htCity == small && watch.wtCity == main
    return before.worldOnMain != swapped && tables.zoneForCity(watch.htCity) != phoneZone
}

/**
 * Builds the time-zone write chain of protocol §3.3–3.6b. The home city always follows [phoneZone];
 * the world city is [newWtCity] if given, otherwise whatever the watch has.
 * [watchDstSettings] holds the `1E` payloads read from the watch, keyed by unit.
 * [worldOnMain] is how the watch stands, before the [edits].
 */
fun planZoneSync(
    now: Instant,
    phoneZone: ZoneId,
    watch: DstWatchState,
    watchDstSettings: Map<Int, ByteArray>,
    tables: CityTables,
    newWtCity: Int? = null,
    model: WatchModel = WatchModel.MTG_B4000,
    worldOnMain: Boolean = false,
    edits: ZoneEdits = ZoneEdits(),
): ZonePlan {
    val (heldHome, heldHomeState) = if (worldOnMain) watch.wtCity to watch.wtState else watch.htCity to watch.htState
    val (heldWorld, heldWorldState) = if (worldOnMain) watch.htCity to watch.htState else watch.wtCity to watch.wtState

    fun state(held: Int, summer: SummerTime?, zone: ZoneId?): Int {
        val state = when (summer) {
            null -> held
            SummerTime.Auto -> model.autoDstState
            SummerTime.On -> DST_ON
            SummerTime.Off -> 0
        }
        return if (state and model.autoDstBit != 0 && zone != null) withDst(state, zone.rules.isDaylightSavings(now)) else state
    }

    val homeRow = tables.homeCityFor(phoneZone)
    val homeCity = homeRow?.cityNo ?: CITY_UNSUPPORTED
    val homeState = state(heldHomeState, edits.homeSummer ?: SummerTime.Auto.takeIf { homeCity != heldHome }, phoneZone)
    val home = homeDial(homeCity, homeRow, homeState, model.autoDstBit, tables, phoneZone, now)
    val worldCity = newWtCity ?: heldWorld
    val worldRow = tables.wtCity(worldCity)
    val worldZone = worldRow?.let(tables::zoneFor)
    val worldState = state(heldWorldState, edits.worldSummer ?: SummerTime.Auto.takeIf { newWtCity != null }, worldZone)
    val world = worldDial(worldCity, worldRow, worldState, model.autoDstBit, tables, watchDstSettings[if (worldOnMain) 0 else 1])

    val swapped = edits.worldOnMain ?: worldOnMain
    val (main, small) = if (swapped) world to home else home to world
    val state = DstWatchState(main.state, small.state, main.city, small.city)
    val names = if (model.writesCityNames) {
        listOfNotNull(
            encodeCityName(0, homeWatchName(homeRow, phoneZone)),
            // An unknown city keeps the name the watch already shows.
            tables.watchCityName(worldCity)?.let { encodeCityName(1, it) },
        )
    } else {
        emptyList()
    }
    return ZonePlan(
        state,
        listOf(state.encode(), main.setting(0), small.setting(1), main.location(0), small.location(1)) + names,
        Zones(home.city, world.city, swapped, home.summer, world.summer),
        main,
    )
}

private fun homeDial(city: Int, row: HtCity?, state: Int, autoBit: Int, tables: CityTables, zone: ZoneId, now: Instant): Dial {
    val offset = row?.utcOffsetMinutes ?: standardOffsetMinutes(zone, now)
    return Dial(
        city, state, autoBit, zone,
        setting = { unit -> encodeDstSetting(unit, city, offset, row?.dstDiffMinutes ?: 60, row?.ruleId ?: 0) },
        location = { unit -> encodeLocationRadio(unit, row?.let(tables::positionFor), radioIdFor(offset), noPositionReason = 1) },
    )
}

/** [held] is what the watch has about this city, for one that is not in the table. */
private fun worldDial(city: Int, row: WtCity?, state: Int, autoBit: Int, tables: CityTables, held: ByteArray?) = Dial(
    city, state, autoBit, tables.zoneForCity(city),
    setting = { unit ->
        when {
            row != null -> encodeDstSetting(unit, city, row.utcOffsetMinutes, row.dstDiffMinutes, row.ruleId)
            held?.size == 6 -> byteArrayOf(0x1E) + held.copyOf().also {
                it[0] = unit.toByte()
                it[1] = (city and 0xFF).toByte()
                it[2] = ((city shr 8) and 0xFF).toByte()
            }
            else -> encodeDstSetting(unit, city, 0, 60, 0)
        }
    },
    location = { unit ->
        when {
            city == UTC_CITY -> encodeLocationRadio(unit, LatLon(51.5, 0.0), 0)
            row?.position != null -> encodeLocationRadio(unit, row.position, radioIdFor(row.utcOffsetMinutes))
            else -> encodeLocationRadio(unit, null, 0, noPositionReason = 0)
        }
    },
)

/** Casio's app sends `(TOKYO)` for a Tokyo home outside Japanese locales; mirrored here. */
private fun homeWatchName(home: HtCity?, zone: ZoneId): String = when (home?.name) {
    null -> zone.id.substringAfterLast('/').replace('_', ' ').uppercase()
    "TOKYO" -> "(TOKYO)"
    else -> home.name
}

private fun withDst(state: Int, dst: Boolean): Int = if (dst) state or DST_ON else state and DST_ON.inv()

private fun standardOffsetMinutes(zone: ZoneId, now: Instant): Int = zone.rules.getStandardOffset(now).totalSeconds / 60
