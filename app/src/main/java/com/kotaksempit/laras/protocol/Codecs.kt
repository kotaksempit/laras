package com.kotaksempit.laras.protocol

import java.nio.ByteBuffer
import java.time.LocalDateTime

private fun Int.le16(): ByteArray = byteArrayOf((this and 0xFF).toByte(), ((this shr 8) and 0xFF).toByte())

private fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF

private fun ByteArray.le16At(i: Int): Int = u8(i) or (u8(i + 1) shl 8)

/** Whether the watch starts (true) or ends (false) looking for the phone; null for any other message. */
fun findPhone(value: ByteArray): Boolean? = when {
    value.size < 2 || value[0].toInt() != Cls.FIND -> null
    value[1].toInt() == 2 -> true
    value[1].toInt() == 0 -> false
    else -> null
}

/** Current time, class 0x09 (protocol §3.6). */
fun encodeCurrentTime(t: LocalDateTime, adjustReason: Int = 1): ByteArray =
    byteArrayOf(Cls.CURRENT_TIME.toByte()) + t.year.le16() + byteArrayOf(
        t.monthValue.toByte(),
        t.dayOfMonth.toByte(),
        t.hour.toByte(),
        t.minute.toByte(),
        t.second.toByte(),
        t.dayOfWeek.value.toByte(),
        (t.nano / 1_000_000 * 256 / 1000).toByte(),
        adjustReason.toByte(),
    )

/** DST watch state, class 0x1D (protocol §3.4). */
data class DstWatchState(val htState: Int, val wtState: Int, val htCity: Int, val wtCity: Int) {
    fun encode(): ByteArray =
        byteArrayOf(Cls.DST_STATE.toByte(), 0, 1, htState.toByte(), wtState.toByte()) +
            htCity.le16() + wtCity.le16() + ByteArray(6) { 0xFF.toByte() }

    companion object {
        fun decode(payload: ByteArray): DstWatchState {
            require(payload.size >= 8) { "DST watch state too short: ${payload.size}" }
            return DstWatchState(payload.u8(2), payload.u8(3), payload.le16At(4), payload.le16At(6))
        }
    }
}

/** DST setting, class 0x1E (protocol §3.5). Offsets are minutes, sent as signed 15-minute units. */
fun encodeDstSetting(unit: Int, cityNo: Int, utcOffsetMinutes: Int, dstOffsetMinutes: Int, ruleId: Int): ByteArray =
    byteArrayOf(Cls.DST_SETTING.toByte(), unit.toByte()) + cityNo.le16() + byteArrayOf(
        (utcOffsetMinutes / 15).toByte(),
        (dstOffsetMinutes / 15).toByte(),
        ruleId.toByte(),
    )

data class LatLon(val lat: Double, val lon: Double)

/** Location and radio information, class 0x24 (protocol §3.6b). */
fun encodeLocationRadio(unit: Int, position: LatLon?, radioId: Int, noPositionReason: Int = 1): ByteArray {
    val buf = ByteBuffer.allocate(MAX_WRITE) // big-endian by default
    buf.put(Cls.LOCATION_RADIO.toByte()).put(unit.toByte())
    if (position != null) {
        buf.put(1).putDouble(position.lat).putDouble(position.lon)
    } else {
        buf.put((noPositionReason shl 4).toByte()).putDouble(0.0).putDouble(0.0)
    }
    buf.put(radioId.toByte())
    return buf.array()
}

/** App information, class 0x22: 10-byte install id + OS byte 02 (Android). */
fun encodeAppInfo(appId: ByteArray): ByteArray = byteArrayOf(Cls.APP_INFO.toByte()) + appId + byteArrayOf(2)

fun appInfoMatches(payload: ByteArray, appId: ByteArray): Boolean =
    payload.size >= 11 && payload.copyOfRange(0, 10).contentEquals(appId) && payload[10].toInt() == 2

/** Connection reason from a BLE features payload, or -1 if it is too short. */
fun connectionReason(bleFeaturesPayload: ByteArray): Int =
    if (bleFeaturesPayload.size > 7) bleFeaturesPayload.u8(7) else -1

/** City name, class 0x1F: unit 0 is home, 1 is world. ASCII, zero-padded, cut to the watch's 18-byte field. */
fun encodeCityName(unit: Int, name: String): ByteArray {
    val out = ByteArray(MAX_WRITE)
    out[0] = Cls.CITY_NAME.toByte()
    out[1] = unit.toByte()
    name.take(MAX_WRITE - 2).forEachIndexed { i, c -> out[i + 2] = (if (c.code in 0x20..0x7E) c else '?').code.toByte() }
    return out
}
