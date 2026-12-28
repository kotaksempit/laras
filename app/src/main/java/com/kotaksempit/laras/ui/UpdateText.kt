package com.kotaksempit.laras.ui

import com.kotaksempit.laras.update.UpdateState

/** Below `check for updates`. */
fun updateNote(state: UpdateState): String = when (state) {
    UpdateState.Unknown -> "laras asks github once a day"
    UpdateState.Checking -> "asking github…"
    UpdateState.UpToDate -> "this is the newest version"
    UpdateState.NoAnswer -> "github did not answer. try again later"
    is UpdateState.Of -> "version ${state.release.version} is there"
}

/** Below the title of the panel. [own]: the version that is installed. */
fun updateLine(state: UpdateState.Of, own: String): String = when (state) {
    is UpdateState.Offered -> "you have $own"
    is UpdateState.Allow -> "android wants to know first whether laras may install its updates. turn that on, then come back"
    is UpdateState.Loading -> "downloading, ${state.bytes / 1_000_000} of ${state.release.size / 1_000_000} MB"
    is UpdateState.Ready -> if (state.held) "downloaded. install it after your run" else "downloaded. android asks you before it installs it"
    is UpdateState.Failed -> "the update did not work. try again"
}
