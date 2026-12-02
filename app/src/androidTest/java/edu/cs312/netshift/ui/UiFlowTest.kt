package edu.cs312.netshift.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import edu.cs312.netshift.data.*
import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.data.db.entity.TestResultEntity
import edu.cs312.netshift.model.*
import edu.cs312.netshift.ui.components.*
import edu.cs312.netshift.ui.handoff.HandoffLogContent
import edu.cs312.netshift.ui.history.HistoryScreen
import edu.cs312.netshift.ui.results.CompareScreen
import edu.cs312.netshift.ui.test.*
import edu.cs312.netshift.ui.theme.NetShiftTheme
import edu.cs312.netshift.ui.theme.LocalUiMotion
import edu.cs312.netshift.ui.welcome.WelcomeScreen
import edu.cs312.netshift.measurement.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Isolated UI fixtures: no measurement traffic and no changes to saved user history. */
class UiFlowTest {
    @get:Rule val compose = createComposeRule()

    private fun screenshot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        android.os.SystemClock.sleep(150)
        val image = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "ui-review")
        directory.mkdirs()
        val temporary = File(directory, "$name.tmp")
        temporary.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(temporary.renameTo(File(directory, "$name.png")))
    }
    @Test fun welcomeHasAnExplicitStartAction() {
        var started = false
        compose.setContent { NetShiftTheme(darkTheme = true) { WelcomeScreen({ started = true }) } }
        compose.onNodeWithText("Get started").assertIsDisplayed()
        screenshot("welcome-dark")
        compose.onNodeWithText("Get started").performClick()
        compose.runOnIdle { assertTrue(started) }
    }
    @Test fun launcherIconLoadsAndRenders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val icon = context.packageManager.getApplicationIcon(context.packageName)
        assertTrue(icon is android.graphics.drawable.AdaptiveIconDrawable)
        val rendered = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 256, 256)
        icon.draw(android.graphics.Canvas(rendered))
        compose.setContent { NetShiftTheme(true) {
            Surface(Modifier.fillMaxSize()) {
                Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Image(rendered.asImageBitmap(), "Shifty app icon", modifier = Modifier.size(160.dp))
                }
            }
        } }
        compose.onNodeWithContentDescription("Shifty app icon").assertIsDisplayed()
        screenshot("shifty-launcher-icon")
    }
    @Test fun mascotJointsRemainConnectedAtBothWaveExtremes() {
        compose.mainClock.autoAdvance = false
        compose.setContent { NetShiftTheme(true) {
            Surface(Modifier.fillMaxSize()) {
                ShiftyMascot(Modifier.fillMaxSize(), waving = true)
            }
        } }
        // Start the infinite transition before sampling the quarter-cycle poses.
        compose.mainClock.advanceTimeBy(32)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
        screenshot("shifty-wave-positive")
        compose.mainClock.advanceTimeBy(1200)
        screenshot("shifty-wave-negative")
        compose.onNodeWithContentDescription("Shifty the chameleon, Wi-Fi colors").assertIsDisplayed()
    }
    @Test fun themeSwitchAndShiftyReactToState() {
        var dark by mutableStateOf(false)
        var transport by mutableStateOf(NetworkTransport.WIFI)
        compose.setContent {
            NetShiftTheme(darkTheme = dark) {
                Surface { Column {
                    ThemeSwitch(dark, true) { dark = !dark }
                    ShiftyMascot(Modifier.fillMaxWidth().weight(1f), transport, waving = true)
                } }
            }
        }
        compose.onNodeWithContentDescription("Dark theme").assertIsOff()
        screenshot("shifty-wifi-light")
        compose.onNodeWithContentDescription("Dark theme").performClick().assertIsOn()
        compose.runOnIdle { transport = NetworkTransport.CELLULAR }
        compose.onNodeWithContentDescription("Shifty the chameleon, mobile data colors").assertIsDisplayed()
        screenshot("shifty-mobile-dark")
    }
    @Test fun savedMeasurementsAreCardsAndComparePromptIsDismissible() {
        var opened: String? = null
        compose.setContent { NetShiftTheme(false) {
            HistoryScreen(listOf(row("wifi", "WIFI")), 1, { opened = it }, {}, {})
        } }
        compose.onNodeWithText("Library").assertIsDisplayed()
        screenshot("history-light")
        compose.onNodeWithText("Compare networks").performClick()
        compose.onNodeWithText("Compare your connections").assertIsDisplayed()
        screenshot("compare-prompt-light")
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Library").performClick()
        compose.runOnIdle { assertEquals("wifi", opened) }
    }
    @Test fun comparisonShowsMeasuredPairs() {
        val wifi = row("wifi", "WIFI")
        val mobile = row("mobile", "CELLULAR").copy(downloadMbps = 4.0, latencyMedianMs = 80.0)
        val pair = LocationComparison("library", "Library", wifi, mobile, 1000, true)
        compose.setContent { NetShiftTheme(true) { CompareScreen(listOf(pair)) } }
        compose.onNodeWithText("Download", useUnmergedTree = true).assertIsDisplayed()
        screenshot("comparison-dark")
    }
    @Test fun meterShowsRealProbeCountsAndSemantics() {
        compose.setContent { NetShiftTheme(true) {
            ScreenPage("Connection test", "Library") {
            NetworkTestMeter(MeasurementState(phase = MeasurementPhase.PROBING, probesAttempted = 7),
                "Measuring response time", "7 of 20 HTTP checks completed.")
            }
        } }
        compose.onNodeWithContentDescription("Download speed gauge").assertIsDisplayed()
        screenshot("test-meter-dark")
        compose.onNodeWithText("7/20").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Network test stage progress")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo,
                androidx.compose.ui.semantics.ProgressBarRangeInfo(.35f, 0f..1f)))
    }
    @Test fun runningDashboardShowsLiveReadingsAndKeepsCancelReachable() {
        val engine = MutableStateFlow(MeasurementState())
        var cancelled = false
        var starts = 0
        var dark by mutableStateOf(true)
        var fontScale by mutableFloatStateOf(1f)
        val live = MeasurementState(
            phase = MeasurementPhase.DOWNLOADING, testId = "dashboard", probesAttempted = 20,
            probesSucceeded = 20, latencyMedianMs = 42.0, jitterMs = 8.0,
            probeLossPercent = 0.0, downloadBytes = 5_000_000, downloadMbps = 12.4,
        )
        val vm = TestViewModel(engine, { _, _ ->
            starts++
            val run = if (starts == 1) live else live.copy(testId = "dashboard-$starts")
            engine.value = run
            StartResult.Started(run.testId!!)
        }, { cancelled = true }, { true }, { flowOf(null) },
            MutableStateFlow(NetworkSnapshot(transport = NetworkTransport.WIFI, isValidated = true, isMetered = false)))
        compose.setContent { NetShiftTheme(dark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                TestScreen(vm)
            }
        } }
        compose.onNodeWithText("Location name").performTextInput("Library")
        compose.onNodeWithText("Start test").performClick()
        compose.onNodeWithText("Location name").assertDoesNotExist()
        compose.onNodeWithContentDescription("Download speed gauge")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                "12.4 megabits per second, live average"))
        compose.onNodeWithText("Cancel test").assertIsDisplayed()
        screenshot("test-dashboard-download-dark")
        compose.onNodeWithText("42.0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("8.0").assertIsDisplayed()
        compose.onAllNodesWithText("20/20")[0].assertIsDisplayed()
        compose.runOnIdle { engine.value = live.copy(downloadMbps = 275.0) }
        compose.onNodeWithContentDescription("Download speed gauge")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                "275.0 megabits per second, live average"))
        compose.onNodeWithText("Test your connection").performScrollTo()
        screenshot("test-dashboard-high-speed-dark")
        compose.runOnIdle { dark = false; fontScale = 2f }
        compose.onNodeWithText("Cancel test").assertIsDisplayed()
        compose.onNodeWithContentDescription("Download speed gauge").performScrollTo()
        screenshot("test-dashboard-large-text-light")
        compose.onNodeWithText("JITTER").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("8.0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel test").performClick()
        compose.runOnIdle { assertTrue(cancelled) }
        compose.runOnIdle {
            dark = true
            fontScale = 1f
            engine.value = live.copy(phase = MeasurementPhase.COMPLETE, downloadBytes = 18_000_000, downloadMbps = 275.0)
        }
        compose.onNodeWithText("Okay").assertIsDisplayed()
        screenshot("test-complete-dialog")
        compose.onNodeWithText("Okay").performClick()
        compose.onNodeWithText("Test again").assertIsDisplayed()
        compose.onNodeWithContentDescription("Network test stage progress").assertDoesNotExist()
        compose.onNodeWithContentDescription("Download speed gauge")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                "275.0 megabits per second, measured average"))
        compose.onNodeWithText("Test your connection").performScrollTo()
        screenshot("test-dashboard-complete-dark")
        compose.mainClock.advanceTimeBy(5_000)
        compose.onNodeWithText("TEST COMPLETE").assertIsDisplayed()
        compose.onNodeWithText("Okay").assertDoesNotExist()
        compose.onNodeWithText("Location name").assertDoesNotExist()
        compose.onNodeWithText("Run another test").assertIsDisplayed()
        compose.onNodeWithText("Test again").performClick()
        compose.onNodeWithText("Use mobile data?").assertDoesNotExist()
        compose.onNodeWithText("Cancel test").assertIsDisplayed()
        compose.onNodeWithText("TEST COMPLETE").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(2, starts)
            assertEquals("Library", vm.uiState.value.testedLocationName)
            assertEquals(TestTransport.WIFI, vm.uiState.value.testedTransport)
        }
    }

    @Test fun runAnotherTestClosesTheResultAndFocusesANewLocation() {
        val engine = MutableStateFlow(MeasurementState())
        var starts = 0
        var requestedLocation = ""
        var requestedTransport = TestTransport.WIFI
        val vm = TestViewModel(engine, { transport, location ->
            starts++
            requestedLocation = location
            requestedTransport = transport
            val id = "run-$starts"
            engine.value = MeasurementState(phase = MeasurementPhase.ACQUIRING, testId = id)
            StartResult.Started(id)
        }, {}, { true }, { id -> flowOf(if (id == "run-1") row(id, "WIFI") else null) },
            MutableStateFlow(NetworkSnapshot(transport = NetworkTransport.WIFI, isValidated = true, isMetered = false)))
        compose.setContent { NetShiftTheme(true) { TestScreen(vm) } }
        compose.onNodeWithText("Location name").performTextInput("Library")
        compose.onNodeWithText("Start test").performClick()
        compose.runOnIdle { engine.value = engine.value.copy(phase = MeasurementPhase.COMPLETE) }
        compose.onNodeWithText("Okay").performClick()
        compose.onNodeWithText("Location name").assertDoesNotExist()
        compose.onNodeWithText("Saved to History").performScrollTo().assertIsDisplayed()
        val repeatBounds = compose.onNodeWithText("Test again").fetchSemanticsNode().boundsInRoot
        val anotherBounds = compose.onNodeWithText("Run another test").fetchSemanticsNode().boundsInRoot
        assertTrue(anotherBounds.top >= repeatBounds.bottom)
        screenshot("test-result-actions")

        compose.onNodeWithText("Run another test").performClick()

        compose.onNodeWithContentDescription("Download speed gauge").assertDoesNotExist()
        compose.onNodeWithText("Saved to History").assertDoesNotExist()
        compose.onNodeWithText("Technical details").assertDoesNotExist()
        compose.onNodeWithText("Test again").assertDoesNotExist()
        compose.onNodeWithText("Run another test").assertDoesNotExist()
        compose.onNodeWithText("Location name").assertIsFocused().assert(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString("")))
        compose.onNodeWithText("Start test").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, starts) }
        screenshot("test-new-location")

        compose.onNodeWithText("Location name").performTextInput("Classroom")
        compose.onNodeWithText("Mobile data").performScrollTo().performClick()
        compose.onNodeWithText("Start test").performClick()
        compose.onNodeWithText("Use mobile data?").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, starts) }
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Cancel test").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(2, starts)
            assertEquals("Classroom", requestedLocation)
            assertEquals(TestTransport.CELLULAR, requestedTransport)
        }
    }

    @Test fun connectionChangePopupsDescribeBothTransportsAndCloseWithOkay() {
        var transport by mutableStateOf<NetworkTransport?>(NetworkTransport.CELLULAR)
        compose.setContent { NetShiftTheme(true) {
            transport?.let { ConnectionChangeDialog(it) { transport = null } }
        } }
        compose.onNodeWithText("Switched to mobile data").assertIsDisplayed()
        screenshot("connection-change-mobile")
        compose.onNodeWithText("Okay").performClick()
        compose.onNodeWithText("Switched to mobile data").assertDoesNotExist()
        compose.runOnIdle { transport = NetworkTransport.WIFI }
        compose.onNodeWithText("Switched to Wi-Fi").assertIsDisplayed()
        compose.onNodeWithText("Okay").performClick()
        compose.onNodeWithText("Switched to Wi-Fi").assertDoesNotExist()
    }

    @Test fun completionConfettiMovesOnceAndSupportsDisabledAnimations() {
        compose.mainClock.autoAdvance = false
        var visible by mutableStateOf(true)
        var motion by mutableStateOf(true)
        compose.setContent { NetShiftTheme(true) {
            CompositionLocalProvider(LocalUiMotion provides motion) {
                if (visible) TestCompleteDialog(false) { visible = false }
            }
        } }
        fun awaitArtwork() {
            compose.waitUntil(10_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodesWithTag("completion-celebration").fetchSemanticsNodes().isNotEmpty()
            }
            compose.mainClock.advanceTimeBy(32)
        }
        awaitArtwork()
        compose.mainClock.advanceTimeBy(200)
        val early = compose.onNodeWithTag("completion-celebration").captureToImage().asAndroidBitmap()
        screenshot("confetti-burst-start")
        compose.mainClock.advanceTimeBy(450)
        val peak = compose.onNodeWithTag("completion-celebration").captureToImage().asAndroidBitmap()
        assertFalse("Confetti must move during its burst", early.sameAs(peak))
        screenshot("confetti-burst-peak")
        compose.onNodeWithText("Okay").performClick()
        compose.runOnIdle { assertFalse(visible) }
        compose.mainClock.advanceTimeBy(32)
        compose.onNodeWithText("Test complete").assertDoesNotExist()

        compose.runOnIdle { visible = true }
        awaitArtwork()
        compose.mainClock.advanceTimeBy(6_000)
        val settled = compose.onNodeWithTag("completion-celebration").captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue("The completed burst must settle rather than loop", settled.sameAs(
            compose.onNodeWithTag("completion-celebration").captureToImage().asAndroidBitmap()))
        screenshot("confetti-burst-settled")

        compose.runOnIdle { motion = false }
        compose.mainClock.advanceTimeBy(32)
        val still = compose.onNodeWithTag("completion-celebration").captureToImage().asAndroidBitmap()
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue("Disabled animations must keep a static success check", still.sameAs(
            compose.onNodeWithTag("completion-celebration").captureToImage().asAndroidBitmap()))
        screenshot("confetti-reduced-motion")
    }
    @Test fun mobileConfirmationPrecedesAnyMeasurement() {
        var starts = 0
        val vm = TestViewModel(MutableStateFlow(MeasurementState()),
            { _, _ -> starts++; StartResult.Started("fixture") }, {}, { true }, { flowOf(null) },
            MutableStateFlow(NetworkSnapshot(transport = NetworkTransport.WIFI, isValidated = true, isMetered = false)))
        compose.setContent { NetShiftTheme(false) { TestScreen(vm) } }
        compose.onNodeWithText("Start test").assertIsNotEnabled()
        compose.onNodeWithText("Location name").performTextInput("Library")
        compose.onNodeWithText("Mobile data").performClick()
        compose.onNodeWithText("Start test").performClick()
        compose.onNodeWithText("Use mobile data?").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, starts) }
        screenshot("mobile-consent-light")
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, starts) }
    }
    @Test fun completedResultHasMetricsAndExpandableVerdicts() {
        val verdicts = VerdictEvaluator.evaluate(VerdictInput(true, 20, 20, 20, 0, 19, 42.0, 8.0, 2000.0, 12.4))
        val result = row("complete", "WIFI").copy(activityVerdictsJson = MeasurementJson.activityVerdicts(verdicts))
        compose.setContent { NetShiftTheme(true) {
            ScreenPage("Test result", "Library") { MeasurementSummary(result, false, false, {}) }
        } }
        compose.onNodeWithText("Test complete").assertIsDisplayed()
        compose.onNodeWithText("12.4 Mbps").assertIsDisplayed()
        screenshot("results-dark")
        compose.onAllNodesWithText("Why this verdict?")[0].performScrollTo().performClick()
        compose.onNodeWithText("Less detail").assertIsDisplayed()
    }
    @Test fun handoffLogEmptyStateExplainsTrackingAndOffersStart() {
        var starts = 0
        compose.setContent { NetShiftTheme(true) {
            HandoffLogContent(emptyList(), TrackingState.Idle, false, true, { starts++ }, {})
        } }
        compose.onNodeWithText("No recorded handoffs").assertIsDisplayed()
        compose.onNodeWithText("Tracking off").assertIsDisplayed()
        compose.onNodeWithText("Start tracking").assertIsEnabled().performClick()
        compose.onNodeWithText("Stop tracking").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(1, starts) }
    }
    @Test fun handoffLogShowsCountdownEventsAndSessionHeaders() {
        var stops = 0
        val now = System.currentTimeMillis()
        val live = TrackingState.Tracking("live", startedAtEpochMs = now - 60_000, endsAtEpochMs = now + 540_000)
        val events = listOf(
            handoff("a", "live", "HANDOFF", "PENDING", now - 5_000, "WIFI", "CELLULAR", "192.168.1.5", null, 2_300),
            handoff("b", "old", "DISCONNECT", "SESSION_ENDED", now - 900_000, "WIFI", "NONE", "192.168.1.9", null, null),
        )
        compose.setContent { NetShiftTheme(false) {
            HandoffLogContent(events, live, true, false, {}, { stops++ })
        } }
        compose.onNodeWithText("Tracking on").assertIsDisplayed()
        compose.onNodeWithText("Start tracking").assertIsNotEnabled()
        compose.onNodeWithText("Wi-Fi to Mobile data").assertIsDisplayed()
        compose.onNodeWithText("192.168.1.5 → Unavailable").assertIsDisplayed()
        compose.onNodeWithText("Offline gap: 2.3 s").assertIsDisplayed()
        compose.onNodeWithText("Pending").assertIsDisplayed()
        compose.onNodeWithText("Connection lost").assertIsDisplayed()
        compose.onNodeWithText("Session ended").assertIsDisplayed()
        compose.onNodeWithText("Notifications are off", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Stop tracking").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }
    private fun handoff(
        id: String, session: String, kind: String, status: String, at: Long,
        from: String, to: String, fromIp: String?, toIp: String?, gap: Long?,
    ) = HandoffEventEntity(
        id = id, sessionId = session, kind = kind, status = status, detectedAtEpochMs = at, detectedElapsedMs = at,
        fromTransport = from, toTransport = to, fromPrimaryIp = fromIp, toPrimaryIp = toIp, routeGapMs = gap,
    )
    private fun row(id: String, transport: String) = TestResultEntity(
        id = id, startedAtEpochMs = 1_795_740_000_000, locationName = "Library", locationKey = "library",
        requestedTransport = transport, measuredTransport = transport, status = "COMPLETE",
        latencyMedianMs = 42.0, jitterMs = 8.0, probeLossPercent = 0.0, downloadMbps = 12.4,
        probeCountAttempted = 20, probeCountSucceeded = 20, jitterPairCount = 19,
        downloadBodyDurationMs = 2000.0, downloadStopReason = "BYTE_LIMIT",
    )
}
