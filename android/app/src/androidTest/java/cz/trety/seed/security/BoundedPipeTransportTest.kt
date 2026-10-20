package cz.trety.seed.security

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.*
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BoundedPipeTransportTest {
    @Test fun callerCannotChangeTransportOpenFileFlags() {
        val input = ParcelFileDescriptor.createPipe(); val output = ParcelFileDescriptor.createPipe()
        val senderInput = ParcelFileDescriptor.dup(input[0].fileDescriptor)
        val senderOutput = ParcelFileDescriptor.dup(output[1].fileDescriptor)
        val done = CountDownLatch(1)
        try {
            BoundedPipeTransport().use { transport ->
                val work = transport.copy(input[0], output[1], 32, 32, 1000) { done.countDown() }!!
                Os.write(input[1].fileDescriptor, byteArrayOf(7), 0, 1)
                val poll = android.system.StructPollfd().apply { fd = output[0].fileDescriptor; events = POLLIN.toShort() }
                assertTrue(Os.poll(arrayOf(poll), 2000) > 0)
                assertEquals(1, Os.read(output[0].fileDescriptor, ByteArray(1), 0, 1))
                // Binder dup shares open-file flags. A hostile sender can clear NONBLOCK on its copy.
                // Transport must reopen private descriptions, not mutate/rely on these shared flags.
                assertEquals(0, Os.fcntlInt(senderInput.fileDescriptor, F_GETFL, 0) and O_NONBLOCK)
                assertEquals(0, Os.fcntlInt(senderOutput.fileDescriptor, F_GETFL, 0) and O_NONBLOCK)
                work.cancel()
                assertTrue(done.await(3, TimeUnit.SECONDS))
            }
        } finally { senderInput.close(); senderOutput.close(); input.forEach { it.close() }; output.forEach { it.close() } }
    }
    @Test fun realBackpressureDeadlineClosesOwnedDescriptors() {
        val input = ParcelFileDescriptor.createPipe()
        val output = ParcelFileDescriptor.createPipe()
        try {
            Os.fcntlInt(output[1].fileDescriptor, F_SETFL, Os.fcntlInt(output[1].fileDescriptor, F_GETFL, 0) or O_NONBLOCK)
            var filled = 0
            while (true) {
                try { filled += Os.write(output[1].fileDescriptor, ByteArray(4096), 0, 4096) }
                catch (e: ErrnoException) { assertEquals(EAGAIN, e.errno); break }
            }
            assertTrue("actual pipe must be full", filled > 0)
            Os.write(input[1].fileDescriptor, byteArrayOf(7), 0, 1); input[1].close()
            val done = CountDownLatch(1)
            var status: Status? = null
            val start = SystemClock.elapsedRealtime()
            BoundedPipeTransport().use { transport ->
                assertNotNull(transport.copy(input[0], output[1], 1, 1, 150) { status = it; done.countDown() })
                assertTrue(done.await(3, TimeUnit.SECONDS))
            }
            assertEquals(Status.TIMEOUT, status)
            assertTrue(SystemClock.elapsedRealtime() - start < 3000)
            assertFalse(input[0].fileDescriptor.valid()); assertFalse(output[1].fileDescriptor.valid())
        } finally { input.forEach { it.close() }; output.forEach { it.close() } }
    }
    @Test fun cancellationDisconnectAndAdmissionCloseAllOwnedEnds() {
        val pipes = List(6) { ParcelFileDescriptor.createPipe() }
        try {
            val complete = CountDownLatch(3)
            val statuses = java.util.Collections.synchronizedList(mutableListOf<Status>())
            val transport = BoundedPipeTransport()
            val first = transport.copy(pipes[0][0], pipes[1][1], 32, 32, 10000) { statuses.add(it); complete.countDown() }!!
            assertNotNull(transport.copy(pipes[2][0], pipes[3][1], 32, 32, 10000) { statuses.add(it); complete.countDown() })
            assertNull(transport.copy(pipes[4][0], pipes[5][1], 32, 32, 10000) { statuses.add(it); complete.countDown() })
            first.cancel()
            transport.close() // disconnect cancels the other in-flight job
            assertTrue(complete.await(3, TimeUnit.SECONDS))
            assertEquals(2, statuses.count { it == Status.CANCELLED })
            assertEquals(1, statuses.count { it == Status.LIMIT_EXCEEDED })
            for (index in listOf(0, 2, 4)) assertFalse(pipes[index][0].fileDescriptor.valid())
            for (index in listOf(1, 3, 5)) assertFalse(pipes[index][1].fileDescriptor.valid())
        } finally { pipes.forEach { ends -> ends.forEach { it.close() } } }
    }
    @Test fun inputAndOutputCapsRejectExcessBytes() {
        for ((inputCap, outputCap) in listOf(1L to 32L, 32L to 1L, 32L to 32L)) {
            val input = ParcelFileDescriptor.createPipe(); val output = ParcelFileDescriptor.createPipe()
            try {
                Os.write(input[1].fileDescriptor, byteArrayOf(1, 2), 0, 2); input[1].close()
                val done = CountDownLatch(1); var status: Status? = null
                BoundedPipeTransport().use { transport ->
                    transport.copy(input[0], output[1], inputCap, outputCap, 1000) { status = it; done.countDown() }
                    assertTrue(done.await(3, TimeUnit.SECONDS))
                }
                assertEquals(if (inputCap == 1L || outputCap == 1L) Status.LIMIT_EXCEEDED else Status.OK, status)
                assertFalse(input[0].fileDescriptor.valid()); assertFalse(output[1].fileDescriptor.valid())
            } finally { input.forEach { it.close() }; output.forEach { it.close() } }
        }
    }
    @Test fun unavailableAndDeniedHandlersCloseDescriptorsWithoutReading() {
        for (denied in listOf(false, true)) {
            val input = ParcelFileDescriptor.createPipe(); val output = ParcelFileDescriptor.createPipe()
            val endpoint = ProviderInferenceEndpoint { if (denied) throw SecurityException("synthetic secret") else 10 }
            try {
                val session = endpoint.openSession(1, android.os.Binder())
                val result = endpoint.submit(InferenceRequest(1, if (denied) "session" else session.sessionId, "r", "g", "p", "m", 1, 1, 100), input[0], output[1])
                assertEquals((if (denied) Status.DENIED else Status.UNAVAILABLE).ordinal, result.statusCode)
                assertFalse(result.toString().contains("synthetic"))
                assertFalse(input[0].fileDescriptor.valid()); assertFalse(output[1].fileDescriptor.valid())
            } finally { endpoint.close(); input.forEach { it.close() }; output.forEach { it.close() } }
        }
    }
}
