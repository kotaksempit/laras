package com.kotaksempit.laras.data

import com.kotaksempit.laras.protocol.WatchModel

/**
 * One watch, for good: it is given with the first pairing and comes back whenever the same watch does. [n] counts the
 * watches of a [model]. The first one's data has the names from when there was only one of each.
 */
data class WatchId(val model: WatchModel, val n: Int = 1) {
    /** Names what is stored about this watch. */
    val key: String get() = if (n == 1) model.name else "${model.name}-$n"

    /** The folder of its runs. */
    val runFolder: String get() = if (n == 1) "runs" else "runs-$key"

    /** Short prefix for log lines. */
    val tag: String get() = if (n == 1) model.tag else "${model.tag}$n"

    companion object {
        fun of(key: String?): WatchId? {
            val model = WatchModel.entries.find { it.name == key?.substringBefore('-') } ?: return null
            return WatchId(model, key!!.substringAfter('-', "1").toIntOrNull() ?: return null).takeIf { it.key == key && it.n > 0 }
        }
    }
}
