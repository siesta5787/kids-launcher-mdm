package com.kidslauncher.mdm.apps

import android.content.Context
import com.kidslauncher.mdm.preferences.LauncherPreferences
import java.util.Locale

class AppFilter(
    var context: Context,
    var hiddenVisibility: AppSetVisibility = AppSetVisibility.HIDDEN,
    var pinnedVisibility: AppSetVisibility = AppSetVisibility.VISIBLE
) {

    operator fun invoke(apps: List<AbstractDetailedAppInfo>): List<AbstractDetailedAppInfo> {
        var apps =
            apps.sortedBy { app -> app.getCustomLabel(context).lowercase(Locale.ROOT) }

        val hidden = LauncherPreferences.apps().hidden() ?: setOf()
        val pinned = LauncherPreferences.minimalist().apps() ?: setOf()
        // Belt-and-suspenders alongside DevicePolicyManager.setApplicationHidden: leaves out
        // paused apps and anything off the allowlist even when Android still lists it.
        val blocked = MdmBlockedApps(context)

        apps = apps.filter { info ->
            hiddenVisibility.predicate(hidden, info)
                    && pinnedVisibility.predicate(pinned, info)
                    && !blocked.isBlocked(info)
        }

        return apps
    }

    companion object {
        enum class AppSetVisibility(
            val predicate: (set: Set<AbstractAppInfo>, AbstractDetailedAppInfo) -> Boolean
        ) {
            VISIBLE({ _, _ -> true }),
            HIDDEN({ set, appInfo -> !set.contains(appInfo.getRawInfo()) }),
            EXCLUSIVE({ set, appInfo -> set.contains(appInfo.getRawInfo()) }),
            ;
        }
    }
}