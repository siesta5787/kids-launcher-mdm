package com.kidslauncher.mdm.ui

import android.text.method.PasswordTransformationMethod
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import com.kidslauncher.mdm.R

/**
 * Keeps password managers away from the parent-PIN dialog (lock screen and Settings gate, both
 * `dialog_offline_override_pin`). Proton Pass's autofill offered itself there (2026-12-15),
 * showing what it had saved to whoever held the locked phone - `importantForAutofill="no"` on a
 * `numberPassword` field wasn't enough, since recent Android versions can still send a fill request
 * for any password-type field. So the field is a plain number field (not a password type at all,
 * so nothing treats it as a credential) that still shows dots, and the whole dialog is excluded
 * from autofill. Call right after `dialog.show()`.
 */
fun hidePinFieldFromAutofill(dialog: AlertDialog) {
    dialog.window?.decorView?.importantForAutofill =
        View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    dialog.findViewById<EditText>(R.id.dialog_offline_override_pin_input)?.transformationMethod =
        PasswordTransformationMethod.getInstance()
}
