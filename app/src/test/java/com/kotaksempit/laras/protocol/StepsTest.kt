package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import kotlin.experimental.inv

/** Inverts readable bytes into what the watch sends. */
private fun raw(readable: String): ByteArray = hex(readable).map { it.inv() }.toByteArray()

class StepsTest {
    private val now = Instant.parse("2026-12-22T11:41:12Z")

    private fun at(time: String) = Instant.parse(time).epochSecond / 3600

    /** The recorded record with other parts swapped in; the length field is worked out unless given. */
    private fun record(
        blocks: String = "",
        date: String = "1A 0C 16 0B 29",
        total: String = "94 01 00 00",
        calories: String = "0D 00",
        profile: String = "00 00 00 00",
        flag: String = "00",
        length: Int? = null,
    ): ByteArray {
        val body = hex("$date $total $calories $profile $flag $blocks".trim())
        val n = length ?: body.size
        return byteArrayOf(n.toByte(), (n shr 8).toByte()).plus(body).map { it.inv() }.toByteArray()
    }

    @Test fun recordedTransfer() {
        val r = parseSteps(raw("10 00 1A 0C 16 0B 29 94 01 00 00 0D 00 00 00 00 00 00"), now)
        assertEquals(StepRecord(Instant.parse("2026-12-22T11:41:00Z"), 404, 13, emptyMap(), emptyMap()), r)
    }

    @Test fun hoursRunBackwardsFromTheHourBefore() {
        val r = parseSteps(record("04 06 00 64 00 FE FF 2C 01"), now)
        assertEquals(mapOf(at("2026-12-22T10:00:00Z") to 100, at("2026-12-22T08:00:00Z") to 300), r.hours)
    }

    @Test fun secondBlockContinues() {
        val r = parseSteps(record("04 02 00 64 00 04 02 00 C8 00 05 02 00 07 00"), now)
        assertEquals(mapOf(at("2026-12-22T10:00:00Z") to 100, at("2026-12-22T09:00:00Z") to 200), r.hours)
        assertEquals(mapOf(at("2026-12-22T10:00:00Z") to 7), r.hourCalories)
    }

    @Test fun unknownBlockSkipped() {
        val r = parseSteps(record("07 03 00 01 02 03 04 02 00 64 00"), now)
        assertEquals(mapOf(at("2026-12-22T10:00:00Z") to 100), r.hours)
        assertEquals("block 7, 3 bytes", r.unread)
    }

    @Test fun noneTotals() {
        val r = parseSteps(record(total = "FE FF FF FF", calories = "FE FF"), now)
        assertEquals(null, r.total)
        assertEquals(null, r.calories)
    }

    @Test fun flagOneMeansNoHistory() {
        val r = parseSteps(record("04 02 00 64 00", flag = "01"), now)
        assertEquals(emptyMap<Long, Int>(), r.hours)
        assertEquals("flag 1, 5 bytes", r.unread)
        assertEquals(null, parseSteps(record(flag = "01"), now).unread)
    }

    @Test fun rejects() {
        val bad = mapOf(
            "17 bytes" to record().copyOf(17),
            "length field" to record(length = 17),
            "month 13" to record(date = "1A 0D 16 0B 29"),
            "25 h away" to record(date = "1A 0C 15 0A 29"),
            "block past the end" to record("04 04 00 64 00"),
            "odd block" to record("04 03 00 64 00 01"),
            "stray bytes" to record("04 02 00 64 00 04 02"),
            "hour of 20001" to record("04 02 00 21 4E"),
            "total of 200001" to record(total = "41 0D 03 00"),
            "negative total" to record(total = "00 00 00 F0"),
        )
        bad.forEach { (name, bytes) ->
            assertThrows(name, IllegalArgumentException::class.java) { parseSteps(bytes, now) }
        }
    }

    @Test fun acceptsTheLimits() {
        val r = parseSteps(record("04 02 00 20 4E", total = "40 0D 03 00"), now)
        assertEquals(200_000, r.total)
        assertEquals(listOf(20_000), r.hours.values.toList())
    }

    @Test fun errorsDoNotShowBytes() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            parseSteps(record(profile = "C7 07 0D 09", date = "1A 0D 16 0B 29"), now)
        }
        val shown = generateSequence<Throwable>(e) { it.cause }.joinToString { it.toString() }
        listOf("C7", "199", "-57", "13").forEach { assertFalse(shown, shown.contains(it, ignoreCase = true)) }
    }
}
