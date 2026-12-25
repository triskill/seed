package cz.trety.seed.bridge

import java.io.Serializable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class WorkerGenerationTest {
    @Volatile private var now = 100L
    private val generation = WorkerGeneration { now }

    private class Fake(verified: Boolean = true) : OwnedWorker(verified) {
        val stops = AtomicInteger()
        val waits = AtomicInteger()
        val stopping = CountDownLatch(1)
        val reaping = CountDownLatch(1)
        var onStop = {}
        var onExit = { WorkerExit(leaderReaped = true, childrenResolved = true, drainsJoined = true) }
        override fun stop() { stops.incrementAndGet(); stopping.countDown(); onStop() }
        override fun awaitExit(): WorkerExit {
            waits.incrementAndGet(); reaping.countDown(); return onExit()
        }
    }

    private fun WorkerGeneration.start(worker: Fake): WorkerGeneration.Handle {
        val handle = launch { worker }
        assertNotNull(handle)
        return handle!!
    }

    private fun assertClosed(owner: WorkerGeneration = generation) {
        assertNull(owner.launch { fail("spawned after admission closed"); null })
    }

    @Test fun emptyGenerationStillNeedsExplicitRetirement() {
        assertEquals(WorkerGeneration.State.ACCEPTING, generation.state)
        assertTrue(generation.retire(2000)); assertClosed()
        assertEquals(WorkerGeneration.State.CONFIRMED, generation.state)
        assertTrue(generation.retire(2000))
    }

    @Test(timeout = 10000) fun reservationPinsDrainAndLateProcessIsReapedButNeverPublished() {
        val spawning = CountDownLatch(1); val publish = CountDownLatch(1)
        val exit = CountDownLatch(1)
        val worker = Fake().apply { onExit = { exit.await(); WorkerExit(true, true, true) } }
        var published = true
        val caller = thread(isDaemon = true) {
            published = generation.launch { spawning.countDown(); publish.await(); worker } != null
        }
        try {
            assertTrue(spawning.await(2, TimeUnit.SECONDS))
            assertFalse(generation.retire(10)); assertClosed()
            assertEquals(WorkerGeneration.State.DRAINING, generation.state)
            publish.countDown(); caller.join(2000)
            assertFalse(caller.isAlive); assertFalse(published)
            assertTrue(worker.reaping.await(2, TimeUnit.SECONDS))
            assertFalse(generation.retire(10)); assertClosed()
        } finally { publish.countDown(); exit.countDown() }
        assertTrue(generation.retire(2000))
        assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
    }

    @Test fun completionRequiresExactNativeHandleAndWorkerOnce() {
        val worker = Fake(); val sibling = Fake(); val host = Fake()
        val handle = generation.start(worker)
        generation.start(sibling)
        assertFalse(Serializable::class.java.isInstance(handle))
        val other = WorkerGeneration { now }
        val hostHandle = other.start(host)
        assertFalse(generation.complete(handle, sibling))
        assertFalse(generation.complete(handle, host))
        assertFalse(other.complete(handle, worker))
        assertFalse(generation.complete(hostHandle, host))
        assertEquals(0, worker.waits.get()); assertEquals(0, host.waits.get())
        assertTrue(generation.complete(handle, worker))
        assertFalse(generation.complete(handle, worker))
        assertTrue(generation.retire(2000)); assertFalse(other.complete(handle, worker))
        assertEquals(1, worker.waits.get()); assertEquals(0, worker.stops.get())
        assertEquals(1, sibling.stops.get()); assertEquals(1, sibling.waits.get())
        assertEquals(0, host.stops.get()); assertEquals(0, host.waits.get())
        assertEquals(WorkerGeneration.State.ACCEPTING, other.state)
        assertTrue(other.complete(hostHandle, host)); assertTrue(other.retire(2000))
    }

    @Test fun duplicateLaunchReceiptCannotTransferOwnership() {
        val worker = Fake()
        generation.start(worker)
        val other = WorkerGeneration { now }
        assertNull(other.launch { worker }); assertFalse(other.retire(2000))
        assertEquals(WorkerGeneration.State.UNCERTAIN, other.state)
        assertEquals(0, worker.stops.get()); assertEquals(0, worker.waits.get())
        assertTrue(generation.retire(2000)); assertEquals(1, worker.stops.get())
    }

    @Test(timeout = 10000) fun concurrentReapAndStopMustBothFinishWithoutHoldingTheMonitor() {
        val releaseStop = CountDownLatch(1); val exit = CountDownLatch(1)
        val worker = Fake().apply {
            onStop = { releaseStop.await() }
            onExit = { exit.await(); WorkerExit(true, true, true) }
        }
        val handle = generation.start(worker)
        var completed = false
        val caller = thread(isDaemon = true) { completed = generation.complete(handle, worker) }
        try {
            assertTrue(worker.reaping.await(2, TimeUnit.SECONDS))
            assertFalse(generation.complete(handle, worker))
            assertFalse(generation.retire(10)); assertClosed()
            assertTrue(worker.stopping.await(2, TimeUnit.SECONDS))
            exit.countDown(); caller.join(2000); assertTrue(completed)
            assertFalse(generation.retire(10)); assertClosed()
        } finally { releaseStop.countDown(); exit.countDown() }
        assertTrue(generation.retire(2000))
        assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
    }

    @Test fun elapsedCallerDeadlineDoesNotReleaseOrRestartCleanup() {
        val worker = Fake().apply { onExit = { now = 2100L; WorkerExit(true, true, true) } }
        generation.start(worker)
        assertFalse(generation.retire(2000)); assertClosed()
        assertTrue(generation.retire(2000)); assertEquals(1, worker.waits.get())
    }

    @Test fun lostLaunchOutcomeClosesAdmissionAndStillDrainsKnownWorkers() {
        for (spawn in listOf<() -> OwnedWorker?>({ null }, { error("lost reply") })) {
            val owner = WorkerGeneration { now }
            val worker = Fake(); owner.start(worker)
            assertNull(owner.launch(spawn)); assertClosed(owner)
            assertFalse(owner.retire(2000)); assertEquals(1, worker.stops.get())
            assertEquals(WorkerGeneration.State.UNCERTAIN, owner.state)
            assertFalse(owner.retire(2000)); assertClosed(owner)
        }
    }

    @Test fun processWithoutVerifiedLaunchReceiptIsCleanedUpButNeverAdmitted() {
        val worker = Fake(verified = false)
        assertNull(generation.launch { worker }); assertClosed()
        assertFalse(generation.retire(2000))
        assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
    }

    @Test fun incompleteOrFailedCleanupIsTerminalEvenWhenOtherWorkersExit() {
        for (change in listOf<Fake.() -> Unit>(
            { onExit = { WorkerExit(false, true, true) } },
            { onExit = { WorkerExit(true, false, true) } },
            { onExit = { WorkerExit(true, true, false) } },
            { onExit = { throw TimeoutException() } },
            { onStop = { error("unknown stop outcome") } }
        )) {
            val owner = WorkerGeneration { now }
            val worker = Fake().apply(change); val sibling = Fake()
            owner.start(worker); owner.start(sibling)
            assertFalse(owner.retire(2000)); assertClosed(owner)
            assertEquals(WorkerGeneration.State.UNCERTAIN, owner.state)
            assertFalse(owner.retire(2000))
            assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
            assertEquals(1, sibling.stops.get()); assertEquals(1, sibling.waits.get())
        }
    }

    @Test fun unconfirmedNaturalExitCannotBeCorrectedByAnotherCompletion() {
        val worker = Fake().apply { onExit = { WorkerExit(true, false, true) } }
        val handle = generation.start(worker)
        assertFalse(generation.complete(handle, worker)); assertClosed()
        worker.onExit = { WorkerExit(true, true, true) }
        assertFalse(generation.complete(handle, worker)); assertFalse(generation.retire(2000))
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
    }
}
