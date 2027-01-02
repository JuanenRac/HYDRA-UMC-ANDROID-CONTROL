<!-- =============================================================================
HYDRA-UMC-ANDROID-CONTROL - Paired Watch voice relay contract
Copyright (C) JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
GPL-3.0-or-later - see LICENSE
============================================================================= -->

# Paired Watch voice relay

Android Control owns the authenticated client session to HYDRA-UMC-SERVER.
`WatchVoiceRelayService` receives only an already-recognised,
user-initiated `WatchVoiceTurn` through the Wear OS Data Layer. It loads the
phone's encrypted Server session, relays the text through the bounded Server
endpoint and sends back a typed `WatchAssistantReply`.

```text
Wear microphone -> system STT -> paired Android transport
  -> POST /api/voice/turn (Server bearer token)
  -> loopback HYDRA-UMC-VOICE-UI -> assistant reply
  -> paired Android transport -> Wear UI/TTS/haptics
```

`HydraApiClient` also reads `GET /api/watch/system-status` into a compact
`WatchSystemStatus` card. Neither method calls the robot command API or
modifies `HydraState`; a motion-related assistant reply is explicitly marked
`requiresConfirmation` and must be confirmed through a primary control UI.

## The security status of the server, read only

The watch can ask for what the server's security options and its history of connections say (`/hydra-umc/server-security-request/v1`). The phone reads
`GET /api/admin/server-config` and `GET /api/connections/clients` with the session of the person who signed in (an administrator; the server refuses anybody
else), builds a `WatchServerSecurityStatus` (`WatchServerSecurity.kt`) and answers on `/hydra-umc/server-security/v1`:

```json
{"type": "server_security_status", "protocolVersion": 1, "loweredSwitches": ["health.open"], "lockedSwitches": 2, "activeClients": 3, "failedLogins": 1}
```

`loweredSwitches` lists, by the `section.key` id the server uses, the options that are on the value that lowers the protection (`health.open`,
`connections.recordAddress`, `camera.open`, `websocket.allowQueryToken`, `logging.redactSecrets`, `camera.credentialsViaEnv`, `install.newInstallTls`); an option
the server does not report is not counted. `lockedSwitches` counts the options the environment of the server fixes; `activeClients` and `failedLogins` come from
the history of connections. The phone writes nothing to the server and the watch has no message that writes. When the options cannot be read (the account is not
an administrator, the server does not answer, a server that predates the options) the watch gets the same "offline" status card as for a failed status request.
The rules and the vectors are in `docs/watch_relay_contract.json`, which this repository keeps identical to the one of HYDRA-UMC-WATCH.

The Data Layer is the official paired Android/Wear transport, not a custom
Bluetooth socket. Google Play services accepts messages only when the Watch
and Android Control APKs have the same `applicationId`
(`com.hydraumc.control`) and signing certificate; it encrypts the channel
over Bluetooth or its relay path. The Watch never receives the Server JWT or
Voice UI token. A real paired device remains required to validate radio,
account and speech-engine behaviour.

## Four safety limits on the wrist, readable and changeable only in the safe direction

The watch can ask for four of the safety limits of the server (`/hydra-umc/safety-limits-request/v1`): whether the jog must be armed, whether a reservation must
name its controller, whether the motion request of version 2.0 is on and the highest preset it allows. The phone reads them (`WatchSafetyLimits.kt`) and
answers on `/hydra-umc/safety-limits/v1`:

```json
{"type": "safety_limits_status", "protocolVersion": 1, "armRequired": true, "requireControllerId": false, "motionEnabled": false, "motionMaxPreset": "slow", "auditSeconds": 10}
```

The watch can also ask for one of the four to be set to a value (`/hydra-umc/safety-limits-change/v1`, `{"type": "safety_limits_change", "protocolVersion": 1, "requestId": "...", "field": "armRequired", "value": "true"}`), after two deliberate taps on the wrist. The phone applies the change
only when it does not lower a protection (turning a check on, lowering the highest preset or turning the motion request off); a change that would lower one is
not applied: the answer carries `"outcome": "needs_phone"` and the person makes it in the app, where it asks for a typed word and the unlock of the phone. The phone keeps a line
in Notices naming the limit that the watch changed (never the value) and the server records the change in its audit record. An account that is not an administrator gets `"outcome": "refused"`.
Numbers (the size of a jog, the bed, the audit interval, the ceilings of the tool speed) are not changed from the wrist.

## This app's own voice assistant button

`POST /api/voice/turn` also has a second, independent caller:
`HydraApiClient.postVoiceTurn()`, used by this app's own in-app
`VoiceAssistantDialog` (mic icon in the top bar) - this phone's own
operator asking/ordering something directly, not relaying a paired
Watch's request. The two calls share the exact same request/reply shape
and Server route, but `postVoiceTurn()` deliberately omits the
`X-Hydra-Client: watch` header `postWatchVoiceTurn()` sets, so Server's
Config > Remote Access gates them independently (the `android` and
`watch` toggles) - turning off Watch's voice access can never silently
take this button away too, and vice versa. See `RobotViewModel.
sendVoiceTurn()`'s own comment.

## Alerts, presence and two-step confirmation

More messages travel between the phone and the watch. Their limits come from `docs/robot_command_contract.json` (`watchAlerts`,
`presenceRelay`, `voiceConfirmRelay`), not from the code.

| Path | Direction | What the phone does |
| --- | --- | --- |
| `/hydra-umc/alert/v1` | phone to watch | `{"type":"alert","severity":"CRITICAL\|WARNING\|INFO","message":"<1-280 characters>"}` for a lost connection (and its return), a robot offline or in safe mode and a STOP the server did not confirm (and the one it did), in the language of the phone (`WatchAlerts.kt`, `WearAlertSink.kt`). The same event is not repeated within thirty seconds and the others are spaced and capped at six a minute; a critical alert is never held back. A switch in the Access panel turns it off. |
| `/hydra-umc/release-notice/v1` | phone to watch | `{"type":"release_notice","protocolVersion":1,"version":"<two to four groups of digits>"}` after an update check found a release the shared gate accepts (`WatchReleaseNoticePush.kt`). Sent once for each version, never for one that is not newer than the last told. The watch does not read the release feed: it shows a line only when its own `updates.notice_enabled` switch is on (off by default) and downloads and installs nothing. The phone sends it only while its switch "Tell the watch when a newer version exists" is on (off by default). |
| `/hydra-umc/presence/v1` | watch to phone | The heartbeat of the operator is read (`WatchBridge.kt`), the heartbeats that never arrived are counted from the gaps in `sequence` and it is passed to `POST /api/operator/presence` with `missed`. It never retries and what a lost heartbeat means is the server's to decide. Off by default (a switch in the Access panel). A server that answers 404 is remembered until the service starts again. |
| `/hydra-umc/presence-status/v1` | phone to watch | What became of a heartbeat: `{"type":"presence_status","protocolVersion":1,"sequence":n,"result":"confirmed"\|"refused"}`. `confirmed` only when the server counted it; `refused` when the phone does not pass presence on, or the server has no such feature or does not accept it. Nothing is sent when no answer arrived or the server set the beat aside as old: the watch then says that the plant has not confirmed. |
| `/hydra-umc/voice-confirm/v1` | watch to phone | The second tap of a spoken order is passed to `POST /api/voice/confirm` and the assistant reply for the new request id goes back to the watch. Off by default; with it off, or when the call fails, the watch gets a sentence instead. The one-use token is never logged or printed; the server still requires the session and the reservation of the robot. |

The reply to a voice turn may carry `confirmationToken` (16 to 1024 characters of `A-Za-z0-9._~+/=-`) and `confirmationValiditySeconds` (1 to 300);
a value the watch would refuse is dropped and the reply itself still arrives. The status for the watch carries `robotsRunning` (robots playing and
not paused) and `alarmActive` (a robot that is online in safe mode) for the complication. While the phone has a live connection it also carries
`stopRestored`; the server only says it over that connection, so with the app closed the field is absent.

A server that lacks `POST /api/operator/presence` or `POST /api/voice/confirm` answers with an error and the watch is told so.

## Switches of the watch app, set from the phone

Behind a switch that is off until turned on (Settings, with the other switches of the watch). When the person presses Send, the phone sends
`/hydra-umc/watch-settings/v1` to every connected watch:

```json
{"type": "watch_settings", "protocolVersion": 1, "alerts": true, "presence": false, "confirm": true, "tile": true}
```

A change of the alerts being turned off, of presence or of the confirmation of spoken orders is asked for again before it goes. The watch keeps
the values over its settings file, unless that file says `settings.accept_from_phone = false`. Turning presence on only offers the button: the
operator still starts it on the watch. Nothing is queued when no watch is connected, and nothing was tried on a real watch.

