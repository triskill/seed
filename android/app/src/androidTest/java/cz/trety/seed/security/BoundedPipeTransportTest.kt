package cz.trety.seed.security

import android.os.*
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BoundedPipeTransportTest {
    /** Model return-value ownership locally; real cross-UID transfer is in ProviderIpcTest. */
    private fun returned(channel: InferenceChannel): InferenceChannel {
        val parcel = Parcel.obtain()
        try {
            channel.writeToParcel(parcel, Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
            assertFalse(channel.inputWrite?.fileDescriptor?.valid() ?: false)
            assertFalse(channel.outputRead?.fileDescriptor?.valid() ?: false)
            parcel.setDataPosition(0)
            return InferenceChannel.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
    }
    @Test fun returnedEndsDeliverBytesAndCloseOnCompletion() {
        val done = CountDownLatch(1); var status: Status? = null
        BoundedPipeTransport().use { transport ->
            returned(transport.open(32, 32, 1000) { status = it; done.countDown() }.channel).use { client ->
                Os.write(client.inputWrite!!.fileDescriptor, byteArrayOf(1, 2, 3), 0, 3)
                client.inputWrite!!.close()
                assertTrue(done.await(3, TimeUnit.SECONDS)); assertEquals(Status.OK, status)
                val bytes = ByteArray(3)
                assertEquals(3, Os.read(client.outputRead!!.fileDescriptor, bytes, 0, 3))
                assertArrayEquals(byteArrayOf(1, 2, 3), bytes)
                assertEquals(0, Os.read(client.outputRead!!.fileDescriptor, bytes, 0, 3))
            }
        }
    }
    @Test fun cancellationDisconnectAndAdmissionCloseAllOwnedEnds() {
        val complete = CountDownLatch(3)
        val statuses = java.util.Collections.synchronizedList(mutableListOf<Status>())
        BoundedPipeTransport().use { transport ->
            fun open() = transport.open(32, 32, 10000) { statuses.add(it); complete.countDown() }
            val first = open(); val second = open(); val rejected = open()
            assertEquals(Status.LIMIT_EXCEEDED.ordinal, rejected.channel.statusCode)
            assertNull(rejected.channel.inputWrite); assertNull(rejected.channel.outputRead)
            returned(first.channel).use { a -> returned(second.channel).use { b ->
                first.cancel(); transport.close()
                assertTrue(complete.await(3, TimeUnit.SECONDS))
                assertEquals(2, statuses.count { it == Status.CANCELLED })
                assertEquals(1, statuses.count { it == Status.LIMIT_EXCEEDED })
                for (client in listOf(a, b)) {
                    val broken = StructPollfd().apply { fd = client.inputWrite!!.fileDescriptor; events = 0 }
                    assertTrue(Os.poll(arrayOf(broken), 1000) > 0)
                    assertTrue(broken.revents.toInt() and POLLERR != 0)
                    assertEquals(0, Os.read(client.outputRead!!.fileDescriptor, ByteArray(1), 0, 1))
                }
            } }
        }
    }
    @Test fun inputAndOutputCapsRejectExcessBytes() {
        for ((inputCap, outputCap) in listOf(1L to 32L, 32L to 1L, 32L to 32L)) {
            val done = CountDownLatch(1); var status: Status? = null
            BoundedPipeTransport().use { transport ->
                returned(transport.open(inputCap, outputCap, 1000) { status = it; done.countDown() }.channel).use { client ->
                    Os.write(client.inputWrite!!.fileDescriptor, byteArrayOf(1, 2), 0, 2); client.inputWrite!!.close()
                    assertTrue(done.await(3, TimeUnit.SECONDS))
                    assertEquals(if (inputCap == 1L || outputCap == 1L) Status.LIMIT_EXCEEDED else Status.OK, status)
                }
            }
        }
    }
    @Test fun invalidLimitsClosedTransportAndUnmarshalledCancellationAllocateNoLeakedEnds() {
        val transport = BoundedPipeTransport()
        val invalid = transport.open(-1, 1, 100) {}
        assertEquals(Status.LIMIT_EXCEEDED.ordinal, invalid.channel.statusCode)
        assertNull(invalid.channel.inputWrite); assertNull(invalid.channel.outputRead)
        val done = CountDownLatch(1)
        val pending = transport.open(32, 32, 10000) { done.countDown() }
        pending.cancel(); assertTrue(done.await(3, TimeUnit.SECONDS))
        assertFalse(pending.channel.inputWrite!!.fileDescriptor.valid())
        assertFalse(pending.channel.outputRead!!.fileDescriptor.valid())
        transport.close()
        val closed = transport.open(32, 32, 100) {}
        assertEquals(Status.CANCELLED.ordinal, closed.channel.statusCode)
        assertNull(closed.channel.inputWrite); assertNull(closed.channel.outputRead)
    }
    @Test fun unavailableAndDeniedHandlersReturnNoDescriptors() {
        for (denied in listOf(false, true)) {
            ProviderInferenceEndpoint { if (denied) throw SecurityException("synthetic secret") else 10 }.use { endpoint ->
                val session = endpoint.openSession(1, Binder())
                endpoint.submit(InferenceRequest(1, if (denied) "session" else session.sessionId, "r", "g", "p", "m", 1, 1, 100)).use { result ->
                    assertEquals((if (denied) Status.DENIED else Status.UNAVAILABLE).ordinal, result.statusCode)
                    assertFalse(result.toString().contains("synthetic"))
                    assertNull(result.inputWrite); assertNull(result.outputRead)
                }
            }
        }
    }
    @Test fun failedReturnMarshallingCancelsWorkAndClosesLocalEnds() {
        val done = CountDownLatch(1); var status: Status? = null
        BoundedPipeTransport().use { transport ->
            val opened = transport.open(32, 32, 10000) { status = it; done.countDown() }
            opened.channel.outputRead!!.close() // Failure after input-write has been marshalled.
            val parcel = Parcel.obtain()
            try {
                try { opened.channel.writeToParcel(parcel, Parcelable.PARCELABLE_WRITE_RETURN_VALUE); fail("closed return FD marshalled") }
                catch (_: RuntimeException) {}
            } finally { parcel.recycle() }
            assertTrue(done.await(3, TimeUnit.SECONDS)); assertEquals(Status.CANCELLED, status)
            assertFalse(opened.channel.inputWrite!!.fileDescriptor.valid())
            assertFalse(opened.channel.outputRead!!.fileDescriptor.valid())
        }
    }
    @Test fun channelRejectsMissingInvalidAndTrailingMetadata() {
        for (fields in listOf(emptyList(), listOf(0), listOf(16, 999, 0, 0), listOf(16, 0, 0, 0),
            listOf(16, Status.UNAVAILABLE.ordinal, 2, 0), listOf(20, Status.UNAVAILABLE.ordinal, 0, 0, 77), listOf(4097))) {
            val parcel = Parcel.obtain()
            try {
                fields.forEach(parcel::writeInt); parcel.setDataPosition(0)
                try { InferenceChannel.CREATOR.createFromParcel(parcel).close(); fail("invalid channel accepted") }
                catch (_: BadParcelableException) {}
            } finally { parcel.recycle() }
        }
    }
    @Test fun partiallyDecodedChannelClosesDescriptorCopy() {
        val pipe = ParcelFileDescriptor.createPipe(); val parcel = Parcel.obtain()
        var recycled = false
        try {
            parcel.writeInt(0); parcel.writeInt(Status.OK.ordinal)
            parcel.writeInt(1); pipe[0].writeToParcel(parcel, 0); parcel.writeInt(2)
            val end = parcel.dataPosition(); parcel.setDataPosition(0); parcel.writeInt(end); parcel.setDataPosition(0)
            try { InferenceChannel.CREATOR.createFromParcel(parcel).close(); fail("invalid presence accepted") }
            catch (_: BadParcelableException) {}
            parcel.recycle(); recycled = true; pipe[0].close()
            val broken = StructPollfd().apply { fd = pipe[1].fileDescriptor; events = 0 }
            assertTrue(Os.poll(arrayOf(broken), 1000) > 0)
            assertTrue(broken.revents.toInt() and POLLERR != 0)
        } finally { if (!recycled) parcel.recycle(); pipe.forEach { it.close() } }
    }
}
