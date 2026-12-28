package com.kotaksempit.laras.ui

import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.service.RingTone

/** How the owner lets the watch ring the phone, step by step, each with a note. From Casio's manuals, with the place of each button: not everybody knows their letters. */
fun finderSteps(model: WatchModel): List<Pair<String, String>> = when (model) {
    WatchModel.MTG_B4000 -> listOf(
        "disconnect the watch" to "if it is connected: press any button",
        "hold B (bottom right button) for about 4 seconds" to "until the second hand points to C, at the top left of the dial. the phone rings a few seconds later",
        "to stop it, press any button on the watch" to STOP_ON_PHONE,
    )
    WatchModel.GBX_100 -> listOf(
        "hold A (top left button) for 2 seconds" to "while the watch shows the time",
        "choose PHONE FINDER, then EXECUTE" to "up with A (top left), down with C (bottom left), choose with B (top right). the phone rings a few seconds later",
        "to stop it, press any button on the watch" to STOP_ON_PHONE,
    )
}

private const val STOP_ON_PHONE = "or tap stop in the notification on the phone"

/** What rings: the [chosen] one if the phone still has it, else the [phones] own. */
fun toneName(chosen: String?, tones: List<RingTone>, phones: String?): String =
    tones.find { it.uri == chosen }?.name ?: phones ?: "the phone's"
