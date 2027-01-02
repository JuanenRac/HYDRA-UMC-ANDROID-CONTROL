# Source map

Every file of the repository with a line on what it does: the annotated tree that the README carried before it was reduced to the first level (the first level, in eight languages, is in the section Repository Structure of the README).

```text
├── app/
│   ├── build.gradle.kts          # App module Gradle config - AGP/Kotlin/Compose versions, dependencies, debug-signed release build type
│   ├── version.properties        # versionMajor/Minor/Patch/Code (bumped only by the explicit `bump` command)
│   ├── lint.xml                  # Android lint settings
│   ├── proguard-rules.pro        # Release-build code shrinking/obfuscation rules
│   ├── src/main/
│   │   ├── AndroidManifest.xml   # Permissions, activity/receiver declarations, usesCleartextTraffic (the LAN server speaks plain HTTP unless TLS is enabled on it; every call needs a signed-in token)
│   │   ├── java/com/hydraumc/control/
│   │   │   ├── MainActivity.kt                # Entry point - splash, login/main screen gating, cold-start-safe global E-STOP handling
│   │   │   ├── MainScreen.kt                  # Bottom-nav scaffold, top bar (server selector, profile, telemetry, settings)
│   │   │   ├── AboutDialog.kt                 # App/version info dialog
│   │   │   ├── DeadManJogControl.kt           # Hold-to-move buttons of the continuous jog and the link indicator
│   │   │   ├── LinkAndWatchSettings.kt        # Switches of the continuous jog, the link, the watch and the pairing; the pairing dialog
│   │   │   ├── SavedServersSection.kt         # The kept servers in Settings: use one, forget one
│   │   │   ├── PairingScanner.kt              # Reads the pairing QR code with the camera (the code scanner of Google Play services)
│   │   │   ├── WorkSelector.kt                # The Work loaded in the robot and the list to pick another from
│   │   │   ├── AccessPanel.kt                 # Reservation and jog-arming panel of the Control screen
│   │   │   ├── AuditDialog.kt                 # Audit record of the server (administrators), with the chain check
│   │   │   ├── CameraScreen.kt                # Per-robot MJPEG camera feed + vision on/off switch
│   │   │   ├── ControlScreen.kt               # Manual jog controls, E-STOP/play/pause/stop with long-press protection
│   │   │   ├── DashboardScreen.kt             # Home: state of the cell, figures, next steps, robot list; health card of the server
│   │   │   ├── GlobalStop.kt                  # Global STOP button + result banner (one tap, every robot)
│   │   │   ├── Joystick3D.kt                  # Reusable 2-axis joystick control component
│   │   │   ├── HydraTopBar.kt                 # Header of every screen: mark, global STOP, server in use, voice, account
│   │   │   ├── ServerRecordView.kt            # The server's part of Notices: faults and controller boards
│   │   │   ├── NoticesScreen.kt               # What happened: filters, mark seen, link to the settings
│   │   │   ├── HelpScreen.kt                  # Help by screen and level, with search
│   │   │   ├── MoreScreen.kt                  # "More": the tools and settings as explained cards
│   │   │   ├── EntryScreens.kt                # First use: welcome, server search, notices step, help to reach the server
│   │   │   ├── LoginScreen.kt                 # Username/password + IP/port entry, biometric login
│   │   │   ├── MjpegPlayer.kt                 # MJPEG stream parser + Canvas renderer
│   │   │   ├── PlaybackConsole.kt             # Shared floating STOP/play/pause/stop console
│   │   │   ├── SettingsScreen.kt              # Wi-Fi/Bluetooth scan UI, connection settings
│   │   │   ├── SplashScreen.kt                # Custom Compose splash screen
│   │   │   ├── TelemetryScreen.kt             # Terminal-style event/sync log viewer
│   │   │   ├── ThreeDScreen.kt                # Real 3D viewport - WebView embedding STUDIO's own headless 3D scene
│   │   │   ├── UserProfileDialog.kt           # Profile edit + biometric toggle dialog
│   │   │   ├── VoiceAssistantDialog.kt        # In-app mic/text button to HYDRA-UMC-VOICE-UI
│   │   │   ├── Color.kt / Theme.kt / Typography.kt # Material 3 color scheme, theme wrapper, type scale
│   │   │   ├── Pieces.kt                      # Shared pieces: card, icon disc, status light, screen title, figure, menu row
│   │   │   ├── HydraButton.kt / IndustrialComponents.kt / IndustrialStyle.kt # Shared industrial-styled UI building blocks
│   │   │   ├── TotpSection.kt                 # Settings > Security: the second sign-in factor (key, recovery codes, turn on and off)
│   │   │   ├── SecuritySettings.kt            # Settings > Security: optional, configurable TLS (mode, pinned fingerprint, CA)
│   │   │   ├── DiagnosticReport.kt            # The report "Share diagnostic" prepares: app and phone only
│   │   │   ├── FirstRun.kt                    # Whether this phone has signed in before
│   │   │   ├── NoticeLog.kt                   # The notices kept on the phone (the last 100)
│   │   │   ├── BiometricHelper.kt             # androidx.biometric prompt wrapper
│   │   │   ├── NotificationHelper.kt          # Job-complete/safety push notifications
│   │   │   ├── NotificationPrefs.kt           # Persistent storage for the in-app notifications toggle
│   │   │   ├── BleErrorText.kt                # The text of the Bluetooth errors, in the language of the phone
│   │   │   ├── OptimisticRollback.kt          # Field-level undo for an optimistic edit
│   │   │   ├── DeadManJog.kt                  # Continuous jog: when it is refused, the speed bounds and the watchdog of the heartbeat
│   │   │   ├── LinkHealth.kt                  # Round-trip times towards the server and the level of the link (good, slow, bad, lost)
│   │   │   ├── PairingLink.kt                 # Reads and checks a pairing link (address, port, certificate fingerprint, name)
│   │   │   ├── TotpPrefs.kt                   # The one switch of the second-factor screen: keep it out of screenshots while a key or recovery codes are shown (on by default)
│   │   │   ├── WorkFiles.kt                   # Work files: the folder, the list, the points checked like the server does, when one may be loaded
│   │   │   ├── HomeReset.kt                   # HOME/RESET: when it is refused and the confirmation in steps
│   │   │   ├── PlayConfirmation.kt            # When PLAY asks first: the rules of the confirmation before a trajectory starts
│   │   │   ├── RenewalBudget.kt               # How often the app may renew the session by itself (a minimum gap and a maximum per window)
│   │   │   ├── StaleData.kt                   # When the robot data on screen is a remembered copy and not a live reading
│   │   │   ├── ViewerUrl.kt                   # The address of the embedded 3D viewer: the access token goes in the fragment, which is never sent to the server
│   │   │   ├── RobotViewModel.kt              # Shared ViewModel - networking, auth, discovery, atomic command dispatch, all UI state
│   │   │   ├── CommandErrorText.kt            # The texts of a failed command, in the language of the phone
│   │   │   ├── DeadManJogController.kt        # What the screen sees of the continuous jog and of the link: switches, held controls, level
│   │   │   ├── ServerRecord.kt                # Reads the fault record and the board health on demand, for the server in use
│   │   │   ├── HomeSummary.kt                 # What the home screen says: state of the cell and next steps (pure rules)
│   │   │   ├── TotpFlow.kt                    # The steps of the second-factor screen: status, turn on (password, key, first code, recovery codes), turn off, new recovery codes
│   │   │   ├── BleScanController.kt           # The Bluetooth LE scan: checks, filter, stop after a few seconds
│   │   │   ├── BoundedRequestScope.kt         # Per-requestId in-flight job scope; a superseded attempt is cancelled, cancelAll() on service destroy
│   │   │   ├── WatchAlerts.kt                 # Which changes of the plant earn an alert on the wrist, and how a burst is rationed
│   │   │   ├── WatchBridge.kt                 # Presence heartbeat and two-step confirmation from the watch; robots running and alarm for its complication
│   │   │   ├── WearAlertSink.kt               # Sends an alert to the paired watch through the Wear Data Layer
│   │   │   ├── WatchVoiceRelayService.kt      # Wear OS voice relay service
│   │   │   ├── contracts/
│   │   │   │   ├── BleContract.kt                 # BLE contract, GATT abstraction and its Android implementation
│   │   │   │   ├── RobotCommandContract.kt        # Command names and limits, generated from docs/robot_command_contract.json (tools/gen_command_contract.py)
│   │   │   │   ├── ContractV2.kt                  # The server's second contract as pure rules: conditional writes by robot revision, the atomic table move and the audit record
│   │   │   │   ├── WatchCompanionProtocol.kt      # Watch companion version-status wire contract
│   │   │   │   └── WatchVoiceRelayContract.kt     # Authenticated Watch voice relay wire contract
│   │   │   ├── model/
│   │   │   │   ├── Parol6Kinematics.kt            # Parol6-specific forward/inverse kinematics
│   │   │   │   ├── BleDevice.kt                   # Bluetooth LE scan result data class
│   │   │   │   └── HydraState.kt                  # settings.json field-by-field mirror (RobotView/ControllerView/JobView) + ServerInfo discovery model
│   │   │   ├── network/
│   │   │   │   ├── AuthPrefs.kt                   # Encrypted (AES256-GCM) credential/session storage
│   │   │   │   ├── SessionFields.kt               # Rules of the stored session (token, user name, refresh token) shared with the other mobile apps
│   │   │   │   ├── ConnectionPrefs.kt             # Persisted server IP/port (DataStore Preferences)
│   │   │   │   ├── Discovery.kt                   # Concurrent /24 subnet scan (primary) + NSD/mDNS listener (secondary) for finding a server on the LAN
│   │   │   │   ├── AccessModels.kt                # Controller id, reservations, safety limits and the jog check (pure rules)
│   │   │   │   ├── HydraApiClient.kt              # REST client - login, settings read/write, atomic robot commands, system metrics
│   │   │   │   ├── HydraBleClient.kt              # Bluetooth GATT client, alternative transport to Wi-Fi
│   │   │   │   ├── BleGatt.kt / AndroidBleGatt.kt # BLE contract, GATT abstraction and its Android implementation
│   │   │   │   ├── TlsSettings.kt / HydraHttp.kt / TlsPrefs.kt # Optional TLS: modes, pinned fingerprint, custom CA, storage
│   │   │   │   ├── TotpEndpoint.kt                # What the second-factor screen needs from the server (the REST client in the app, a fake in the tests)
│   │   │   │   ├── TotpRules.kt                   # Rules of the second sign-in factor: how a refusal is told apart, how a typed code is cleaned, how the key is shown, what an answer must look like
│   │   │   │   ├── HydraWebSocket.kt              # Live state-delta push over WS, reconnect handling
│   │   │   │   ├── SavedServers.kt / ServerSessions.kt # The kept servers and one stored session for each of them
│   │   │   │   ├── StateCache.kt                  # Last-known-state cache (DataStore) for offline dashboard viewing
│   │   │   │   ├── StopAllResult.kt               # Result of the global STOP (per-robot answer, status)
│   │   │   │   ├── StopAllRunner.kt               # The global STOP without the screen: retry, renewal of the session, per-robot fallback
│   │   │   │   ├── RobotCommandRepository.kt      # Every robot write: revisions, retry of a stop, table fallback, jogs on the wire, debounce, timings
│   │   │   │   ├── DeadManJogRunner.kt            # The continuous jog: jogStart, the heartbeat, jogStop, and every way a session ends
│   │   │   │   ├── ServerReadings.kt              # The server's fault record and board health: what is read from the two answers
│   │   │   │   ├── BleCommands.kt                 # One robot command to send over Bluetooth LE and its acknowledgement (see docs/BLE_CONTRACT.md)
│   │   │   │   └── BlePermissions.kt              # The runtime permissions Bluetooth LE needs on each Android version
│   │   │   ├── update/
│   │   │   │   ├── GitHubReleaseUpdater.kt        # Safe GitHub Release update client
│   │   │   │   ├── ControlRelease.kt              # Names this app's APK asset; the gate is in the shared Kotlin module (common/)
│   │   │   │   ├── SemanticVersion.kt             # Strict semantic version parser for updates
│   │   │   │   └── AppUpdateViewModel.kt          # Lifecycle-aware application update state
│   │   │   └── widget/
│   │   │       └── GlobalStopWidget.kt            # Home-screen widget for a global E-STOP
│   │   └── res/
│   │       ├── drawable/, layout/, mipmap*/, xml/   # Icons, widget layout, launcher icons, backup/data-extraction rules
│   │       └── values/, values-es/, values-de/, values-fr/, values-it/, values-ja/, values-zh/, values-pt/   # Strings in 8 languages, colors, theme
│   └── src/test/             # JVM unit tests of the pure rules: kinematics, access, contract v2, BLE framing and commands, TLS, the updater and the helpers
├── docs/
│   ├── ARCHITECTURE.md              # Design/architecture notes
│   ├── GITHUB_RELEASE_UPDATES.md    # In-app update check/download/install flow
│   ├── WATCH_VOICE_RELAY.md         # Watch-to-phone-to-server voice relay contract
│   └── BLE_CONTRACT.md              # How the app talks to a HYDRA-UMC device over Bluetooth Low Energy (GATT): service, characteristics, framing
├── images/                       # README banner + splash screen source assets
├── tools/
│   ├── build_test.py             # Build/compile check without bumping version
│   ├── ci_validate.py            # Manifest/CHANGELOG/docs validation used by CI
│   ├── test_publish_script.py    # Checks that publish-github-release.sh never puts the GitHub token on a command line
│   ├── _doc_policy.py            # Documentation rules shared by the family (a copy of HYDRA-UMC-SDK's, kept in sync)
│   ├── _readme_parity.py         # Check that the eight READMEs share one structure (a copy of HYDRA-UMC-SDK's, kept in sync)
│   └── hydra_project_tool.py     # The same commands in every repository: validate, test, ci, version, status, bump
├── dist/                         # Signed release APK output (gitignored)
├── build-android.bat / .sh       # One-shot build + adb install convenience scripts
├── build-test.bat / .sh          # Non-versioning build/compile check
├── prepare-github-release.bat / .sh  # Builds a privately signed, stable release APK without bumping version
├── publish-github-release.ps1 / .sh  # Local-only: publishes dist/'s APK as a GitHub Release
├── bump_manifest_version.py      # Syncs hydra-umc.project.json's version to the native one (--sync)
├── bump_version_code.py          # Android versionCode counter bump (run only by the explicit `bump` command)
├── gradlew, gradlew.bat          # Gradle wrapper
├── build.gradle.kts, settings.gradle.kts, gradle.properties   # Root Gradle project config
├── local.properties              # Local Android SDK path (machine-specific, not committed)
├── keystore.properties.example   # Private release signing configuration template
├── .env.example                  # Example environment variables
├── README.md                     # This file
├── README_spa.md / README_ita.md / README_fra.md / README_deu.md / README_zho.md / README_jpn.md / README_por.md   # Translations
└── LICENSE                       # GPL-3.0-or-later
```

## Further source files

Under `app/src/main/java/com/hydraumc/`.

| File | What it does |
| --- | --- |
| `common/JsonText.kt` | Reads a text field the way the UI means it |
| `common/ReleaseMetadataParser.kt` | A stable GitHub release and its explicitly named installable APK asset |
| `control/AdminReadings.kt` | How many lines of the history of sign-ins the screen asks for |
| `control/AutoConnectPolicy.kt` | Which discovered server the app connects to by itself |
| `control/BleManager.kt` | One Bluetooth link to a controller: it opens and closes, nothing more |
| `control/BlockText.kt` | The sentences for why the work files, HOME/RESET or the watch alerts say what they say, in the language of the phone |
| `control/CameraSignal.kt` | Whether the camera picture on screen is live |
| `control/CanOtaProgressCard.kt` | Card with the live progress of a CAN flash cycle |
| `control/CommandPreflight.kt` | The checks that run before a robot command changes anything on screen: which robots it reaches and whether a movement is above the limit the server holds |
| `control/CommandSender.kt` | What the app does after the server refuses a robot command, told apart from the sending itself so it can be tested without a phone: which of the screen's memories change and whether the session or the robot must be read again |
| `control/ConnectRetryPolicy.kt` | How far apart a failed first connection is tried again |
| `control/ConnectionLabel.kt` | The localized text of a connection state; the state itself is what the code compares, never this text |
| `control/ConnectionManager.kt` | What the first synchronisation of a connection reads from the server (the REST client in the app, a fake in the tests) |
| `control/ConnectionsDialog.kt` | who connects to the server |
| `control/DeadManText.kt` | The sentences of the continuous jog (why it does not start, why it ended), in the language of the phone |
| `control/DisplayReuse.kt` | Reuse of already converted display rows |
| `control/FirebasePush.kt` | Push messages through Firebase Cloud Messaging |
| `control/HomeResetControl.kt` | HOME/RESET button and its confirmation in two steps |
| `control/HydraPushService.kt` | Receives the push messages of the server |
| `control/JogArming.kt` | The end of each robot's jog arming as this phone shows it (robot id to a moment on the phone clock) |
| `control/JogPlan.kt` | What a jog of the arm has to send, worked out from the joints it has now |
| `control/LiveSocket.kt` | The part of a socket the owner needs: open it and close it (the real one in the app, a fake in the tests) |
| `control/MjpegReconnectPolicy.kt` | How long the camera player waits before it opens a stream again |
| `control/ObscuredTouchPolicy.kt` | Protection against a touch given to a button that another app hides (clickjacking) |
| `control/OptimisticEdits.kt` | The change a command made on screen before the server answered, kept so that a failed send can undo exactly that change |
| `control/PairingText.kt` | Which text tells the person why a pairing link was refused |
| `control/PushRegistration.kt` | Registering this phone for the push messages of a server |
| `control/PushSwitchController.kt` | The switch of the push messages of the server |
| `control/SafetyLimitsSection.kt` | safety limits of the server (administrators only) |
| `control/SendOutcome.kt` | Whether a command that failed may have reached the server |
| `control/ServerOptionsSection.kt` | access options of the server (administrators only) |
| `control/SharedServices.kt` | What the screens, the watch relay and the other entry points of the app share for the whole life of the process, built once: the stored login (opening the encrypted store is a keystore round-trip that can take seconds, so the entry points share one instead of each opening its own) and the per-robot queue of writes (so two entry points never send to the same robot in parallel) |
| `control/StopStateProbe.kt` | One reading of the stop state, with the app closed |
| `control/StopWindows.kt` | the global STOP inside dialogs and menus |
| `control/StrongBiometricVault.kt` | The saved password locked in an RSA key of the Android Keystore that needs a strong biometric for every use |
| `control/ViewerCertificate.kt` | The certificate the 3D view may accept |
| `control/VoiceManager.kt` | The voice assistant of the app, away from the view model: a recognised (or typed) transcript goes through the authenticated server boundary (POST /api/voice/turn, tagged as this phone's own traffic with postVoiceTurn(), not postWatchVoiceTurn(): the two must stay independent) |
| `control/WatchAppUpdate.kt` | The update of the watch app, which the phone fetches from the server of the cell |
| `control/WatchCanOtaPush.kt` | Passes the live progress of a flash cycle to the paired watch |
| `control/WatchRelay.kt` | Sends one message to a node of the Wearable Data Layer |
| `control/WatchReleaseNoticePush.kt` | Tells the paired watch that a newer release exists |
| `control/WatchSafetyLimits.kt` | The four limits the watch can read and change |
| `control/WatchServerSecurity.kt` | the security status of the server for the watch |
| `control/WatchSettingsPush.kt` | Sends the switches of the watch app to the paired watch |
| `control/WatchSettingsSection.kt` | The switches of the watch app, set from the phone |
| `control/WatchStopRestoredPush.kt` | Tells the paired watch that the server is stopped only because it restarted |
| `control/WorkFileFlow.kt` | What the work-file screens do with a failed read of the server, told apart from the reading so it is tested without a phone |
| `control/model/CanOtaProgress.kt` | Live progress of a CAN flash cycle |
| `control/model/StopStateNotice.kt` | The stop state pushed by the server |
| `control/network/AuthManager.kt` | What signing in and out need from the REST client (the client in the app, a fake in the tests) |
| `control/network/CommandSequence.kt` | The number this phone puts on its motion commands (`seq`) |
| `control/network/ConnectionHistory.kt` | who connects to the server (list of clients and history of sign-ins) |
| `control/network/DiscoveryPermissions.kt` | The runtime permissions the discovery of servers, Bluetooth LE scanning and notifications need, for an API level |
| `control/network/ListenOnly.kt` | Listen only: the app shows the robots and their data but sends no robot command |
| `control/network/MotionPresets.kt` | The client side of the motion request of version 2.0 (POST /api/robot/{id}/motion) |
| `control/network/OkHttpHydraTransport.kt` | the transport that carries the requests of the typed server client over the HTTP client of the app |
| `control/network/RecentSignIn.kt` | the recent sign-in asked before the firmware flash switch |
| `control/network/RobotCommandQueue.kt` | One queue per robot for the writes the app sends: the writes of a robot go out one after the other, in the order they were made (two taps never overtake each other on the wire), and the writes of different robots never wait for each other |
| `control/network/SafetyLimitsAdmin.kt` | the safety limits of the server an administrator can read and change |
| `control/network/ServerSecurityOptions.kt` | the access options of the server an administrator can change |
| `control/network/SessionExpiry.kt` | Whether a token has expired |
| `control/network/SessionRenewer.kt` | What the renewal needs from the REST client (the client in the app, a fake in the tests) |
| `control/update/AndroidApkInspector.kt` | Reads the package, version and signing certificate of an APK and of this app |
| `control/update/DeviceApkDownload.kt` | Downloads an app from the server of the cell and checks it before anything uses it |
| `control/update/DeviceUpdate.kt` | Updates handed out by the HYDRA-UMC device: what is accepted |
| `control/update/DeviceUpdateFlow.kt` | The update offered by the server of the cell: what the screen shows |
| `control/widget/GlobalStopTileService.kt` | Quick Settings tile for the global stop |
