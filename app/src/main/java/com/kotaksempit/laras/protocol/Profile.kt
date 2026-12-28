package com.kotaksempit.laras.protocol

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

private const val SIZE = 9
private const val FEMALE = 0x01
private const val RIGHT_WRIST = 0x02
private const val FEET = 0x04
private const val POUNDS = 0x08
private const val JOULES = 0x10
private const val CM_PER_INCH = 2.54
private const val POUNDS_PER_KG = 2.20462

/**
 * The wearer, as a watch knows them, and the units that go with it. Must never be logged.
 * [height] is in centimetres, or in whole inches if [feet]; [weight] in kilograms, or in pounds if [pounds].
 */
@Serializable
data class Profile(
    val female: Boolean,
    val rightWrist: Boolean,
    val feet: Boolean,
    val pounds: Boolean,
    val joules: Boolean,
    val height: Int,
    val weight: Int,
    val year: Int,
    val month: Int,
    val day: Int,
) {
    override fun toString() = "Profile(hidden)"
}

/** The units a watch keeps with the profile. */
@Serializable
data class BodyUnits(val feet: Boolean, val pounds: Boolean, val joules: Boolean)

val Profile.units: BodyUnits get() = BodyUnits(feet, pounds, joules)

fun Profile.with(units: BodyUnits): Profile = withFeet(units.feet).withPounds(units.pounds).copy(joules = units.joules)

/** False if the watch was never told who wears it. */
val Profile.given: Boolean get() = height > 0 && weight > 0

/** Switches the unit of height and converts it, as the watch does when switched there. */
fun Profile.withFeet(on: Boolean): Profile = if (on == feet) this else
    copy(feet = on, height = (if (on) height / CM_PER_INCH else height * CM_PER_INCH).roundToInt())

/** Switches the unit of weight and converts it. */
fun Profile.withPounds(on: Boolean): Profile = if (on == pounds) this else
    copy(pounds = on, weight = (if (on) weight * POUNDS_PER_KG else weight / POUNDS_PER_KG).roundToInt())

/** Null if not understood. */
fun decodeProfile(payload: ByteArray): Profile? {
    if (payload.size < SIZE) return null
    val pairs = (1 until SIZE).map { i ->
        val b = payload[i].toInt().inv() and 0xFF
        if (b shr 4 > 9 || b and 0x0F > 9) return null
        (b shr 4) * 10 + (b and 0x0F)
    }
    val switches = payload[0].toInt()
    fun on(bit: Int) = switches and bit != 0
    return Profile(
        female = on(FEMALE), rightWrist = on(RIGHT_WRIST), feet = on(FEET), pounds = on(POUNDS), joules = on(JOULES),
        height = pairs[1] * 100 + pairs[0],
        weight = pairs[3] * 100 + pairs[2],
        year = pairs[5] * 100 + pairs[4],
        month = pairs[6],
        day = pairs[7],
    )
}

/** What to write to give the watch [p]. What we do not know in [payload] goes back as read. */
fun encodeProfile(payload: ByteArray, p: Profile): ByteArray {
    val new = payload.copyOf()
    var switches = payload[0].toInt() and (FEMALE or RIGHT_WRIST or FEET or POUNDS or JOULES).inv()
    if (p.female) switches = switches or FEMALE
    if (p.rightWrist) switches = switches or RIGHT_WRIST
    if (p.feet) switches = switches or FEET
    if (p.pounds) switches = switches or POUNDS
    if (p.joules) switches = switches or JOULES
    new[0] = switches.toByte()
    listOf(p.height % 100, p.height / 100, p.weight % 100, p.weight / 100, p.year % 100, p.year / 100, p.month, p.day)
        .forEachIndexed { i, n -> new[i + 1] = ((n / 10 shl 4) or n % 10).inv().toByte() }
    return byteArrayOf(Cls.PROFILE.toByte()) + new
}
