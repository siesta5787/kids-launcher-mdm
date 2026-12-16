package com.kidslauncher.mdm.server

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import com.kidslauncher.mdm.server.dto.ProvisioningExtras

private const val LOG_TAG = "ProvisioningActivities"

/**
 * kid-phone-server's "Set up over Wi-Fi" hand-off (server v0.29.0+, `handlers::phone_setup`):
 * right after installing this app over Wireless debugging and making it Device Owner, the server
 * runs
 *
 *     am start -n com.kidslauncher.mdm/.server.AdbSetupActivity \
 *         --es server_url <url> --es tailscale_auth_key <key> --es enrollment_code <code>
 *
 * which saves the server URL, Tailscale key and enrollment code and enrolls - no QR scan or typing
 * on the phone. Then the first sync runs at once, applying the parent's policy (including the
 * debugging block - by then the server has already finished with adb).
 *
 * Who can start it: the manifest requires `MANAGE_PROFILE_AND_DEVICE_OWNERS`, a signature|privileged
 * permission adb's shell holds (it's what `dpm set-device-owner` needs) but no normal app can be
 * granted - so nothing installed on the kid's phone can point this launcher at another server.
 * (`Activity.getLaunchedFromUid` can't tell us the caller instead: shell doesn't share its identity.)
 * Translucent, and finishes at once.
 */
class AdbSetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val extras = ProvisioningExtras.fromIntentExtras(intent)
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        when {
            extras == null -> Log.w(LOG_TAG, "AdbSetupActivity started without server_url/enrollment_code")
            !dpm.isDeviceOwnerApp(packageName) -> Log.w(LOG_TAG, "AdbSetupActivity: not Device Owner, ignoring")
            else -> {
                Log.i(LOG_TAG, "Setup over Wi-Fi - enrolling with ${extras.serverUrl}")
                applyProvisioningExtrasInBackground(this, extras, source = "setup over Wi-Fi", syncAfter = true)
            }
        }
        finish()
    }
}
