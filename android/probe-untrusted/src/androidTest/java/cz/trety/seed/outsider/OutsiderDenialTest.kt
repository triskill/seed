package cz.trety.seed.outsider

import android.content.*
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutsiderDenialTest {
    @Test fun wrongSignerCannotBind() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        assertEquals(PackageManager.SIGNATURE_NO_MATCH, pm.checkSignatures(context.packageName, "cz.trety.seed.runtime"))
        assertEquals(PackageManager.PERMISSION_DENIED, pm.checkPermission("cz.trety.seed.permission.RUNTIME_PROBE", context.packageName))
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) { fail("outsider connected") }
            override fun onServiceDisconnected(name: ComponentName) {}
        }
        try {
            val bound = context.bindService(Intent().setComponent(ComponentName("cz.trety.seed.runtime", "cz.trety.seed.probe.ProbeService")), connection, Context.BIND_AUTO_CREATE)
            if (bound) context.unbindService(connection)
            fail("signature-protected bind must throw SecurityException")
        } catch (_: SecurityException) { /* real unrelated APK denied by Android */ }
    }
}
