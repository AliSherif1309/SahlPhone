package com.sahl.phone

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract

/**
 * Pure-JVM contact-save intent specification for unit testing without Robolectric.
 */
data class ContactIntentSpec(
    val action: String,
    val dataUri: String? = null,
    val mimeType: String? = null,
    val phone: String,
    val name: String? = null
)

/**
 * Builds and safely launches Android Contacts intents for saving a phone number either as a new
 * contact ([Intent.ACTION_INSERT]) or appended to an existing contact ([Intent.ACTION_INSERT_OR_EDIT]).
 */
object ContactSaveHelper {
    const val ACTION_INSERT = "android.intent.action.INSERT"
    const val ACTION_INSERT_OR_EDIT = "android.intent.action.INSERT_OR_EDIT"
    const val CONTACTS_CONTENT_URI = "content://com.android.contacts/contacts"
    const val CONTACTS_CONTENT_ITEM_TYPE = "vnd.android.cursor.item/contact"
    const val EXTRA_PHONE = "phone"
    const val EXTRA_NAME = "name"
    const val SAHL_CONTACTS_PACKAGE = "com.sahl.contacts"

    /**
     * Normalizes a phone number string for Contacts intents:
     * - Converts Arabic-Indic and Extended Arabic-Indic digits to ASCII digits
     * - Strips bidi control characters and visual separators (spaces, dashes, parens, dots, slashes)
     * - Keeps an optional leading '+' and dialable characters (digits, '*', '#', ',', ';')
     */
    fun normalizePhone(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = when (ch) {
                in '٠'..'٩' -> '0' + (ch - '٠')
                in '۰'..'۹' -> '0' + (ch - '۰')
                else -> ch
            }
            when {
                mapped == '+' && sb.isEmpty() -> sb.append(mapped)
                mapped in '0'..'9' || mapped == '*' || mapped == '#' || mapped == ',' || mapped == ';' ->
                    sb.append(mapped)
                // Ignore whitespace, bidi marks, dashes, parentheses, dots, slashes, and duplicate '+'
            }
        }
        return sb.toString()
    }

    fun buildCreateNewSpec(phone: String, name: String? = null): ContactIntentSpec =
        ContactIntentSpec(
            action = ACTION_INSERT,
            dataUri = CONTACTS_CONTENT_URI,
            mimeType = null,
            phone = normalizePhone(phone),
            name = name?.trim()?.takeIf { it.isNotEmpty() }
        )

    fun buildAddToExistingSpec(phone: String, name: String? = null): ContactIntentSpec =
        ContactIntentSpec(
            action = ACTION_INSERT_OR_EDIT,
            dataUri = null,
            mimeType = CONTACTS_CONTENT_ITEM_TYPE,
            phone = normalizePhone(phone),
            name = name?.trim()?.takeIf { it.isNotEmpty() }
        )

    fun createNewContactIntent(phone: String, name: String? = null): Intent {
        val spec = buildCreateNewSpec(phone, name)
        val uri = ContactsContract.Contacts.CONTENT_URI ?: Uri.parse(CONTACTS_CONTENT_URI)
        return Intent(Intent.ACTION_INSERT, uri).apply {
            if (spec.phone.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.PHONE, spec.phone)
            spec.name?.let { putExtra(ContactsContract.Intents.Insert.NAME, it) }
        }
    }

    fun addToExistingContactIntent(phone: String, name: String? = null): Intent {
        val spec = buildAddToExistingSpec(phone, name)
        return Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
            type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
            if (spec.phone.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.PHONE, spec.phone)
            spec.name?.let { putExtra(ContactsContract.Intents.Insert.NAME, it) }
        }
    }

    /**
     * Resolves and launches [intent], preferring [preferredPackage] only when it resolves.
     * Falls back to system handlers if [preferredPackage] cannot handle the intent, and shows a
     * localized toast if no Contacts app can handle it.
     */
    fun launchSafely(
        activity: SahlActivity,
        intent: Intent,
        preferredPackage: String? = null
    ): Boolean {
        val pm = activity.packageManager
        val resolved = runCatching {
            if (!preferredPackage.isNullOrBlank()) {
                intent.setPackage(preferredPackage)
                if (intent.resolveActivity(pm) == null) {
                    intent.setPackage(null)
                }
            }
            intent.resolveActivity(pm) != null
        }.getOrDefault(false)

        if (!resolved) {
            activity.toast(R.string.no_contacts_app)
            return false
        }

        val launched = runCatching { activity.startActivity(intent) }.isSuccess
        if (!launched) {
            activity.toast(R.string.no_contacts_app)
        }
        return launched
    }
}
