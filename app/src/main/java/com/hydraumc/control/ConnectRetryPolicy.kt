// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - How far apart a failed first connection is tried again
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

/** The wait before the next try of a connection that failed: 5 s, then twice as long each time, never more than a minute. */
object ConnectRetryPolicy {
    const val FIRST_MS = 5_000L
    const val LONGEST_MS = 60_000L

    /** The wait before try number [attempt] (0 is the first retry). */
    fun delayMs(attempt: Int): Long = (FIRST_MS shl attempt.coerceIn(0, 4)).coerceAtMost(LONGEST_MS)
}
