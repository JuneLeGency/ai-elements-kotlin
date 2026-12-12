package dev.ai.elements.scheduler

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** Observable system settings, not a guarantee that a job or its notification will run on time. */
data class BackgroundAccess(
    val manufacturer: String,
    val notificationsEnabled: Boolean,
    val batteryExempt: Boolean,
    val backgroundRestricted: Boolean?,
) {
    companion object {
        /** Refresh from the host's onResume. Android has no universal auto-start permission query. */
        fun read(context: Context): BackgroundAccess = BackgroundAccess(
            Build.MANUFACTURER,
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
            if (Build.VERSION.SDK_INT >= 28) context.getSystemService(ActivityManager::class.java).isBackgroundRestricted else null,
        )

        /** Readable fallback instructions for the current device and locale. */
        fun guidance(context: Context): String = context.getString(device().instructions)

        /** Kept for callers that only need to know whether a settings activity opened. */
        fun openSettings(context: Context, page: BackgroundSettings): Boolean = launchSettings(context, page) != null

        /**
         * Call only on a user tap. Returns the page Android accepted (possibly APP_DETAILS),
         * or null if even the fallback was unavailable. The user controls all changes.
         */
        fun launchSettings(context: Context, page: BackgroundSettings): BackgroundSettings? {
            val uri = Uri.fromParts("package", context.packageName, null)
            val device = device()
            val intents = when (page) {
                BackgroundSettings.NOTIFICATIONS -> listOf(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
                BackgroundSettings.BATTERY -> listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                BackgroundSettings.POWER_SAVER -> {
                    // Google emulator images without Flipendo can crash inside the saver activity
                    // after startActivity succeeds. Their battery overview is still usable.
                    val overview = Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                    if (Build.PRODUCT.startsWith("sdk_gphone")) listOf(overview)
                    else listOf(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), overview)
                }
                BackgroundSettings.APP_POWER -> buildList {
                    if (device == Vendor.XIAOMI) {
                        add(Intent().setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                            .putExtra("package_name", context.packageName)
                            .putExtra("package_label", context.applicationInfo.loadLabel(context.packageManager).toString()))
                    }
                    // Supported by some Settings builds (including HyperOS 4), not a platform contract.
                    add(Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL", uri).setPackage("com.android.settings"))
                }
                BackgroundSettings.AUTO_START -> device.startup.map { (pkg, activity) ->
                    Intent().setClassName(pkg, activity)
                }
                BackgroundSettings.APP_DETAILS -> emptyList()
            }
            return launchWithFallback(page, intents, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) {
                context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        private fun device() = vendorFor(Build.MANUFACTURER, Build.BRAND)
    }
}

enum class BackgroundSettings { NOTIFICATIONS, BATTERY, AUTO_START, APP_POWER, POWER_SAVER, APP_DETAILS }

internal fun <T> launchWithFallback(
    requested: BackgroundSettings,
    candidates: List<T>,
    details: T,
    launch: (T) -> Unit,
): BackgroundSettings? {
    for (intent in candidates + details) {
        try {
            launch(intent)
            return if (intent === details) BackgroundSettings.APP_DETAILS else requested
        } catch (_: ActivityNotFoundException) {
            // The ROM no longer ships this screen.
        } catch (_: SecurityException) {
            // A system-only activity may still resolve on this ROM.
        }
    }
    return null
}
