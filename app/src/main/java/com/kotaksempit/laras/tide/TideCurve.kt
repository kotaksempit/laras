package com.kotaksempit.laras.tide

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private const val J2000 = 946_728_000L // 2000-01-01 12:00 UTC
private const val HOURS_PER_CENTURY = 876_600.0
private const val STEP_HOURS = 0.1
private const val LOOK_AHEAD_HOURS = 72
private const val HALF_HOURS = 48
private const val LOWEST_BAR = 0.2

/** High or low water. */
data class Turn(val high: Boolean, val at: Instant, val heightCm: Double)

/** What the moon's 18.6 years do to one part of the tide. */
private class Nodal(val factor: Double, val shift: Double) {
    operator fun times(o: Nodal) = Nodal(factor * o.factor, shift + o.shift)
    operator fun div(o: Nodal) = Nodal(factor * o.factor, shift - o.shift)
}

/** Where one part of the tide is, in degrees, as multiples of the sun's hour angle, s, h, p and p1 (Doodson, Schureman). */
private class Part(val t: Int, val s: Int, val h: Int, val p: Int, val p1: Int, val plus: Int, val nodal: String) {
    fun sum(t: Double, s: Double, h: Double, p: Double, p1: Double) = this.t * t + this.s * s + this.h * h + this.p * p + this.p1 * p1
}

/** The simple parts, by the names in `tools/tides/build.py`. */
private val PARTS = mapOf(
    "Sa" to Part(0, 0, 1, 0, 0, 0, ""), "Ssa" to Part(0, 0, 2, 0, 0, 0, ""), "Mm" to Part(0, 1, 0, -1, 0, 0, "mm"), "Mf" to Part(0, 2, 0, 0, 0, 0, "mf"),
    "2Q1" to Part(1, -4, 1, 2, 0, 90, "o1"), "sigma1" to Part(1, -4, 3, 0, 0, 90, "o1"), "Q1" to Part(1, -3, 1, 1, 0, 90, "o1"),
    "rho1" to Part(1, -3, 3, -1, 0, 90, "o1"), "O1" to Part(1, -2, 1, 0, 0, 90, "o1"), "M1" to Part(1, -1, 1, 1, 0, -90, "o1"),
    "chi1" to Part(1, -1, 3, -1, 0, -90, "j1"), "pi1" to Part(1, 0, -2, 0, 1, 90, ""), "P1" to Part(1, 0, -1, 0, 0, 90, ""),
    "S1" to Part(1, 0, 0, 0, 0, 0, ""), "K1" to Part(1, 0, 1, 0, 0, -90, "k1"), "psi1" to Part(1, 0, 2, 0, -1, -90, ""),
    "phi1" to Part(1, 0, 3, 0, 0, -90, ""), "theta1" to Part(1, 1, -1, 1, 0, -90, "j1"), "J1" to Part(1, 1, 1, -1, 0, -90, "j1"),
    "OO1" to Part(1, 2, 1, 0, 0, -90, "oo1"), "2N2" to Part(2, -4, 2, 2, 0, 0, "m2"), "mu2" to Part(2, -4, 4, 0, 0, 0, "m2"),
    "N2" to Part(2, -3, 2, 1, 0, 0, "m2"), "nu2" to Part(2, -3, 4, -1, 0, 0, "m2"), "M2" to Part(2, -2, 2, 0, 0, 0, "m2"),
    "lambda2" to Part(2, -1, 0, 1, 0, 180, "m2"), "L2" to Part(2, -1, 2, -1, 0, 180, "m2"), "T2" to Part(2, 0, -1, 0, 1, 0, ""),
    "S2" to Part(2, 0, 0, 0, 0, 0, ""), "R2" to Part(2, 0, 1, 0, -1, 180, ""), "K2" to Part(2, 0, 2, 0, 0, 0, "k2"), "M3" to Part(3, -3, 3, 0, 0, 0, "m3"),
)

/** The others come from shallow water and are sums and differences of simple ones. */
private val COMPOUNDS = mapOf(
    "MSf" to "+S2 -M2", "MP1" to "+M2 -P1", "SO1" to "+S2 -O1", "OQ2" to "+O1 +Q1", "MNS2" to "+M2 +N2 -S2", "OP2" to "+O1 +P1",
    "MKS2" to "+M2 +K2 -S2", "MSN2" to "+M2 +S2 -N2", "KJ2" to "+K1 +J1", "2SM2" to "+S2 +S2 -M2", "MO3" to "+M2 +O1", "SO3" to "+S2 +O1",
    "MK3" to "+M2 +K1", "SK3" to "+S2 +K1", "MN4" to "+M2 +N2", "M4" to "+M2 +M2", "SN4" to "+S2 +N2", "MS4" to "+M2 +S2", "MK4" to "+M2 +K2",
    "S4" to "+S2 +S2", "SK4" to "+S2 +K2", "2MN6" to "+M2 +M2 +N2", "M6" to "+M2 +M2 +M2", "MSN6" to "+M2 +S2 +N2", "2MS6" to "+M2 +M2 +S2",
    "2MK6" to "+M2 +M2 +K2", "2SM6" to "+S2 +S2 +M2", "MSK6" to "+M2 +S2 +K2",
).mapValues { (_, sum) -> sum.split(' ').map { (if (it[0] == '+') 1 else -1) to it.drop(1) } }

/** The tide of a port around [from], from the same constants the watch gets. Good for some weeks to either side. */
class TideCurve(port: Port, private val from: Instant) {
    private class Wave(val height: Double, val phase: Double, val perHour: Double)

    private val mean = port.meanLevelCm()
    private val waves: List<Wave>

    init {
        val c = (from.epochSecond - J2000) / 3600.0 / HOURS_PER_CENTURY
        val sun = (from.epochSecond % 86_400) / 240.0 + 180
        val s = 218.3164477 + 481267.88123421 * c
        val h = 280.46646 + 36000.76983 * c
        val p = 83.3532465 + 4069.0137287 * c
        val p1 = 282.94 + 1.72 * c
        val nodal = nodal(Math.toRadians(125.04452 - 1934.136261 * c))

        /** Degrees now, degrees per hour, and the moon's part. */
        fun simple(name: String): Triple<Double, Double, Nodal> {
            val part = PARTS.getValue(name)
            return Triple(
                part.sum(sun, s, h, p, p1) + part.plus,
                part.sum(15.0, 481267.88123421 / HOURS_PER_CENTURY, 36000.76983 / HOURS_PER_CENTURY, 4069.0137287 / HOURS_PER_CENTURY, 1.72 / HOURS_PER_CENTURY),
                nodal.getValue(part.nodal),
            )
        }

        fun any(name: String): Triple<Double, Double, Nodal>? {
            if (name in PARTS) return simple(name)
            return COMPOUNDS[name]?.fold(Triple(0.0, 0.0, Nodal(1.0, 0.0))) { sum, (sign, of) ->
                val x = simple(of)
                Triple(sum.first + sign * x.first, sum.second + sign * x.second, if (sign > 0) sum.third * x.third else sum.third / x.third)
            }
        }
        waves = port.tides().mapNotNull { (name, tide) ->
            val (at, perHour, moon) = any(name) ?: return@mapNotNull null
            Wave(tide.heightCm * moon.factor, Math.toRadians((at + moon.shift - tide.phase) % 360), Math.toRadians(perHour))
        }
    }

    fun heightCm(at: Instant): Double = height(Duration.between(from, at).toMillis() / 3_600_000.0)

    private fun height(hours: Double) = mean + waves.sumOf { it.height * cos(it.phase + it.perHour * hours) }
    private fun slope(hours: Double) = -waves.sumOf { it.height * it.perHour * sin(it.phase + it.perHour * hours) }

    /** The next high or low water after [from]; null if there is none in the next three days. */
    fun next(high: Boolean): Turn? {
        var before = slope(0.0)
        for (i in 1..(LOOK_AHEAD_HOURS / STEP_HOURS).toInt()) {
            val after = slope(i * STEP_HOURS)
            if (if (high) before > 0 && after <= 0 else before < 0 && after >= 0) {
                val hours = (i - 1 + before / (before - after)) * STEP_HOURS
                return Turn(high, from.plusMillis((hours * 3_600_000).toLong()), height(hours))
            }
            before = after
        }
        return null
    }

    private fun nodal(n: Double): Map<String, Nodal> {
        val c = cos(n)
        val s = sin(n)
        val m2 = Nodal(1 - 0.037 * c, -2.1 * s)
        return mapOf(
            "" to Nodal(1.0, 0.0), "m2" to m2, "m3" to Nodal(m2.factor.pow(1.5), m2.shift * 1.5), "mm" to Nodal(1 - 0.13 * c, 0.0),
            "mf" to Nodal(1.043 + 0.414 * c, -23.7 * s), "o1" to Nodal(1.009 + 0.187 * c, 10.8 * s), "k1" to Nodal(1.006 + 0.115 * c, -8.9 * s),
            "k2" to Nodal(1.024 + 0.286 * c, -17.7 * s), "j1" to Nodal(1.013 + 0.168 * c, -12.9 * s), "oo1" to Nodal(1.1 + 0.65 * c, -36.7 * s),
        )
    }
}

/** A port's day by its own clocks: the level in the middle of each half hour, and which one is [now]. */
data class TideDay(val date: LocalDate, val levels: List<Double>, val now: Int)

fun tideDay(port: Port, now: Instant): TideDay {
    val zone = ZoneId.of(port.zone)
    val local = now.atZone(zone)
    val curve = TideCurve(port, now)
    val levels = List(HALF_HOURS) { curve.heightCm(local.toLocalDate().atTime(LocalTime.of(it / 2, 15 + it % 2 * 30)).atZone(zone).toInstant()) }
    return TideDay(local.toLocalDate(), levels, local.hour * 2 + local.minute / 30)
}

/** From 0 to 1. The lowest is not 0, or it would look as if there were no water. */
fun barHeights(levels: List<Double>): List<Double> {
    val low = levels.min()
    val range = levels.max() - low
    return levels.map { if (range == 0.0) LOWEST_BAR else LOWEST_BAR + (1 - LOWEST_BAR) * (it - low) / range }
}
