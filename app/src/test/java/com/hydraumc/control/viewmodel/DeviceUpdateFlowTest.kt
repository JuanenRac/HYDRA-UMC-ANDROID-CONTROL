// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Tests of what the screen shows for the update of the server of the cell
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.viewmodel

import com.hydraumc.control.network.HydraApiException
import com.hydraumc.control.update.ApkVerdict
import com.hydraumc.control.update.DeviceAppOffer
import com.hydraumc.control.update.DeviceDownload
import com.hydraumc.control.update.DeviceUpdateGate
import hydra.umc.client.HydraAppUpdatePackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class DeviceUpdateFlowTest {
    private fun held(app: String, versionCode: Long) =
        HydraAppUpdatePackage(app, DeviceUpdateGate.PACKAGE, "0.8.1.3", versionCode, 10, "ab".repeat(32), emptyList(), "upload", "")

    private class Installer(var allowed: Boolean = true) : DeviceUpdateInstaller {
        val installed = mutableListOf<File>()
        var settingsOpened = 0
        override val installedVersionCode = 81L
        override fun canInstall() = allowed
        override fun openPermissionSettings() { settingsOpened++ }
        override fun install(apk: File) { installed += apk }
    }

    private class Source(
        var held: List<HydraAppUpdatePackage>,
        var failure: Exception? = null,
        var result: DeviceDownload = DeviceDownload.Refused(ApkVerdict.DIGEST_MISMATCH),
        override val serverId: String = "cell:3000",
    ) : DeviceUpdateSource {
        val downloads = mutableListOf<DeviceAppOffer>()
        override suspend fun apps(): List<HydraAppUpdatePackage> = failure?.let { throw it } ?: held
        override suspend fun download(offer: DeviceAppOffer, onProgress: (Int) -> Unit): DeviceDownload {
            downloads += offer
            return result
        }
    }

    // Unconfined: every coroutine of the flow runs to its end before the call returns
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test
    fun `connecting to a server with a newer version asks, and downloads nothing by itself`() {
        val installer = Installer()
        val source = Source(listOf(held("phone", 82)))
        val flow = DeviceUpdateFlow(scope, installer)
        flow.check(source)
        assertEquals(82L, (flow.state.value as DeviceUpdateState.Available).offer.versionCode)
        assertEquals(82L, flow.prompt.value?.versionCode)
        assertEquals(emptyList<DeviceAppOffer>(), source.downloads)
        assertEquals(emptyList<File>(), installer.installed)
    }

    @Test
    fun `the same or an older version is not offered`() {
        for (code in listOf(81L, 80L)) {
            val flow = DeviceUpdateFlow(scope, Installer())
            flow.check(Source(listOf(held("phone", code))))
            assertEquals(DeviceUpdateState.UpToDate, flow.state.value)
            assertNull(flow.prompt.value)
        }
    }

    @Test
    fun `later is not asked again on the next connection, but the button asks`() {
        val flow = DeviceUpdateFlow(scope, Installer())
        val source = Source(listOf(held("phone", 82)))
        flow.check(source)
        flow.later()
        flow.check(source)
        assertNull(flow.prompt.value)
        flow.check(source, asked = true)
        assertEquals(82L, flow.prompt.value?.versionCode)
    }

    @Test
    fun `a server that does not hand out apps says nothing on connecting and says so when asked`() {
        val flow = DeviceUpdateFlow(scope, Installer())
        val off = Source(emptyList(), failure = HydraApiException("no", httpCode = 404))
        flow.check(off)
        assertEquals(DeviceUpdateState.Idle, flow.state.value)
        flow.check(off, asked = true)
        assertEquals(DeviceUpdateState.Failed(DeviceUpdateFailure.NOT_OFFERED), flow.state.value)
        flow.check(Source(emptyList(), failure = HydraApiException("gone")), asked = true)
        assertEquals(DeviceUpdateState.Failed(DeviceUpdateFailure.NETWORK), flow.state.value)
    }

    @Test
    fun `a file that does not pass the checks is never installed`() {
        for ((verdict, reason) in listOf(
            ApkVerdict.DIGEST_MISMATCH to DeviceUpdateFailure.DAMAGED,
            ApkVerdict.OTHER_SIGNER to DeviceUpdateFailure.OTHER_SIGNER,
            ApkVerdict.NOT_NEWER to DeviceUpdateFailure.NOT_NEWER,
        )) {
            val installer = Installer()
            val flow = DeviceUpdateFlow(scope, installer)
            flow.check(Source(listOf(held("phone", 82)), result = DeviceDownload.Refused(verdict)))
            flow.downloadAndInstall(flow.prompt.value!!)
            assertEquals(DeviceUpdateState.Failed(reason), flow.state.value)
            assertEquals(emptyList<File>(), installer.installed)
        }
    }

    @Test
    fun `a verified file goes to the installer, after the permission when Android asks for it`() {
        val apk = File.createTempFile("apk", ".apk")
        try {
            val installer = Installer(allowed = false)
            val flow = DeviceUpdateFlow(scope, installer)
            flow.check(Source(listOf(held("phone", 82)), result = DeviceDownload.Ready(apk)))
            flow.downloadAndInstall(flow.prompt.value!!)
            flow.resumed()
            assertEquals(emptyList<File>(), installer.installed)
            installer.allowed = true
            flow.resumed()
            assertEquals(listOf(apk), installer.installed)
            // back in the app without being replaced: the installation was not done
            flow.resumed()
            assertEquals(82L, (flow.state.value as DeviceUpdateState.Available).offer.versionCode)
        } finally {
            apk.delete()
        }
    }

    @Test
    fun `the watch app the server holds is passed on to the watch, whatever the phone needs`() {
        val offered = mutableListOf<DeviceAppOffer>()
        val flow = DeviceUpdateFlow(scope, Installer()) { offered += it }
        flow.check(Source(listOf(held("phone", 81), held("watch", 32))))
        assertEquals(listOf("watch" to 32L), offered.map { it.app to it.versionCode })
        // a watch that cannot be reached breaks nothing
        val broken = DeviceUpdateFlow(scope, Installer()) { throw IllegalStateException("no watch") }
        broken.check(Source(listOf(held("phone", 82), held("watch", 32))))
        assertEquals(82L, broken.prompt.value?.versionCode)
    }
}
