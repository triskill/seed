package cz.trety.seed.security

import android.os.Binder
import android.os.Build
import android.os.Parcel
import android.os.Parcelable
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Synthetic, probe-only Android checks. Local Binder calls are NOT cross-UID acceptance. */
class InferenceTransportDeviceTest {
    private fun returned(channel: InferenceChannel): InferenceChannel {
        val parcel = Parcel.obtain()
        try {
            channel.writeToParcel(parcel, Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
            parcel.setDataPosition(0)
            return InferenceChannel.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
    }

    @Test fun serverEndsRemainPrivateAndReplyFailureCancels() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        ServerInferencePipe.create().use { server ->
            returned(server.client).use { client ->
                assertFalse(server.client.inputWrite!!.fileDescriptor.valid())
                assertFalse(server.client.outputRead!!.fileDescriptor.valid())
                val bytes = byteArrayOf(1, 2, 3)
                Os.write(client.inputWrite!!.fileDescriptor, bytes, 0, bytes.size)
                client.inputWrite!!.close()
                val buffer = ByteArray(3)
                assertEquals(3, server.read(buffer))
                assertArrayEquals(bytes, buffer)
                assertEquals(-1, server.read(buffer))
                server.write(bytes)
                server.close()
                assertEquals(3, Os.read(client.outputRead!!.fileDescriptor, buffer, 0, 3))
                assertArrayEquals(bytes, buffer)
                assertEquals(0, Os.read(client.outputRead!!.fileDescriptor, buffer, 0, 3))
            }
        }
        ServerInferencePipe.create().use { server ->
            server.client.outputRead!!.close()
            val parcel = Parcel.obtain()
            try {
                try {
                    server.client.writeToParcel(parcel, Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
                    fail("invalid reply accepted")
                } catch (_: RuntimeException) { }
                assertFalse(server.connected())
                assertFalse(server.client.inputWrite!!.fileDescriptor.valid())
            } finally { parcel.recycle() }
        }
    }

    @Test fun cancellationInterruptsReadAndBackpressureAndDetectsConsumerLoss() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        val worker = Executors.newSingleThreadExecutor()
        try {
            for (write in listOf(false, true)) {
                ServerInferencePipe.create().use { server ->
                    returned(server.client).use { client ->
                        val started = CountDownLatch(1)
                        val result = worker.submit<Boolean> {
                            try {
                                started.countDown()
                                if (write) server.write(ByteArray(1048576)) else server.read(ByteArray(1))
                                false
                            } catch (_: java.io.IOException) { true }
                        }
                        assertTrue(started.await(1, TimeUnit.SECONDS))
                        if (write) {
                            val poll = StructPollfd().apply {
                                fd = client.outputRead!!.fileDescriptor
                                events = OsConstants.POLLIN.toShort()
                            }
                            assertTrue(Os.poll(arrayOf(poll), 1000) > 0)
                        }
                        server.cancel()
                        assertTrue(result.get(2, TimeUnit.SECONDS))
                    }
                }
            }
            ServerInferencePipe.create().use { server ->
                returned(server.client).use { client ->
                    assertTrue(server.connected())
                    client.outputRead!!.close()
                    assertFalse(server.connected())
                }
            }
        } finally { worker.shutdownNow() }
    }

    @Test fun optInChecksIdentityAndSessionBeforeDispatchAndDefaultStaysUnavailable() {
        var uid = 42
        var calls = 0
        var cancels = 0
        lateinit var owns: (Int, String) -> Boolean
        val endpoint = ProviderInferenceEndpoint.withTransport({
            if (uid < 0) throw SecurityException()
            uid
        }) { live ->
            owns = live
            object : InferenceHandler {
                override fun submit(uid: Int, request: InferenceRequest): InferenceChannel {
                    assertTrue(live(uid, request.sessionId)); calls++
                    return InferenceChannel(Status.UNAVAILABLE)
                }
                override fun cancel(uid: Int, session: String, request: String) { cancels++ }
                override fun close() { }
            }
        }
        fun request(session: String, timeout: Long = 180000) =
            InferenceRequest(1, session, "r", "g", "openrouter", "m", 1, 32, timeout)
        endpoint.use {
            val session = endpoint.openSession(1, Binder()).sessionId
            assertNull(endpoint.readApproval(1, session)) // transport alone cannot grant
            uid = -1
            assertEquals(Status.DENIED.ordinal, endpoint.submit(request(session)).statusCode)
            uid = 43
            assertEquals(Status.SESSION_EXPIRED.ordinal, endpoint.submit(request(session)).statusCode)
            endpoint.cancel(1, session, "r")
            uid = 42
            assertEquals(Status.LIMIT_EXCEEDED.ordinal, endpoint.submit(request(session, 180001)).statusCode)
            assertEquals(0, calls); assertEquals(0, cancels)
            endpoint.submit(request(session))
            endpoint.cancel(1, session, "r")
            assertEquals(1, calls); assertEquals(1, cancels)
            endpoint.closeSession(1, session)
            assertFalse(owns(42, session))
            assertEquals(Status.SESSION_EXPIRED.ordinal, endpoint.submit(request(session)).statusCode)
            assertEquals(1, calls)
        }
        ProviderInferenceEndpoint { 42 }.use { inactive ->
            val session = inactive.openSession(1, Binder()).sessionId
            assertNull(inactive.readApproval(1, session))
            inactive.submit(request(session, 1000)).use { reply ->
                assertEquals(Status.UNAVAILABLE.ordinal, reply.statusCode)
                assertNull(reply.inputWrite); assertNull(reply.outputRead)
            }
        }
    }
}
