package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.WatchModel
import java.io.IOException
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CasioPicturesTest {
    /** The site has each picture in several sizes; the large one is as wide as the main page needs. */
    @Test fun asksForTheLargeSize() {
        val large = "https://www.casio.com/a/GBX-100NS-1_Seq1.png.transform/main-visual-sp/image.png"
        assertEquals(large, largePicture("https://www.casio.com/a/GBX-100NS-1_Seq1.png.transform/main-visual-pc/image.png"))
        assertEquals(large, largePicture("https://www.casio.com/a/GBX-100NS-1_Seq1.png"))
    }

    @Test fun previewsAreTheSmallSize() = assertEquals(
        "https://www.casio.com/a/GBX-100-8.png.transform/main-visual-pc/image.png", smallPicture("https://www.casio.com/a/GBX-100-8.png"),
    )

    @Test fun theKnownOnesAreAtCasio() {
        assertEquals(13, casioPictures(WatchModel.GBX_100).size)
        assertEquals(5, casioPictures(WatchModel.MTG_B4000).size)
        WatchModel.entries.forEach { model ->
            val pictures = casioPictures(model)
            assertEquals("each once", pictures.size, pictures.map { it.look }.toSet().size)
            assertEquals("each once", pictures.size, pictures.map { it.address }.toSet().size)
            pictures.forEach {
                assertTrue(it.name, it.name.startsWith(model.displayName))
                assertTrue(it.name, it.address.startsWith("https://www.casio.com/") && Regex("/${it.name}(_Seq1)?\\.png$") in it.address)
                assertTrue(it.name, "/${it.name}/assets/" in it.address || "/${it.name.lowercase()}/assets/" in it.address)
            }
        }
    }

    /** Answers one request with [status] and [body]. */
    private fun served(status: String, body: ByteArray, use: (URL) -> Unit) = ServerSocket(0).use { server ->
        thread {
            server.accept().use { s ->
                val lines = s.getInputStream().bufferedReader()
                while (!lines.readLine().isNullOrEmpty()) Unit
                runCatching {
                    s.getOutputStream().apply {
                        write("HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body)
                        flush()
                    }
                }
            }
        }
        use(URL("http://127.0.0.1:${server.localPort}/x.png"))
    }

    @Test fun downloads() = served("200 OK", ByteArray(5000) { it.toByte() }) {
        assertArrayEquals(ByteArray(5000) { i -> i.toByte() }, download(it, most = 5000))
    }

    @Test fun nothingWhenThePictureIsGone() = served("404 Not Found", ByteArray(10)) { assertNull(download(it, most = 5000)) }

    @Test fun nothingWhenItIsTooLarge() = served("200 OK", ByteArray(5001)) { assertNull(download(it, most = 5000)) }

    @Test fun saysWhenThereIsNoConnection() {
        val port = ServerSocket(0).use { it.localPort }
        assertThrows(IOException::class.java) { download(URL("http://127.0.0.1:$port/x.png"), most = 10) }
    }
}
