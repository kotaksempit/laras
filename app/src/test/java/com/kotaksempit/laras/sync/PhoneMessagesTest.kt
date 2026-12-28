package com.kotaksempit.laras.sync

import com.kotaksempit.laras.protocol.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PhoneMessagesTest {
    private val zone = ZoneId.of("Asia/Kuala_Lumpur")
    private val now = 1_798_178_400_000L // 14:00

    private fun p(
        key: String = "0|com.mail|1", title: String? = "Ann", text: String? = "Hi", whenMs: Long = 0, category: String? = null, stays: Boolean = false,
        summary: Boolean = false, group: String? = null, muted: Boolean = false, silent: Boolean = false, once: Boolean = false, ringing: Boolean = false, app: String = "com.mail",
    ) = Posted(key, app, "Mail", title, text, now, whenMs, category, stays, group, summary, silent, muted, once, ringing)

    private fun shown(vararg p: Posted, rules: MessageRules = MessageRules()) = messagesFor(p.toList(), rules, zone)

    @Test fun whatIsShown() {
        val m = shown(p(whenMs = now - 60_000, category = "email")).single()
        assertEquals(listOf("Mail", "Ann", "Hi"), m.message.run { listOf(app, title, text) })
        assertEquals(MessageKind.Mail, m.message.kind)
        assertEquals(LocalDateTime.of(2026, 12, 25, 13, 59), m.message.at)
        assertEquals(now, shown(p(whenMs = now + 60_000)).single().atMs)
        assertEquals("the list on the watch shows titles only", "Hi", shown(p(title = "Mail")).single().message.title)
        assertEquals("Hi", shown(p(title = null)).single().message.title)
    }

    @Test fun whatIsNot() {
        val not = listOf(p(stays = true), p(silent = true), p(title = null, text = " "), p(category = "transport"), p(category = "progress"), p(category = "service"))
        assertEquals(emptyList<PhoneMessage>(), shown(*not.toTypedArray()))
    }

    /** Some apps show a single message as the summary of a group of none. */
    @Test fun summaries() {
        assertEquals(1, shown(p(key = "a", summary = true, group = "g"), p(key = "b", group = "g", text = "x")).size)
        assertEquals(2, shown(p(key = "a", summary = true, group = "g"), p(key = "b", group = "h", text = "x")).size)
    }

    @Test fun doNotDisturb() = assertTrue(shown(p(muted = true)).single().muted)

    /** Gone from the list once answered, so gone from the watch. */
    @Test fun calls() {
        assertEquals(MessageKind.Call, shown(p(category = "call", stays = true, ringing = true, silent = true)).single().message.kind)
        assertEquals(0, shown(p(category = "call", stays = true)).size)
        assertEquals(0, shown(p(category = "call", stays = true, ringing = true), rules = MessageRules(calls = false)).size)
        assertEquals("for calls there is a switch of their own", 1, shown(p(category = "call", ringing = true), rules = MessageRules(apps = false)).size)
        assertEquals(MessageKind.MissedCall, shown(p(category = "missed_call"), rules = MessageRules(calls = false)).single().message.kind)
    }

    /** Samsung's posts it three times in the first seconds, each time as new. */
    @Test fun aRingingCallPopsUpOnce() {
        fun mark(whenMs: Long, text: String?) = shown(p(category = "call", ringing = true, whenMs = whenMs, text = text)).single().mark
        assertEquals(mark(now - 2, "Incoming call"), mark(now - 1, "Incoming call 00:03"))
    }

    @Test fun aCallWithoutAName() =
        assertEquals("incoming call", shown(p(category = "call", ringing = true, title = null, text = null)).single().message.title)

    @Test fun choiceOfApps() {
        val not = MessageRules().with("com.mail", false)
        assertEquals(MessageRules(except = setOf("com.mail")), not)
        assertEquals(0, shown(p(), rules = not).size)
        assertEquals(1, shown(p(app = "com.other"), rules = not).size)
        assertEquals(MessageRules(), not.with("com.mail", true))
        val only = MessageRules(apps = false).with("com.mail", true)
        assertTrue(only.allows("com.mail"))
        assertFalse(only.allows("com.other"))
    }

    @Test fun senders() {
        val all = listOf(p(app = "a"), p(app = "b", stays = true), p(app = "c", silent = true), p(app = "d", muted = true), p(app = "e", category = "call", ringing = true))
        assertEquals(mapOf("a" to now, "d" to now), sendersIn(all))
    }

    @Test fun sameOrNew() {
        fun mark(p: Posted) = shown(p).single().run { key to mark }
        assertEquals(mark(p()), mark(p()))
        assertEquals("same chat", mark(p()).first, mark(p(text = "Hello")).first)
        assertNotEquals(mark(p()).second, mark(p(text = "Hello")).second)
        assertNotEquals("the same words again", mark(p(whenMs = now - 2)).second, mark(p(whenMs = now - 1)).second)
        assertEquals("only shown again", mark(p(whenMs = now - 2, once = true)).second, mark(p(whenMs = now - 1, once = true)).second)
        assertTrue(shown(p(once = true)).single().quiet)
    }

    @Test fun nothingReadableIsKept() = shown(p()).single().let { assertFalse("${it.key} ${it.mark} ${p()}".run { contains("mail") || contains("Ann") }) }
}
