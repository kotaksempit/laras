package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingTest {
    private val gbx = WatchModel.GBX_100.settings
    private val basic = hex("06 00 00 00 00 00 00 00 00 01 02")
    private val run = hex("0D 0A 00 F7 00")
    private val goals = hex("10 27 00 00 00 E8 03 00 58 02 00 00 00 00")
    private val sensor = hex("0C 04 00 14 00")
    private val tide = hex("02 04 B6 07 C2 30 00")
    private val face = hex("00 01 02 03 04 05 07 00 09")
    private val messages = hex("30 00 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00")
    private val sounds = hex("02 FF 1F FF 1F")
    private val alerts = hex("00 3C 00 00 1E 00 02 64 00 00 64 00")

    private fun payload(s: Setting) = when (s.message.first()) {
        0x13 -> basic
        0x40 -> run
        0x43 -> goals
        0x2F -> sensor
        0x3E -> face
        0x3F -> alerts
        0x3D -> messages
        0x42 -> sounds
        else -> tide
    }

    @Test fun readsWhatTheWatchHeld() = assertEquals(
        mapOf(
            Setting.HOUR_24 to 0, Setting.BUTTON_SOUND to 0, Setting.AUTO_LIGHT to 0, Setting.LONG_LIGHT to 0,
            Setting.BUTTON_VIBRATION to 1, Setting.SCREEN_OFF_HOUR to 2, Setting.AUTO_LAP to 1, Setting.AUTO_PAUSE to 0,
            Setting.LAP_DISTANCE to 10, Setting.STEP_GOAL to 10_000, Setting.MILES to 0, Setting.TIDE_FEET to 0,
            Setting.TIME_1_ALERT to 0, Setting.TIME_1_AFTER to 60, Setting.TIME_2_ALERT to 0, Setting.TIME_2_AFTER to 30,
            Setting.CALORIES_ALERT to 2, Setting.CALORIES_AFTER to 100, Setting.LAP_SCREEN to 0,
            Setting.MONTH_DISTANCE to 1000, Setting.MONTH_TIME to 600, Setting.MONTH_SHOWN to 0,
            Setting.MESSAGES to 1, Setting.ARABIC to 0,
            Setting.CJK_1 to 2, Setting.CJK_2 to 1, Setting.CJK_3 to 0, Setting.CJK_4 to 3,
            Setting.SOUND to 2, Setting.VIBRATION to 0, Setting.SOUND_FOR to 0x1FFF, Setting.VIBRATION_FOR to 0x1FFF,
        ) + Setting.FACES.zip(listOf(0, 1, 2, 3, 4, 5, 7, 0, 9)),
        gbx.associateWith { it.get(payload(it)) },
    )

    @Test fun writesOnlyItsOwnBits() {
        val changed = mapOf(
            Setting.HOUR_24 to (1 to "07 00 00 00 00 00 00 00 00 01 02"),
            Setting.BUTTON_SOUND to (1 to "04 00 00 00 00 00 00 00 00 01 02"),
            Setting.AUTO_LIGHT to (1 to "02 00 00 00 00 00 00 00 00 01 02"),
            Setting.LONG_LIGHT to (1 to "06 01 00 00 00 00 00 00 00 01 02"),
            Setting.BUTTON_VIBRATION to (0 to "06 00 00 00 00 00 00 00 00 00 02"),
            Setting.SCREEN_OFF_HOUR to (23 to "06 00 00 00 00 00 00 00 00 01 17"),
            Setting.AUTO_LAP to (0 to "0C 0A 00 F7 00"),
            Setting.AUTO_PAUSE to (1 to "0F 0A 00 F7 00"),
            Setting.LAP_DISTANCE to (300 to "0D 2C 01 F7 00"),
            Setting.STEP_GOAL to (50_000 to "50 C3 00 00 00 E8 03 00 58 02 00 00 00 00"),
            Setting.LAP_SCREEN to (1 to "0D 0A 00 F7 01"),
            Setting.MONTH_DISTANCE to (5000 to "10 27 00 00 00 88 13 00 58 02 00 00 00 00"),
            Setting.MONTH_TIME to (6000 to "10 27 00 00 00 E8 03 00 70 17 00 00 00 00"),
            Setting.MONTH_SHOWN to (1 to "10 27 00 00 00 E8 03 00 58 02 00 00 00 01"),
            Setting.MILES to (1 to "0C 04 00 16 00"),
            Setting.MESSAGES to (0 to "30 00 02 01 00 03 07 2F 28 00 28 00 28 00 FA 00"),
            Setting.ARABIC to (2 to "30 02 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00"),
            Setting.CJK_1 to (3 to "30 00 03 01 00 03 00 2F 28 00 28 00 28 00 FA 00"),
            Setting.CJK_2 to (0 to "30 00 02 00 00 03 00 2F 28 00 28 00 28 00 FA 00"),
            Setting.CJK_3 to (1 to "30 00 02 01 01 03 00 2F 28 00 28 00 28 00 FA 00"),
            Setting.CJK_4 to (2 to "30 00 02 01 00 02 00 2F 28 00 28 00 28 00 FA 00"),
            Setting.SOUND to (1 to "01 FF 1F FF 1F"),
            Setting.VIBRATION to (2 to "0A FF 1F FF 1F"),
            Setting.SOUND_FOR to (0x0601 to "02 01 06 FF 1F"),
            Setting.VIBRATION_FOR to (3 to "02 FF 1F 03 00"),
            Setting.TIDE_FEET to (1 to "02 04 B6 07 C2 30 01"),
            Setting.TIME_1_ALERT to (1 to "01 3C 00 00 1E 00 02 64 00 00 64 00"),
            Setting.TIME_1_AFTER to (120 to "00 78 00 00 1E 00 02 64 00 00 64 00"),
            Setting.TIME_2_ALERT to (2 to "00 3C 00 02 1E 00 02 64 00 00 64 00"),
            Setting.TIME_2_AFTER to (5 to "00 3C 00 00 05 00 02 64 00 00 64 00"),
            Setting.CALORIES_ALERT to (0 to "00 3C 00 00 1E 00 00 64 00 00 64 00"),
            Setting.CALORIES_AFTER to (1000 to "00 3C 00 00 1E 00 02 E8 03 00 64 00"),
        ) + Setting.FACES.mapIndexed { i, s -> s to (11 to face.copyOf().also { it[i] = 11 }.toHex()) }
        assertEquals(gbx, changed.keys)
        changed.forEach { (s, c) ->
            val before = payload(s).toHex()
            val new = s.put(payload(s), c.first)
            assertEquals(s.name, c.second, new.toHex())
            assertEquals(s.name, c.first, s.get(new))
            assertEquals(s.name, before, payload(s).toHex())
        }
    }

    @Test fun whetherMessagesAreTaken() {
        val bits = mapOf(0x00 to 1, 0x01 to 0, 0x02 to 2, 0x03 to 0, 0x07 to 0, 0x06 to 2)
        fun held(b: Int) = messages.copyOf().also { it[6] = b.toByte() }
        assertEquals(bits, bits.mapValues { (b, _) -> Setting.MESSAGES.get(held(b)) })
        assertEquals("00", Setting.MESSAGES.put(held(7), 1).toHex().split(" ")[6])
        assertEquals("02", Setting.MESSAGES.put(held(7), 2).toHex().split(" ")[6])
    }

    @Test fun shortPayloadIsNotUnderstood() = Setting.entries.forEach { assertEquals(it.name, null, it.get(ByteArray(0))) }

    @Test fun messagesAreReadWithTheirArguments() {
        assertEquals(listOf(0x2E, 2), Setting.TIDE_FEET.message)
        assertEquals(listOf(0x13), Setting.HOUR_24.message)
    }

    /** Written by Casio's app and answered by the owner's MTG-B4000 on 2026-12-25. */
    @Test fun settingsOfTheMtg() {
        val basic = hex("00 06 00 00 00 00 00 00 00 00 00")
        assertEquals("02 06 00 00 00 00 00 00 00 00 00", Setting.BUTTON_SOUND.put(basic, 0).toHex())
        assertEquals("00 03 00 00 00 00 00 00 00 00 00", Setting.LIGHT_TIME.put(basic, 3).toHex())
        assertEquals(6, Setting.LIGHT_TIME.get(basic))
        val link = hex("0F 0F 0F 06 00 50 00 04 00 01 00 00 1E 05")
        assertEquals(5, Setting.LINK_MINUTES.get(link))
        assertEquals("0F 0F 0F 06 00 50 00 04 00 01 00 00 1E 0A", Setting.LINK_MINUTES.put(link, 10).toHex())
        assertEquals(setOf(Setting.BUTTON_SOUND, Setting.LIGHT_TIME, Setting.LINK_MINUTES), WatchModel.MTG_B4000.settings)
    }

    @Test fun everySettingBelongsToAWatch() = assertEquals(Setting.entries.toSet(), WatchModel.entries.flatMap { it.settings }.toSet())
}
