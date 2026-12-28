package com.kotaksempit.laras.protocol

/** One alarm slot in class 0x15 or 0x16 (protocol §4): 4 bytes of condition, unknown, hour, minute. */
data class Alarm(
    val enabled: Boolean,
    val oneTime: Boolean,
    val hour: Int,
    val minute: Int,
    /** Null if not known; the watch's is then left as it is. */
    val snooze: Boolean? = null,
)

private const val SLOT = 4
private const val ON = 0x40
private const val ONE_TIME = 0x20

/** Rings again every five minutes, up to seven times. */
private const val SNOOZE = 0x10

fun decodeAlarms(payload: ByteArray): List<Alarm> = (0 until payload.size / SLOT).map { n ->
    val c = payload[n * SLOT].toInt()
    Alarm(
        enabled = c and ON != 0,
        oneTime = c and ONE_TIME != 0,
        hour = payload[n * SLOT + 2].toInt() and 0xFF,
        minute = payload[n * SLOT + 3].toInt() and 0xFF,
        snooze = c and SNOOZE != 0,
    )
}

/** Rewrites the alarm slots in [original], keeping byte 1, the unknown condition bits and any trailing bytes. */
fun encodeAlarms(original: ByteArray, alarms: List<Alarm>, cls: Int = Cls.ALARM): ByteArray {
    val p = original.copyOf()
    alarms.take(p.size / SLOT).forEachIndexed { n, a ->
        val o = n * SLOT
        var c = p[o].toInt() and 0x9F
        if (a.enabled) c = c or ON
        if (a.enabled && a.oneTime) c = c or ONE_TIME
        a.snooze?.let { c = if (it) c or SNOOZE else c and SNOOZE.inv() }
        p[o] = c.toByte()
        p[o + 2] = a.hour.toByte()
        p[o + 3] = a.minute.toByte()
    }
    return byteArrayOf(cls.toByte()) + p
}

/** What the watch should hold: its own alarms, with those numbered in [changed] (null: all) taken from [wanted]. */
fun mergeAlarms(held: List<Alarm>, wanted: List<Alarm>, changed: Set<Int>?): List<Alarm> =
    held.mapIndexed { i, own ->
        val new = wanted.getOrNull(i)
        if (new == null || changed != null && i !in changed) own else new.copy(snooze = new.snooze ?: own.snooze)
    }

/**
 * Compares two alarm payloads, ignoring byte 1 of each slot, as the watches do not store what is written there,
 * and the snooze of alarms that are off.
 */
fun sameAlarms(a: ByteArray, b: ByteArray): Boolean = a.size == b.size && a.indices.all {
    when (it % SLOT) {
        0 -> condition(a[it]) == condition(b[it])
        1 -> true
        else -> a[it] == b[it]
    }
}

private fun condition(b: Byte): Int = b.toInt().let { if (it and ON == 0) it and SNOOZE.inv() else it }
