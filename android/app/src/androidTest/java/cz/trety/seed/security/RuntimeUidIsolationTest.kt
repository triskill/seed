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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class RuntimeUidIsolationTest {
    @Test fun separateUidBoundary() = verifyBoundary(1)
    @Test fun concurrentTransactionsHaveIndependentCleanedRoots() = verifyBoundary(2)
    @Test fun preexistingCanaryIsPreserved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val canary = File(context.filesDir, ProbeProtocol.CANARY)
        check(canary.createNewFile()) { "test fixture collision; existing file left untouched" }
        try {
            canary.writeText("preexisting-synthetic-file")
            try {
                verifyBoundary(1)
                fail("collision must fail before writing or binding")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.toString(), expected.message!!.contains("canary collision"))
            }
            assertEquals("preexisting-synthetic-file", canary.readText())
        } finally { check(canary.delete()) }
    }

    private fun verifyBoundary(calls: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val info = try { pm.getPackageInfo("cz.trety.seed.runtime", 0) }
            catch (_: PackageManager.NameNotFoundException) { null }
        assertNotNull("separate UID companion must be installed", info)
        assertNull(info!!.sharedUserId)
        assertNull(pm.getPackageInfo(context.packageName, 0).sharedUserId)
        assertNotEquals(Process.myUid(), info.applicationInfo!!.uid)
        val canary = File(context.filesDir, ProbeProtocol.CANARY)
        val ready = CountDownLatch(1)
        var remote: IBinder? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { remote = service; ready.countDown() }
            override fun onServiceDisconnected(name: ComponentName) { remote = null }
        }
        val executor = Executors.newFixedThreadPool(calls)
        var bound = false
        var created = false
        try {
            // Never overwrite or remove a preexisting file, even after another assertion fails.
            created = canary.createNewFile()
            check(created) { "canary collision; existing file left untouched" }
            canary.writeText("synthetic-canary-only")
            bound = context.bindService(Intent().setComponent(ComponentName("cz.trety.seed.runtime", "cz.trety.seed.probe.ProbeService")), connection, Context.BIND_AUTO_CREATE)
            assertTrue("probe binding", bound)
            assertTrue("probe connection", ready.await(10, TimeUnit.SECONDS))
            val start = CountDownLatch(1)
            val futures = (1..calls).map {
                executor.submit<Bundle> {
                    check(start.await(10, TimeUnit.SECONDS))
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    try {
                        data.writeInterfaceToken(ProbeProtocol.TOKEN)
                        assertTrue(remote!!.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0))
                        reply.readException()
                        reply.readBundle(javaClass.classLoader)!!
                    } finally { data.recycle(); reply.recycle() }
                }
            }
            start.countDown()
            val results = futures.map { it.get(240, TimeUnit.SECONDS) }
            for (result in results) {
                android.util.Log.i("ProviderIsolation", "caller=${result.getInt("callerUid")} service=${result.getInt("serviceUid")} errno=${result.getInt("canaryErrno")} child=${result.getBoolean("childOk")} guest=${result.getBoolean("guestOk")} root=${result.getString("runtimeId")} cleaned=${result.getBoolean("runtimeCleaned")}")
                assertEquals(canary.path, result.getString("canaryPath"))
                assertEquals("synthetic-canary-only", canary.readText())
                assertEquals(Process.myUid(), result.getInt("callerUid"))
                assertEquals(info.applicationInfo!!.uid, result.getInt("serviceUid"))
                assertTrue(result.toString(), result.getBoolean("canaryDenied"))
                assertTrue(result.toString(), result.getBoolean("childOk"))
                // Every packaged architecture must execute its guest, never silently skip.
                assertTrue(result.toString(), result.getBoolean("guestOk"))
                assertTrue("per-call runtime cleanup must be confirmed", result.getBoolean("runtimeCleaned"))
                assertNotNull(result.getString("runtimeId"))
            }
            assertEquals("distinct per-call roots", calls, results.map { it.getString("runtimeId") }.toSet().size)
        } finally {
            executor.shutdownNow()
            check(executor.awaitTermination(10, TimeUnit.SECONDS)) { "Binder test workers did not finish" }
            if (bound) context.unbindService(connection)
            if (created) check(canary.delete()) { "could not remove owned canary" }
        }
    }
}
