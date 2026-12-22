package com.multiventana.data.android

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import com.multiventana.domain.model.AppInfo
import com.multiventana.domain.port.AppRepository

class PackageAppRepository(
    private val pm: PackageManager,
    private val ownPackage: String,
) : AppRepository {

    override fun launchableApps(): List<AppInfo> =
        query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
            .filter { it.activityInfo.packageName != ownPackage }
            .map {
                val pkg = it.activityInfo.packageName
                AppInfo(it.loadLabel(pm).toString(), pkg, "$pkg/${it.activityInfo.name}")
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }

    override fun protectedPackages(): Set<String> {
        val homes = query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            .map { it.activityInfo.packageName }
        return (homes + ownPackage + "com.android.systemui" + "android").toSet()
    }

    @Suppress("DEPRECATION")
    private fun query(intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            pm.queryIntentActivities(intent, 0)
        }
}
