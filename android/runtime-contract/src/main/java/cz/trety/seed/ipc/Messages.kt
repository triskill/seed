package cz.trety.seed.ipc

import android.os.BadParcelableException
import android.os.Parcel
import android.os.Parcelable

/** Fixed field layout, no Bundle/map/extensions. V1 rejects appended unknown fields. */
private fun frame(out: Parcel, body: () -> Unit) {
    val start = out.dataPosition()
    out.writeInt(0)
    body()
    val end = out.dataPosition()
    out.setDataPosition(start); out.writeInt(end - start); out.setDataPosition(end)
}
private fun <T> decode(input: Parcel, body: () -> T): T {
    val start = input.dataPosition()
    val size = input.readInt()
    if (size !in 4..4096 || size > input.dataSize() - start) throw BadParcelableException("Invalid IPC frame")
    val result = body()
    if (input.dataPosition() != start + size) throw BadParcelableException("Unknown IPC fields")
    return result
}
private fun Parcel.id(max: Int = Limits.ID_CHARS): String {
    val value = readString() ?: throw BadParcelableException("Missing IPC identifier")
    if (value.length > max) throw BadParcelableException("Oversized IPC identifier")
    return value
}

/** Native-only response for one OpenRouter model. Never forward the grant or session to Pi. */
class SessionApproval(
    val version: Int, val sessionId: String, val grantId: String, val modelId: String,
    val contextWindow: Int, val maxTokens: Int, val expiresAtElapsed: Long,
) : Parcelable {
    private fun wellFormed() = version == Limits.VERSION && Limits.id(sessionId) && Limits.id(grantId) &&
        Limits.model(modelId) && MODEL.matches(modelId) && contextWindow in 1..8388608 &&
        maxTokens in 1..minOf(32768, contextWindow) && expiresAtElapsed > 0

    fun validFor(session: String, now: Long) = wellFormed() && sessionId == session && now >= 0 &&
        expiresAtElapsed - now in 1..Limits.INFERENCE_MILLIS

    override fun writeToParcel(out: Parcel, flags: Int) = frame(out) {
        out.writeInt(version); out.writeString(sessionId); out.writeString(grantId); out.writeString(modelId)
        out.writeInt(contextWindow); out.writeInt(maxTokens); out.writeLong(expiresAtElapsed)
    }
    override fun describeContents() = 0
    override fun toString() = "SessionApproval(redacted)"
    companion object {
        private const val PART = "[A-Za-z0-9][A-Za-z0-9._-]*"
        private val MODEL = Regex("$PART(?:/$PART)*(?::$PART)?")
        @JvmField val CREATOR = object : Parcelable.Creator<SessionApproval> {
            override fun createFromParcel(input: Parcel) = decode(input) {
                val result = SessionApproval(input.readInt(), input.id(), input.id(), input.id(Limits.MODEL_CHARS),
                    input.readInt(), input.readInt(), input.readLong())
                if (!result.wellFormed()) throw BadParcelableException("Invalid approval")
                result
            }
            override fun newArray(size: Int) = arrayOfNulls<SessionApproval>(size)
        }
    }
}

class RuntimeRequest(val version: Int, val sessionId: String, val action: Int) : Parcelable {
    fun validate(): Status = when {
        version != Limits.VERSION -> Status.VERSION_MISMATCH
        !Limits.id(sessionId) || action !in RuntimeAction.values().indices -> Status.MALFORMED
        else -> Status.OK
    }
    override fun writeToParcel(out: Parcel, flags: Int) = frame(out) { out.writeInt(version); out.writeString(sessionId); out.writeInt(action) }
    override fun describeContents() = 0
    override fun toString() = "RuntimeRequest(redacted)"
    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<RuntimeRequest> {
            override fun createFromParcel(input: Parcel) = decode(input) { RuntimeRequest(input.readInt(), input.id(), input.readInt()) }
            override fun newArray(size: Int) = arrayOfNulls<RuntimeRequest>(size)
        }
    }
}

class InferenceRequest(
    val version: Int, val sessionId: String, val requestId: String, val grantId: String,
    val providerId: String, val modelId: String, val inputBytes: Long, val outputBytes: Long,
    val timeoutMillis: Long,
) : Parcelable {
    fun validate(): Status = validate(0, Limits.INPUT_BYTES, Limits.WORK_MILLIS)
    internal fun validateInference(): Status = validate(1, Limits.INFERENCE_INPUT_BYTES.toLong(), Limits.INFERENCE_MILLIS)
    private fun validate(minInput: Long, maxInput: Long, maxMillis: Long): Status = when {
        version != Limits.VERSION -> Status.VERSION_MISMATCH
        listOf(sessionId, requestId, grantId, providerId).any { !Limits.id(it) } || !Limits.model(modelId) -> Status.MALFORMED
        inputBytes < minInput || outputBytes < 1 || timeoutMillis < 1 -> Status.MALFORMED
        inputBytes > maxInput || outputBytes > Limits.OUTPUT_BYTES || timeoutMillis > maxMillis -> Status.LIMIT_EXCEEDED
        else -> Status.OK
    }
    override fun writeToParcel(out: Parcel, flags: Int) = frame(out) {
        out.writeInt(version)
        listOf(sessionId, requestId, grantId, providerId, modelId).forEach(out::writeString)
        out.writeLong(inputBytes); out.writeLong(outputBytes); out.writeLong(timeoutMillis)
    }
    override fun describeContents() = 0
    override fun toString() = "InferenceRequest(redacted)"
    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<InferenceRequest> {
            override fun createFromParcel(input: Parcel) = decode(input) { InferenceRequest(input.readInt(), input.id(), input.id(), input.id(), input.id(), input.id(Limits.MODEL_CHARS), input.readLong(), input.readLong(), input.readLong()) }
            override fun newArray(size: Int) = arrayOfNulls<InferenceRequest>(size)
        }
    }
}

/** Status only: never exception text, provider bodies, paths or secrets. UID is kernel-observed. */
class IpcResult(val statusCode: Int, val sessionId: String = "", val callerUid: Int = -1) : Parcelable {
    constructor(status: Status, sessionId: String = "", callerUid: Int = -1) : this(status.ordinal, sessionId, callerUid)
    override fun writeToParcel(out: Parcel, flags: Int) = frame(out) { out.writeInt(statusCode); out.writeString(sessionId); out.writeInt(callerUid) }
    override fun describeContents() = 0
    override fun toString() = "IpcResult(status=$statusCode)"
    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<IpcResult> {
            override fun createFromParcel(input: Parcel) = decode(input) {
                val status = input.readInt()
                if (status !in Status.values().indices) throw BadParcelableException("Invalid result status")
                IpcResult(status, input.id(), input.readInt())
            }
            override fun newArray(size: Int) = arrayOfNulls<IpcResult>(size)
        }
    }
}
