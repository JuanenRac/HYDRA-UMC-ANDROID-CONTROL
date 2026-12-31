// =============================================================================
// HYDRA-UMC CONTROL - WebSocket client for real-time state synchronization
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
//
// /ws live-sync connection (REMOTE_API.md section 3). On connect, the server
// immediately sends one {"type":"settings","payload":{...}} message with the
// current full state, then pushes the same shape to every connected client
// (sender included) whenever the state changes, from either a POST
// /api/settings from anyone or a client sending the same envelope back over
// this same socket.
//
// The WebSocket listener of the app. A connection failure must not be
// forwarded as if it were just another WS text frame: that JSON
// ({"error": "..."}) parses fine, so the ViewModel's own try/catch
// around JSONObject parsing would never catch it and the UI would stay
// stuck on "Conectando..." forever. This class instead
// reports connection lifecycle (open/closing/closed/failure) through
// dedicated callbacks - never as a fake WS message - and reconnects on an
// unexpected drop with a fixed delay, mirroring HYDRA-UMC SUITE's own
// hydra_suite/net/client.py HydraConnection._run() (RECONNECT_DELAY_S = 3s),
// so a HYDRA-UMC on a flaky Wi-Fi link doesn't require the user to manually
// reconnect. Also carries the same echo guard as client.py/src/store.tsx's
// own lastPayloadJsonRef: the server broadcasts every write back to the
// sender too, so without this a local edit would re-trigger itself as if it
// were a fresh external change.
// =============================================================================
package com.hydraumc.control.network

import com.hydraumc.common.optStr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/** Delay before attempting to reconnect a dropped WebSocket. */
private const val RECONNECT_DELAY_MS = 3_000L
const val PING_INTERVAL_MS = 5_000L

/** RFC 6455 close code the server sends for a missing/invalid/expired auth token. */
private const val WS_CLOSE_POLICY_VIOLATION = 1008

/** `Sec-WebSocket-Protocol` value the server reads a token from: `hydra.bearer, <token>`. It keeps the token out of the address, which proxies and logs record. */
private const val WS_TOKEN_SUBPROTOCOL = "hydra.bearer"

/** The message [HydraWebSocket] reports when the server closes with 1008 (a missing, expired or invalid token). */
const val WS_UNAUTHORIZED_MESSAGE = "Session not authorized: sign in again"

/** 
 * Enumeration of possible WebSocket connection statuses. 
 */
enum class WsStatus { 
    /** The socket is attempting to establish a connection. */
    CONNECTING, 
    /** The socket is connected and ready for communication. */
    CONNECTED, 
    /** The socket is currently disconnected. */
    DISCONNECTED 
}

/**
 * Manages the WebSocket connection for live bidirectional sync.
 * @property host The server host.
 * @property port The server port.
 * @property client The shared OkHttpClient instance.
 * @property onStatus Callback for connection status updates.
 * @property onSettings Callback for received settings payloads.
 * @property onError Callback for error messages.
 */
class HydraWebSocket(
    private val host: String,
    private val port: Int,
    /** True to open wss:// instead of ws:// - set this from the same
     * HydraApiClient.usesTls that already probed this server (see that
     * class's own getHydraInfo()), never guessed independently: a plain
     * WebSocket has no HTTP response of its own to detect TLS-only from. */
    private val useTls: Boolean = false,
    private val token: String? = null,
    private val client: OkHttpClient? = null,
    private val onStatus: (WsStatus) -> Unit,
    private val onSettings: (JSONObject) -> Unit,
    /**
     * A real targeted delta (server.ts's own broadcastRobotDelta(), sent
     * only once this connection declares schema 2 via ?remoteApiVersion=2
     * below - see the delta-sync design). Optional: a caller
     * that doesn't pass this still gets every delta folded into onSettings
     * as a full-tree replace, same as before this existed. Placed BEFORE
     * onError (not after) so onError - not this - stays the parameter the
     * existing trailing-lambda call site in RobotViewModel.kt's own
     * setupWebSocket() binds to.
     */
    private val onDelta: ((JSONObject) -> Unit)? = null,
    /**
     * Called (after [onError]) when the server closes the socket with 1008:
     * the token is expired or invalid, so the caller renews the session
     * instead of matching on a message text. Placed BEFORE onError so that
     * onError stays the parameter a trailing lambda binds to.
     */
    private val onUnauthorized: (() -> Unit)? = null,
    /**
     * The `claims` message (who reserves which robot, pushed when a reservation, an arming or a stop changes, only to a
     * connection that asked for remoteApiVersion=2): the same list as GET /api/claims, so the app need not poll it.
     */
    private val onClaims: ((JSONObject) -> Unit)? = null,
    /**
     * The `canota_progress` message (live progress of a flash cycle of a board, sent only to administrators): the whole message, as it came.
     * Optional: a caller that does not pass it ignores the message.
     */
    private val onCanOtaProgress: ((JSONObject) -> Unit)? = null,
    /** The `stop-state` message (the physical and the global stop as one state): the whole message, as it came. */
    private val onStopState: ((JSONObject) -> Unit)? = null,
    /** The pause before a dropped socket is opened again; a test passes a short one instead of waiting the real seconds. */
    private val reconnectDelayMs: Long = RECONNECT_DELAY_MS,
    /** A ping this often: a network that vanishes without closing is noticed, instead of showing old data as "connected". */
    private val pingIntervalMs: Long = PING_INTERVAL_MS,
    private val onError: (String) -> Unit,
) {
    /** The client the socket is opened with: the one given, or the shared one with a ping added. */
    private val socketClient: OkHttpClient by lazy {
        client ?: HydraHttp.client().newBuilder().pingInterval(pingIntervalMs, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    }

    /** The underlying OkHttp WebSocket instance. */
    @Volatile
    private var webSocket: WebSocket? = null
    /**
     * The number of the connection attempt in use. A callback belongs to the current connection when its attempt still has this number. OkHttp may call
     * the listener before `newWebSocket` has returned, so comparing the socket with [webSocket] would drop the first callbacks of a fast server.
     */
    private var attempt = 0
    /** Makes "is this attempt still the current one" and the change of [webSocket] one step. */
    private val attemptLock = Any()
    /**
     * True only between a real onOpen and the next onClosing/onClosed/
     * onFailure/disconnect() for THAT SAME [webSocket] instance - not merely
     * "webSocket is non-null". Before this field existed, [webSocket] stayed
     * set to the dead instance after a real close/failure (nothing ever
     * nulled it out except a user-initiated disconnect()), so send()'s own
     * echo-guard (a repeated payload matching lastPayloadJson) returned
     * `true` - "sent" - even though nothing had actually reached a live
     * socket. .
     */
    @Volatile
    private var isSocketOpen = false
    /**
     * True after a server that predates the `hydra.bearer` subprotocol
     * refused the upgrade: the token then goes in the address (`?token=`)
     * as it always did. Reset when that fallback fails too, so the next
     * round starts with the subprotocol again.
     */
    @Volatile
    private var useQueryToken = false
    /**
     * True once a "no token provided" close was answered by switching to the token in the address, until the server delivers its first state. It keeps a server that
     * rejects both ways from bouncing between them forever: the second refusal is a real rejection.
     */
    @Volatile
    private var queryFallbackTried = false
    /** Flag to prevent auto-reconnect when the user manually disconnects. */
    @Volatile
    private var closingByUser = false
    /** Active coroutine job handling reconnection delays. */
    private var reconnectJob: Job? = null
    /** Coroutine scope for management tasks. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // OkHttp's WebSocketListener callbacks (onOpen/onMessage/onClosing/
    // onClosed/onFailure) run on OkHttp's own internal dispatcher threads,
    // never Dispatchers.Main - but onSettings/onStatus/onError all flow into
    // RobotViewModel callbacks that mutate the same org.json JSONObject/
    // JSONArray tree sendAtomicCommand()'s localMutate touches from the main
    // thread. org.json isn't thread-safe, so without this dispatch the two
    // could race on the same live JSONObject. JSON parsing itself
    // (handleMessage's JSONObject(text) call) stays off this scope, running
    // on the caller's own (background) thread, since a full state payload
    // can be large enough that parsing it on Main would visibly jank the UI.
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Rationale: The server broadcasts every write back to the sender too. */
    private var lastPayloadJson: String? = null

    /** 
     * Initiates the WebSocket connection. 
     */
    fun connect() {
        closingByUser = false
        openSocket()
    }

    /** 
     * Opens a new WebSocket to the server. 
     */
    private fun openSocket() {
        onStatus(WsStatus.CONNECTING)
        // Pass the token in the query string so the server can authenticate the upgrade.
        // remoteApiVersion=2 declares this connection understands a real targeted
        // delta - reused from GET /api/hydra-info's own field name (see
        // the delta-sync design). A server that doesn't recognize it
        // just keeps sending the full tree under "delta" like before.
        val scheme = if (useTls) "wss" else "ws"
        val request = if (token == null) {
            Request.Builder().url("$scheme://$host:$port/ws").build()
        } else if (useQueryToken) {
            Request.Builder().url("$scheme://$host:$port/ws?token=$token&remoteApiVersion=2").build()
        } else {
            // The token travels as a subprotocol, never in the address.
            Request.Builder()
                .url("$scheme://$host:$port/ws?remoteApiVersion=2")
                .header("Sec-WebSocket-Protocol", "$WS_TOKEN_SUBPROTOCOL, $token")
                .build()
        }
        isSocketOpen = false
        var opened = false
        val own = synchronized(attemptLock) { ++attempt }
        val created = socketClient.newWebSocket(request, object : WebSocketListener() {
            /** True while this attempt is the current one; its socket is then the one [send] uses, even before `newWebSocket` has returned. */
            private fun adopt(ws: WebSocket): Boolean = synchronized(attemptLock) {
                if (own != attempt) return@synchronized false
                webSocket = ws
                true
            }

            // Every callback below takes its own `ws` parameter rather than
            // shadowing the outer `webSocket` field, and checks that its attempt
            // is the current one before touching any shared state. Without that
            // check, a stale callback from a superseded attempt (e.g. a slow
            // onFailure arriving just after a fresh reconnect already
            // succeeded and replaced [webSocket]) could flip isSocketOpen/
            // onStatus back to DISCONNECTED for a connection that is, in
            // reality, still open - "un callback viejo no altera la conexion
            // nueva" (this project's own acceptance criterion).
            override fun onOpen(ws: WebSocket, response: Response) {
                if (!adopt(ws)) {
                    // opened for an attempt that was replaced or disconnected meanwhile: nobody else would close it
                    ws.close(1000, null)
                    return
                }
                opened = true
                isSocketOpen = true
                // A reconnect can miss deltas: the first full snapshot after it
                // must never be mistaken for the echo of the last one.
                lastPayloadJson = null
                mainScope.launch { onStatus(WsStatus.CONNECTED) }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (!adopt(ws)) return
                handleMessage(text)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                if (!adopt(ws)) return
                isSocketOpen = false
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (!adopt(ws)) return
                isSocketOpen = false
                mainScope.launch { onStatus(WsStatus.DISCONNECTED) }
                if (code == WS_CLOSE_POLICY_VIOLATION && reason.contains("token in the address", ignoreCase = true)) {
                    // The server closed the ?token= fallback because it no longer reads a token from the address. That is not a rejected session: a new login would
                    // be refused the same way, so go back to the subprotocol and try again after the usual delay (no renewal, no login).
                    useQueryToken = false
                    mainScope.launch { onError("The server does not accept the token in the address; trying again the safer way") }
                    scheduleReconnect()
                    return
                }
                if (code == WS_CLOSE_POLICY_VIOLATION && token != null && !useQueryToken && !queryFallbackTried &&
                    reason.contains("No token provided", ignoreCase = true)
                ) {
                    // A server that predates the subprotocol does not fail the upgrade: it accepts it, finds no ?token= and closes with 1008 "No token provided".
                    // That is not a rejected session (a renewal gets the same answer, which is the sign-in loop): use the token in the address, right away.
                    useQueryToken = true
                    queryFallbackTried = true
                    openSocket()
                    return
                }
                if (code == WS_CLOSE_POLICY_VIOLATION) {
                    // server.ts closes the /ws upgrade with 1008 specifically when the
                    // token query param is missing/invalid/expired (see this class's own
                    // ?token= in openSocket()) - retrying the exact same token every
                    // RECONNECT_DELAY_MS forever just spins against a server that will
                    // never accept it, and silently masks a session the user actually
                    // needs to re-authenticate. Surface it instead and stop reconnecting;
                    // the ViewModel's own login() supplies a fresh token to try again.
                    closingByUser = true
                    mainScope.launch {
                        onError(WS_UNAUTHORIZED_MESSAGE)
                        onUnauthorized?.invoke()
                    }
                    return
                }
                scheduleReconnect()
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (!adopt(ws)) return
                isSocketOpen = false
                if (!opened && token != null && !useQueryToken && !closingByUser && response != null) {
                    // The server answered the upgrade but refused it before it ever opened: an older server that only
                    // reads ?token=. Try that once, right away. (No answer at all is a network problem, not a protocol one.)
                    useQueryToken = true
                    openSocket()
                    return
                }
                if (!opened) useQueryToken = false
                mainScope.launch {
                    onStatus(WsStatus.DISCONNECTED)
                    onError("WebSocket connection lost: ${t.message ?: t::class.simpleName}")
                }
                scheduleReconnect()
            }
        })
        // unless a callback has already started a newer attempt (the token fallbacks do, from inside the listener) or disconnect() ran
        synchronized(attemptLock) { if (own == attempt) webSocket = created }
    }

    /** 
     * Processes an incoming raw WebSocket message. 
     * @param text The received message text.
     */
    private fun handleMessage(text: String) {
        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            mainScope.launch { onError("The WebSocket message is not valid JSON: ${e.message}") }
            return
        }

        // Handle server-side error messages (e.g. Auth failure before close)
        val error = json.optStr("error")
        if (error.isNotEmpty()) {
            mainScope.launch { onError(error) }
            return
        }

        val type = json.optStr("type")
        if (type == "claims") {
            val handler = onClaims
            if (handler != null) mainScope.launch { handler(json) }
            return
        }
        if (type == "stop-state") {
            val handler = onStopState
            if (handler != null) mainScope.launch { handler(json) }
            return
        }
        if (type == "canota_progress") {
            val handler = onCanOtaProgress
            if (handler != null) mainScope.launch { handler(json) }
            return
        }
        if (type == "delta" && json.optInt("schema") == 2 && json.has("robotId")) {
            val handler = onDelta
            if (handler != null) {
                mainScope.launch { handler(json) }
                return
            }
            // No onDelta wired up - falls through to the payload check below,
            // which safely no-ops (a schema-2 delta has no `payload` key)
            // rather than crash or apply a corrupted full-tree replace.
        }
        if (type != "settings" && type != "delta") return

        val payload = json.optJSONObject("payload") ?: return

        // Simple idempotency guard. No semantic check is needed because
        // the server doesn't broadcast the echo back to the sender.
        val payloadJson = payload.toString()
        if (payloadJson == lastPayloadJson) return

        lastPayloadJson = payloadJson
        queryFallbackTried = false
        // Dispatched to Main, not called directly from this (background)
        // thread - see mainScope's own comment above.
        mainScope.launch { onSettings(payload) }
    }

    /** 
     * Sends the current state to the server via WebSocket.
     * @param payload The state payload to send.
     * @return True if the message was sent, false if the socket is closed.
     */
    fun send(payload: JSONObject): Boolean {
        // Check real connectivity BEFORE the echo-guard, not after - and
        // check isSocketOpen, not just "webSocket is non-null" (the
        // field stays non-null, pointing at a dead socket, for the
        // entire reconnect window after a real close/failure). A payload
        // that happens to match the last one sent/received would otherwise
        // return "true" (nothing to do) regardless of whether the socket is
        // actually connected, reporting a fake success for exactly the case
        // that matters most: a repeated send right after a drop.
        val socket = webSocket
        if (socket == null || !isSocketOpen) return false
        val payloadJson = payload.toString()
        if (payloadJson == lastPayloadJson) return true
        /** Envelope following the REMOTE_API.md contract. */
        val envelope = JSONObject().put("type", "settings").put("payload", payload)
        val sent = socket.send(envelope.toString())
        if (sent) lastPayloadJson = payloadJson
        return sent
    }

    /** 
     * Schedules a reconnection attempt after a delay. 
     */
    private fun scheduleReconnect() {
        if (closingByUser) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(reconnectDelayMs)
            if (!closingByUser) openSocket()
        }
    }

    /** 
     * Disconnects the WebSocket and stops auto-reconnection. 
     */
    fun disconnect() {
        closingByUser = true
        isSocketOpen = false
        reconnectJob?.cancel()
        synchronized(attemptLock) {
            attempt++
            webSocket?.close(1000, "App closed")
            webSocket = null
        }
        scope.cancel()
        mainScope.cancel()
    }
}
