package cz.trety.seed.ipc

import org.junit.Assert.*
import org.junit.Test

class SignerPolicyTest {
    @Test fun filteredSiblingAndWrongFixtureVersionRemainDenied() {
        val policy = CallerPolicy("client", 1)
        fun accepts(shared: String?, version: Long) =
            policy.accepts(101, 101, setOf("client"), true, true, shared, version)
        assertTrue(accepts(null, 1))
        assertFalse(accepts("unseen.sibling", 1))
        assertFalse(accepts(null, 2))
    }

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
