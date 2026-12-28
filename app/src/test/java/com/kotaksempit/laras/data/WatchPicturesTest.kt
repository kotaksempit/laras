package com.kotaksempit.laras.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchPicturesTest {
    private val clear = 0x00FFFFFF
    private val black = 0xFF shl 24

    /** `#` is watch, `.` is transparent. */
    private fun picture(vararg rows: String) = rows.joinToString("").map { if (it == '#') black else clear }.toIntArray() to rows[0].length

    @Test fun cutsAwayTheEmptyEdges() {
        val (pixels, width) = picture(
            "......",
            "..##..",
            "..###.",
            "......",
        )
        assertEquals(Cut(2, 1, 3, 2), watchCut(pixels, width))
    }

    @Test fun aBackgroundThatIsNotTransparentIsRefused() {
        val (full, width) = picture("####", "####", "####")
        assertNull(watchCut(full, width))
        val almost = IntArray(100) { if (it < 4) clear else black }
        assertNull("a few clear pixels are not a background", watchCut(almost, 10))
    }

    @Test fun anEmptyPictureIsRefused() = assertNull(watchCut(IntArray(12) { clear }, 4))

    @Test fun faintDustIsNotWatch() {
        val pixels = IntArray(25) { clear }
        pixels[0] = 5 shl 24
        pixels[12] = black
        assertEquals(Cut(2, 2, 1, 1), watchCut(pixels, 5))
    }

    private fun bytes(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    /** By what is in the file: its name may say something else, as with pictures from casio.com. */
    @Test fun knowsPicturesThatCanBeTransparent() {
        assertEquals(true, isCutOutType(bytes("\u0089PNG\r\n\u001a\n....")))
        assertEquals(true, isCutOutType(bytes("RIFF....WEBPVP8X")))
        assertEquals(true, isCutOutType(bytes("\u0000\u0000\u0000 ftypavif\u0000\u0000\u0000\u0000avifmif1")))
        assertEquals(true, isCutOutType(bytes("\u0000\u0000\u0000 ftypmif1\u0000\u0000\u0000\u0000mif1avif")))
        assertEquals(false, isCutOutType(bytes("\u00ff\u00d8\u00ff\u00e0..JFIF")))
        assertEquals(false, isCutOutType(bytes("GIF89a")))
        assertEquals(false, isCutOutType(ByteArray(0)))
    }

    /** Older Androids read an AVIF without its transparency, so that one gets words of its own. */
    @Test fun knowsAnAvifFromTheOthers() {
        assertEquals(true, isAvif(bytes("\u0000\u0000\u0000 ftypavif\u0000\u0000\u0000\u0000avifmif1")))
        assertEquals(false, isAvif(bytes("\u0089PNG\r\n\u001a\n....")))
        assertEquals(false, isAvif(bytes("RIFF....WEBPVP8X")))
    }
}
