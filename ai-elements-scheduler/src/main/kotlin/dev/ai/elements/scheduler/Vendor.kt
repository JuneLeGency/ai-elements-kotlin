package dev.ai.elements.scheduler

/** Candidate system screens only. Firmware versions may remove or protect any of these. */
internal enum class Vendor(val instructions: Int, vararg val startup: Pair<String, String>) {
    XIAOMI(
        R.string.scheduler_xiaomi,
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
    ),
    HUAWEI(
        R.string.scheduler_huawei,
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
    ),
    HONOR(
        R.string.scheduler_huawei,
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    ),
    OPPO(
        R.string.scheduler_oppo,
        "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
    ),
    ONEPLUS(
        R.string.scheduler_oppo,
        "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
        "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
    ),
    VIVO(
        R.string.scheduler_vivo,
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
    ),
    MEIZU(
        R.string.scheduler_meizu,
        "com.meizu.safe" to "com.meizu.safe.permission.SmartBGActivity",
    ),
    SAMSUNG(R.string.scheduler_samsung),
    GENERIC(R.string.scheduler_generic),
}

internal fun vendorFor(manufacturer: String, brand: String): Vendor {
    // A sub-brand can require a different settings package from the manufacturer.
    for (name in listOf(brand, manufacturer)) {
        when (name.trim().lowercase()) {
            "xiaomi", "redmi", "poco", "blackshark" -> return Vendor.XIAOMI
            "huawei" -> return Vendor.HUAWEI
            "honor" -> return Vendor.HONOR
            "oppo", "realme", "oplus" -> return Vendor.OPPO
            "oneplus" -> return Vendor.ONEPLUS
            "vivo", "iqoo" -> return Vendor.VIVO
            "meizu" -> return Vendor.MEIZU
            "samsung" -> return Vendor.SAMSUNG
        }
    }
    return Vendor.GENERIC
}
