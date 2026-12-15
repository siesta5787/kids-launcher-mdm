package com.kidslauncher.mdm.server

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import com.kidslauncher.mdm.preferences.LauncherPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val LOG_TAG = "KeyboardPolicy"

/** applicationId of Kids MDM Keyboard (github.com/siesta5787/kids-mdm-keyboard). */
internal const val KEYBOARD_PACKAGE_NAME = "com.kidsmdm.keyboard"

/**
 * Makes Kids MDM Keyboard the only keyboard the kid uses, whenever it's installed and usable:
 *  - `setPermittedInputMethods(listOf(it))`: no other non-system keyboard can be turned on.
 *    Android always leaves system keyboards (Gboard on GMS phones, GrapheneOS's own) allowed,
 *    and refuses the call if another non-system keyboard is already turned on (the result is
 *    logged) - those are normally hidden by the allowlist anyway.
 *  - it's set as the default keyboard (`setSecureSetting(DEFAULT_INPUT_METHOD)`, allowed for a
 *    Device Owner), and [registerObserver] switches back to it the moment anything else becomes
 *    the default - that's what keeps the kid off system keyboards, which can't be blocked. AOSP
 *    selects an installed keyboard set this way even before it's been turned on, and turns it on
 *    at its next keyboard-list rebuild (`InputMethodManagerService`, "Double check that the
 *    default IME is certainly enabled").
 *
 * The parent controls it by ticking the keyboard for a phone on the server (which installs and
 * allowlists it). "Usable" means Android lists its keyboard service (so: installed and not
 * hidden) and it isn't suspended (an app group could do that) - otherwise nothing is forced, so a
 * missing or blocked keyboard never leaves the phone without one. Lifted, like every restriction,
 * by the offline override / pause switch: the permitted list is cleared and the current keyboard
 * left as it is.
 */
object KeyboardPolicy {

    /** Called from [AppEnforcer.apply]; [locked] is false while the override / pause switch is on. */
    fun apply(context: Context, dpm: DevicePolicyManager, admin: ComponentName, locked: Boolean) {
        val imeId = if (locked) usableKeyboardId(context) else null
        try {
            val permitted = dpm.getPermittedInputMethods(admin)
            if (imeId != null) {
                if (permitted != listOf(KEYBOARD_PACKAGE_NAME)) {
                    val ok = dpm.setPermittedInputMethods(admin, listOf(KEYBOARD_PACKAGE_NAME))
                    Log.i(LOG_TAG, "Permitted keyboards limited to $KEYBOARD_PACKAGE_NAME (ok=$ok)")
                }
            } else if (permitted != null) {
                val ok = dpm.setPermittedInputMethods(admin, null)
                Log.i(LOG_TAG, "Permitted keyboards no longer limited (ok=$ok)")
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to set permitted keyboards", e)
        }
        if (imeId != null) makeDefault(context, dpm, admin, imeId)
    }

    /**
     * Watches the default keyboard and puts Kids MDM Keyboard back whenever something else is
     * chosen (the keyboard switcher, the voice-input button, Settings). Our own change triggers
     * it too, which is a no-op since the value then already matches. Main thread only.
     */
    fun registerObserver(context: Context) {
        val appContext = context.applicationContext
        appContext.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD),
            false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    CoroutineScope(Dispatchers.IO).launch { enforceNow(appContext) }
                }
            },
        )
    }

    /** Same as [apply]'s part of a sync, on its own - after the default changes or the keyboard is installed. */
    fun enforceNow(context: Context) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        val overrideActive = OfflineOverride.isActive() || LauncherPreferences.mdm().restrictionsPaused()
        apply(context, dpm, ComponentName(context, MdmDeviceAdminReceiver::class.java), locked = !overrideActive)
    }

    /** Its input method id, if Android lists it (installed, not hidden) and it isn't suspended. */
    private fun usableKeyboardId(context: Context): String? {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val ime = imm.inputMethodList.firstOrNull { it.packageName == KEYBOARD_PACKAGE_NAME } ?: return null
        val suspended = try {
            context.packageManager.isPackageSuspended(KEYBOARD_PACKAGE_NAME)
        } catch (e: Exception) {
            true
        }
        return if (suspended) null else ime.id
    }

    private fun makeDefault(context: Context, dpm: DevicePolicyManager, admin: ComponentName, imeId: String) {
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        if (current == imeId) return
        try {
            dpm.setSecureSetting(admin, Settings.Secure.DEFAULT_INPUT_METHOD, imeId)
            Log.i(LOG_TAG, "Default keyboard set to $imeId (was $current)")
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to set the default keyboard", e)
        }
    }
}
