// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/StopAndStaleGuardTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.hydraumc.control.contracts.WatchStopRestored
import com.hydraumc.control.model.HydraState
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.HydraApiException
import com.hydraumc.control.network.StateCache
import com.hydraumc.control.network.StopAllStatus
import com.hydraumc.control.network.WsStatus
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a pending STOP, old data and a change of server must never let through. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StopAndStaleGuardTest {

    private lateinit var server: MockWebServer
    private val application: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        MainDispatcherSwap.set()
        server = MockWebServer()
        server.start()
        disk { StateCache(application).clear() }
    }

    @After
    fun tearDown() {
        try {
            if (::server.isInitialized) server.shutdown()
        } finally {
            MainDispatcherSwap.reset()
        }
    }

    private fun tree(playing: Boolean = false) = HydraState(
        JSONObject(
            """{"activeControllerId":"c1","controllers":[{"id":"c1","robots":[
              {"id":1,"name":"Arm One","online":true,"enabled":true,"playbackState":{"isPlaying":$playing},"pos":{"x":1,"y":2,"z":3,"a":0,"b":0,"c":0}}
            ]}]}""",
        ),
    )

    private fun viewModel(): RobotViewModel {
        val model = RobotViewModel(application, EmptyAuthStore)
        model.apiClient = HydraApiClient("127.0.0.1", server.port).also { it.authToken = "tok" }
        model.connectionState.value = WsStatus.CONNECTED
        model.state = tree()
        model.selectedRobotId.value = 1
        return model
    }

    private fun waitUntil(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("condition not met within ${timeoutMs}ms", condition())
    }

    private fun text(id: Int) = application.getString(id)

    /** Work on the stored copy, bounded: a store that never answers fails the test instead of holding the whole run. */
    private fun <T> disk(block: suspend () -> T): T = runBlocking { withTimeout(10_000) { block() } }

    @Test
    fun `nothing starts while a STOP is not confirmed`() {
        val model = viewModel()
        model.stopAllStatus.value = StopAllStatus.NotConfirmed("no answer")

        model.sendCommand("play")

        assertEquals(text(R.string.error_stop_pending), model.lastError.value)
        assertFalse(model.state.robotById(1)!!.isPlaying)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a STOP that stopped no robot one by one is not a confirmed one`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        val model = viewModel()

        model.globalStop()
        waitUntil { model.stopAllStatus.value.let { it != null && it !is StopAllStatus.Sending } }

        assertEquals(WatchAlertStop.NOT_CONFIRMED, model.watchAlertInput().stop)
        model.dismissStopAllStatus()
        assertNotNull(model.stopAllStatus.value)
        val sent = server.requestCount
        model.sendCommand("play")
        assertEquals(text(R.string.error_stop_pending), model.lastError.value)
        assertEquals(sent, server.requestCount)
    }

    @Test
    fun `a change made on old data does not give them a new time`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        val model = viewModel()
        model.stateAtMs.value = 1_000L

        model.sendCommand("stop")
        waitUntil { server.requestCount == 1 && model.lastError.value != null }

        assertEquals(1_000L, model.stateAtMs.value)
        assertFalse(model.stateIsLive.value)
    }

    @Test
    fun `a job that ends in a change written into the same tree is announced`() {
        val model = viewModel()
        model.applyState(tree(playing = true))
        val robot = model.state.robotById(1)!!.raw.getJSONObject("playbackState")
        robot.put("isPlaying", false).put("isFinished", true)

        model.applyState(model.state, changedRobotIds = setOf(1))

        assertTrue(Notices.decode(NoticeLog(application).raw()).any { it.kind == NoticeKind.JOB_DONE })
    }

    @Test
    fun `PLAY waits until the server has taken the chosen work`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""[{"x":1,"y":2,"z":3}]"""))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}").setHeadersDelay(3, TimeUnit.SECONDS))
        val model = viewModel()

        model.selectWork(1, "cut.json")
        waitUntil { server.requestCount == 2 }
        model.sendCommand("play")

        assertEquals(text(R.string.error_work_loading), model.lastError.value)
        assertFalse(model.state.robotById(1)!!.isPlaying)
    }

    @Test
    fun `an answer of the server left behind does not arm a robot of the next one`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ttlMs":60000}""").setHeadersDelay(1, TimeUnit.SECONDS))
        val model = viewModel()

        model.setJogArmed(true)
        waitUntil { server.requestCount == 1 }
        model.leaveServer("elsewhere:3000")
        waitUntil { !model.accessBusy.value }

        assertTrue(model.jogArmedUntilMs.value.isEmpty())
    }

    @Test
    fun `the stored copy is shown only for its own server and is cleared on leaving it`() {
        val here = RobotViewModel(application, EmptyAuthStore).currentServerId
        disk { StateCache(application).saveState(tree().toJson().toString(), here) }

        val model = RobotViewModel(application, EmptyAuthStore)
        waitUntil { model.robots.value.isNotEmpty() }
        model.leaveServer("elsewhere:3000")

        assertTrue(model.robots.value.isEmpty())
    }

    @Test
    fun `the copy of another server is not shown`() {
        disk { StateCache(application).saveState(tree().toJson().toString(), "elsewhere:3000") }

        val model = RobotViewModel(application, EmptyAuthStore)
        waitUntil { model.authCheckComplete.value }
        Thread.sleep(500)

        assertTrue(model.robots.value.isEmpty())
    }

    @Test
    fun `signing out forgets the stored copy`() {
        val model = viewModel()
        disk { StateCache(application).saveState(tree().toJson().toString(), "a:1") }

        model.logout()

        waitUntil { disk { StateCache(application).loadState() } == null }
    }

    @Test
    fun `the watch is told of a stop restored after a restart`() {
        val model = viewModel()
        val sent = CopyOnWriteArrayList<WatchStopRestored>()
        model.watchStopRestoredSink = WatchStopRestoredSink { sent.add(it) }
        model.setWatchAlertsEnabled(true)

        model.onStopStateMessage(JSONObject("""{"type":"stop-state","state":{"software":"stopped","restoredAfterRestart":true}}"""))
        waitUntil { sent.size == 1 }
        model.leaveServer("elsewhere:3000")
        waitUntil { sent.size == 2 }

        assertEquals(listOf(true, false), sent.map { it.restored })
        assertFalse(model.serverStoppedAfterRestart.value)
    }

    @Test
    fun `STOP still reaches the server after going over to Bluetooth`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true,"stoppedCount":1,"failedCount":0,"persisted":true,"robots":[]}"""))
        val model = viewModel()

        model.releaseServerForBluetooth()
        model.globalStop()

        assertEquals("/api/stop-all", server.takeRequest(5, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun `a first connection that fails leaves the retry and keeps the automatic sign in`() {
        val closed = ServerSocket(0).use { it.localPort }
        val model = RobotViewModel(application, EmptyAuthStore)
        model.ipAddress.value = "127.0.0.1"
        model.port.value = closed.toString()
        var signInDropped = false

        model.connect(onInitialConnectFailed = { signInDropped = true })
        waitUntil { model.lastError.value != null && model.connectionState.value == WsStatus.DISCONNECTED }

        assertFalse(signInDropped)
    }

    @Test
    fun `a STOP request of the widget is taken once`() {
        val intent = GlobalStopRequest.stamp(application, Intent())

        assertTrue(GlobalStopRequest.take(application, intent))
        assertFalse(GlobalStopRequest.take(application, intent))
    }

    @Test
    fun `the latched global stop is not called safe mode`() {
        val refusal = HydraApiException("x", httpCode = 423, serverCode = "global-stop-latched")

        assertFalse(refusal.isRobotDisabled)
        assertEquals(application.getString(R.string.error_global_stop_latched, "play"), CommandErrorText.describe(application, "play", refusal))
    }
}
