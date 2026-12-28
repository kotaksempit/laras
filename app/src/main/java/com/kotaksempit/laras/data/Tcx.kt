package com.kotaksempit.laras.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private const val MAX_CADENCE = 254
private const val MAX_CALORIES = 65_535

private val nameFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT)

/** `run-2026-12-23-1221.tcx`. */
fun tcxName(run: Run, zone: ZoneId): String = "run-${nameFormat.format(Instant.ofEpochSecond(run.start).atZone(zone))}.tcx"

private class TrackPoint(val ms: Long, val at: Point?, val metres: Double, val spm: Int?)

/**
 * [run] in Garmin's Training Center format (TrainingCenterDatabase v2), which Strava takes. One lap; a new track
 * after each pause. Distances along the way are stretched to end at the distance we show.
 */
fun tcx(run: Run, path: Path?): String {
    val metres = (shownDistance(run, path)?.km ?: 0.0) * 1000
    val tracks = path?.let { alongPath(run, it, metres) }?.takeIf { it.isNotEmpty() } ?: alongLog(run, metres)
    return buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\">\n<Activities>\n")
        append("<Activity Sport=\"${if (run.walk) "Other" else "Running"}\">\n")
        tag("Id", time(run.start * 1000))
        append("<Lap StartTime=\"${time(run.start * 1000)}\">\n")
        tag("TotalTimeSeconds", decimal(run.durationS.toDouble(), 1))
        tag("DistanceMeters", decimal(metres, 1))
        tag("Calories", (run.kcal ?: 0).coerceIn(0, MAX_CALORIES).toString())
        tag("Intensity", "Active")
        run.cadence?.let { tag("Cadence", cadence(it)) }
        tag("TriggerMethod", "Manual")
        tracks.forEach { track(it) }
        append("</Lap>\n</Activity>\n</Activities>\n</TrainingCenterDatabase>\n")
    }
}

private fun alongPath(run: Run, path: Path, metres: Double): List<List<TrackPoint>> {
    val counter = DistanceCounter()
    var last = Long.MIN_VALUE
    val parts = path.parts.map { part ->
        counter.pause()
        part.filter { p -> p.usable && p.t > last.also { last = maxOf(last, p.t) } }.map { p ->
            counter.add(p)
            p to counter.metres
        }
    }.filter { it.isNotEmpty() }
    val scale = if (counter.metres > 0) metres / counter.metres else 0.0
    return parts.map { part ->
        part.map { (p, m) ->
            val second = p.t / 1000 - run.start
            val spm = run.samples.minByOrNull { abs(it.at - second) }?.cadence
            TrackPoint(p.t, p, m * scale, spm)
        }
    }
}

/** Without a path the watch's log gives the times; its distance is spread evenly over them. */
private fun alongLog(run: Run, metres: Double): List<List<TrackPoint>> {
    val out = mutableListOf<MutableList<TrackPoint>>()
    run.samples.forEachIndexed { i, s ->
        val before = run.samples.getOrNull(i - 1)
        if (before == null || s.at - before.at > SAMPLE_GAP_S) out += mutableListOf<TrackPoint>()
        out.last() += TrackPoint((run.start + s.at) * 1000, null, metres * (i + 1) / run.samples.size, s.cadence)
    }
    return out
}

private fun StringBuilder.track(points: List<TrackPoint>) {
    append("<Track>\n")
    points.forEach { p ->
        append("<Trackpoint>")
        tag("Time", time(p.ms))
        p.at?.let {
            append("<Position>")
            tag("LatitudeDegrees", decimal(it.lat, 7))
            tag("LongitudeDegrees", decimal(it.lon, 7))
            append("</Position>")
            it.alt?.let { alt -> tag("AltitudeMeters", decimal(alt, 1)) }
        }
        tag("DistanceMeters", decimal(p.metres, 1))
        p.spm?.let { tag("Cadence", cadence(it)) }
        append("</Trackpoint>\n")
    }
    append("</Track>\n")
}

private fun StringBuilder.tag(name: String, value: String) {
    append("<$name>$value</$name>")
}

private fun time(ms: Long): String = Instant.ofEpochSecond(Math.floorDiv(ms, 1000L)).toString()

private fun decimal(d: Double, places: Int): String = "%.${places}f".format(Locale.ROOT, d)

/** The format counts one foot only, the watch both. */
private fun cadence(spm: Int): String = (spm / 2).coerceIn(0, MAX_CADENCE).toString()
