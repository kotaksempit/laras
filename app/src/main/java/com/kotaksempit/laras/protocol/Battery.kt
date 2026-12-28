package com.kotaksempit.laras.protocol

/** The least level for each number of bars, as in Casio's app. */
class BatteryScale(
    private val five: Int, private val four: Int, private val three: Int, private val two: Int,
    /** Below this it should be charged soon. */
    private val low: Int,
    private val valid: IntRange, private val except: Int,
) {
    /** 1 to 5; null if [level] is not one that Casio's app takes seriously. */
    fun bars(level: Int): Int? = when {
        level !in valid || level == except -> null
        level >= five -> 5
        level >= four -> 4
        level >= three -> 3
        level >= two -> 2
        else -> 1
    }

    fun isLow(level: Int): Boolean = bars(level) != null && level < low
}
