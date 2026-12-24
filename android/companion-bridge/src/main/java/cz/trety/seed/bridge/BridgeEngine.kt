package cz.trety.seed.bridge

import cz.trety.seed.ipc.InferenceRequest
import cz.trety.seed.ipc.Limits
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.UUID

/** Supplied by a native session owner, never decoded from guest bytes. */
class ApprovedModel(val id: String, val contextWindow: Int, val maxTokens: Int, internal val grant: String) {
    init {
        require(Limits.model(id) && MODEL.matches(id) && Limits.id(grant))
        require(contextWindow in 1..8388608 && maxTokens in 1..minOf(32768, contextWindow))
    }
    private companion object {
        const val PART = "[A-Za-z0-9][A-Za-z0-9._-]*"
        val MODEL = Regex("$PART(?:/$PART)*(?::$PART)?")
    }
}

/** Nonblocking only. Zero means would-block, -1 means read EOF. */
interface Duplex {
    fun read(buffer: ByteArray, start: Int, length: Int): Int
    fun write(buffer: ByteArray, start: Int, length: Int): Int
}
interface NativeCall : Duplex, Closeable { fun finishInput() }

/** One non-renewing session. Caller owns peer admission/close; never proxy guest FDs to Binder. */
class BridgeEngine(
    private val session: String, models: List<ApprovedModel>, private val expiresAt: Long,
    private val clock: () -> Long, private val live: () -> Boolean,
    private val submit: (InferenceRequest) -> NativeCall?, private val cancel: (InferenceRequest) -> Unit,
    private val pause: () -> Unit = { Thread.sleep(10) },
) {
    private val approved: Map<String, ApprovedModel>
    private val catalog: ByteArray
    init {
        require(Limits.id(session) && models.size in 1..32)
        require(expiresAt - clock() in 1..Limits.INFERENCE_MILLIS)
        approved = models.associateBy { it.id }
        require(approved.size == models.size)
        catalog = buildString {
            append("SEED1 MODELS\n")
            for (model in approved.values) append("${model.id} ${model.contextWindow} ${model.maxTokens}\n")
        }.toByteArray(Charsets.US_ASCII)
    }

    /** Failure is EOF, not an exception string or a retry against another model. */
    fun serve(peer: Duplex): Boolean = try {
        Transfer(peer).run()
        true
    } catch (_: Exception) { false }

    private inner class Transfer(val peer: Duplex) {
        val started = clock()
        var progress = started
        var receiving = true
        val probe = ByteArray(1)

        fun checkpoint(advanced: Boolean = false): Long {
            val now = clock()
            check(live() && now < expiresAt && now - progress < 30000)
            if (receiving) check(now - started < 5000)
            else check(peer.read(probe, 0, 1) == 0) // abort, peer death, or trailing input
            if (advanced) progress = now
            return now
        }

        fun receive(length: Int): ByteArray {
            val bytes = ByteArray(length)
            var offset = 0
            while (offset < length) {
                checkpoint()
                val n = peer.read(bytes, offset, length - offset)
                check(n in 0..length - offset)
                if (n == 0) pause() else offset += n
            }
            checkpoint(true)
            return bytes
        }

        fun send(target: Duplex, bytes: ByteArray, size: Int) {
            var offset = 0
            while (offset < size) {
                checkpoint()
                val n = target.write(bytes, offset, size - offset)
                check(n in 0..size - offset)
                if (n == 0) pause() else {
                    checkpoint(true)
                    offset += n
                }
            }
        }

        // Only the native encoder's canonical nonterminal records may stream immediately.
        // Otherwise an IO failure after a success frame would look like a clean guest EOF.
        fun relay(call: NativeCall): ByteArray {
            val buffer = ByteArray(8192)
            val line = ByteArrayOutputStream()
            var left = Limits.OUTPUT_BYTES
            var terminal: ByteArray? = null
            while (true) {
                checkpoint()
                val n = call.read(buffer, 0, buffer.size)
                checkpoint(n > 0)
                if (n == -1) return checkNotNull(terminal)
                check(n in 0..buffer.size && n <= left)
                if (n == 0) { pause(); continue }
                left -= n
                for (i in 0 until n) {
                    check(terminal == null)
                    line.write(buffer[i].toInt())
                    if (buffer[i].toInt() != 10) continue
                    val frame = line.toByteArray()
                    line.reset()
                    val prefix = String(frame, 0, minOf(frame.size, 32), Charsets.US_ASCII)
                    when {
                        prefix.startsWith("{\"type\":\"success\",") || prefix.startsWith("{\"type\":\"error\",") -> terminal = frame
                        prefix.startsWith("{\"type\":\"text\",") || prefix.startsWith("{\"type\":\"usage\",") ||
                            prefix.startsWith("{\"type\":\"tool_delta\",") -> send(peer, frame, frame.size)
                        else -> throw IllegalArgumentException()
                    }
                }
            }
        }

        fun run() {
            val line = StringBuilder()
            while (line.length < 300) {
                val byte = receive(1)[0].toInt()
                if (byte == 10) break
                require(byte in 32..126)
                line.append(byte.toChar())
            }
            require(line.length < 300)
            if (line.toString() == "SEED1 LIST") {
                receiving = false
                return send(peer, catalog, catalog.size)
            }
            val fields = line.split(' ')
            require(fields.size == 4 && fields[0] == "SEED1" && fields[1] == "CALL")
            val model = requireNotNull(approved[fields[2]])
            val size = fields[3].toInt()
            require(size in 1..Limits.INFERENCE_INPUT_BYTES && fields[3] == size.toString())
            val body = receive(size)
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body))
            receiving = false
            val request = InferenceRequest(Limits.VERSION, session, UUID.randomUUID().toString(), model.grant,
                "openrouter", model.id, size.toLong(), Limits.OUTPUT_BYTES, expiresAt - checkpoint())
            var complete = false
            try {
                val call = checkNotNull(submit(request))
                val terminal = call.use {
                    send(call, body, size)
                    checkpoint()
                    call.finishInput()
                    relay(call)
                }
                send(peer, terminal, terminal.size)
                complete = true
            } finally {
                // Close client pipe copies first, even if a remote cancel cannot be delivered.
                if (!complete) cancel(request)
            }
        }
    }
}
