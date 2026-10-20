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

/** Server-owned byte-copy foundation, NOT an inference handler or parser.
 * Allocates two pipes; only input-WRITE/output-READ ends ever leave this library.
 * Client ends have distinct open-file descriptions from private server ends. No incoming-FD API.
 * Cancellation/disconnect is cooperative with <=50ms poll intervals; no blocking stream IO.
 */
class BoundedPipeTransport : Closeable {
    private class Work { private val cancelled = AtomicBoolean(); fun cancel() { cancelled.set(true) }; fun cancelled() = cancelled.get() }
    class Transfer internal constructor(val channel: InferenceChannel, private val cancelWork: () -> Unit) {
        fun cancel() = cancelWork()
    }
    private val active = mutableSetOf<Work>()
    private var closed = false
    private val executor = ThreadPoolExecutor(Limits.INFLIGHT, Limits.INFLIGHT, 0, TimeUnit.MILLISECONDS,
        SynchronousQueue(), { r -> Thread(r, "ipc-pipe").apply { isDaemon = true } })

    /** Authenticate before calling. Local callback must not block. Zero queued jobs.
     * Caller must marshal channel with RETURN_VALUE or close it and cancel on reply failure.
     * All server ends remain private, including during rejection/allocation failure.
     */
    @Synchronized fun open(inputLimit: Long, outputLimit: Long, timeoutMillis: Long,
        complete: (Status) -> Unit): Transfer {
        fun reject(status: Status): Transfer { complete(status); return Transfer(InferenceChannel(status)) {} }
        if (closed) return reject(Status.CANCELLED)
        if (android.os.Build.VERSION.SDK_INT < 30) return reject(Status.UNAVAILABLE)
        if (inputLimit !in 0..Limits.INPUT_BYTES || outputLimit !in 1..Limits.OUTPUT_BYTES || timeoutMillis !in 1..Limits.WORK_MILLIS || active.size >= Limits.INFLIGHT) return reject(Status.LIMIT_EXCEEDED)
        val allocated = mutableListOf<ParcelFileDescriptor>()
        val work = Work()
        val channel: InferenceChannel
        val input: Array<ParcelFileDescriptor>
        val output: Array<ParcelFileDescriptor>
        try {
            input = ParcelFileDescriptor.createPipe().also { allocated.addAll(it) }
            output = ParcelFileDescriptor.createPipe().also { allocated.addAll(it) }
            nonblocking(input[0], O_RDONLY); nonblocking(output[1], O_WRONLY)
            channel = InferenceChannel(Status.OK.ordinal, input[1], output[0], work::cancel)
        } catch (_: Exception) { allocated.forEach { runCatching { it.close() } }; return reject(Status.IO_ERROR) }
        active.add(work)
        try {
            executor.execute {
                val status = try { transferBytes(work, input[0].fileDescriptor, output[1].fileDescriptor, inputLimit, outputLimit, timeoutMillis) }
                    catch (_: Exception) { Status.IO_ERROR }
                // Includes any still-unmarshalled client copies (e.g. abandoned/failed reply).
                runCatching { channel.close() }
                runCatching { input[0].close() }; runCatching { output[1].close() }
                synchronized(this) { active.remove(work) }
                complete(status)
            }
        } catch (_: RejectedExecutionException) {
            active.remove(work); allocated.forEach { runCatching { it.close() } }
            return reject(Status.LIMIT_EXCEEDED)
        }
        return Transfer(channel, work::cancel)
    }
    @android.annotation.TargetApi(30)
    private fun nonblocking(owned: ParcelFileDescriptor, access: Int) {
        require(S_ISFIFO(Os.fstat(owned.fileDescriptor).st_mode))
        val flags = Os.fcntlInt(owned.fileDescriptor, F_GETFL, 0)
        require(flags and O_ACCMODE == access)
        // This end is newly created here and is NEVER marshalled or exposed to a client.
        Os.fcntlInt(owned.fileDescriptor, F_SETFL, flags or O_NONBLOCK)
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
                // Cancellation/deadline may occur while poll wakes for peer closure. Do not
                // misreport that EOF as successful work (notably failed return marshalling).
                stop()?.let { return it }
                if (poll.revents.toInt() and (POLLERR or POLLNVAL) != 0) return Status.IO_ERROR
                if (poll.revents.toInt() and (events or POLLHUP) != 0) return null
            }
        }
        while (true) {
            ready(input, POLLIN)?.let { return it }
            val n = try { Os.read(input, buffer, 0, minOf(buffer.size.toLong(), inputLimit - count + 1).toInt()) }
                catch (e: ErrnoException) { if (e.errno == EAGAIN || e.errno == EINTR) continue else return Status.IO_ERROR }
            if (n == 0) return stop() ?: Status.OK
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
