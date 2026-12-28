package com.kotaksempit.laras.data

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.kotaksempit.laras.GBX2
import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.data.PictureResult.Getting
import com.kotaksempit.laras.data.PictureResult.NoConnection
import com.kotaksempit.laras.data.PictureResult.Saved
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PicturePickTest {
    @get:Rule val folder = TemporaryFolder()
    private val fetched = mutableListOf<String>()
    private val said = mutableListOf<PictureResult?>()
    private var online: (large: Boolean) -> Boolean = { true }
    private val pictures by lazy {
        WatchPictures(File(folder.root, "pictures"), File(folder.root, "cache")) { address, file ->
            val large = "visual-sp" in address
            val what = (if (large) "large " else "small ") + address.substringAfter("assets/").substringBefore(".png").removeSuffix("_Seq1")
            fetched += what
            if (online(large)) Saved.also { file.writeText(what) } else NoConnection
        }
    }
    private val black = casioPictures(GBX_100).first { it.name == "GBX-100-1" }
    private val gray = casioPictures(GBX_100).first { it.name == "GBX-100-8" }

    private fun pick(picture: CasioPicture, wanted: () -> Boolean = { true }) {
        fetched.clear()
        said.clear()
        pictures.pick(picture, GBX, wanted) { said += it }
    }

    private fun shown() = pictures.shown(GBX)?.readText()

    @Test fun theFirstTimeItSaysSo() {
        pick(gray)
        assertEquals(listOf(Getting, null), said)
        assertEquals("large GBX-100-8", shown())
    }

    @Test fun quietWhenThePreviewIsThere() {
        pictures.preview(gray)
        pick(gray)
        assertEquals(emptyList<Any>(), said)
        assertEquals(listOf("large GBX-100-8"), fetched)
        assertEquals("large GBX-100-8", shown())
    }

    @Test fun nothingIsFetchedTwice() {
        pick(gray)
        pick(black)
        pick(gray)
        assertEquals(emptyList<Any>(), said)
        assertEquals(emptyList<Any>(), fetched)
        assertEquals("large GBX-100-8", shown())
        pick(gray)
        assertEquals(emptyList<Any>(), fetched)
    }

    @Test fun thePreviewDoesUntilTheLargeOneCanBeHad() {
        pictures.preview(gray)
        online = { false }
        pick(gray)
        assertEquals(emptyList<Any>(), said)
        assertEquals("GBX-100-8", pictures.chosen(GBX))
        assertEquals("small GBX-100-8", shown())
        online = { true }
        pick(gray)
        assertEquals("large GBX-100-8", shown())
    }

    @Test fun theOneBeforeStaysWithoutConnection() {
        pick(black)
        online = { false }
        pick(gray)
        assertEquals(listOf(Getting, NoConnection), said)
        assertEquals("GBX-100-1", pictures.chosen(GBX))
        assertEquals("large GBX-100-1", shown())
    }

    @Test fun anotherOneMayBeWantedMeanwhile() {
        pick(black)
        pick(gray) { false }
        assertEquals("GBX-100-1", pictures.chosen(GBX))
        assertEquals("large GBX-100-1", shown())
    }

    /** As the version before wrote it. */
    @Test fun aChoiceFromBeforeIsALargeOne() {
        val dir = File(folder.root, "pictures").apply { mkdirs() }
        File(dir, "GBX_100.choice").writeText("GBX-100-8")
        File(dir, "GBX_100.casio.webp").writeText("large one")
        pick(gray)
        assertEquals(emptyList<Any>(), fetched)
        assertEquals("large one", shown())
    }

    @Test fun samePictureForTwoWatchesAtOnce() = runTest {
        val fetches = PictureFetches(backgroundScope, pictures)
        fetches.choose(GBX, gray)
        fetches.choose(GBX2, gray)
        runCurrent()
        assertEquals("large GBX-100-8", shown())
        assertEquals("large GBX-100-8", pictures.shown(GBX2)?.readText())
        fetches.choose(GBX, black)
        fetches.choose(GBX2, null)
        runCurrent()
        assertEquals("large GBX-100-1", shown())
        assertEquals(OWN, pictures.chosen(GBX2))
    }

    @Test fun newsIsForTheWatchItIsAbout() = runTest {
        online = { false }
        val fetches = PictureFetches(backgroundScope, pictures)
        fetches.choose(GBX2, gray)
        runCurrent()
        assertEquals(mapOf(GBX2 to NoConnection), fetches.news.value)
        fetches.seen(GBX, NoConnection)
        fetches.seen(GBX2, Getting)
        assertEquals(mapOf(GBX2 to NoConnection), fetches.news.value)
        fetches.seen(GBX2, NoConnection)
        assertEquals(emptyMap<Any, Any>(), fetches.news.value)
    }

    @Test fun aNewWatchGetsTheFirstPicture() = runTest {
        val fetches = PictureFetches(backgroundScope, pictures)
        fetches.chooseFirst(GBX)
        runCurrent()
        assertEquals("GBX-100NS-1", pictures.chosen(GBX))
        assertEquals("large GBX-100NS-1", shown())
    }

    /** The owner's choice, 2026-12-25. */
    @Test fun firstPictureOfEachModel() =
        assertEquals(listOf("MTG-B4000B-1A", "GBX-100NS-1"), listOf(MTG_B4000, GBX_100).map { casioPictures(it).first().name })

    @Test fun theFirstPictureIsTriedAgainAfterNoConnection() = runTest {
        online = { false }
        val fetches = PictureFetches(backgroundScope, pictures)
        fetches.chooseFirst(GBX)
        runCurrent()
        assertEquals(null, shown())
        online = { true }
        fetches.chooseFirst(GBX)
        runCurrent()
        assertEquals("large GBX-100NS-1", shown())
    }

    @Test fun theFirstPictureNeverReplacesAChoice() = runTest {
        val fetches = PictureFetches(backgroundScope, pictures)
        fetches.choose(GBX, gray)
        fetches.chooseFirst(GBX) // the gray one is still on its way
        runCurrent()
        assertEquals("large GBX-100-8", shown())
        fetches.chooseFirst(GBX)
        pictures.remove(GBX2)
        fetches.chooseFirst(GBX2)
        runCurrent()
        assertEquals("large GBX-100-8", shown())
        assertEquals("the owner wants none", OWN, pictures.chosen(GBX2))
    }
}
