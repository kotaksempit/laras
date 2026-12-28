package com.kotaksempit.laras.update

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val HASH = "ab".repeat(32)
private const val PLACE = "https://github.com/kotaksempit/laras/releases/download"

/** As GitHub answers, with much that is not needed. */
private fun answer(
    tag: String = "v0.2.0", body: String = "Runs load faster.\\n\\nInstall it.", name: String = "Laras-0.2.0.apk",
    url: String = "$PLACE/v0.2.0/Laras-0.2.0.apk", digest: String? = "sha256:$HASH", more: String = "",
) = """{"id":1,"tag_name":"$tag",$more"body":"$body","assets":[
    {"name":"notes.txt","size":3,"browser_download_url":"$PLACE/v0.2.0/notes.txt"},
    {"name":"$name","size":32043787,"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"$url"}]}"""

class ReleaseTest {
    @Test fun readsWhatGitHubAnswers() {
        assertEquals(Release("0.2.0", 2_000, "Runs load faster.", "$PLACE/v0.2.0/Laras-0.2.0.apk", 32_043_787, HASH), readRelease(answer()))
    }

    @Test fun whatCannotBeTrustedOrInstalledIsNoRelease() {
        listOf(
            "" to "nothing", "<html>sign in</html>" to "the page of a hotel", "[]" to "a list", """{"message":"Not Found"}""" to "an error",
            answer(tag = "nightly") to "no version", answer(tag = "v0.2") to "half a version", answer(tag = "v0.2000.0") to "a number too large",
            answer(more = "\"draft\":true,") to "a draft", answer(more = "\"prerelease\":true,") to "a trial",
            answer(name = "Laras-0.2.0.zip") to "no apk", answer(name = "Laras-0.3.0.apk") to "the apk of another version",
            answer(digest = null) to "no checksum", answer(digest = "md5:12") to "another checksum",
            answer(url = "http://github.com/kotaksempit/laras/releases/download/v0.2.0/Laras-0.2.0.apk") to "not encrypted",
            answer(url = "https://github.com.example.org/Laras-0.2.0.apk") to "another place",
            answer(url = "https://github.com/someone/laras/releases/download/v0.2.0/Laras-0.2.0.apk") to "another project",
        ).forEach { (json, what) -> assertNull(what, readRelease(json)) }
    }

    @Test fun theNumberIsThatOfTheBuild() {
        assertEquals(1, versionCode("0.0.1"))
        assertEquals(1_000, versionCode("0.1.0"))
        assertEquals(12_003_045, versionCode("12.3.45"))
        assertNull(versionCode("1.2"))
        assertNull(versionCode("1.2.x"))
    }

    @Test fun theFirstParagraphIsPlainText() {
        assertEquals("One line that goes on.", firstParagraph("One line\r\nthat goes on.\r\n\r\nAnother."))
        assertEquals("Now with tides and a page.", firstParagraph("\n\nNow with **tides** and [a page](https://example.org)."))
        assertEquals("Use the button.", firstParagraph("Use the `button`."))
    }

    @Test fun withoutOneOfItsOwnThereIsNoText() {
        listOf(
            "", "  \n ", "Install Laras-0.2.0.apk on a phone with Android 13 or later.", "## What's Changed\n* this", "**Full Changelog**: https://github.com",
        ).forEach { assertEquals("", firstParagraph(it)) }
    }

    /** The release workflow writes these lines after the first paragraph. */
    @Test fun theWorkflowStillWritesWhatIsLeftOut() {
        val workflow = File("../.github/workflows/release.yaml").readText()
        assert("echo \"Install Laras-\$VERSION.apk" in workflow)
        assert("Laras-\$VERSION.apk\" --target" in workflow)
    }
}
