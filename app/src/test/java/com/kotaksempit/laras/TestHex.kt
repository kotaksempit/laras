package com.kotaksempit.laras

fun hex(s: String): ByteArray =
    s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }
