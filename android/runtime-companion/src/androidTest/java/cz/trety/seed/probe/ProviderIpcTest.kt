package cz.trety.seed.probe

import android.content.*
import android.os.*
import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProviderIpcTest {
    @Test fun actualCompanionUidCanHandshakeButCannotInferOrAdminister() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connected = CountDownLatch(1)
        lateinit var binder: IBinder
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { binder = service; connected.countDown() }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        assertTrue(context.bindService(Intent().setComponent(ComponentName("cz.trety.seed", "cz.trety.seed.security.InferenceIpcFixtureService")), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(connected.await(10, TimeUnit.SECONDS))
            val provider = IProviderInference.Stub.asInterface(binder)
            assertEquals(Status.VERSION_MISMATCH.ordinal, provider.openSession(77, Binder()).statusCode)
            val session = provider.openSession(1, Binder())
            assertEquals(Status.OK.ordinal, session.statusCode)
            assertEquals(context.applicationInfo.uid, session.callerUid)
            assertNotEquals(context.applicationInfo.uid, context.packageManager.getApplicationInfo("cz.trety.seed", 0).uid)
            fun submit(request: InferenceRequest): Int {
                val input = ParcelFileDescriptor.createPipe(); val output = ParcelFileDescriptor.createPipe()
                try {
                    val result = provider.submit(request, input[0], output[1])
                    input[0].close(); output[1].close()
                    // Server copy must also be closed; nonblocking EOF, not a sleep-only assertion.
                    val poll = android.system.StructPollfd().apply { fd = output[0].fileDescriptor; events = android.system.OsConstants.POLLIN.toShort() }
                    assertTrue(Os.poll(arrayOf(poll), 2000) > 0)
                    assertEquals(0, Os.read(output[0].fileDescriptor, ByteArray(1), 0, 1))
                    return result.statusCode
                } finally { input.forEach { it.close() }; output.forEach { it.close() } }
            }
            fun request(version: Int = 1, model: String = "model", bytes: Long = 1) = InferenceRequest(version, session.sessionId, "request", "synthetic-unissued-grant", "provider", model, bytes, 32, 1000)
            // A malformed transaction must close descriptor copies already unmarshalled before rejection.
            for (badMarker in listOf(false, true)) {
                val input = ParcelFileDescriptor.createPipe(); val output = ParcelFileDescriptor.createPipe()
                val malformed = Parcel.obtain(); val response = Parcel.obtain()
                var recycled = false
                try {
                    malformed.writeInterfaceToken("cz.trety.seed.ipc.IProviderInference")
                    malformed.writeInt(1); request().writeToParcel(malformed, 0)
                    malformed.writeInt(1); input[0].writeToParcel(malformed, 0)
                    if (badMarker) malformed.writeInt(2) else {
                        malformed.writeInt(1); output[1].writeToParcel(malformed, 0); malformed.writeInt(77)
                    }
                    assertTrue(binder.transact(IBinder.FIRST_CALL_TRANSACTION + 1, malformed, response, 0))
                    try { response.readException(); fail("malformed transaction accepted") } catch (_: BadParcelableException) {}
                    // Drop sender's parcel FD references and original copies before testing peer closure.
                    malformed.recycle(); recycled = true
                    input[0].close(); output[1].close()
                    // Wait for POLLERR itself: POLLOUT could return before Binder releases its Parcel FD refs.
                    val poll = android.system.StructPollfd().apply { fd = input[1].fileDescriptor; events = 0 }
                    assertTrue(Os.poll(arrayOf(poll), 2000) > 0)
                    assertTrue(poll.revents.toInt() and android.system.OsConstants.POLLERR != 0)
                    val eof = android.system.StructPollfd().apply { fd = output[0].fileDescriptor; events = android.system.OsConstants.POLLIN.toShort() }
                    assertTrue(Os.poll(arrayOf(eof), 2000) > 0)
                    assertEquals(0, Os.read(output[0].fileDescriptor, ByteArray(1), 0, 1))
                } finally { if (!recycled) malformed.recycle(); response.recycle(); input.forEach { it.close() }; output.forEach { it.close() } }
            }
            assertEquals(Status.UNAVAILABLE.ordinal, submit(request()))
            assertEquals(Status.VERSION_MISMATCH.ordinal, submit(request(version = 999)))
            assertEquals(Status.MALFORMED.ordinal, submit(request(model = "https://evil")))
            assertEquals(Status.LIMIT_EXCEEDED.ordinal, submit(request(bytes = Limits.INPUT_BYTES + 1)))
            assertEquals(Status.UNAVAILABLE.ordinal, provider.cancel(1, session.sessionId, "request").statusCode)
            // No administration method/transaction exists, even to an authenticated runtime caller.
            val data = Parcel.obtain(); val reply = Parcel.obtain()
            try { data.writeInterfaceToken("cz.trety.seed.ipc.IProviderInference"); assertFalse(binder.transact(IBinder.FIRST_CALL_TRANSACTION + 99, data, reply, 0)) }
            finally { data.recycle(); reply.recycle() }
            assertEquals(Status.OK.ordinal, provider.closeSession(1, session.sessionId).statusCode)
            assertEquals(Status.SESSION_EXPIRED.ordinal, submit(request()))
            val fresh = provider.openSession(1, Binder())
            assertNotEquals(session.sessionId, fresh.sessionId)
            provider.closeSession(1, fresh.sessionId)
        } finally { context.unbindService(connection) }
    }
}
