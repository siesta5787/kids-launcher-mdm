package com.kidslauncher.mdm.server.dto

import android.content.Intent

/**
 * The server URL, Tailscale auth key and enrollment code kid-phone-server's Set up over Wi-Fi hands
 * to [com.kidslauncher.mdm.server.AdbSetupActivity] (v0.62.0 removed the QR-code ways in).
 */
data class ProvisioningExtras(
    val serverUrl: String,
    val tailscaleAuthKey: String,
    val enrollmentCode: String,
) {
    companion object {
        /**
         * `am start --es server_url ... --es tailscale_auth_key ... --es enrollment_code ...` from
         * kid-phone-server's "Set up over Wi-Fi" - see [com.kidslauncher.mdm.server.AdbSetupActivity].
         */
        fun fromIntentExtras(intent: Intent?): ProvisioningExtras? {
            intent ?: return null
            val serverUrl = intent.getStringExtra("server_url").orEmpty().trim()
            val enrollmentCode = intent.getStringExtra("enrollment_code").orEmpty().trim()
            if (serverUrl.isBlank() || enrollmentCode.isBlank()) return null
            return ProvisioningExtras(
                serverUrl = serverUrl,
                tailscaleAuthKey = intent.getStringExtra("tailscale_auth_key").orEmpty().trim(),
                enrollmentCode = enrollmentCode,
            )
        }
    }
}
