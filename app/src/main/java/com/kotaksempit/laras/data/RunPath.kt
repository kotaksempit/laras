package com.kotaksempit.laras.data

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_M = 6_371_000.0
private const val MAX_ERROR_M = 30f

/** Below this a phone lying still would seem to walk. */
private const val MIN_STEP_M = 5.0

/** Slower than any walk: the phone lies still, and its position only gets better. In m/s. */
private const val STILL = 0.4f

/** Faster than anybody runs, in m/s. */
private const val TOO_FAST = 12.0

/** How often the watch's log has an entry, and the longest time between two without a pause, in seconds. */
private const val SAMPLE_EVERY_S = 2
const val SAMPLE_GAP_S = 4

/** A position of the phone. [t] in epoch milliseconds, [acc] its likely error in metres. */
@Serializable
data class Point(val t: Long, val lat: Double, val lon: Double, val acc: Float, val alt: Double? = null, val speed: Float? = null) {
    /** Whether it is exact enough to measure with. */
    val usable: Boolean get() = acc <= MAX_ERROR_M

    // Positions must not end up in a log by accident.
    override fun toString() = "Point(t=$t, acc=$acc)"
}

/** Where the phone was during a run, with a new part after each pause. [start] in epoch seconds. */
class Path(val start: Long, val parts: List<List<Point>>)

fun metresBetween(a: Point, b: Point): Double {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val h = sin((lat2 - lat1) / 2).let { it * it } +
        cos(lat1) * cos(lat2) * sin(Math.toRadians(b.lon - a.lon) / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceAtMost(1.0)))
}

/** Adds up a path point by point, leaving out inexact points, jitter, jumps and pauses. */
class DistanceCounter {
    var metres = 0.0
        private set
    private var last: Point? = null

    fun add(p: Point) {
        if (!p.usable) return
        val from = last
        if (from == null) {
            last = p
            return
        }
        val d = metresBetween(from, p)
        if (d < MIN_STEP_M) return
        last = p
        // In its first seconds the phone is still finding its place: it jumps, and reports no speed.
        val still = p.speed != null && p.speed < STILL
        val seconds = ((p.t - from.t) / 1000.0).coerceAtLeast(1.0)
        if (!still && d / seconds <= TOO_FAST) metres += d
    }

    /** What is covered until the next point does not count. */
    fun pause() {
        last = null
    }
}

fun pathMetres(path: Path): Double = DistanceCounter().apply {
    path.parts.forEach { part ->
        pause()
        part.forEach(::add)
    }
}.metres

/**
 * Without what the phone recorded while the watch was paused: a watch that measures for itself does not tell the
 * phone about pauses, so the phone goes on, also in a car. The watch's log has a gap for each. Unchanged if the log
 * does not fit the run's duration.
 */
fun Path.whileRecorded(run: Run): Path {
    val stretches = mutableListOf<IntRange>()
    run.samples.forEach { s ->
        val last = stretches.lastOrNull()
        if (last != null && s.at - last.last in 0..SAMPLE_GAP_S) stretches[stretches.lastIndex] = last.first..s.at else stretches += s.at..s.at
    }
    val recorded = stretches.sumOf { it.last - it.first + SAMPLE_EVERY_S }
    if (abs(recorded - run.durationS) > maxOf(10, run.durationS / 20)) return this
    val times = stretches.map { (run.start + it.first - SAMPLE_EVERY_S) * 1000..(run.start + it.last + SAMPLE_EVERY_S) * 1000 }
    return Path(start, parts.flatMap { part -> times.map { time -> part.filter { it.t in time } } }.filter { it.isNotEmpty() })
}

data class ShownDistance(val km: Double, val byPhone: Boolean)

/** The watch's distance, or the phone's if the watch missed more than half of it (design §2, goal 3). */
fun shownDistance(run: Run, path: Path?): ShownDistance? {
    val phone = path?.let { pathMetres(it) / 1000 } ?: 0.0
    val watch = run.km ?: 0.0
    return when {
        phone > 0 && watch < phone / 2 -> ShownDistance(phone, byPhone = true)
        watch > 0 -> ShownDistance(watch, byPhone = false)
        else -> null
    }
}
