package com.hydraumc.control

import android.app.Application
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
        val lines = listOf(
            measure("empty") { Text("x") },
            measure("alert+field") { AlertDialog({}, {}, text = { OutlinedTextField("", {}) }) },
            measure("profile") { UserProfileDialog(it, {}) },
            measure("voice") { VoiceAssistantDialog(it, {}, {}) },
            measure("stop-button") { GlobalStopButton(it) },
            measure("profile+stop") { CompositionLocalProvider(LocalStopViewModel provides it) { UserProfileDialog(it, {}) } },
        )
        throw AssertionError("PROBE " + lines.joinToString(" | "))
    }
}
