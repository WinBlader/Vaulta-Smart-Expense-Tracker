package com.waleed.vaulta.android.utils

import com.waleed.vaulta.android.data.model.ProfileDto
import java.util.Locale

object DisplayNameResolver {

    fun isPlaceholderName(value: String?): Boolean {
        val trimmed = value?.trim() ?: return true
        if (trimmed.isBlank() || trimmed == "...") return true
        if (trimmed.equals("Vaulta User", ignoreCase = true)) return true
        return false
    }

    /**
     * Normalizes email or phone contact identifiers for consistent lookup and cross-user matching.
     * - Emails: lowercased + trimmed.
     * - Phones: strips spaces, dashes, parentheses, leading 0 / +91, reducing 10+ digit numbers to last 10 digits.
     */
    fun normalizeContact(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isBlank() || trimmed.contains("*")) return null
        if (trimmed.contains("@")) {
            return trimmed.lowercase(Locale.US)
        }
        val stripped = trimmed.replace(Regex("[\\s\\-()]"), "")
        val digits = stripped.filter { it.isDigit() }
        if (digits.isBlank()) return trimmed
        val withoutLeadingZero = digits.trimStart('0')
        val withoutIndiaPrefix = if (withoutLeadingZero.startsWith("91") && withoutLeadingZero.length > 10) {
            withoutLeadingZero.takeLast(10)
        } else {
            withoutLeadingZero
        }
        return when {
            withoutIndiaPrefix.length >= 10 -> withoutIndiaPrefix.takeLast(10)
            digits.length >= 10 -> digits.takeLast(10)
            else -> withoutIndiaPrefix.ifBlank { digits }
        }
    }

    fun extractDigits(raw: String?): String {
        val trimmed = raw?.trim() ?: return ""
        if (trimmed.contains("*") || trimmed.contains("@")) return ""
        return trimmed.filter { it.isDigit() }
    }

    fun extractLast10Digits(raw: String?): String {
        val digits = extractDigits(raw)
        return if (digits.length >= 10) digits.takeLast(10) else ""
    }

    fun contactsMatch(first: String?, second: String?): Boolean {
        val a = first?.trim()?.takeIf { it.isNotBlank() && !it.contains("*") } ?: return false
        val b = second?.trim()?.takeIf { it.isNotBlank() && !it.contains("*") } ?: return false
        if (a.contains("@") || b.contains("@")) {
            return a.equals(b, ignoreCase = true)
        }
        val aDigits = extractDigits(a)
        val bDigits = extractDigits(b)
        if (aDigits.isBlank() || bDigits.isBlank()) {
            return a.equals(b, ignoreCase = true)
        }
        if (aDigits == bDigits) return true
        val aNorm = normalizeContact(a)
        val bNorm = normalizeContact(b)
        if (!aNorm.isNullOrBlank() && aNorm == bNorm) return true
        val aLast10 = extractLast10Digits(a)
        val bLast10 = extractLast10Digits(b)
        return aLast10.isNotBlank() && aLast10 == bLast10
    }

    fun extractContactFallback(contact: String?): String? {
        val clean = contact?.trim()?.takeIf { it.isNotBlank() && !it.contains("*") } ?: return null
        if (clean.contains("@")) {
            val local = clean.substringBefore("@").trim()
            return local.takeIf { it.isNotBlank() }
        }
        return clean
    }

    /**
     * Resolves a human-readable display name in strict priority order:
     * 1. Non-blank profile.full_name (excluding literal "Vaulta User")
     * 2. Non-blank profile.username
     * 3. Non-blank saved person_name / participant_name (excluding "Vaulta User" / "...")
     * 4. Email local-part (before @) or formatted phone number from contact / profile
     * 5. Absolute last resort: "Vaulta User"
     */
    fun resolveDisplayName(
        profile: ProfileDto? = null,
        fallbackName: String? = null,
        fallbackContact: String? = null
    ): String {
        profile?.fullName?.trim()?.takeIf { !isPlaceholderName(it) }?.let { return it }
        profile?.username?.trim()?.takeIf { !isPlaceholderName(it) }?.let { return it }
        fallbackName?.trim()?.takeIf { !isPlaceholderName(it) }?.let { return it }
        profile?.displayName?.trim()?.takeIf { !isPlaceholderName(it) }?.let { return it }
        extractContactFallback(fallbackContact)?.let { return it }
        extractContactFallback(profile?.email)?.let { return it }
        extractContactFallback(profile?.cleanPhoneNumber)?.let { return it }
        return "Vaulta User"
    }
}
