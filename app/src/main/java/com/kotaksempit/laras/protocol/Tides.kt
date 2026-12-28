package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.tide.Port
import com.kotaksempit.laras.tide.plainText
import com.kotaksempit.laras.zone.HtCity
import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.roundToInt

/** The part of [Cls.TIDE] that says which tide the watch shows. */
const val TIDE_SETTING = 2

private const val RECORD_SIZE = 1009
private const val SIXTY_CONSTANTS = 2
private const val NAME_SIZE = 18
private const val GREENWICH = 7

/** The regular parts of a tide that the watch knows, in the order of its record. */
private val CONSTANTS = (
    "Sa Ssa Mm MSf Mf 2Q1 sigma1 Q1 rho1 O1 MP1 M1 chi1 pi1 P1 S1 K1 psi1 phi1 theta1 J1 SO1 OO1 OQ2 MNS2 2N2 mu2 " +
        "N2 nu2 OP2 M2 MKS2 lambda2 L2 T2 S2 R2 K2 MSN2 KJ2 2SM2 MO3 M3 SO3 MK3 SK3 MN4 M4 SN4 MS4 MK4 S4 SK4 2MN6 M6 " +
        "MSN6 2MS6 2MK6 2SM6 MSK6"
    ).split(' ')

/** What a watch calls a port: capitals, and no longer than it has room for. */
fun tideName(name: String): String = plainText(name).trim().uppercase(Locale.ROOT).ifEmpty { "PORT" }.take(NAME_SIZE - 1).trim()

/** Everything a watch needs to work out the tides of [port], whose clocks go by [city]. */
fun encodeTideRecord(port: Port, city: HtCity, timeBase: Int = GREENWICH, pattern: Int? = null): ByteArray {
    val tides = port.tides()
    val z0 = port.meanLevelCm()
    val out = ByteBuffer.allocate(RECORD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
    out.put(SIXTY_CONSTANTS.toByte()).put(tideName(port.name).toByteArray(Charsets.US_ASCII).copyOf(NAME_SIZE))
    out.putDouble(port.lat).putDouble(-port.lon) // west counts as positive here
    out.put((city.utcOffsetMinutes / 15).toByte()).put((city.dstDiffMinutes / 15).toByte()).put(city.ruleId.toByte())
    out.putDouble(z0).putShort((pattern ?: graphPattern(port.mainTidesCm(), z0)).toShort())
    CONSTANTS.forEach { out.putDouble(tides[it]?.heightCm ?: 0.0) }
    CONSTANTS.forEach { out.putDouble(tides[it]?.phase ?: 0.0) }
    return out.put(timeBase.toByte()).array()
}

/** The scale of the watch's graph: a number and a letter (A = 1), written together. The formula is GShockAPI's. */
private fun graphPattern(main: Double, z0: Double): Int =
    10 * (13.4 - main / 52).roundToInt().coerceIn(2, 14) + (5 - (z0 - main) / 50).roundToInt().coerceIn(1, 8)

/** Which tide a watch shows: [SENT_PORT] for the one sent, whose number is [sentPort]. */
@Serializable
data class TideSetting(val source: Int, val sentPort: Int) {
    companion object {
        const val OWN_PORT = 0
        const val SENT_PORT = 4
    }
}

/** Null if not understood. */
fun decodeTideSetting(payload: ByteArray): TideSetting? {
    if (payload.size < 7 || payload[0].toInt() != TIDE_SETTING) return null
    return TideSetting(payload[1].toInt() and 0xFF, (payload[4].toInt() and 0xFF) or ((payload[5].toInt() and 0xFF) shl 8))
}

/** Makes the watch show the port last sent, as number [port]. The rest of [payload] goes back as read. */
fun encodeTideSetting(payload: ByteArray, port: Int): ByteArray {
    val new = payload.copyOf()
    new[1] = TideSetting.SENT_PORT.toByte()
    new[4] = port.toByte()
    new[5] = (port shr 8).toByte()
    return byteArrayOf(Cls.TIDE.toByte()) + new
}
