package com.kotaksempit.laras.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import androidx.core.content.edit
import com.kotaksempit.laras.ble.PacketLog
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val LATEST = "https://api.github.com/repos/kotaksempit/laras/releases/latest"
private const val WAIT_MS = 15_000
private const val MOST_TEXT = 1_000_000
private const val STEP = 500_000L // bytes between two reports
private const val ANSWER = "com.kotaksempit.laras.INSTALL"

class PhoneUpdates(private val app: Context, private val isRecording: () -> Boolean, private val isVisible: () -> Boolean) : UpdatePhone {
    private val kept = app.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val folder = File(app.cacheDir, "update")

    override var next: Long
        get() = kept.getLong("next", 0)
        set(at) = kept.edit { putLong("next", at) }
    override var refused: String?
        get() = kept.getString("refused", null)
        set(version) = kept.edit { putString("refused", version) }
    override val recording get() = isRecording()
    override val visible get() = isVisible()

    override suspend fun latest(): String = withContext(Dispatchers.IO) {
        get(LATEST, "application/vnd.github+json") { String(it.inputStream.readNBytes(MOST_TEXT)) }
    }

    override suspend fun load(release: Release, onBytes: (Long) -> Unit): File = withContext(Dispatchers.IO) {
        clean()
        folder.mkdirs()
        val file = File(folder, "laras.apk")
        val hash = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        get(release.url, "application/octet-stream") { connection ->
            connection.inputStream.use { from ->
                file.outputStream().use { to ->
                    val part = ByteArray(64 * 1024)
                    var told = 0L
                    while (true) {
                        ensureActive()
                        val n = from.read(part)
                        if (n < 0) break
                        bytes += n
                        if (bytes > release.size) throw IOException("too long")
                        to.write(part, 0, n)
                        hash.update(part, 0, n)
                        if (bytes - told >= STEP) {
                            told = bytes
                            withContext(Dispatchers.Main) { onBytes(told) }
                        }
                    }
                }
            }
        }
        if (hash.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
            clean()
            PacketLog.note("update: not what github has")
            throw IOException("not what GitHub has")
        }
        file
    }

    private inline fun <T> get(url: String, accept: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = WAIT_MS
            connection.readTimeout = WAIT_MS
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", "Laras") // or it would name the phone
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("answer ${connection.responseCode}")
            return read(connection)
        } finally {
            connection.disconnect()
        }
    }

    override fun clean() {
        folder.deleteRecursively()
    }

    override fun mayInstall() = app.packageManager.canRequestPackageInstalls()

    override fun askToInstall() {
        val page = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", app.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(page) }.onFailure { PacketLog.note("update: no settings, ${it.javaClass.simpleName}") }
    }

    override suspend fun install(file: File): Installed {
        val answer = CompletableDeferred<Installed>()
        var session = -1
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -2) != session) return // of an attempt before this one
                when (val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_SUCCESS -> Unit
                    PackageInstaller.STATUS_FAILURE_ABORTED -> answer.complete(Installed.Refused)
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val question = i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (question == null || runCatching { app.startActivity(question) }.isFailure) answer.complete(Installed.Failed)
                    }
                    else -> {
                        PacketLog.note("update: not installed, status $status")
                        answer.complete(Installed.Failed)
                    }
                }
            }
        }
        app.registerReceiver(receiver, IntentFilter(ANSWER), Context.RECEIVER_NOT_EXPORTED)
        try {
            val installer = app.packageManager.packageInstaller
            withContext(Dispatchers.IO) {
                installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    setSize(file.length())
                }
                session = installer.createSession(params)
                installer.openSession(session).use { s ->
                    s.openWrite("laras", 0, file.length()).use { to ->
                        file.inputStream().use { it.copyTo(to) }
                        s.fsync(to)
                    }
                    // Android adds its answer to the intent, so it has to be mutable.
                    val tell = PendingIntent.getBroadcast(app, session, Intent(ANSWER).setPackage(app.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    s.commit(tell.intentSender)
                }
            }
            return answer.await()
        } catch (e: IOException) {
            PacketLog.note("update: not handed over, ${e.javaClass.simpleName}")
            return Installed.Failed
        } catch (e: SecurityException) {
            PacketLog.note("update: refused, ${e.javaClass.simpleName}")
            return Installed.Failed
        } finally {
            app.unregisterReceiver(receiver)
        }
    }
}
