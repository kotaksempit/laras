package com.kotaksempit.laras.zone

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

private val REFRESH_INTERVAL: Duration = Duration.ofHours(6)

/** Changes whenever the watch's home zone data would: a different zone, or daylight saving starting or ending. */
fun zoneStamp(now: Instant, zone: ZoneId): String = "${zone.id}|${zone.rules.getOffset(now).totalSeconds}"

/** When a permanently connected watch next needs its time re-sent: in 6 hours, or at an earlier clock change here or in the [others]. */
fun nextRefresh(now: Instant, zone: ZoneId, others: List<ZoneId> = emptyList()): Instant {
    val changes = (others + zone).mapNotNull { it.rules.nextTransition(now)?.instant }
    return (changes + (now + REFRESH_INTERVAL)).min()
}
