package com.kidslauncher.mdm.server.dto

import kotlinx.serialization.Serializable

/**
 * Kids MDM IM's parental controls, as set on the server's Messenger page - see
 * [com.kidslauncher.mdm.server.AppEnforcer.applyMessengerConfig]. Null on/off values mean "set on
 * the phone": the messenger leaves its own setting alone. [revision] goes up on every save; the
 * messenger applies the whole set each time it changes.
 */
@Serializable
data class ImConfig(
    val revision: Long,
    val blockVoiceCalls: Boolean? = null,
    val blockVideoCalls: Boolean? = null,
    val approvedContactsOnly: Boolean? = null,
    val approvedContacts: List<ImContact> = emptyList(),
    val mollysocketUrl: String? = null,
)

/** A phone number (digits, optional leading +) or Signal username, and the parent's name for them. */
@Serializable
data class ImContact(
    val address: String,
    val label: String = "",
)
