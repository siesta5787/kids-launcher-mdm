package com.kidslauncher.mdm.server

import android.content.Context
import android.os.PersistableBundle
import android.util.Log
import com.kidslauncher.mdm.R
import com.kidslauncher.mdm.preferences.LauncherPreferences
import com.kidslauncher.mdm.server.dto.EnrollRequest
import com.kidslauncher.mdm.server.dto.ProvisioningExtras
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val LOG_TAG = "Provisioning"

/**
 * Saves the server URL/Tailscale key and enrolls in one shot from a [ProvisioningExtras] -
 * shared by [com.kidslauncher.mdm.server.MdmDeviceAdminReceiver.onProfileProvisioningComplete]
 * (Android's native zero-touch flow), the in-app QR scanner and [AdbSetupActivity], so there is
 * exactly one enroll code path regardless of how Device Owner was granted.
 *
 * The code is kept as [LauncherPreferences.mdm] `pending_enrollment_code` until the enroll
 * succeeds or the server rejects it, so a failed attempt gets retried (see [enrollWithCode]) instead
 * of the phone silently staying un-enrolled. Must be called off the main thread.
 */
suspend fun applyProvisioningExtras(context: Context, extras: ProvisioningExtras): EnrollOutcome {
    val mdm = LauncherPreferences.mdm()
    mdm.serverUrl(extras.serverUrl)
    if (extras.tailscaleAuthKey.isNotBlank()) {
        mdm.tailscaleAuthKey(extras.tailscaleAuthKey)
    }
    return enrollWithCode(context, extras.serverUrl, extras.enrollmentCode)
}

/** Result of one enroll attempt. [message] is parent-facing and already saved as the status. */
sealed class EnrollOutcome {
    object Enrolled : EnrollOutcome()

    /** The server turned the code down (expired, used, unknown) - retrying can't help. */
    data class Rejected(val message: String) : EnrollOutcome()

    /** Network/tailnet/server trouble - the code is kept and retried. */
    data class Failed(val message: String) : EnrollOutcome()

    /** A retry skipped because its code was replaced by a newer setup. */
    object Superseded : EnrollOutcome()
}

private val enrollMutex = Mutex()

/**
 * Brings the tailnet up first, then enrolls with [code] (single-use on the server). Before the
 * retry existed, a slow first tailnet join (seen on a new onn tablet, 2026-12-12: Tailscale joined,
 * but the enroll right after setup over Wi-Fi never happened) left the phone un-enrolled with
 * nothing on screen: [TsnetClient.connectFromPreferences] gives up after 30 s, the enroll then
 * can't resolve the `*.ts.net` server address, and the code was dropped.
 *
 * Serialized, and skipped if another attempt already enrolled the phone, so two callers never
 * spend the same code twice.
 */
suspend fun enrollWithCode(
    context: Context,
    serverUrl: String,
    code: String,
    onlyIfPending: Boolean = false,
): EnrollOutcome =
    enrollMutex.withLock {
        val mdm = LauncherPreferences.mdm()
        // A retry whose code is no longer pending: another attempt already used it, or a newer
        // setup replaced it. Don't spend it again (the server would reject it and leave a
        // misleading status behind).
        if (onlyIfPending && mdm.pendingEnrollmentCode() != code) {
            return@withLock if (mdm.deviceToken().isNullOrBlank()) EnrollOutcome.Superseded else EnrollOutcome.Enrolled
        }
        mdm.pendingEnrollmentCode(code)

        // No-ops if there's no key and no saved identity, or it's already connected.
        val tailnetIp = TsnetClient.connectFromPreferences(context)
        if (tailnetIp == null && !TsnetClient.connected && !mdm.tailscaleAuthKey().isNullOrBlank()) {
            Log.w(LOG_TAG, "Tailnet connection failed or timed out before enroll attempt")
        }

        val outcome = try {
            val response = createMdmApi(serverUrl).enroll(EnrollRequest(code))
            val body = response.body()
            when {
                response.isSuccessful && body != null -> {
                    mdm.deviceToken(body.deviceToken)
                    mdm.enrolled(true)
                    EnrollOutcome.Enrolled
                }
                response.code() in REJECTED_CODES ->
                    EnrollOutcome.Rejected(context.getString(R.string.enroll_error_rejected))
                else -> EnrollOutcome.Failed(context.getString(R.string.enroll_error_http, response.code()))
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Enroll attempt failed", e)
            EnrollOutcome.Failed(
                context.getString(R.string.enroll_error_unreachable, e.message ?: e.javaClass.simpleName)
            )
        }

        when (outcome) {
            EnrollOutcome.Enrolled -> {
                mdm.pendingEnrollmentCode(null)
                mdm.enrollStatus(null)
            }
            is EnrollOutcome.Rejected -> {
                mdm.pendingEnrollmentCode(null)
                saveEnrollStatus(outcome.message)
            }
            is EnrollOutcome.Failed -> saveEnrollStatus(outcome.message)
            EnrollOutcome.Superseded -> {}
        }
        outcome
    }

/** HTTP statuses that mean the code itself was refused (the server sends 401 for a bad/expired one). */
private val REJECTED_CODES = setOf(400, 401, 403, 404, 410)

private fun saveEnrollStatus(message: String) {
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    LauncherPreferences.mdm().enrollStatus("$time\t$message")
}

/** The last enroll problem as (time, message), or null if there's none to show. */
fun lastEnrollStatus(): Pair<String, String>? {
    val raw = LauncherPreferences.mdm().enrollStatus()?.takeIf { it.isNotBlank() } ?: return null
    val parts = raw.split('\t', limit = 2)
    return if (parts.size == 2) parts[0] to parts[1] else "" to raw
}

/**
 * One more try with a code an earlier attempt couldn't use - from [performMdmSync], i.e. every
 * periodic sync and "Sync now", so a phone that's still not enrolled after the setup-time retries
 * (or whose process died during them) keeps trying. Returns true if the phone is enrolled now.
 */
suspend fun retryPendingEnrollment(context: Context): Boolean {
    val mdm = LauncherPreferences.mdm()
    if (!mdm.deviceToken().isNullOrBlank()) return true
    val code = mdm.pendingEnrollmentCode()?.takeIf { it.isNotBlank() } ?: return false
    val serverUrl = mdm.serverUrl()?.takeIf { it.isNotBlank() } ?: return false
    Log.i(LOG_TAG, "Retrying the pending enrollment")
    return enrollWithCode(context, serverUrl, code, onlyIfPending = true) == EnrollOutcome.Enrolled
}

/** Waits between the background retries right after setup: 10 s, 20 s, 40 s, then every minute. */
private val RETRY_DELAYS_MS = listOf(10_000L, 20_000L, 40_000L)
private const val RETRY_MAX_DELAY_MS = 60_000L

/** Server-side enrollment codes from setup last 30 minutes - no point retrying past that. */
private const val RETRY_WINDOW_MS = 30 * 60_000L

private val nativeProvisioningExtrasHandled = AtomicBoolean(false)

/**
 * Entry point for Android's native QR/zero-touch flow specifically. On Android 12+ the same
 * admin extras bundle reaches this app twice - once via [ProvisioningComplianceActivity]
 * (`ADMIN_POLICY_COMPLIANCE`) and once via
 * [MdmDeviceAdminReceiver.onProfileProvisioningComplete] - and which one fires (or whether both
 * do) varies by Android version and OEM setup wizard. Enrolling twice with the same single-use
 * enrollment code would at best log a spurious failure and at worst race two device tokens, so
 * only the first caller per process actually enrolls; the rest no-op.
 *
 * Fire-and-forget on [Dispatchers.IO] - callers are a setup-wizard-blocking activity and a
 * broadcast receiver, neither of which should wait out [TsnetClient]'s up-to-30s connect. [onDone]
 * runs after the attempt either way (or immediately if skipped), for the receiver's `goAsync()`.
 */
fun applyNativeProvisioningExtrasOnce(
    context: Context,
    bundle: PersistableBundle?,
    onDone: () -> Unit = {},
) {
    val extras = ProvisioningExtras.fromAdminExtrasBundle(bundle)
    if (extras == null) {
        Log.i(LOG_TAG, "No admin extras bundle from provisioning - skipping auto-enroll")
        onDone()
        return
    }
    if (!nativeProvisioningExtrasHandled.compareAndSet(false, true)) {
        Log.i(LOG_TAG, "Provisioning extras already applied this process - skipping duplicate")
        onDone()
        return
    }

    applyProvisioningExtrasInBackground(context, extras, source = "provisioning QR", syncAfter = false, onDone)
}

/**
 * Saves [extras] and enrolls on [Dispatchers.IO] without blocking the caller (an activity or a
 * receiver), then runs [onDone] either way. With [syncAfter], a successful enroll is followed
 * straight away by a full sync, so the parent's policy (kiosk, debugging block, ...) applies now
 * rather than on the next timer tick - not for the native QR flow, whose setup wizard is still
 * running at that point and shouldn't have apps hidden underneath it.
 */
fun applyProvisioningExtrasInBackground(
    context: Context,
    extras: ProvisioningExtras,
    source: String,
    syncAfter: Boolean,
    onDone: () -> Unit = {},
) {
    val appContext = context.applicationContext
    CoroutineScope(Dispatchers.IO).launch {
        try {
            val startedAt = System.currentTimeMillis()
            var outcome = applyProvisioningExtras(appContext, extras)
            var attempt = 0
            // Keep at it while the problem is the network/tailnet rather than the code itself -
            // CommandListenerService's foreground service keeps this process alive meanwhile, and
            // performMdmSync's retryPendingEnrollment covers it if the process dies.
            while (outcome is EnrollOutcome.Failed &&
                System.currentTimeMillis() - startedAt < RETRY_WINDOW_MS
            ) {
                Log.w(LOG_TAG, "Auto-enroll from $source failed (${outcome.message}), retrying")
                delay(RETRY_DELAYS_MS.getOrElse(attempt) { RETRY_MAX_DELAY_MS })
                attempt++
                outcome = enrollWithCode(appContext, extras.serverUrl, extras.enrollmentCode, onlyIfPending = true)
            }
            when (outcome) {
                EnrollOutcome.Enrolled -> {
                    Log.i(LOG_TAG, "Auto-enrolled from $source")
                    if (syncAfter) {
                        try {
                            performMdmSync(appContext)
                        } catch (e: Exception) {
                            Log.w(LOG_TAG, "First sync after enrolling from $source failed", e)
                        }
                    }
                }
                is EnrollOutcome.Rejected -> Log.w(LOG_TAG, "Auto-enroll from $source rejected: ${outcome.message}")
                is EnrollOutcome.Failed -> Log.w(LOG_TAG, "Auto-enroll from $source gave up for now: ${outcome.message}")
                EnrollOutcome.Superseded -> Log.i(LOG_TAG, "Auto-enroll from $source replaced by a newer setup")
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Auto-enroll from $source failed", e)
        } finally {
            onDone()
        }
    }
}
