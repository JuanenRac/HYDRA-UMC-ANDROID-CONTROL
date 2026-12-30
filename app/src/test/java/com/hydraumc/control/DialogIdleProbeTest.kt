package com.hydraumc.control

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DialogIdleProbeTest {
    @get:Rule
    val rule = createComposeRule()

    private fun changes() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    @Test
    fun oldShape() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val glow by rememberInfiniteTransition().animateFloat(0.75f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse))
            Text("x", Modifier.background(Color.Red.copy(alpha = glow)))
        }
        rule.mainClock.advanceTimeBy(500)
        val before = changes()
        rule.mainClock.advanceTimeBy(1_500)
        throw AssertionError("PROBE old shape recompositions=${changes() - before}")
    }
}
