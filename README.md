# NetShift

Native Android network quality tester with handoff tracking for CS 312 Mobile Computing.

**Current milestone: measurement and verdict implementation (0.1.0).** The Test screen is connected to the measurement engine, local history, and activity verdicts. Handoff tracking and its Handoffs screen are implemented in code; real-device acceptance is still in progress. See [PLAN.md](PLAN.md) for the remaining chart and acceptance work.

## Available in this build

- Kotlin/Jetpack Compose app with Live, Test, History, and Handoffs tabs, plus Results and Compare routes.
- Real default-network updates: Wi-Fi, cellular, VPN, other, or offline; assigned IPv4/IPv6 addresses; metering, validation, and captive-portal status.
- Room schema v1, entities, DAOs, and repositories for test results and handoff events. No example measurements are inserted into user history.
- Handoff tracking: a user-started foreground service logs default-network changes (Wi-Fi, mobile data, offline, address changes) to local history. The Handoffs screen has Start/Stop, a countdown to the automatic stop, a newest-first event list grouped by session with before/after IPs, offline gap, and status, and a note on what the timing means. Timing comes from system callbacks, not packet-level measurement, and NetShift does not implement classic Mobile IP.
- Pure, tested calculations for median HTTP latency, adjacent-slot jitter, probe-loss proxy, and decimal Mbps.
- Test screen with Wi-Fi/mobile selection, location validation, mobile/metered data confirmation, live progress, cancellation, readable failure messages, and saved-result summaries.
- Per-activity Good/Fair/Poor/Unknown verdicts, with incomplete or low-confidence evidence shown as Unknown.
- First-run welcome with animated Shifty, persistent light/dark theme, gooey bottom navigation, history cards, and comparison charts for qualifying saved Wi-Fi/mobile pairs.
- Pinned Gradle wrapper, version catalog, Android CI, unit tests, Room instrumented tests, and UI/navigation tests.

The measurement can use up to 18 MB of payload per run, plus network overhead. Cellular or metered runs require confirmation. History trend charts are still planned work. Handoff tracking has not been accepted on a real device; device-specific mobile data behavior and real-network acceptance have not been verified by the automated checks.

## Requirements

| Component | Version |
| --- | --- |
| JDK / JVM target | 17 |
| Gradle wrapper | 9.5.0, distribution checksum verified |
| Android Gradle Plugin | 8.13.2 |
| Kotlin / Compose compiler plugin | 2.1.20 |
| KSP | 2.1.20-1.0.32, KSP2 |
| Android SDK | compile/target 35, Build Tools 35.0.0 |
| Minimum Android | Android 8.0 / API 26 |

Use an Android Studio version compatible with this toolchain. Newer Studio installations may bundle Java 24/25; select **JDK 17** for Gradle rather than relying on that bundled runtime.

## Open and build

1. Clone this repository and open its root folder in Android Studio.
2. Install Android SDK Platform 35 and Build Tools 35.0.0. Configure Gradle's JDK as 17.
3. Allow Android Studio to create `local.properties` for the local SDK. That file, IDE files, credentials, and generated build output are ignored by Git.
4. Sync Gradle and run the `app` configuration on an API 26+ device/emulator.

Windows PowerShell, with `JAVA_HOME` pointing at JDK 17:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
```

macOS/Linux:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

Open the **NetShift** launcher for the welcome and main interface. **NetShift DEBUG** remains a separate diagnostic entry inside the same APK. UI reference notes, mascot provenance, and phone review checks are in [design/UI-review.txt](design/UI-review.txt).

With a connected device/emulator, run the Room and navigation integration checks:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

CI builds the app, runs JVM tests and lint, and compiles the instrumented test APK. CI does not claim to run physical-network or device tests.

## Current verification

The earlier UI build was verified (before the handoff tracking work, so these counts do not include it) with a JDK 25 Gradle runtime, JVM target 17, and SDK 35. All 69 JVM tests and 15 instrumented tests passed on an API 35 emulator; Android lint reported zero errors. Both the debug APK and instrumented test APK compiled successfully. Real Wi-Fi and mobile-network behavior still needs to be checked on the phone.

## Structure

The single `:app` module has four logical layers under `edu.cs312.netshift`:

- `ui/`: Compose screens, navigation, theme, and ViewModel state.
- `measurement/`: network measurement engine, metric calculations, and activity verdicts.
- `data/`: Room entities/DAOs and local repositories; exported schemas live in `app/schemas/`.
- `platform/`: lifecycle-owned Android connectivity callbacks.

`model/` contains the shared network/probe contracts and the versioned measurement limits. `AppContainer` performs manual dependency injection. No Hilt, backend, account, analytics, map SDK, or chart-library dependency is needed.

INTERNET, ACCESS_NETWORK_STATE, and CHANGE_NETWORK_STATE are declared for connectivity checks and explicit transport acquisition. FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS, and the handoff tracking service are declared for user-started tracking. Optional detail permissions will be added with their actual implementations. Local database backup/transfer is excluded; result data stays on the phone.

## Next steps

1. Run the Test screen on the Android phone with Wi-Fi: start a labeled test, observe progress and completion, then verify the result appears in History.
2. When mobile data is available, verify transport acquisition, the confirmation prompt, and the saved result on mobile data.
3. On the phone, check handoff tracking: start tracking, toggle Wi-Fi off and on, toggle airplane mode, and walk out of Wi-Fi range, then confirm each change appears in the Handoffs list within about 2 seconds with the right transports and IPs.
4. Finish history trend charts and the remaining items described in [PLAN.md](PLAN.md).
5. Evaluate real devices and the four success targets before considering optional upload or maps.

HTTP probe loss is a proxy for failed requests, not raw packet loss. The test uses 20 probes and a capped 18 MB download in sequential requests under a 29-second engine deadline. See [PLAN.md](PLAN.md) for algorithms, permissions, ownership, schedule, risks, and evaluation criteria.
