package com.kotaksempit.laras.service

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import com.kotaksempit.laras.ble.PacketLog
import java.text.Collator

/** One the phone has. */
data class RingTone(val uri: String, val name: String)

/** What rings: the [chosen] one if it [opens], as the owner may have removed it, else the first of the [phones] own. */
fun soundToRing(chosen: String?, phones: List<String?>, opens: (String) -> Boolean): String? =
    chosen?.takeIf(opens) ?: phones.firstNotNullOfOrNull { it }

/** By name, and each name once: some phones list the same tone in two places. */
fun inOrder(tones: List<RingTone>): List<RingTone> {
    val byName = Collator.getInstance()
    return tones.filter { it.name.isNotBlank() }.distinctBy { it.name }.sortedWith { a, b -> byName.compare(a.name, b.name) }
}

/** Those that came with the phone. Reads its media storage, so not on the main thread. */
fun ringTones(context: Context): List<RingTone> = try {
    val tones = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_RINGTONE) }
    tones.cursor.let { c -> // the manager closes it
        inOrder(generateSequence { if (c.moveToNext()) c.position else null }.map { RingTone(tones.getRingtoneUri(it).toString(), c.getString(RingtoneManager.TITLE_COLUMN_INDEX).orEmpty()) }.toList())
    }
} catch (e: Exception) {
    PacketLog.note("finder: no list of tones, ${e.javaClass.simpleName}")
    emptyList()
}

/** Of the ring tone the owner chose for calls. Null if there is none, or its name cannot be read. */
fun phonesToneName(context: Context): String? = runCatching {
    RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)?.let { RingtoneManager.getRingtone(context, it)?.getTitle(context) }
}.getOrNull()

/** Whether there is a sound at [uri]. */
fun soundOpens(context: Context, uri: String): Boolean =
    runCatching { context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } }.getOrNull() == true
