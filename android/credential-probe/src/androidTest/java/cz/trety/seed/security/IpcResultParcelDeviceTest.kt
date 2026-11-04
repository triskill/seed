package cz.trety.seed.security

import android.os.BadParcelableException
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import cz.trety.seed.ipc.IpcResult
import cz.trety.seed.ipc.Status
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated probe only: actual platform Parcel, no services, credentials or original-app IO. */
@RunWith(AndroidJUnit4::class)
class IpcResultParcelDeviceTest {
    private fun decode(code: Int, check: (IpcResult) -> Unit) {
        val parcel = Parcel.obtain()
        try {
            IpcResult(code, "session", 123).writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            check(IpcResult.CREATOR.createFromParcel(parcel))
        } finally { parcel.recycle() }
    }
    @Test fun rejectsUnknownNegativeAndLargeStatuses() {
        for (code in listOf(Int.MIN_VALUE, -1, Status.values().size, Int.MAX_VALUE)) {
            try { decode(code) { fail("unknown status accepted") }; fail("missing rejection") }
            catch (_: BadParcelableException) { }
        }
    }
    @Test fun everyKnownStatusRoundTrips() {
        Status.values().forEach { status ->
            decode(status.ordinal) {
                assertEquals(status.ordinal, it.statusCode)
                assertEquals("session", it.sessionId)
                assertEquals(123, it.callerUid)
            }
        }
    }
}
