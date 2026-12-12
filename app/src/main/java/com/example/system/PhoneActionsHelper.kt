package com.example.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import java.util.Locale

enum class ContactActionKind(val label: String) {
    CALL("Call"),
    SMS("SMS"),
    WHATSAPP("WhatsApp")
}

sealed interface ContactActionOutcome {
    data class Launched(val summary: String) : ContactActionOutcome
    data class NeedsContactsPermission(
        val kind: ContactActionKind,
        val targetName: String,
        val messageBody: String
    ) : ContactActionOutcome
    data class ContactNotFound(val targetName: String) : ContactActionOutcome
}

data class ResolvedContact(
    val displayName: String,
    val phoneNumber: String
)

object PhoneActionsHelper {

    fun openCall(
        context: Context,
        phoneNumber: String = "",
        countAsEmergency: Boolean = true
    ): ContactActionOutcome {
        if (countAsEmergency) LocalFocusStore.recordEmergencyOpen(context)
        LocalFocusStore.grantTemporaryEmergencyAccess(context, "dialer")

        val resolved = resolveTargetOrRequirePermission(context, phoneNumber, ContactActionKind.CALL, "")
        if (resolved is TargetResolution.NeedsPermission) {
            return resolved.outcome
        }
        if (resolved is TargetResolution.NotFound) {
            Toast.makeText(context, "Could not find \"${resolved.query}\" in your contacts", Toast.LENGTH_SHORT).show()
            return ContactActionOutcome.ContactNotFound(resolved.query)
        }

        val targetNumber = (resolved as TargetResolution.Number).phoneNumber
        val label = resolved.label
        val cleanPhone = targetNumber.filter { it.isDigit() || it == '+' }
        val uri = if (cleanPhone.isNotBlank()) Uri.parse("tel:$cleanPhone") else Uri.parse("tel:")
        val intent = Intent(Intent.ACTION_DIAL, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent, "Phone app unavailable")
        val summary = if (label.isNotBlank()) "Calling $label" else "Opened Phone Dialer"
        return ContactActionOutcome.Launched(summary)
    }

    fun openSms(
        context: Context,
        phoneNumber: String = "",
        body: String = "",
        countAsEmergency: Boolean = true
    ): ContactActionOutcome {
        if (countAsEmergency) LocalFocusStore.recordEmergencyOpen(context)
        LocalFocusStore.grantTemporaryEmergencyAccess(context, "messag")

        val resolved = resolveTargetOrRequirePermission(context, phoneNumber, ContactActionKind.SMS, body)
        if (resolved is TargetResolution.NeedsPermission) {
            return resolved.outcome
        }
        if (resolved is TargetResolution.NotFound) {
            Toast.makeText(context, "Could not find \"${resolved.query}\" in your contacts", Toast.LENGTH_SHORT).show()
            return ContactActionOutcome.ContactNotFound(resolved.query)
        }

        val targetNumber = (resolved as TargetResolution.Number).phoneNumber
        val label = resolved.label
        val cleanPhone = targetNumber.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$cleanPhone")).apply {
            if (body.isNotBlank()) putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent, "Messages app unavailable")
        val summary = if (label.isNotBlank()) "SMS ready for $label" else "Opened Messages"
        return ContactActionOutcome.Launched(summary)
    }

    fun openWhatsApp(
        context: Context,
        phoneNumber: String = "",
        message: String = "",
        countAsEmergency: Boolean = true
    ): ContactActionOutcome {
        if (countAsEmergency) LocalFocusStore.recordEmergencyOpen(context)
        LocalFocusStore.grantTemporaryEmergencyAccess(context, "whatsapp")

        val resolved = resolveTargetOrRequirePermission(context, phoneNumber, ContactActionKind.WHATSAPP, message)
        if (resolved is TargetResolution.NeedsPermission) {
            return resolved.outcome
        }
        if (resolved is TargetResolution.NotFound) {
            Toast.makeText(context, "Could not find \"${resolved.query}\" in your contacts", Toast.LENGTH_SHORT).show()
            return ContactActionOutcome.ContactNotFound(resolved.query)
        }

        val targetNumber = (resolved as TargetResolution.Number).phoneNumber
        val label = resolved.label
        val waDigits = normalizeForWhatsApp(targetNumber)

        val url = buildString {
            append("https://wa.me/")
            if (waDigits.isNotBlank()) append(waDigits)
            if (message.isNotBlank()) {
                append("?text=")
                append(Uri.encode(message))
            }
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!launched) {
            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage("com.whatsapp")
                if (message.isNotBlank()) putExtra(Intent.EXTRA_TEXT, message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchSafely(context, fallback, "WhatsApp is not installed")
        }
        val summary = if (label.isNotBlank()) "WhatsApp chat opened for $label" else "Opened WhatsApp"
        return ContactActionOutcome.Launched(summary)
    }

    fun openEmail(
        context: Context,
        to: String = "",
        subject: String = "",
        body: String = "",
        countAsEmergency: Boolean = true
    ) {
        if (countAsEmergency) LocalFocusStore.recordEmergencyOpen(context)
        LocalFocusStore.grantTemporaryEmergencyAccess(context, "gm")
        val uriBuilder = StringBuilder("mailto:").append(Uri.encode(to.trim()))
        val params = mutableListOf<String>()
        if (subject.isNotBlank()) params.add("subject=${Uri.encode(subject)}")
        if (body.isNotBlank()) params.add("body=${Uri.encode(body)}")
        if (params.isNotEmpty()) uriBuilder.append("?").append(params.joinToString("&"))

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse(uriBuilder.toString())).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent, "Email app unavailable")
    }

    fun openWebSearch(
        context: Context,
        query: String = "",
        countAsEmergency: Boolean = true
    ) {
        if (countAsEmergency) LocalFocusStore.recordEmergencyOpen(context)
        LocalFocusStore.grantTemporaryEmergencyAccess(context, "chrome")
        val url = if (query.isBlank()) {
            "https://www.google.com"
        } else {
            "https://www.google.com/search?q=${Uri.encode(query.trim())}"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent, "Web browser unavailable")
    }

    fun openUpdateUrl(context: Context, url: String) {
        val clean = url.trim()
        if (!clean.startsWith("https://", ignoreCase = true)) {
            Toast.makeText(context, "Update link is not configured yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchSafely(context, intent, "Could not open update link")
    }

    private sealed interface TargetResolution {
        data class Number(val phoneNumber: String, val label: String) : TargetResolution
        data class NeedsPermission(val outcome: ContactActionOutcome.NeedsContactsPermission) : TargetResolution
        data class NotFound(val query: String) : TargetResolution
    }

    private fun resolveTargetOrRequirePermission(
        context: Context,
        rawTarget: String,
        kind: ContactActionKind,
        messageBody: String
    ): TargetResolution {
        val trimmed = rawTarget.trim()
        if (trimmed.isEmpty()) {
            return TargetResolution.Number("", "")
        }
        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.length >= 6) {
            return TargetResolution.Number(trimmed, trimmed)
        }

        if (!PermissionsHelper.hasContactsPermission(context)) {
            return TargetResolution.NeedsPermission(
                ContactActionOutcome.NeedsContactsPermission(
                    kind = kind,
                    targetName = trimmed,
                    messageBody = messageBody
                )
            )
        }

        val match = lookupContactByName(context, trimmed)
        return if (match != null) {
            TargetResolution.Number(match.phoneNumber, match.displayName)
        } else {
            TargetResolution.NotFound(trimmed)
        }
    }

    private fun lookupContactByName(context: Context, query: String): ResolvedContact? {
        val needle = query.trim().lowercase(Locale.getDefault())
        if (needle.isEmpty()) return null

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        var exactMatch: ResolvedContact? = null
        var startsWithMatch: ResolvedContact? = null
        var containsMatch: ResolvedContact? = null

        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (nameIdx < 0 || numIdx < 0) return@use

                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val num = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isEmpty() || num.filter { it.isDigit() }.length < 5) continue

                    val lower = name.lowercase(Locale.getDefault())
                    when {
                        lower == needle -> {
                            exactMatch = ResolvedContact(name, num)
                            break
                        }
                        startsWithMatch == null && (lower.startsWith(needle) || lower.split(' ').any { it == needle }) -> {
                            startsWithMatch = ResolvedContact(name, num)
                        }
                        containsMatch == null && lower.contains(needle) -> {
                            containsMatch = ResolvedContact(name, num)
                        }
                    }
                }
            }
        }

        return exactMatch ?: startsWithMatch ?: containsMatch
    }

    private fun normalizeForWhatsApp(rawPhone: String): String {
        val trimmed = rawPhone.trim()
        if (trimmed.isEmpty()) return ""
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        if (hasPlus || digits.length > 10) return digits
        // For local 10-digit numbers without country code, apply device country prefix so wa.me opens directly
        val cleanedLocal = digits.trimStart('0')
        if (cleanedLocal.length == 10) {
            return when (Locale.getDefault().country.uppercase(Locale.US)) {
                "IN" -> "91$cleanedLocal"
                "US", "CA" -> "1$cleanedLocal"
                "GB" -> "44$cleanedLocal"
                else -> cleanedLocal
            }
        }
        return cleanedLocal
    }

    private fun launchSafely(context: Context, intent: Intent, fallbackMsg: String) {
        val ok = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(context, fallbackMsg, Toast.LENGTH_SHORT).show()
        }
    }
}
