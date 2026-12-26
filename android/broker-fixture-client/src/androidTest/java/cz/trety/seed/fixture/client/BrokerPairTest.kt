package cz.trety.seed.fixture.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.*
import cz.trety.seed.bridge.FixtureBinding
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import androidx.test.platform.app.InstrumentationRegistry
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Call only after asserting owner.stop succeeded. The binding checks the owner's
 * own retirement state; the fixture supplies no evidence of worker exit. */
internal fun FixtureBinding.replaceAfterConfirmedStop(timeoutMillis: Long = 5000) =
    checkNotNull(replace(timeoutMillis))

/** Install only with the disposable server. Never targets Seed or its real companion. */
class BrokerPairTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = "cz.trety.seed.fixture.server"

    private fun bound(component: ComponentName, run: (IBinder) -> Unit) {
        val ready = CountDownLatch(1)
        lateinit var remote: IBinder
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                remote = service
                ready.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        assertTrue(context.bindService(Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            assertFalse(remote is Binder)
            run(remote)
        } finally { context.unbindService(connection) }
    }

    private fun checkFixture() {
        assertNotEquals(Process.myUid(), context.packageManager.getApplicationInfo(server, 0).uid)
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission("$server.INFER"))
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission("android.permission.INTERNET"))
    }

    internal fun verified(canDestroy: () -> Boolean = { true }, run: (FixtureBinding) -> Unit) {
        checkFixture()
        val binding = FixtureBinding.acquire(context)
        val result = runCatching {
            assertTrue(binding.connect(5000))
            val directory = binding.owner.directory
            run(binding)
            directory
        }
        val clean = binding.stop(5000) && canDestroy() && binding.destroy()
        val directory = result.getOrThrow()
        assertTrue(clean)
        assertFalse(directory.exists())
    }

    @Test fun connectionAloneDoesNotPublishASocketAndCannotAutoReconnect() = verified { binding ->
        val owner = binding.owner
        assertTrue(owner.directory.list()!!.isEmpty())
        assertThrows(IllegalStateException::class.java) { FixtureBinding.acquire(context) }
        assertFalse(binding.destroy())
        assertTrue(binding.stop(5000))
        assertFalse(binding.connect(5000))
        assertThrows(IllegalStateException::class.java) { binding.owner }
        assertNull(owner.start(1000))
        assertNull(binding.replace(1000))
        assertTrue(owner.directory.isDirectory)
    }

    @Test fun bindingStopRetiresLiveSocketBeforeFinalRuntimeTeardown() = verified { binding ->
        val owner = binding.owner
        val path = checkNotNull(owner.start(5000))
        assertTrue(path.exists())
        assertTrue(binding.stop(5000))
        assertFalse(path.exists())
        assertTrue(owner.directory.isDirectory)
        assertNull(owner.start(1000))
        assertNull(binding.replace(1000))
        assertThrows(IllegalStateException::class.java) { FixtureBinding.acquire(context) }
    }

    @Test fun interruptedStopCannotAuthorizeReplacement() = verified { binding ->
        val owner = binding.owner
        val endpoint = checkNotNull(owner.start(5000))
        // Interrupt only the waiter. Even if cleanup finishes immediately, this
        // caller cannot confirm it and must not release the current attempt.
        val interruptedStop = FutureTask {
            Thread.currentThread().interrupt()
            owner.stop(5000)
        }
        Thread(interruptedStop, "fixture-interrupted-stop").start()
        assertFalse(interruptedStop.get(10, TimeUnit.SECONDS))
        assertNull(binding.replace(1000))
        assertTrue(owner.stop(5000))
        assertEquals(endpoint, binding.replaceAfterConfirmedStop())
        assertTrue(owner.stop(5000))
    }

    // Raw transaction and forwarding tests deliberately bypass the managed owner. Never
    // expose their AIDL handle through FixtureBinding or mix them with a guest generation.
    private fun protocol(run: (IProviderInference) -> Unit) {
        checkFixture()
        assertEquals(PackageManager.SIGNATURE_MATCH, context.packageManager.checkSignatures(server, context.packageName))
        bound(ComponentName(server, "$server.BrokerService")) { run(IProviderInference.Stub.asInterface(it)) }
    }

    private fun session(owner: IBinder = Binder(), run: (IProviderInference, SessionApproval) -> Unit) = protocol { api ->
        val result = api.openSession(1, owner)
        assertEquals(Status.OK.ordinal, result.statusCode)
        assertEquals(Process.myUid(), result.callerUid)
        try {
            val value = checkNotNull(api.readApproval(1, result.sessionId))
            assertTrue(value.validFor(result.sessionId, SystemClock.elapsedRealtime()))
            assertNotEquals("fixture", value.grantId)
            assertEquals("test-model", value.modelId)
            run(api, value)
        } finally {
            api.closeSession(1, result.sessionId)
            assertNull(api.readApproval(1, result.sessionId))
        }
    }

    private fun request(approval: SessionApproval, id: String, grant: String = approval.grantId,
        model: String = approval.modelId, timeout: Long = 15000) =
        InferenceRequest(1, approval.sessionId, id, grant, "openrouter", model, 512, 1048576, timeout)

    private fun denied(channel: InferenceChannel, status: Status = Status.DENIED) = channel.use {
        assertEquals(status.ordinal, it.statusCode)
        assertNull(it.inputWrite); assertNull(it.outputRead)
    }

    private fun send(channel: InferenceChannel, prompt: String) {
        assertEquals(Status.OK.ordinal, channel.statusCode)
        val writer = channel.inputWrite!!
        assertEquals(O_WRONLY, Os.fcntlInt(writer.fileDescriptor, F_GETFL, 0) and O_ACCMODE)
        assertEquals(O_RDONLY, Os.fcntlInt(channel.outputRead!!.fileDescriptor, F_GETFL, 0) and O_ACCMODE)
        ParcelFileDescriptor.AutoCloseOutputStream(writer).use {
            it.write("""{"messages":[{"role":"user","content":"$prompt"}]}""".toByteArray())
        }
    }

    private fun read(channel: InferenceChannel, firstFrame: Boolean = false): String {
        val fd = channel.outputRead!!.fileDescriptor
        val poll = StructPollfd().apply { this.fd = fd; events = POLLIN.toShort() }
        val end = SystemClock.elapsedRealtime() + 5000
        val bytes = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val left = end - SystemClock.elapsedRealtime()
            assertTrue("missing broker frame/EOF", left > 0 && Os.poll(arrayOf(poll), left.toInt()) > 0)
            val n = Os.read(fd, buf, 0, buf.size)
            if (n == 0) break
            bytes.write(buf, 0, n)
            assertTrue(bytes.size() <= 1048576)
            if (firstFrame && bytes.toString("UTF-8").contains('\n')) break
        }
        return bytes.toString("UTF-8")
    }

    @Test fun privateSocketExposesOnlyApprovedCatalogAndStreamsViaBinder() = verified { binding ->
        val owner = binding.owner
        fun exchange(path: String, request: String): String = LocalSocket().use { socket ->
            val address = LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM)
            socket.connect(address)
            socket.soTimeout = 5000
            assertEquals(Process.myUid(), socket.peerCredentials.uid)
            socket.outputStream.write(request.toByteArray())
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(256)
            while (true) {
                val n = socket.inputStream.read(buffer)
                if (n < 0) break
                bytes.write(buffer, 0, n)
                assertTrue(bytes.size() <= 4096)
            }
            bytes.toString("UTF-8")
        }
        val directory = owner.directory
        val endpoint = java.io.File(directory, "bridge.sock")
        fun generation(generation: Int) {
            try {
                if (generation > 0) assertNull(owner.start(100))
                // Only direct LocalSocket exchanges; there is no guest or managed worker.
                val path = if (generation == 0) checkNotNull(owner.start(5000)).path
                    else binding.replaceAfterConfirmedStop().path
                assertEquals(endpoint.path, path)
                assertNull(owner.start(100))
                assertNull(binding.replace(100))
                assertEquals("SEED1 MODELS\ntest-model 32768 8\n", exchange(path, "SEED1 LIST\n"))
                val body = """{"messages":[{"role":"user","content":"hello"}]}"""
                assertEquals("{\"type\":\"text\",\"text\":\"hello\"}\n{\"type\":\"success\",\"finish_reason\":\"stop\"}\n",
                    exchange(path, "SEED1 CALL test-model ${body.length}\n$body"))
                LocalSocket().use { stale ->
                    stale.connect(LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM))
                    stale.soTimeout = 5000
                    assertTrue(owner.stop(5000))
                    try {
                        assertEquals(0, Os.read(stale.fileDescriptor, ByteArray(1), 0, 1))
                    } catch (e: android.system.ErrnoException) {
                        // A queued connection may be reset rather than cleanly closed.
                        assertEquals(ECONNRESET, e.errno)
                    }
                }
            } finally {
                assertTrue(owner.stop(5000))
                assertTrue(directory.isDirectory)
                assertFalse(endpoint.exists())
                assertThrows(java.io.IOException::class.java) { exchange(endpoint.path, "SEED1 LIST\n") }
            }
        }
        val result = runCatching { repeat(3, ::generation) }
        val clean = owner.stop(5000)
        result.getOrThrow()
        assertTrue(clean)
        assertTrue(directory.isDirectory)
    }

    @Test fun lookupCannotRenewOrExtendNativeApproval() = session { api, value ->
        val id = value.sessionId
        assertNull(api.readApproval(2, id))
        assertNull(api.readApproval(1, "not-a-session"))
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken("cz.trety.seed.ipc.IProviderInference")
            data.writeInt(1); data.writeString(id); data.writeInt(123)
            assertTrue(api.asBinder().transact(IBinder.FIRST_CALL_TRANSACTION + 4, data, reply, 0))
            assertThrows(BadParcelableException::class.java) { reply.readException() }
        } finally { data.recycle(); reply.recycle() }
        val repeated = checkNotNull(api.readApproval(1, id))
        assertEquals(value.grantId, repeated.grantId)
        assertEquals(value.expiresAtElapsed, repeated.expiresAtElapsed)
    }

    @Test fun forwardedBinderRejectsIsolatedUidWithoutPermission() = session { api, value ->
        bound(ComponentName(context, IsolatedCallerService::class.java)) { isolated ->
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeStrongBinder(api.asBinder())
                data.writeString(value.sessionId)
                assertTrue(isolated.transact(IsolatedCallerService.TRY_OPEN, data, reply, 0))
                reply.readException()
                assertEquals(3 * Int.SIZE_BYTES, reply.dataAvail())
                assertNotEquals(Process.myUid(), reply.readInt())
                assertEquals(Status.DENIED.ordinal, reply.readInt())
                assertEquals(0, reply.readInt()) // no approval, even with the actual session ID
                assertEquals(0, reply.dataAvail())
            } finally { data.recycle(); reply.recycle() }
        }
    }

    @Test fun authenticatedStreamingAndReplayDenial() = session { api, value ->
        denied(api.submit(request(value, "first", grant = "fixture")))
        denied(api.submit(request(value, "first", model = "unapproved")))
        val req = request(value, "first")
        api.submit(req).use {
            send(it, "hello")
            // Exact output: no upstream authorization data, private fields or extra status.
            assertEquals("""{"type":"text","text":"hello"}
{"type":"success","finish_reason":"stop"}
""", read(it))
        }
        denied(api.submit(req))
    }

    @Test fun blockedInputCancelsAndDeadlineReleasesWriter() = session { api, value ->
        for (explicit in listOf(true, false)) {
            val req = request(value, "read-$explicit", timeout = if (explicit) 15000 else 1000)
            api.submit(req).use {
                assertEquals(Status.OK.ordinal, it.statusCode)
                if (explicit) assertEquals(Status.OK.ordinal, api.cancel(1, value.sessionId, req.requestId).statusCode)
                assertEquals("", read(it))
                val poll = StructPollfd().apply { fd = it.inputWrite!!.fileDescriptor; events = 0 }
                assertTrue(Os.poll(arrayOf(poll), 1000) > 0 && poll.revents.toInt() and POLLERR != 0)
            }
        }
    }

    @Test fun cancelAndConsumerLossCloseActiveUpstream() = session { api, value ->
        for (explicit in listOf(true, false)) {
            val req = request(value, "stall-$explicit")
            api.submit(req).use {
                send(it, "stall")
                assertEquals("{\"type\":\"text\",\"text\":\"started\"}\n", read(it, firstFrame = true))
                if (explicit) {
                    api.cancel(1, value.sessionId, req.requestId)
                    assertEquals("", read(it))
                } else it.outputRead!!.close()
            }
            // The serial upstream answers this only after observing the previous socket close.
            api.submit(request(value, "check-$explicit")).use {
                send(it, "check")
                assertTrue(read(it).startsWith("{\"type\":\"text\",\"text\":\"closed\"}\n"))
            }
        }
    }

    @Test fun ownerProcessDeathRetiresSessionAndStopsStalledRequest() {
        bound(ComponentName(context, OwnerService::class.java)) { owner ->
            session(owner) { api, value ->
                api.submit(request(value, "death")).use {
                    send(it, "stall")
                    assertTrue(read(it, firstFrame = true).contains("started"))
                    val data = Parcel.obtain()
                    try { assertTrue(owner.transact(OwnerService.EXIT, data, null, IBinder.FLAG_ONEWAY)) }
                    finally { data.recycle() }
                    assertEquals("", read(it))
                    denied(api.submit(request(value, "after")), Status.SESSION_EXPIRED)
                    assertNull(api.readApproval(1, value.sessionId))
                }
                // Keep the original service binding alive so teardown cannot mask a leaked call.
                val fresh = api.openSession(1, Binder())
                assertEquals(Status.OK.ordinal, fresh.statusCode)
                try {
                    val approval = checkNotNull(api.readApproval(1, fresh.sessionId))
                    assertNotEquals(value.grantId, approval.grantId)
                    denied(api.submit(request(approval, "old", grant = value.grantId)))
                    api.submit(request(approval, "verify-death")).use {
                        send(it, "check")
                        assertTrue(read(it).startsWith("{\"type\":\"text\",\"text\":\"closed\"}\n"))
                    }
                } finally { api.closeSession(1, fresh.sessionId) }
            }
        }
    }
}
