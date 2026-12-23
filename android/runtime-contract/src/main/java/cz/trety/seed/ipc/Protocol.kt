package cz.trety.seed.ipc

object Limits {
    const val VERSION = 1
    const val ID_CHARS = 64
    const val MODEL_CHARS = 256
    // Syntax only. Trusted provider/model registry exact lookup supplies authorization, not a URL.
    fun model(value: String?) = value != null && value.length in 1..MODEL_CHARS && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._:/-" }
    const val INPUT_BYTES = 1_048_576L
    const val OUTPUT_BYTES = 1_048_576L
    const val WORK_MILLIS = 10_000L
    const val SESSION_MILLIS = 60_000L
    // Separate from the byte-copy probe. A request never renews its session.
    const val INFERENCE_MILLIS = 180_000L
    const val INFERENCE_INPUT_BYTES = 262_144
    const val SESSIONS = 8
    const val INFLIGHT = 2
    fun id(value: String?) = value != null && value.length in 1..ID_CHARS && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }
}
enum class Status { OK, VERSION_MISMATCH, MALFORMED, DENIED, LIMIT_EXCEEDED, SESSION_EXPIRED, UNAVAILABLE, CANCELLED, TIMEOUT, IO_ERROR }
enum class RuntimeAction { STATUS, START, STOP, RESTORE, TERMINAL }
