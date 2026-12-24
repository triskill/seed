package cz.trety.seed.bridge

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BoundedIpcTest {
    private class Pipe : NativeCall {
        val closes = AtomicInteger()
        override fun close() { closes.incrementAndGet() }
        override fun finishInput() = Unit
        override fun read(buffer: ByteArray, start: Int, length: Int) = -1
        override fun write(buffer: ByteArray, start: Int, length: Int) = length
    }

    @Test fun stalledBinderDoesNotRetainPeerOrDeliverLatePipes() {
        val ipc = BoundedIpc()
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val pipe = Pipe()
        try {
            assertNull(ipc.submit(100) {
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                pipe
            })
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            ipc.close()
            assertFalse(ipc.awaitStopped(10))
            assertNull(ipc.submit(10) { fail("retired IPC dispatched"); pipe })
        } finally { release.countDown(); ipc.close() }
        assertTrue(ipc.awaitStopped(1000))
        assertEquals(1, pipe.closes.get())
    }

    @Test fun deliveredPipesRemainWorkerOwnedAndSaturatedCancelNeverQueues() {
        val ipc = BoundedIpc()
        val release = CountDownLatch(1)
        val entered = CountDownLatch(2)
        val queued = AtomicInteger()
        try {
            val pipe = Pipe()
            assertSame(pipe, ipc.submit(1000) { pipe })
            assertEquals(0, pipe.closes.get())
            pipe.close()
            // Use a fresh executor so the previous handoff cannot race worker idling.
            ipc.close(); assertTrue(ipc.awaitStopped(1000))
            val blocked = BoundedIpc()
            try {
                repeat(2) { blocked.cancel { entered.countDown(); release.await(3, TimeUnit.SECONDS) } }
                assertTrue(entered.await(1, TimeUnit.SECONDS))
                blocked.cancel { queued.incrementAndGet() }
                assertNull(blocked.submit(100) { queued.incrementAndGet(); Pipe() })
            } finally { release.countDown(); blocked.close() }
            assertTrue(blocked.awaitStopped(1000))
            assertEquals(0, queued.get())
        } finally { release.countDown(); ipc.close() }
    }
}
