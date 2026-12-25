package cz.trety.seed.bridge

import cz.trety.seed.ipc.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class CompanionSessionOwnerTest {
    private fun approval(version: Int = Limits.VERSION, session: String = "session", tokens: Int = 10) =
        SessionApproval(version, session, "native-grant", "vendor/model", 100, tokens, 200L)

    private inner class Fake : SessionBackend, OwnedSocket {
        override val directory = File("runtime")
        var abandoned = false
        override fun abandon() { abandoned = true }
        override fun destroy() = true
        override val uid = 42
        @Volatile override var alive = true
        @Volatile override var listening = true
        @Volatile var now = 100L
        override fun elapsed() = now
        override val file = File("socket")
        var result = IpcResult(Status.OK, "session", uid)
        var metadata: SessionApproval? = approval()
        var opens = 0
        var binds = 0
        var onOpen = {}
        var onRead = {}
        var onBind = {}
        var onRetire = { true }
        var cleanupFailed = false
        val retired = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val terminated = CountDownLatch(1)
        override fun open(): IpcResult { opens++; onOpen(); return result }
        override fun read(id: String): SessionApproval? { assertEquals("session", id); onRead(); return metadata }
        override fun bind(id: String, model: ApprovedModel, expires: Long): OwnedSocket {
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
        assertEquals(file, owner.start(2000, previousWorkersStopped = true)); assertTrue(owner.stop(2000))
        assertTrue(owner.destroy()); assertNull(owner.start(2000, previousWorkersStopped = true))
    }

    @Test fun lossOrExpiryAutomaticallyRetires() {
        for (loss in listOf<Fake.() -> Unit>({ alive = false }, { listening = false }, { now = 200 })) with(Fake()) {
            assertEquals(file, owner.start(2000)); loss(); assertTrue(retired.await(2, TimeUnit.SECONDS))
            assertEquals(0L, closed.count); terminated.countDown(); assertTrue(owner.stop(2000))
        }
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
        assertNull(owner.start(2000, previousWorkersStopped = true))
        assertFalse(owner.destroy())
    }

    @Test fun unknownBindCleanupCannotBeTreatedAsStopped() = with(Fake()) {
        onBind = { throw java.io.IOException("failed after bind and unlink failed") }
        assertNull(owner.start(2000))
        assertFalse(owner.stop(2000))
        assertEquals(0L, retired.count)
        assertNull(owner.start(2000, previousWorkersStopped = true))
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
