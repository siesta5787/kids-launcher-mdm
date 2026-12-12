package com.kidslauncher.mdm.ui

import android.app.Activity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Same screen-size cutoff Launcher3 uses to decide a device is a tablet (`TABLET_MIN_DPS`) and
 * draws its taskbar.
 */
private const val TASKBAR_MIN_SMALLEST_WIDTH_DP = 600

/**
 * Hides the stock taskbar (the dock of Settings/Chrome/Play Store icons) on tablets while this
 * activity's window is showing - seen on the onn 11" tablet, 2026-12-12.
 *
 * The taskbar isn't drawn by the stock launcher's home screen, so pinning this app as HOME
 * doesn't remove it: SystemUI binds to Launcher3/Quickstep's TouchInteractionService (the
 * recents + gesture-navigation provider, which no other app can replace) and on large screens
 * that service also draws the taskbar - with a third-party HOME it uses its
 * FallbackTaskbarUIController and shows the taskbar anyway. Lock-task (kiosk) mode doesn't hide it
 * either: Launcher3 only stashes it for screen pinning (`SYSUI_STATE_SCREEN_PINNING`, which
 * SystemUI sets for LOCK_TASK_MODE_PINNED, not the Device Owner's LOCK_TASK_MODE_LOCKED), and
 * reads the lock-task disable flags only for the rotation button. Hiding Quickstep itself would
 * break recents and gesture navigation. What does hide it is the window hiding the navigation
 * bar, since the taskbar is the navigation-bar inset source on tablets.
 *
 * A swipe up from the bottom edge shows it briefly (BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE).
 * Anything the kid taps there is still held back by kiosk pinning and hiding. Phones are left
 * alone. Doesn't touch preferences or storage, so it's safe before the first unlock.
 */
fun Activity.hideTaskbarOnTablets() {
    if (resources.configuration.smallestScreenWidthDp < TASKBAR_MIN_SMALLEST_WIDTH_DP) return
    WindowCompat.getInsetsController(window, window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.navigationBars())
    }
}
