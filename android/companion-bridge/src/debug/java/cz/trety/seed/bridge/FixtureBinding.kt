package cz.trety.seed.bridge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import cz.trety.seed.ipc.IProviderInference
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Debug-only, one binding for the disposable client's runtime. No configurable service,
 * automatic session, or implicit reconnection. Call connect/stop/destroy off the main thread. */
class FixtureBinding private constructor(private val context: Context) {
    companion object {
        private const val CLIENT = "cz.trety.seed.fixture.client"
        private const val SERVER = "cz.trety.seed.fixture.server"
        private val occupied = AtomicBoolean()

        fun acquire(context: Context): FixtureBinding {
            val app = context.applicationContext
            check(Build.VERSION.SDK_INT >= 30 && app.packageName == CLIENT && app.applicationInfo.uid == Process.myUid())
            check(occupied.compareAndSet(false, true))
            return FixtureBinding(app)
        }
    }

    private val connector = AndroidConnector()
    private val binding = InferenceBinding(connector)
    private val destroyed = AtomicBoolean()
    private var sessions: CompanionSessionOwner? = null

    val owner: CompanionSessionOwner get() {
        checkNotNull(binding.peer)
        return checkNotNull(sessions)
    }

    fun connect(timeoutMillis: Long) = binding.connect(timeoutMillis)
    fun stop(timeoutMillis: Long) = binding.stop(timeoutMillis)

    /** Explicit fixture attempt only after owner.stop confirmed the previous session
     * and its managed workers. This does not account for arbitrary same-UID callers. */
    fun replace(timeoutMillis: Long): File? {
        if (binding.peer == null) return null
        return sessions?.replace(timeoutMillis)
    }

    /** Final runtime teardown only, after confirmed guest exit and binding cleanup. */
    fun destroy(): Boolean {
        if (!binding.stopped || !destroyed.compareAndSet(false, true)) return false
        if (sessions?.destroy() == false) return false
        occupied.set(false)
        return true
    }

    private inner class AndroidConnector : ServiceConnector<IBinder>, ServiceConnection, IBinder.DeathRecipient {
        override val policy = ServicePolicy(CLIENT, SERVER, "$SERVER.BrokerService", "$SERVER.INFER", 1)
        private val component = ComponentName(policy.server, policy.service)
        @Volatile private lateinit var events: BindingEvents<IBinder>
        private var watched: IBinder? = null

        override fun elapsed() = SystemClock.elapsedRealtime()
        override fun inspect() = policy.inspect(context)
        override fun bind(events: BindingEvents<IBinder>): Boolean {
            this.events = events
            return context.bindService(Intent().setComponent(component), this, Context.BIND_AUTO_CREATE)
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (name != component || service is Binder) events.lost() else events.connected(service)
        }
        override fun onNullBinding(name: ComponentName) = events.lost()
        override fun onServiceDisconnected(name: ComponentName) = events.lost()
        override fun onBindingDied(name: ComponentName) = events.lost()
        override fun binderDied() = events.lost()

        // Trust the explicitly verified service to return its own endpoint. Descriptor
        // and death checks do not independently attest a forwarded Binder's origin.
        override fun watch(peer: IBinder): Boolean {
            if (peer.interfaceDescriptor != IProviderInference::class.java.name) return false
            peer.linkToDeath(this, 0)
            watched = peer
            if (!peer.isBinderAlive) return false
            sessions = CompanionSessionOwner(context, IProviderInference.Stub.asInterface(peer)) { binding.peer === peer }
            return true
        }

        override fun retire() = sessions?.detach() ?: true
        override fun unbind() {
            try {
                watched?.let { check(it.unlinkToDeath(this, 0) || !it.isBinderAlive) }
            } finally {
                context.unbindService(this)
            }
        }
    }
}
