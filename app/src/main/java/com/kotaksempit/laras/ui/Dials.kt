package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.PendingEdits
import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.protocol.SummerTime
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.zone.CityTables
import java.time.ZoneId

/** What the two dials of the watch show, or will once it has what is [pending]. Null until it was synced. */
fun shownZones(held: WatchSnapshot, pending: PendingEdits): Zones? = held.zones?.let { z ->
    val edits = pending.zones
    Zones(
        home = z.home,
        world = held.wtCity ?: z.world,
        worldOnMain = edits.worldOnMain ?: z.worldOnMain,
        homeSummer = edits.homeSummer ?: z.homeSummer,
        worldSummer = edits.worldSummer ?: if (pending.wtCity != null) SummerTime.Auto else z.worldSummer,
    )
}

/** Home is where the [phone] is, with summer time as on the watch. */
fun homeClock(tables: CityTables, phone: ZoneId, summer: SummerTime): ZoneId =
    if (summer == SummerTime.Auto) phone else tables.homeCityFor(phone)?.let { tables.clockOf(it.cityNo, summer) } ?: phone
