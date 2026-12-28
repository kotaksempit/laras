package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.WatchModel

/** What the app does for a [model], mostly by the names of its pages, as on the welcome page. */
fun modelDoes(model: WatchModel): String {
    val pages = listOfNotNull(
        "time", if (model.alarms > 1) "alarms" else "alarm",
        if (model.timerSlots > 1) "timers" else "timer", "tide".takeIf { model.showsTides },
        "steps".takeIf { model.countsSteps }, "runs".takeIf { model.recordsRuns },
        "status".takeIf { model.enoughLight != null }, "hands".takeIf { model.hands.isNotEmpty() }, "notifications".takeIf { model.showsMessages },
    )
    return pages.dropLast(1).joinToString() + " and " + pages.last()
}

/** [given]: whether the watch [name] knows its wearer; null until it was read. */
fun aboutNote(name: String, given: Boolean?): String = when (given) {
    null -> "your $name is asked what it knows about you"
    true -> "this is what your $name has now. change what is not right"
    false -> "your $name does not know you yet. fill in everything"
}
