package cz.trety.seed.ipc

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import java.io.Closeable
import java.io.IOException

/** Private worker interface. Only the worker closes admitted IO; connected and cancel
 * may race with it from the broker watchdog. No server descriptor crosses Binder. */
interface InferenceStream : Closeable {
    fun connected(): Boolean
    fun read(buffer: ByteArray): Int
    fun write(bytes: ByteArray)
    fun cancel()
}

/** A single broker worker owns both server ends. Cancellation never closes a descriptor
 * underneath a syscall. The existing broker watchdog bounds idle and total time. */
class ServerInferencePipe private constructor(
    private val input: ParcelFileDescriptor,
    private val output: ParcelFileDescriptor,
    writer: ParcelFileDescriptor,
    reader: ParcelFileDescriptor,
) : InferenceStream {
    @Volatile private var cancelled = false
    val client = InferenceChannel(Status.OK.ordinal, writer, reader, ::cancel)

    override fun cancel() { cancelled = true }

    // A disconnected reader must also stop work while the worker is in network IO.
    // Serialize only this zero-time probe with descriptor disposal, never with poll waits.
    @Synchronized override fun connected(): Boolean {
        if (cancelled) return false
        val peer = StructPollfd().apply { fd = output.fileDescriptor; events = 0 }
        return try {
            Os.poll(arrayOf(peer), 0)
            !cancelled && peer.revents.toInt() and (POLLERR or POLLHUP or POLLNVAL) == 0
        } catch (e: ErrnoException) { !cancelled && e.errno == EINTR }
    }

    private inline fun transfer(end: ParcelFileDescriptor, event: Int, operation: () -> Int): Int {
        val poll = StructPollfd().apply { fd = end.fileDescriptor; events = event.toShort() }
        val descriptors = arrayOf(poll)
        while (!cancelled) {
            try {
                if (Os.poll(descriptors, 50) == 0) continue
                if (cancelled || poll.revents.toInt() and (POLLERR or POLLNVAL) != 0) break
                // POLLHUP on input can still carry buffered bytes; read until EOF.
                if (poll.revents.toInt() and (event or POLLHUP) != 0) return operation()
            } catch (e: ErrnoException) {
                if (e.errno != EINTR && e.errno != EAGAIN) break
            }
        }
        throw IOException("Inference pipe unavailable")
    }

    override fun read(buffer: ByteArray): Int {
        require(buffer.isNotEmpty())
        val n = transfer(input, POLLIN) { Os.read(input.fileDescriptor, buffer, 0, buffer.size) }
        return if (n == 0) -1 else n
    }

    override fun write(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val n = transfer(output, POLLOUT) {
                Os.write(output.fileDescriptor, bytes, offset, bytes.size - offset)
            }
            if (n <= 0) throw IOException("Inference pipe write failed")
            offset += n
        }
    }

    @Synchronized override fun close() {
        cancel()
        // Also close any client copies left behind by a failed or abandoned reply.
        try { client.close() } finally { try { input.close() } finally { output.close() } }
    }

    companion object {
        fun create(): ServerInferencePipe {
            check(Build.VERSION.SDK_INT >= 30)
            val allocated = ArrayList<ParcelFileDescriptor>(4)
            var complete = false
            try {
                val input = ParcelFileDescriptor.createPipe().also { allocated.addAll(it) }
                val output = ParcelFileDescriptor.createPipe().also { allocated.addAll(it) }
                configurePrivatePipeEnd(input[0], O_RDONLY)
                configurePrivatePipeEnd(output[1], O_WRONLY)
                return ServerInferencePipe(input[0], output[1], input[1], output[0]).also { complete = true }
            } finally {
                if (!complete) allocated.forEach { try { it.close() } catch (_: IOException) { } }
            }
        }
    }
}

internal fun configurePrivatePipeEnd(owned: ParcelFileDescriptor, access: Int) {
    if (Build.VERSION.SDK_INT < 30) throw UnsupportedOperationException("Private pipes require API 30")
    require(S_ISFIFO(Os.fstat(owned.fileDescriptor).st_mode))
    val flags = Os.fcntlInt(owned.fileDescriptor, F_GETFL, 0)
    require(flags and O_ACCMODE == access)
    Os.fcntlInt(owned.fileDescriptor, F_SETFL, flags or O_NONBLOCK)
}
