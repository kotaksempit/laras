package com.kotaksempit.laras.protocol

import java.util.UUID

private fun casio(short: String): UUID = UUID.fromString("$short-b012-49a8-b1f8-394fb2032b0f")

object CasioUuid {
    val SERVICE: UUID = casio("26eb000d")
    val READ_REQUEST: UUID = casio("26eb002c")
    val ALL_FEATURES: UUID = casio("26eb002d")
    /** Bulk transfers: requests and replies, then the data itself. */
    val BULK_REQUEST: UUID = casio("26eb0023")
    val BULK_DATA: UUID = casio("26eb0024")
    /** Notifications of the phone. */
    val MESSAGES: UUID = casio("26eb0030")
    val CCC: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

/** Class bytes for the all-features characteristic (protocol §1.3). */
object Cls {
    const val LINK_LOSS = 0x00
    const val CURRENT_TIME = 0x09
    /** The watch is looking for the phone; sent unasked. */
    const val FIND = 0x0A
    const val BLE_FEATURES = 0x10
    const val SBLE = 0x11
    /** Time format, sounds, light and more. */
    const val BASIC = 0x13
    const val ALARM = 0x15
    const val ALARM_2_5 = 0x16
    const val TIMER = 0x18
    /** Moves the hands to put them right. */
    const val HANDS = 0x1A
    const val DST_STATE = 0x1D
    const val DST_SETTING = 0x1E
    const val CITY_NAME = 0x1F
    const val DST_TXN = 0x21
    const val APP_INFO = 0x22
    const val WATCH_NAME = 0x23
    const val LOCATION_RADIO = 0x24
    /** Repeats and times; the names are in [TIMER_NAME]. */
    const val TIMERS = 0x2A
    const val TIMER_NAME = 0x44
    /** Which tide the watch shows, and the owner's own points. */
    const val TIDE = 0x2E
    const val SENSOR = 0x2F
    /** What the run screens show. */
    const val FACE = 0x3E
    /** Calories and times to be told about during a run. */
    const val ALERTS = 0x3F
    /** Auto lap and auto pause. */
    const val WORKOUT = 0x40
    const val GOALS = 0x43
    /** Which alerts beep and which vibrate. */
    const val SOUNDS = 0x42

    /** About the wearer: never log or store it. */
    const val PROFILE = 0x45
    const val SDM = 0x47
    /** Battery, temperature and whether there are runs; also sent unasked. */
    const val CONDITION = 0x28

    /** Whether the watch is ready for transfers and messages, and its settings for messages; also sent unasked. */
    const val READINESS = 0x3D
    const val RUN = 0x48
    const val CONN_CHECK = 0x49
    const val ERROR = 0xFF
}

/** Asks [Cls.READINESS] for its settings. */
const val MESSAGE_SETTINGS = 0x30

/** Written in its place, to tell what is changed: the script, or [Setting.MESSAGES]. */
const val CHANGE_SCRIPT = 0x31
const val CHANGE_MESSAGES = 0x32

/** Messages the watch also sends by itself. */
val UNASKED: Set<Int> = setOf(Cls.RUN, Cls.CONDITION, Cls.READINESS, Cls.FIND)

/** Of those, the ones that never answer a read. */
val ONLY_UNASKED: Set<Int> = setOf(Cls.RUN, Cls.FIND)

/** Connection reasons, BLE features payload[7] (protocol §2). */
object Reason {
    const val PAIRING = 0
    const val BUTTON = 1
    const val FIND_PHONE = 2
    const val AUTO = 3
    const val GET_TIME = 4

    // Always-connected models.
    const val PAIRING_ALWAYS = 9
    const val RECONNECT_ALWAYS = 10
    const val FIND_PHONE_ALWAYS = 11
    const val GET_TIME_ALWAYS = 12
}

/** Longest value the watch accepts in one write, class byte included. */
const val MAX_WRITE = 20
