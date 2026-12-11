package com.jamarr.tv.updates

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Installs Jamarr's own update with [PackageInstaller]. On Android 12+ it asks to skip the confirmation, which
 * Android grants once Jamarr installed the current build itself; otherwise Android shows "Update Jamarr?".
 * The outcome comes back through [InstallResultReceiver].
 */
class PackageInstallerApk(private val context: Context) : ApkInstaller {
    override fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override suspend fun install(apk: File, dm: File?) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length() + (dm?.length() ?: 0))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                session.write("$NAME.apk", apk)
                // The dex metadata pairs with the APK of the same name (Android stages them as base.apk + base.dm)
                // and makes ART compile the Baseline Profile at install (`install-dm`) instead of in a later idle job.
                if (dm != null) session.write("$NAME.dm", dm)
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
            // Mutable: the installer adds the status extras.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val result = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
        }
    }

    override val results: Flow<InstallResult> get() = InstallEvents.results

    private fun PackageInstaller.Session.write(name: String, file: File) {
        file.inputStream().use { input ->
            openWrite(name, 0, file.length()).use { out ->
                input.copyTo(out)
                fsync(out)
            }
        }
    }

    private companion object {
        const val NAME = "jamarr-tv"
    }
}

/** Install outcomes, from the receiver to the updater (same process). */
internal object InstallEvents {
    val results = MutableSharedFlow<InstallResult>(extraBufferCapacity = 4)
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "install status $status ${message.orEmpty()}")
        val result = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's "Update Jamarr?" confirmation. Jamarr is in front (the user pressed Update), so it may open it.
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { InstallEvents.results.tryEmit(InstallResult.Failure("Android's confirmation didn't open")) }
                }
                return
            }
            PackageInstaller.STATUS_SUCCESS -> InstallResult.Success
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallResult.Cancelled
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                InstallResult.Failure(message ?: "it is signed differently from the installed app")
            PackageInstaller.STATUS_FAILURE_STORAGE -> InstallResult.Failure("the TV is out of storage")
            else -> InstallResult.Failure(message ?: "Android refused it (status $status)")
        }
        InstallEvents.results.tryEmit(result)
    }

    private companion object {
        const val TAG = "JamarrTvUpdate"
    }
}
