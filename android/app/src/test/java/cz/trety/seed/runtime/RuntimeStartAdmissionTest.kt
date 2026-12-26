package cz.trety.seed.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class RuntimeStartAdmissionTest {
    @Test fun extractionMaintenanceBindingHandsOffToOneNormalStartWithoutRebinding() {
        val adapter = RecordingAdapter()
        val gate = RuntimeStartupGate { adapter.request(maintenance = false) }
        val extracting = BootState.Extracting(ExtractionProgress.Finished)
        gate.update(extracting)
        if (shouldBindMaintenance(extracting, true)) adapter.request(maintenance = true)
        adapter.accepted = true
        adapter.health = HealthState.Polling(7) // Detect an accidental Unknown reset, too.
        val liveObserver = adapter.observer
        val liveBinder = adapter.binder
        val observedHealth = adapter.health

        // BootController publishes Ready while exclusive maintenance is still active.
        gate.update(BootState.Ready)
        if (shouldBindMaintenance(BootState.Ready, true)) adapter.request(maintenance = true)
        gate.update(BootState.Ready)
        if (shouldBindMaintenance(BootState.Ready, false)) adapter.request(maintenance = true)
        gate.update(BootState.Ready)

        assertEquals(listOf(true, false), adapter.starts)
        assertEquals(1, adapter.binds)
        assertEquals(1, adapter.clears)
        assertEquals(1, adapter.timeoutArms)
        assertSame(liveObserver, adapter.observer)
        assertSame(liveBinder, adapter.binder)
        assertSame(observedHealth, adapter.health)
        assertEquals(2, adapter.permissionChecks)
    }

    @Test fun stoppedOrDestroyedActivitiesIgnoreEveryRequest() {
        for (binding in listOf(false, true)) for (maintenance in listOf(false, true)) {
            assertEquals(RuntimeStartAdmission.IGNORE, runtimeStartAdmission(false, false, binding, maintenance))
            assertEquals(RuntimeStartAdmission.IGNORE, runtimeStartAdmission(true, true, binding, maintenance))
            assertEquals(RuntimeStartAdmission.IGNORE, runtimeStartAdmission(false, true, binding, maintenance))
        }
    }

    @Test fun noBindingStartsAndBindsForEitherIntent() {
        for (maintenance in listOf(false, true)) {
            assertEquals(RuntimeStartAdmission.START_AND_BIND, runtimeStartAdmission(true, false, false, maintenance))
        }
    }

    @Test fun existingNormalBindingStillAllowsStartOnly() {
        assertEquals(RuntimeStartAdmission.START_ONLY, runtimeStartAdmission(true, false, true, false))
        assertEquals(RuntimeStartAdmission.IGNORE, runtimeStartAdmission(true, false, true, true))
    }

    @Test fun registeredButNotYetAcceptedBindingAllowsNormalStartOnly() {
        val adapter = RecordingAdapter()
        adapter.request(maintenance = true)
        assertFalse(adapter.accepted)
        adapter.request(maintenance = false)
        assertEquals(listOf(true, false), adapter.starts)
        assertEquals(1, adapter.binds)
        assertEquals(1, adapter.timeoutArms)
    }

    @Test fun rejectedBindingCanRetryWithANewBinding() {
        val adapter = RecordingAdapter()
        adapter.request(maintenance = false)
        adapter.registered = false // Android bindService rejected; adapter releases registration.
        adapter.request(maintenance = false)
        assertEquals(2, adapter.binds)
        assertEquals(listOf(false, false), adapter.starts)
    }

    @Test fun failedStartOnlyLeavesBindingAndObserversAvailableForRetry() {
        val adapter = RecordingAdapter()
        adapter.request(maintenance = true)
        adapter.accepted = true
        val observer = adapter.observer
        val binder = adapter.binder
        adapter.startFails = true
        adapter.request(maintenance = false)
        adapter.startFails = false
        adapter.request(maintenance = false)
        assertEquals(listOf(true, false, false), adapter.starts)
        assertEquals(1, adapter.binds)
        assertEquals(1, adapter.clears)
        assertSame(observer, adapter.observer)
        assertSame(binder, adapter.binder)
        assertEquals(3, adapter.permissionChecks)
    }

    @Test fun failedInitialStartDoesNotRegisterBindingAndCanRetry() {
        val adapter = RecordingAdapter()
        adapter.startFails = true
        adapter.request(maintenance = false)
        assertFalse(adapter.registered)
        assertEquals(0, adapter.binds)
        adapter.startFails = false
        adapter.request(maintenance = false)
        assertEquals(1, adapter.binds)
        assertEquals(2, adapter.permissionChecks)
    }

    /** Records adapter effects; the admission decision and Ready gate are production code.
     * Android calls, binder survival, and exception handling still require adapter review.
     */
    private class RecordingAdapter {
        var registered = false
        var accepted = false
        var startFails = false
        val starts = mutableListOf<Boolean>()
        var binds = 0
        var clears = 0
        var timeoutArms = 0
        var permissionChecks = 0
        var observer = Any()
        var binder = Any()
        var health: HealthState = HealthState.Unknown

        fun request(maintenance: Boolean) {
            val admission = runtimeStartAdmission(true, false, registered || accepted, maintenance)
            if (admission == RuntimeStartAdmission.IGNORE) return
            if (admission == RuntimeStartAdmission.START_AND_BIND) {
                clears++
                observer = Any()
                binder = Any()
                health = HealthState.Unknown
            }
            try {
                starts += maintenance
                if (startFails) return
                if (admission == RuntimeStartAdmission.START_ONLY) return
                registered = true
                binds++
                timeoutArms++
            } finally {
                permissionChecks++
            }
        }
    }
}
