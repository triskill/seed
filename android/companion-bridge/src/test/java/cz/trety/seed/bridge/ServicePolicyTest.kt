package cz.trety.seed.bridge

import org.junit.Assert.*
import org.junit.Test

class ServicePolicyTest {
    private val policy = ServicePolicy("client", "server", "server.Broker", "server.INFER", 1)
    private val installed = ServiceEvidence("client", 101, "server", "server.Broker", 102, 102,
        setOf("server"), 1, 123, 456, setOf("certificate"), true, "server.INFER", "server",
        true, true, true, true, false)

    @Test fun exactVerifiedInstallationOnly() {
        assertTrue(policy.accepts(installed))
        assertFalse(policy.accepts(null))
        for (invalid in listOf(
            installed.copy(client = "other"), installed.copy(server = "other"), installed.copy(service = "other"),
            installed.copy(uid = 101, serviceUid = 101), installed.copy(uid = -1, serviceUid = -1),
            installed.copy(serviceUid = 103), installed.copy(packages = null),
            installed.copy(packages = setOf("server", "another")), installed.copy(packages = setOf("another")),
            installed.copy(version = 0), installed.copy(version = 2), installed.copy(installedAt = 0),
            installed.copy(updatedAt = 0), installed.copy(signers = emptySet()), installed.copy(compatible = false),
            installed.copy(permission = null), installed.copy(permission = "other"), installed.copy(permissionOwner = "other"),
            installed.copy(signatureOnly = false), installed.copy(granted = false), installed.copy(enabled = false),
            installed.copy(exported = false), installed.copy(isolatedOrExternal = true),
        )) assertFalse(policy.accepts(invalid))
    }

    @Test fun installCannotChangeBetweenRegistrationAndCallback() {
        assertTrue(policy.matches(installed, installed.copy()))
        for (changed in listOf(null, installed.copy(uid = 103, serviceUid = 103), installed.copy(installedAt = 124),
            installed.copy(updatedAt = 457), installed.copy(signers = setOf("rotated")), installed.copy(enabled = false))) {
            assertFalse(policy.matches(installed, changed))
        }
        assertFalse(policy.matches(installed.copy(compatible = false), installed.copy(compatible = false)))
    }
}
