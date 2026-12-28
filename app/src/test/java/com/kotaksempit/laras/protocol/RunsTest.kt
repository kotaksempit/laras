package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** A block recorded from the owner's watch on 2026-12-23. */
fun recorded(name: String): ByteArray =
    object {}.javaClass.getResource("/runs/$name.hex")!!.readText().trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class RunsTest {
    private fun s(n: Long) = Duration.ofSeconds(n)

    /** The second run's header with some bytes replaced. */
    private fun header(at: Int, bytes: String) = recorded("run2-header").also { hex(bytes).copyInto(it, at) }

    @Test fun commands() {
        assertEquals(RunCommand.Start, runCommand(hex("48 00")))
        assertEquals(RunCommand.Stop, runCommand(hex("48 01")))
        assertEquals(RunCommand.Resume, runCommand(hex("48 06")))
        assertEquals(RunCommand.Pause, runCommand(hex("48 07")))
        for (other in listOf("48 03", "48", "47 00")) assertNull(other, runCommand(hex(other)))
    }

    @Test fun conditionTellsWhetherThereAreRuns() {
        assertEquals(true, holdsRuns(hex("28 06 21 00 00 BA 01 01 00")))
        assertEquals(false, holdsRuns(hex("28 06 20 01 00 BA 01 00 00")))
        assertNull(holdsRuns(hex("28 06 20")))
        assertNull(holdsRuns(hex("3D 06 21 00 00 BA 01 01 00")))
    }

    @Test fun readiness() {
        assertEquals(true, readyForTransfer(hex("3D 01 02 02")))
        assertEquals(false, readyForTransfer(hex("3D 11 02 02")))
        assertNull(readyForTransfer(hex("3D 30 00 02")))
        assertNull(readyForTransfer(hex("3D")))
    }

    @Test fun answers() {
        assertArrayEquals(hex("48 04 00 C8 00 14 0A 00 00 34 01 40 01 01 00 DC 05"), runNoLocation())
        assertArrayEquals(hex("48 03 00 C8 00 14 0A 00 00 34 01 40 01 01 00 DC 05"), runReady())
        assertArrayEquals(hex("48 05 00 C8 00 14 0A 2C 01 34 01 40 01 01 00 DC 05"), runDistance(300))
        assertThrows(IllegalArgumentException::class.java) { runDistance(0) }
        assertThrows(IllegalArgumentException::class.java) { runDistance(65_536) }
    }

    @Test fun list() {
        val block = ByteArray(256) { -1 }
        block[0] = 0b1111_1010.toByte() // slots 0 and 2
        block[12] = 0b1111_0111.toByte() // slot 99
        block[138] = 0b1111_1110.toByte() // slot 0 collected
        val list = parseRunList(block)
        assertEquals(listOf(0, 2, 99), list.used)
        assertEquals(listOf(0), list.collected)
    }

    @Test fun firstRun() {
        val h = parseRunHeader(recorded("run1-header"))
        assertEquals(Instant.parse("2026-12-23T04:03:13Z"), h.start)
        assertEquals(s(60), h.duration)
        assertEquals(76, h.cadence)
        assertNull(h.distanceKm)
        assertNull(h.pace)
        assertNull(h.kcal)
        assertEquals(30, parseSamples(parseRunBlock(recorded("run1-log")).data).size)
    }

    @Test fun secondRun() {
        val h = parseRunHeader(recorded("run2-header"))
        assertEquals(Instant.parse("2026-12-23T04:21:12Z"), h.start)
        assertEquals(Instant.parse("2026-12-23T04:24:35Z"), h.end)
        assertEquals(0.1086, h.distanceKm!!, 0.0001)
        assertEquals(s(180), h.duration)
        assertEquals(s(27 * 60 + 37), h.pace)
        assertEquals(4, h.kcal)
        assertEquals(84, h.cadence)
        assertEquals(BlockRef(0x47C000, 623), h.log)
        assertEquals(BlockRef(0x47D000, 19), h.laps)
    }

    @Test fun pauseIsAGap() {
        val block = parseRunBlock(recorded("run2-log"))
        assertNull(block.next)
        val samples = parseSamples(block.data)
        assertEquals(89, samples.size)
        assertEquals(RunSample(s(2), null, 0), samples[0])
        assertEquals(RunSample(s(78), s(13 * 60 + 56), 0x60), samples[38])
        // Paused for about 24 s: lines are normally 2 s apart.
        assertEquals(listOf(26L), samples.zipWithNext { a, b -> (b.at - a.at).seconds }.filter { it > 2 })
    }

    @Test fun lap() {
        val lap = parseLaps(parseRunBlock(recorded("run2-laps")).data).single()
        assertEquals(0.1086, lap.km, 0.0001)
        assertEquals(RunLap(lap.km, s(180), s(27 * 60 + 37), 4, 84), lap)
    }

    @Test fun runOverMidnight() {
        val h = parseRunHeader(header(149, "26 20 12 31 23 58 00 27 20 01 01 00 04 10"))
        assertEquals(Instant.parse("2026-12-31T23:58:00Z"), h.start)
        assertEquals(Instant.parse("2027-01-01T00:04:10Z"), h.end)
    }

    @Test fun badDatesRefused() {
        for (date in listOf("26 20 13 01 00 00 00", "26 20 02 30 00 00 00", "2F 20 01 01 00 00 00", "FF FF FF FF FF FF FF")) {
            assertThrows(date, IllegalArgumentException::class.java) { parseRunHeader(header(149, date)) }
        }
    }

    @Test fun endBeforeStartRefused() {
        assertThrows(IllegalArgumentException::class.java) { parseRunHeader(header(156, "26 20 12 23 04 21 11")) }
    }

    @Test fun unsoundDistanceIsLeftOut() {
        assertNull(parseRunHeader(header(171, "00 00 C0 7F")).distanceKm) // not a number
        assertNull(parseRunHeader(header(171, "00 00 80 BF")).distanceKm) // -1
    }

    @Test fun emptyRunHasNoBlocks() {
        val h = parseRunHeader(header(132, "00 00 00 00"))
        assertNull(h.log)
    }

    @Test fun blockSizeMustFit() {
        val block = recorded("run2-log").also { it[1] = -1; it[2] = -1 }
        assertThrows(IllegalArgumentException::class.java) { parseRunBlock(block) }
    }

    @Test fun nextBlock() {
        val block = recorded("run2-log").also { hex("00 E0 47 00").copyInto(it, 6) }
        assertEquals(0x47E000, parseRunBlock(block).next)
    }
}
