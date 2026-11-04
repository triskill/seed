package cz.trety.seed.runtime

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Application-wide exclusion. Synchronous writers fail closed during maintenance. */
object RuntimeMaintenanceGate {
    private val monitor = Any()
    private val maintenance = Mutex()
    private val mutableActive = kotlinx.coroutines.flow.MutableStateFlow(false)
    val active: kotlinx.coroutines.flow.StateFlow<Boolean> = mutableActive
    private fun publishActive() { mutableActive.value = excluded || frozen }
    private var excluded = false
    private var writing = false
    private var writerThread: String? = null
    private var frozen = false
    private var runtimeOwned = false
    fun markRuntimeOwned() = synchronized(monitor) { runtimeOwned = true }
    fun markRuntimeStopped() = synchronized(monitor) { runtimeOwned = false }
    fun freezeWriters() = synchronized(monitor) { frozen = true; publishActive() }
    fun resumeWriters() = synchronized(monitor) { frozen = false; publishActive() }
    fun <T> withWriter(block: () -> T): T {
        synchronized(monitor) {
            check(!excluded && !frozen && !writing) {
                "Runtime writer or maintenance in progress (excluded=$excluded, frozen=$frozen, writing=$writing, owner=$writerThread)"
            }
            writing = true
            writerThread = Thread.currentThread().name
        }
        try { return block() } finally { synchronized(monitor) { writing = false; writerThread = null } }
    }
    /** Startup alone may wait for an ordinary writer, never for maintenance. */
    suspend fun <T> withStartupWriter(block: suspend () -> T): T {
        var admitted = false
        try {
            // The timeout bounds admission only, not process creation. Keep ownership in
            // the outer finally: timeout/cancellation can win immediately after acquire.
            val admission = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                while (!admitted) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    synchronized(monitor) {
                        check(!excluded && !frozen) { "Runtime maintenance in progress" }
                        if (!writing) {
                            writing = true
                            writerThread = Thread.currentThread().name
                            admitted = true
                        }
                    }
                    if (!admitted) kotlinx.coroutines.delay(10)
                }
                Unit
            }
            // Only our admission deadline is a launch failure. Parent cancellation
            // propagates unchanged, rather than being mistaken for a retryable error.
            check(admission != null) { "Timed out waiting for runtime writer" }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            return block()
        } finally {
            if (admitted) synchronized(monitor) { writing = false; writerThread = null }
        }
    }
    suspend fun <T> exclusive(allowFrozen: Boolean = false, block: suspend () -> T): T = maintenance.withLock {
        synchronized(monitor) {
            check(allowFrozen || (!frozen && !runtimeOwned)) { "Runtime may still be running; use Restore to stop it safely" }
            excluded = true
            publishActive()
        }
        try {
            // Never block Main behind IO/receipt handshakes. Existing admitted writers
            // finish before maintenance; new synchronous writers fail closed.
            while (synchronized(monitor) { writing }) kotlinx.coroutines.delay(10)
            synchronized(monitor) {
                check(allowFrozen || (!frozen && !runtimeOwned)) { "Runtime may still be running; use Restore to stop it safely" }
            }
            block()
        } finally { synchronized(monitor) { excluded = false; publishActive() } }
    }
}
