package cz.trety.seed.fixture.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.*
import cz.trety.seed.bridge.ApprovedModel
import cz.trety.seed.bridge.CompanionBridge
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

    private fun session(owner: IBinder = Binder(), run: (IProviderInference, String) -> Unit) {
        val pm = context.packageManager
        val uid = Process.myUid()
        assertNotEquals(uid, pm.getApplicationInfo(server, 0).uid)
        assertEquals(PackageManager.SIGNATURE_MATCH, pm.checkSignatures(server, context.packageName))
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission("$server.INFER"))
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission("android.permission.INTERNET"))
        bound(ComponentName(server, "$server.BrokerService")) { binder ->
            val api = IProviderInference.Stub.asInterface(binder)
            val result = api.openSession(1, owner)
            assertEquals(Status.OK.ordinal, result.statusCode)
            assertEquals(uid, result.callerUid)
            try { run(api, result.sessionId) } finally { api.closeSession(1, result.sessionId) }
        }
    }

    private fun request(session: String, id: String, grant: String = "fixture", model: String = "test-model",
        timeout: Long = 15000) = InferenceRequest(1, session, id, grant, "openrouter", model, 512, 1048576, timeout)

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

    @Test fun privateSocketExposesOnlyApprovedCatalogAndStreamsViaBinder() = session { api, id ->
        val models = listOf(ApprovedModel("test-model", 32768, 8, "fixture"))
        val bridge = CompanionBridge.start(context, api, id, models, SystemClock.elapsedRealtime() + 30000)
        val address = LocalSocketAddress(bridge.socketFile.path, LocalSocketAddress.Namespace.FILESYSTEM)
        fun exchange(request: String): String = LocalSocket().use { socket ->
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
        try {
            assertEquals("SEED1 MODELS\ntest-model 32768 8\n", exchange("SEED1 LIST\n"))
            val body = """{"messages":[{"role":"user","content":"hello"}]}"""
            assertEquals("{\"type\":\"text\",\"text\":\"hello\"}\n{\"type\":\"success\",\"finish_reason\":\"stop\"}\n",
                exchange("SEED1 CALL test-model ${body.length}\n$body"))
        } finally {
            bridge.close()
            assertTrue(bridge.awaitStopped(3000))
            assertFalse(bridge.socketFile.exists())
        }
    }

    @Test fun forwardedBinderRejectsIsolatedUidWithoutPermission() = session { api, _ ->
        bound(ComponentName(context, IsolatedCallerService::class.java)) { isolated ->
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeStrongBinder(api.asBinder())
                assertTrue(isolated.transact(IsolatedCallerService.TRY_OPEN, data, reply, 0))
                reply.readException()
                assertNotEquals(Process.myUid(), reply.readInt())
                assertEquals(Status.DENIED.ordinal, reply.readInt())
            } finally { data.recycle(); reply.recycle() }
        }
    }

    @Test fun authenticatedStreamingAndReplayDenial() = session { api, id ->
        denied(api.submit(request(id, "first", grant = "other")))
        denied(api.submit(request(id, "first", model = "unapproved")))
        val req = request(id, "first")
        api.submit(req).use {
            send(it, "hello")
            // Exact output: no upstream authorization data, private fields or extra status.
            assertEquals("""{"type":"text","text":"hello"}
{"type":"success","finish_reason":"stop"}
""", read(it))
        }
        denied(api.submit(req))
    }

    @Test fun blockedInputCancelsAndDeadlineReleasesWriter() = session { api, id ->
        for (explicit in listOf(true, false)) {
            val req = request(id, "read-$explicit", timeout = if (explicit) 15000 else 1000)
            api.submit(req).use {
                assertEquals(Status.OK.ordinal, it.statusCode)
                if (explicit) assertEquals(Status.OK.ordinal, api.cancel(1, id, req.requestId).statusCode)
                assertEquals("", read(it))
                val poll = StructPollfd().apply { fd = it.inputWrite!!.fileDescriptor; events = 0 }
                assertTrue(Os.poll(arrayOf(poll), 1000) > 0 && poll.revents.toInt() and POLLERR != 0)
            }
        }
    }

    @Test fun cancelAndConsumerLossCloseActiveUpstream() = session { api, id ->
        for (explicit in listOf(true, false)) {
            val req = request(id, "stall-$explicit")
            api.submit(req).use {
                send(it, "stall")
                assertEquals("{\"type\":\"text\",\"text\":\"started\"}\n", read(it, firstFrame = true))
                if (explicit) {
                    api.cancel(1, id, req.requestId)
                    assertEquals("", read(it))
                } else it.outputRead!!.close()
            }
            // The serial upstream answers this only after observing the previous socket close.
            api.submit(request(id, "check-$explicit")).use {
                send(it, "check")
                assertTrue(read(it).startsWith("{\"type\":\"text\",\"text\":\"closed\"}\n"))
            }
        }
    }

    @Test fun ownerProcessDeathRetiresSessionAndStopsStalledRequest() {
        bound(ComponentName(context, OwnerService::class.java)) { owner ->
            session(owner) { api, id ->
                api.submit(request(id, "death")).use {
                    send(it, "stall")
                    assertTrue(read(it, firstFrame = true).contains("started"))
                    val data = Parcel.obtain()
                    try { assertTrue(owner.transact(OwnerService.EXIT, data, null, IBinder.FLAG_ONEWAY)) }
                    finally { data.recycle() }
                    assertEquals("", read(it))
                    denied(api.submit(request(id, "after")), Status.SESSION_EXPIRED)
                }
                // Keep the original service binding alive so teardown cannot mask a leaked call.
                val fresh = api.openSession(1, Binder())
                assertEquals(Status.OK.ordinal, fresh.statusCode)
                try {
                    api.submit(request(fresh.sessionId, "verify-death")).use {
                        send(it, "check")
                        assertTrue(read(it).startsWith("{\"type\":\"text\",\"text\":\"closed\"}\n"))
                    }
                } finally { api.closeSession(1, fresh.sessionId) }
            }
        }
    }
}
