// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/StopPulseTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two STOP buttons pulse for as long as they are on screen, so the pulse must only repaint them: no recomposition on each frame. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xhdpi")
class StopPulseTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun recompositions() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    private fun pulseWithoutRecomposing(button: @Composable (RobotViewModel) -> Unit) {
        val model = RobotViewModel(ApplicationProvider.getApplicationContext<Application>(), EmptyAuthStore)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent { button(model) }
        composeTestRule.mainClock.advanceTimeBy(500)
        val before = recompositions()
        composeTestRule.mainClock.advanceTimeBy(1_500)
        assertEquals(before, recompositions())
    }

    @Test
    fun theStopOfTheTopBarPulsesWithoutRecomposing() = pulseWithoutRecomposing { GlobalStopButton(it) }

    @Test
    fun theEmergencyStopPulsesWithoutRecomposing() = pulseWithoutRecomposing { EStopButton(it) }
}
