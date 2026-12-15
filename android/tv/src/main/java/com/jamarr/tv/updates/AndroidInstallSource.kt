package com.jamarr.tv.updates

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build

/**
 * [InstallSource] from Android's package manager. Android 11+ hides most apps from each other, but always shows an app
 * the one that installed it, so the manifest needs no `<queries>` for this. Several calls into the system: ask off the
 * main thread.
 */
class AndroidInstallSource(private val context: Context) : InstallSource {
    private val packages: PackageManager get() = context.packageManager

    override fun installer(): InstallerInfo? = try {
        var openedAsFile = false
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val source = packages.getInstallSourceInfo(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                openedAsFile = source.packageSource == PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE ||
                    source.packageSource == PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE
            }
            source.installingPackageName
        } else {
            @Suppress("DEPRECATION") packages.getInstallerPackageName(context.packageName)
        }
        name?.let { describe(packages.getPackageInfo(it, PackageManager.GET_PERMISSIONS), openedAsFile) }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun describe(installer: PackageInfo, openedAsFile: Boolean): InstallerInfo? {
        val app = installer.applicationInfo ?: return null
        val name = installer.packageName
        return InstallerInfo(
            packageName = name,
            // Without a label Android answers with the package name.
            label = packages.getApplicationLabel(app).toString().trim().takeIf { it.isNotEmpty() && it != name },
            enabled = app.enabled,
            canBeOpened = packages.getLeanbackLaunchIntentForPackage(name) != null ||
                packages.getLaunchIntentForPackage(name) != null || isLauncher(name),
            // INSTALL_PACKAGES counts when granted (only system apps get it, anybody can ask). The other one didn't exist
            // before Android 12, so there it can only be seen among the permissions asked for.
            canUpdateApps = packages.checkPermission(Manifest.permission.INSTALL_PACKAGES, name) == PackageManager.PERMISSION_GRANTED ||
                installer.requestedPermissions.orEmpty().contains(UPDATE_WITHOUT_ASKING),
            openedAsFile = openedAsFile,
        )
    }

    private fun isLauncher(name: String): Boolean =
        packages.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(name), 0) != null

    private companion object {
        const val UPDATE_WITHOUT_ASKING = "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION"
    }
}
