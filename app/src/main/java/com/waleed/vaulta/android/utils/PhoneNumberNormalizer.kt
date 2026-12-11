package com.waleed.vaulta.android.utils

/**
 * Shared utility for normalizing phone numbers across Android Contacts, User Profiles,
 * Split Bill, Credit/Owe, and Supabase user lookup queries.
 */
object PhoneNumberNormalizer {

    /**
     * Strips all whitespace, dashes, parentheses, and dots while preserving a leading '+'.
     */
    fun stripFormatting(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return ""
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isBlank()) return trimmed.replace(Regex("[\\s\\-().]"), "")
        return if (hasPlus) "+$digits" else digits
    }

    /**
     * Extracts digits only from a phone number string. Returns empty for emails or masked values.
     */
    fun extractDigits(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.contains("*") || trimmed.contains("@")) return ""
        return trimmed.filter { it.isDigit() }
    }

    /**
     * Extracts the canonical last-10-digit suffix when at least 10 digits exist.
     */
    fun extractLast10Digits(raw: String?): String {
        val digits = extractDigits(raw)
        return if (digits.length >= 10) digits.takeLast(10) else ""
    }

    /**
     * Normalizes a user's phone number into a consistent searchable canonical form:
     * - 10-digit local numbers -> "+91<10digits>" (default country prefix) or E.164 "+<country><digits>"
     * - 11-digit numbers starting with '0' followed by 10 digits -> "+91<10digits>"
     * - 12-digit numbers starting with '91' -> "+91<10digits>"
     * - Other international numbers with leading '+' -> "+<all_digits>"
     */
    fun normalizeForProfileStorage(raw: String?, defaultCountryCode: String = "91"): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.equals("EMPTY", ignoreCase = true) || trimmed.contains("*")) {
            return null
        }
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isBlank()) return null

        val cleanDefaultCc = defaultCountryCode.filter { it.isDigit() }.ifBlank { "91" }
        return when {
            hasPlus -> "+$digits"
            digits.length == 10 -> "+$cleanDefaultCc$digits"
            digits.length == 11 && digits.startsWith("0") -> "+$cleanDefaultCc${digits.drop(1)}"
            digits.length == 12 && digits.startsWith("91") -> "+$digits"
            digits.length in 7..15 -> "+$digits"
            else -> digits
        }
    }

    /**
     * Canonical comparison key (10-digit suffix when >= 10 digits, otherwise trimmed digits).
     */
    fun toComparableKey(raw: String?): String {
        val digits = extractDigits(raw)
        if (digits.isBlank()) return ""
        val withoutZero = digits.trimStart('0')
        val withoutIndia = if (withoutZero.startsWith("91") && withoutZero.length > 10) {
            withoutZero.takeLast(10)
        } else {
            withoutZero
        }
        return when {
            withoutIndia.length >= 10 -> withoutIndia.takeLast(10)
            digits.length >= 10 -> digits.takeLast(10)
            else -> withoutIndia.ifBlank { digits }
        }
    }

    /**
     * Generates distinct lookup variants ordered from most specific to fallback:
     * e.g. ["+919876543210", "919876543210", "09876543210", "9876543210"]
     */
    fun generateLookupVariants(raw: String?, defaultCountryCode: String = "91"): List<String> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.contains("*")) return emptyList()
        if (trimmed.contains("@")) {
            return listOf(trimmed.lowercase(java.util.Locale.US))
        }

        val variants = linkedSetOf<String>()
        val stripped = stripFormatting(trimmed)
        val digits = extractDigits(trimmed)
        val last10 = extractLast10Digits(trimmed)
        val cleanDefaultCc = defaultCountryCode.filter { it.isDigit() }.ifBlank { "91" }

        normalizeForProfileStorage(trimmed, cleanDefaultCc)?.let { variants.add(it) }
        if (stripped.isNotBlank()) variants.add(stripped)
        if (digits.isNotBlank()) {
            variants.add(digits)
            variants.add("+$digits")
        }
        if (last10.length == 10) {
            variants.add("+$cleanDefaultCc$last10")
            variants.add("$cleanDefaultCc$last10")
            variants.add("0$last10")
            variants.add(last10)
        }
        if (trimmed != stripped) variants.add(trimmed)
        return variants.toList()
    }

    fun phoneNumbersMatch(first: String?, second: String?): Boolean {
        val d1 = extractDigits(first)
        val d2 = extractDigits(second)
        if (d1.isBlank() || d2.isBlank()) return false
        if (d1 == d2) return true
        val k1 = toComparableKey(first)
        val k2 = toComparableKey(second)
        if (k1.isNotBlank() && k1 == k2) return true
        val l1 = extractLast10Digits(first)
        val l2 = extractLast10Digits(second)
        return l1.isNotBlank() && l1 == l2
    }
}

