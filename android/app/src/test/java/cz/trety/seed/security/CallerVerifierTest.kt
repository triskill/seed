package cz.trety.seed.security

import cz.trety.seed.ipc.CallerPolicy
import org.junit.Assert.*
import org.junit.Test

class CallerVerifierTest {
    @Test fun exactUidPackagePermissionAndSignerAreAllRequired() {
        val policy = CallerPolicy("cz.trety.seed.runtime")
        assertTrue(policy.accepts(10, 10, setOf("cz.trety.seed.runtime"), true, true))
        assertFalse(policy.accepts(11, 10, setOf("cz.trety.seed.runtime"), true, true))
        assertFalse(policy.accepts(10, 10, setOf("spoofed"), true, true))
        assertFalse(policy.accepts(10, 10, setOf("cz.trety.seed.runtime", "peer"), true, true))
        assertFalse(policy.accepts(10, 10, setOf("cz.trety.seed.runtime"), false, true))
        assertFalse(policy.accepts(10, 10, setOf("cz.trety.seed.runtime"), true, false))
    }
}
