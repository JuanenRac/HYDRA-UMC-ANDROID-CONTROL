// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Sends the switches of the watch app to the paired watch
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.hydraumc.control.contracts.RobotCommandContract
import com.hydraumc.control.contracts.WatchAppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** What this phone keeps of the panel: whether it is shown (off until switched on) and the last values chosen. */
class WatchSettingsPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("watch_app_settings", Context.MODE_PRIVATE)

    var panelEnabled: Boolean
        get() = prefs.getBoolean("panel", false)
        set(value) = prefs.edit().putBoolean("panel", value).apply()

    var chosen: WatchAppSettings
        get() = WatchAppSettings(
            alerts = prefs.getBoolean("alerts", true),
            presence = prefs.getBoolean("presence", false),
            confirm = prefs.getBoolean("confirm", false),
            tile = prefs.getBoolean("tile", true),
        )
        set(value) = prefs.edit()
            .putBoolean("alerts", value.alerts)
            .putBoolean("presence", value.presence)
            .putBoolean("confirm", value.confirm)
            .putBoolean("tile", value.tile)
            .apply()
}

/** Sends the switches to every watch connected to this phone; true when at least one took them. Nothing is queued for later. */
suspend fun sendWatchAppSettings(context: Context, settings: WatchAppSettings): Boolean = withContext(Dispatchers.IO) {
    val timeout = RobotCommandContract.WATCH_ALERTS_SEND_TIMEOUT_MS
    try {
        val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes, timeout, TimeUnit.MILLISECONDS)
        val payload = settings.toJson().toString().encodeToByteArray()
        var delivered = false
        for (node in nodes) {
            try {
                Tasks.await(Wearable.getMessageClient(context).sendMessage(node.id, WatchRelayPaths.WATCH_SETTINGS, payload), timeout, TimeUnit.MILLISECONDS)
                delivered = true
            } catch (e: Exception) {
                Log.w("WatchSettingsPush", "settings to ${node.id} failed (${e.javaClass.simpleName})")
            }
        }
        delivered
    } catch (e: Exception) {
        Log.w("WatchSettingsPush", "no watch for the settings (${e.javaClass.simpleName})")
        false
    }
}
