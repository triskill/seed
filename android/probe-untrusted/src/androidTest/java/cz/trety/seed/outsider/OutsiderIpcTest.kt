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
            provider.submit(InferenceRequest(1, "spoofed", "r", "g", "p", "m", 1, 1, 100)).use { channel ->
                assertEquals(Status.DENIED.ordinal, channel.statusCode)
                assertNull(channel.inputWrite); assertNull(channel.outputRead)
            }
        } finally { context.unbindService(connection) }
    }
}
