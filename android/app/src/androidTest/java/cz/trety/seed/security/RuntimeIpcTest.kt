package cz.trety.seed.security

import android.content.*
import android.os.*
import androidx.test.platform.app.InstrumentationRegistry
import cz.trety.seed.ipc.*
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RuntimeIpcTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private inner class Binding(pkg: String, name: String) : Closeable {
        private val connected = CountDownLatch(1)
        lateinit var binder: IBinder
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { binder = service; connected.countDown() }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        init {
            assertTrue("authenticated lifecycle endpoint must exist", context.bindService(Intent().setComponent(ComponentName(pkg, name)), connection, Context.BIND_AUTO_CREATE))
            check(connected.await(10, TimeUnit.SECONDS))
        }
        override fun close() = context.unbindService(connection)
    }
    @Test fun authenticatedLifecycleEndpointExists() {
        Binding("cz.trety.seed.runtime", "cz.trety.seed.probe.RuntimeIpcFixtureService").use {
            val control = IRuntimeControl.Stub.asInterface(it.binder)
            assertEquals(Status.VERSION_MISMATCH.ordinal, control.openSession(999, Binder()).statusCode)
            val session = control.openSession(1, Binder())
            assertEquals(Status.OK.ordinal, session.statusCode)
            assertEquals(context.applicationInfo.uid, session.callerUid)
            assertNotEquals(context.applicationInfo.uid, context.packageManager.getApplicationInfo("cz.trety.seed.runtime", 0).uid)
            assertEquals(Status.MALFORMED.ordinal, control.execute(RuntimeRequest(1, session.sessionId, 999)).statusCode)
            for (action in RuntimeAction.values()) assertEquals(Status.UNAVAILABLE.ordinal, control.execute(RuntimeRequest(1, session.sessionId, action.ordinal)).statusCode)
            assertEquals(Status.OK.ordinal, control.closeSession(1, session.sessionId).statusCode)
            assertEquals(Status.SESSION_EXPIRED.ordinal, control.execute(RuntimeRequest(1, session.sessionId, 0)).statusCode)
            val reconnect = control.openSession(1, Binder())
            assertNotEquals(session.sessionId, reconnect.sessionId)
            control.closeSession(1, reconnect.sessionId)
        }
    }
    @Test fun realOwnerDeathRetiresSessionWithoutResurrection() {
        Binding("cz.trety.seed.runtime", "cz.trety.seed.probe.RuntimeIpcFixtureService").use { endpoint ->
            val control = IRuntimeControl.Stub.asInterface(endpoint.binder)
            lateinit var old: String
            Binding(context.packageName, "cz.trety.seed.security.DeathTokenFixtureService").use { owner ->
                val dead = CountDownLatch(1)
                owner.binder.linkToDeath({ dead.countDown() }, 0)
                old = control.openSession(1, owner.binder).sessionId
                assertTrue(Limits.id(old))
                val data = Parcel.obtain()
                try { owner.binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY) } finally { data.recycle() }
                assertTrue("real owner process must die", dead.await(5, TimeUnit.SECONDS))
                val deadline = SystemClock.elapsedRealtime() + 5000
                var result: Int
                do { result = control.execute(RuntimeRequest(1, old, 0)).statusCode } while (result != Status.SESSION_EXPIRED.ordinal && SystemClock.elapsedRealtime() < deadline)
                assertEquals(Status.SESSION_EXPIRED.ordinal, result)
            }
            val fresh = control.openSession(1, Binder())
            assertNotEquals(old, fresh.sessionId)
            assertEquals(Status.SESSION_EXPIRED.ordinal, control.execute(RuntimeRequest(1, old, 0)).statusCode)
            control.closeSession(1, fresh.sessionId)
        }
    }
    @Test fun sameSignerWrongPackageCannotCallInferenceEvenWithPermission() {
        Binding(context.packageName, "cz.trety.seed.security.InferenceIpcFixtureService").use {
            val inference = IProviderInference.Stub.asInterface(it.binder)
            assertEquals(Status.DENIED.ordinal, inference.openSession(1, Binder()).statusCode)
        }
    }
    @Test fun appendedTransactionFieldsAreRejected() {
        Binding("cz.trety.seed.runtime", "cz.trety.seed.probe.RuntimeIpcFixtureService").use {
            val data = Parcel.obtain(); val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken("cz.trety.seed.ipc.IRuntimeControl")
                data.writeInt(1); data.writeStrongBinder(Binder()); data.writeString("spoofed-package")
                assertTrue(it.binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0))
                try { reply.readException(); fail("unknown trailing transaction field accepted") } catch (_: BadParcelableException) {}
            } finally { data.recycle(); reply.recycle() }
        }
    }
    @Test fun malformedParcelableFramesAndAppendedFieldsAreRejected() {
        for (size in listOf(-1, 3, 4097)) {
            val parcel = Parcel.obtain()
            try {
                parcel.writeInt(size); parcel.setDataPosition(0)
                try { RuntimeRequest.CREATOR.createFromParcel(parcel); fail("invalid size accepted") } catch (_: BadParcelableException) {}
            } finally { parcel.recycle() }
        }
        val parcel = Parcel.obtain()
        try {
            RuntimeRequest(1, "session", 0).writeToParcel(parcel, 0)
            parcel.writeInt(1234)
            val end = parcel.dataPosition()
            parcel.setDataPosition(0); parcel.writeInt(end); parcel.setDataPosition(0)
            try { RuntimeRequest.CREATOR.createFromParcel(parcel); fail("unknown fields accepted") } catch (_: BadParcelableException) {}
        } finally { parcel.recycle() }
    }
}
