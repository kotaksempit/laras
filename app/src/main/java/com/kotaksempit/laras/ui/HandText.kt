package com.kotaksempit.laras.ui

import com.kotaksempit.laras.data.WatchSnapshot
import com.kotaksempit.laras.protocol.DAY_STEPS
import com.kotaksempit.laras.protocol.Hand
import com.kotaksempit.laras.protocol.TURN_STEPS
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.sync.HandStep
import com.kotaksempit.laras.zone.CityTables
import java.time.ZoneId

/** A button that moves a hand: two lines of text, and how many steps. */
data class HandMove(val label: String, val unit: String, val steps: Int)

fun handMoves(hand: Hand): List<HandMove> = when (hand) {
    Hand.Home -> emptyList()
    Hand.World -> listOf(-10, -1, 1, 10).map { HandMove(signed(it), "min", it) }
    Hand.Mode -> listOf(-5, -1, 1, 5).map { HandMove(signed(it), if (it in -1..1) "step" else "steps", it) }
    // A twelfth of a day is a whole turn of the mode hand, which ends where it was.
    Hand.Date -> listOf(HandMove("−1", "day", -DAY_STEPS), HandMove("−", "a little", -TURN_STEPS), HandMove("+", "a little", TURN_STEPS), HandMove("+1", "day", DAY_STEPS))
}

private fun signed(n: Int) = if (n < 0) "−${-n}" else "+$n"

fun handTitle(hand: Hand): String = when (hand) {
    Hand.Home -> "home time"
    Hand.World -> "world time"
    Hand.Mode -> "mode hand"
    Hand.Date -> "date"
}

/** Where it is. */
fun handNote(hand: Hand): String = when (hand) {
    Hand.Home -> "the large hands. the watch puts them right by itself"
    Hand.World -> "the small dial on the right"
    Hand.Mode -> "lower left"
    Hand.Date -> "the number in the window"
}

/** What to do now. */
fun handHeadline(hand: Hand, step: HandStep?, day: Int): String = when {
    step == HandStep.Found -> "the hands are in place"
    step == HandStep.NotFound -> "the watch did not find their place"
    hand == Hand.Home -> if (step == HandStep.Moving) "checking the hands…" else "check the large hands"
    hand == Hand.World -> "move both until they are at 12"
    hand == Hand.Mode -> "move it until it points straight up"
    else -> "move it until $day is in the middle"
}

fun handHint(hand: Hand, step: HandStep?): String = when {
    step == HandStep.Found -> "they show the time again."
    step == HandStep.NotFound -> "try once more, away from magnets such as bags and speakers. if it keeps happening, have the watch looked at."
    hand == Hand.Home -> "the large hands turn to find their place. this takes up to a minute. keep the watch near the phone."
    hand == Hand.World -> "the watch turns both hands of this dial to 12:00. if they are not exactly there, each tap moves them. if they are, nothing is wrong."
    hand == Hand.Mode -> "the watch turns this hand to 12. if it is not exactly there, each tap moves it. if it is, nothing is wrong. the date moves along a little."
    else -> "the watch turns to today. if the number is not in the middle of its window, each tap moves it. the mode hand turns along."
}

/** Beside `back`; null if the hand can be moved or there is nothing more to do. */
fun handMessage(step: HandStep?, connected: Boolean, model: WatchModel): Message? = when {
    !connected -> Message(notConnectedHint(model))
    step == HandStep.Moving -> Message("moving…", Sign.Going)
    step == HandStep.Lost -> Message("the watch did not answer. go back and try again", Sign.Failed)
    else -> null
}

/** Of the main dial, and so of the date in the window. */
fun mainClock(tables: CityTables, held: WatchSnapshot, phone: ZoneId): ZoneId {
    val zones = held.zones ?: return phone
    return if (zones.worldOnMain) tables.clockOf(zones.world, zones.worldSummer) ?: phone else homeClock(tables, phone, zones.homeSummer)
}
