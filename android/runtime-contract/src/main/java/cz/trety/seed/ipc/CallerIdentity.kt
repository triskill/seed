package cz.trety.seed.ipc

import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build

class CallerPolicy(private val approvedPackage: String, private val expectedVersion: Long? = null) {
    fun accepts(callingUid: Int, installedUid: Int, packages: Set<String>?, permission: Boolean, signer: Boolean,
        sharedUserId: String? = null, version: Long? = null) =
        callingUid == installedUid && packages == setOf(approvedPackage) && permission && signer &&
            sharedUserId == null && (expectedVersion == null || version == expectedVersion)
}

/** Server-configured package and permission, never values from a request. Do not cache identity. */
class AndroidCallerIdentity(private val context: Context, private val approvedPackage: String,
    private val permission: String, expectedVersion: Long? = null) {
    private val policy = CallerPolicy(approvedPackage, expectedVersion)
    @Suppress("DEPRECATION")
    fun verify(): Int {
        val uid = Binder.getCallingUid()
        val pid = Binder.getCallingPid()
        val pm = context.packageManager
        val accepted = try {
            // Package visibility can hide a sibling sharing the approved package's UID.
            val installed = pm.getPackageInfo(approvedPackage, 0)
            val version = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            policy.accepts(uid, installed.applicationInfo?.uid ?: -1,
                pm.getPackagesForUid(uid)?.toSet(),
                context.checkPermission(permission, pid, uid) == PackageManager.PERMISSION_GRANTED,
                compatibleInstalledSigners(pm, context.packageName, approvedPackage), installed.sharedUserId, version)
        } catch (_: PackageManager.NameNotFoundException) { false }
        if (!accepted) throw SecurityException("IPC caller denied")
        return uid
    }
}

/** Read fresh installed identities in both directions. Never compare only historic ancestors. */
@Suppress("DEPRECATION")
fun compatibleInstalledSigners(pm: PackageManager, local: String, peer: String): Boolean {
    if (Build.VERSION.SDK_INT < 28) return pm.checkSignatures(local, peer) == PackageManager.SIGNATURE_MATCH
    val ownInfo = pm.getPackageInfo(local, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return false
    val peerInfo = pm.getPackageInfo(peer, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return false
    val own = ownInfo.apkContentsSigners?.toSet() ?: return false
    val remote = peerInfo.apkContentsSigners?.toSet() ?: return false
    if (ownInfo.hasMultipleSigners() != (own.size > 1) || peerInfo.hasMultipleSigners() != (remote.size > 1)) return false
    return compatibleCurrentSigners(own, remote) { checkLocal, candidate ->
        pm.hasSigningCertificate(if (checkLocal) local else peer, candidate.toByteArray(), PackageManager.CERT_INPUT_RAW_X509)
    }
}

internal fun <T> compatibleCurrentSigners(own: Set<T>, peer: Set<T>, inLineage: (Boolean, T) -> Boolean): Boolean {
    if (own.isEmpty() || peer.isEmpty()) return false
    if (own.size > 1 || peer.size > 1) return own == peer
    return inLineage(false, own.single()) || inLineage(true, peer.single())
}
