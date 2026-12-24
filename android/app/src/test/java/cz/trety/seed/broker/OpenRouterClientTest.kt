package cz.trety.seed.broker

import cz.trety.seed.security.CredentialResult
import cz.trety.seed.security.TrustedCredentialUse
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenRouterClientTest {
    // These loopback protocol fixtures have no grant store. ProviderBrokerTest exercises dispatch authority.
    private fun OpenRouterClient.stream(body: String, cancellation: BrokerCancellation, emit: (String) -> Unit) =
        stream(body, cancellation, { true }, emit)

    private val secret = "SYNTHETIC_NATIVE_BROKER_KEY"
    private val keys = object : TrustedCredentialUse {
        override fun use(providerId: String, block: (ByteArray) -> Unit): CredentialResult { block(secret.toByteArray()); return CredentialResult.OK }
    }
    private fun frame(json: String) = "data: $json\r\n\r\n"
    private fun run(body: String, code: Int = 200): List<String> {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(code).setBody(body))
            val events = mutableListOf<String>()
            OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig()).use { it.stream("{}",BrokerCancellation()) { e -> events.add(e) } }
            val r = server.takeRequest(2,TimeUnit.SECONDS)!!
            assertEquals("Bearer $secret",r.getHeader("Authorization")); assertFalse(r.body.readUtf8().contains(secret))
            assertFalse(events.joinToString().contains(secret)); return events
        } finally { server.shutdown() }
    }
    @Test fun loopbackFixturesBypassSystemProxySelection() {
        val original = java.net.ProxySelector.getDefault()
        val consulted = java.util.concurrent.atomic.AtomicBoolean()
        try {
            java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
                override fun select(uri: java.net.URI): List<java.net.Proxy> {
                    consulted.set(true)
                    return listOf(java.net.Proxy.NO_PROXY)
                }
                override fun connectFailed(uri: java.net.URI, sa: java.net.SocketAddress, ioe: java.io.IOException) = Unit
            })
            run("", 401)
            assertFalse(consulted.get())
        } finally { java.net.ProxySelector.setDefault(original) }
    }

    @Test fun textToolsUsageRepeatedFinishAndDone() {
        val events = run(": keepalive\r\n\r\n" + frame("""{"choices":[{"delta":{"content":"hi"},"finish_reason":null}]}""") +
            frame("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call","function":{"name":"read","arguments":"{"}}]},"finish_reason":null}]}""") +
            frame("""{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""") +
            frame("""{"choices":[{"delta":{},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":2,"completion_tokens":3,"total_tokens":5}}""") + frame("[DONE]"))
        assertEquals(1,events.count { it.contains("\"type\":\"success\"") }); assertTrue(events.any { it.contains("tool_delta") }); assertTrue(events.any { it.contains("usage") })
    }
    @Test fun emptyChoicesAccountingAndMultilineData() {
        val e = run("data: {\"choices\":\n" + "data: [{\"delta\":{\"content\":\"x\"},\"finish_reason\":\"stop\"}]}\n\n" + frame("""{"choices":[],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""") + frame("[DONE]"))
        assertTrue(e.last().contains("success"))
    }
    @Test fun errorsNeverReflectProviderSecretsOrClaimSuccess() {
        for (code in listOf(401,429,500)) assertEquals(listOf("{\"type\":\"error\",\"code\":\"UPSTREAM_FAILURE\"}\n"),run(secret,code))
        for (body in listOf(frame("""{"error":{"message":"$secret"}}"""),frame("""{"choices":[{"delta":{"content":"x"},"finish_reason":"error"}],"error":{"message":"$secret"}}"""), frame("""{"choices":[{"delta":{},"finish_reason":"unknown"}]}"""),"data: invalid\n\n")) {
            val events=run(body); assertFalse(events.any { it.contains("success") }); assertTrue(events.last().contains("UPSTREAM_FAILURE"))
        }
    }
    @Test fun vaultRecordLockIsReleasedWhileHttpStalls() {
        var record: ByteArray?=null
        val store=object: cz.trety.seed.security.RecordStore {
            override val lock=Any()
            override fun hasArtifacts()=record!=null
            override fun read(provider: cz.trety.seed.security.ProtectedProvider)=record
            override fun write(provider: cz.trety.seed.security.ProtectedProvider, record: ByteArray) { thisRecord(record) }
            private fun thisRecord(value: ByteArray) { record=value }
            override fun delete(provider: cz.trety.seed.security.ProtectedProvider) { record=null }
        }
        val cipher=object: cz.trety.seed.security.CredentialCipher {
            override fun encrypt(plaintext: ByteArray,aad: ByteArray,allowCreate: Boolean)=cz.trety.seed.security.EncryptedCredential(ByteArray(12),plaintext+ByteArray(16))
            override fun decrypt(record: cz.trety.seed.security.EncryptedCredential,aad: ByteArray)=record.ciphertext.copyOf(record.ciphertext.size-16)
        }
        val vault=cz.trety.seed.security.CredentialVault(store,cipher)
        assertEquals(CredentialResult.OK,vault.save("openrouter",secret.toByteArray()))
        MockWebServer().use { server -> server.start(); server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val cancel=BrokerCancellation(); val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
            OpenRouterClient.forTest(vault,server.url("/"),BrokerConfig(overallMillis=2000)).use { client ->
                try {
                    val stream=executor.submit { client.stream("{}",cancel) {} }
                    assertNotNull(server.takeRequest(1,TimeUnit.SECONDS))
                    val unlocked=executor.submit<CredentialResult> { vault.use("openrouter") {} }
                    assertEquals(CredentialResult.OK,unlocked.get(500,TimeUnit.MILLISECONDS))
                    cancel.cancel(); stream.get(2,TimeUnit.SECONDS)
                } finally { cancel.cancel(); executor.shutdownNow(); assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS)) }
            }
        }
    }
    @Test fun redirectsNeverFollowToOtherHost() {
        MockWebServer().use { first -> MockWebServer().use { second ->
            first.start(); second.start()
            first.enqueue(MockResponse().setResponseCode(302).addHeader("Location",second.url("/steal")))
            val events=mutableListOf<String>()
            OpenRouterClient.forTest(keys,first.url("/"),BrokerConfig()).use { it.stream("{}",BrokerCancellation(),events::add) }
            assertEquals(1,first.requestCount); assertEquals(0,second.requestCount)
            assertFalse(events.joinToString().contains(secret)); assertTrue(events.single().contains("UPSTREAM_FAILURE"))
        } }
    }
    @Test fun cancellationBeforeRegistrationAndDuringHeaderDerivationCannotDispatch() {
        MockWebServer().use { server -> server.start()
            val before=BrokerCancellation(); before.cancel()
            var used=false
            val access=object: TrustedCredentialUse { override fun use(providerId: String, block: (ByteArray)->Unit): CredentialResult { used=true; before.cancel(); block(secret.toByteArray()); return CredentialResult.OK } }
            OpenRouterClient.forTest(access,server.url("/"),BrokerConfig()).use { it.stream("{}",before) {} }
            assertFalse(used); assertEquals(0,server.requestCount)
            val during=BrokerCancellation()
            val racing=object: TrustedCredentialUse { override fun use(providerId: String, block: (ByteArray)->Unit): CredentialResult { block(secret.toByteArray()); during.cancel(); return CredentialResult.OK } }
            OpenRouterClient.forTest(racing,server.url("/"),BrokerConfig()).use { it.stream("{}",during) {} }
            assertEquals(0,server.requestCount)
            var called=false; before.register { called=true }; assertTrue(called)
        }
    }
    @Test fun readTimeoutAndOverallDeadlineBoundStalledSocket() {
        for (config in listOf(BrokerConfig(overallMillis=1000,readMillis=50),BrokerConfig(overallMillis=80,readMillis=1000))) {
            MockWebServer().use { server -> server.start(); server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
                val events=mutableListOf<String>(); val start=System.nanoTime()
                OpenRouterClient.forTest(keys,server.url("/"),config).use { it.stream("{}",BrokerCancellation(),events::add) }
                assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<2000); assertFalse(events.any { it.contains("success") })
            }
        }
    }
    @Test fun upstreamFrameEventAndTotalByteCapsRejectBeforeTerminalSuccess() {
        val finish=frame("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""")+frame("[DONE]")
        val tooMany=frame("""{"choices":[]}""").repeat(4097)
        val tooLargeEvent=("data: "+" ".repeat(16000)+"\n").repeat(5)+"\n"
        val tooManyBytes=(":"+"x".repeat(16382)+"\n").repeat(257)
        for (prefix in listOf(tooMany,tooLargeEvent,tooManyBytes)) assertFalse(run(prefix+finish).any { it.contains("success") })
    }
    @Test fun errorsOversizedEventsMalformedUsageAndFragmentedNetworkAreBounded() {
        val finish=frame("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
        for (bad in listOf("x".repeat(16385), frame("""{"choices":[],"usage":{"prompt_tokens":-1,"completion_tokens":2,"total_tokens":1}}"""),frame("""{"choices":[],"usage":{"prompt_tokens":1.5,"completion_tokens":2,"total_tokens":3}}"""))) {
            assertFalse(run(bad+finish+frame("[DONE]")).any { it.contains("success") })
        }
        MockWebServer().use { server -> server.start(); server.enqueue(MockResponse().setBody(finish+frame("[DONE]")).throttleBody(3,1,TimeUnit.MILLISECONDS))
            val events=mutableListOf<String>()
            OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig()).use { it.stream("{}",BrokerCancellation(),events::add) }
            assertTrue(events.last().contains("success"))
        }
    }
    @Test fun firstFullyFramedDoneIsTerminalAndTrailingBytesAreNotInterpreted() {
        val finished = frame("""{"choices":[{"delta":{"content":"partial"},"finish_reason":"stop"}]}""")
        for (trailing in listOf(frame("[DONE]"),frame("""{"error":"$secret"}"""),"data: invalid", "x".repeat(16385))) {
            val events = run(finished+frame("[DONE]")+trailing)
            assertEquals(1,events.count { it.contains("\"type\":\"success\"") })
            assertFalse(events.any { it.contains("\"type\":\"error\"") })
        }
    }
    @Test fun doneCompletesWhileHttpBodyRemainsOpen() {
        val body = frame("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""")+frame("[DONE]")
        MockWebServer().use { server ->
            server.start()
            // KEEP_OPEN alone is not enough: a complete Content-Length is HTTP EOF.
            // Advertise an extra byte that is never sent, leaving the response body open.
            server.enqueue(MockResponse().setBody(body)
                .setHeader("Content-Length",body.toByteArray().size+1)
                .setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.KEEP_OPEN))
            val cancel = BrokerCancellation()
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
            OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig(overallMillis=15000,readMillis=10000)).use { client ->
                try {
                    val stream = executor.submit<List<String>> {
                        val events = mutableListOf<String>()
                        client.stream("{}",cancel,events::add)
                        events
                    }
                    assertNotNull(server.takeRequest(2,TimeUnit.SECONDS))
                    val events = stream.get(2,TimeUnit.SECONDS)
                    assertEquals(listOf("{\"type\":\"success\",\"finish_reason\":\"stop\"}\n"),events)
                    assertFalse(cancel.cancelled)
                } finally {
                    cancel.cancel(); executor.shutdownNow()
                    assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS))
                }
            }
        }
    }
    @Test fun preterminalErrorsMissingFinishTruncationAndUnsupportedReasoningFailClosed() {
        val finished = frame("""{"choices":[{"delta":{"content":"partial"},"finish_reason":"stop"}]}""")
        for (body in listOf(finished, frame("[DONE]"), finished+"data: [DONE]", finished+"data: [DONE]\n",
            finished+"event: error\ndata: [DONE]\n\n",
            finished+frame("""{"error":"$secret"}""")+frame("[DONE]"),
            finished+"data: invalid\n\n"+frame("[DONE]"),
            frame("""{"choices":[{"delta":{"reasoning":"hidden"},"finish_reason":"stop"}]}""")+frame("[DONE]"))) {
            val events = run(body)
            assertFalse(events.any { it.contains("success") })
            assertTrue(events.last().contains("UPSTREAM_FAILURE"))
        }
    }
}
