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
        var spawned = false
        assertNull(owner.launch { spawned = true; null })
        assertFalse("spawned after admission closed", spawned)
    }

    @Test fun emptyGenerationStillNeedsExplicitRetirement() {
        assertEquals(WorkerGeneration.State.ACCEPTING, generation.state)
        assertSame(Retirement.Confirmed, generation.retire(2000)); assertClosed()
        assertEquals(WorkerGeneration.State.CONFIRMED, generation.state)
        assertSame(Retirement.Confirmed, generation.retire(2000))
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
            assertSame(Retirement.Incomplete, generation.retire(10)); assertClosed()
            assertEquals(WorkerGeneration.State.DRAINING, generation.state)
            publish.countDown(); caller.join(2000)
            assertFalse(caller.isAlive); assertFalse(published)
            assertTrue(worker.reaping.await(2, TimeUnit.SECONDS))
            assertSame(Retirement.Incomplete, generation.retire(10)); assertClosed()
        } finally { publish.countDown(); exit.countDown() }
        assertSame(Retirement.Confirmed, generation.retire(2000))
        assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
    }

    @Test fun completionRequiresExactNativeHandleAndWorkerOnce() {
        val worker = Fake(); val sibling = Fake(); val host = Fake()
        val handle = generation.start(worker)
        generation.start(sibling)
        assertFalse(Serializable::class.java.isInstance(handle))
        val other = WorkerGeneration { now }
        val hostHandle = other.start(host)
        assertSame(WorkerCompletion.Rejected, generation.complete(handle, sibling))
        assertSame(WorkerCompletion.Rejected, generation.complete(handle, host))
        assertSame(WorkerCompletion.Rejected, other.complete(handle, worker))
        assertSame(WorkerCompletion.Rejected, generation.complete(hostHandle, host))
        assertEquals(0, worker.waits.get()); assertEquals(0, host.waits.get())
        assertSame(WorkerCompletion.Reaped, generation.complete(handle, worker))
        assertEquals(WorkerGeneration.State.ACCEPTING, generation.state)
        assertSame(WorkerCompletion.Rejected, generation.complete(handle, worker))
        assertSame(Retirement.Confirmed, generation.retire(2000))
        assertSame(WorkerCompletion.Rejected, other.complete(handle, worker))
        assertEquals(1, worker.waits.get()); assertEquals(0, worker.stops.get())
        assertEquals(1, sibling.stops.get()); assertEquals(1, sibling.waits.get())
        assertEquals(0, host.stops.get()); assertEquals(0, host.waits.get())
        assertEquals(WorkerGeneration.State.ACCEPTING, other.state)
        assertSame(WorkerCompletion.Reaped, other.complete(hostHandle, host))
        assertSame(Retirement.Confirmed, other.retire(2000))
    }

    @Test fun duplicateLaunchReceiptCannotTransferOwnership() {
        val worker = Fake()
        generation.start(worker)
        val other = WorkerGeneration { now }
        assertNull(other.launch { worker }); assertSame(Retirement.Uncertain, other.retire(2000))
        assertEquals(WorkerGeneration.State.UNCERTAIN, other.state)
        assertEquals(0, worker.stops.get()); assertEquals(0, worker.waits.get())
        assertSame(Retirement.Confirmed, generation.retire(2000)); assertEquals(1, worker.stops.get())
    }

    @Test(timeout = 10000) fun concurrentReapAndStopMustBothFinishWithoutHoldingTheMonitor() {
        val releaseStop = CountDownLatch(1); val exit = CountDownLatch(1)
        val worker = Fake().apply {
            onStop = { releaseStop.await() }
            onExit = { exit.await(); WorkerExit(true, true, true) }
        }
        val handle = generation.start(worker)
        var completed: WorkerCompletion? = null
        val caller = thread(isDaemon = true) { completed = generation.complete(handle, worker) }
        try {
            assertTrue(worker.reaping.await(2, TimeUnit.SECONDS))
            assertSame(WorkerCompletion.Rejected, generation.complete(handle, worker))
            assertSame(Retirement.Incomplete, generation.retire(10)); assertClosed()
            assertTrue(worker.stopping.await(2, TimeUnit.SECONDS))
            exit.countDown(); caller.join(2000); assertSame(WorkerCompletion.Reaped, completed)
            assertSame(Retirement.Incomplete, generation.retire(10)); assertClosed()
        } finally { releaseStop.countDown(); exit.countDown() }
        assertSame(Retirement.Confirmed, generation.retire(2000))
        assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
    }

    @Test fun elapsedCallerDeadlineDoesNotReleaseOrRestartCleanup() {
        val worker = Fake().apply { onExit = { now = 2100L; WorkerExit(true, true, true) } }
        generation.start(worker)
        assertSame(Retirement.Incomplete, generation.retire(2000)); assertClosed()
        assertSame(Retirement.Confirmed, generation.retire(2000)); assertEquals(1, worker.waits.get())
    }

    @Test fun failedEnrollmentMustNotConfirmAnUnreapedLaunch() {
        // Fault the actual collection write, including a failure after partial insertion.
        for (inserted in listOf(false, true)) {
            val owner = WorkerGeneration { now }
            val worker = Fake()
            val field = WorkerGeneration::class.java.getDeclaredField("active")
            field.isAccessible = true
            field.set(owner, object : LinkedHashSet<Any>() {
                override fun add(element: Any): Boolean {
                    if (inserted) super.add(element)
                    throw OutOfMemoryError("enroll")
                }
            })
            var spawned = false
            assertNull(owner.launch { spawned = true; worker })
            assertSame(Retirement.Uncertain, owner.retire(1000)); assertClosed(owner)
            assertFalse(spawned)
        }
    }

    @Test(timeout = 5000) fun failedStopThreadConstructionCannotStrandTheDrainOrItsSiblings() {
        val first = Fake(); val second = Fake()
        generation.start(first); generation.start(second)
        val failures = AtomicInteger()
        val fault = object : InheritableThreadLocal<String>() {
            override fun childValue(parentValue: String): String {
                if (failures.getAndIncrement() == 0) throw Error("thread construction")
                return parentValue
            }
        }
        fault.set("inject")
        try { generation.beginRetirement() } finally { fault.remove() }
        assertSame(Retirement.Uncertain, generation.retire(1000)); assertClosed()
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
        assertEquals(1, first.stops.get()); assertEquals(1, first.waits.get())
        assertEquals(1, second.stops.get()); assertEquals(1, second.waits.get())
        assertSame(Retirement.Uncertain, generation.retire(1000))
    }

    @Test(timeout = 5000) fun permanentStopThreadFailureIsTerminalNotAnUnscheduledWait() {
        generation.start(Fake()); generation.start(Fake())
        val fault = object : InheritableThreadLocal<String>() {
            override fun childValue(parentValue: String): String = throw Error("no threads")
        }
        fault.set("inject")
        try { generation.beginRetirement() } finally { fault.remove() }
        assertSame(Retirement.Uncertain, generation.retire(1000)); assertClosed()
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
    }

    @Test(timeout = 5000) fun spawnErrorReleasesReservationAndEndsUncertain() {
        assertNull(generation.launch { throw Error("spawn failed") })
        assertSame(Retirement.Uncertain, generation.retire(30000)); assertClosed()
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
    }

    @Test(timeout = 5000) fun stopErrorStillReapsAndEndsUncertain() {
        val worker = Fake().apply { onStop = { throw Error("stop failed") } }
        generation.start(worker)
        assertSame(Retirement.Uncertain, generation.retire(30000)); assertClosed()
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
        assertEquals(1, worker.waits.get())
    }

    @Test(timeout = 5000) fun waitErrorReleasesReaperAndEndsUncertain() {
        val worker = Fake().apply { onExit = { throw Error("wait failed") } }
        generation.start(worker)
        assertSame(Retirement.Uncertain, generation.retire(30000)); assertClosed()
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
        assertEquals(1, worker.waits.get())
    }

    @Test fun lostLaunchOutcomeClosesAdmissionAndStillDrainsKnownWorkers() {
        for (spawn in listOf<() -> OwnedWorker?>({ null }, { error("lost reply") })) {
            val owner = WorkerGeneration { now }
            val worker = Fake(); owner.start(worker)
            assertNull(owner.launch(spawn)); assertClosed(owner)
            assertSame(Retirement.Uncertain, owner.retire(2000)); assertEquals(1, worker.stops.get())
            assertEquals(WorkerGeneration.State.UNCERTAIN, owner.state)
            assertSame(Retirement.Uncertain, owner.retire(2000)); assertClosed(owner)
        }
    }

    @Test fun processWithoutVerifiedLaunchReceiptIsCleanedUpButNeverAdmitted() {
        val worker = Fake(verified = false)
        assertNull(generation.launch { worker }); assertClosed()
        assertSame(Retirement.Uncertain, generation.retire(2000))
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
            assertSame(Retirement.Uncertain, owner.retire(2000)); assertClosed(owner)
            assertEquals(WorkerGeneration.State.UNCERTAIN, owner.state)
            assertSame(Retirement.Uncertain, owner.retire(2000))
            assertEquals(1, worker.stops.get()); assertEquals(1, worker.waits.get())
            assertEquals(1, sibling.stops.get()); assertEquals(1, sibling.waits.get())
        }
    }

    @Test fun unconfirmedNaturalExitCannotBeCorrectedByAnotherCompletion() {
        val worker = Fake().apply { onExit = { WorkerExit(true, false, true) } }
        val handle = generation.start(worker)
        assertSame(WorkerCompletion.Uncertain, generation.complete(handle, worker)); assertClosed()
        worker.onExit = { WorkerExit(true, true, true) }
        assertSame(WorkerCompletion.Rejected, generation.complete(handle, worker))
        assertSame(Retirement.Uncertain, generation.retire(2000))
        assertEquals(WorkerGeneration.State.UNCERTAIN, generation.state)
    }
}
