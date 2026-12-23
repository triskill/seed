package cz.trety.seed.broker

import cz.trety.seed.ipc.Limits
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import okio.Buffer
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal class BrokerFailure : RuntimeException("BROKER_FAILURE", null, false, false)

/** Strict UTF-8, duplicate-aware bounded JSON before constructing any provider request. */
internal object BoundedJson {
    fun parse(bytes: ByteArray, limit: Int = Limits.INFERENCE_INPUT_BYTES): Any? {
        if (bytes.size > limit) throw BrokerFailure()
        try {
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            val reader = JsonReader.of(Buffer().writeUtf8(text))
            var nodes = 0
            fun read(depth: Int): Any? {
                if (depth > 16 || ++nodes > 8192) throw BrokerFailure()
                return when (reader.peek()) {
                    JsonReader.Token.BEGIN_OBJECT -> {
                        val result = linkedMapOf<String, Any?>(); val seen = HashSet<String>()
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val key = reader.nextName()
                            if (key.length > 256 || !seen.add(key)) throw BrokerFailure()
                            result[key] = read(depth + 1)
                        }
                        reader.endObject(); result
                    }
                    JsonReader.Token.BEGIN_ARRAY -> {
                        val result = ArrayList<Any?>(); reader.beginArray()
                        while (reader.hasNext()) { if (result.size >= 256) throw BrokerFailure(); result.add(read(depth + 1)) }
                        reader.endArray(); result
                    }
                    JsonReader.Token.STRING -> reader.nextString().also { if (it.length > 65536) throw BrokerFailure() }
                    JsonReader.Token.NUMBER -> reader.nextString().toBigDecimal()
                    JsonReader.Token.BOOLEAN -> reader.nextBoolean()
                    JsonReader.Token.NULL -> reader.nextNull<Any>()
                    else -> throw BrokerFailure()
                }
            }
            val value = read(0)
            if (reader.peek() != JsonReader.Token.END_DOCUMENT) throw BrokerFailure()
            return value
        } catch (_: Exception) { throw BrokerFailure() }
    }
    fun encode(value: Any?): String {
        val buffer = Buffer()
        JsonWriter.of(buffer).apply { serializeNulls = true; jsonValue(value); close() }
        return buffer.readUtf8()
    }
    @Suppress("UNCHECKED_CAST") fun obj(value: Any?): Map<String, Any?> = value as? Map<String, Any?> ?: throw BrokerFailure()
    fun array(value: Any?): List<*> = value as? List<*> ?: throw BrokerFailure()
    fun fields(m: Map<String, Any?>, vararg keys: String) { if (m.keys.any { it !in keys }) throw BrokerFailure() }
    fun text(value: Any?, max: Int = 65536): String = (value as? String)?.takeIf { it.length <= max } ?: throw BrokerFailure()
    fun integer(value: Any?, max: Int): Int {
        val n = value as? BigDecimal ?: throw BrokerFailure()
        val integer = try { n.intValueExact() } catch (_: ArithmeticException) { throw BrokerFailure() }
        if (integer !in 0..max) throw BrokerFailure()
        return integer
    }
}

internal object InferenceSchema {
    fun parse(bytes: ByteArray, model: String, maxTokens: Int): String {
        val root = BoundedJson.obj(BoundedJson.parse(bytes))
        BoundedJson.fields(root,"messages","tools","max_tokens","temperature","top_p","seed","presence_penalty","frequency_penalty")
        val messages = BoundedJson.array(root["messages"])
        if (messages.size !in 1..128) throw BrokerFailure()
        messages.forEach { message ->
            val m = BoundedJson.obj(message); BoundedJson.fields(m,"role","content","tool_calls","tool_call_id","name")
            val role = m["role"] as? String
            if (role !in setOf("system","user","assistant","tool")) throw BrokerFailure()
            if (m["content"] != null) BoundedJson.text(m["content"])
            else if (role != "assistant" || !m.containsKey("tool_calls")) throw BrokerFailure()
            m["name"]?.let { name(it) }
            if (role == "tool") { if (BoundedJson.text(m["tool_call_id"],128).isEmpty()) throw BrokerFailure() }
            else if (m.containsKey("tool_call_id")) throw BrokerFailure()
            if (m.containsKey("tool_calls")) {
                if (role != "assistant") throw BrokerFailure()
                val calls = BoundedJson.array(m["tool_calls"]); if (calls.size !in 1..32) throw BrokerFailure()
                calls.forEach { call ->
                    val c = BoundedJson.obj(call); BoundedJson.fields(c,"id","type","function")
                    if (BoundedJson.text(c["id"],128).isEmpty() || c["type"] != "function") throw BrokerFailure()
                    val f = BoundedJson.obj(c["function"]); BoundedJson.fields(f,"name","arguments"); name(f["name"])
                    BoundedJson.obj(BoundedJson.parse(BoundedJson.text(f["arguments"],32768).toByteArray()))
                }
            }
        }
        if (root.containsKey("tools")) {
            val tools = BoundedJson.array(root["tools"]); if (tools.size !in 1..32) throw BrokerFailure()
            tools.forEach { tool ->
                val t = BoundedJson.obj(tool); BoundedJson.fields(t,"type","function"); if (t["type"] != "function") throw BrokerFailure()
                val f = BoundedJson.obj(t["function"]); BoundedJson.fields(f,"name","description","parameters")
                name(f["name"]); f["description"]?.let { BoundedJson.text(it,4096) }; schema(f["parameters"],0)
            }
        }
        val tokens = if (root.containsKey("max_tokens")) BoundedJson.integer(root["max_tokens"],maxTokens) else maxTokens
        if (tokens < 1) throw BrokerFailure()
        val body = linkedMapOf<String, Any?>("model" to model,"stream" to true,"max_tokens" to tokens,"messages" to messages)
        root["tools"]?.let { body["tools"] = it }
        for ((key, range) in mapOf("temperature" to 0..2,"top_p" to 0..1,"presence_penalty" to -2..2,"frequency_penalty" to -2..2)) {
            if (root.containsKey(key)) {
                val n = root[key] as? BigDecimal ?: throw BrokerFailure()
                if (n < BigDecimal.valueOf(range.first.toLong()) || n > BigDecimal.valueOf(range.last.toLong())) throw BrokerFailure()
                body[key] = n
            }
        }
        if (root.containsKey("seed")) body["seed"] = BoundedJson.integer(root["seed"],Int.MAX_VALUE)
        return BoundedJson.encode(body)
    }
    private fun name(value: Any?) { if (!BoundedJson.text(value,64).matches(Regex("[a-zA-Z0-9_-]{1,64}"))) throw BrokerFailure() }
    private fun schema(value: Any?, depth: Int) {
        if (depth > 8) throw BrokerFailure()
        val m = BoundedJson.obj(value)
        BoundedJson.fields(m,"type","description","properties","required","items","enum","additionalProperties")
        if (m["type"] !in setOf("object","array","string","number","integer","boolean","null")) throw BrokerFailure()
        m["description"]?.let { BoundedJson.text(it,4096) }
        m["properties"]?.let { val p = BoundedJson.obj(it); if (p.size > 64) throw BrokerFailure(); p.forEach { (k,v) -> if (k.length > 128) throw BrokerFailure(); schema(v,depth+1) } }
        m["items"]?.let { schema(it,depth+1) }
        m["required"]?.let { BoundedJson.array(it).forEach { v -> BoundedJson.text(v,128) } }
        m["enum"]?.let { BoundedJson.array(it).forEach { v -> if (v !is String && v !is Number && v !is Boolean && v != null) throw BrokerFailure() } }
        if (m.containsKey("additionalProperties") && m["additionalProperties"] !is Boolean) throw BrokerFailure()
    }
}
