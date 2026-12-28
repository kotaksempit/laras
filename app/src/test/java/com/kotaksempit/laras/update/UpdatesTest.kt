package com.kotaksempit.laras.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

private fun json(version: String) = """{"tag_name":"v$version","body":"New.","assets":[{"name":"Laras-$version.apk","size":100,
    "digest":"sha256:${"ab".repeat(32)}","browser_download_url":"https://github.com/kotaksempit/laras/releases/download/v$version/Laras-$version.apk"}]}"""

private class FakePhone : UpdatePhone {
    var answer: String? = json("0.2.0")
    var asked = 0
    var allowed = true
    var settingsOpened = 0
    override var recording = false
    override var visible = true
    var loads = ArrayList<CompletableDeferred<Unit>>()
    var installs = ArrayList<CompletableDeferred<Installed>>()
    var cleaned = 0
    override var next = 0L
    override var refused: String? = null

    override suspend fun latest(): String {
        asked++
        return answer ?: throw IOException("offline")
    }
    override suspend fun load(release: Release, onBytes: (Long) -> Unit): File {
        onBytes(40)
        CompletableDeferred<Unit>().also { loads += it }.await()
        return File("laras.apk")
    }
    override suspend fun install(file: File) = CompletableDeferred<Installed>().also { installs += it }.await()
    override fun clean() { cleaned++ }
    override fun mayInstall() = allowed
    override fun askToInstall() { settingsOpened++ }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesTest {
    private val phone = FakePhone()
    private var now = 100 * DAY

    private fun updates(body: suspend TestScope.(Updates) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        body(Updates(1_000, phone, backgroundScope) { now })
    }

    private val Updates.release get() = (state.value as? UpdateState.Of)?.release?.version

    @Test fun aNewReleaseOpensThePanel() = updates { u ->
        u.atHome()
        assertTrue(u.state.value is UpdateState.Offered)
        assertEquals("0.2.0", u.release)
        assertTrue(u.open.value)
    }

    @Test fun theSameOrAnOlderOneDoesNot() = updates { u ->
        for (version in listOf("0.1.0", "0.0.9")) {
            phone.answer = json(version)
            u.check()
            assertEquals(UpdateState.UpToDate, u.state.value)
            assertFalse(u.open.value)
        }
    }

    @Test fun asksOnceADay() = updates { u ->
        phone.answer = json("0.1.0")
        u.atHome()
        now += DAY - 1
        u.atHome()
        assertEquals(1, phone.asked)
        now += 1
        u.atHome()
        assertEquals(2, phone.asked)
    }

    @Test fun offlineItAsksAgainAfterAnHourAndSaysNothing() = updates { u ->
        phone.answer = null
        u.atHome()
        assertEquals(UpdateState.Unknown, u.state.value)
        now += HOUR - 1
        u.atHome()
        assertEquals(1, phone.asked)
        now += 1
        phone.answer = json("0.2.0")
        u.atHome()
        assertTrue(u.open.value)
    }

    @Test fun aClockSetBackDoesNotStopIt() = updates { u ->
        phone.next = now + 300 * DAY
        u.atHome()
        assertEquals(1, phone.asked)
    }

    @Test fun notNowIsForThatVersion() = updates { u ->
        u.atHome()
        u.notNow()
        assertFalse(u.open.value)
        now += DAY
        u.atHome()
        assertEquals(2, phone.asked)
        assertFalse(u.open.value)
        phone.answer = json("0.3.0")
        now += DAY
        u.atHome()
        assertTrue(u.open.value)
        assertEquals("0.3.0", u.release)
    }

    @Test fun askedForItShowsARefusedOneAndSaysWhenOffline() = updates { u ->
        phone.refused = "0.2.0"
        u.check()
        assertTrue(u.open.value)
        u.close()
        phone.answer = null
        u.check()
        assertEquals(UpdateState.NoAnswer, u.state.value)
    }

    @Test fun closedItComesBackTheNextDay() = updates { u ->
        u.atHome()
        u.close()
        u.atHome()
        assertFalse(u.open.value)
        now += DAY
        u.atHome()
        assertTrue(u.open.value)
    }

    @Test fun nothingWhileARunIsRecorded() = updates { u ->
        phone.recording = true
        u.atHome()
        assertEquals(0, phone.asked)
        phone.recording = false
        u.atHome()
        assertTrue(u.open.value)
    }

    @Test fun downloadsAndInstalls() = updates { u ->
        u.atHome()
        u.update()
        assertEquals(40L, (u.state.value as UpdateState.Loading).bytes)
        phone.loads.single().complete(Unit)
        assertTrue(u.state.value is UpdateState.Ready)
        assertEquals(1, phone.installs.size)
    }

    @Test fun aDownloadThatFailsCanBeTriedAgain() = updates { u ->
        u.atHome()
        u.update()
        phone.loads.last().completeExceptionally(IOException("gone"))
        assertTrue(u.state.value is UpdateState.Failed)
        assertTrue(u.open.value)
        u.update()
        phone.loads.last().complete(Unit)
        assertEquals(1, phone.installs.size)
    }

    @Test fun cancelStopsTheDownload() = updates { u ->
        u.atHome()
        u.update()
        u.cancel()
        assertTrue(u.state.value is UpdateState.Offered)
        phone.loads.single().complete(Unit)
        assertTrue(u.state.value is UpdateState.Offered)
        assertEquals(0, phone.installs.size)
    }

    @Test fun androidIsAskedFirst() = updates { u ->
        phone.allowed = false
        u.atHome()
        u.update()
        assertTrue(u.state.value is UpdateState.Allow)
        assertEquals(0, phone.settingsOpened) // the panel says first what for
        u.allow()
        assertEquals(1, phone.settingsOpened)
        u.back()
        assertTrue("still not allowed", u.state.value is UpdateState.Allow)
        phone.allowed = true
        u.back()
        assertEquals(1, phone.loads.size)
    }

    /** Android may end the app while its settings are open, or during a download. */
    @Test fun anAppThatWasEndedOffersItAgain() = updates { u ->
        u.atHome()
        assertEquals(now + DAY, phone.next)
        u.update()
        assertEquals(0L, phone.next)
        u.cancel()
        u.close()
        assertEquals("but not one that was closed", now + DAY, phone.next)
    }

    @Test fun wantedAfterAllItIsNoLongerRefused() = updates { u ->
        u.atHome()
        u.notNow()
        u.check()
        u.update()
        assertNull(phone.refused)
    }

    @Test fun refusedOnAndroidsScreenItStaysDownloaded() = updates { u ->
        u.atHome()
        u.update()
        phone.loads.single().complete(Unit)
        phone.installs.last().complete(Installed.Refused)
        assertTrue(u.state.value is UpdateState.Ready)
        u.install()
        assertEquals(2, phone.installs.size)
        assertEquals(1, phone.loads.size)
        phone.installs.last().complete(Installed.Failed)
        assertTrue(u.state.value is UpdateState.Failed)
    }

    /** Left by the home button, Android's screen gives no answer: `install` asks anew, and the old answer no longer counts. */
    @Test fun withoutAnAnswerItCanBeAskedAgain() = updates { u ->
        u.atHome()
        u.update()
        phone.loads.single().complete(Unit)
        u.install()
        phone.installs.first().complete(Installed.Failed)
        assertTrue(u.state.value is UpdateState.Ready)
    }

    @Test fun aRunThatBeganMeanwhileHoldsTheInstall() = updates { u ->
        u.atHome()
        u.update()
        phone.recording = true
        phone.loads.single().complete(Unit)
        assertTrue((u.state.value as UpdateState.Ready).held)
        assertEquals(0, phone.installs.size)
        phone.recording = false
        u.install()
        assertFalse((u.state.value as UpdateState.Ready).held)
        assertEquals(1, phone.installs.size)
    }

    @Test fun inTheBackgroundItWaitsForTheOwner() = updates { u ->
        u.atHome()
        u.update()
        phone.visible = false
        phone.loads.single().complete(Unit)
        assertTrue(u.state.value is UpdateState.Ready)
        assertEquals(0, phone.installs.size)
    }

    @Test fun closingRemovesTheDownload() = updates { u ->
        u.atHome()
        u.update()
        phone.loads.single().complete(Unit)
        val before = phone.cleaned
        u.close()
        assertEquals(before + 1, phone.cleaned)
        assertTrue(u.state.value is UpdateState.Offered)
    }

    @Test fun aDownloadIsNotDisturbed() = updates { u ->
        u.atHome()
        u.update()
        now += 2 * DAY
        u.atHome()
        u.check()
        u.update()
        u.close()
        assertTrue(u.state.value is UpdateState.Loading)
        assertTrue(u.open.value)
        assertEquals(1, phone.asked)
        assertEquals(1, phone.loads.size)
        assertNull(phone.refused)
    }
}
