package com.ciphwren.android.utils

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.net.toUri


fun packageInstalled(context: Context, packageName: String): Boolean {
    try {
        context.packageManager.getPackageInfo(packageName, 0)
    } catch (e: PackageManager.NameNotFoundException) {
        return false
    }

    return true
}

/**
 * Opens the page of [packageName] in an app store (market:// link, handled by Google Play, F-Droid and other
 * stores), or its F-Droid page in the browser when no store is installed.
 */
fun openAppInStore(context: Context, packageName: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri()))
    } catch (e: ActivityNotFoundException) {
        context.startActivity(Intent(Intent.ACTION_VIEW, "https://f-droid.org/packages/$packageName/".toUri()))
    }
}

/** Package name of the app (store) which installed this app, or null if unknown (e.g. installed from an APK) */
fun installerPackageName(context: Context): String? {
    val pm = context.packageManager
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        else
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }
}
