// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/androidTest/java/com/hydraumc/control/DialogsInstrumentedTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hydraumc.control.network.AuthStore
import com.hydraumc.control.network.UserProfile
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The profile and voice assistant dialogs, with the STOP they carry, on a real Android: Robolectric cannot draw them, a text field inside a dialog
 * window never becomes idle there.
 */
@RunWith(AndroidJUnit4::class)
class DialogsInstrumentedTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val emptyStore = object : AuthStore {
        override suspend fun loadAuth() = UserProfile("", "", "", rememberMe = false, isLoggedIn = false)
        override suspend fun saveAuth(profile: UserProfile) {}
    }

    private val application = ApplicationProvider.getApplicationContext<Application>()

    private fun show(content: @Composable (RobotViewModel) -> Unit) {
        lateinit var model: RobotViewModel
        composeTestRule.runOnUiThread { model = RobotViewModel(application, emptyStore) }
        composeTestRule.setContent { CompositionLocalProvider(LocalStopViewModel provides model) { content(model) } }
        composeTestRule.waitForIdle()
        assertTrue("no STOP in the dialog", composeTestRule.onAllNodesWithTag(WINDOW_STOP_TAG).fetchSemanticsNodes().isNotEmpty())
    }

    private fun assertShown(id: Int) {
        val text = application.getString(id)
        assertTrue("the text '$text' is not on the screen", composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theProfileDialogAsksForTheAccountFields() {
        show { UserProfileDialog(it, onDismiss = {}) }
        assertShown(R.string.user_profile_title)
        assertShown(R.string.username_label)
        assertShown(R.string.password_label)
        assertShown(R.string.email_label)
    }

    @Test
    fun theVoiceAssistantDialogExplainsItselfAndOffersTheInput() {
        show { VoiceAssistantDialog(it, onStartVoiceRecognition = {}, onDismiss = {}) }
        assertShown(R.string.voice_assistant_title)
        assertShown(R.string.voice_assistant_hint)
        assertShown(R.string.voice_assistant_input_label)
    }
}
