package cz.trety.seed.broker

import cz.trety.seed.ipc.InferenceStream
import cz.trety.seed.security.CredentialResult
import cz.trety.seed.security.TrustedCredentialUse
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ProviderBrokerTest {
    private val keys = object : TrustedCredentialUse { override fun use(providerId: String, block: (ByteArray)->Unit): CredentialResult { block("SYNTHETIC".toByteArray()); return CredentialResult.OK } }
    private class Channel(private val input: ByteArray = "{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}".toByteArray(), val stallRead: Boolean = false, val stallWrite: Boolean = false): InferenceStream {
        val stopped = CountDownLatch(1); val entered = CountDownLatch(1); val output = java.io.ByteArrayOutputStream(); private var offset = 0
        override fun read(buffer: ByteArray): Int {
            entered.countDown(); if (stallRead) { if (!stopped.await(3,TimeUnit.SECONDS)) error("read not cancelled"); throw BrokerFailure() }
            if (offset == input.size) return -1
            val n = minOf(buffer.size,input.size-offset); input.copyInto(buffer,0,offset,offset+n); offset+=n; return n
        }
        override fun write(bytes: ByteArray) {
            entered.countDown(); if (stallWrite) { if (!stopped.await(3,TimeUnit.SECONDS)) error("write not cancelled"); throw BrokerFailure() }
            synchronized(output) { output.write(bytes) }
        }
        val disconnected = AtomicBoolean()
        override fun connected() = !disconnected.get()
        override fun cancel() { stopped.countDown() }
        override fun close() { stopped.countDown() }
        fun text() = synchronized(output) { output.toString("UTF-8") }
    }
    private fun ProviderBroker.submit(uid: Int, request: BrokerRequest, fixture: InferenceStream) =
        open(uid, request) { fixture } != null

    private fun grant(s: InferenceGrantStore) = s.issue(42,"s","openrouter","m",System.nanoTime()/1000000+5000,10,8,80,2)!!
    private fun request(g: String, id: String="r", output: Int=65536, deadline: Long=500) = BrokerRequest("s",id,g,"openrouter","m",262144,output,deadline)
    private fun complete(b: ProviderBroker) { val end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3); while(b.activeCount()!=0 && System.nanoTime()<end) Thread.yield(); assertEquals(0,b.activeCount()) }
    @Test fun reservesBeforeAllocationAndRechecksSessionAfterAllocation() {
        MockWebServer().use { server ->
            server.start()
            val s = InferenceGrantStore({ System.nanoTime()/1000000 })
            val g = grant(s)
            val live = AtomicBoolean(true)
            ProviderBroker(s, { _, _ -> live.get() }, OpenRouterClient.forTest(keys, server.url("/"), BrokerConfig())).use { b ->
                assertNull(b.open(7, request(g)) { fail("allocated for wrong UID"); Channel() })
                assertNull(b.open(42, request("unknown")) { fail("allocated for invalid grant"); Channel() })
                assertNull(b.open<Channel>(42, request(g, "failed")) { throw java.io.IOException("synthetic") })
                assertEquals(1, s.chargedRequests(g))
                assertNull(b.open(42, request(g, "failed")) { fail("replayed request allocated"); Channel() })
                val c = Channel()
                assertNull(b.open(42, request(g, "death")) {
                    assertEquals(2, s.chargedRequests(g))
                    live.set(false)
                    c
                })
                assertTrue(c.stopped.await(1, TimeUnit.SECONDS))
                assertEquals(1L, c.entered.count)
                assertEquals(0, b.activeCount())
                assertEquals(0, server.requestCount)
                // Both allocation failures released concurrency, not charged usage.
                val a = s.reserve(42, "s", g, "a", "openrouter", "m")!!
                val other = s.reserve(42, "s", g, "b", "openrouter", "m")!!
                a.close(); other.close()
            }
        }
    }

    @Test fun deadlineIncludesAllocationAndGrantExpiryCancelsStalledIo() {
        val now = java.util.concurrent.atomic.AtomicLong(100)
        val s = InferenceGrantStore(now::get)
        val g = s.issue(42, "s", "openrouter", "m", 500, 4, 8, 32, 1)!!
        MockWebServer().use { server ->
            server.start()
            ProviderBroker(s, { _, _ -> true }, OpenRouterClient.forTest(keys, server.url("/"), BrokerConfig()),
                clock = now::get).use { b ->
                val expired = Channel()
                assertNull(b.open(42, request(g, deadline = 100)) { now.set(200); expired })
                assertEquals(0L, expired.stopped.count)
                val blocked = b.open(42, request(g, "expiry", deadline = 180000)) { Channel(stallRead = true) }!!
                assertTrue(blocked.entered.await(1, TimeUnit.SECONDS))
                now.set(500)
                complete(b)
                assertEquals(0L, blocked.stopped.count)
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test fun ownerDeathAndDisconnectedClientCancelWithoutWaitingForIdleTimeout() {
        MockWebServer().use { server ->
            server.start()
            val sessions = cz.trety.seed.ipc.SessionRegistry()
            val s = InferenceGrantStore({ System.nanoTime()/1000000 })
            ProviderBroker(s, sessions::owns, OpenRouterClient.forTest(keys, server.url("/"), BrokerConfig())).use { b ->
                for (death in listOf(true, false)) {
                    lateinit var die: () -> Unit
                    val session = sessions.open(42, { callback -> die = callback; {} })!!
                    val g = s.issue(42, session, "openrouter", "m", System.nanoTime()/1000000 + 30000, 1, 8, 8, 1)!!
                    val req = BrokerRequest(session, "r", g, "openrouter", "m", 262144, 65536, 180000)
                    val c = b.open(42, req) { Channel(stallRead = true) }!!
                    assertTrue(c.entered.await(1, TimeUnit.SECONDS))
                    if (death) die() else c.disconnected.set(true)
                    assertTrue(c.stopped.await(1, TimeUnit.SECONDS))
                    complete(b)
                    assertEquals(8, s.chargedTokens(g))
                }
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test fun retiredDuringCredentialLookupCannotDispatchBeforeWatchdogTick() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401)); server.start()
            val s = InferenceGrantStore({ System.nanoTime()/1000000 })
            val live = AtomicBoolean(true)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val slowKeys = object : TrustedCredentialUse {
                override fun use(providerId: String, block: (ByteArray) -> Unit): CredentialResult {
                    entered.countDown()
                    check(release.await(2, TimeUnit.SECONDS))
                    return keys.use(providerId, block)
                }
            }
            ProviderBroker(s, { _, _ -> live.get() }, OpenRouterClient.forTest(slowKeys, server.url("/"), BrokerConfig())).use { b ->
                // Exclude the watchdog snapshot until worker cleanup. Dispatch must check for itself.
                synchronized(b) {
                    val c = b.open(42, request(grant(s), deadline = 5000)) { Channel() }!!
                    try {
                        assertTrue(entered.await(1, TimeUnit.SECONDS))
                        live.set(false)
                    } finally { release.countDown() }
                    assertTrue(c.stopped.await(2, TimeUnit.SECONDS))
                }
                complete(b)
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test fun lateReadCannotReviveExpiredIdleBudgetBetweenWatchdogTicks() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401)); server.start()
            val now = java.util.concurrent.atomic.AtomicLong(0)
            val s = InferenceGrantStore(now::get)
            val g = s.issue(42, "s", "openrouter", "m", 180000, 1, 8, 8, 1)!!
            val source = Channel()
            val late = object : InferenceStream by source {
                override fun read(buffer: ByteArray): Int {
                    now.set(30000)
                    return source.read(buffer)
                }
            }
            ProviderBroker(s, { _, _ -> true }, OpenRouterClient.forTest(keys, server.url("/"), BrokerConfig()),
                clock = now::get).use { b ->
                synchronized(b) {
                    assertTrue(b.submit(42, request(g, deadline = 180000), late))
                    assertTrue(source.stopped.await(2, TimeUnit.SECONDS))
                }
                complete(b)
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test fun serverOwnedChannelStreamsWithOutputWireLimitAndConservativeCharges() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")); server.start()
            val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig())).use { b ->
                val c=Channel(); assertTrue(b.submit(42,request(g),c)); complete(b); assertTrue(c.text().contains("success")); assertEquals(8,s.chargedTokens(g))
                server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"${"x".repeat(500)}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
                val small=Channel(); assertTrue(b.submit(42,request(g,"two",20),small)); complete(b); assertTrue(small.output.size()<=20); assertFalse(small.text().contains("success"))
            }
        }
    }
    @Test fun watcherCancelsStalledInputOnSessionRetirementAndDeadline() {
        MockWebServer().use { server -> server.start()
            val live=AtomicBoolean(true); val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            ProviderBroker(s,{_,_->live.get()},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig())).use { b ->
                val c=Channel(stallRead=true); assertTrue(b.submit(42,request(g),c)); assertTrue(c.entered.await(1,TimeUnit.SECONDS)); live.set(false); complete(b); assertEquals(0,server.requestCount)
                live.set(true); val timed=Channel(stallRead=true); assertTrue(b.submit(42,request(g,"timed",deadline=40),timed)); complete(b); assertEquals(16,s.chargedTokens(g))
            }
        }
    }
    @Test fun revocationCancelsStalledSocketAndBackpressuredOutput() {
        MockWebServer().use { server -> server.start()
            val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig())).use { b ->
                server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
                val c=Channel(); assertTrue(b.submit(42,request(g,deadline=80),c)); complete(b); assertFalse(c.text().contains("success"))
                server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
                val blocked=Channel(stallWrite=true); assertTrue(b.submit(42,request(g,"blocked"),blocked)); assertTrue(blocked.entered.await(1,TimeUnit.SECONDS)); s.revoke(g); complete(b)
            }
        }
    }
    @Test fun failedPartialWritesCannotSpendOutputCapacityTwice() {
        MockWebServer().use { server -> server.start()
            server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"${"x".repeat(60)}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
            val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            val source=Channel(); val output=java.io.ByteArrayOutputStream()
            val broken=object: InferenceStream {
                override fun connected() = true
                override fun read(buffer: ByteArray)=source.read(buffer)
                override fun write(bytes: ByteArray) { output.write(bytes); throw BrokerFailure() }
                override fun cancel() { source.cancel() }
                override fun close() { source.close() }
            }
            ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig())).use { b ->
                assertTrue(b.submit(42,request(g,output=90),broken)); complete(b); assertTrue(output.size()<=90)
            }
        }
    }
    @Test fun prefixWriteThenExceptionPoisonsAllFurtherWrites() {
        assertWriteFailurePoisonsChannel(deliverSuccess = false)
    }
    @Test fun fullyDeliveredSuccessThenExceptionCannotAppendError() {
        assertWriteFailurePoisonsChannel(deliverSuccess = true)
    }
    private fun assertWriteFailurePoisonsChannel(deliverSuccess: Boolean) {
        MockWebServer().use { server ->
            val delta = if (deliverSuccess) "{}" else "{\"content\":\"first frame\"}"
            server.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":$delta,\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
            server.start()
            val s = InferenceGrantStore({ System.nanoTime() / 1000000 })
            val g = s.issue(42,"s","openrouter","m",System.nanoTime()/1000000+5000,10,8,80,1)!!
            val source = Channel()
            val output = java.io.ByteArrayOutputStream()
            val attempts = java.util.concurrent.atomic.AtomicInteger()
            val cancelled = AtomicBoolean()
            val closed = AtomicBoolean()
            val heldDuringCancel = AtomicBoolean()
            val heldDuringClose = AtomicBoolean()
            fun capacityStillHeld(): Boolean {
                val premature = s.reserve(42,"s",g,"capacity-probe","openrouter","m")
                premature?.close()
                return premature == null
            }
            val broken = object : InferenceStream {
                override fun connected() = true
                override fun read(buffer: ByteArray) = source.read(buffer)
                override fun write(bytes: ByteArray) {
                    if (attempts.incrementAndGet() == 1) {
                        output.write(bytes,0,if (deliverSuccess) bytes.size else 7)
                        throw java.io.IOException("SYNTHETIC_WRITE_FAILURE")
                    }
                    // A later write would succeed: only poisoned work can prevent corruption.
                    output.write(bytes)
                }
                override fun cancel() {
                    if (cancelled.compareAndSet(false,true)) heldDuringCancel.set(capacityStillHeld())
                }
                override fun close() {
                    heldDuringClose.set(capacityStillHeld())
                    closed.set(true)
                }
            }
            ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig())).use { b ->
                assertTrue(b.submit(42,request(g,output=65536,deadline=2000),broken))
                complete(b)
                assertEquals("no channel writes after the first write failure",1,attempts.get())
                assertTrue(cancelled.get()); assertTrue(closed.get())
                assertTrue(heldDuringCancel.get()); assertTrue(heldDuringClose.get())
                assertTrue(output.size()<=65536)
                val text = output.toString("UTF-8")
                assertFalse(text.contains("\"type\":\"error\""))
                if (deliverSuccess) assertEquals("{\"type\":\"success\",\"finish_reason\":\"stop\"}\n",text)
                else assertEquals(7,output.size())
                val afterExit = s.reserve(42,"s",g,"capacity-probe","openrouter","m")
                assertNotNull("worker exit releases concurrency",afterExit)
                afterExit!!.close()
            }
        }
    }
    @Test fun globalParallelismAndUidBoundCancellation() {
        MockWebServer().use { server -> server.start()
            val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig())).use { b ->
                val a=Channel(stallRead=true); val c=Channel(stallRead=true)
                assertTrue(b.submit(42,request(g,"a",deadline=2000),a)); assertTrue(b.submit(42,request(g,"c",deadline=2000),c))
                assertFalse(b.submit(42,request(g,"third"),Channel())); assertEquals(2,b.activeCount())
                b.cancel(7,"s","a"); assertEquals(2,b.activeCount())
                b.cancel(42,"s","a"); b.cancel(42,"s","c"); complete(b); assertEquals(16,s.chargedTokens(g))
            }
        }
    }
    @Test fun idleChannelDeadlineCancelsEvenWhenOverallTimeRemains() {
        MockWebServer().use { server -> server.start()
            val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig()),BrokerConfig(readMillis=40)).use { b ->
                val c=Channel(stallRead=true); val start=System.nanoTime()
                assertTrue(b.submit(42,request(g,deadline=2000),c)); complete(b)
                assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<1000)
            }
        }
    }
    @Test fun invalidBindingsNeverReadInputOrDispatchAndShutdownCancelsRead() {
        MockWebServer().use { server -> server.start()
            val s=InferenceGrantStore({System.nanoTime()/1000000}); val g=grant(s)
            val b=ProviderBroker(s,{_,_->true},OpenRouterClient.forTest(keys,server.url("/"),BrokerConfig()))
            assertFalse(b.submit(7,request(g),Channel())); assertFalse(b.submit(42,request("unknown"),Channel()))
            val c=Channel(stallRead=true); assertTrue(b.submit(42,request(g),c)); assertTrue(c.entered.await(1,TimeUnit.SECONDS)); b.close(); complete(b); assertEquals(0,server.requestCount)
        }
    }
}
