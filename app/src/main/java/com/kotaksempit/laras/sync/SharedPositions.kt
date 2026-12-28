package com.kotaksempit.laras.sync

import com.kotaksempit.laras.data.Point

/** The phone's [positions], for the run of one watch at a time. */
class SharedPositions(private val positions: Positions) {
    private var holder: Positions? = null

    fun forOneWatch(): Positions = object : Positions {
        /** Held from here until [stop], also if this fails. */
        override suspend fun start(onPoint: (Point) -> Unit): Boolean {
            synchronized(this@SharedPositions) {
                if (holder != null && holder !== this) return false
                holder = this
            }
            return positions.start(onPoint)
        }

        override fun stop() = synchronized(this@SharedPositions) {
            if (holder === this) {
                positions.stop()
                holder = null
            }
        }
    }
}
