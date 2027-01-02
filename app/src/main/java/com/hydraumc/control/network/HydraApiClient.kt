// =============================================================================
// HYDRA-UMC CONTROL - REST API client for communication with the HYDRA-UMC-SERVER backend
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
//
// Talks the exact contract in HYDRA-UMC-SERVER/docs/REMOTE_API.md (that
// document itself admits it can drift from server.ts, the real source of
// truth - verify against the server's own code before trusting it blindly).
// HYDRA-UMC-SERVER is the headless Node/Express+WebSocket backend split out
// of HYDRA-UMC STUDIO's own process - this client talks to that backend
// directly, not to STUDIO's (now frontend-only) web app:
//   - GET  /api/hydra-info          - discovery/identity, 404 if
//     SystemSettings.remoteAccess.enabled is explicitly false
//   - GET  /api/settings            - full current state
//   - POST /api/settings            - overwrite the whole state,
//     read-modify-write, no granular per-field PATCH exists
//   - POST /api/robot/:id/command   - atomic per-robot command (stop/play/
//     pause/jog/tool/valve/pump/speed/vision) - server.ts computes
//     affectedIds (self + combinedWith) itself, persists to disk, and
//     broadcasts a WS "delta" to every connected client (the sender included). This is what
//     every mutation in this app (RobotViewModel.kt's own
//     sendAtomicCommand()) uses: a much smaller payload than a full
//     POST /api/settings for a single jog tick, and it lets the server (not
//     every client independently) own the combinedWith fan-out logic.
//
// Deliberately built on plain OkHttp + org.json rather than Retrofit/Gson.
// =============================================================================
package com.hydraumc.control.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import hydra.umc.client.HydraAppUpdatePackage
import hydra.umc.client.HydraPostPushDevicesBody
import hydra.umc.client.HydraPostRobotByIdClaimBody
import hydra.umc.client.HydraPostRobotByIdJogArmBody
import hydra.umc.client.HydraPostRobotByIdReleaseBody
import hydra.umc.client.HydraPostTotpBeginBody
import hydra.umc.client.HydraPostTotpConfirmBody
import hydra.umc.client.HydraPostTotpDisableBody
import hydra.umc.client.HydraPostTotpRecoveryCodesBody
import hydra.umc.client.HydraPostWatchReleaseNoticeBody
import hydra.umc.client.HydraSuccess
import hydra.umc.client.HydraTotpConfirmed
import hydra.umc.client.HydraTotpEnrolment
import hydra.umc.client.HydraTotpStatus
import hydra.umc.client.HydraServerClient
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.hydraumc.control.BuildConfig
import com.hydraumc.control.contracts.RobotCommandContract
import com.hydraumc.control.contracts.RobotRead
import com.hydraumc.control.contracts.WatchAssistantReply
import com.hydraumc.control.contracts.WatchSystemStatus
import com.hydraumc.control.contracts.WatchVoiceTurn
import com.hydraumc.control.contracts.revisionOf
import com.hydraumc.common.optStr
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Media type for JSON request bodies. */
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/** 
 * Custom exception for errors occurring during API communication.
 * @param message Human-readable error description.
 * @param cause The underlying cause of the exception.
 */
class HydraApiException(
    message: String,
    cause: Throwable? = null,
    /** HTTP status of the server's answer, or null when there was none (network failure). */
    val httpCode: Int? = null,
    /** The stable `code` field of the server's JSON error body (TOKEN_EXPIRED, TOKEN_INVALID, ...), when it sent one. */
    val serverCode: String? = null,
    /** The server's own `error` text, when it sent one. */
    val serverMessage: String? = null,
    /** The revision the server put in a 412 answer: the one the robot is at now. */
    val revision: String? = null,
    /** The sign-in answered `totpRequired`: the account has a second factor and a code is needed (or the one sent was wrong). */
    val totpRequired: Boolean = false,
    /** Seconds of the `Retry-After` header of the answer (a 429), when it sent one. */
    val retryAfterSeconds: Int? = null,
) : IOException(message, cause) {
    /** 412 `revision-mismatch`: the robot changed since this phone read it, so a conditional write was refused and nothing was applied. */
    val isRevisionMismatch: Boolean get() = httpCode == 412 || serverCode == "revision-mismatch"

    /** True when a new login or a refresh would cure this answer: a 401, or a 403 that says the token expired or is invalid. */
    val isSessionProblem: Boolean
        get() = httpCode == 401 || (httpCode == 403 && (serverCode == "TOKEN_EXPIRED" || serverCode == "TOKEN_INVALID"))

    /** A 403 that is about the account's role, not about the session. */
    val isPermissionDenied: Boolean get() = httpCode == 403 && !isSessionProblem && !isJogNotArmed

    /** The robot is reserved and the server refused this client (409): another account, another controller, or no controller id. */
    val isReservedByAnother: Boolean get() = httpCode == 409

    /** 409 `other-account`: another account holds the reservation. */
    val isOtherAccount: Boolean get() = httpCode == 409 && serverCode == "other-account"

    /** 409 `other-controller`: this account holds it from another controller (another phone, window or tab). */
    val isOtherController: Boolean get() = httpCode == 409 && serverCode == "other-controller"

    /** `controller-id-required`: the reservation names a controller and the request named none (409), or the server requires one to reserve (400). */
    val isControllerIdRequired: Boolean get() = serverCode == "controller-id-required"

    /** 403 `jog-not-armed`: the administrator requires the jog to be armed first and it is not. */
    val isJogNotArmed: Boolean get() = httpCode == 403 && serverCode == "jog-not-armed"

    /** 409 `stale-sequence`: a later numbered motion command of this controller already reached the robot, so this one arrived out of order and was not applied. */
    val isStaleSequence: Boolean get() = httpCode == 409 && serverCode == "stale-sequence"

    /** 400 `home-pose-mismatch` or 422 `home-out-of-limits`: the server refused to send the robot home (the pose is not the home pose of its model, or a joint would leave its range); the robot did not move. */
    val isHomeRejected: Boolean get() = (httpCode == 400 && serverCode == "home-pose-mismatch") || (httpCode == 422 && serverCode == "home-out-of-limits")

    /** 423 `server-read-only`: the whole server is in read-only mode and changes nothing except STOP and the safe-mode disable. */
    val isServerReadOnly: Boolean get() = serverCode == "server-read-only"

    /** 423 `robot-disabled`: the robot is in safe mode and refuses every command but STOP until an administrator enables it. */
    val isRobotDisabled: Boolean get() = (httpCode == 423 && serverCode != "server-read-only" && !isGlobalStopLatched) || serverCode == "robot-disabled"

    /** The global stop of the server is on: nothing moves until an administrator releases it. */
    val isGlobalStopLatched: Boolean get() = serverCode == "global-stop-latched"

    /** The server is rate limiting this client (429). */
    val isRateLimited: Boolean get() = httpCode == 429

    /** The server does not have the route (an older server answers 404). */
    val isNotFound: Boolean get() = httpCode == 404
    val isServerError: Boolean get() = (httpCode ?: 0) in 500..599

    /** The server refused the command itself (an unknown command, a value it cannot take). */
    val isRejectedCommand: Boolean get() = httpCode == 400
}

/**
 * Client class responsible for making HTTP requests to a HYDRA-UMC server.
 * @property host The target host address.
 * @property port The target port number.
 * @property client The OkHttpClient instance to use.
 */
class HydraApiClient(
    val serverHost: String,
    val serverPort: Int,
    private val client: OkHttpClient = HydraHttp.client(),
    /** How to reach the server (see [TlsMode]); the user's setting at the time the client is made. */
    private val tlsMode: TlsMode = TlsSettingsStore.current.effectiveMode,
) : LoginEndpoint, TotpEndpoint {

    /** Base URL of the target HYDRA-UMC server - starts as plain HTTP, and
     * getHydraInfo() below switches it to HTTPS the first time a plain-HTTP
     * probe gets no answer at all and an HTTPS one does. */
    var baseUrl: String = (if (startsWithTls(tlsMode)) "https" else "http") + "://$serverHost:$serverPort"
        private set

    /** The server this client was made for (see [SessionBinding.id]): nothing of it is ever sent anywhere else. */
    val serverId: String = SessionBinding.id(serverHost, serverPort)

    /** True once getHydraInfo() has confirmed this server only answers over
     * HTTPS (server.ts's own optional TLS_CERT_PATH/TLS_KEY_PATH - see that
     * file's own comment - switches it to HTTPS/WSS-only, no HTTP fallback
     * of its own). Callers that build their own URL against a server (the
     * camera stream, the embedded 3D view) read this to match. */
    val usesTls: Boolean get() = baseUrl.startsWith("https://")

    /** Current authentication token. */
    override var authToken: String? = null

    /** Opaque refresh token from the last login, exchanged at /api/refresh for a new access token. */
    override var refreshToken: String? = null

    /** Exchanges [refreshToken] for a new access token (and a rotated refresh token). */
    override suspend fun refresh(token: String): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject().put("refreshToken", token).toString().toRequestBody(JSON_MEDIA_TYPE)
        executeExpectingJson(Request.Builder().url("$baseUrl/api/refresh").post(body).build())
    }

    /** Revokes [token] on the server; best effort, never throws. */
    override suspend fun logout(token: String) = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("refreshToken", token).toString().toRequestBody(JSON_MEDIA_TYPE)
            executeExpectingJson(Request.Builder().url("$baseUrl/api/logout").post(body).build())
        } catch (_: Exception) {
        }
        Unit
    }

    /**
     * Asks for the short-lived ticket that opens the live camera streams, the
     * saved photos and the recordings (an image view cannot send an
     * Authorization header). Returns null when the server has no such route
     * (an older server) or the call fails - the caller then falls back to the
     * bearer header, which the server also accepts.
     */
    suspend fun fetchCameraTicket(): String? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$baseUrl/api/camera/ticket")
                .header("Authorization", "Bearer ${authToken ?: ""}")
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val ticket = executeExpectingJson(request).optString("ticket", "")
            ticket.ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun login(username: String, password: String): JSONObject = login(username, password, null)

    /** Signs in; [totp] is the code of the second factor (an app code or a recovery code), sent only when the account asked for it. */
    override suspend fun login(username: String, password: String, totp: String?): JSONObject = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("username", username).put("password", password)
        if (!totp.isNullOrBlank()) payload.put("totp", totp)
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder().url("$baseUrl/api/login").post(body).build()
        executeExpectingJson(request)
    }

    /** The Android apps the server of the cell hands out; a server with it switched off (or older) answers 404. */
    suspend fun getAppUpdates(): List<HydraAppUpdatePackage> = typedCall { api -> api.getAppUpdates().apps }

    /**
     * Writes the APK of [app] ("phone" or "watch") into [target] and returns the SHA-256 of what arrived. Never more than [size] bytes: an answer that is
     * longer or shorter is a failure. The caller verifies the file before using it. The answer is bytes, so it does not go through the typed client.
     */
    suspend fun downloadAppApk(app: String, target: java.io.File, size: Long, onProgress: (Long) -> Unit = {}): String = withContext(Dispatchers.IO) {
        require(app == "phone" || app == "watch")
        val request = Request.Builder().url("$baseUrl/api/app-updates/$app/apk").header("Authorization", "Bearer ${authToken ?: ""}").build()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw HydraApiException("HTTP ${response.code} from $baseUrl${request.url.encodedPath}", httpCode = response.code)
                val body = response.body ?: throw HydraApiException("Empty answer from $baseUrl${request.url.encodedPath}")
                var done = 0L
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            done += read
                            if (done > size) throw HydraApiException("The file of the server is longer than it said")
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            onProgress(done)
                        }
                    }
                }
                if (done != size) throw HydraApiException("The download was cut short: $done of $size bytes")
            }
        } catch (e: HydraApiException) {
            throw e // it is an IOException too, and it carries the status of the refusal
        } catch (e: IOException) {
            throw HydraApiException("Could not download the app from $baseUrl: ${e.message}", e)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    // The second factor of the account (the typed client of the SDK carries the five calls). The key and the codes of the answers are handed to the
    // caller and never written anywhere here.
    /** Tells the server whether this phone tells its watch about a newer release (shown to an administrator; nothing else happens). */
    suspend fun postWatchReleaseNotice(deviceId: String, notifiesWatch: Boolean) {
        typedCall { api -> api.postWatchReleaseNotice(HydraPostWatchReleaseNoticeBody(deviceId, "android", notifiesWatch)) }
    }

    /** Tells the server the Firebase token of this phone, for the account of the signed-in session. */
    suspend fun postPushDevice(token: String, locale: String) {
        typedCall { api -> api.postPushDevices(HydraPostPushDevicesBody(token, "android", locale)) }
    }

    /** Takes the token back. */
    suspend fun deletePushDevice(token: String) {
        typedCall { api -> api.deletePushDevicesByToken(token) }
    }

    override suspend fun totpStatus(): HydraTotpStatus = typedCall { api -> api.getTotpStatus() }

    override suspend fun totpBegin(password: String): HydraTotpEnrolment = typedCall { api -> api.postTotpBegin(HydraPostTotpBeginBody(password)) }

    override suspend fun totpConfirm(code: String): HydraTotpConfirmed = typedCall { api -> api.postTotpConfirm(HydraPostTotpConfirmBody(code)) }

    override suspend fun totpDisable(password: String, code: String): HydraSuccess =
        typedCall { api -> api.postTotpDisable(HydraPostTotpDisableBody(password, code)) }

    override suspend fun totpNewRecoveryCodes(password: String, code: String): HydraTotpConfirmed =
        typedCall { api -> api.postTotpRecoveryCodes(HydraPostTotpRecoveryCodesBody(password, code)) }

    /** 
     * Performs a one-shot probe to identify a HYDRA-UMC server. 
     * @return The JSON response if successful and identified, null otherwise.
     */
    suspend fun getHydraInfo(): JSONObject? = withContext(Dispatchers.IO) {
        val direct = probeHydraInfo(baseUrl)
        if (direct != null) return@withContext direct
        // A server with TLS_CERT_PATH/TLS_KEY_PATH set answers nothing
        // sensible to plain HTTP (a raw TLS-less socket read of a TLS
        // handshake, not a real HTTP response) - retry once over HTTPS
        // before giving up, and remember it via baseUrl for every later
        // call through this same client. Never the other way around: a
        // plain-HTTP server that fails is just offline, not a reason to
        // guess at HTTPS.
        if (mayFallBackToHttps(tlsMode) && baseUrl.startsWith("http://")) {
            val httpsUrl = baseUrl.replaceFirst("http://", "https://")
            val viaHttps = probeHydraInfo(httpsUrl)
            if (viaHttps != null) {
                baseUrl = httpsUrl
                return@withContext viaHttps
            }
        }
        null
    }

    /** One real probe of GET {base}/api/hydra-info, never throwing - see
     * getHydraInfo()'s own comment for why this exists as its own function. */
    private suspend fun probeHydraInfo(base: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("$base/api/hydra-info").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val json = JSONObject(body)
                // Check if it's a valid HYDRA-UMC server by looking for the remote API version
                if (!json.has("remoteApiVersion")) return@withContext null
                json
            }
        } catch (e: Exception) {
            // Network error / malformed JSON / timeout - same "not found" bucket.
            null
        }
    }

    /** 
     * Fetches the full system settings from the server.
     * @return The current state as a JSONObject.
     * @throws HydraApiException if the request fails.
     */
    suspend fun getSettings(): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/settings")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingJson(request)
    }

    /**
     * @param urgent True for a STOP: the call gets short timeouts (2 s) so a
     * stuck connection is given up and retried quickly instead of holding the
     * stop for the 15 s an ordinary command may wait.
     */
    suspend fun postRobotCommand(robotId: Int, payload: JSONObject, urgent: Boolean = false, ifMatch: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val command = numbered(payload)
            // The motion request of version 2.0 when it is on here and the server announces it (MotionPresets).
            val motion = if (MotionPresets.enabled && motionAnnounced) MotionPresets.requestFor(command, MotionPresets.preset) else null
            if (motion != null && command.has("seq")) motion.put("seq", command.get("seq"))
            // The body of the version 2.0 request is closed: the controller goes in its header only.
            val body = motion ?: command.put("controllerId", SessionController.id)
            val request = Request.Builder()
                .url(if (motion != null) "$baseUrl/api/robot/$robotId/motion" else "$baseUrl/api/robot/$robotId/command")
                .header("Authorization", "Bearer ${authToken ?: ""}")
                .header("X-Controller-Id", SessionController.id)
                .apply { if (ifMatch != null) header("If-Match", ifMatch) }
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                executeExpectingJson(request, if (urgent) urgentClient() else client)
            } catch (e: HydraApiException) {
                // Switched off on the server in the meantime: nothing moved, and the next command goes out in version 1.
                if (motion != null && e.serverCode == "motion-v2-disabled") motionAnnounced = false
                throw e
            }
        }

    /** Whether this server was last seen to take motion requests of version 2.0 (false until it says so). */
    @Volatile
    var motionAnnounced: Boolean = false
        private set

    /** Asks GET /api/motion/capability; a server without the route, or that cannot be reached, does not announce it. */
    suspend fun refreshMotionCapability(): Boolean {
        motionAnnounced = try {
            typedCall { api -> api.getMotionCapability().motionV2 }
        } catch (e: HydraApiException) {
            if (e.isSessionProblem) throw e
            false
        }
        return motionAnnounced
    }

    /** Puts the next `seq` on a motion command (or a stop), so the server can order them; any other command goes out as it is. */
    private fun numbered(payload: JSONObject): JSONObject {
        if (CommandSequence.isNumbered(payload.optString("command"))) payload.put("seq", CommandSequence.next())
        return payload
    }

    /** Every active reservation (GET /api/claims): who controls which robot. */
    suspend fun getClaims(): List<ClaimInfo> = typedCall { api -> ClaimInfo.listFromJson(asJson(api.getClaims().toJson())) }

    /**
     * Reserves a robot for this account on this controller. [ttlMs] null lets the server pick its
     * default; [force] (administrators only) takes over a reservation held by someone else.
     */
    suspend fun postClaim(robotId: Int, ttlMs: Long? = null, force: Boolean = false, ifMatch: String? = null): JSONObject = typedCall(reservations) { api ->
        val body = HydraPostRobotByIdClaimBody(ttlMs = ttlMs?.toDouble(), force = if (force) true else null, controllerId = SessionController.id)
        asJson(api.postRobotByIdClaim(robotId.toLong(), headerIfMatch = ifMatch, headerXControllerId = SessionController.id, body = body).toJson())
    }

    /** Releases the reservation of a robot held by this account on this controller (idempotent on the server). */
    suspend fun postRelease(robotId: Int, ifMatch: String? = null): JSONObject = typedCall(reservations) { api ->
        val body = HydraPostRobotByIdReleaseBody(controllerId = SessionController.id)
        asJson(api.postRobotByIdRelease(robotId.toLong(), headerIfMatch = ifMatch, headerXControllerId = SessionController.id, body = body).toJson())
    }

    /** Arms (true) or disarms (false) the jog of one robot; only demanded by the server when the administrator turned it on. */
    suspend fun postJogArm(robotId: Int, armed: Boolean): JSONObject = typedCall { api ->
        asJson(api.postRobotByIdJogArm(robotId.toLong(), HydraPostRobotByIdJogArmBody(armed = armed, controllerId = SessionController.id), headerXControllerId = SessionController.id).toJson())
    }

    /**
     * One small request to the server and how long it took, in milliseconds: the sample of the link health. It uses the
     * route every server answers without a session; nothing is read from the body. A failure (no answer, an error
     * status or the time limit) is thrown as a [HydraApiException].
     */
    suspend fun pingRoundTripMs(timeoutMs: Long): Long = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$baseUrl/api/hydra-info").get().build()
        val started = System.nanoTime()
        try {
            client.newBuilder().callTimeout(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS).build().newCall(request).execute().use { response ->
                response.body?.close()
                if (!response.isSuccessful) throw HydraApiException("HTTP ${response.code} from $baseUrl/api/hydra-info", httpCode = response.code)
            }
        } catch (e: IOException) {
            throw HydraApiException("Could not reach $baseUrl: ${e.message}", e)
        }
        (System.nanoTime() - started) / 1_000_000L
    }

    /** The names of the work files (trajectories) a folder of the server lists in its index.json; the folder is checked by [com.hydraumc.control.WorkFiles]. */
    suspend fun getWorkIndexBody(folder: String): String = withContext(Dispatchers.IO) {
        executeExpectingText(Request.Builder().url("$baseUrl/$folder/index.json").header("Authorization", "Bearer ${authToken ?: ""}").get().build())
    }

    /** The content of one work file of a folder (a JSON list of points). */
    suspend fun getWorkFileBody(folder: String, file: String): String = withContext(Dispatchers.IO) {
        executeExpectingText(Request.Builder().url("$baseUrl/$folder/$file").header("Authorization", "Bearer ${authToken ?: ""}").get().build())
    }

    /**
     * Passes the presence heartbeat of the watch to the server ([RobotCommandContract.PRESENCE_RELAY_PATH]); the server
     * decides what a lost heartbeat means. A server that has no such route answers 404, and the caller remembers it.
     */
    suspend fun postPresence(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        executeExpectingJson(
            Request.Builder().url("$baseUrl${RobotCommandContract.PRESENCE_RELAY_PATH}")
                .header("Authorization", "Bearer ${authToken ?: ""}").header("X-Controller-Id", SessionController.id)
                .header("X-Hydra-Client", "watch")
                .post(body.put("controllerId", SessionController.id).toString().toRequestBody(JSON_MEDIA_TYPE)).build(),
            client.newBuilder().callTimeout(RobotCommandContract.PRESENCE_RELAY_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
        )
    }

    /**
     * Passes the two-step confirmation of a spoken order from the watch to the server ([RobotCommandContract.VOICE_CONFIRM_PATH]);
     * the answer is an assistant reply for the new request id. The server still requires the reservation of the robot.
     */
    suspend fun postVoiceConfirm(confirm: com.hydraumc.control.WatchVoiceConfirm): WatchAssistantReply = withContext(Dispatchers.IO) {
        WatchAssistantReply.fromJson(
            executeExpectingJson(
                Request.Builder().url("$baseUrl${RobotCommandContract.VOICE_CONFIRM_PATH}")
                    .header("Authorization", "Bearer ${authToken ?: ""}").header("X-Controller-Id", SessionController.id)
                    .header("X-Hydra-Client", "watch")
                    .post(confirm.toServerJson().put("controllerId", SessionController.id).toString().toRequestBody(JSON_MEDIA_TYPE)).build(),
                client.newBuilder().callTimeout(RobotCommandContract.VOICE_CONFIRM_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
            ),
        )
    }

    /** The safety limits the server holds for one robot's model (GET /api/safety-limits?robotId=); null from an older server without the route. */
    suspend fun getRobotSafety(robotId: Int): RobotSafety? = try {
        typedCall { api -> RobotSafety.fromJson(asJson(api.getSafetyLimits(robotId.toString()).toJson())) }
    } catch (e: HydraApiException) {
        if (e.isNotFound) null else throw e
    }

    /** One robot with its revision (GET /api/robot/:id); null from an older server without the route. */
    suspend fun getRobot(robotId: Int): RobotRead? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/robot/$robotId")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        try {
            val answer = executeExpectingJson(request)
            val robot = answer.optJSONObject("robot") ?: return@withContext null
            RobotRead(robot, revisionOf(answer))
        } catch (e: HydraApiException) {
            if (e.isNotFound) null else throw e
        }
    }

    /**
     * The audit record as the server sent it (GET /api/audit, administrators only), as text: the hash of each line is
     * the SHA-256 of its exact text, so the answer is not parsed here. [query] comes from [AuditRecord.query].
     */
    suspend fun getAuditBody(query: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/audit$query")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingText(request, client)
    }

    /**
     * The clients the server has seen (GET /api/connections/clients) as text, for [ConnectionHistory.parseClients]. An account that is not
     * an administrator is given only its own entries.
     */
    suspend fun getConnectionClientsBody(): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/connections/clients")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingText(request, client)
    }

    /** The faults of the server (GET /api/faults): the active ones and the latest [limit] of the record, as text for [ServerFaults.parse]. Read only. */
    suspend fun getFaultsBody(limit: Int): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/faults?limit=${limit.coerceIn(1, 200)}")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingText(request, client)
    }

    /** The health of the controller board in [slot] (GET /api/ecosystem/node-health). Read only: nothing is sent to the board. */
    suspend fun getBoardHealth(slot: Int): BoardHealth = typedCall { api ->
        val health = api.getEcosystemNodeHealth(slot.toString())
        BoardHealth(
            slot = health.slot.toInt(), online = health.online, heard = health.heard == true, ageMs = health.ageMs,
            flags = health.flagNames.orEmpty(), txErrors = health.txErrors, rxErrors = health.rxErrors, stalls = health.stalls, uptimeS = health.uptimeS,
        )
    }

    /** The arm state of the URTC tools (GET /api/tool-arms). Read only: the reset route of the same service is not used by the app. */
    suspend fun getToolArms(): ToolArmsReading = typedCall { api -> ToolArms.read(api.getToolArms()) }

    /** The latest lines of the history of sign-ins (GET /api/connections/events), newest first, as text for [ConnectionHistory.parseEvents]. */
    suspend fun getConnectionEventsBody(limit: Int): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/connections/events?limit=${limit.coerceIn(1, 500)}")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingText(request, client)
    }

    /** The access options of the server (GET /api/admin/server-config, administrators only) as text, for [ServerSecurity.parse]. */
    suspend fun getServerConfigBody(): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/admin/server-config")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingText(request, client)
    }

    /** Changes access options of the server (PUT /api/admin/server-config, administrators only); the answer is the options as they are now. */
    suspend fun putServerConfigBody(json: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/admin/server-config")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .put(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeExpectingText(request, client)
    }

    /** The safety limits of the server (GET /api/safety-limits) as text, for [SafetyLimitsAdmin.parse]; every account can read them. */
    suspend fun getSafetyLimitsBody(): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/safety-limits")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .get()
            .build()
        executeExpectingText(request, client)
    }

    /** Changes the safety limits (PUT /api/admin/safety-limits, administrators only); the answer carries the limits as they are now. */
    suspend fun putSafetyLimitsBody(json: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/admin/safety-limits")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .put(json.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeExpectingText(request, client)
    }

    /**
     * The global STOP: one call that stops every robot, whoever reserved it.
     * Short timeouts like any stop; the caller decides what to do when it fails.
     */
    suspend fun postStopAll(): StopAllResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/stop-all")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .post("".toRequestBody(JSON_MEDIA_TYPE))
            .build()
        StopAllResult.fromJson(executeExpectingJson(request, urgentClient()))
    }

    /** Takes the global stop off (administrators only). It moves no robot. */
    suspend fun postStopRelease() {
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("$baseUrl/api/stop-all/release")
                .header("Authorization", "Bearer ${authToken ?: ""}")
                .post("".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            executeExpectingJson(request, client)
        }
    }

    private fun urgentClient(): OkHttpClient = client.newBuilder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .build()

    /**
     * Fetches real-time system metrics from the CM5.
     */
    suspend fun getSystemMetrics(): JSONObject = typedCall { api -> asJson(api.getSystemMetrics().toJson()) }

    /**
     * Fetches the server's own real V0 ecosystem-status scan - see
     * server.ts's own getEcosystemStatus() header comment for exactly what
     * this is (sibling repos' own project manifests on the SAME machine
     * the server is running from) and isn't (not a live health check of
     * every ecosystem project as a deployed network service). Same trust
     * tier as getSystemMetrics() above.
     */
    suspend fun getEcosystemStatus(): JSONObject = typedCall { api -> asJson(api.getEcosystemStatus().toJson()) }

    /**
     * Relays a recognised Watch voice turn through the authenticated Server
     * boundary. Server owns the Voice UI credential; Android and the watch
     * never receive it and this route cannot actuate a robot.
     */
    suspend fun postWatchVoiceTurn(turn: WatchVoiceTurn): WatchAssistantReply = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/voice/turn")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            // Real, distinct client identity for this relay call - see
            // sharedHttpClient's own comment for why this must be set here
            // rather than left to the interceptor's "android" default:
            // server.ts's Config > Remote Access "Watch" toggle can only
            // gate this specific call, independent of this same phone's
            // own direct access, if it's actually labeled "watch".
            .header("X-Hydra-Client", "watch")
            .post(turn.toJson().toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        WatchAssistantReply.fromJson(executeExpectingJson(request))
    }

    /**
     * Sends this phone's own typed/recognised voice turn - the in-app
     * assistant button (VoiceAssistantDialog), not a relay on a paired
     * Watch's behalf. Same wire shape and same Server route as
     * postWatchVoiceTurn() above (Server does not distinguish the two
     * beyond the client-identity header below), reusing WatchVoiceTurn/
     * WatchAssistantReply rather than duplicating an identical contract -
     * their name predates this second caller.
     */
    suspend fun postVoiceTurn(turn: WatchVoiceTurn): WatchAssistantReply = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/voice/turn")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            // Deliberately no "X-Hydra-Client: watch" header here - left to
            // the shared interceptor's own "android" default, so Config >
            // Remote Access > Android gates this call, independently of the
            // separate Watch toggle postWatchVoiceTurn() answers to (see
            // that method's own comment, and server.ts's own
            // remoteAccessAllowed()).
            .post(turn.toJson().toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        WatchAssistantReply.fromJson(executeExpectingJson(request))
    }

    /** Fetches the small authenticated health card intended for Wear surfaces. */
    suspend fun getWatchSystemStatus(): WatchSystemStatus = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/api/watch/system-status")
            .header("Authorization", "Bearer ${authToken ?: ""}")
            .header("X-Hydra-Client", "watch") // see postWatchVoiceTurn()'s own comment above
            .get()
            .build()
        WatchSystemStatus.fromJson(executeExpectingJson(request))
    }

    /**
     * Executes a network request and expects a JSON object.
     * @param request The OkHttp Request to execute.
     * @return The response body parsed as a JSONObject.
     */
    private fun executeExpectingJson(request: Request, callClient: OkHttpClient = client): JSONObject {
        val text = executeExpectingText(request, callClient)
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw HydraApiException("The answer is not valid JSON: ${e.message}", e)
        }
    }

    /** Executes a network request and gives the body of a successful answer as text; any other answer is a [HydraApiException]. */
    private fun executeExpectingText(request: Request, callClient: OkHttpClient = client): String = executeWithHeaders(request, callClient).first

    /**
     * The typed client of the SDK (`hydra.umc.client.HydraServerClient`), carried over the same HTTP client, token and error rules as the calls written
     * by hand in this class (see [OkHttpHydraTransport]). docs/typed_client_inventory.json says which routes go through it.
     */
    private val transport by lazy { OkHttpHydraTransport({ baseUrl }, { authToken }, { client }, ::executeWithHeaders) }

    private val typed: HydraServerClient by lazy { HydraServerClient(transport) }

    /** The typed client of the reservation routes: over answers completed by [completeReservationAnswer]. */
    private val reservations: HydraServerClient by lazy { HydraServerClient { request -> completeReservationAnswer(transport.send(request)) } }

    /**
     * One call of the typed client. A refusal or a network failure arrives as the [HydraApiException] it always was; an answer that does not have
     * the shape of the contract (a field missing or of another type) is a [HydraApiException] too, never a crash of the caller.
     */
    private suspend fun <T> typedCall(call: suspend (HydraServerClient) -> T): T = typedCall(typed, call)

    private suspend fun <T> typedCall(api: HydraServerClient, call: suspend (HydraServerClient) -> T): T = withContext(Dispatchers.IO) {
        try {
            call(api)
        } catch (e: HydraApiException) {
            throw e
        } catch (e: ClassCastException) {
            throw HydraApiException("The answer does not have the shape of the server contract: ${e.message}", e)
        } catch (e: NullPointerException) {
            throw HydraApiException("The answer does not have the shape of the server contract: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw HydraApiException("The request does not fit the server contract: ${e.message}", e)
        }
    }

    /** The answer of a typed call as the JSON object its callers read. */
    private fun asJson(model: Map<String, Any?>): JSONObject = OkHttpHydraTransport.encode(model) as JSONObject

    /** Like [executeExpectingText], with the headers of the answer. */
    private fun executeWithHeaders(request: Request, callClient: OkHttpClient = client): Pair<String, Headers> {
        val response = try {
            callClient.newCall(request).execute()
        } catch (e: IOException) {
            throw HydraApiException("Could not reach $baseUrl: ${e.message}", e)
        }
        response.use {
            // a connection that dies while the body is read is a network failure like any other
            val bodyString = try {
                it.body?.string()
            } catch (e: IOException) {
                throw HydraApiException("Could not read the answer from $baseUrl: ${e.message}", e)
            }
            if (!it.isSuccessful) {
                // The server's error body carries a reason (`error`) and, for the
                // auth middleware, a stable `code` - keep both so the caller can
                // tell an expired session from a missing permission, an unknown
                // command (400) or a robot reserved by someone else (409).
                val errorBody = try {
                    if (bodyString.isNullOrEmpty()) null else JSONObject(bodyString)
                } catch (_: Exception) {
                    null
                }
                throw HydraApiException(
                    "HTTP ${it.code} from $baseUrl${request.url.encodedPath}",
                    httpCode = it.code,
                    serverCode = errorBody?.optStr("code")?.ifEmpty { null },
                    serverMessage = errorBody?.optStr("error")?.ifEmpty { null },
                    revision = revisionOf(errorBody),
                    totpRequired = errorBody?.optBoolean("totpRequired", false) == true,
                    retryAfterSeconds = it.header("Retry-After")?.trim()?.toIntOrNull(),
                )
            }
            if (bodyString == null) {
                throw HydraApiException("Empty answer from $baseUrl${request.url.encodedPath}")
            }
            return bodyString to it.headers
        }
    }

    companion object {
        /**
         * What a server may leave out of the answer to a claim or a release that the app still accepts: a server of the first
         * contract sends no `revision` (an empty one is never used as If-Match), and the release of a robot that was never
         * reserved has no `reservationHistory`. Anything else that is missing stays an error.
         */
        internal fun completeReservationAnswer(answer: Any?): Any? {
            if (answer !is Map<*, *> || answer["success"] !is Boolean) return answer
            return mapOf<Any?, Any?>("revision" to "", "reservationHistory" to emptyList<Any?>()) + answer
        }

        /** Required TLS means the very first request already goes to https. */
        internal fun startsWithTls(mode: TlsMode): Boolean = mode == TlsMode.REQUIRED

        /**
         * What this app puts in `X-Hydra-Client`: its type and, after a slash, its version (`android/0.7.5`). The server compares the
         * type only (the version goes to its history of connections), so the version never opens or closes access. A version that is
         * not a plain version string is left out and the header is just `android`.
         */
        internal fun clientHeaderValue(version: String?): String =
            if (version != null && Regex("[0-9A-Za-z._-]{1,24}").matches(version)) "android/$version" else "android"

        /** Only the automatic mode tries https after a plain probe found nothing. */
        internal fun mayFallBackToHttps(mode: TlsMode): Boolean = mode == TlsMode.AUTO

        /**
         * Shared OkHttpClient instance with optimized timeouts.
         *
         * The interceptor self-identifies every request to server.ts's own
         * per-client remote-access toggles (Config > Remote Access in the
         * browser UI) - lets the project owner disable this app's own access
         * without also blocking SUITE/iOS, or vice versa. Only GET
         * /api/hydra-info actually checks this header server-side; sending
         * it on every request is simpler than special-casing just that one
         * call, and harmless everywhere else.
         *
         * Defaults to "android/<version>", but never overrides a value the request
         * itself already set - postWatchVoiceTurn()/getWatchSystemStatus()
         * below set "watch" explicitly, since those 2 calls relay a
         * request on the paired Watch's behalf rather than this app's own
         * traffic, and server.ts's own remoteAccess.watch toggle needs a
         * real, distinct header to gate on to be anything but cosmetic.
         */
        val sharedHttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .addInterceptor(PlainRemoteGuard())
            .addInterceptor(ListenOnlyInterceptor())
            .addInterceptor { chain ->
                val original = chain.request()
                val clientType = original.header("X-Hydra-Client") ?: clientHeaderValue(BuildConfig.VERSION_NAME)
                chain.proceed(original.newBuilder().header("X-Hydra-Client", clientType).build())
            }
            .build()
    }
}
