package cz.trety.seed.ipc

import android.os.BadParcelableException
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Parcelable
import java.io.Closeable

/** Only client input-WRITE and output-READ ends. Never server ends, paths, or credentials.
 * The receiver owns decoded ends. RETURN_VALUE marshalling transfers both ends then closes both
 * sender-local copies. Failed marshalling cancels the associated work and closes partial copies.
 */
class InferenceChannel internal constructor(
    val statusCode: Int,
    val inputWrite: ParcelFileDescriptor? = null,
    val outputRead: ParcelFileDescriptor? = null,
    private val abandon: (() -> Unit)? = null,
) : Parcelable, Closeable {
    constructor(status: Status) : this(status.ordinal) { require(status != Status.OK) }
    internal fun abort() { try { abandon?.invoke() } finally { close() } }
    @Synchronized override fun close() { try { inputWrite?.close() } finally { outputRead?.close() } }
    @Synchronized override fun writeToParcel(out: Parcel, flags: Int) {
        try {
            val start = out.dataPosition()
            out.writeInt(0); out.writeInt(statusCode)
            // Do not pass RETURN_VALUE to each PFD independently: transfer/cleanup is atomic here.
            out.writeInt(if (inputWrite == null) 0 else 1); inputWrite?.writeToParcel(out, 0)
            out.writeInt(if (outputRead == null) 0 else 1); outputRead?.writeToParcel(out, 0)
            val end = out.dataPosition()
            out.setDataPosition(start); out.writeInt(end - start); out.setDataPosition(end)
        } catch (e: Exception) {
            abort()
            throw e
        } finally {
            if (flags and Parcelable.PARCELABLE_WRITE_RETURN_VALUE != 0) close()
        }
    }
    override fun describeContents() = if (inputWrite != null || outputRead != null) Parcelable.CONTENTS_FILE_DESCRIPTOR else 0
    override fun toString() = "InferenceChannel(status=$statusCode)"
    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<InferenceChannel> {
            override fun createFromParcel(input: Parcel): InferenceChannel {
                var writer: ParcelFileDescriptor? = null
                var reader: ParcelFileDescriptor? = null
                try {
                    val start = input.dataPosition()
                    if (input.dataAvail() < 4) throw BadParcelableException("Missing channel frame")
                    val size = input.readInt()
                    if (size !in 16..4096 || size > input.dataSize() - start) throw BadParcelableException("Invalid channel frame")
                    val end = start + size
                    fun int(): Int {
                        if (input.dataPosition() > end - 4) throw BadParcelableException("Missing channel metadata")
                        return input.readInt()
                    }
                    val status = int()
                    if (status !in Status.values().indices) throw BadParcelableException("Invalid channel status")
                    fun fd(): ParcelFileDescriptor? = when (int()) {
                        0 -> null
                        1 -> ParcelFileDescriptor.CREATOR.createFromParcel(input)
                        else -> throw BadParcelableException("Invalid channel presence")
                    }
                    writer = fd(); reader = fd()
                    if (input.dataPosition() != end ||
                        (status == Status.OK.ordinal && (writer == null || reader == null)) ||
                        (status != Status.OK.ordinal && (writer != null || reader != null))) {
                        throw BadParcelableException("Invalid channel fields")
                    }
                    return InferenceChannel(status, writer, reader)
                } catch (_: Exception) {
                    try { writer?.close() } finally { reader?.close() }
                    throw BadParcelableException("Invalid channel frame")
                }
            }
            override fun newArray(size: Int) = arrayOfNulls<InferenceChannel>(size)
        }
    }
}
