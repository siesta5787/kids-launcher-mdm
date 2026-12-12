package com.kidslauncher.mdm.apps

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import com.kidslauncher.mdm.preferences.LauncherPreferences
import com.kidslauncher.mdm.server.OfflineOverride
import com.kidslauncher.mdm.server.cachedPolicy

/**
 * Which apps the launcher's own lists (the drawer via [AppFilter], and the home screen's list)
 * must leave out: anything OS-suspended (a paused Play Store, a blocked app group), plus anything
 * off the parent's allowlist, judged from the cached policy rather than from whether Android
 * actually hid it.
 *
 * The allowlist check exists because hiding can fail to happen: an app the OS still lists (e.g.
 * the system Settings app showing on the onn tablet, 2026-12-12) would otherwise show up in the
 * launcher, and then do nothing when tapped because kiosk pinning blocks it. Same "fully open"
 * rule as [com.kidslauncher.mdm.server.AppEnforcer.apply]: no allowlist while an offline override
 * or the pause switch is on, or while this app isn't Device Owner (nothing is enforced then).
 *
 * Build one per list refresh: it reads the cached policy once, up front.
 */
class MdmBlockedApps(private val context: Context) {

    private val allowedPackages: Set<String>? = run {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val restrictionsLifted =
            OfflineOverride.isActive() || LauncherPreferences.mdm().restrictionsPaused()
        if (!dpm.isDeviceOwnerApp(context.packageName) || restrictionsLifted) {
            null
        } else {
            cachedPolicy()?.allowlist?.takeIf { it.isNotEmpty() }?.toSet()
        }
    }

    fun isBlocked(info: AbstractDetailedAppInfo): Boolean {
        val packageName = (info.getRawInfo() as? AppInfo)?.packageName ?: return false
        if (packageName == context.packageName) return false
        if (allowedPackages != null && packageName !in allowedPackages) return true
        return try {
            context.packageManager.isPackageSuspended(packageName)
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
