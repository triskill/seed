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
