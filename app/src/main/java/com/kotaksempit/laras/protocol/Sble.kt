package com.kotaksempit.laras.protocol

/**
 * SBLE, class 0x11 (protocol §6.3). Treated as opaque: only the documented bytes are changed,
 * and only when they exist. Every edit returns a new instance.
 */
class Sble(val payload: ByteArray) {

    /** False when bit 7 of the auto-adjust hour (byte 11) is set. */
    val autoAdjustEnabled: Boolean
        get() = payload.size <= HOUR || (payload[HOUR].toInt() and 0x80) == 0

    fun forUserConnect(newPairing: Boolean): Sble = edit { p ->
        // 0F is what Casio's app writes for Qualcomm BT 5.0 phones; keep it, otherwise use 0A.
        for (i in 0..2) if (i < p.size && p[i] != QUALCOMM_ALERT) p[i] = 0x0A
        if (p.size > 3) p[3] = 0x06
        if (p.size > 4) p[4] = (p[4].toInt() and 0x0C.inv()).toByte()
        if (p.size > HOUR) {
            val h = p[HOUR].toInt() and 0xFF
            p[HOUR] = when {
                h == 0xFF -> 0x00
                h == 0xFE -> 0x80.toByte()
                newPairing -> (h and 0x80).toByte()
                else -> p[HOUR]
            }
        }
        if (p.size > MINUTE) {
            val m = p[MINUTE].toInt() and 0xFF
            if (m == 0xFF || m == 0xFE || newPairing) p[MINUTE] = DEFAULT_MINUTE
        }
    }

    fun withAutoAdjust(enabled: Boolean): Sble = edit { p ->
        if (p.size > HOUR) {
            val h = p[HOUR].toInt()
            p[HOUR] = (if (enabled) h and 0x7F else h or 0x80).toByte()
        }
    }

    fun withTerminate(): Sble = edit { p -> if (p.size > TERMINATE) p[TERMINATE] = 0 }

    fun encode(): ByteArray = byteArrayOf(Cls.SBLE.toByte()) + payload

    private inline fun edit(block: (ByteArray) -> Unit): Sble = Sble(payload.copyOf().also(block))

    private companion object {
        const val TERMINATE = 9
        const val HOUR = 11
        const val MINUTE = 12
        const val DEFAULT_MINUTE: Byte = 30
        const val QUALCOMM_ALERT: Byte = 0x0F
    }
}
