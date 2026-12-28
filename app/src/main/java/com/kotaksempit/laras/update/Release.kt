package com.kotaksempit.laras.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A published version of Laras. [notes]: the first paragraph of its release notes, or empty. */
data class Release(val version: String, val code: Int, val notes: String, val url: String, val size: Long, val sha256: String)

@Serializable
private class Answer(
    @SerialName("tag_name") val tag: String, val body: String? = null, val draft: Boolean = false, val prerelease: Boolean = false,
    val assets: List<Asset> = emptyList(),
)

@Serializable
private class Asset(val name: String, val size: Long, val digest: String? = null, @SerialName("browser_download_url") val url: String)

private val json = Json { ignoreUnknownKeys = true }
private const val DOWNLOADS = "https://github.com/kotaksempit/laras/releases/download/"
private val SHA256 = Regex("sha256:([0-9a-f]{64})")

/** From what GitHub answers when asked for the latest release. Null if that is something else, or no app that can be checked and installed. */
fun readRelease(answer: String): Release? {
    val latest = runCatching { json.decodeFromString<Answer>(answer) }.getOrNull()?.takeUnless { it.draft || it.prerelease } ?: return null
    val version = latest.tag.removePrefix("v")
    val code = versionCode(version) ?: return null
    val apk = latest.assets.firstOrNull { it.name == "Laras-$version.apk" && it.url.startsWith(DOWNLOADS) } ?: return null
    val sha256 = SHA256.matchEntire(apk.digest.orEmpty())?.groupValues?.get(1) ?: return null
    return Release(version, code, firstParagraph(latest.body.orEmpty()), apk.url, apk.size, sha256)
}

private val VERSION = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})""")

/** As in `build.gradle.kts`. */
fun versionCode(version: String): Int? =
    VERSION.matchEntire(version)?.groupValues?.drop(1)?.fold(0) { code, part -> code * 1000 + part.toInt() }

private val EMPHASIS = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\[([^]]+)]\([^)]*\)""")

/** Without the marks of Markdown. Empty if [notes] begin with what the release workflow and GitHub write themselves. */
fun firstParagraph(notes: String): String {
    val first = notes.replace("\r\n", "\n").trim().split(Regex("""\n\s*\n""")).first()
    if (listOf("Install Laras-", "#", "**Full Changelog**").any(first::startsWith)) return ""
    return first.lines().joinToString(" ") { it.trim() }.replace(EMPHASIS) { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }
}
