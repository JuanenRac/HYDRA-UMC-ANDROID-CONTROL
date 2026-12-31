// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - PLAY confirmation rules tests
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayConfirmationTest {
    @Test fun `PLAY asks first when the option is on`() {
        assertTrue(PlayConfirmation.needed(askBeforePlay = true, movingRobots = 1))
    }

    @Test fun `PLAY does not ask when the person turned the option off and one robot moves`() {
        assertFalse(PlayConfirmation.needed(askBeforePlay = false, movingRobots = 1))
    }

    @Test fun `PLAY always asks when combined robots move too`() {
        assertTrue(PlayConfirmation.needed(askBeforePlay = false, movingRobots = 2))
    }

    @Test fun `PLAY is off while a trajectory is running or paused`() {
        assertTrue(PlayConfirmation.allowed(isPlaying = false, isPaused = false))
        assertFalse(PlayConfirmation.allowed(isPlaying = true, isPaused = false))
        assertFalse(PlayConfirmation.allowed(isPlaying = true, isPaused = true))
        assertFalse(PlayConfirmation.allowed(isPlaying = false, isPaused = true))
    }

    @Test fun `the speed is shown as a whole percent and a damaged value is 0`() {
        assertEquals(250, PlayConfirmation.speedPercent(250.0))
        assertEquals(13, PlayConfirmation.speedPercent(12.5))
        assertEquals(0, PlayConfirmation.speedPercent(Double.NaN))
        assertEquals(0, PlayConfirmation.speedPercent(Double.POSITIVE_INFINITY))
        assertEquals(0, PlayConfirmation.speedPercent(-5.0))
    }
}
