package cz.trety.seed.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeSupervisorTest {

    @Test
    fun writerAdmissionTimeoutPublishesFailureAndKeepsRetryConsumerAlive() = runTest {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = Thread { RuntimeMaintenanceGate.withWriter { entered.countDown(); release.await() } }
        val handle = FakeProotHandle()
        var starts = 0
        val supervisor = RuntimeSupervisor(backgroundScope, {
            RuntimeMaintenanceGate.withStartupWriter { starts++; handle }
        }, { flowOf(HealthState.Healthy("up")) })
        writer.start()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            supervisor.startOrRetry()
            runCurrent()
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(HealthState.Unhealthy("Timed out waiting for runtime writer"), supervisor.health.value)
            assertEquals(0, starts)
            release.countDown()
            writer.join(5000)
            assertFalse(writer.isAlive)
            supervisor.startOrRetry()
            runCurrent()
            assertEquals(1, starts)
            assertEquals(HealthState.Healthy("up"), supervisor.health.value)
        } finally {
            release.countDown()
            writer.join(5000)
            supervisor.stop()
        }
    }

    @Test
    fun quiesceRetainsOwnershipAcrossStopTimeoutAndRetriesExitProof() = runTest {
        val handle = FakeProotHandle(exitOnDestroy = false)
        val supervisor = RuntimeSupervisor(backgroundScope, { handle }, { emptyFlow() })
        supervisor.startOrRetry()
        runCurrent()
        supervisor.stop()
        assertFalse(supervisor.quiesce(1))
        assertTrue(handle.destroyCalls >= 2)
        handle.alive = false
        assertTrue(supervisor.quiesce(1))
        supervisor.startOrRetry()
        runCurrent()
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun quiesceJoinsAnOutstandingCancellationResistantLaunch() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val handle = FakeProotHandle()
        val supervisor = RuntimeSupervisor(backgroundScope, {
            withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
                handle
            }
        }, { emptyFlow() })
        supervisor.startOrRetry()
        runCurrent()
        assertTrue(started.isCompleted)
        val stopped = backgroundScope.async { supervisor.quiesce(1) }
        runCurrent()
        assertFalse(stopped.isCompleted)
        release.complete(Unit)
        runCurrent()
        assertTrue(stopped.await())
        assertFalse(handle.isAlive)
    }

    @Test
    fun quiesceDoesNotLoseLateLaunchWhoseCleanupHasNotExited() = runTest {
        val release = CompletableDeferred<Unit>()
        val handle = FakeProotHandle(exitOnDestroy = false)
        val supervisor = RuntimeSupervisor(backgroundScope, {
            withContext(NonCancellable) { release.await(); handle }
        }, { emptyFlow() })
        supervisor.startOrRetry()
        runCurrent()
        val stopped = backgroundScope.async { supervisor.quiesce(1) }
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertFalse(stopped.await())
        handle.alive = false
        assertTrue(supervisor.quiesce(1))
    }

    @Test
    fun ordinaryStartupRequestsCoalesceBeforeAndDuringLaunch() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val handle = FakeProotHandle(exitOnDestroy = false)
        val failures = mutableListOf<Throwable>()
        var starts = 0
        val supervisor = RuntimeSupervisor(backgroundScope, {
            starts++
            check(starts == 1 || !handle.isAlive) {
                "A previous runtime launch has not exited; cleanup was requested again"
            }
            entered.complete(Unit)
            release.await()
            handle
        }, { flowOf(HealthState.Healthy("up")) }, onFailure = { _, failure -> failures += failure })

        repeat(3) { supervisor.startOrRetry() }
        runCurrent()
        assertTrue(entered.isCompleted)
        repeat(3) { supervisor.startOrRetry() }
        release.complete(Unit)
        runCurrent()

        assertTrue("Unexpected startup failures: $failures", failures.isEmpty())
        assertEquals(1, starts)
        assertEquals(0, handle.destroyCalls)
        assertTrue(supervisor.isRuntimeAlive)
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
    }

    @Test
    fun restartSupersedesQueuedStartupAndReopensOrdinaryRetryAdmission() = runTest {
        val handle = FakeProotHandle()
        var starts = 0
        var probes = 0
        val supervisor = RuntimeSupervisor(backgroundScope, { starts++; handle }, {
            probes++
            flowOf(HealthState.Healthy("up"))
        })
        supervisor.startOrRetry()
        supervisor.restart()
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(1, starts)
        assertEquals(1, probes)
        assertEquals(0, handle.destroyCalls)
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(1, starts)
        assertEquals(2, probes)
    }

    @Test
    fun restartStillSupersedesAnOutstandingOrdinaryLaunch() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = FakeProotHandle()
        val replacement = FakeProotHandle()
        var starts = 0
        val supervisor = RuntimeSupervisor(backgroundScope, {
            if (++starts == 1) {
                entered.complete(Unit)
                release.await()
                first
            } else replacement
        }, { flowOf(HealthState.Healthy("up")) })
        supervisor.startOrRetry()
        runCurrent()
        assertTrue(entered.isCompleted)
        supervisor.restart()
        supervisor.startOrRetry()
        release.complete(Unit)
        runCurrent()
        assertEquals(2, starts)
        assertEquals(1, first.destroyCalls)
        assertEquals(0, replacement.destroyCalls)
        assertTrue(supervisor.isRuntimeAlive)
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
    }

    @Test
    fun failedStartupReopensOrdinaryRetryAdmission() = runTest {
        val handle = FakeProotHandle()
        var starts = 0
        val supervisor = RuntimeSupervisor(backgroundScope, {
            if (++starts == 1) error("launch failed")
            handle
        }, { flowOf(HealthState.Healthy("up")) })
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(HealthState.Unhealthy("launch failed"), supervisor.health.value)
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(2, starts)
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
    }

    @Test
    fun firstStartStartsOneProcessAndRepublishesHealth() = runTest {
        val handle = FakeProotHandle()
        var processStarts = 0
        var probeStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                processStarts += 1
                handle
            },
            healthStates = {
                probeStarts += 1
                flowOf(HealthState.Polling(1), HealthState.Healthy("up"))
            },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals(1, processStarts)
        assertEquals(1, probeStarts)
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
        assertTrue(supervisor.isRuntimeAlive)
    }

    @Test
    fun retryWhileProcessIsAliveReusesItAndStartsFreshProbe() = runTest {
        val handle = FakeProotHandle()
        var processStarts = 0
        var probeStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                processStarts += 1
                handle
            },
            healthStates = {
                probeStarts += 1
                if (probeStarts == 1) {
                    flow<HealthState> {
                        emit(HealthState.Polling(1))
                        awaitCancellation()
                    }
                } else {
                    flowOf<HealthState>(HealthState.Healthy("recovered"))
                }
            },
        )

        supervisor.startOrRetry()
        runCurrent()
        assertEquals(HealthState.Polling(1), supervisor.health.value)

        supervisor.startOrRetry()
        assertEquals(HealthState.Unknown, supervisor.health.value)
        runCurrent()

        assertEquals(1, processStarts)
        assertEquals(2, probeStarts)
        assertEquals(HealthState.Healthy("recovered"), supervisor.health.value)
    }

    @Test
    fun retryAfterProcessDeathDestroysStaleHandleAndStartsNewProcess() = runTest {
        val stale = FakeProotHandle()
        val replacement = FakeProotHandle()
        val handles = ArrayDeque(listOf(stale, replacement))
        var processStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                processStarts += 1
                handles.removeFirst()
            },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )

        supervisor.startOrRetry()
        runCurrent()
        stale.alive = false

        supervisor.startOrRetry()
        runCurrent()

        assertEquals(2, processStarts)
        assertEquals(1, stale.destroyCalls)
        assertEquals(0, replacement.destroyCalls)
        assertTrue(supervisor.isRuntimeAlive)
    }

    @Test
    fun processStartExceptionBecomesUnhealthy() = runTest {
        var probeStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { throw IllegalStateException("proot missing") },
            healthStates = {
                probeStarts += 1
                emptyFlow()
            },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals(HealthState.Unhealthy("proot missing"), supervisor.health.value)
        assertEquals(0, probeStarts)
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun processStartExceptionIsReportedWithItsStackTrace() = runTest {
        val expectedFailure = IllegalStateException("proot missing")
        var reportedMessage: String? = null
        var reportedFailure: Throwable? = null
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { throw expectedFailure },
            healthStates = { emptyFlow() },
            onFailure = { message, failure ->
                reportedMessage = message
                reportedFailure = failure
            },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals("Could not start embedded runtime", reportedMessage)
        assertSame(expectedFailure, reportedFailure)
    }

    @Test
    fun unexpectedHealthExceptionIsReportedWithItsStackTrace() = runTest {
        val expectedFailure = IllegalStateException("probe crashed")
        var reportedMessage: String? = null
        var reportedFailure: Throwable? = null
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { FakeProotHandle() },
            healthStates = {
                flow {
                    throw expectedFailure
                }
            },
            onFailure = { message, failure ->
                reportedMessage = message
                reportedFailure = failure
            },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals("Health check failed", reportedMessage)
        assertSame(expectedFailure, reportedFailure)
    }

    @Test
    fun unexpectedHealthFlowExceptionBecomesUnhealthy() = runTest {
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { FakeProotHandle() },
            healthStates = {
                flow {
                    emit(HealthState.Polling(1))
                    throw IllegalStateException("probe crashed")
                }
            },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals(HealthState.Unhealthy("probe crashed"), supervisor.health.value)
    }

    @Test
    fun healthFlowCancellationIsNotTranslatedToUnhealthy() = runTest {
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { FakeProotHandle() },
            healthStates = {
                flow {
                    emit(HealthState.Polling(1))
                    throw CancellationException("probe cancelled")
                }
            },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals(HealthState.Polling(1), supervisor.health.value)
    }

    @Test
    fun cancelledHealthCollectorCannotPublishAfterRetry() = runTest {
        val oldCollectorCancelled = CompletableDeferred<Unit>()
        val releaseOldCollector = CompletableDeferred<Unit>()
        var probeStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { FakeProotHandle() },
            healthStates = {
                probeStarts += 1
                if (probeStarts == 1) {
                    flow {
                        try {
                            emit(HealthState.Polling(1))
                            awaitCancellation()
                        } finally {
                            oldCollectorCancelled.complete(Unit)
                            withContext(NonCancellable) { releaseOldCollector.await() }
                            throw IllegalStateException("stale collector")
                        }
                    }
                } else {
                    flowOf(HealthState.Healthy("new generation"))
                }
            },
        )

        supervisor.startOrRetry()
        runCurrent()
        supervisor.startOrRetry()
        runCurrent()

        assertTrue(oldCollectorCancelled.isCompleted)
        releaseOldCollector.complete(Unit)
        runCurrent()

        assertEquals(2, probeStarts)
        assertEquals(HealthState.Healthy("new generation"), supervisor.health.value)
    }

    @Test
    fun concurrentRetriesAreSerializedWithoutDuplicateProcesses() = runTest {
        val releaseCallers = CountDownLatch(1)
        val callersDone = CountDownLatch(2)
        val secondStartEntered = CountDownLatch(1)
        val processStarts = AtomicInteger(0)
        val executor = Executors.newFixedThreadPool(2)
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                val startNumber = processStarts.incrementAndGet()
                if (startNumber == 1 && callersDone.count > 0) {
                    check(secondStartEntered.await(2, TimeUnit.SECONDS)) {
                        "concurrent retry did not enter process creation"
                    }
                } else if (startNumber == 2) {
                    secondStartEntered.countDown()
                }
                FakeProotHandle()
            },
            healthStates = { emptyFlow() },
        )

        try {
            val calls = List(2) {
                executor.submit {
                    releaseCallers.await()
                    try {
                        supervisor.startOrRetry()
                    } finally {
                        callersDone.countDown()
                    }
                }
            }
            releaseCallers.countDown()
            calls.forEach { it.get(3, TimeUnit.SECONDS) }
            runCurrent()

            assertEquals(1, processStarts.get())
        } finally {
            supervisor.stop()
            executor.shutdownNow()
        }
    }

    @Test
    fun startOrRetryQueuesProcessCreationInSuppliedScope() = runTest {
        var processStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                processStarts += 1
                FakeProotHandle()
            },
            healthStates = { emptyFlow() },
        )

        supervisor.startOrRetry()

        assertEquals(0, processStarts)
        runCurrent()
        assertEquals(1, processStarts)
    }

    @Test
    fun retryAfterStopNeverStartsProcess() = runTest {
        var processStarts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                processStarts += 1
                FakeProotHandle()
            },
            healthStates = { emptyFlow() },
        )

        supervisor.stop()
        supervisor.startOrRetry()
        runCurrent()

        assertEquals(0, processStarts)
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun processCreatedWhileStopIsInFlightIsDestroyedInsteadOfInstalled() = runTest {
        val createdHandle = FakeProotHandle()
        lateinit var supervisor: RuntimeSupervisor
        supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                supervisor.stop()
                createdHandle
            },
            healthStates = { emptyFlow() },
        )

        supervisor.startOrRetry()
        runCurrent()

        assertEquals(1, createdHandle.destroyCalls)
        assertFalse(createdHandle.isAlive)
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun stopDuringSuspendingProcessCreationDestroysLateHandle() = runTest {
        val creationEntered = CompletableDeferred<Unit>()
        val releaseCreation = CompletableDeferred<Unit>()
        val createdHandle = FakeProotHandle()
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = {
                creationEntered.complete(Unit)
                withContext(NonCancellable) { releaseCreation.await() }
                createdHandle
            },
            healthStates = { emptyFlow() },
        )

        supervisor.startOrRetry()
        runCurrent()
        assertTrue(creationEntered.isCompleted)

        supervisor.stop()
        releaseCreation.complete(Unit)
        runCurrent()

        assertEquals(1, createdHandle.destroyCalls)
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun stopCancelsPollingAndDestroysActiveHandleExactlyOnce() = runTest {
        val handle = FakeProotHandle()
        var pollingCancelled = false
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { handle },
            healthStates = {
                flow {
                    emit(HealthState.Polling(1))
                    try {
                        awaitCancellation()
                    } finally {
                        pollingCancelled = true
                    }
                }
            },
        )
        supervisor.startOrRetry()
        runCurrent()

        supervisor.stop()
        supervisor.stop()
        runCurrent()

        assertTrue(pollingCancelled)
        assertEquals(1, handle.destroyCalls)
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun restartDoesNotDestroyRuntimeOnCallerThread() = runTest {
        val stale = FakeProotHandle()
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { stale },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        supervisor.restart()
        assertEquals(0, stale.destroyCalls)
        runCurrent()
        assertEquals(1, stale.destroyCalls)
    }

    @Test
    fun restartWaitsForExitAndCoalescesRepeatedRequests() = runTest {
        val stale = FakeProotHandle(exitOnDestroy = false)
        val replacement = FakeProotHandle()
        var starts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { starts++; if (starts == 1) stale else replacement },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        supervisor.restart()
        runCurrent()
        supervisor.restart()
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(1, starts)
        assertEquals(1, stale.destroyCalls)
        assertEquals(HealthState.Unknown, supervisor.health.value)
        stale.alive = false
        advanceTimeBy(500)
        runCurrent()
        assertEquals(2, starts)
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
    }

    @Test
    fun stubbornOldRuntimeTimesOutWithoutLaunchingReplacement() = runTest {
        val stale = FakeProotHandle(exitOnDestroy = false)
        var starts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { starts++; stale },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        supervisor.restart()
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, starts)
        assertEquals(HealthState.Unhealthy("Could not stop the previous runtime. Close and reopen Seed."), supervisor.health.value)
        assertTrue(supervisor.isRuntimeAlive)
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(1, starts)
    }

    @Test
    fun stopDuringShutdownNeverStartsReplacement() = runTest {
        val stale = FakeProotHandle(exitOnDestroy = false)
        var starts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { starts++; stale },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        supervisor.restart()
        runCurrent()
        supervisor.stop()
        stale.alive = false
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(1, starts)
        assertFalse(supervisor.isRuntimeAlive)
    }

    @Test
    fun immediatelyDeadProcessBecomesUnhealthyWithoutProbing() = runTest {
        var probes = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { FakeProotHandle(alive = false) },
            healthStates = { probes++; flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        assertEquals(HealthState.Unhealthy("Embedded runtime process exited"), supervisor.health.value)
        assertEquals(0, probes)
    }

    @Test
    fun deathAfterHealthyReportsFailureWithoutAutomaticRestart() = runTest {
        val handle = FakeProotHandle()
        var starts = 0
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { starts++; handle },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        handle.alive = false
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(HealthState.Unhealthy("Embedded runtime process exited"), supervisor.health.value)
        assertEquals(1, starts)
    }

    @Test
    fun deathDuringProbeCancelsHealthCollectionAndAllowsManualRetry() = runTest {
        val stale = FakeProotHandle()
        val replacement = FakeProotHandle()
        val handles = ArrayDeque(listOf(stale, replacement))
        var probes = 0
        var cancelled = false
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { handles.removeFirst() },
            healthStates = {
                probes++
                if (probes == 1) flow {
                    emit(HealthState.Polling(1))
                    try { awaitCancellation() } finally { cancelled = true }
                } else flowOf(HealthState.Healthy("recovered"))
            },
        )
        supervisor.startOrRetry()
        runCurrent()
        stale.alive = false
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(cancelled)
        assertEquals(HealthState.Unhealthy("Embedded runtime process exited"), supervisor.health.value)
        supervisor.startOrRetry()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(HealthState.Healthy("recovered"), supervisor.health.value)
        assertEquals(1, stale.destroyCalls)
        assertEquals(0, replacement.destroyCalls)
        assertTrue(handles.isEmpty())
    }

    @Test
    fun lateHealthSuccessCannotHideDeadProcessBeforeWatcherRuns() = runTest {
        val handle = FakeProotHandle()
        val releaseProbe = CompletableDeferred<Unit>()
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { handle },
            healthStates = { flow {
                releaseProbe.await()
                emit(HealthState.Healthy("stale success"))
            } },
        )
        supervisor.startOrRetry()
        runCurrent()
        handle.alive = false
        releaseProbe.complete(Unit)
        runCurrent()
        assertEquals(HealthState.Unhealthy("Embedded runtime process exited"), supervisor.health.value)
    }

    @Test
    fun stopDoesNotReportIntentionalShutdownAsCrash() = runTest {
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { FakeProotHandle() },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        supervisor.stop()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
    }

    @Test
    fun oldWatcherCannotReportCrashAfterExplicitRestart() = runTest {
        val stale = FakeProotHandle()
        val replacement = FakeProotHandle()
        val handles = ArrayDeque(listOf(stale, replacement))
        val supervisor = RuntimeSupervisor(
            scope = backgroundScope,
            startProcess = { handles.removeFirst() },
            healthStates = { flowOf(HealthState.Healthy("up")) },
        )
        supervisor.startOrRetry()
        runCurrent()
        supervisor.restart()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(HealthState.Healthy("up"), supervisor.health.value)
        assertTrue(replacement.isAlive)
        assertEquals(1, stale.destroyCalls)
    }

}

private class FakeProotHandle(
    var alive: Boolean = true,
    private val exitOnDestroy: Boolean = true,
) : ProotHandle {
    var destroyCalls: Int = 0
        private set

    override val isAlive: Boolean get() = alive
    override val stdout: Flow<String> = emptyFlow()
    override val stderr: Flow<String> = emptyFlow()

    override fun destroy() {
        destroyCalls += 1
        if (exitOnDestroy) alive = false
    }
}
