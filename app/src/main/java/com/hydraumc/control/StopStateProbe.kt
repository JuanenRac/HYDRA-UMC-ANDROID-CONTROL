// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - One reading of the stop state, with the app closed
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import com.hydraumc.control.model.StopStateNotice
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.HydraWebSocket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The server only says its stop state over the socket, and says it right after a client connects: this opens one, takes that first
 * message and closes. Null when nothing came in time.
 */
object StopStateProbe {
    const val TIMEOUT_MS = 3_000L

    suspend fun restored(client: HydraApiClient, timeoutMs: Long = TIMEOUT_MS): Boolean? {
        val answer = CompletableDeferred<Boolean>()
        val socket = HydraWebSocket(
            host = client.serverHost,
            port = client.serverPort,
            useTls = client.usesTls,
            token = client.authToken,
            onStatus = {},
            onSettings = {},
            onStopState = { message -> StopStateNotice.restoredAfterRestart(message)?.let { answer.complete(it) } },
            onError = {},
        )
        return try {
            socket.connect()
            withTimeoutOrNull(timeoutMs) { answer.await() }
        } finally {
            socket.disconnect()
        }
    }
}
