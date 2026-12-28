package com.kotaksempit.laras.tide

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

private const val DAY_S = 86_400.0
private val J2000: Instant = Instant.parse("2000-01-01T12:00:00Z")
private const val HORIZON = -0.833 // the sun's upper edge, with the bending of light in the air

class SunTimes(val rise: Instant, val set: Instant)

private fun rad(degrees: Double) = Math.toRadians(degrees)
private fun days(from: Instant, to: Instant) = Duration.between(from, to).toMillis() / 1000 / DAY_S
private fun Instant.plusDays(days: Double) = plusMillis((days * DAY_S * 1000).roundToLong())

/** The sun's declination in radians, and by how many days it is ahead of the clock; as in NOAA's solar calculator. */
private fun sunAt(at: Instant): Pair<Double, Double> {
    val t = days(J2000, at) / 36_525
    val long = rad((280.46646 + 36_000.76983 * t) % 360)
    val m = rad((357.52911 + 35_999.05029 * t) % 360)
    val centre = (1.914602 - 0.004817 * t) * sin(m) + 0.019993 * sin(2 * m) + 0.000289 * sin(3 * m)
    val node = rad(125.04 - 1934.136 * t)
    val seen = long + rad(centre - 0.00569 - 0.00478 * sin(node))
    val tilt = rad(23.43929 - 0.0130042 * t + 0.00256 * cos(node))
    val e = 0.016708634 - 0.000042037 * t
    val y = tan(tilt / 2).pow(2)
    val ahead = y * sin(2 * long) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * long) - y * y / 2 * sin(4 * long) - 1.25 * e * e * sin(2 * m)
    return asin(sin(tilt) * sin(seen)) to ahead / (2 * Math.PI)
}

/** Sunrise and sunset on [day] in [zone]; null if the sun stays up or down. Within a minute of the US Naval Observatory's. */
fun sunTimes(lat: Double, lon: Double, day: LocalDate, zone: ZoneId): SunTimes? {
    val clockNoon = day.atTime(12, 0).atZone(zone).toInstant()
    // Noon by the sun if it were always on time, the one nearest to noon by the clock.
    val meanNoon = day.atTime(12, 0).toInstant(ZoneOffset.UTC).plusDays(-lon / 360)
        .let { it.plusDays(days(it, clockNoon).roundToInt().toDouble()) }

    fun crossing(side: Int): Instant? {
        var at = meanNoon
        repeat(3) { // the sun moves on between noon and then
            val (declination, ahead) = sunAt(at)
            val c = (sin(rad(HORIZON)) - sin(rad(lat)) * sin(declination)) / (cos(rad(lat)) * cos(declination))
            if (abs(c) > 1) return null
            at = meanNoon.plusDays(side * acos(c) / (2 * Math.PI) - ahead)
        }
        return at
    }
    return SunTimes(crossing(-1) ?: return null, crossing(1) ?: return null)
}

private const val MONTH_DAYS = 29.530588861
private val FIRST_NEW_MOON: Instant = Instant.parse("2000-01-06T14:19:28Z") // on average, in universal time

/** The [k]th new moon after the first of 2000. After Meeus, Astronomical Algorithms, chapter 49; good to a few minutes. */
private fun newMoon(k: Int): Instant {
    val t = k / 1236.85
    val e = 1 - 0.002516 * t
    val sun = rad((2.5534 + 29.10535670 * k) % 360)
    val moon = rad((201.5643 + 385.81693528 * k + 0.0107582 * t * t) % 360)
    val f = rad((160.7108 + 390.67050284 * k - 0.0016118 * t * t) % 360)
    val node = rad((124.7746 - 1.56375588 * k) % 360)
    val off = -0.40720 * sin(moon) + 0.17241 * e * sin(sun) + 0.01608 * sin(2 * moon) + 0.01039 * sin(2 * f) +
        0.00739 * e * sin(moon - sun) - 0.00514 * e * sin(moon + sun) + 0.00208 * e * e * sin(2 * sun) -
        0.00111 * sin(moon - 2 * f) - 0.00057 * sin(moon + 2 * f) + 0.00056 * e * sin(2 * moon + sun) -
        0.00042 * sin(3 * moon) + 0.00042 * e * sin(sun + 2 * f) + 0.00038 * e * sin(sun - 2 * f) -
        0.00024 * e * sin(2 * moon - sun) - 0.00017 * sin(node)
    return FIRST_NEW_MOON.plusDays(MONTH_DAYS * k + 0.00015437 * t * t + off)
}

/** Days since the last new moon, which is how the watch gives the moon's age. */
fun moonAge(at: Instant): Double {
    val k = floor(days(FIRST_NEW_MOON, at) / MONTH_DAYS).toInt() + 1
    return days((k downTo k - 2).map(::newMoon).first { it <= at }, at)
}

enum class MoonPhase(val title: String) {
    New("new moon"), WaxingCrescent("waxing crescent"), FirstQuarter("first quarter"), WaxingGibbous("waxing gibbous"),
    Full("full moon"), WaningGibbous("waning gibbous"), LastQuarter("last quarter"), WaningCrescent("waning crescent"),
}

/** Changes at the same ages as the watch's picture of the moon (manual of module 3482). */
fun moonPhase(age: Double): MoonPhase = when ((age * 10).roundToInt()) {
    in 0..9 -> MoonPhase.New
    in 10..64 -> MoonPhase.WaxingCrescent
    in 65..83 -> MoonPhase.FirstQuarter
    in 84..138 -> MoonPhase.WaxingGibbous
    in 139..157 -> MoonPhase.Full
    in 158..212 -> MoonPhase.WaningGibbous
    in 213..231 -> MoonPhase.LastQuarter
    in 232..286 -> MoonPhase.WaningCrescent
    else -> MoonPhase.New
}
