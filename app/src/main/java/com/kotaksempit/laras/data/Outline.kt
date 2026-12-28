package com.kotaksempit.laras.data

private const val SOLID = 128 // alpha from which a pixel is inside

/** The edge of a watch: corners from 0 to 1 across its picture, which is [aspect] times as wide as high. */
class Outline(val points: List<Pair<Float, Float>>, val aspect: Float)

/** The corners of the pixels along the longest edge in a picture, clockwise from its top left; [pixels] row by row, as ARGB. */
fun edge(pixels: IntArray, width: Int): List<Pair<Int, Int>> {
    val height = pixels.size / width
    fun solid(x: Int, y: Int) = x in 0 until width && y in 0 until height && pixels[y * width + x] ushr 24 >= SOLID
    val seen = BooleanArray(pixels.size) // pixels whose upper side has been walked along
    var longest = emptyList<Pair<Int, Int>>()
    for (startY in 0 until height) for (startX in 0 until width) {
        if (!solid(startX, startY) || solid(startX, startY - 1) || seen[startY * width + startX]) continue
        val points = mutableListOf<Pair<Int, Int>>()
        var x = startX
        var y = startY
        var dx = 1
        var dy = 0
        // The shape is always on the right hand.
        do {
            points += x to y
            if (dx == 1) seen[y * width + x] = true
            x += dx
            y += dy
            val aheadLeft = solid(x + (dx + dy - 1) / 2, y + (dy - dx - 1) / 2)
            val aheadRight = solid(x + (dx - dy - 1) / 2, y + (dy + dx - 1) / 2)
            if (aheadLeft) {
                dx = dy.also { dy = -dx }
            } else if (!aheadRight) {
                dx = -dy.also { dy = dx }
            }
        } while (x != startX || y != startY || dx != 1)
        if (points.size > longest.size) longest = points
    }
    return longest
}

/** Each point of a closed line in the middle of itself and [near] on both sides, which takes the steps out of it. */
fun smoothed(points: List<Pair<Int, Int>>, near: Int): List<Pair<Float, Float>> = points.indices.map { i ->
    val around = (i - near..i + near).map { points[it.mod(points.size)] }
    around.sumOf { it.first }.toFloat() / around.size to around.sumOf { it.second }.toFloat() / around.size
}
