package cz.trety.seed.ipc

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build

class CallerPolicy(private val approvedPackage: String) {
    fun accepts(callingUid: Int, installedUid: Int, packages: Set<String>?, permission: Boolean, signer: Boolean) =
        callingUid == installedUid && packages == setOf(approvedPackage) && permission && signer
}

/** Server-configured package and permission, never values from a request. Do not cache identity. */
class AndroidCallerIdentity(private val context: Context, private val approvedPackage: String, private val permission: String) {
    private val policy = CallerPolicy(approvedPackage)
    fun verify(): Int {
        val uid = Binder.getCallingUid()
        val pid = Binder.getCallingPid()
        val pm = context.packageManager
        val accepted = try {
            policy.accepts(uid, pm.getApplicationInfo(approvedPackage, 0).uid,
                pm.getPackagesForUid(uid)?.toSet(),
                context.checkPermission(permission, pid, uid) == PackageManager.PERMISSION_GRANTED,
                compatibleSigners(pm))
        } catch (_: PackageManager.NameNotFoundException) { false }
        if (!accepted) throw SecurityException("IPC caller denied")
        return uid
    }
    @Suppress("DEPRECATION")
    private fun compatibleSigners(pm: PackageManager): Boolean {
        val local = context.packageName
        if (Build.VERSION.SDK_INT < 28) return pm.checkSignatures(local, approvedPackage) == PackageManager.SIGNATURE_MATCH
        val own = pm.getPackageInfo(local, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return false
        val peer = pm.getPackageInfo(approvedPackage, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return false
        val ownCurrent = own.apkContentsSigners ?: return false
        val peerCurrent = peer.apkContentsSigners ?: return false
        if (ownCurrent.isEmpty() || peerCurrent.isEmpty()) return false
        // Multi-signer packages cannot rotate: require exact current signer sets.
        if (own.hasMultipleSigners() || peer.hasMultipleSigners()) return ownCurrent.toSet() == peerCurrent.toSet()
        // hasSigningCertificate verifies installed signing history, including platform-verified rotation.
        // Require one current signer to be in the other's lineage, not just a common old ancestor.
        return pm.hasSigningCertificate(approvedPackage, ownCurrent.single().toByteArray(), PackageManager.CERT_INPUT_RAW_X509) ||
            pm.hasSigningCertificate(local, peerCurrent.single().toByteArray(), PackageManager.CERT_INPUT_RAW_X509)
    }
}
