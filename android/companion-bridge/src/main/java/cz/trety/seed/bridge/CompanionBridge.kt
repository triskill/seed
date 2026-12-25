package cz.trety.seed.bridge

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import cz.trety.seed.ipc.*
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A failed startup is retryable only if both descriptor and filesystem cleanup succeeded. */
internal class CleanBindFailure : IOException()

/** Companion side only. A trusted launch owner supplies an already verified remote endpoint,
 * its session and native approvals. It must retire that session and confirm awaitStopped before
 * replacement. No Android service is registered or started here. */
class CompanionBridge private constructor(
    val socketFile: File, private val api: IProviderInference, private val session: String,
    models: List<ApprovedModel>, private val expiresAt: Long,
) : Closeable {
    @Volatile private var stopped = false
    private val ipc = BoundedIpc()
    private val engine = BridgeEngine(session, models, expiresAt, SystemClock::elapsedRealtime, ::alive,
        { request -> ipc.submit(request.timeoutMillis) { if (alive()) submit(request) else null } },
        { request -> ipc.cancel { api.cancel(request.version, request.sessionId, request.requestId) } })
    private val workers = ThreadPoolExecutor(Limits.INFLIGHT, Limits.INFLIGHT, 0, TimeUnit.MILLISECONDS,
        SynchronousQueue(), { r -> Thread(r, "companion-call").apply { isDaemon = true } })
    private lateinit var listener: Thread
    private var listenerClean = false
    internal val listening get() = !stopped && listener.isAlive
    internal val cleanupFailed get() = !listener.isAlive && (!listenerClean || socketFile.exists())
    private fun alive() = !stopped && api.asBinder().isBinderAlive && SystemClock.elapsedRealtime() < expiresAt

    private fun submit(request: InferenceRequest): NativeCall? {
        val channel = api.submit(request)
        try {
            if (channel.statusCode == Status.OK.ordinal) return PipeCall(channel)
        } catch (e: Exception) {
            channel.close()
            throw e
        }
        channel.close()
        return null
    }

    private fun listen(bound: LocalSocket, server: LocalServerSocket) {
        val poll = StructPollfd().apply { fd = bound.fileDescriptor; events = POLLIN.toShort() }
        val descriptors = arrayOf(poll)
        try {
            while (alive() && socketFile.exists()) {
                try {
                    if (Os.poll(descriptors, 200) == 0) continue
                } catch (e: ErrnoException) { if (e.errno == EINTR) continue else break }
                if (poll.revents.toInt() and POLLIN == 0) break
                val peer = server.accept()
                try {
                    if (peer.peerCredentials.uid != Process.myUid() || !alive()) {
                        peer.close()
                        continue
                    }
                    workers.execute {
                        try { peer.use { engine.serve(DescriptorIO(it.fileDescriptor, it.fileDescriptor)) } }
                        catch (_: Exception) { /* disconnect or rejected IO; never log peer data */ }
                    }
                } catch (_: RejectedExecutionException) { peer.close() }
                catch (_: IOException) { peer.close() }
            }
        } catch (_: Exception) {
            // Fail closed on listener loss. Session recovery belongs to the owner.
        } finally {
            close()
            val serverClosed = runCatching { server.close() }.isSuccess
            val boundClosed = runCatching { bound.close() }.isSuccess
            listenerClean = cleanup(socketFile) && serverClosed && boundClosed
        }
    }

    /** Signal only. Workers own admitted descriptors and check retirement during all IO. */
    override fun close() { stopped = true; workers.shutdown(); ipc.close() }

    fun awaitStopped(timeoutMillis: Long): Boolean {
        require(timeoutMillis in 1..30000)
        val end = SystemClock.elapsedRealtime() + timeoutMillis
        listener.join(timeoutMillis)
        fun remaining() = maxOf(0, end - SystemClock.elapsedRealtime())
        return !listener.isAlive && workers.awaitTermination(remaining(), TimeUnit.MILLISECONDS) &&
            ipc.awaitStopped(remaining()) && listenerClean && !socketFile.exists()
    }

    companion object {
        fun start(context: Context, api: IProviderInference, session: String, models: List<ApprovedModel>,
            expiresAtElapsed: Long): CompanionBridge {
            check(Build.VERSION.SDK_INT >= 30 && api.asBinder().isBinderAlive)
            val dir = Files.createTempDirectory(context.noBackupFilesDir.toPath(), "pb-").toFile()
            val socket = File(dir, "bridge.sock")
            val bound = LocalSocket()
            try {
                val bridge = CompanionBridge(socket, api, session, models, expiresAtElapsed)
                require(socket.absolutePath.toByteArray().size <= 107)
                Os.chmod(dir.path, 448) // 0700, never expose a TCP or abstract socket
                bound.bind(LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM))
                Os.chmod(socket.path, 384) // 0600
                val server = LocalServerSocket(bound.fileDescriptor)
                nonblocking(bound.fileDescriptor)
                bridge.listener = thread(name = "companion-listener", isDaemon = true) { bridge.listen(bound, server) }
                return bridge
            } catch (e: Exception) {
                val closed = runCatching { bound.close() }.isSuccess
                if (cleanup(socket) && closed) throw CleanBindFailure()
                throw e
            }
        }

        private fun cleanup(socket: File) = runCatching {
            Files.deleteIfExists(socket.toPath())
            Files.deleteIfExists(socket.toPath().parent!!) // no recursive removal
        }.isSuccess
    }
}

private fun nonblocking(fd: FileDescriptor) {
    if (Build.VERSION.SDK_INT < 30) throw UnsupportedOperationException()
    Os.fcntlInt(fd, F_SETFL, Os.fcntlInt(fd, F_GETFL, 0) or O_NONBLOCK)
}

// Read raw bytes only: never request ancillary descriptors from the local peer.
private open class DescriptorIO(private val input: FileDescriptor, private val output: FileDescriptor) : Duplex {
    init { nonblocking(input); if (input !== output) nonblocking(output) }
    private inline fun attempt(operation: () -> Int): Int = try { operation() } catch (e: ErrnoException) {
        if (e.errno == EAGAIN || e.errno == EINTR) 0 else throw e
    }
    override fun read(buffer: ByteArray, start: Int, length: Int) = attempt {
        val n = Os.read(input, buffer, start, length)
        if (n == 0) -1 else n
    }
    override fun write(buffer: ByteArray, start: Int, length: Int) = attempt {
        Os.write(output, buffer, start, length)
    }
}

private class PipeCall(private val channel: InferenceChannel) : NativeCall,
    DescriptorIO(channel.outputRead!!.fileDescriptor, channel.inputWrite!!.fileDescriptor) {
    override fun finishInput() = channel.inputWrite!!.close()
    override fun close() = channel.close()
}
