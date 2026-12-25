package cz.trety.seed.ipc

import org.junit.Assert.*
import org.junit.Test

class SignerPolicyTest {
    @Test fun multipleSignersRequireExactNonemptyCurrentSets() {
        val both = setOf("a", "b")
        assertTrue(compatibleCurrentSigners(both, setOf("b", "a")) { _, _ -> error("unexpected history") })
        assertFalse(compatibleCurrentSigners(both, setOf("b")) { _, _ -> true })
        assertFalse(compatibleCurrentSigners(emptySet<String>(), emptySet()) { _, _ -> true })
    }

    @Test fun onlyVerifiedRotationOfOneCurrentSignerIsCompatible() {
        fun accepts(local: String, peer: String) = compatibleCurrentSigners(setOf(local), setOf(peer)) { own, candidate ->
            candidate == "ancestor" || candidate == (if (own) local else peer)
        }
        assertTrue(accepts("current", "current"))
        assertTrue(accepts("ancestor", "new"))
        assertTrue(accepts("new", "ancestor"))
        assertFalse(accepts("fork1", "fork2"))
    }
}
