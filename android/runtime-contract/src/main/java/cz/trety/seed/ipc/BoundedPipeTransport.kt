package cz.trety.seed.ipc

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import java.io.Closeable
import java.io.FileDescriptor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** Bounded byte-transport foundation, NOT an inference handler or payload parser.
 * Takes ownership of pipe ends and reopens PRIVATE nonblocking descriptions. Never run on Binder/UI.
 * Cancellation/disconnect is cooperative with <=50ms poll intervals; no blocking stream IO.
 */
class BoundedPipeTransport : Closeable {
    class Work internal constructor() { private val cancelled = AtomicBoolean(); fun cancel() { cancelled.set(true) }; internal fun cancelled() = cancelled.get() }
    private val active = mutableSetOf<Work>()
    private var closed = false
    private val executor = ThreadPoolExecutor(Limits.INFLIGHT, Limits.INFLIGHT, 0, TimeUnit.MILLISECONDS,
        SynchronousQueue(), { r -> Thread(r, "ipc-pipe").apply { isDaemon = true } })

    /** callback is local, must not block; receipt is not a provider-work acknowledgement. No queue. */
    @Synchronized fun copy(input: ParcelFileDescriptor, output: ParcelFileDescriptor, inputLimit: Long,
        outputLimit: Long, timeoutMillis: Long, complete: (Status) -> Unit): Work? {
        fun reject(status: Status): Work? { closeEnds(input, output); complete(status); return null }
        if (closed) return reject(Status.CANCELLED)
        // Public fcntlInt is API 30+. Older devices fail closed; never use blocking fallback IO.
        if (android.os.Build.VERSION.SDK_INT < 30) return reject(Status.UNAVAILABLE)
        if (inputLimit !in 0..Limits.INPUT_BYTES || outputLimit !in 1..Limits.OUTPUT_BYTES || timeoutMillis !in 1..Limits.WORK_MILLIS) return reject(Status.LIMIT_EXCEEDED)
        val work = Work()
        active.add(work)
        try {
            executor.execute {
                val status = try { transfer(work, input, output, inputLimit, outputLimit, timeoutMillis) }
                    catch (_: Exception) { Status.IO_ERROR }
                try { closeEnds(input, output) } finally { synchronized(this) { active.remove(work) } }
                complete(status)
            }
        } catch (_: RejectedExecutionException) { active.remove(work); return reject(Status.LIMIT_EXCEEDED) }
        return work
    }
    private fun closeEnds(input: ParcelFileDescriptor, output: ParcelFileDescriptor) {
        try { input.close() } finally { output.close() }
    }
    @android.annotation.TargetApi(30)
    private fun prepare(owned: ParcelFileDescriptor, access: Int): FileDescriptor {
        require(S_ISFIFO(Os.fstat(owned.fileDescriptor).st_mode))
        val flags = Os.fcntlInt(owned.fileDescriptor, F_GETFL, 0)
        require(flags and O_ACCMODE == access)
        // dup() shares mutable status flags with the hostile sender. Reopening this already-owned
        // pipe creates an independent open-file description; no caller-chosen pathname is accepted.
        return Os.open("/proc/self/fd/${owned.fd}", access or O_NONBLOCK or O_CLOEXEC, 0)
    }
    private fun transfer(work: Work, input: ParcelFileDescriptor, output: ParcelFileDescriptor, inputLimit: Long, outputLimit: Long, timeout: Long): Status {
        val source = prepare(input, O_RDONLY)
        try {
            val sink = prepare(output, O_WRONLY)
            try { return transferBytes(work, source, sink, inputLimit, outputLimit, timeout) }
            finally { Os.close(sink) }
        } finally { Os.close(source) }
    }
    private fun transferBytes(work: Work, input: FileDescriptor, output: FileDescriptor, inputLimit: Long, outputLimit: Long, timeout: Long): Status {
        val deadline = SystemClock.elapsedRealtime() + timeout
        val buffer = ByteArray(4096)
        var count = 0L
        fun stop(): Status? = when { work.cancelled() -> Status.CANCELLED; SystemClock.elapsedRealtime() >= deadline -> Status.TIMEOUT; else -> null }
        fun ready(fd: FileDescriptor, events: Int): Status? {
            while (true) {
                stop()?.let { return it }
                val poll = StructPollfd().apply { this.fd = fd; this.events = events.toShort() }
                try { Os.poll(arrayOf(poll), minOf(50L, maxOf(1L, deadline - SystemClock.elapsedRealtime())).toInt()) }
                catch (e: ErrnoException) { if (e.errno != EINTR) return Status.IO_ERROR }
                if (poll.revents.toInt() and (POLLERR or POLLNVAL) != 0) return Status.IO_ERROR
                if (poll.revents.toInt() and (events or POLLHUP) != 0) return null
            }
        }
        while (true) {
            ready(input, POLLIN)?.let { return it }
            val n = try { Os.read(input, buffer, 0, minOf(buffer.size.toLong(), inputLimit - count + 1).toInt()) }
                catch (e: ErrnoException) { if (e.errno == EAGAIN || e.errno == EINTR) continue else return Status.IO_ERROR }
            if (n == 0) return Status.OK
            count += n
            if (count > inputLimit || count > outputLimit) return Status.LIMIT_EXCEEDED
            var offset = 0
            while (offset < n) {
                ready(output, POLLOUT)?.let { return it }
                try { offset += Os.write(output, buffer, offset, n - offset) }
                catch (e: ErrnoException) { if (e.errno != EAGAIN && e.errno != EINTR) return Status.IO_ERROR }
            }
        }
    }
    @Synchronized override fun close() { closed = true; active.forEach { it.cancel() }; executor.shutdown() }
}
