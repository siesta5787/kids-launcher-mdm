package com.kidslauncher.mdm.server.dto

import kotlinx.serialization.Serializable

/**
 * The parent PIN was typed on the lock screen - see [com.kidslauncher.mdm.server.PhoneUnlock].
 * Both times are this phone's clock, epoch millis. The server (v0.32.0+) records it as an Unlock
 * until [untilMs], unless the parent pressed Lock/Unlock after [enteredAtMs].
 */
@Serializable
data class PhoneUnlockRequest(
    val enteredAtMs: Long,
    val untilMs: Long,
)
