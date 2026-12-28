package com.kotaksempit.laras.protocol

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MM_PER_INCH = 25.4
private const val G_PER_POUND = 453.59237

/**
 * The wearer, as kept in this app for all watches: in millimetres and grams, so that whole
 * centimetres, inches, kilograms and pounds all come back as they were. Must never be logged, or sent to anything but a watch.
 */
@Serializable
data class Person(
    val female: Boolean,
    val rightWrist: Boolean,
    val heightMm: Int,
    val weightG: Int,
    val year: Int,
    val month: Int,
    val day: Int,
) {
    override fun toString() = "Person(hidden)"
}

fun personOf(p: Profile): Person = Person(
    p.female, p.rightWrist,
    heightMm = if (p.feet) (p.height * MM_PER_INCH).roundToInt() else p.height * 10,
    weightG = if (p.pounds) (p.weight * G_PER_POUND).roundToInt() else p.weight * 1000,
    p.year, p.month, p.day,
)

/** This person in the units of [watch], which also gives what does not depend on the person. */
fun Person.on(watch: Profile): Profile = watch.copy(
    height = (heightMm / if (watch.feet) MM_PER_INCH else 10.0).roundToInt(),
    weight = (weightG / if (watch.pounds) G_PER_POUND else 1000.0).roundToInt(),
    female = female, rightWrist = rightWrist, year = year, month = month, day = day,
)

/** This person with what differs between [from] and [to]; the rest keeps its exact value. */
fun Person.edited(from: Profile, to: Profile): Person {
    val new = personOf(to)
    return new.copy(
        heightMm = if (from.height == to.height) heightMm else new.heightMm,
        weightG = if (from.weight == to.weight) weightG else new.weightG,
    )
}

/** What the app and the watch should hold from now on. */
class Merged(val person: Person, val profile: Profile)

/**
 * Brings the app's [person] and the profile [held] by a watch together. [last] is what this watch was last seen to
 * hold, so what differs from it was changed there; [sent] is what we wrote since without seeing whether it arrived.
 * The app counts where both changed. Null if neither knows anything.
 */
fun mergeProfile(person: Person?, last: Profile?, sent: Profile?, held: Profile): Merged? {
    if (person == null) return if (held.given) Merged(personOf(held), held) else null
    val mine = person.on(held)
    if (last == null || !last.given || !held.given) return Merged(person, mine)

    /** [of] from the app or from the watch. [still]: the watch holds the same as it did then. */
    fun <T> pick(of: (Profile) -> T, still: (Profile) -> Boolean = { of(it) == of(held) }): T {
        val before = if (sent == null || still(last)) last else sent
        val changedHere = of(person.on(before)) != of(before)
        return of(if (changedHere || still(before)) mine else held)
    }

    /** After a change of units the watch may have rounded differently. */
    fun near(converted: Boolean, before: Int, now: Int) = if (converted) abs(now - before) <= 1 else now == before
    val (year, month, day) = pick({ Triple(it.year, it.month, it.day) })
    val result = held.copy(
        female = pick({ it.female }), rightWrist = pick({ it.rightWrist }),
        height = pick({ it.height }) { near(it.feet != held.feet, it.withFeet(held.feet).height, held.height) },
        weight = pick({ it.weight }) { near(it.pounds != held.pounds, it.withPounds(held.pounds).weight, held.weight) },
        year = year, month = month, day = day,
    )
    return Merged(person.edited(mine, result), result)
}
