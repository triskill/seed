package cz.trety.seed.runtime

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeStartupWriterTest {
    private fun heldWriter(test: (() -> Unit) -> Unit) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = Thread { RuntimeMaintenanceGate.withWriter { entered.countDown(); release.await() } }
        writer.start()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            test { release.countDown(); writer.join(5000); assertFalse(writer.isAlive) }
        } finally { release.countDown(); writer.join(5000); assertFalse(writer.isAlive) }
    }

    @Test fun ordinaryWriterDelaysStartupExactlyOnceAndSyncWriterStillFailsFast() = heldWriter { release ->
        runTest {
            var calls = 0
            val startup = async { RuntimeMaintenanceGate.withStartupWriter { ++calls } }
            runCurrent()
            assertEquals(0, calls)
            assertFalse(startup.isCompleted)
            assertThrows(IllegalStateException::class.java) { RuntimeMaintenanceGate.withWriter { Unit } }
            release()
            advanceTimeBy(10)
            assertEquals(1, startup.await())
            assertEquals(1, calls)
        }
    }

    @Test fun freezeWhileWaitingFailsClosed() = heldWriter {
        runTest {
            var entered = false
            val startup = async { runCatching { RuntimeMaintenanceGate.withStartupWriter { entered = true } } }
            runCurrent()
            RuntimeMaintenanceGate.freezeWriters()
            try {
                advanceTimeBy(10)
                assertTrue(startup.await().exceptionOrNull() is IllegalStateException)
                assertFalse(entered)
            } finally { RuntimeMaintenanceGate.resumeWriters() }
        }
    }

    @Test fun exclusiveWhileWaitingFailsClosed() = heldWriter { release ->
        runTest {
            var entered = false
            val startup = async { runCatching { RuntimeMaintenanceGate.withStartupWriter { entered = true } } }
            runCurrent()
            val maintenance = launch { RuntimeMaintenanceGate.exclusive { Unit } }
            runCurrent()
            advanceTimeBy(10)
            assertTrue(startup.await().exceptionOrNull() is IllegalStateException)
            assertFalse(entered)
            release()
            maintenance.cancelAndJoin()
        }
    }

    @Test fun timeoutAndCancellationNeverEnterOrLeakAdmission() {
        heldWriter {
            runTest {
                var entered = false
                val startup = async { runCatching { RuntimeMaintenanceGate.withStartupWriter { entered = true } } }
                advanceUntilIdle()
                val failure = startup.await().exceptionOrNull()
                assertTrue(failure is IllegalStateException)
                assertEquals("Timed out waiting for runtime writer", failure?.message)
                val cancelled = launch { RuntimeMaintenanceGate.withStartupWriter { entered = true } }
                runCurrent()
                cancelled.cancelAndJoin()
                assertFalse(entered)
            }
        }
        assertEquals(42, RuntimeMaintenanceGate.withWriter { 42 })
    }

    @Test fun parentTimeoutWhileWaitingRemainsCancellation() {
        heldWriter {
            runTest {
                var entered = false
                val startup = async {
                    runCatching { withTimeout(100) { RuntimeMaintenanceGate.withStartupWriter { entered = true } } }
                }
                advanceUntilIdle()
                assertTrue(startup.await().exceptionOrNull() is TimeoutCancellationException)
                assertFalse(entered)
            }
        }
        assertEquals(42, RuntimeMaintenanceGate.withWriter { 42 })
    }

    @Test fun frozenBeforeAdmissionNeverEntersBlock() = runTest {
        RuntimeMaintenanceGate.freezeWriters()
        try {
            val failure = runCatching { RuntimeMaintenanceGate.withStartupWriter { fail("entered") } }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(0, testScheduler.currentTime)
        } finally { RuntimeMaintenanceGate.resumeWriters() }
    }

    @Test fun admissionTimeoutDoesNotBoundTheAdmittedBlock() = runTest {
        assertEquals(42, RuntimeMaintenanceGate.withStartupWriter { delay(20_000); 42 })
        assertEquals(42, RuntimeMaintenanceGate.withWriter { 42 })
    }

    @Test fun cancellationInsideAdmittedBlockReleasesWriter() = runTest {
        val startup = launch { RuntimeMaintenanceGate.withStartupWriter { awaitCancellation() } }
        runCurrent()
        startup.cancelAndJoin()
        assertEquals(42, RuntimeMaintenanceGate.withWriter { 42 })
    }
}
