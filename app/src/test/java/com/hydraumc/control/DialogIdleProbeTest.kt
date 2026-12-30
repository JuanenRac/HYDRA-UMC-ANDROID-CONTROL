package com.hydraumc.control

import android.app.Application
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.window.Dialog
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.IdlingPolicies
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** TEMPORARY probe: which part keeps the two dialogs from becoming idle. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xhdpi")
class DialogIdleProbeTest {

    @get:Rule
    val rule = createComposeRule()

    private var measures = 0

    private val counted = Modifier.layout { m, c ->
        measures++
        val p = m.measure(c)
        layout(p.width, p.height) { p.place(0, 0) }
    }

    private fun changes() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }

    private fun probe(name: String, content: @Composable () -> Unit) {
        IdlingPolicies.setMasterPolicyTimeout(8, TimeUnit.SECONDS)
        rule.mainClock.autoAdvance = false
        val out = StringBuilder("PROBE $name:")
        rule.setContent { content() }
        repeat(30) { i ->
            rule.mainClock.advanceTimeByFrame()
            if (i % 5 == 4) out.append(" [f${i + 1} m=$measures c=${changes()}]")
        }
        rule.mainClock.autoAdvance = true
        val idle = runCatching { rule.waitForIdle() }
        out.append(" auto: m=$measures c=${changes()} idle=${idle.isSuccess}")
        throw AssertionError(out.toString())
    }

    private fun model() = RobotViewModel(ApplicationProvider.getApplicationContext<Application>(), EmptyAuthStore)

    @Test fun a_alertOutlined() = probe("alert+outlined") { AlertDialog({}, {}, text = { OutlinedTextField("", {}, counted) }) }
    @Test fun b_dialogOutlined() = probe("dialog+outlined") { Dialog({}) { OutlinedTextField("", {}, counted) } }
    @Test fun c_outlinedAlone() = probe("outlined alone") { OutlinedTextField("", {}, counted) }
    @Test fun d_alertBasic() = probe("alert+basic") { AlertDialog({}, {}, text = { BasicTextField("", {}, counted) }) }
    @Test fun e_alertFilled() = probe("alert+filled") { AlertDialog({}, {}, text = { TextField("", {}, counted) }) }
    @Test fun f_alertText() = probe("alert+text") { AlertDialog({}, {}, text = { Text("x", counted) }) }
    @Test fun g_profile() { val vm = model(); probe("profile") { UserProfileDialog(vm, {}) } }
    @Test fun h_voice() { val vm = model(); probe("voice") { VoiceAssistantDialog(vm, {}, {}) } }
}
