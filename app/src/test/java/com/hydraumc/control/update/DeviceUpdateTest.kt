// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Tests of the update that comes from the server of the cell
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.update

import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.HydraApiException
import com.hydraumc.control.network.TlsMode
import com.hydraumc.control.wear.WatchAppUpdateCodec
import com.hydraumc.control.wear.WatchAppUpdateFailure
import com.hydraumc.control.wear.WatchAppUpdatePaths
import hydra.umc.client.HydraAppUpdatePackage
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class DeviceUpdateTest {
    private val sha = "ab".repeat(32)

    private fun held(app: String = "phone", packageName: String = DeviceUpdateGate.PACKAGE, versionCode: Long = 82, size: Long = 10, sha256: String = sha, versionName: String = "0.8.1.3") =
        HydraAppUpdatePackage(app, packageName, versionName, versionCode, size, sha256, listOf("cd".repeat(32)), "upload", "2030-01-01T00:00:00Z")

    @Test
    fun `only a well formed entry of the asked app is an offer`() {
        val offer = DeviceUpdateGate.offer(listOf(held("watch", versionCode = 32), held()), DeviceUpdateGate.PHONE)
        assertEquals(DeviceAppOffer("phone", "0.8.1.3", 82, 10, sha), offer)
        for (wrong in listOf(held(packageName = "com.other.app"), held(versionCode = 0), held(size = 0), held(size = DeviceUpdateGate.MAX_BYTES + 1), held(sha256 = "short"), held(versionName = "../x"))) {
            assertNull(DeviceUpdateGate.offer(listOf(wrong), DeviceUpdateGate.PHONE))
        }
        assertNull(DeviceUpdateGate.offer(listOf(held()), DeviceUpdateGate.WATCH))
    }

    @Test
    fun `a file is installed only when digest, package, certificate and version all hold`() {
        val offer = DeviceAppOffer("phone", "0.8.1.3", 82, 10, sha)
        val signers = setOf("cd".repeat(32))
        val good = ApkFacts(DeviceUpdateGate.PACKAGE, 82, signers)
        assertEquals(ApkVerdict.OK, DeviceUpdateGate.verify(offer, sha.uppercase(), good, signers, 81))
        assertEquals(ApkVerdict.DIGEST_MISMATCH, DeviceUpdateGate.verify(offer, "00".repeat(32), good, signers, 81))
        assertEquals(ApkVerdict.NOT_AN_APK, DeviceUpdateGate.verify(offer, sha, null, signers, 81))
        assertEquals(ApkVerdict.OTHER_PACKAGE, DeviceUpdateGate.verify(offer, sha, good.copy(packageName = "com.other.app"), signers, 81))
        assertEquals(ApkVerdict.OTHER_SIGNER, DeviceUpdateGate.verify(offer, sha, good.copy(signerSha256 = setOf("ee".repeat(32))), signers, 81))
        assertEquals(ApkVerdict.OTHER_SIGNER, DeviceUpdateGate.verify(offer, sha, good.copy(signerSha256 = emptySet()), emptySet(), 81))
        assertEquals(ApkVerdict.NOT_THE_OFFERED_VERSION, DeviceUpdateGate.verify(offer, sha, good.copy(versionCode = 90), signers, 81))
        assertEquals(ApkVerdict.NOT_NEWER, DeviceUpdateGate.verify(offer, sha, good, signers, 82))
        // the watch app: the watch compares the version, the phone does not
        assertEquals(ApkVerdict.OK, DeviceUpdateGate.verify(offer, sha, good, signers, null))
    }

    private fun <T> withServer(reply: MockResponse, block: suspend (HydraApiClient, MockWebServer) -> T): T {
        val server = MockWebServer()
        server.enqueue(reply)
        server.start()
        try {
            val client = HydraApiClient(server.hostName, server.port, OkHttpClient(), TlsMode.OFF).also { it.authToken = "tok" }
            return runBlocking { block(client, server) }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the download carries the session, writes the file and gives its digest`() {
        val bytes = ByteArray(100_000) { (it % 251).toByte() }
        val target = File.createTempFile("apk", ".apk")
        try {
            withServer(MockResponse().setBody(Buffer().write(bytes))) { client, server ->
                val digest = client.downloadAppApk("watch", target, bytes.size.toLong())
                assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, digest)
                val request = server.takeRequest()
                assertEquals("/api/app-updates/watch/apk", request.path)
                assertEquals("Bearer tok", request.getHeader("Authorization"))
            }
            assertTrue(target.readBytes().contentEquals(bytes))
        } finally {
            target.delete()
        }
    }

    @Test
    fun `a file that is not the announced length, or a refusal, is a failure`() {
        val target = File.createTempFile("apk", ".apk")
        try {
            for ((reply, size) in listOf(MockResponse().setBody("longer than said") to 4L, MockResponse().setBody("cut") to 400L, MockResponse().setResponseCode(404) to 3L)) {
                try {
                    withServer(reply) { client, _ -> client.downloadAppApk("phone", target, size) }
                    fail("accepted")
                } catch (_: HydraApiException) {
                    // expected
                }
            }
        } finally {
            target.delete()
        }
    }

    @Test
    fun `the messages with the watch are the ones of the shared contract`() {
        val contract = JSONObject(File("../docs/watch_relay_contract.json").readText()).getJSONObject("appUpdate")
        val paths = contract.getJSONObject("paths")
        assertEquals(paths.getString("offer"), WatchAppUpdatePaths.OFFER)
        assertEquals(paths.getString("request"), WatchAppUpdatePaths.REQUEST)
        assertEquals(paths.getString("apk"), WatchAppUpdatePaths.APK)
        assertEquals(paths.getString("failed"), WatchAppUpdatePaths.FAILED)
        val written = contract.getJSONObject("offer")
        val offer = DeviceAppOffer("watch", written.getString("versionName"), written.getLong("versionCode"), written.getLong("size"), written.getString("sha256"))
        val sent = WatchAppUpdateCodec.offer(offer)
        assertEquals(written.keys().asSequence().toSet(), sent.keys().asSequence().toSet())
        for (key in written.keys()) assertEquals(written.get(key).toString(), sent.get(key).toString())
        assertEquals(32L, WatchAppUpdateCodec.requestedVersion(contract.getJSONObject("request").toString().encodeToByteArray()))
        val reasons = contract.getJSONArray("failedReasons")
        assertEquals((0 until reasons.length()).map { reasons.getString(it) }, WatchAppUpdateFailure.entries.map { it.wire })
        for (junk in listOf("", "{}", "not json", """{"type":"app_update_request","protocolVersion":2,"versionCode":32}""", """{"type":"app_update_request","protocolVersion":1,"versionCode":-1}""", "x".repeat(600))) {
            assertNull(WatchAppUpdateCodec.requestedVersion(junk.encodeToByteArray()))
        }
    }
}
