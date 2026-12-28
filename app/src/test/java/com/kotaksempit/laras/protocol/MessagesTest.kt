package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import kotlin.experimental.inv

class MessagesTest {
    private val limits = TextLimits(40, 40, 250)
    private val at = LocalDateTime.of(2026, 12, 25, 14, 5, 9)

    private fun ascii(s: String) = s.toByteArray().toHex()

    @Test fun whatTheWatchSaidOfItself() {
        assertEquals(limits, textLimits(hex("30 00 02 01 00 03 00 2F 28 00 28 00 28 00 FA 00")))
        assertEquals("an answer that is too short", limits, textLimits(hex("30 00")))
        assertEquals(438, pieceSize(hex("06 20 01 00 BA 01 00 00")))
        assertEquals("the least any connection has", 19, pieceSize(hex("06 20")))
    }

    @Test fun whenItTakesThem() {
        assertEquals(listOf(true, true, true), listOf("00", "01", "02").map { takesMessages(hex("3D $it 02 02")) })
        assertEquals(listOf(false, false, false, false), listOf("10", "11", "12", "20").map { takesMessages(hex("3D $it 02 02")) })
        assertNull("the answer to a read", takesMessages(hex("3D 30 00 02")))
        assertNull(takesMessages(hex("28 01")))
    }

    @Test fun aMessage() {
        val m = Message(MessageKind.Mail, at, "Mail", "Ann", "Hi")
        val expected = "04 03 02 01 00 01 06 " + ascii("20261225T140509") + " 04 00 " + ascii("Mail") + " 03 00 " + ascii("Ann") + " 00 00 02 00 " + ascii("Hi")
        assertEquals(expected, encodeMessage(0x01020304, m, popUp = true, limits).toHex())
        assertEquals("00", encodeMessage(1, m, popUp = false, limits).toHex().split(" ")[5])
    }

    @Test fun aRemovalSaysOnlyWhich() =
        assertEquals("04 03 02 01 02 00 00" + " 00".repeat(15 + 8), encodeRemoval(0x01020304).toHex())

    /** In bytes, and never in the middle of a letter. */
    @Test fun longTextsAreCut() {
        fun text(s: String): String {
            val b = encodeMessage(1, Message(MessageKind.Other, at, null, null, s), false, limits)
            return String(b, 30, (b[28].toInt() and 0xFF) or (b[29].toInt() shl 8))
        }
        assertEquals("a".repeat(250), text("a".repeat(300)))
        assertEquals("é".repeat(125), text("é".repeat(200)))
        assertEquals("a" + "日".repeat(83), text("a" + "日".repeat(100)))
        assertEquals("ab" + "😀".repeat(62), text("ab" + "😀".repeat(80)))
        assertEquals("", text(""))
    }

    /** Apps put marks around names that only tell which way to write; the watch would draw boxes. */
    @Test fun marksThatCannotBeSeenAreLeftOut() {
        val b = encodeMessage(1, Message(MessageKind.Other, at, null, "\u2068Ann\u2069\u200E", "a\r\nb\uFE0F"), false, limits)
        assertEquals("Ann", String(b, 26, 3))
        assertEquals(3, b[24].toInt())
        assertEquals("a\nb", String(b, b.size - 3, 3))
    }

    @Test fun writtenInvertedAndInPieces() {
        val m = ByteArray(45) { it.toByte() }
        val p = pieces(m, 19)
        assertEquals(listOf(19, 19, 7), p.map { it.size })
        assertEquals(m.toHex(), p.flatMap { it.toList() }.map { it.inv() }.toByteArray().toHex())
    }

    @Test fun neverInALog() = assertFalse(Message(MessageKind.Other, at, "Mail", "Ann", "Hi").toString().contains("Ann"))
}
