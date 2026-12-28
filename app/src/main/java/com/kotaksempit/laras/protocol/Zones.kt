package com.kotaksempit.laras.protocol

import kotlinx.serialization.Serializable

/** Whether a city has summer time now: as its rules say, or as set by hand. */
@Serializable
enum class SummerTime { Auto, On, Off }

/** What a watch shows, in numbers of cities. */
@Serializable
data class Zones(
    /** Where the phone is. */
    val home: Int,
    val world: Int,
    /** The main dial shows the [world] city, and the small one [home]. Only with two dials. */
    val worldOnMain: Boolean = false,
    val homeSummer: SummerTime = SummerTime.Auto,
    val worldSummer: SummerTime = SummerTime.Auto,
)

/** What to change of [Zones]; null leaves a thing as it is. */
@Serializable
data class ZoneEdits(val worldOnMain: Boolean? = null, val homeSummer: SummerTime? = null, val worldSummer: SummerTime? = null)
