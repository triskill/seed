package cz.trety.seed.security

import android.app.Service
import android.content.Intent
import android.os.*
import cz.trety.seed.ipc.*

/** Debug-only fixed byte-copy fixture. Production endpoint remains UNAVAILABLE. */
class InferenceIpcFixtureService : Service() {
    private lateinit var endpoint: ProviderInferenceEndpoint
    private val transport = BoundedPipeTransport()
    private val results = FixtureGenerationResult()
    private var transfer: BoundedPipeTransport.Transfer? = null
    override fun onCreate() { super.onCreate(); endpoint = ProviderInferenceEndpoint(CallerVerifier(this)::verify) }
    private val fixture = object : Binder() {
        @Synchronized override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            // Authenticate the current Binder caller before allocation, every operation.
            CallerVerifier(this@InferenceIpcFixtureService).verify()
            data.enforceInterface("cz.trety.seed.DEBUG_FIXED_TRANSPORT")
            require(flags and FLAG_ONEWAY == 0)
            val response = requireNotNull(reply)
            when (code) {
                FIRST_CALL_TRANSACTION -> {
                    val mode = data.readInt()
                    require(mode in 0..3 && data.dataAvail() == 0)
                    // Supersede before cancellation: an old callback can run immediately.
                    val completed = results.begin()
                    transfer?.cancel()
                    val opened = transport.open(Limits.INPUT_BYTES, Limits.OUTPUT_BYTES,
                        if (mode == 1 || mode == 3) 500 else 5000) { completed(it.ordinal) }
                    transfer = opened
                    try {
                        response.writeNoException(); response.writeInt(Process.myUid())
                        opened.channel.writeToParcel(response, Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
                    } catch (e: Exception) {
                        opened.cancel(); throw e
                    } finally { opened.channel.close() }
                }
                FIRST_CALL_TRANSACTION + 1 -> {
                    require(data.dataAvail() == 0)
                    response.writeNoException(); response.writeInt(results.read())
                }
                FIRST_CALL_TRANSACTION + 2 -> {
                    require(data.dataAvail() == 0)
                    transfer?.cancel()
                    response.writeNoException(); response.writeInt(0)
                }
                else -> return false
            }
            return true
        }
    }
    override fun onBind(intent: Intent) = if (intent.action == "cz.trety.seed.DEBUG_FIXED_TRANSPORT") fixture else endpoint
    override fun onDestroy() { transport.close(); endpoint.close(); super.onDestroy() }
}
