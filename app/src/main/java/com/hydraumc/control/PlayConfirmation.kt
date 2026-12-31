// =============================================================================
// HYDRA-UMC CONTROL - When PLAY asks first
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import kotlin.math.roundToInt

/**
 * The rules of the confirmation before PLAY starts a trajectory: it asks when the person left the option on
 * (it is on until they turn it off) and the robot is not already playing (a robot that is playing or paused
 * is resumed or restarted from the console it is already on, with no new trajectory to confirm).
 */
object PlayConfirmation {
    /** PLAY starts at point 1, so it is off while a trajectory is running or paused. */
    fun allowed(isPlaying: Boolean, isPaused: Boolean): Boolean = !isPlaying && !isPaused

    /** Asks when the person wants it, and always when more than one robot is going to move. */
    fun needed(askBeforePlay: Boolean, movingRobots: Int): Boolean = askBeforePlay || movingRobots > 1

    /** The speed of the robot as a whole percent for the summary; a value that is not a number or is negative is 0. */
    fun speedPercent(speed: Double): Int = if (speed.isNaN() || speed.isInfinite() || speed < 0.0) 0 else speed.roundToInt()
}
