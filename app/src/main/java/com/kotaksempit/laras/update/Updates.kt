package com.kotaksempit.laras.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface UpdateState {
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object NoAnswer : UpdateState

    /** There is a newer [release]. */
    sealed interface Of : UpdateState { val release: Release }
    data class Offered(override val release: Release) : Of
    /** Android has to be told first that this app may install its updates. */
    data class Allow(override val release: Release) : Of
    data class Loading(override val release: Release, val bytes: Long) : Of
    /** Downloaded and checked. [held]: not to be installed now, as a run is being recorded. */
    data class Ready(override val release: Release, val file: File, val held: Boolean = false) : Of
    data class Failed(override val release: Release) : Of
}

enum class Installed { Refused, Failed }

/** What [Updates] needs from the phone. */
interface UpdatePhone {
    /** When to ask GitHub again, and the version not wanted. Both are kept. */
    var next: Long
    var refused: String?
    /** Whether the path of a run is being recorded: installing would end that. */
    val recording: Boolean
    val visible: Boolean

    @Throws(IOException::class) suspend fun latest(): String
    /** The app of [release], once it is known to be the one GitHub has. */
    @Throws(IOException::class) suspend fun load(release: Release, onBytes: (Long) -> Unit): File
    /** Returns only if it was not installed: an update ends the app. */
    suspend fun install(file: File): Installed
    /** Removes what was downloaded. */
    fun clean()
    fun mayInstall(): Boolean
    fun askToInstall()
}

private const val HOUR_MS = 3_600_000L
private const val DAY_MS = 24 * HOUR_MS

/** Finds, downloads and installs a newer version than [own]. To be used on one thread. */
class Updates(private val own: Int, private val phone: UpdatePhone, private val scope: CoroutineScope, private val now: () -> Long) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state

    private val _open = MutableStateFlow(false)
    /** Whether the panel is to be seen. */
    val open: StateFlow<Boolean> = _open

    private var job: Job? = null

    private val idle get() = when (_state.value) {
        UpdateState.Checking, is UpdateState.Loading, is UpdateState.Allow, is UpdateState.Ready -> false
        else -> true
    }

    /** The main page is there: asks GitHub if that is due. */
    fun atHome() {
        val due = now() >= phone.next || phone.next > now() + DAY_MS // the clock was set back
        if (due && idle && !_open.value && !phone.recording) check(byOwner = false)
    }

    /** The owner asks for it. */
    fun check() {
        if (idle) check(byOwner = true) else if (_state.value is UpdateState.Of) _open.value = true
    }

    private fun check(byOwner: Boolean) {
        _state.value = UpdateState.Checking
        job = scope.launch {
            val release = try { readRelease(phone.latest()) } catch (_: IOException) { null }
            phone.next = now() + if (release == null) HOUR_MS else DAY_MS
            _state.value = when {
                release == null -> if (byOwner) UpdateState.NoAnswer else UpdateState.Unknown
                release.code > own -> UpdateState.Offered(release)
                else -> UpdateState.UpToDate
            }
            if (_state.value is UpdateState.Offered) _open.value = byOwner || release?.version != phone.refused
        }
    }

    fun update() {
        val release = (_state.value as? UpdateState.Of)?.takeIf { idle }?.release ?: return
        // Offered again if Android ends the app before this is through.
        phone.next = 0
        phone.refused = null
        if (phone.mayInstall()) load(release) else _state.value = UpdateState.Allow(release)
    }

    fun allow() = phone.askToInstall()

    /** The app is in front again, perhaps from Android's settings. */
    fun back() {
        val s = _state.value
        if (s is UpdateState.Allow && phone.mayInstall()) load(s.release)
    }

    private fun load(release: Release) {
        _state.value = UpdateState.Loading(release, 0)
        job = scope.launch {
            val file = try {
                phone.load(release) { _state.value = UpdateState.Loading(release, it) }
            } catch (_: IOException) {
                _state.value = UpdateState.Failed(release)
                return@launch
            }
            _state.value = UpdateState.Ready(release, file, held = phone.recording)
            if (phone.visible) install()
        }
    }

    /** Asks Android to install what was downloaded, anew if it was asked before. */
    fun install() {
        val ready = _state.value as? UpdateState.Ready ?: return
        val held = phone.recording
        _state.value = ready.copy(held = held)
        if (held) return
        val before = job
        job = scope.launch {
            if (phone.install(ready.file) == Installed.Failed) _state.value = UpdateState.Failed(ready.release)
        }
        before?.cancel()
    }

    /** Stops the download. */
    fun cancel() {
        val s = _state.value as? UpdateState.Loading ?: return
        job?.cancel()
        _state.value = UpdateState.Offered(s.release)
    }

    /** Not before there is a newer one. */
    fun notNow() {
        (_state.value as? UpdateState.Of)?.takeIf { it !is UpdateState.Loading }?.let { phone.refused = it.release.version }
        close()
    }

    /** Until tomorrow. A download is not closed but cancelled. */
    fun close() {
        val s = _state.value
        if (s is UpdateState.Loading) return
        _open.value = false
        if (s !is UpdateState.Of) return
        phone.next = now() + DAY_MS
        job?.cancel()
        phone.clean()
        _state.value = UpdateState.Offered(s.release)
    }
}
