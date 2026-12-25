package cz.trety.seed.ipc

import android.os.BadParcelableException
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable

/** SDK AIDL generator does not emit enforceNoDataAvail for minSdk 26. Decode exactly once.
 * Inference accepts metadata ONLY. Any appended FDs are unknown fields; framework releases the
 * transaction Parcel's references without this endpoint unmarshalling/using their descriptors.
 */
internal object StrictTransactions {
    private fun begin(data: Parcel, descriptor: String, flags: Int) {
        if (data.dataSize() > 8192 || flags and IBinder.FLAG_ONEWAY != 0) throw BadParcelableException("Invalid IPC transaction")
        data.enforceInterface(descriptor)
    }
    private fun end(data: Parcel) { if (data.dataAvail() != 0) throw BadParcelableException("Unknown IPC transaction fields") }
    private fun <T> typed(data: Parcel, creator: Parcelable.Creator<T>): T? = when (data.readInt()) {
        0 -> null
        1 -> creator.createFromParcel(data)
        else -> throw BadParcelableException("Invalid IPC presence marker")
    }
    private fun reply(reply: Parcel?, result: IpcResult): Boolean {
        if (reply == null) throw BadParcelableException("Missing IPC reply")
        reply.writeNoException(); reply.writeInt(1); result.writeToParcel(reply, 0)
        return true
    }
    fun runtime(endpoint: IRuntimeControl, code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean? {
        val method = code - IBinder.FIRST_CALL_TRANSACTION
        if (method !in 0..2) return null
        begin(data, "cz.trety.seed.ipc.IRuntimeControl", flags)
        val result = when (method) {
            0 -> { val version = data.readInt(); val owner = data.readStrongBinder(); end(data); endpoint.openSession(version, owner) }
            1 -> { val request = typed(data, RuntimeRequest.CREATOR); end(data); endpoint.execute(request) }
            else -> { val version = data.readInt(); val id = data.readString(); end(data); endpoint.closeSession(version, id) }
        }
        return reply(reply, result)
    }
    fun provider(endpoint: IProviderInference, code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean? {
        val method = code - IBinder.FIRST_CALL_TRANSACTION
        if (method !in 0..4) return null
        begin(data, "cz.trety.seed.ipc.IProviderInference", flags)
        if (method == 4) {
            val version = data.readInt(); val id = data.readString(); end(data)
            if (reply == null) throw BadParcelableException("Missing IPC reply")
            val approval = endpoint.readApproval(version, id)
            reply.writeNoException(); reply.writeInt(if (approval == null) 0 else 1)
            approval?.writeToParcel(reply, 0)
            return true
        }
        if (method == 1) {
            val request = typed(data, InferenceRequest.CREATOR)
            end(data)
            if (reply == null) throw BadParcelableException("Missing IPC reply")
            val channel = endpoint.submit(request)
            try {
                reply.writeNoException(); reply.writeInt(1)
                channel.writeToParcel(reply, Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
            } catch (e: Exception) {
                channel.abort(); throw e
            } finally { channel.close() }
            return true
        }
        val result = when (method) {
            0 -> { val version = data.readInt(); val owner = data.readStrongBinder(); end(data); endpoint.openSession(version, owner) }
            2 -> { val version = data.readInt(); val id = data.readString(); val request = data.readString(); end(data); endpoint.cancel(version, id, request) }
            else -> { val version = data.readInt(); val id = data.readString(); end(data); endpoint.closeSession(version, id) }
        }
        return reply(reply, result)
    }
}
