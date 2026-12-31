// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/RobotViewModelAccessTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.hydraumc.control.model.HydraState
import com.hydraumc.control.network.AuthStore
import com.hydraumc.control.network.ClaimStanding
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.JogLimits
import com.hydraumc.control.network.RobotSafety
import com.hydraumc.control.network.SessionController
import com.hydraumc.control.network.UserProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Reservations, controller id, safety limits and jog arming, against a real local HTTP server:
 * the controller id goes with every claim, release, jog-arm and command; the refusals of the
 * server read differently; a jog above the limit of the model, or one the server requires to be
 * armed and is not, is never sent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RobotViewModelAccessTest {

    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    private val bodies = CopyOnWriteArrayList<String>()

    /** Answers by path; `commandAnswer` is what the command route says. */
    @Volatile private var commandAnswer: () -> MockResponse = { MockResponse().setResponseCode(200).setBody("{}") }
    @Volatile private var claimAnswer: () -> MockResponse = { MockResponse().setResponseCode(200).setBody("""{"success":true,"reservation":{},"reservationHistory":[]}""") }

    @Before
    fun setUp() {
        MainDispatcherSwap.set()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                bodies += request.body.clone().readUtf8()
                val path = request.path ?: ""
                return when {
                    path.endsWith("/command") -> commandAnswer()
                    path.endsWith("/claim") || path.endsWith("/release") -> claimAnswer()
                    path.endsWith("/jog-arm") -> MockResponse().setResponseCode(200).setBody("""{"success":true,"armed":true,"ttlMs":60000}""")
                    path.startsWith("/api/claims") -> MockResponse().setResponseCode(200).setBody("""{"claims":[]}""")
                    path.startsWith("/api/safety-limits") -> MockResponse().setResponseCode(404).setBody("{}")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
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

    /**
     * The stored login the view model reads in the background when it is created. It answers the account these tests use, so
     * that late read puts the same name the tests set by hand: whichever comes first, the result is the same.
     */
    private val storedLogin = object : AuthStore {
        override suspend fun loadAuth() = UserProfile("ana", "", "", rememberMe = false, isLoggedIn = false)
        override suspend fun saveAuth(profile: UserProfile) {}
    }

    private fun newViewModel(): RobotViewModel {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = RobotViewModel(application, storedLogin)
        viewModel.apiClient = HydraApiClient("127.0.0.1", server.port).also { it.authToken = "tok" }
        viewModel.connectionState.value = com.hydraumc.control.network.WsStatus.CONNECTED
        viewModel.state = HydraState(
            JSONObject("""{"activeControllerId":"c1","controllers":[{"id":"c1","robots":[{"id":1,"playbackState":{"isPlaying":false},"joints":{"j1":0}}]}]}"""),
        )
        viewModel.selectedRobotId.value = 1
        return viewModel
    }

    /**
     * A view model whose first read of the reservations and limits has been applied, so that a test which sets
     * `claims` by hand is not overwritten by that late answer: the view model stops asking the server once the
     * read is done, so the test waits until no new request has arrived for a short while.
     */
    private fun settledViewModel(): RobotViewModel {
        val viewModel = newViewModel()
        val limit = System.currentTimeMillis() + 5_000
        var last = -1
        var quietSince = System.currentTimeMillis()
        while (System.currentTimeMillis() < limit) {
            Thread.sleep(25)
            if (seen.size != last) {
                last = seen.size
                quietSince = System.currentTimeMillis()
            } else if (System.currentTimeMillis() - quietSince >= 400) {
                break
            }
        }
        return viewModel
    }

    private fun safety(maxAmount: Double = 20.0, armRequired: Boolean = false) =
        RobotSafety(robotId = 1, jog = JogLimits(maxAmount, 500.0), bedMaxC = 90.0, armRequired = armRequired, armTtlMs = 60_000L, jogArmedUntil = null)

    private fun waitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("condition not met within ${timeoutMs}ms", condition())
    }

    private fun requestsTo(suffix: String) = seen.withIndex().filter { it.value.path?.endsWith(suffix) == true }

    @Test
    fun `a jog sends the controller id in the body and in the header`() {
        val viewModel = newViewModel()
        viewModel.safetyByRobot.value = mapOf(1 to safety())

        viewModel.jog("robot", "x", 5.0)
        waitUntil { requestsTo("/command").isNotEmpty() }

        val sent = requestsTo("/command").first()
        assertEquals(SessionController.id, sent.value.getHeader("X-Controller-Id"))
        assertEquals(SessionController.id, JSONObject(bodies[sent.index]).getString("controllerId"))
    }

    @Test
    fun `a jog above the limit of the model is not sent`() {
        val viewModel = newViewModel()
        viewModel.safetyByRobot.value = mapOf(1 to safety(maxAmount = 5.0))

        viewModel.jog("robot", "x", 10.0)

        assertNotNull(viewModel.lastError.value)
        assertTrue(viewModel.lastError.value!!, viewModel.lastError.value!!.contains("limit of 5"))
        Thread.sleep(200)
        assertTrue("nothing may reach the server", requestsTo("/command").isEmpty())
    }

    @Test
    fun `a parol6 xyz step above the limit of the model is not sent`() {
        val viewModel = newViewModel()
        viewModel.state = HydraState(
            JSONObject("""{"activeControllerId":"c1","controllers":[{"id":"c1","robots":[{"id":1,"model":"Parol6","playbackState":{"isPlaying":false},"pos":{"x":200,"y":0,"z":300},"joints":{"j1":0,"j2":-90,"j3":180,"j4":0,"j5":0,"j6":0}}]}]}"""),
        )
        viewModel.safetyByRobot.value = mapOf(1 to safety(maxAmount = 5.0))

        viewModel.jogXYZ("robot", 1, 0, 0, 10.0)

        assertNotNull(viewModel.lastError.value)
        assertTrue(viewModel.lastError.value!!, viewModel.lastError.value!!.contains("limit of 5"))
        Thread.sleep(200)
        assertTrue("nothing may reach the server", requestsTo("/command").isEmpty())
    }

    @Test
    fun `a jog the server requires to be armed is not sent until it is armed`() {
        val viewModel = newViewModel()
        viewModel.safetyByRobot.value = mapOf(1 to safety(armRequired = true))
        assertTrue(viewModel.jogNeedsArming(1))

        viewModel.jog("robot", "x", 1.0)
        assertTrue(viewModel.lastError.value!!.contains("not armed"))
        Thread.sleep(200)
        assertTrue(requestsTo("/command").isEmpty())

        viewModel.setJogArmed(true)
        waitUntil { viewModel.jogArmedUntilMs.value[1] != null }
        assertFalse(viewModel.jogNeedsArming(1))
        val arm = requestsTo("/jog-arm").first()
        assertEquals(SessionController.id, JSONObject(bodies[arm.index]).getString("controllerId"))
        assertTrue(JSONObject(bodies[arm.index]).getBoolean("armed"))
    }

    @Test
    fun `a 403 jog-not-armed from the server ends the arming and says so`() {
        commandAnswer = { MockResponse().setResponseCode(403).setBody("""{"error":"not armed","code":"jog-not-armed"}""") }
        val viewModel = newViewModel()
        viewModel.safetyByRobot.value = mapOf(1 to safety())
        viewModel.jogArmedUntilMs.value = mapOf(1 to System.currentTimeMillis() + 60_000)

        viewModel.jog("robot", "x", 1.0)
        waitUntil { viewModel.lastError.value != null }

        assertTrue(viewModel.lastError.value!!.contains("not armed"))
        assertFalse("not read as a missing permission", viewModel.lastError.value!!.contains("Permission"))
        // the error and the end of the arming are two writes: wait for the second instead of racing it
        waitUntil { viewModel.jogArmedUntilMs.value[1] == null }
        assertNull(viewModel.jogArmedUntilMs.value[1])
    }

    @Test
    fun `the refusals of a reservation read differently`() {
        val viewModel = newViewModel()
        val cases = listOf(
            """{"error":"robot is claimed by bob","code":"other-account"}""" to "another account",
            """{"error":"x","code":"other-controller"}""" to "another device or window",
            """{"error":"x","code":"controller-id-required"}""" to "named none",
        )
        for ((body, expected) in cases) {
            commandAnswer = { MockResponse().setResponseCode(409).setBody(body) }
            viewModel.lastError.value = null
            viewModel.jog("robot", "x", 1.0)
            waitUntil { viewModel.lastError.value != null }
            assertTrue("${viewModel.lastError.value} should contain $expected", viewModel.lastError.value!!.contains(expected))
            Thread.sleep(150)
        }
    }

    @Test
    fun `reserving and releasing send the controller id`() {
        val viewModel = newViewModel()

        viewModel.claimSelectedRobot()
        waitUntil { requestsTo("/claim").isNotEmpty() }
        viewModel.releaseSelectedRobot()
        waitUntil { requestsTo("/release").isNotEmpty() }

        for (suffix in listOf("/claim", "/release")) {
            val sent = requestsTo(suffix).first()
            assertEquals(SessionController.id, sent.value.getHeader("X-Controller-Id"))
            assertEquals(SessionController.id, JSONObject(bodies[sent.index]).getString("controllerId"))
        }
    }

    @Test
    fun `a refused reservation says why`() {
        claimAnswer = { MockResponse().setResponseCode(409).setBody("""{"error":"robot is already claimed by bob","code":"other-account"}""") }
        val viewModel = newViewModel()

        viewModel.claimSelectedRobot()
        waitUntil { viewModel.lastError.value != null }

        assertTrue(viewModel.lastError.value!!.contains("another account"))
    }

    @Test
    fun `the list of reservations tells where the robot stands`() {
        val viewModel = settledViewModel()
        viewModel.loginUsername.value = "ana"
        assertEquals(ClaimStanding.FREE, viewModel.claimStandingOf(1))

        viewModel.claims.value = listOf(com.hydraumc.control.network.ClaimInfo(1, "A1", "ana", SessionController.id, 1))
        assertEquals(ClaimStanding.MINE_HERE, viewModel.claimStandingOf(1))
        viewModel.claims.value = listOf(com.hydraumc.control.network.ClaimInfo(1, "A1", "ana", "android-elsewhere", 1))
        assertEquals(ClaimStanding.MINE_ELSEWHERE, viewModel.claimStandingOf(1))
        viewModel.claims.value = listOf(com.hydraumc.control.network.ClaimInfo(1, "A1", "bob", "x", 1))
        assertEquals(ClaimStanding.OTHER, viewModel.claimStandingOf(1))
    }

    private fun tokenWithRole(role: String): String {
        fun part(json: String) = android.util.Base64.encodeToString(json.toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
        return part("""{"alg":"HS256"}""") + "." + part("""{"username":"ana","role":"$role"}""") + ".sig"
    }

    @Test
    fun `an administrator can take over a robot someone else holds, and the request carries force`() {
        val viewModel = settledViewModel()
        viewModel.authTokenState.value = tokenWithRole("admin")
        viewModel.loginUsername.value = "ana"
        viewModel.claims.value = listOf(com.hydraumc.control.network.ClaimInfo(1, "A1", "bob", "x", 1))
        assertTrue(viewModel.isAdmin())
        assertTrue(viewModel.canTakeOver(1))

        viewModel.takeOverSelectedRobot()
        waitUntil { requestsTo("/claim").isNotEmpty() }

        val sent = requestsTo("/claim").first()
        val body = JSONObject(bodies[sent.index])
        assertTrue(body.getBoolean("force"))
        assertEquals(SessionController.id, body.getString("controllerId"))
    }

    @Test
    fun `an operator never gets the take-over and nothing is sent if it is asked for anyway`() {
        val viewModel = settledViewModel()
        viewModel.authTokenState.value = tokenWithRole("operator")
        viewModel.loginUsername.value = "ana"
        viewModel.claims.value = listOf(com.hydraumc.control.network.ClaimInfo(1, "A1", "bob", "x", 1))
        assertFalse(viewModel.isAdmin())
        assertFalse(viewModel.canTakeOver(1))

        viewModel.takeOverSelectedRobot()
        Thread.sleep(300)

        assertTrue(requestsTo("/claim").isEmpty())
    }

    @Test
    fun `an administrator has no take-over on a free robot or on one reserved here`() {
        val viewModel = settledViewModel()
        viewModel.authTokenState.value = tokenWithRole("admin")
        viewModel.loginUsername.value = "ana"
        assertFalse(viewModel.canTakeOver(1))
        viewModel.claims.value = listOf(com.hydraumc.control.network.ClaimInfo(1, "A1", "ana", SessionController.id, 1))
        assertFalse(viewModel.canTakeOver(1))
    }
}
