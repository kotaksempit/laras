package com.kotaksempit.laras.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.edit
import com.kotaksempit.laras.MainActivity
import com.kotaksempit.laras.R
import com.kotaksempit.laras.Watch
import com.kotaksempit.laras.ble.PacketLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Rings the phone for a watch that looks for it: as an alarm at full volume, so also when the phone is muted.
 * Everything here runs on the main thread. Android 17 silently drops sound and volume changes of an app in the
 * background, hence [FinderService] and the exact alarm permission.
 */
object PhoneFinder {
    /** The watch looks for 30 seconds and says when it stops; this is for when we do not hear that. */
    private const val MAX_MS = 35_000L
    private const val VOLUME = "volume"
    private const val TONE = "tone"

    private val main = Handler(Looper.getMainLooper())
    private val giveUp = Runnable { stopNow() }
    private var ringtone: Ringtone? = null

    /** The app context while the phone should ring. */
    private var wanted: Context? = null
    private var service: FinderService? = null

    /** Rung by the owner from the app, to hear it. */
    internal var trial = false
        private set

    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing

    /** Of the tone the owner chose; null for the phone's own. */
    fun tone(context: Context): String? = prefs(context).getString(TONE, null)

    fun setTone(context: Context, uri: String?) = prefs(context).edit { if (uri == null) remove(TONE) else putString(TONE, uri) }

    fun ring(context: Context, trial: Boolean = false) {
        val app = context.applicationContext
        main.post {
            main.removeCallbacks(giveUp)
            main.postDelayed(giveUp, MAX_MS)
            if (!trial) this.trial = false // the watch looks for the phone now, whatever was going on
            if (wanted != null) return@post
            this.trial = trial
            wanted = app
            _ringing.value = true
            endSample()
            try {
                app.startForegroundService(Intent(app, FinderService::class.java))
            } catch (e: Exception) {
                PacketLog.note("finder: no service, ${e.javaClass.simpleName}")
                play(app)
            }
        }
    }

    fun stop() {
        main.post { stopNow() }
    }

    /** Not what a watch started. */
    fun endTrial() {
        main.post { if (trial) stopNow() }
    }

    /** [s] is in the foreground now, or could not get there. */
    internal fun started(s: FinderService) {
        val app = wanted
        if (app == null) { // called off meanwhile, or Android started it again after the app was ended while ringing
            restoreVolume(s.applicationContext)
            return s.end()
        }
        service = s
        play(app)
    }

    internal fun stopNow() {
        main.removeCallbacks(giveUp)
        val app = wanted ?: return
        wanted = null
        trial = false
        _ringing.value = false
        ringtone?.stop()
        ringtone = null
        restoreVolume(app, evenIfChanged = true) // before the service ends, as it may not be allowed afterwards
        service?.end()
        service = null
    }

    private fun play(app: Context) {
        if (ringtone != null) return
        try {
            raiseVolume(app)
            ringtone = RingtoneManager.getRingtone(app, sound(app, tone(app)))?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                isLooping = true
                play()
            }
            PacketLog.note("finder: ringing ${ringtone?.isPlaying == true}, volume ${audio(app).getStreamVolume(AudioManager.STREAM_ALARM)}")
        } catch (e: Exception) {
            PacketLog.note("finder: no sound, ${e.javaClass.simpleName}")
        }
    }

    /** A phone may have no ringtone set. */
    private fun sound(app: Context, chosen: String?): Uri? {
        val phones = listOf(RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_NOTIFICATION)
            .map { RingtoneManager.getActualDefaultRingtoneUri(app, it)?.toString() }
        return soundToRing(chosen, phones) { soundOpens(app, it) }?.let(Uri::parse)
    }

    private var sample: Ringtone? = null
    val playsSample get() = sample?.isPlaying == true

    /** Plays [uri] once as music, so also on a muted phone, and as loud as the owner has music. False if nothing is to be heard. */
    fun playSample(context: Context, uri: String?): Boolean {
        endSample()
        if (wanted != null) return true // it rings already
        val app = context.applicationContext
        sample = try {
            RingtoneManager.getRingtone(app, sound(app, uri))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                play()
            }
        } catch (e: Exception) {
            PacketLog.note("finder: no sample, ${e.javaClass.simpleName}")
            null
        }
        return playsSample
    }

    fun endSample() {
        sample?.stop()
        sample = null
    }

    private fun audio(app: Context) = app.getSystemService(AudioManager::class.java)

    private fun prefs(app: Context) = app.getSharedPreferences("finder", Context.MODE_PRIVATE)

    /** The volume before is stored, in case the app is ended while it rings. */
    private fun raiseVolume(app: Context) {
        val audio = audio(app)
        val before = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        if (before == max) return
        if (VOLUME !in prefs(app)) prefs(app).edit(commit = true) { putInt(VOLUME, before) }
        audio.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
    }

    /**
     * Puts the alarm volume back. Android may ignore that; then it is tried again next time. Long after the ringing
     * a volume other than full is one the owner chose, and stays.
     */
    fun restoreVolume(app: Context, evenIfChanged: Boolean = false) {
        val before = prefs(app).getInt(VOLUME, -1)
        if (before < 0 || ringtone != null) return
        val audio = audio(app)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        try {
            if (evenIfChanged || audio.getStreamVolume(AudioManager.STREAM_ALARM) == max) audio.setStreamVolume(AudioManager.STREAM_ALARM, before, 0)
        } catch (e: SecurityException) {
            PacketLog.note("finder: volume not put back")
        }
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) != max) prefs(app).edit(commit = true) { remove(VOLUME) }
    }
}

/** Keeps the app allowed to ring, and offers "stop". */
class FinderService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Watch.init(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            PhoneFinder.stopNow()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            PacketLog.note("finder: not in the foreground, ${e.javaClass.simpleName}")
        }
        PhoneFinder.started(this)
        return START_STICKY // the alarm volume must be put back, whatever happens
    }

    fun end() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "phone finder", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // the ringing is ours
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, FinderService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        // As the launcher does it: brings back the app rather than opening it twice.
        val launcher = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(this, 0, launcher, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_sync)
            .setContentTitle(if (PhoneFinder.trial) "trying the phone finder" else "your watch is looking for this phone")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "stop", stop).build())
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .build()
    }

    private companion object {
        const val CHANNEL = "finder"
        const val NOTIFICATION_ID = 3
        const val STOP = "stop"
    }
}
