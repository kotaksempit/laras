package com.kotaksempit.laras.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kotaksempit.laras.protocol.Profile
import java.time.LocalDate

/** What is being typed on the profile page, over what is stored. Not saveable: saved screen state is not ours to protect. */
class ProfileEditor(stored: Profile) {
    var held by mutableStateOf(stored)
        private set
    var draft by mutableStateOf(profileDraft(stored))
        private set

    /** Back was pressed with changes not saved. */
    var leaving by mutableStateOf(false)
        private set

    val changed: Boolean get() = draft != profileDraft(held)

    /** What is stored now; leaves alone what is being typed. */
    fun show(p: Profile) {
        if (!changed) take(p)
    }

    private fun take(p: Profile) {
        held = p
        draft = profileDraft(p)
    }

    fun edit(new: ProfileDraft) {
        draft = new
        leaving = false
    }

    /** True if the page may close. */
    fun back(): Boolean {
        if (!changed || leaving) return true
        leaving = true
        return false
    }

    fun stay() {
        leaving = false
    }

    /** Stores what was changed here, and only that. [store] applies a change to what is stored by now, and returns that. */
    suspend fun save(today: LocalDate, store: suspend ((Profile) -> Profile) -> Profile) {
        val from = held
        val wanted = parseProfile(draft, from, today) ?: return
        take(store { now -> merge(wanted, from, now) })
        leaving = false
    }

    /** [now] with what differs between [from] and [wanted]; the date of birth counts as one. */
    private fun merge(wanted: Profile, from: Profile, now: Profile): Profile {
        fun <T> pick(of: (Profile) -> T) = of(if (of(wanted) != of(from)) wanted else now)
        val (year, month, day) = pick { Triple(it.year, it.month, it.day) }
        return now.copy(
            female = pick { it.female }, rightWrist = pick { it.rightWrist },
            height = pick { it.height }, weight = pick { it.weight },
            year = year, month = month, day = day,
        )
    }
}
