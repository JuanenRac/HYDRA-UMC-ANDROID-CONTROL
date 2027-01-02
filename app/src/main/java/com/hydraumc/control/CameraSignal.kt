// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Whether the camera picture on screen is live
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

/** What the camera screen can say about the picture it shows. */
sealed interface CameraSignal {
    /** No picture has arrived yet. */
    data object Waiting : CameraSignal

    data object Live : CameraSignal

    /** The last picture is [ageSeconds] old: it is not what the camera sees now. */
    data class Lost(val ageSeconds: Long) : CameraSignal

    companion object {
        const val LOST_AFTER_MS = 3_000L
        const val CHECK_MS = 1_000L

        fun of(lastFrameAtMs: Long?, nowMs: Long): CameraSignal = when {
            lastFrameAtMs == null -> Waiting
            nowMs - lastFrameAtMs > LOST_AFTER_MS -> Lost((nowMs - lastFrameAtMs) / 1000)
            else -> Live
        }
    }
}
