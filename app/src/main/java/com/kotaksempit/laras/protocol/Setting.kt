package com.kotaksempit.laras.protocol

import kotlinx.serialization.Serializable

/**
 * The watch's settings that hold no personal data, and where each is kept. Switches are 0 or 1. Messages are
 * always written back as they were read, apart from the setting's own bits. Names are used for storage.
 */
@Serializable
enum class Setting(
    /** Class and arguments to read it with. */
    val message: List<Int>,
    /** First byte, not counting the class. */
    private val at: Int,
    /** The bit that holds a switch; 0 for a number. */
    private val bit: Int = 0,
    /** For a switch whose bit is set when it is off. */
    private val inverted: Boolean = false,
    /** Length of a number, low byte first. */
    private val bytes: Int = 1,
    /** The bits of a number that shares its byte with others. */
    private val mask: Int = 0xFF,
) {
    HOUR_24(listOf(Cls.BASIC), 0, bit = 0x01),
    BUTTON_SOUND(listOf(Cls.BASIC), 0, bit = 0x02, inverted = true),
    AUTO_LIGHT(listOf(Cls.BASIC), 0, bit = 0x04, inverted = true),

    /** 3 seconds instead of 1.5. */
    LONG_LIGHT(listOf(Cls.BASIC), 1, bit = 0x01),

    /** In half seconds: 3 or 6. In place of [LONG_LIGHT] on the MTG-B4000. */
    LIGHT_TIME(listOf(Cls.BASIC), 1),
    BUTTON_VIBRATION(listOf(Cls.BASIC), 9, bit = 0x01),

    /** From this hour the screen may go off when the watch is not worn. */
    SCREEN_OFF_HOUR(listOf(Cls.BASIC), 10),
    AUTO_LAP(listOf(Cls.WORKOUT), 0, bit = 0x01),
    AUTO_PAUSE(listOf(Cls.WORKOUT), 0, bit = 0x02),

    /** In 0.1 km, or 0.1 mile while [MILES] is on. */
    LAP_DISTANCE(listOf(Cls.WORKOUT), 1, bytes = 2),

    /** What stands below the lap time after a lap: 0 split time, 1 distance. */
    LAP_SCREEN(listOf(Cls.WORKOUT), 4),
    STEP_GOAL(listOf(Cls.GOALS), 0, bytes = 3),

    /** Goals for running in a month: in 0.1 km or mile like [LAP_DISTANCE], and in minutes. */
    MONTH_DISTANCE(listOf(Cls.GOALS), 5, bytes = 3),
    MONTH_TIME(listOf(Cls.GOALS), 8, bytes = 2),

    /** Which of the two the watch shows: 0 distance, 1 time. */
    MONTH_SHOWN(listOf(Cls.GOALS), 13),

    /** After so many minutes, 3, 5 or 10, the watch ends a connection on which nothing happens. */
    LINK_MINUTES(listOf(Cls.SBLE), 13),
    MILES(listOf(Cls.SENSOR), 3, bit = 0x02),
    TIDE_FEET(listOf(Cls.TIDE, TIDE_SETTING), 6, bit = 0x01),

    /** What the run screens show: three screens of three places each, numbers of items. */
    FACE_1(listOf(Cls.FACE), 0), FACE_2(listOf(Cls.FACE), 1), FACE_3(listOf(Cls.FACE), 2),
    FACE_4(listOf(Cls.FACE), 3), FACE_5(listOf(Cls.FACE), 4), FACE_6(listOf(Cls.FACE), 5),
    FACE_7(listOf(Cls.FACE), 6), FACE_8(listOf(Cls.FACE), 7), FACE_9(listOf(Cls.FACE), 8),

    /** Alerts during a run. 0 is off; minutes, and kcal or kJ as the watch shows. */
    TIME_1_ALERT(listOf(Cls.ALERTS), 0),
    TIME_1_AFTER(listOf(Cls.ALERTS), 1, bytes = 2),
    TIME_2_ALERT(listOf(Cls.ALERTS), 3),
    TIME_2_AFTER(listOf(Cls.ALERTS), 4, bytes = 2),
    CALORIES_ALERT(listOf(Cls.ALERTS), 6),
    CALORIES_AFTER(listOf(Cls.ALERTS), 7, bytes = 2),

    /** Whether the watch takes messages: 0 no, 1 yes, 2 not during a run. */
    MESSAGES(listOf(Cls.READINESS, MESSAGE_SETTINGS), 6, mask = 0x07),

    /** Where a line of Arabic begins: 1 right, 2 left. */
    ARABIC(listOf(Cls.READINESS, MESSAGE_SETTINGS), 1, mask = 0x03),

    /** Whose shape of a Chinese character is taken first, second...: 0 simplified, 1 traditional, 2 Japanese, 3 Korean. */
    CJK_1(listOf(Cls.READINESS, MESSAGE_SETTINGS), 2, mask = 0x03),
    CJK_2(listOf(Cls.READINESS, MESSAGE_SETTINGS), 3, mask = 0x03),
    CJK_3(listOf(Cls.READINESS, MESSAGE_SETTINGS), 4, mask = 0x03),
    CJK_4(listOf(Cls.READINESS, MESSAGE_SETTINGS), 5, mask = 0x03),

    /** For all alerts of the watch: 0 off, 1 those in the bits that follow, 2 on. */
    SOUND(listOf(Cls.SOUNDS), 0, mask = 0x03),
    VIBRATION(listOf(Cls.SOUNDS), 0, mask = 0x0C),
    SOUND_FOR(listOf(Cls.SOUNDS), 1, bytes = 2),
    VIBRATION_FOR(listOf(Cls.SOUNDS), 3, bytes = 2);

    /** Null if [payload] is too short. */
    fun get(payload: ByteArray): Int? {
        if (payload.size < at + bytes) return null
        if (bit != 0) return if ((payload[at].toInt() and bit != 0) != inverted) 1 else 0
        val n = (0 until bytes).sumOf { (payload[at + it].toInt() and mask) shl (8 * it) } shr mask.countTrailingZeroBits()
        if (this != MESSAGES) return n
        return if (n and MESSAGES_OFF != 0) 0 else if (n and MESSAGES_NOT_IN_RUNS != 0) 2 else 1
    }

    /** A copy of [payload] that holds [value]. */
    fun put(payload: ByteArray, value: Int): ByteArray {
        val new = payload.copyOf()
        if (bit != 0) {
            val set = (value != 0) != inverted
            new[at] = (if (set) new[at].toInt() or bit else new[at].toInt() and bit.inv()).toByte()
        } else {
            val n = (if (this == MESSAGES) MESSAGE_BITS[value] else value) shl mask.countTrailingZeroBits()
            repeat(bytes) { new[at + it] = ((new[at + it].toInt() and mask.inv()) or ((n shr (8 * it)) and mask)).toByte() }
        }
        return new
    }

    /** About the owner rather than the watch: the same on all watches. */
    val shared: Boolean get() = this in SHARED

    companion object {
        private val SHARED = setOf(HOUR_24, MILES, TIDE_FEET, STEP_GOAL, MONTH_DISTANCE, MONTH_TIME, ARABIC, CJK_1, CJK_2, CJK_3, CJK_4)

        private const val MESSAGES_OFF = 0x01
        private const val MESSAGES_NOT_IN_RUNS = 0x02

        /** For each value of [MESSAGES], as Casio's app writes it. */
        private val MESSAGE_BITS = listOf(0x07, 0x00, MESSAGES_NOT_IN_RUNS)

        /** In order of screen and place. */
        val FACES: List<Setting> = entries.filter { it.message == listOf(Cls.FACE) }
    }
}
