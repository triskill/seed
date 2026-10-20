package cz.trety.seed.outsider

import android.content.*
import android.content.pm.PackageManager
import android.os.*
import androidx.test.platform.app.InstrumentationRegistry
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OutsiderIpcTest {
    @Test fun wrongSignerDeniedAtBindAndAtActualBinderEntry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(PackageManager.SIGNATURE_NO_MATCH, context.packageManager.checkSignatures(context.packageName, "cz.trety.seed"))
        assertEquals(PackageManager.PERMISSION_DENIED, context.packageManager.checkPermission("cz.trety.seed.permission.PROVIDER_INFERENCE", context.packageName))
        val deniedConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { fail("protected endpoint connected") }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        try {
            val bound = context.bindService(Intent().setComponent(ComponentName("cz.trety.seed", "cz.trety.seed.security.InferenceIpcFixtureService")), deniedConnection, Context.BIND_AUTO_CREATE)
            if (bound) context.unbindService(deniedConnection)
            fail("unrelated signer must not bind")
        } catch (_: SecurityException) {}
        val connected = CountDownLatch(1)
        lateinit var binder: IBinder
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { binder = service; connected.countDown() }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        // Debug-only public fixture configures EXACT outsider package: signer/permission still deny it.
        assertTrue(context.bindService(Intent().setComponent(ComponentName("cz.trety.seed", "cz.trety.seed.security.VerifierIpcFixtureService")), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(connected.await(10, TimeUnit.SECONDS))
            val provider = IProviderInference.Stub.asInterface(binder)
            assertEquals(Status.DENIED.ordinal, provider.openSession(1, Binder()).statusCode)
            assertEquals(Status.DENIED.ordinal, provider.closeSession(1, "spoofed-session").statusCode)
            val input = ParcelFileDescriptor.createPipe(); val output = ParcelFileDescriptor.createPipe()
            try {
                assertEquals(Status.DENIED.ordinal, provider.submit(InferenceRequest(1, "spoofed", "r", "g", "p", "m", 1, 1, 100), input[0], output[1]).statusCode)
                input[0].close(); output[1].close()
                val poll = android.system.StructPollfd().apply { fd = output[0].fileDescriptor; events = android.system.OsConstants.POLLIN.toShort() }
                assertTrue(android.system.Os.poll(arrayOf(poll), 2000) > 0)
                assertEquals(0, android.system.Os.read(output[0].fileDescriptor, ByteArray(1), 0, 1))
            } finally { input.forEach { it.close() }; output.forEach { it.close() } }
        } finally { context.unbindService(connection) }
    }
}
