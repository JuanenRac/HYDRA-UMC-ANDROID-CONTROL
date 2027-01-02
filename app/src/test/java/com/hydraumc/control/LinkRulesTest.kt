// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/LinkRulesTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.app.Application
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.hydraumc.control.contracts.AuditRecord
import com.hydraumc.control.contracts.WatchAppSettings
import com.hydraumc.control.model.HydraState
import com.hydraumc.control.model.StopStateNotice
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.HydraApiException
import com.hydraumc.control.network.PlainRemoteBlockedException
import com.hydraumc.control.network.SessionExpiry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** The rules of a bad link, of the stop that stays on and of the notice to the watch, against a loopback server. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkRulesTest {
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

    private fun jwt(json: String): String {
        fun part(s: String) = Base64.encodeToString(s.toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        return part("""{"alg":"none"}""") + "." + part(json) + ".sig"
    }

    private fun newViewModel(): RobotViewModel {
        val viewModel = RobotViewModel(ApplicationProvider.getApplicationContext<Application>(), EmptyAuthStore)
        viewModel.apiClient = HydraApiClient("127.0.0.1", server.port)
        viewModel.connectionState.value = com.hydraumc.control.network.WsStatus.CONNECTED
        viewModel.state = HydraState(
            JSONObject(
                """{"activeControllerId":"c1","controllers":[{"id":"c1","robots":[
                    {"id":1,"name":"R1","model":"Parol6","online":true,"enabled":true,
                     "joints":{"j1":0,"j2":-25,"j3":20,"j4":0,"j5":0,"j6":0},"pos":{"x":10,"y":20,"z":30,"a":1,"b":2,"c":3}}]}]}""",
            ),
        )
        viewModel.selectedRobotId.value = 1
        return viewModel
    }

    private fun waitUntil(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("condition not met within ${timeoutMs}ms", condition())
    }

    @Test
    fun `no jog leaves while a HOME is still unanswered`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}").setBodyDelay(1_500, TimeUnit.MILLISECONDS))
        val viewModel = newViewModel()
        viewModel.setHomeResetEnabled(true)

        viewModel.homeReset()
        viewModel.jogXYZ("robot", 1, 0, 0, 1.0)
        viewModel.jogJ1(direction = 1, jogStep = 1.0)
        Thread.sleep(600)

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `the global stop is released only with the switch on and as an administrator`() {
        val viewModel = newViewModel()
        viewModel.authTokenState.value = jwt("""{"role":"admin"}""")
        viewModel.setReleaseStopEnabled(false)
        viewModel.releaseGlobalStop()
        viewModel.setReleaseStopEnabled(true)
        viewModel.authTokenState.value = jwt("""{"role":"operator"}""")
        viewModel.releaseGlobalStop()
        assertEquals(0, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true}"""))
        viewModel.authTokenState.value = jwt("""{"role":"admin"}""")
        viewModel.globalStopOn.value = true
        viewModel.releaseGlobalStop()
        waitUntil { !viewModel.globalStopOn.value }

        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/api/stop-all/release", request.path)
        viewModel.setReleaseStopEnabled(false)
    }

    @Test
    fun `only a request that may have left is called unanswered`() {
        assertTrue(SendOutcome.mayHaveArrived(HydraApiException("cut", cause = SocketTimeoutException())))
        assertTrue(SendOutcome.mayHaveArrived(IOException("reset")))
        assertFalse(SendOutcome.mayHaveArrived(HydraApiException("no", httpCode = 500)))
        assertFalse(SendOutcome.mayHaveArrived(HydraApiException("no", cause = ConnectException())))
        assertFalse(SendOutcome.mayHaveArrived(PlainRemoteBlockedException("example.org")))
        assertFalse(SendOutcome.mayHaveArrived(IllegalStateException()))
    }

    @Test
    fun `the retries of a failed connection spread out and stop growing`() {
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), (0..5).map { ConnectRetryPolicy.delayMs(it) })
    }

    @Test
    fun `a picture that stopped coming is not called live`() {
        assertEquals(CameraSignal.Waiting, CameraSignal.of(null, 1_000))
        assertEquals(CameraSignal.Live, CameraSignal.of(1_000, 1_000 + CameraSignal.LOST_AFTER_MS))
        assertEquals(CameraSignal.Lost(5), CameraSignal.of(1_000, 6_000))
    }

    @Test
    fun `the 3D view accepts no certificate without the pinned one`() {
        assertFalse(ViewerCertificate.matches(null, "00".repeat(32)))
        assertFalse(ViewerCertificate.matches(null, ""))
    }

    @Test
    fun `an expired session is told apart from one that still serves`() {
        assertTrue(SessionExpiry.expired(jwt("""{"exp":1000}"""), nowSeconds = 2_000))
        assertFalse(SessionExpiry.expired(jwt("""{"exp":5000}"""), nowSeconds = 2_000))
        assertFalse(SessionExpiry.expired(jwt("""{"role":"admin"}"""), nowSeconds = 2_000))
        assertFalse(SessionExpiry.expired("not-a-token", nowSeconds = 2_000))
    }

    @Test
    fun `the stop that is on is read from the stop state`() {
        fun message(software: String) = JSONObject().put("type", "stop-state").put("state", JSONObject().put("software", software))
        assertEquals(true, StopStateNotice.globalStopOn(message("stopped")))
        assertEquals(false, StopStateNotice.globalStopOn(message("ready")))
        assertNull(StopStateNotice.globalStopOn(JSONObject().put("type", "settings")))
    }

    @Test
    fun `with the app closed the server is asked whether the stop was restored`() {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"type":"stop-state","schema":2,"state":{"software":"stopped","restoredAfterRestart":true}}""")
                }

                // answered, or the server could not shut down at the end of the test
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, null)
                }
            }),
        )
        val restored = runBlocking { StopStateProbe.restored(HydraApiClient("127.0.0.1", server.port)) }
        assertEquals(true, restored)
    }

    @Test
    fun `the audit filter offers the release of the stop and the commands`() {
        assertTrue(AuditRecord.TYPES.containsAll(listOf("stop-all-release", "robot-command")))
    }

    @Test
    fun `the switches of the watch go out as the contract writes them`() {
        val contract = JSONObject(File("../docs/watch_relay_contract.json").readText()).getJSONArray("valid")
        val vector = (0 until contract.length()).map { contract.getJSONObject(it) }.single { it.getString("type") == "watch_settings" }
        val written = WatchAppSettings(alerts = true, presence = false, confirm = true, tile = true).toJson()
        assertEquals(vector.keys().asSequence().toSet(), written.keys().asSequence().toSet())
        for (key in vector.keys()) assertEquals(key, vector.get(key), written.get(key))
    }

    @Test
    fun `a change of what protects on the watch is asked for again`() {
        val base = WatchAppSettings()
        assertFalse(needsConfirmation(base, base.copy(tile = false)))
        assertTrue(needsConfirmation(base, base.copy(presence = true)))
        assertTrue(needsConfirmation(base, base.copy(confirm = true)))
        assertTrue(needsConfirmation(base, base.copy(alerts = false)))
    }
}
