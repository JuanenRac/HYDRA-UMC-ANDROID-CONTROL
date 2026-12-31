// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/RobotViewModelSendAtomicCommandTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import com.hydraumc.control.model.HydraState
import com.hydraumc.control.network.HydraApiClient
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * Found while auditing the code:
 * RobotViewModel.sendAtomicCommand()'s optimistic-mutate-then-rollback-on-
 * failure flow and its combinedWith fan-out have no test at all, unlike
 * other parts of this app (kinematics, state parsing, updates) that
 * already do. Real coverage against a real (if local) HTTP server
 * ([MockWebServer]) - never a mocked [HydraApiClient] - exercised via
 * `sendCommand("play")`, a real, server-supported command a real screen's
 * button actually wires to, the same convention HYDRA-UMC-DSI's own
 * robot_view_model_test.dart already uses for its own (Flutter) port of
 * this exact optimistic-mutate/rollback machinery.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RobotViewModelSendAtomicCommandTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        MainDispatcherSwap.set()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        try {
            if (::server.isInitialized) server.shutdown()
        } finally {
            MainDispatcherSwap.reset()
        }
    }

    /** Two real robots, robot 1 combinedWith robot 2, both initially idle. */
    private fun rawStateWith(robot1Playing: Boolean, robot2Playing: Boolean): HydraState {
        val json = """
            {
              "activeControllerId": "c1",
              "controllers": [
                {
                  "id": "c1",
                  "robots": [
                    {"id": 1, "playbackState": {"isPlaying": $robot1Playing}, "joints": {"j1": 0, "j2": 0, "j3": 0, "j4": 0, "j5": 0, "j6": 0}, "combinedWith": [2]},
                    {"id": 2, "playbackState": {"isPlaying": $robot2Playing}, "joints": {"j1": 0, "j2": 0, "j3": 0, "j4": 0, "j5": 0, "j6": 0}, "combinedWith": [1]}
                  ]
                }
              ]
            }
        """.trimIndent()
        return HydraState(JSONObject(json))
    }

    private fun newViewModel(): RobotViewModel {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = RobotViewModel(application, EmptyAuthStore)
        viewModel.apiClient = HydraApiClient("127.0.0.1", server.port)
        viewModel.connectionState.value = com.hydraumc.control.network.WsStatus.CONNECTED
        viewModel.state = rawStateWith(robot1Playing = false, robot2Playing = false)
        viewModel.selectedRobotId.value = 1
        return viewModel
    }

    /** Polls a real, observable side effect instead of racing a background
     * coroutine dispatched onto a real Dispatchers.IO thread by
     * HydraApiClient's own withContext(Dispatchers.IO) - the request
     * really leaves this process over a real loopback socket. */
    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertTrue("condition not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun `play mutates both the target robot and its combinedWith sibling optimistically`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()

        viewModel.sendCommand("play")

        // Optimistic: applied to the UI state synchronously, before the
        // network round-trip even starts.
        assertTrue(viewModel.state.robotById(1)!!.isPlaying)
        assertTrue(viewModel.state.robotById(2)!!.isPlaying)
    }

    @Test
    fun `play sends the real POST to the real per-robot command endpoint`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()

        viewModel.sendCommand("play")

        val request = server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("POST", request?.method)
        assertEquals("/api/robot/1/command", request?.path)
        val body = JSONObject(request!!.body.readUtf8())
        assertEquals("play", body.getString("command"))
    }

    @Test
    fun `a successful send clears lastError and never rolls back`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()

        viewModel.sendCommand("play")
        waitUntil { viewModel.lastError.value == null && server.requestCount >= 1 }

        assertTrue(viewModel.state.robotById(1)!!.isPlaying)
        assertTrue(viewModel.state.robotById(2)!!.isPlaying)
    }

    @Test
    fun `a failed send rolls back both the target robot and its combinedWith sibling`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("server error"))
        val viewModel = newViewModel()

        viewModel.sendCommand("play")

        // Real rollback happens asynchronously, after the real failed
        // response comes back - poll for the real, observable outcome
        // instead of a fixed sleep.
        waitUntil { viewModel.lastError.value != null }

        assertFalse("robot 1 must be rolled back to not-playing", viewModel.state.robotById(1)!!.isPlaying)
        assertFalse("robot 2 (combinedWith) must be rolled back too", viewModel.state.robotById(2)!!.isPlaying)
    }

    @Test
    fun `a non-combined command like jogJ1 never propagates to the combinedWith sibling`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()

        viewModel.jogJ1(direction = 1, jogStep = 5.0)

        // Real, observable mutation on the target robot only.
        assertEquals(5.0, viewModel.state.robotById(1)!!.joints.optDouble("j1", 0.0), 0.001)
        // jog is per-axis/per-slot - it only ever makes sense for the one
        // robot being controlled, never propagated to combinedWith. Robot
        // 2's own j1 must stay at its real default - `joints` itself may
        // get lazily created as a side effect of unrelated Compose-state
        // derivation reading every robot's own `.joints` getter, so the
        // real, meaningful check is the VALUE, not whether that key exists.
        assertEquals(0.0, viewModel.state.robotById(2)!!.joints.optDouble("j1", 0.0), 0.001)

        val request = server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("/api/robot/1/command", request?.path)
    }

    @Test
    fun `turning the base of a generic arm sends the position its joints give`() {
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }
        val viewModel = newViewModel()
        viewModel.state.robotById(1)!!.setJoint("j2", -45.0)
        viewModel.state.robotById(1)!!.setJoint("j3", 45.0)

        viewModel.jogJ1(direction = 1, jogStep = 5.0)

        val first = JSONObject(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()).getJSONObject("params")
        assertTrue(first.getBoolean("absolute"))
        assertEquals(5.0, first.getJSONObject("joints").getDouble("j1"), 0.001)
        assertTrue(viewModel.state.robotById(1)!!.posAxis("y") > 0.0)
    }

    @Test
    fun `when the chosen robot disappears no other one takes the controls`() {
        val viewModel = newViewModel()
        viewModel.selectedRobotId.value = 2
        val rest = HydraState(JSONObject("""{"activeControllerId":"c1","controllers":[{"id":"c1","robots":[{"id":1}]}]}"""))

        viewModel.applyState(rest)
        viewModel.applyState(rest)
        viewModel.jogXYZ("robot", 1, 0, 0, 5.0)

        assertEquals(null, viewModel.selectedRobotId.value)
        assertEquals(0, server.requestCount)
    }

    /** Same 2 combined robots as newViewModel(), but already mid-flight
     * (isPlaying=true on both) - the real precondition for a "cancel an
     * in-flight order" test, as opposed to every test above's own
     * starting-from-idle "play" scenario. */
    private fun newViewModelAlreadyPlaying(): RobotViewModel {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = RobotViewModel(application, EmptyAuthStore)
        viewModel.apiClient = HydraApiClient("127.0.0.1", server.port)
        viewModel.connectionState.value = com.hydraumc.control.network.WsStatus.CONNECTED
        viewModel.state = rawStateWith(robot1Playing = true, robot2Playing = true)
        viewModel.selectedRobotId.value = 1
        return viewModel
    }

    // C08 (item #14 de la lista de pendientes): "cancelar una orden de
    // robot en curso" - hasta ahora sendCommand("stop") solo tenia
    // cobertura real partiendo de un robot YA idle (las pruebas de arriba
    // arrancan con isPlaying=false); ningun test partia de un robot
    // realmente EN VUELO y cancelaba esa orden real, el escenario real que
    // "un pedido en curso" describe.
    @Test
    fun `stop cancels an in-flight order optimistically on both the target robot and its combinedWith sibling`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModelAlreadyPlaying()

        viewModel.sendCommand("stop")

        // Optimistic: the in-flight order is cancelled in the UI
        // synchronously, before the network round-trip even starts -
        // mirrors the existing "play mutates ... optimistically" test's
        // own timing assertion, just for the opposite transition.
        assertFalse("robot 1's in-flight order must be cancelled immediately", viewModel.state.robotById(1)!!.isPlaying)
        assertFalse("the combinedWith sibling's order must be cancelled too", viewModel.state.robotById(2)!!.isPlaying)
    }

    @Test
    fun `stop sends the real POST command=stop to the real per-robot command endpoint`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModelAlreadyPlaying()

        viewModel.sendCommand("stop")

        val request = server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals("POST", request?.method)
        assertEquals("/api/robot/1/command", request?.path)
        val body = JSONObject(request!!.body.readUtf8())
        assertEquals("stop", body.getString("command"))
    }

    @Test
    fun `a failed cancel rolls the in-flight order back to still-playing on both robots`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("server error"))
        val viewModel = newViewModelAlreadyPlaying()

        viewModel.sendCommand("stop")

        // Real rollback happens asynchronously, after the real failed
        // response comes back - if a cancel request itself fails, the real
        // robot never actually stopped, so the UI must not keep showing it
        // as idle.
        // The error is published before the rollback is applied, so wait for both
        // robots to be playing again instead of asserting right after the error.
        waitUntil {
            viewModel.lastError.value != null &&
                viewModel.state.robotById(1)?.isPlaying == true &&
                viewModel.state.robotById(2)?.isPlaying == true
        }

        assertTrue("robot 1 must be rolled back to still-playing - the cancel never actually reached the robot", viewModel.state.robotById(1)!!.isPlaying)
        assertTrue("the combinedWith sibling must be rolled back too", viewModel.state.robotById(2)!!.isPlaying)
    }

    @Test
    fun `PLAY sends nothing while the trajectory is paused, and starting from point 1 is a separate call`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()
        viewModel.state.robotById(1)!!.setPlaying(true)
        viewModel.state.robotById(1)!!.setPaused(true)

        viewModel.sendCommand("play")
        assertEquals(null, server.takeRequest(300, TimeUnit.MILLISECONDS))

        viewModel.restartFromFirstPoint()
        assertEquals("play", JSONObject(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()).getString("command"))
    }

    @Test
    fun `a second touch on pause does not continue the trajectory`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}").setHeadersDelay(2, TimeUnit.SECONDS))
        val viewModel = newViewModel()
        viewModel.state.robotById(1)!!.setPlaying(true)

        viewModel.sendCommand("pause")
        viewModel.sendCommand("pause")

        val first = JSONObject(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8())
        assertTrue(first.getJSONObject("params").getBoolean("paused"))
        assertEquals(null, server.takeRequest(3, TimeUnit.SECONDS))
        assertTrue(viewModel.state.robotById(1)!!.isPaused)
    }

    @Test
    fun `on data that is not live nothing moves and STOP still goes out`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()
        viewModel.applyState(viewModel.state, isFromCache = true)
        viewModel.connectionState.value = com.hydraumc.control.network.WsStatus.DISCONNECTED

        viewModel.sendCommand("play")
        viewModel.jogJ1(direction = 1, jogStep = 5.0)
        assertEquals(null, server.takeRequest(300, TimeUnit.MILLISECONDS))

        viewModel.sendCommand("stop")
        assertEquals("stop", JSONObject(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()).getString("command"))
    }

    @Test
    fun `a base beyond the range of the app is never pulled back by a turn`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val viewModel = newViewModel()
        val robot = viewModel.state.robotById(1)!!
        robot.raw.put("model", JogPlanner.PAROL6)
        robot.setJoint("j1", 150.0)

        viewModel.jogJ1(direction = 1, jogStep = 1.0)
        assertEquals(null, server.takeRequest(300, TimeUnit.MILLISECONDS))

        viewModel.jogJ1(direction = -1, jogStep = 1.0)
        val params = JSONObject(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()).getJSONObject("params")
        assertEquals(149.0, params.getJSONObject("joints").getDouble("j1"), 0.001)
    }

    @Test
    fun `the question before a move can name every combined robot`() {
        val viewModel = newViewModel()

        assertEquals(listOf("Robot 1", "Robot 2"), viewModel.movingRobotNames(1))
    }
}
