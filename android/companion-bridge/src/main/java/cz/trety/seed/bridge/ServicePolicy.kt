package cz.trety.seed.bridge

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Process
import cz.trety.seed.ipc.compatibleInstalledSigners

/** Native configuration, never built from a caller's Intent or guest input. */
internal class ServicePolicy(
    val client: String, val server: String, val service: String, val permission: String, val version: Long,
) {
    fun accepts(e: ServiceEvidence?) = e != null && e.client == client && e.server == server && e.service == service &&
        e.uid > 0 && e.uid != e.clientUid && e.uid == e.serviceUid && e.packages == setOf(server) &&
        e.version == version && e.installedAt > 0 && e.updatedAt > 0 && e.signers.isNotEmpty() && e.compatible &&
        e.permission == permission && e.permissionOwner == server && e.signatureOnly && e.granted &&
        e.enabled && e.exported && !e.isolatedOrExternal

    fun matches(before: ServiceEvidence, after: ServiceEvidence?) = before == after && accepts(after)

    @Suppress("DEPRECATION")
    fun inspect(context: Context): ServiceEvidence? {
        if (Build.VERSION.SDK_INT < 30 || context.packageName != client) return null
        val pm = context.packageManager
        val installed = pm.getPackageInfo(server, PackageManager.GET_SIGNING_CERTIFICATES)
        val app = installed.applicationInfo ?: return null
        if (installed.sharedUserId != null || installed.packageName != server || app.packageName != server) return null
        val info = pm.getServiceInfo(ComponentName(server, service), 0)
        val guard = pm.getPermissionInfo(permission, 0)
        if (guard.name != permission || info.applicationInfo.packageName != server) return null
        return ServiceEvidence(context.packageName, Process.myUid(), info.packageName, info.name, app.uid,
            info.applicationInfo.uid, pm.getPackagesForUid(app.uid)?.toSet(), installed.longVersionCode,
            installed.firstInstallTime, installed.lastUpdateTime,
            installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet() ?: return null,
            compatibleInstalledSigners(pm, client, server), info.permission, guard.packageName,
            guard.protectionLevel == PermissionInfo.PROTECTION_SIGNATURE,
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED,
            app.enabled && info.enabled && info.applicationInfo.enabled, info.exported,
            info.flags and (ServiceInfo.FLAG_ISOLATED_PROCESS or ServiceInfo.FLAG_EXTERNAL_SERVICE) != 0)
    }
}

internal data class ServiceEvidence(
    val client: String, val clientUid: Int, val server: String, val service: String,
    val uid: Int, val serviceUid: Int, val packages: Set<String>?, val version: Long,
    val installedAt: Long, val updatedAt: Long, val signers: Set<String>, val compatible: Boolean,
    val permission: String?, val permissionOwner: String, val signatureOnly: Boolean, val granted: Boolean,
    val enabled: Boolean, val exported: Boolean, val isolatedOrExternal: Boolean,
) {
    override fun toString() = "ServiceEvidence(redacted)"
}
