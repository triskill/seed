package cz.trety.seed.security

import android.content.*
import android.content.pm.PackageManager
import android.os.*
import cz.trety.seed.probe.ProbeProtocol
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class RuntimeUidIsolationTest {
    @Test fun separateUidBoundary() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val info = try { pm.getPackageInfo("cz.trety.seed.runtime", 0) }
            catch (_: PackageManager.NameNotFoundException) { null }
        assertNotNull("separate UID companion must be installed", info)
        assertNull(info!!.sharedUserId)
        assertNull(pm.getPackageInfo(context.packageName, 0).sharedUserId)
        assertNotEquals(Process.myUid(), info.applicationInfo!!.uid)
        val canary = File(context.filesDir, ProbeProtocol.CANARY)
        canary.writeText("synthetic-canary-only")
        val ready = CountDownLatch(1)
        var remote: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { remote = service; ready.countDown() }
            override fun onServiceDisconnected(name: ComponentName) { remote = null }
        }
        var bound = false
        try {
            bound = context.bindService(Intent().setComponent(ComponentName("cz.trety.seed.runtime", "cz.trety.seed.probe.ProbeService")), connection, Context.BIND_AUTO_CREATE)
            assertTrue("probe binding", bound)
            assertTrue("probe connection", ready.await(10, TimeUnit.SECONDS))
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ProbeProtocol.TOKEN)
                assertTrue(remote!!.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0))
                reply.readException()
                val result = reply.readBundle(javaClass.classLoader)!!
                android.util.Log.i("ProviderIsolation", "caller=${result.getInt("callerUid")} service=${result.getInt("serviceUid")} errno=${result.getInt("canaryErrno")} child=${result.getBoolean("childOk")} guest=${result.getBoolean("guestOk")}")
                assertEquals(canary.path, result.getString("canaryPath"))
                assertEquals("synthetic-canary-only", canary.readText())
                assertEquals(Process.myUid(), result.getInt("callerUid"))
                assertEquals(info.applicationInfo!!.uid, result.getInt("serviceUid"))
                assertTrue(result.toString(), result.getBoolean("canaryDenied"))
                assertTrue(result.toString(), result.getBoolean("childOk"))
                if (Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
                    assertTrue(result.toString(), result.getBoolean("guestOk"))
                }
            } finally { data.recycle(); reply.recycle() }
        } finally {
            if (bound) context.unbindService(connection)
            canary.delete()
        }
    }
}
