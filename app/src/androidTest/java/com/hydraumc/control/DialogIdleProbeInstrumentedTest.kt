package com.hydraumc.control

import android.app.Application
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hydraumc.control.network.AuthStore
import com.hydraumc.control.network.UserProfile
import org.junit.Test
import org.junit.runner.RunWith

/** TEMPORARY probe: what the dialogs cost on a real Android while nobody touches them. */
@RunWith(AndroidJUnit4::class)
class DialogIdleProbeInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val store = object : AuthStore {
        override suspend fun loadAuth() = UserProfile("", "", "", rememberMe = false, isLoggedIn = false)
        override suspend fun saveAuth(profile: UserProfile) {}
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    private fun changes() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    private fun measure(name: String, content: @Composable (RobotViewModel) -> Unit): String {
        val pkg = instrumentation.targetContext.packageName
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val model = RobotViewModel(activity.applicationContext as Application, store)
                activity.setContent { content(model) }
            }
            SystemClock.sleep(4_000)
            shell("dumpsys gfxinfo $pkg reset")
            val c0 = changes()
            val cpu0 = Process.getElapsedCpuTime()
            SystemClock.sleep(5_000)
            val cpu = Process.getElapsedCpuTime() - cpu0
            val c = changes() - c0
            val frames = Regex("Total frames rendered: (\\d+)").find(shell("dumpsys gfxinfo $pkg"))?.groupValues?.get(1)
            return "$name frames=$frames recompositions=$c cpuMs=$cpu"
        }
    }

    @Test
    fun report() {
        shell("settings put global animator_duration_scale 1.0")
        val lines = (1..2).flatMap {
            listOf(
                measure("old-shape") { OldShape() },
                measure("stop-button") { GlobalStopButton(it) },
                measure("estop-button") { EStopButton(it) },
                measure("profile+stop") { CompositionLocalProvider(LocalStopViewModel provides it) { UserProfileDialog(it, {}) } },
            )
        }
        throw AssertionError("PROBE " + lines.joinToString(" | "))
    }
}

@Composable
private fun OldShape() {
    val glow by rememberInfiniteTransition(label = "old").animateFloat(
        0.75f, 1f, infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse), label = "old-glow",
    )
    Text("STOP", Modifier.size(112.dp, 52.dp).background(Color.Red.copy(alpha = glow), RoundedCornerShape(26.dp)))
}
