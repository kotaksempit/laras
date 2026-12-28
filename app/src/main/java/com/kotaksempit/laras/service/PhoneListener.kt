package com.kotaksempit.laras.service

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ble.PacketLog
import com.kotaksempit.laras.sync.CallNote
import com.kotaksempit.laras.sync.PhoneAudio
import com.kotaksempit.laras.sync.Posted
import com.kotaksempit.laras.sync.Ringing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** An app often changes a notification a few times in a row. */
private const val SETTLE_MS = 300L

/**
 * Tells what notifications the phone shows, once the owner has allowed it. Always the whole list, so that nothing that
 * went away unnoticed stays on the watch. What they say is only passed on, never logged or stored.
 */
class PhoneListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val changes = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var listening = false
    private val ringing = Ringing()
    private var ringingNow = 0
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val audioChanged = AudioManager.OnModeChangedListener { mode -> // a call was answered or has ended
        ringing.heard(phoneAudio(mode))
        changed()
    }

    override fun onCreate() {
        super.onCreate()
        Watch.init(applicationContext)
        audio.addOnModeChangedListener(mainExecutor, audioChanged)
        scope.launch {
            for (change in changes) {
                tellAll()
                ringing.lookAgainMs?.let { again ->
                    launch {
                        delay(again)
                        changed()
                    }
                }
                delay(SETTLE_MS)
            }
        }
    }

    override fun onListenerConnected() {
        PacketLog.note("notifications: listening")
        listening = true
        changes.trySend(Unit)
    }

    override fun onListenerDisconnected() {
        PacketLog.note("notifications: not listening")
        listening = false
        Watch.phoneShows(null)
        requestRebind(ComponentName(this, PhoneListener::class.java)) // does nothing if it is no longer allowed
    }

    override fun onDestroy() {
        listening = false
        audio.removeOnModeChangedListener(audioChanged)
        scope.cancel()
        Watch.phoneShows(null)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = changed()
    override fun onNotificationRemoved(sbn: StatusBarNotification) = changed()
    override fun onNotificationRankingUpdate(rankingMap: RankingMap) = changed()

    private fun changed() {
        changes.trySend(Unit)
    }

    private fun tellAll() {
        if (!listening) return
        val all = try {
            val ranks = currentRanking
            val shown = activeNotifications.orEmpty().filter { it.packageName != packageName }
            val rings = ringing.of(shown.filter { it.notification.kind == Notification.CATEGORY_CALL }.map(::callNote), phoneAudio(audio.mode), SystemClock.elapsedRealtime())
            if (rings.size != ringingNow) PacketLog.note("notifications: ${rings.size} ringing")
            ringingNow = rings.size
            shown.map { posted(it, ranks, it.key in rings) }
        } catch (e: RuntimeException) { // no longer allowed, or too much at once
            PacketLog.note("notifications: not read, ${e.javaClass.simpleName}")
            return
        }
        if (listening) Watch.phoneShows(all)
    }

    private fun phoneAudio(mode: Int) = when (mode) {
        AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> PhoneAudio.Talks
        AudioManager.MODE_RINGTONE -> PhoneAudio.Rings
        else -> PhoneAudio.Quiet
    }

    /** A second call during another one may have the look of a call and no category. */
    private val Notification.kind: String?
        get() = if (extras.getInt(Notification.EXTRA_CALL_TYPE) != 0) Notification.CATEGORY_CALL else category

    private fun callNote(sbn: StatusBarNotification): CallNote {
        val type = sbn.notification.extras.getInt(Notification.EXTRA_CALL_TYPE)
        val says = if (type == 0) null else type == Notification.CallStyle.CALL_TYPE_INCOMING
        return CallNote(sbn.key, says, fullScreen = sbn.notification.fullScreenIntent != null)
    }

    private fun posted(sbn: StatusBarNotification, ranks: RankingMap?, rings: Boolean): Posted {
        val n = sbn.notification
        val x = n.extras
        val rank = Ranking().takeIf { ranks?.getRanking(sbn.key, it) == true }
        return Posted(
            key = sbn.key,
            app = sbn.packageName,
            appName = appName(sbn.packageName, x),
            title = x.text(Notification.EXTRA_CONVERSATION_TITLE) ?: x.text(Notification.EXTRA_TITLE),
            text = lastMessage(n) ?: x.text(Notification.EXTRA_BIG_TEXT) ?: x.text(Notification.EXTRA_TEXT)
                ?: x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n"),
            postedMs = sbn.postTime,
            whenMs = n.`when`,
            category = n.kind,
            stays = sbn.isOngoing || n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            group = sbn.groupKey,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            silent = rank != null && rank.importance < NotificationManager.IMPORTANCE_DEFAULT,
            muted = rank != null && !rank.matchesInterruptionFilter(),
            alertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
            ringing = rings,
        )
    }

    private fun Bundle.text(key: String): String? = getCharSequence(key)?.toString()?.ifBlank { null }

    /** The latest of a chat, with who wrote it if there are several people in it. */
    private fun lastMessage(n: Notification): String? {
        @Suppress("DEPRECATION") // the typed one fails on what some apps put in
        val all = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        val last = Notification.MessagingStyle.Message.getMessagesFromBundleArray(all).lastOrNull() ?: return null
        val text = last.text?.toString()?.ifBlank { null } ?: return null
        val sender = last.senderPerson?.name?.takeIf { n.extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) }
        return if (sender == null) text else "$sender: $text"
    }

    private fun appName(app: String, x: Bundle): String? = try {
        val info = @Suppress("DEPRECATION") x.getParcelable<ApplicationInfo>("android.appInfo") ?: packageManager.getApplicationInfo(app, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        null
    }
}

/** Whether the owner has allowed [PhoneListener]. */
fun mayReadNotifications(context: Context): Boolean =
    context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(context, PhoneListener::class.java))
