package com.kotaksempit.laras.ui

import com.kotaksempit.laras.WatchUiState
import com.kotaksempit.laras.health.HealthStatus
import com.kotaksempit.laras.protocol.WatchModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val fullDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** What goes to Health Connect, or could, with a [hint] about what the owner just did. */
fun healthNote(status: HealthStatus, steps: Boolean, runs: Boolean, hint: String?): String = when (status) {
    HealthStatus.NeedsUpdate -> "health connect needs an update"
    HealthStatus.Missing -> "health connect is not on this phone"
    HealthStatus.Ready -> {
        val sent = when {
            steps && runs -> "steps and runs are sent"
            steps -> "only steps are sent"
            runs -> "only runs are sent"
            else -> null
        }
        listOfNotNull(sent, hint).joinToString("\n").ifEmpty { "shares steps and runs with other health apps" }
    }
}

/** [waiting] while a change has not reached the watch. */
fun autoSyncNote(model: WatchModel, waiting: Boolean): String = when {
    waiting -> "applies next time you press the watch's button"
    model.alwaysConnected -> "corrects the watch's time every 6 hours"
    else -> "the watch connects by itself 4 times a day"
}

fun forgetNote(model: WatchModel, needsRepair: Boolean): String = when {
    needsRepair -> "it was paired with another app. remove it here, then add it again"
    model.recordsRuns -> "removes it from this app. its steps and runs come back when you add it again"
    else -> "removes it from this app"
}

/** Facts about the app and the phone, as label and value. */
fun aboutRows(
    version: String, updated: LocalDate, android: String, api: Int, maker: String, phone: String, watches: List<String>,
): List<Pair<String, String>> = listOfNotNull(
    "version" to version,
    "updated" to fullDate.format(updated).lowercase(Locale.ENGLISH),
    "android" to "$android (api $api)",
    "phone" to if (phone.startsWith(maker, ignoreCase = true)) phone else "$maker $phone",
    watches.distinct().let { if (it.isEmpty()) null else (if (it.size == 1) "watch" else "watches") to it.joinToString() },
)

/** The same as text, to send to somebody. */
fun aboutText(app: String, rows: List<Pair<String, String>>): String =
    (listOf(app) + rows.map { (label, value) -> "$label: $value" }).joinToString("\n")

/** What the app is made of and on whose terms. The full texts are in the assets. */
val LICENSES = listOf(
    "this app is not made or approved by casio. casio, g-shock and the names of the watches belong to casio computer co., ltd., " +
        "and so do the pictures of the watches and the list of cities.",
    "its text is set in urbanist by corey hu. the run face uses share tech mono by carrois type design and quantico by " +
        "matthew desmond. all three are under the sil open font license 1.1.",
    "how the watches talk was learned with the help of gshockapi by ivo zivkov, better-tides-casio-gshock by matthieu cresh, " +
        "casio-gshock-bt-proto by dakk, and gadgetbridge.",
    "the tide ports come from open waters, ticon-4, kartverket and noaa, their names from geonames. the full credits are on the " +
        "tide page, under about the data.",
    "kotlin, jetpack compose, androidx, okio and guava are under the apache license 2.0, protocol buffers under the bsd 3-clause license.",
)

val LICENSE_FILES = listOf(
    "fonts/urbanist-OFL.txt", "fonts/share-tech-mono-OFL.txt", "fonts/quantico-OFL.txt", "licenses/apache-2.0.txt", "licenses/protobuf.txt",
)

private const val LONGEST_HEADING = 40

/** Joins the lines of each paragraph, which were broken for a wider page. Headings stay apart; rulers are left out. */
fun reflow(text: String): String {
    val paragraphs = mutableListOf("")
    text.lines().map { it.trim() }.forEach { line ->
        val ruler = line.all { it == '-' } // or empty
        val heading = paragraphs.last().let { it.length in 1..LONGEST_HEADING && it == it.uppercase() }
        if (ruler || heading || line.startsWith("* ")) paragraphs += ""
        if (!ruler) paragraphs[paragraphs.lastIndex] = "${paragraphs.last()} $line".trim()
    }
    return paragraphs.filter { it.isNotEmpty() }.joinToString("\n\n")
}

/** The watch through which the settings of all watches are shown and changed: the [selected] one if it has them, else one in reach. */
fun sharedFrom(watches: List<WatchUiState>, selected: WatchUiState): WatchUiState? =
    watches.filter { it.model.hasProfile }.let { all -> all.find { it.id == selected.id } ?: all.find { it.connected } ?: all.firstOrNull() }

/** Below the name of a watch, for its page. */
fun watchPageNote(model: WatchModel): String = when {
    model.showsMessages -> "name, picture, display, sound, notifications and phone finder"
    model.hasProfile -> "name, picture, display, sound and phone finder"
    else -> "name, picture, light, sound, connection, phone finder and hands"
}
