package cz.trety.seed.probe

import android.content.*
import android.os.*
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import androidx.test.platform.app.InstrumentationRegistry
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProviderIpcTest {
    private fun bound(action: String? = null, block: (IBinder) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connected = CountDownLatch(1)
        lateinit var binder: IBinder
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { binder = service; connected.countDown() }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        assertTrue(context.bindService(Intent(action).setComponent(ComponentName("cz.trety.seed", "cz.trety.seed.security.InferenceIpcFixtureService")), connection, Context.BIND_AUTO_CREATE))
        try { assertTrue(connected.await(10, TimeUnit.SECONDS)); block(binder) }
        finally { context.unbindService(connection) }
    }
    @Test fun crossUidTransportDeliversExactBytes() = transportCase(0, Status.OK)
    @Test fun crossUidTransportBoundsOutputBackpressure() = transportCase(1, Status.TIMEOUT)
    @Test fun crossUidTransportCancellation() = transportCase(2, Status.CANCELLED)
    @Test fun crossUidClientFlagMutationsCannotDefeatServerDeadline() = transportCase(3, Status.TIMEOUT)

    private fun transportCase(mode: Int, expected: Status) = bound("cz.trety.seed.DEBUG_FIXED_TRANSPORT") { binder ->
        fun <T> call(code: Int, fill: (Parcel) -> Unit = {}, read: (Parcel) -> T): T {
            val data = Parcel.obtain(); val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken("cz.trety.seed.DEBUG_FIXED_TRANSPORT"); fill(data)
                assertTrue(binder.transact(IBinder.FIRST_CALL_TRANSACTION + code, data, reply, 0))
                reply.readException(); return read(reply)
            } finally { data.recycle(); reply.recycle() }
        }
        val channel = call(0, { it.writeInt(mode) }) {
            assertNotEquals("must execute under app UID", Process.myUid(), it.readInt())
            InferenceChannel.CREATOR.createFromParcel(it)
        }
        channel.use {
            assertEquals(Status.OK.ordinal, channel.statusCode)
            val writer = requireNotNull(channel.inputWrite)
            val reader = requireNotNull(channel.outputRead)
            val payload = if (mode == 0) byteArrayOf(0, 1, 127, -128, -1) else ByteArray(1024 * 1024) { (it % 251).toByte() }
            val writerDone = CountDownLatch(1)
            // Prove real bytes crossed before mutating flags; then leave the output undrained.
            if (mode == 3) {
                Os.write(writer.fileDescriptor, byteArrayOf(77), 0, 1)
                val poll = StructPollfd().apply { fd = reader.fileDescriptor; events = POLLIN.toShort() }
                assertTrue(Os.poll(arrayOf(poll), 2000) > 0)
                val one = ByteArray(1); assertEquals(1, Os.read(reader.fileDescriptor, one, 0, 1)); assertEquals(77, one[0].toInt())
                for (fd in listOf(writer, reader)) {
                    val original = Os.fcntlInt(fd.fileDescriptor, F_GETFL, 0)
                    Os.fcntlInt(fd.fileDescriptor, F_SETFL, original or O_NONBLOCK)
                    assertTrue(Os.fcntlInt(fd.fileDescriptor, F_GETFL, 0) and O_NONBLOCK != 0)
                    Os.fcntlInt(fd.fileDescriptor, F_SETFL, original and O_NONBLOCK.inv())
                    assertEquals(0, Os.fcntlInt(fd.fileDescriptor, F_GETFL, 0) and O_NONBLOCK)
                }
            }
            val started = SystemClock.elapsedRealtime()
            if (mode != 2) Thread {
                try { ParcelFileDescriptor.AutoCloseOutputStream(writer).use { stream -> stream.write(payload) } }
                catch (_: java.io.IOException) { /* bounded receiver failure releases writer */ }
                finally { writerDone.countDown() }
            }.start()
            if (mode == 2) call(2) { it.readInt() }
            var status: Int
            do {
                status = call(1) { it.readInt() }
                if (status == -1) SystemClock.sleep(10)
            } while (status == -1 && SystemClock.elapsedRealtime() - started < 3000)
            assertEquals("cross UID mode=$mode", expected.ordinal, status)
            assertTrue("bounded completion", SystemClock.elapsedRealtime() - started < 2500)
            // Server's private input-read end must close even though the returned write end lives.
            val broken = StructPollfd().apply { fd = writer.fileDescriptor; events = 0 }
            if (mode == 2) {
                assertTrue(Os.poll(arrayOf(broken), 2000) > 0)
                assertTrue(broken.revents.toInt() and POLLERR != 0)
            }
            // Bounded drain requires real EOF and detects leaked sender-local output copies.
            val actual = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            val drainDeadline = SystemClock.elapsedRealtime() + 2000
            while (true) {
                val poll = StructPollfd().apply { fd = reader.fileDescriptor; events = POLLIN.toShort() }
                val remaining = drainDeadline - SystemClock.elapsedRealtime()
                assertTrue("output EOF deadline", remaining > 0)
                assertTrue("output EOF poll", Os.poll(arrayOf(poll), remaining.toInt()) > 0)
                val n = Os.read(reader.fileDescriptor, buffer, 0, buffer.size)
                if (n == 0) break
                actual.write(buffer, 0, n)
            }
            if (mode == 0) assertArrayEquals(payload, actual.toByteArray())
            if (mode != 2) assertTrue("writer released", writerDone.await(2, TimeUnit.SECONDS))
        }
    }

    @Test fun actualCompanionUidCanHandshakeButCannotInferOrAdminister() = bound { binder ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val provider = IProviderInference.Stub.asInterface(binder)
        assertEquals(Status.VERSION_MISMATCH.ordinal, provider.openSession(77, Binder()).statusCode)
        val session = provider.openSession(1, Binder())
        assertEquals(Status.OK.ordinal, session.statusCode)
        assertEquals(context.applicationInfo.uid, session.callerUid)
        assertNotEquals(context.applicationInfo.uid, context.packageManager.getApplicationInfo("cz.trety.seed", 0).uid)
        fun submit(request: InferenceRequest): Int = provider.submit(request).use { channel ->
            assertNull(channel.inputWrite); assertNull(channel.outputRead); channel.statusCode
        }
        fun request(version: Int = 1, model: String = "model", bytes: Long = 1) = InferenceRequest(version, session.sessionId, "request", "synthetic-unissued-grant", "provider", model, bytes, 32, 1000)
        // V1 no longer accepts incoming FDs. Unknown trailing descriptors are rejected without use.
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
                try { response.readException(); fail("unknown trailing descriptors accepted") } catch (_: BadParcelableException) {}
                malformed.recycle(); recycled = true
                input[0].close(); output[1].close()
                val broken = StructPollfd().apply { fd = input[1].fileDescriptor; events = 0 }
                assertTrue(Os.poll(arrayOf(broken), 2000) > 0)
                assertTrue(broken.revents.toInt() and POLLERR != 0)
                val eof = StructPollfd().apply { fd = output[0].fileDescriptor; events = POLLIN.toShort() }
                assertTrue(Os.poll(arrayOf(eof), 2000) > 0)
                assertEquals(0, Os.read(output[0].fileDescriptor, ByteArray(1), 0, 1))
            } finally { if (!recycled) malformed.recycle(); response.recycle(); input.forEach { it.close() }; output.forEach { it.close() } }
        }
        assertEquals(Status.UNAVAILABLE.ordinal, submit(request()))
        assertEquals(Status.UNAVAILABLE.ordinal, submit(request(model = "org/model:revision")))
        assertEquals(Status.VERSION_MISMATCH.ordinal, submit(request(version = 999)))
        assertEquals(Status.MALFORMED.ordinal, submit(request(model = "bad model")))
        assertEquals(Status.LIMIT_EXCEEDED.ordinal, submit(request(bytes = Limits.INPUT_BYTES + 1)))
        assertEquals(Status.UNAVAILABLE.ordinal, provider.cancel(1, session.sessionId, "request").statusCode)
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try { data.writeInterfaceToken("cz.trety.seed.ipc.IProviderInference"); assertFalse(binder.transact(IBinder.FIRST_CALL_TRANSACTION + 99, data, reply, 0)) }
        finally { data.recycle(); reply.recycle() }
        assertEquals(Status.OK.ordinal, provider.closeSession(1, session.sessionId).statusCode)
        assertEquals(Status.SESSION_EXPIRED.ordinal, submit(request()))
        val fresh = provider.openSession(1, Binder())
        assertNotEquals(session.sessionId, fresh.sessionId)
        provider.closeSession(1, fresh.sessionId)
    }
}
