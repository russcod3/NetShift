package edu.cs312.netshift.ui.test

import androidx.lifecycle.viewModelScope
import edu.cs312.netshift.data.db.entity.TestResultEntity
import edu.cs312.netshift.model.MeasurementPhase
import edu.cs312.netshift.model.MeasurementState
import edu.cs312.netshift.model.NetworkSnapshot
import edu.cs312.netshift.model.NetworkTransport
import edu.cs312.netshift.model.StartResult
import edu.cs312.netshift.model.TestTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TestViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun blankLocationShowsValidationAndDoesNotStart() = runTest(dispatcher) {
        var starts = 0
        val vm = viewModel(start = { _, _ -> starts++; StartResult.Started("id") })
        advanceUntilIdle()

        vm.requestStart()
        advanceUntilIdle()

        assertEquals(0, starts)
        assertEquals("Add a location name before starting the test.", vm.uiState.value.message)
        vm.viewModelScope.cancel()
    }

    @Test fun mobileNeedsConfirmationBeforeStarting() = runTest(dispatcher) {
        var starts = 0
        var selected: TestTransport? = null
        val vm = viewModel(start = { transport, _ -> starts++; selected = transport; StartResult.Started("mobile-1") })
        advanceUntilIdle()
        vm.updateLocation("School")
        vm.selectTransport(TestTransport.CELLULAR)

        vm.requestStart()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showDataConfirmation)
        assertEquals(0, starts)

        vm.confirmStart()
        advanceUntilIdle()
        assertEquals(1, starts)
        assertEquals(TestTransport.CELLULAR, selected)
        assertEquals("mobile-1", vm.uiState.value.measurement.testId)
        assertEquals(TestTransport.CELLULAR, vm.uiState.value.testedTransport)
        assertEquals("School", vm.uiState.value.testedLocationName)
        vm.viewModelScope.cancel()
    }

    @Test fun meteredWifiAlsoNeedsConfirmation() = runTest(dispatcher) {
        val network = MutableStateFlow(NetworkSnapshot(transport = NetworkTransport.WIFI, isMetered = true))
        val vm = viewModel(network = network)
        advanceUntilIdle()
        vm.updateLocation("Home")

        vm.requestStart()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.showDataConfirmation)
        vm.viewModelScope.cancel()
    }

    @Test fun failedStartIsShownAsReadableMessage() = runTest(dispatcher) {
        val vm = viewModel(start = { _, _ -> StartResult.Rejected("NETWORK_UNAVAILABLE") })
        advanceUntilIdle()
        vm.updateLocation("Home")
        vm.requestStart()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isStarting)
        assertTrue(vm.uiState.value.message!!.contains("isn't available"))
        vm.viewModelScope.cancel()
    }

    @Test fun cancelAndSaveRetryReachTheirEngineActions() = runTest(dispatcher) {
        var cancelled = false
        var retried = false
        val vm = viewModel(cancel = { cancelled = true }, retry = { retried = true; true })
        advanceUntilIdle()

        vm.cancel()
        vm.retrySaving()
        advanceUntilIdle()

        assertTrue(cancelled)
        assertTrue(retried)
        assertEquals("Saved to History.", vm.uiState.value.message)
        vm.viewModelScope.cancel()
    }

    @Test fun completionIsAnnouncedOncePerRunAndCanBeDismissed() = runTest(dispatcher) {
        val engine = MutableStateFlow(MeasurementState())
        var starts = 0
        val vm = viewModel(engine = engine, start = { _, _ ->
            val id = "run-${++starts}"
            engine.value = MeasurementState(phase = MeasurementPhase.ACQUIRING, testId = id)
            StartResult.Started(id)
        })
        advanceUntilIdle()
        vm.updateLocation("Home")
        vm.requestStart()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showCompletionDialog)

        engine.value = engine.value.copy(phase = MeasurementPhase.COMPLETE)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showCompletionDialog)
        vm.dismissCompletionDialog()
        engine.value = engine.value.copy(saveError = "SAVE_FAILED")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showCompletionDialog)
        assertEquals(MeasurementPhase.COMPLETE, vm.uiState.value.measurement.phase)

        vm.requestStart()
        advanceUntilIdle()
        assertEquals(2, starts)
        assertFalse(vm.uiState.value.showCompletionDialog)
        engine.value = engine.value.copy(phase = MeasurementPhase.COMPLETE)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showCompletionDialog)
        vm.viewModelScope.cancel()
    }

    @Test fun aRunThatCompletesBeforeStartReturnsStillShowsTheCompletionDialog() = runTest(dispatcher) {
        val engine = MutableStateFlow(MeasurementState())
        val vm = viewModel(engine = engine, start = { _, _ ->
            engine.value = MeasurementState(phase = MeasurementPhase.COMPLETE, testId = "fast")
            StartResult.Started("fast")
        })
        advanceUntilIdle()
        vm.updateLocation("Home")
        vm.requestStart()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showCompletionDialog)
        vm.viewModelScope.cancel()
    }

    @Test fun unsuccessfulRunsDoNotShowASuccessDialog() = runTest(dispatcher) {
        for (phase in listOf(MeasurementPhase.FAILED, MeasurementPhase.CANCELLED, MeasurementPhase.PARTIAL)) {
            val engine = MutableStateFlow(MeasurementState())
            val vm = viewModel(engine = engine, start = { _, _ ->
                engine.value = MeasurementState(phase = MeasurementPhase.ACQUIRING, testId = phase.name)
                StartResult.Started(phase.name)
            })
            advanceUntilIdle()
            vm.updateLocation("Home")
            vm.requestStart()
            advanceUntilIdle()
            engine.value = engine.value.copy(phase = phase)
            advanceUntilIdle()
            assertFalse(phase.name, vm.uiState.value.showCompletionDialog)
            vm.viewModelScope.cancel()
        }
    }

    @Test fun testAgainRepeatsTheSameTransportAndLocation() = runTest(dispatcher) {
        val engine = MutableStateFlow(MeasurementState())
        val requests = mutableListOf<Pair<TestTransport, String>>()
        val vm = viewModel(engine = engine, start = { transport, location ->
            requests += transport to location
            StartResult.Started("run-${requests.size}")
        })
        advanceUntilIdle()
        vm.updateLocation("Library")
        vm.requestStart()
        advanceUntilIdle()
        engine.value = MeasurementState(phase = MeasurementPhase.COMPLETE, testId = "run-1")
        advanceUntilIdle()

        vm.dismissCompletionDialog()
        vm.requestStart()
        advanceUntilIdle()

        assertEquals(listOf(TestTransport.WIFI to "Library", TestTransport.WIFI to "Library"), requests)
        assertEquals("run-2", vm.uiState.value.measurement.testId)
        vm.viewModelScope.cancel()
    }

    @Test fun anotherTestClosesEveryTerminalResultAndRequiresANewLocation() = runTest(dispatcher) {
        for (phase in listOf(MeasurementPhase.COMPLETE, MeasurementPhase.PARTIAL, MeasurementPhase.CANCELLED, MeasurementPhase.FAILED)) {
            val engine = MutableStateFlow(MeasurementState())
            val previousResult = MutableStateFlow<TestResultEntity?>(TestResultEntity(
                id = "run-1", startedAtEpochMs = 1L, requestedTransport = "CELLULAR",
                locationName = "Library", status = phase.name,
            ))
            val requests = mutableListOf<Pair<TestTransport, String>>()
            val vm = TestViewModel(engine, { transport, location ->
                requests += transport to location
                StartResult.Started("run-${requests.size}")
            }, {}, { true }, { id -> if (id == "run-1") previousResult else flowOf(null) },
                MutableStateFlow(NetworkSnapshot(isMetered = false)))
            advanceUntilIdle()
            vm.selectTransport(TestTransport.CELLULAR)
            vm.updateLocation("Library")
            vm.requestStart()
            vm.confirmStart()
            advanceUntilIdle()
            engine.value = MeasurementState(phase = phase, testId = "run-1")
            advanceUntilIdle()
            assertEquals("run-1", vm.uiState.value.result?.id)

            vm.prepareAnotherTest()
            advanceUntilIdle()

            assertEquals(MeasurementPhase.IDLE, vm.uiState.value.measurement.phase)
            assertEquals(null, vm.uiState.value.measurement.testId)
            assertEquals(null, vm.uiState.value.result)
            assertEquals("", vm.uiState.value.locationName)
            assertEquals(TestTransport.CELLULAR, vm.uiState.value.selectedTransport)
            assertFalse(vm.uiState.value.showCompletionDialog)
            assertFalse(vm.uiState.value.showDataConfirmation)
            assertEquals(1, requests.size)

            engine.value = engine.value.copy(downloadBytes = 18_000_000)
            previousResult.value = previousResult.value?.copy(downloadMbps = 12.4)
            advanceUntilIdle()
            assertEquals(MeasurementPhase.IDLE, vm.uiState.value.measurement.phase)
            assertEquals(null, vm.uiState.value.result)

            vm.requestStart()
            advanceUntilIdle()
            assertEquals(1, requests.size)
            assertTrue(vm.uiState.value.message!!.contains("location name"))
            vm.updateLocation("Classroom")
            vm.requestStart()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showDataConfirmation)
            assertEquals(1, requests.size)
            vm.confirmStart()
            advanceUntilIdle()
            assertEquals(TestTransport.CELLULAR to "Classroom", requests.last())
            assertEquals(2, requests.size)
            vm.viewModelScope.cancel()
        }
    }

    @Test fun preparingAnotherTestDoesNotInterruptAnActiveRun() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.updateLocation("Library")
        vm.requestStart()
        advanceUntilIdle()

        vm.prepareAnotherTest()

        assertTrue(vm.uiState.value.isRunning)
        assertEquals("wifi-1", vm.uiState.value.measurement.testId)
        assertEquals("Library", vm.uiState.value.locationName)
        vm.viewModelScope.cancel()
    }

    private fun viewModel(
        start: suspend (TestTransport, String) -> StartResult = { _, _ -> StartResult.Started("wifi-1") },
        cancel: () -> Unit = {},
        retry: suspend () -> Boolean = { true },
        network: MutableStateFlow<NetworkSnapshot> = MutableStateFlow(NetworkSnapshot(isMetered = false)),
        engine: MutableStateFlow<MeasurementState> = MutableStateFlow(MeasurementState(phase = MeasurementPhase.IDLE)),
    ) = TestViewModel(
        engineState = engine,
        startMeasurement = start,
        cancelMeasurement = cancel,
        retrySave = retry,
        observeResult = { id -> MutableStateFlow(TestResultEntity(startedAtEpochMs = 1L, requestedTransport = "WIFI", id = id)) },
        network = network,
    )
}
