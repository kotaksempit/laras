package com.kotaksempit.laras.protocol

import java.util.regex.Pattern

/** Everything that differs between the supported watches, as data. See `docs/protocol/`. */
enum class WatchModel(
    val displayName: String,
    /** Short prefix for log lines. */
    val tag: String,
    /** Classes holding the alarms, in alarm order; 4 bytes per alarm. */
    val alarmClasses: List<Int>,
    /** Alarms the watch itself shows; there may be a slot more. */
    val alarms: Int,
    /** `1D` state written when a city becomes automatic. */
    val autoDstState: Int,
    /** `1D` state bit that marks a city as automatic. */
    val autoDstBit: Int,
    val writesCityNames: Boolean,
    /** Keeps its link up all day. Its `11` settings are only ever written back unchanged. */
    val alwaysConnected: Boolean,
    val bondAfterPairing: Boolean,
    val countsSteps: Boolean,
    val recordsRuns: Boolean,
    /** Timers that run one after another. */
    val timerSlots: Int,
    /** Draws the tide of a port we can send. */
    val showsTides: Boolean,
    /** Keeps a [Profile], and shares what is about its owner with the other watches. */
    val hasProfile: Boolean,
    /** Shows the notifications of the phone. */
    val showsMessages: Boolean,
    /** Those of its settings that we know. */
    val settings: Set<Setting>,
    /** How its battery level is to be read; null if it does not say anything useful. */
    val battery: BatteryScale?,
    /** Power from light, as a day's average, that keeps it charged. Null if it keeps no [StatusLog]. */
    val enoughLight: Double?,
    /** Those that can be put right from here. */
    val hands: List<Hand>,
    /** Two dials that can change places. */
    val hasTwoDials: Boolean,
) {
    MTG_B4000(
        displayName = "MTG-B4000", tag = "mtg", alarmClasses = listOf(Cls.ALARM), alarms = 1,
        autoDstState = 0x06, autoDstBit = 0x04,
        writesCityNames = false, alwaysConnected = false, bondAfterPairing = false, countsSteps = false, recordsRuns = false, timerSlots = 1, showsTides = false, hasProfile = false, showsMessages = false,
        settings = setOf(Setting.BUTTON_SOUND, Setting.LIGHT_TIME, Setting.LINK_MINUTES), battery = BatteryScale(five = 20, four = 19, three = 18, two = 17, low = 15, valid = 12..20, except = 16), enoughLight = 1.8, hands = Hand.entries, hasTwoDials = true,
    ),
    GBX_100(
        displayName = "GBX-100", tag = "gbx", alarmClasses = listOf(Cls.ALARM, Cls.ALARM_2_5), alarms = 4,
        autoDstState = 0x02, autoDstBit = 0x02,
        writesCityNames = true, alwaysConnected = true, bondAfterPairing = true, countsSteps = true, recordsRuns = true, timerSlots = TIMER_SLOTS, showsTides = true, hasProfile = true, showsMessages = true,
        settings = Setting.entries.toSet() - setOf(Setting.LIGHT_TIME, Setting.LINK_MINUTES), battery = null, enoughLight = null, hands = emptyList(), hasTwoDials = false,
    );

    /** Matches the name the watch advertises. */
    val namePattern: Pattern = Pattern.compile("CASIO ${Pattern.quote(displayName)}.*", Pattern.CASE_INSENSITIVE)

    companion object {
        /** The model advertising as [name], or null if it is not a supported watch. */
        fun fromName(name: String?): WatchModel? = name?.let { n -> entries.find { it.namePattern.matcher(n).matches() } }
    }
}
