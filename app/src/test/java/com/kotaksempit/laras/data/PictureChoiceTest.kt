package com.kotaksempit.laras.data

import com.kotaksempit.laras.MTG
import com.kotaksempit.laras.GBX
import com.kotaksempit.laras.protocol.WatchModel.GBX_100
import com.kotaksempit.laras.protocol.WatchModel.MTG_B4000
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PictureChoiceTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { File(folder.root, "pictures") }
    private val pictures by lazy { WatchPictures(dir, File(folder.root, "previews")) }

    private fun shown() = pictures.shown(GBX)?.readText()

    @Test fun nothingAtFirst() {
        assertNull(pictures.chosen(GBX))
        assertNull(shown())
    }

    /** Pictures from before there was a choice. */
    @Test fun aPictureThatWasThereBeforeIsTheOwn() {
        dir.mkdirs()
        File(dir, "GBX_100.webp").writeText("mine")
        assertEquals(OWN, pictures.chosen(GBX))
        assertEquals("mine", shown())
    }

    @Test fun theOwnPictureIsKeptWhileAnotherIsUsed() {
        pictures.useOwn(GBX) { it.writeText("mine") }
        pictures.useCasio(GBX, "GBX-100-8") { it.writeText("gray") }
        assertEquals("GBX-100-8", pictures.chosen(GBX))
        assertEquals("gray", shown())
        pictures.useOwn(GBX)
        assertEquals("mine", shown())
        assertNull("the other watch has its own", pictures.shown(MTG))
    }

    @Test fun withoutAnOwnPictureTheLastPlaceShowsNone() {
        pictures.useCasio(GBX, "GBX-100-8") { it.writeText("gray") }
        pictures.useOwn(GBX)
        assertEquals(OWN, pictures.chosen(GBX))
        assertNull(shown())
    }

    @Test fun removingTakesTheOwnOnly() {
        pictures.useOwn(GBX) { it.writeText("mine") }
        pictures.remove(GBX)
        assertEquals(OWN, pictures.chosen(GBX))
        assertNull(shown())
    }

    @Test fun aPictureThatCouldNotBeWrittenChangesNothing() {
        pictures.useCasio(GBX, "GBX-100-8") { it.writeText("gray") }
        runCatching { pictures.useCasio(GBX, "GBX-100-1") { error("full") } }
        assertEquals("GBX-100-8", pictures.chosen(GBX))
        assertEquals("gray", shown())
    }

    @Test fun opensAtTheChosenOne() {
        val all = casioPictures(GBX_100)
        assertEquals(0, placeOf(null, all))
        assertEquals(2, placeOf("GBX-100-8", all))
        assertEquals("own ones are last", all.size, placeOf(OWN, all))
        assertEquals("no longer in the app", 0, placeOf("GBX-100-X", all))
    }
}
