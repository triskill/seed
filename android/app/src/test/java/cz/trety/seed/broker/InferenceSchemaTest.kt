package cz.trety.seed.broker

import org.junit.Assert.*
import org.junit.Test

class InferenceSchemaTest {
    private fun parse(s: String) = InferenceSchema.parse(s.toByteArray(), "approved/model", 32)
    private fun bad(s: String) { try { parse(s); fail("accepted") } catch (_: BrokerFailure) { } }
    @Test fun translatesTextToolContextAndNativeControls() {
        val body = parse("""{"messages":[{"role":"system","content":"policy"},{"role":"user","content":"hi"},{"role":"assistant","content":null,"tool_calls":[{"id":"call1","type":"function","function":{"name":"read","arguments":"{\"path\":\"x\"}"}}]},{"role":"tool","tool_call_id":"call1","content":"result"}],"tools":[{"type":"function","function":{"name":"read","description":"read file","parameters":{"type":"object","properties":{"path":{"type":"string"}},"required":["path"],"additionalProperties":false}}}],"max_tokens":16,"temperature":0.5}""")
        assertTrue(body.contains("\"model\":\"approved/model\"")); assertTrue(body.contains("\"stream\":true")); assertTrue(body.contains("\"max_tokens\":16")); assertTrue(body.contains("tool_call_id"))
    }
    private fun encodedEnumValues(vararg values: String): List<String> {
        val body = parse("""{"messages":[{"role":"user","content":"x"}],"tools":[{"type":"function","function":{"name":"choose","parameters":{"type":"number","enum":[${values.joinToString(",")}]}}}]}""")
        val reader = com.squareup.moshi.JsonReader.of(okio.Buffer().writeUtf8(body))
        reader.beginObject()
        while (reader.nextName() != "tools") reader.skipValue()
        reader.beginArray(); reader.beginObject()
        while (reader.nextName() != "function") reader.skipValue()
        reader.beginObject()
        while (reader.nextName() != "parameters") reader.skipValue()
        reader.beginObject()
        while (reader.nextName() != "enum") reader.skipValue()
        reader.beginArray()
        return buildList { while (reader.hasNext()) add(reader.nextString()) }
    }
    @Test fun preservesLargeIntegerToolEnumsWithoutRounding() {
        val values = arrayOf("9007199254740993", "9223372036854775807", "-9007199254740993")
        assertEquals(values.map { it.toBigDecimal() }, encodedEnumValues(*values).map { it.toBigDecimal() })
    }
    @Test fun preservesDecimalToolEnumsWithoutRoundingOrUnderflow() {
        val values = arrayOf("0.12345678901234567890123456789", "1.0000000000000001", "1e-400", "1e400")
        assertEquals(values.map { it.toBigDecimal() }, encodedEnumValues(*values).map { it.toBigDecimal() })
    }
    @Test fun rejectsRoundedIntegerControlsAndOutOfRangeDecimals() {
        for (control in listOf("\"max_tokens\":1.0000000000000001", "\"seed\":2147483647.0000000001",
            "\"temperature\":2.0000000000000001", "\"top_p\":-1e-400")) {
            bad("""{"messages":[{"role":"user","content":"x"}],$control}""")
        }
    }
    @Test fun preservesDecimalNativeControls() {
        val temperature = "0.12345678901234567890123456789"
        val body = parse("""{"messages":[{"role":"user","content":"x"}],"temperature":$temperature}""")
        val reader = com.squareup.moshi.JsonReader.of(okio.Buffer().writeUtf8(body))
        reader.beginObject()
        while (reader.nextName() != "temperature") reader.skipValue()
        assertEquals(temperature.toBigDecimal(), reader.nextString().toBigDecimal())
    }
    @Test fun acceptsExactIntegerNotationAndDecimalBoundaries() {
        val body = BoundedJson.obj(BoundedJson.parse(parse("""{"messages":[{"role":"user","content":"x"}],"max_tokens":3.2e1,"seed":2147483647.0,"temperature":2,"top_p":0,"presence_penalty":-2,"frequency_penalty":2}""").toByteArray()))
        assertEquals("32".toBigDecimal(), body["max_tokens"])
        assertEquals("2147483647".toBigDecimal(), body["seed"])
        assertEquals("-2".toBigDecimal(), body["presence_penalty"])
    }
    @Test fun rejectsNonNumbersAndUnrepresentableExponents() {
        for (number in listOf("NaN", "Infinity", "-Infinity", "1e2147483649", "1e-2147483648")) {
            try { BoundedJson.parse(number.toByteArray()); fail("accepted $number") } catch (_: BrokerFailure) { }
        }
        for (control in listOf("\"seed\":null", "\"max_tokens\":\"1\"", "\"temperature\":true",
            "\"presence_penalty\":-2.0000000000000001", "\"frequency_penalty\":2.0000000000000001")) {
            bad("""{"messages":[{"role":"user","content":"x"}],$control}""")
        }
    }
    @Test fun rejectsUnknownDuplicateAndNullDuplicateFields() {
        for (field in listOf("model","stream","headers","url","provider","thinking")) bad("""{"messages":[{"role":"user","content":"x"}],"$field":null}""")
        bad("""{"messages":null,"messages":[{"role":"user","content":"x"}]}""")
        bad("""{"messages":[{"role":"user","content":null,"content":"x"}]}""")
        bad("""{"messages":[{"role":"user","content":"x"}]}{}""")
    }
    @Test fun messageToolNodeAndDepthLimitsRejectOtherwiseStructuredInput() {
        val message="""{"role":"user","content":"x"}"""
        bad("{\"messages\":["+List(129){message}.joinToString(",")+"]}")
        val tool="""{"type":"function","function":{"name":"read","parameters":{"type":"object"}}}"""
        bad("{\"messages\":[$message],\"tools\":["+List(33){tool}.joinToString(",")+"]}")
        for (json in listOf("[".repeat(18)+"0"+"]".repeat(18),"["+List(257){"0"}.joinToString(",")+"]","["+List(256){"["+List(33){"0"}.joinToString(",")+"]"}.joinToString(",")+"]")) {
            try { BoundedJson.parse(json.toByteArray()); fail("unbounded tree") } catch (_: BrokerFailure) { }
        }
    }
    @Test fun rejectsMalformedUtf8BytesDepthCountsAndOversizedStrings() {
        val invalidUtf8 = "{\"messages\":[{\"role\":\"user\",\"content\":\"".toByteArray() + byteArrayOf(0xc3.toByte(),0x28) + "\"}]}".toByteArray()
        try { InferenceSchema.parse(invalidUtf8,"m",1); fail("utf8") } catch (_: BrokerFailure) { }
        bad("""{"messages":[{"role":"user","content":"${"x".repeat(65537)}"}]}""")
        bad("""{"messages":[{"role":"user","content":"x"}],"tools":${"[".repeat(20)}0${"]".repeat(20)}}""")
        bad(" ".repeat(262145))
        bad("""{"messages":[{"role":"user","content":[{"type":"image_url"}]}]}""")
        bad("""{"messages":[{"role":"invalid","content":"x"}]}""")
        bad("""{"messages":[{"role":"user","content":"x"}],"max_tokens":33}""")
    }
}
