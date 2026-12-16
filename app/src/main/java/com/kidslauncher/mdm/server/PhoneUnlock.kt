package com.kidslauncher.mdm.server

import android.content.Context
import android.util.Log
import com.kidslauncher.mdm.preferences.LauncherPreferences
import com.kidslauncher.mdm.server.dto.PhoneUnlockRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val LOG_TAG = "PhoneUnlock"

/**
 * The parent PIN typed on the lock screen (v0.62.0): the same as the server's "Unlock" for
 * [DURATION_MS] - only the screen-time lock lifts; the app allowlist, kiosk and app groups stay.
 * (Before v0.62.0 it was the offline override, which lifted *every* restriction for 2 hours and
 * was invisible to the server - still reachable from the PIN-gated Settings screen.)
 *
 * It works offline: it applies on the phone straight away, then [reportIfPending] tells the server
 * on the next sync (kicked off immediately). The server stores it as its own Unlock, shown on the
 * device page as "Unlocked on the phone", unless the parent pressed Lock/Unlock after the PIN was
 * entered. Once reported, the first fresh policy fetch hands control back to the server's
 * `lock_override` ([onFreshPolicy]), so the parent's Lock ends it as usual. A server too old to
 * know the endpoint (404) never takes over, and the phone's own copy simply runs out.
 */
object PhoneUnlock {
    const val DURATION_MS = 60 * 60 * 1000L

    /** True while this phone's own unlock is in force (self-clears once expired). */
    fun isActive(): Boolean {
        val mdm = LauncherPreferences.mdm()
        val until = mdm.phoneUnlockUntilMs()
        if (until <= 0L) return false
        if (System.currentTimeMillis() >= until) {
            clear()
            return false
        }
        return true
    }

    /** Call after the PIN verified: unlock now, then report it. */
    fun start(context: Context) {
        val mdm = LauncherPreferences.mdm()
        val now = System.currentTimeMillis()
        mdm.phoneUnlockEnteredAtMs(now)
        mdm.phoneUnlockUntilMs(now + DURATION_MS)
        mdm.phoneUnlockReported(false)
        reevaluateLockReasonFromCache(context)
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                performMdmSync(appContext)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Sync after the lock-screen PIN failed", e)
            }
        }
    }

    /** Before the policy fetch in [performMdmSync]: tell the server about an unreported unlock. */
    suspend fun reportIfPending(api: MdmApi) {
        val mdm = LauncherPreferences.mdm()
        if (!isActive() || mdm.phoneUnlockReported()) return
        try {
            val response = api.reportPhoneUnlock(
                PhoneUnlockRequest(mdm.phoneUnlockEnteredAtMs(), mdm.phoneUnlockUntilMs())
            )
            if (response.isSuccessful) {
                mdm.phoneUnlockReported(true)
            } else {
                Log.w(LOG_TAG, "Server didn't take the phone unlock: HTTP ${response.code()}")
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Reporting the phone unlock failed", e)
        }
    }

    /** After a fresh policy fetch: once the server has it, the server's lock_override decides. */
    fun onFreshPolicy() {
        if (LauncherPreferences.mdm().phoneUnlockReported()) clear()
    }

    private fun clear() {
        val mdm = LauncherPreferences.mdm()
        mdm.phoneUnlockUntilMs(0L)
        mdm.phoneUnlockReported(false)
    }
}
