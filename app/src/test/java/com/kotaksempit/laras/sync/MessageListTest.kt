package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.Message
import com.kotaksempit.laras.protocol.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class MessageListTest {
    private fun m(key: String, mark: String = "1", at: Long = key.last().code.toLong(), quiet: Boolean = false, muted: Boolean = false) =
        PhoneMessage(key, mark, at, quiet, Message(MessageKind.Other, LocalDateTime.MIN, null, null, null), muted)

    private fun on(key: String, place: Place = Place.There, mark: String = "1", id: Int = key.last().code) = OnWatch(key, mark, id, place)

    private fun MessagePlan.text() = "-" + remove.joinToString("") { it.key } + " +" + show.joinToString("") { it.key } + " !" + (popUp?.key ?: "")

    @Test fun newOnesOldestFirstAndTheNewestPopsUp() = assertEquals("- +abc !c", plan(emptyList(), listOf(m("c"), m("a"), m("b"))).text())

    @Test fun readOnThePhone() = assertEquals("-a + !", plan(listOf(on("a"), on("b")), listOf(m("b"))).text())

    @Test fun nothingToDo() {
        val held = listOf(on("a"), on("b", Place.Gone))
        val p = plan(held, listOf(m("a"), m("b")))
        assertEquals("- + !", p.text())
        assertEquals(held, p.known)
    }

    /** Another message in the same chat. */
    @Test fun changed() {
        assertEquals("-a +a !a", plan(listOf(on("a")), listOf(m("a", "2"))).text())
        assertEquals("-a +a !", plan(listOf(on("a")), listOf(m("a", "2", quiet = true))).text())
        assertEquals("cleared before, but this is new", "- +a !a", plan(listOf(on("a", Place.Gone)), listOf(m("a", "2"))).text())
        assertEquals("- +a !a", plan(emptyList(), listOf(m("a", quiet = true))).text())
    }

    @Test fun doNotDisturb() {
        assertEquals("waits", "- + !", plan(emptyList(), listOf(m("a", muted = true))).text())
        assertEquals("what is there stays", "- + !", plan(listOf(on("a")), listOf(m("a", muted = true))).text())
        assertEquals("no longer true, and the news waits", "-a + !", plan(listOf(on("a")), listOf(m("a", "2", muted = true))).text())
        assertEquals("- +b !b", plan(emptyList(), listOf(m("b"), m("c", muted = true))).text())
    }

    /** Taken down first and shown again after that: we still know that it is not worth interrupting for. */
    @Test fun quietChangeHalfDone() = assertEquals("- +a !", plan(listOf(on("a", Place.Gone)), listOf(m("a", "2", quiet = true))).text())

    /** The connection was lost while it was sent: it may be there, so it goes first, or it would stay for good. */
    @Test fun notSureWhetherItArrived() {
        assertEquals("-a +a !a", plan(listOf(on("a", Place.Sending)), listOf(m("a"))).text())
        assertEquals("-a + !", plan(listOf(on("a", Place.Sending)), emptyList()).text())
    }

    @Test fun clearing() {
        val held = cleared(listOf(on("a"), on("b", Place.Sending), on("c", Place.Gone)))
        val p = plan(held, listOf(m("a"), m("b"), m("c")))
        assertEquals("does not come back", "-ab + !", p.text())
        assertEquals("until the phone has something new", "-ab +a !a", plan(held, listOf(m("a", "2"), m("b"))).text())
        assertEquals(0, countOn(held))
        assertEquals(2, countOn(listOf(on("a"), on("b", Place.Sending), on("c", Place.Gone))))
    }

    @Test fun forgottenOnceThePhoneHasNotGotItEither() = assertEquals(emptyList<OnWatch>(), plan(listOf(on("a", Place.Gone)), emptyList()).known)

    /** The watch has dropped the oldest by itself. Neither those nor older ones come back when there is room again. */
    @Test fun noMoreThanTheWatchKeeps() {
        val phone = ('a'..'m').map { m("$it") } // 13
        val first = plan(emptyList(), phone)
        assertEquals("- +defghijklm !m", first.text())
        assertEquals(listOf("a", "b", "c"), first.known.filter { it.place == Place.Gone }.map { it.key })
        val held = first.known + ('d'..'m').map { on("$it") }
        val next = plan(held, phone + m("n"))
        assertEquals("- +n !n", next.text())
        assertEquals("may be there or not, so it is still removed later", Place.There, next.known.single { it.key == "d" }.place)
        assertEquals(10, countOn(held + on("n")))
        assertEquals("-m + !", plan(held, phone.dropLast(1)).text())
        assertNull(plan(held, phone.drop(3)).popUp)
    }
}
