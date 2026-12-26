package cz.trety.seed.bridge

import cz.trety.seed.ipc.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class CompanionSessionOwnerTest {
    private fun approval(version: Int = Limits.VERSION, session: String = "session", tokens: Int = 10) =
        SessionApproval(version, session, "native-grant", "vendor/model", 100, tokens, 200L)

    private class Worker : OwnedWorker(true) {
        val stopping = CountDownLatch(1)
        val waiting = CountDownLatch(1)
        val exit = CountDownLatch(1)
        val waits = AtomicInteger()
        var onStop = {}
        var resolved = true
        override fun stop() { stopping.countDown(); onStop() }
        override fun awaitExit(): WorkerExit {
            waits.incrementAndGet(); waiting.countDown(); exit.await()
            return WorkerExit(true, resolved, true)
        }
    }

    private inner class Fake : SessionBackend, OwnedSocket {
        override val directory = File("runtime")
        var abandoned = false
        override fun abandon() { abandoned = true }
        override fun destroy() = true
        override val uid = 42
        @Volatile override var alive = true
        @Volatile override var authorized = true
        @Volatile var onListening = {}
        @Volatile override var listening = true
            get() { onListening(); return field }
        @Volatile var now = 100L
        override fun elapsed() = now
        override val file = File("socket")
        var result = IpcResult(Status.OK, "session", uid)
        var metadata: SessionApproval? = approval()
        @Volatile var opens = 0
        val workers get() = checkNotNull(owner.workers)
        var binds = 0
        var onOpen = {}
        var onRead = {}
        var onBind = {}
        lateinit var serving: () -> Boolean
        var onRetire = { true }
        var cleanupFailed = false
        val retired = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val terminated = CountDownLatch(1)
        override fun open(): IpcResult { opens++; onOpen(); return result }
        override fun read(id: String): SessionApproval? { assertEquals("session", id); onRead(); return metadata }
        override fun bind(id: String, model: ApprovedModel, expires: Long, serving: () -> Boolean): OwnedSocket {
            this.serving = serving
            assertEquals("session", id); assertEquals("native-grant", model.grant); assertEquals(200L, expires)
            binds++; onBind(); return this
        }
        override fun retire(id: String): Boolean { assertEquals("session", id); retired.countDown(); return onRetire() }
        override fun close() { closed.countDown() }
        override fun awaitStopped(): Boolean {
            check(!cleanupFailed)
            return terminated.await(50, TimeUnit.MILLISECONDS)
        }
        val owner = CompanionSessionOwner(this)
    }

    @Test fun failedGenerationAllocationCannotAdvanceTheAttemptGate() = with(Fake()) {
        var fail = true
        val owner = CompanionSessionOwner(this, newLatch = {
            if (fail) { fail = false; throw OutOfMemoryError("generation allocation") }
            CountDownLatch(1)
        })
        val first = runCatching { owner.start(2000) }
        assertFalse(fail); assertEquals(0, opens); assertFalse(abandoned)
        assertNull(owner.replace(2000)); assertEquals(0, opens)
        assertNull(first.getOrThrow()); assertNull(owner.workers)
        terminated.countDown(); assertEquals(file, owner.start(2000)); assertEquals(1, opens)
        assertTrue(owner.stop(2000))
    }

    @Test(timeout = 5000) fun sessionThreadConstructionFailureFinishesWithoutOpeningOrHanging() = with(Fake()) {
        val fault = object : InheritableThreadLocal<String>() {
            override fun childValue(parentValue: String): String = throw Error("session thread construction")
        }
        fault.set("inject")
        val start = try { runCatching { owner.start(2000) } } finally { fault.remove() }
        assertFalse(owner.stop(30000)); assertTrue(abandoned)
        assertNull(start.getOrThrow()); assertNull(owner.workers)
        assertNull(owner.replace(2000)); assertFalse(owner.detach()); assertFalse(owner.destroy())
        assertEquals(0, opens); assertEquals(0, binds)
    }

    @Test fun replacementIsNotAnInitialStartAndFailedStartsStillNeedExplicitRetirement() = with(Fake()) {
        assertNull(owner.replace(2000)); assertEquals(0, opens)
        metadata = null
        assertNull(owner.start(2000)); assertEquals(1, opens)
        assertNull(owner.replace(2000)); assertEquals(1, opens)
        assertTrue(owner.stop(2000)); assertNull(owner.start(2000)); assertEquals(1, opens)
        metadata = approval(); terminated.countDown()
        assertEquals(file, owner.replace(2000)); assertEquals(2, opens)
        assertTrue(owner.stop(2000))
    }

    @Test fun unknownFailedStartNeverAuthorizesReplacement() = with(Fake()) {
        onOpen = { error("unknown open outcome") }
        assertNull(owner.start(2000)); assertFalse(owner.stop(2000))
        assertNull(owner.replace(2000)); assertEquals(1, opens); assertTrue(abandoned)
    }

    @Test fun failedInitialOpenWithLostReplyPinsBindingEvenAfterBackendRecovers() = with(Fake()) {
        onOpen = { error("reply lost after open") }
        assertNull(owner.start(2000)); assertFalse(owner.stop(2000)); assertTrue(abandoned)
        onOpen = {}; terminated.countDown()
        repeat(3) {
            assertFalse(owner.stop(2000)); assertNull(owner.start(2000)); assertNull(owner.replace(2000))
        }
        assertFalse(owner.detach()); assertFalse(owner.destroy()); assertEquals(1, opens)
    }

    @Test(timeout = 10000) fun detachObservesSuccessfulCleanupBeyondTheInitialCallerWait() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val worker = Worker()
        assertNotNull(workers.launch { worker })
        val returned = CountDownLatch(1)
        var confirmed = false
        val caller = thread(isDaemon = true) {
            confirmed = owner.detach()
            returned.countDown()
        }
        try {
            assertTrue(worker.waiting.await(2, TimeUnit.SECONDS)); assertFalse(serving())
            assertFalse(owner.stop(20)); assertNull(owner.replace(2000))
            assertFalse("detach discarded a still-pending result", returned.await(2200, TimeUnit.MILLISECONDS))
        } finally { worker.exit.countDown() }
        caller.join(2000); assertFalse(caller.isAlive); assertTrue(confirmed)
        assertEquals(1, worker.waits.get()); assertFalse(abandoned)
        assertNull(owner.start(2000)); assertNull(owner.replace(2000)); assertEquals(1, opens)
        assertTrue(owner.destroy())
    }

    @Test(timeout = 10000) fun detachUsesFullThirtySecondBudgetAndNeverReopensOnTimeout() = with(Fake()) {
        // Observe the actual requested deadline without making every test run wait 30s.
        val requested = AtomicReference<Long>()
        val owner = CompanionSessionOwner(this) { latch, millis ->
            requested.set(millis)
            latch.await(minOf(millis, 2000L), TimeUnit.MILLISECONDS)
        }
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val worker = Worker()
        assertNotNull(checkNotNull(owner.workers).launch { worker })
        val result = AtomicReference<Boolean>()
        val caller = thread(isDaemon = true) { result.set(owner.detach()) }
        try {
            assertTrue(worker.waiting.await(2, TimeUnit.SECONDS)); assertFalse(serving())
            caller.join(4000); assertFalse("detach stuck on worker", caller.isAlive)
            assertEquals(30000L, requested.get())
            assertEquals(false, result.get()); assertFalse(owner.stop(20)); assertFalse(owner.destroy())
            assertNull(owner.replace(2000)); assertEquals(1, opens)
        } finally { worker.exit.countDown() }
        assertTrue(owner.stop(2000)); assertEquals(1, worker.waits.get())
        assertNull(owner.start(2000)); assertNull(owner.replace(2000)); assertEquals(1, opens)
    }

    @Test(timeout = 10000) fun workerDrainClosesAdmissionBeforeBrokerRetirementFinishes() = with(Fake()) {
        val release = CountDownLatch(1); val entered = CountDownLatch(1)
        var servingAtRetire = true
        onRetire = { servingAtRetire = serving(); entered.countDown(); release.await(); true }
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val attempt = workers
        val worker = Worker().apply { resolved = false; exit.countDown() }
        val handle = checkNotNull(attempt.launch { worker })
        try {
            assertSame(WorkerCompletion.Uncertain, attempt.complete(handle, worker))
            assertFalse(serving()); assertNull(owner.workers)
            assertTrue(entered.await(2, TimeUnit.SECONDS)); assertFalse(servingAtRetire)
            assertNull(owner.replace(2000)); assertEquals(1, opens)
        } finally { release.countDown() }
        assertFalse(owner.stop(2000)); assertTrue(abandoned)
    }

    @Test(timeout = 10000) fun brokerRetirementDoesNotReleaseBlockedWorkerOrAdmitAnotherLaunch() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val attempt = workers
        val worker = Worker()
        var admittedAtStop = true
        worker.onStop = { admittedAtStop = serving() }
        assertNotNull(attempt.launch { worker })
        try {
            assertFalse(owner.stop(20)); assertTrue(retired.await(2, TimeUnit.SECONDS))
            assertTrue(worker.waiting.await(2, TimeUnit.SECONDS)); assertFalse(admittedAtStop)
            assertFalse(serving()); assertFalse(owner.destroy())
            var spawned = false
            assertNull(attempt.launch { spawned = true; null }); assertFalse(spawned)
            repeat(3) { assertNull(owner.replace(2000)) }; assertEquals(1, opens)
        } finally { worker.exit.countDown() }
        assertTrue(owner.stop(2000)); assertEquals(1, worker.waits.get()); assertEquals(1, opens)
        assertEquals(file, owner.replace(2000)); assertEquals(2, opens); assertTrue(owner.stop(2000))
    }

    @Test(timeout = 10000) fun blockedBrokerDoesNotDelayWorkerStopOrAllowReplacement() = with(Fake()) {
        val release = CountDownLatch(1)
        onRetire = { release.await(); true }
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val worker = Worker().apply { exit.countDown() }
        assertNotNull(workers.launch { worker })
        try {
            assertFalse(owner.stop(20)); assertTrue(retired.await(2, TimeUnit.SECONDS))
            assertFalse(serving()); assertEquals(0L, closed.count)
            assertTrue(worker.waiting.await(2, TimeUnit.SECONDS)); assertEquals(0L, worker.stopping.count)
            assertNull(owner.replace(2000)); assertEquals(1, opens)
        } finally { release.countDown() }
        assertTrue(owner.stop(2000)); assertEquals(1, opens)
        assertEquals(file, owner.replace(2000)); assertTrue(owner.stop(2000)); assertEquals(2, opens)
    }

    @Test fun lateCompletionAndLaunchFromPreviousAttemptCannotAffectReplacement() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val previous = workers
        val first = Worker().apply { exit.countDown() }
        val old = checkNotNull(previous.launch { first })
        assertSame(WorkerCompletion.Reaped, previous.complete(old, first))
        assertTrue(owner.stop(2000)); assertEquals(1, opens)
        assertEquals(file, owner.replace(2000)); assertEquals(2, opens)
        val current = workers
        val second = Worker()
        try {
            assertNotNull(current.launch { second })
            assertSame(WorkerCompletion.Rejected, previous.complete(old, first))
            assertSame(WorkerCompletion.Rejected, current.complete(old, first))
            var spawned = false
            assertNull(previous.launch { spawned = true; null }); assertFalse(spawned)
            assertTrue(serving()); assertFalse(owner.stop(20)); assertNull(owner.replace(2000))
            assertEquals(2, opens)
        } finally { second.exit.countDown() }
        assertTrue(owner.stop(2000)); assertEquals(1, second.waits.get())
    }

    @Test(timeout = 10000) fun bindingDeathDuringLaunchOwnsLateProcessUntilTerminalDetach() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val attempt = workers
        val worker = Worker()
        val spawning = CountDownLatch(1); val publish = CountDownLatch(1)
        var published = true
        val launcher = thread(isDaemon = true) {
            published = attempt.launch { spawning.countDown(); publish.await(); worker } != null
        }
        val detached = CountDownLatch(1)
        try {
            assertTrue(spawning.await(2, TimeUnit.SECONDS))
            authorized = false; alive = false; assertFalse(serving())
            thread(isDaemon = true) { if (owner.detach()) detached.countDown() }
            assertTrue(retired.await(2, TimeUnit.SECONDS)); assertEquals(0L, closed.count)
            assertFalse(detached.await(20, TimeUnit.MILLISECONDS)); assertFalse(owner.stop(20))
            publish.countDown(); launcher.join(2000); assertFalse(published)
            assertTrue(worker.waiting.await(2, TimeUnit.SECONDS)); assertEquals(1L, detached.count)
            assertNull(owner.replace(2000)); assertEquals(1, opens); assertFalse(owner.destroy())
        } finally { publish.countDown(); worker.exit.countDown() }
        assertTrue(detached.await(2, TimeUnit.SECONDS)); assertEquals(1, worker.waits.get())
        authorized = true; alive = true
        assertNull(owner.start(2000)); assertNull(owner.replace(2000)); assertEquals(1, opens)
        assertTrue(owner.destroy())
    }

    @Test(timeout = 10000) fun cancellationDuringFinalHealthCheckCannotPublishOldHandle() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val attempt = workers
        val worker = Worker().apply { exit.countDown() }
        val checking = CountDownLatch(1); val release = CountDownLatch(1)
        var published = true
        val caller = thread(isDaemon = true) {
            published = attempt.launch {
                val launcher = Thread.currentThread()
                onListening = { if (Thread.currentThread() === launcher) { checking.countDown(); release.await() } }
                worker
            } != null
        }
        try {
            assertTrue(checking.await(2, TimeUnit.SECONDS))
            assertTrue(owner.stop(2000)); assertEquals(1, worker.waits.get())
            assertEquals(file, owner.replace(2000)); assertEquals(2, opens)
        } finally { release.countDown() }
        caller.join(2000); assertFalse(published); assertTrue(serving()); assertTrue(owner.stop(2000))
    }

    @Test fun lossBeforeLaunchReturnsCannotPublishWhileAwaitingDetach() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val worker = Worker().apply { exit.countDown() }
        assertNull(workers.launch { authorized = false; worker })
        assertFalse(serving()); assertTrue(owner.stop(2000)); assertEquals(1, worker.waits.get())
        assertNull(owner.replace(2000)); assertEquals(1, opens)
    }

    @Test fun failedSignalWithBlockedWaitNeverAllowsReplacement() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val worker = Worker().apply { onStop = { error("unknown signal outcome") } }
        assertNotNull(workers.launch { worker })
        try {
            assertFalse(owner.stop(20)); assertTrue(worker.waiting.await(2, TimeUnit.SECONDS))
            assertFalse(owner.stop(20)); assertNull(owner.replace(2000)); assertEquals(1, opens)
        } finally { worker.exit.countDown() }
        assertFalse(owner.stop(2000)); assertTrue(abandoned)
        assertNull(owner.replace(2000)); assertEquals(1, opens)
    }

    @Test fun uncertainWorkerExitPinsOwnerDespiteCleanBrokerAndSocket() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        val worker = Worker().apply { resolved = false; exit.countDown() }
        assertNotNull(workers.launch { worker })
        assertFalse(owner.stop(2000)); assertTrue(abandoned); assertEquals(0L, retired.count)
        assertNull(owner.replace(2000)); assertEquals(1, opens)
        assertFalse(owner.detach()); assertFalse(owner.destroy())
    }

    @Test fun lostWorkerLaunchRevokesAdmissionWithoutRenewingGrant() = with(Fake()) {
        terminated.countDown(); assertEquals(file, owner.start(2000))
        assertNull(workers.launch { null }); assertFalse(serving())
        assertTrue(retired.await(2, TimeUnit.SECONDS)); assertFalse(owner.stop(2000))
        assertNull(owner.replace(2000)); assertTrue(abandoned); assertEquals(1, opens)
    }

    // Fixed, fork-free host children. Neither a shell nor an inherited provider environment.
    private class FixedChild : java.io.Closeable {
        lateinit var process: Process
        fun start(): Process {
            check(!::process.isInitialized)
            process = ProcessBuilder("/bin/cat").apply { environment().clear() }.start()
            echo()
            return process
        }
        fun echo() {
            process.outputStream.write(42); process.outputStream.flush()
            assertEquals(42, process.inputStream.read()); assertTrue(process.isAlive)
        }
        override fun close() {
            if (!::process.isInitialized) return
            if (process.isAlive) {
                process.destroyForcibly()
                check(process.waitFor(2, TimeUnit.SECONDS) && !process.isAlive)
            }
            process.inputStream.close(); process.errorStream.close(); process.outputStream.close()
        }
    }

    @Test(timeout = 10000) fun blockedHostChildIsReapedOnceAndUnrelatedHostingStillResponds() = with(Fake()) {
        FixedChild().use { host -> FixedChild().use { managed ->
            host.start()
            val release = CountDownLatch(1); val stopping = CountDownLatch(1)
            val signalled = AtomicReference<Process>()
            val waits = AtomicInteger()
            fun worker(child: Process) = object : OwnedWorker(child.isAlive) {
                override fun stop() {
                    stopping.countDown(); release.await()
                    check(signalled.compareAndSet(null, child)); child.destroy()
                }
                override fun awaitExit(): WorkerExit {
                    waits.incrementAndGet()
                    val reaped = child.waitFor(2, TimeUnit.SECONDS) && !child.isAlive
                    // Single cat process, synchronous echo, no descendants or drain threads.
                    return WorkerExit(reaped, childrenResolved = true, drainsJoined = true)
                }
            }
            terminated.countDown(); assertEquals(file, owner.start(2000))
            try {
                assertNotNull(workers.launch { worker(managed.start()) })
                assertFalse(owner.stop(20)); assertTrue(stopping.await(2, TimeUnit.SECONDS))
                assertTrue(managed.process.isAlive); host.echo(); assertNull(owner.replace(2000)); assertEquals(1, opens)
            } finally { release.countDown() }
            assertTrue(owner.stop(3000)); assertSame(managed.process, signalled.get()); assertNotSame(host.process, signalled.get())
            assertEquals(1, waits.get()); assertFalse(managed.process.isAlive); managed.process.exitValue(); host.echo()
            assertEquals(file, owner.replace(2000)); assertTrue(owner.stop(2000)); host.echo()
        } }
    }

    @Test fun fixedChildFixtureReapsEvenOnAssertionFailure() {
        val child = FixedChild()
        val failure = AssertionError("fixture failure")
        assertSame(failure, assertThrows(AssertionError::class.java) { child.use { it.start(); throw failure } })
        assertFalse(child.process.isAlive)
    }

    @Test fun deniesInvalidIdentityOrApprovalBeforeBinding() {
        for (change in listOf<Fake.() -> Unit>(
            { result = IpcResult(Status.OK, "session", 99) }, { metadata = null },
            { metadata = approval(version = -1) }, { metadata = approval(session = "wrong") },
            { metadata = approval(tokens = 101) }, { now = 200 }
        )) with(Fake()) {
            change(); assertNull(owner.start(2000)); assertTrue(owner.stop(2000))
            assertEquals(0, binds); assertEquals(0L, retired.count)
        }
    }

    @Test fun blockedOpenCannotQueueOrPublishAfterTimeout() = with(Fake()) {
        val release = CountDownLatch(1)
        onOpen = { release.await() }
        assertNull(owner.start(100)); repeat(10) { assertNull(owner.start(1000)) }
        assertFalse(owner.stop(20)); release.countDown(); assertTrue(owner.stop(2000))
        assertEquals(1, opens); assertEquals(0, binds); assertEquals(0L, retired.count)
    }

    @Test fun stopDuringLookupRejectsLateApproval() = with(Fake()) {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        onRead = { entered.countDown(); release.await() }
        var published: File? = file
        val caller = thread { published = owner.start(3000) }
        assertTrue(entered.await(2, TimeUnit.SECONDS)); assertFalse(owner.stop(10))
        release.countDown(); caller.join(2000); assertNull(published); assertTrue(owner.stop(2000)); assertEquals(0, binds)
    }

    @Test fun waitsForRemoteAndActualTerminationBeforeReplacement() = with(Fake()) {
        val release = CountDownLatch(1); onRetire = { release.await(); true }
        assertEquals(file, owner.start(2000)); assertNull(owner.start(100))
        assertFalse(owner.stop(20)); assertTrue(retired.await(2, TimeUnit.SECONDS)); assertEquals(0L, closed.count)
        release.countDown(); assertFalse(owner.stop(20)); assertNull(owner.start(100))
        assertFalse(owner.destroy())
        terminated.countDown(); assertTrue(owner.stop(2000)); assertNull(owner.start(2000))
        assertEquals(directory, owner.directory)
        assertEquals(file, owner.replace(2000)); assertTrue(owner.stop(2000))
        assertTrue(owner.destroy()); assertNull(owner.replace(2000))
    }

    @Test fun lossOrExpiryAutomaticallyRetires() {
        for (loss in listOf<Fake.() -> Unit>({ alive = false }, { listening = false }, { now = 200 })) with(Fake()) {
            assertEquals(file, owner.start(2000)); loss(); assertTrue(retired.await(2, TimeUnit.SECONDS))
            assertEquals(0L, closed.count); terminated.countDown(); assertTrue(owner.stop(2000))
        }
    }

    @Test fun listenerMayOnlyServeAfterPublicationAndBeforeCancellation() = with(Fake()) {
        var servedDuringBind = false
        var launcherDuringBind: SessionWorkers? = null
        onBind = { servedDuringBind = serving(); launcherDuringBind = owner.workers }
        assertEquals(file, owner.start(2000)); assertFalse(servedDuringBind); assertTrue(serving())
        assertNull(launcherDuringBind); assertNotNull(owner.workers)
        assertFalse(owner.stop(20)); assertFalse(serving()); assertNull(owner.workers)
        terminated.countDown(); assertTrue(owner.stop(2000))
    }

    @Test fun timedOutOrCancelledBindNeverServesEvenBeforeCleanup() {
        for (cancel in listOf(false, true)) with(Fake()) {
            val pending = CountDownLatch(1); val release = CountDownLatch(1)
            var admitted = true
            onBind = {
                pending.countDown(); release.await()
                if (!cancel) now = 2100
                admitted = serving()
            }
            var path: File? = file
            val starter = thread { path = owner.start(2000) }
            assertTrue(pending.await(2, TimeUnit.SECONDS))
            if (cancel) assertFalse(owner.stop(20))
            terminated.countDown(); release.countDown(); starter.join(2000)
            assertNull(path); assertTrue(owner.stop(2000)); assertFalse(admitted); assertFalse(serving())
        }
    }

    @Test fun detachBlocksNewSessionsEvenAfterCleanRetirement() = with(Fake()) {
        assertEquals(file, owner.start(2000))
        val drained = CountDownLatch(1)
        thread { if (owner.detach()) drained.countDown() }
        assertTrue(retired.await(2, TimeUnit.SECONDS)); assertFalse(owner.destroy())
        assertFalse(drained.await(30, TimeUnit.MILLISECONDS)); terminated.countDown()
        assertTrue(drained.await(2, TimeUnit.SECONDS))
        assertNull(owner.replace(2000))
        assertEquals(1, opens); assertTrue(owner.destroy())
    }

    @Test fun bindingLossIsNotProofOfBrokerDeath() = with(Fake()) {
        onRetire = { false }; terminated.countDown()
        assertEquals(file, owner.start(2000)); authorized = false
        assertTrue(retired.await(2, TimeUnit.SECONDS))
        assertFalse(owner.stop(2000)); assertTrue(abandoned)
        authorized = true; assertNull(owner.replace(2000)); assertEquals(1, opens)
    }

    @Test fun disconnectedOwnerCannotOpenOrRenew() = with(Fake()) {
        authorized = false
        assertNull(owner.start(2000)); assertTrue(owner.stop(2000))
        assertEquals(0, opens); assertTrue(owner.destroy())
    }

    @Test fun lostOpenReplyCannotBeAssumedClean() = with(Fake()) {
        onOpen = { error("lost reply") }
        assertNull(owner.start(2000)); assertFalse(owner.stop(2000)); assertNull(owner.start(2000))
        assertEquals(1, opens); assertEquals(0, binds)
    }

    @Test fun elapsedStartupDeadlineRejectsLateLookupOrBindBeforeGrantExpiry() {
        for (lateRead in listOf(true, false)) with(Fake()) {
            if (lateRead) onRead = { now = 150L } else onBind = { now = 150L }
            terminated.countDown()
            assertNull(owner.start(50))
            assertTrue(owner.stop(2000))
            assertEquals(if (lateRead) 0 else 1, binds)
            assertEquals(0L, retired.count)
        }
    }

    @Test fun permanentListenerCleanupFailurePinsOwner() = with(Fake()) {
        cleanupFailed = true
        assertEquals(file, owner.start(2000))
        assertFalse(owner.stop(2000)); assertEquals(0L, retired.count)
        assertTrue(abandoned)
        assertNull(owner.replace(2000))
        assertFalse(owner.destroy())
    }

    @Test fun errorAfterListenerCreationCannotCertifyAnUnaccountedSocket() = with(Fake()) {
        listening = false
        onBind = { listening = true; throw OutOfMemoryError("listener created before bind returned") }
        assertNull(owner.start(2000)); assertTrue(listening); assertFalse(serving())
        assertFalse(owner.stop(2000)); assertTrue(abandoned)
        assertEquals(0L, retired.count); assertEquals(1L, closed.count)
        assertNull(owner.replace(2000)); assertEquals(1, opens); assertFalse(owner.destroy())
    }

    @Test fun unknownBindCleanupCannotBeTreatedAsStopped() = with(Fake()) {
        onBind = { throw java.io.IOException("failed after bind and unlink failed") }
        assertNull(owner.start(2000))
        assertFalse(owner.stop(2000))
        assertEquals(0L, retired.count)
        assertNull(owner.replace(2000))
        assertFalse(owner.destroy())
        assertEquals(1, opens)
    }

    @Test fun bindFailureRetiresKnownSession() = with(Fake()) {
        onBind = { throw CleanBindFailure() }
        assertNull(owner.start(2000)); assertTrue(owner.stop(2000)); assertEquals(0L, retired.count)
    }

    @Test fun expiryDuringBindAndUncertainCloseFailClosed() = with(Fake()) {
        onBind = { now = 200 }; onRetire = { false }; terminated.countDown()
        assertNull(owner.start(2000)); assertFalse(owner.stop(2000)); assertNull(owner.start(100)); assertEquals(1, opens)
    }
}
