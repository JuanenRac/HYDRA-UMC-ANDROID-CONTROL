// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/network/HydraWebSocketSilentServerTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import com.hydraumc.control.MainDispatcherSwap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread

/** A network that vanishes without closing: the server accepts the socket and then never answers again, not even a ping. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HydraWebSocketSilentServerTest {
    @Test
    fun `a server that goes silent is reported as disconnected`() = runBlocking {
        MainDispatcherSwap.set()
        val listener = ServerSocket(0)
        val accepted = mutableListOf<java.net.Socket>()
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val peer = listener.accept()
                    accepted += peer
                    val reader = peer.getInputStream().bufferedReader()
                    var key = ""
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) key = line.substringAfter(':').trim()
                    }
                    val digest = MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
                    val answer = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: " + Base64.getEncoder().encodeToString(digest) + "\r\n\r\n"
                    peer.getOutputStream().write(answer.toByteArray())
                    peer.getOutputStream().flush()
                }
            }
        }
        val statuses = Channel<WsStatus>(capacity = Channel.UNLIMITED)
        val socket = HydraWebSocket(
            host = "127.0.0.1",
            port = listener.localPort,
            client = OkHttpClient(),
            onStatus = { statuses.trySend(it) },
            onSettings = {},
            pingIntervalMs = 300,
            onError = {},
        )
        try {
            socket.connect()
            withTimeout(10_000) {
                while (statuses.receive() != WsStatus.CONNECTED) Unit
                while (statuses.receive() != WsStatus.DISCONNECTED) Unit
            }
        } finally {
            socket.disconnect()
            listener.close()
            accepted.forEach { it.close() }
            MainDispatcherSwap.reset()
        }
    }
}
