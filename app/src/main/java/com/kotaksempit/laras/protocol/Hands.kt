package com.kotaksempit.laras.protocol

/** What can be put right by itself. The mode hand and the date are moved by one gear: twelve turns of the hand are a day. */
enum class Hand {
    /** The large hands. The watch finds their place by itself. */
    Home,
    World,
    Mode,
    Date,
}

// Commands, after the number of a motor in the higher half of the byte.
private const val PICK = 2
private const val LEAVE = 4
private const val OPEN = 6
private const val CLOSE = 7
private const val TURN = 8
private const val THIS_IS_IT = 9
private const val FIND_ALL = 0xB
private const val FOUND = 0xC

// Motors. 0 and 2, seconds and hours of the main dial, are only ever moved by the watch; of 1 nothing is known.
private const val MAIN = 2
private const val WORLD = 3
private const val MODE = 4
private const val DATE = 5

/** Of the world time: a minute each, for 24 hours. */
private const val WORLD_STEPS = 24 * 60

/** Of the mode hand in one day of the date, 60 for each turn. */
const val DAY_STEPS = 720
const val TURN_STEPS = 60
private const val DAYS = 31

private fun command(vararg parts: Triple<Int, Int, Int>): ByteArray =
    byteArrayOf(Cls.HANDS.toByte(), (parts.size * 4).toByte()) + parts.flatMap { (motor, what, value) ->
        listOf(motor shl 4 or what, value and 0xFF, value shr 8 and 0xFF, 0).map { it.toByte() }
    }

val OPEN_HANDS: ByteArray = command(Triple(0, OPEN, 0))
val LEAVE_HAND: ByteArray = command(Triple(0, LEAVE, 0))
val CLOSE_HANDS: ByteArray = command(Triple(0, CLOSE, 0))

/** Says which hand is meant. */
fun pickHand(hand: Hand): ByteArray = command(Triple(when (hand) { Hand.Home -> MAIN; Hand.World -> WORLD; Hand.Mode -> MODE; Hand.Date -> DATE }, PICK, 0))

/** The watch looks for the place of the main dial's hands, and says once whether it is [found]. */
val FIND_HANDS: ByteArray = command(Triple(0, FIND_ALL, 0))

fun found(reply: ByteArray): Boolean = reply.getOrNull(1)?.let { it.toInt() and 0xF } == FOUND

/** Turns [hand] to where it should point: 12:00, straight up, or the [day] of the month; [by] steps off that if given. Answered once it is there. */
fun turnHand(hand: Hand, day: Int, by: Int = 0): ByteArray = place(TURN, hand, day, by)

/** Where [hand] points now is where it should. Not answered. */
fun handIsRight(hand: Hand, day: Int): ByteArray = place(THIS_IS_IT, hand, day, 0)

private fun place(what: Int, hand: Hand, day: Int, by: Int): ByteArray = when (hand) {
    Hand.Home -> throw IllegalArgumentException("only the watch moves these")
    Hand.World -> command(Triple(WORLD, what, by.mod(WORLD_STEPS)))
    Hand.Mode, Hand.Date -> ((day - 1) * DAY_STEPS + by).mod(DAYS * DAY_STEPS).let {
        command(Triple(MODE, what, it % DAY_STEPS), Triple(DATE, what, it / DAY_STEPS))
    }
}
