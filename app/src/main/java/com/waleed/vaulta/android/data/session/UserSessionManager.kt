package com.waleed.vaulta.android.data.session

import android.content.Context
import android.content.SharedPreferences
import com.waleed.vaulta.android.data.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserSessionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vaulta_user_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_IS_LOGGED_IN = "is_logged_in"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_USER_PHONE = "user_phone"
        private const val KEY_AUTH_PROVIDER = "auth_provider"
        private const val KEY_IS_VERIFIED = "is_verified"
        private const val KEY_REGISTERED_AT = "registered_at"
        private const val KEY_REGISTERED_ACCOUNTS = "registered_accounts_json"
        private const val KEY_THEME_MODE = "app_theme_mode"
        private const val KEY_PRIVACY_POLICY_ACCEPTED = "privacy_policy_accepted_v1"
        private const val KEY_PRIVACY_POLICY_ACCEPTED_AT = "privacy_policy_accepted_v1_timestamp"
        private const val KEY_INITIAL_BALANCE = "initial_balance_amount"
        private const val KEY_IS_SEARCHABLE = "is_searchable"
    }

    private val _themeMode = MutableStateFlow(prefs.getString(KEY_THEME_MODE, "SYSTEM") ?: "SYSTEM")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    fun setThemeMode(mode: String) {
        prefs.edit().putString(KEY_THEME_MODE, mode).apply()
        _themeMode.value = mode
    }

    private val _currentUser = MutableStateFlow<UserProfile?>(loadUserFromPrefs())
    val currentUser: StateFlow<UserProfile?> = _currentUser.asStateFlow()

    private fun getInitialBalanceKey(userKey: String? = null): String {
        val key = userKey?.ifBlank { null } ?: getCurrentUserKey()
        return "${KEY_INITIAL_BALANCE}_$key"
    }

    private fun getSearchableKey(userKey: String? = null): String {
        val key = userKey?.ifBlank { null } ?: getCurrentUserKey()
        return "${KEY_IS_SEARCHABLE}_$key"
    }

    private val _isSearchable = MutableStateFlow(prefs.getBoolean(getSearchableKey(), true))
    val isSearchable: StateFlow<Boolean> = _isSearchable.asStateFlow()

    fun getIsSearchable(userKey: String? = null): Boolean {
        val key = getSearchableKey(userKey)
        return prefs.getBoolean(key, true)
    }

    fun setIsSearchable(searchable: Boolean, userKey: String? = null) {
        val key = getSearchableKey(userKey)
        prefs.edit().putBoolean(key, searchable).apply()
        val currentKey = getCurrentUserKey()
        if (userKey == null || userKey == currentKey) {
            _isSearchable.value = searchable
        }
    }

    private fun loadInitialBalance(userKey: String? = null): Double {
        val key = getInitialBalanceKey(userKey)
        return try {
            prefs.getString(key, "0.0")?.toDoubleOrNull() ?: 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    private val _initialBalance = MutableStateFlow(loadInitialBalance())
    val initialBalance: StateFlow<Double> = _initialBalance.asStateFlow()

    fun getInitialBalance(userKey: String? = null): Double {
        return loadInitialBalance(userKey)
    }

    fun setInitialBalance(amount: Double, userKey: String? = null) {
        val key = getInitialBalanceKey(userKey)
        prefs.edit().putString(key, amount.toString()).apply()
        val currentKey = getCurrentUserKey()
        if (userKey == null || userKey == currentKey) {
            _initialBalance.value = amount
        }
    }

    fun isLoggedIn(): Boolean {
        return prefs.getBoolean(KEY_IS_LOGGED_IN, false)
    }

    /**
     * Checks if the Privacy Policy (v1) has been accepted for the active or specified user key.
     * Supports per-user isolation, guest mode flags, and cross-session persistence.
     */
    fun isPrivacyPolicyAccepted(userKey: String? = null): Boolean {
        val key = userKey?.ifBlank { null } ?: getCurrentUserKey()

        // 1. Check primary isolated key (userId / normalized email / guest)
        if (prefs.getBoolean("${KEY_PRIVACY_POLICY_ACCEPTED}_$key", false)) {
            return true
        }

        // 2. Check by current user's email if key was UUID
        val currentEmail = _currentUser.value?.email?.trim()?.lowercase()
        if (!currentEmail.isNullOrBlank() && prefs.getBoolean("${KEY_PRIVACY_POLICY_ACCEPTED}_$currentEmail", false)) {
            return true
        }

        // 3. For guest mode, check guest-specific or general fallback flag
        if (key == "guest") {
            return prefs.getBoolean("${KEY_PRIVACY_POLICY_ACCEPTED}_guest", false) ||
                    prefs.getBoolean(KEY_PRIVACY_POLICY_ACCEPTED, false)
        }

        return false
    }

    /**
     * Persists Privacy Policy acceptance locally for the active or specified user key.
     */
    fun setPrivacyPolicyAccepted(
        accepted: Boolean,
        userKey: String? = null,
        timestamp: Long = System.currentTimeMillis()
    ) {
        val key = userKey?.ifBlank { null } ?: getCurrentUserKey()
        val editor = prefs.edit()
            .putBoolean("${KEY_PRIVACY_POLICY_ACCEPTED}_$key", accepted)
            .putLong("${KEY_PRIVACY_POLICY_ACCEPTED_AT}_$key", timestamp)

        if (key == "guest") {
            editor.putBoolean("${KEY_PRIVACY_POLICY_ACCEPTED}_guest", accepted)
            editor.putLong("${KEY_PRIVACY_POLICY_ACCEPTED_AT}_guest", timestamp)
            editor.putBoolean(KEY_PRIVACY_POLICY_ACCEPTED, accepted)
        }

        val currentEmail = _currentUser.value?.email?.trim()?.lowercase()
        if (!currentEmail.isNullOrBlank()) {
            editor.putBoolean("${KEY_PRIVACY_POLICY_ACCEPTED}_$currentEmail", accepted)
            editor.putLong("${KEY_PRIVACY_POLICY_ACCEPTED_AT}_$currentEmail", timestamp)
        }

        editor.apply()
    }

    /**
     * Returns a unique, normalized account key for the current user.
     * Guaranteed to partition data between different email, phone, or guest accounts.
     */
    fun getCurrentUserKey(): String {
        val user = _currentUser.value ?: return "guest"
        val key = when {
            user.id.isNotBlank() -> user.id.trim()
            user.email.isNotBlank() -> user.email.trim().lowercase()
            user.phoneNumber.isNotBlank() -> user.phoneNumber.trim()
            user.authProvider.contains("Guest", ignoreCase = true) -> "guest"
            else -> user.name.trim().lowercase()
        }
        return key.ifBlank { "guest" }
    }

    private fun loadUserFromPrefs(): UserProfile? {
        if (!isLoggedIn()) return null
        val id = prefs.getString(KEY_USER_ID, "") ?: ""
        val name = prefs.getString(KEY_USER_NAME, "") ?: ""
        val email = prefs.getString(KEY_USER_EMAIL, "") ?: ""
        val phone = prefs.getString(KEY_USER_PHONE, "") ?: ""
        val cleanPhone = if (phone.equals("EMPTY", ignoreCase = true)) "" else phone
        val provider = prefs.getString(KEY_AUTH_PROVIDER, "Supabase Auth (Verified)") ?: "Supabase Auth (Verified)"
        val isVerified = prefs.getBoolean(KEY_IS_VERIFIED, true)
        val registeredAt = prefs.getLong(KEY_REGISTERED_AT, System.currentTimeMillis())
        return UserProfile(
            id = id,
            name = name,
            email = email,
            phoneNumber = cleanPhone,
            authProvider = provider,
            isVerified = isVerified,
            registeredAt = registeredAt
        )
    }

    fun saveUser(user: UserProfile) {
        val existing = getSavedProfile(email = user.email, phone = user.phoneNumber, id = user.id)
        val resolvedId = when {
            user.id.isNotBlank() && user.id != "guest" -> user.id
            existing != null && existing.id.isNotBlank() && existing.id != "guest" -> existing.id
            user.authProvider.contains("Guest", ignoreCase = true) -> "guest"
            else -> java.util.UUID.randomUUID().toString()
        }

        // Never overwrite a user-edited display name with an email prefix fallback
        val resolvedName = when {
            user.name.isNotBlank() && user.name != user.email.substringBefore("@") -> user.name
            existing != null && existing.name.isNotBlank() && existing.name != user.email.substringBefore("@") -> existing.name
            user.name.isNotBlank() -> user.name
            else -> user.email.substringBefore("@")
        }

        val cleanUserPhone = if (user.phoneNumber.equals("EMPTY", ignoreCase = true)) "" else user.phoneNumber
        val cleanExistingPhone = if (existing?.phoneNumber?.equals("EMPTY", ignoreCase = true) == true) "" else (existing?.phoneNumber ?: "")

        val resolvedPhone = when {
            cleanUserPhone.isNotBlank() -> cleanUserPhone
            cleanExistingPhone.isNotBlank() -> cleanExistingPhone
            else -> ""
        }

        val toSave = user.copy(
            id = resolvedId,
            name = resolvedName,
            phoneNumber = resolvedPhone
        )

        prefs.edit()
            .putBoolean(KEY_IS_LOGGED_IN, true)
            .putString(KEY_USER_ID, toSave.id)
            .putString(KEY_USER_NAME, toSave.name)
            .putString(KEY_USER_EMAIL, toSave.email)
            .putString(KEY_USER_PHONE, toSave.phoneNumber)
            .putString(KEY_AUTH_PROVIDER, toSave.authProvider)
            .putBoolean(KEY_IS_VERIFIED, toSave.isVerified)
            .putLong(KEY_REGISTERED_AT, toSave.registeredAt)
            .apply()
        _currentUser.value = toSave
        _initialBalance.value = loadInitialBalance(toSave.id)

        // Persist to registered accounts store
        saveRegisteredAccount(toSave)
    }

    fun updateUser(
        name: String = _currentUser.value?.name ?: "",
        email: String = _currentUser.value?.email ?: "",
        phoneNumber: String = _currentUser.value?.phoneNumber ?: ""
    ) {
        val currentId = _currentUser.value?.id ?: ""
        val currentProvider = _currentUser.value?.authProvider ?: "Supabase Auth (Verified)"
        val isVerified = _currentUser.value?.isVerified ?: true
        val registeredAt = _currentUser.value?.registeredAt ?: System.currentTimeMillis()

        val updatedUser = UserProfile(
            id = currentId,
            name = name,
            email = email,
            phoneNumber = phoneNumber,
            authProvider = currentProvider,
            isVerified = isVerified,
            registeredAt = registeredAt
        )
        saveUser(updatedUser)
    }

    fun loginAsGuest() {
        val guestUser = UserProfile(
            id = "guest",
            name = "Guest User",
            email = "",
            phoneNumber = "",
            authProvider = "Guest Mode",
            isVerified = false,
            registeredAt = System.currentTimeMillis()
        )
        saveUser(guestUser)
    }

    fun logout() {
        // Do NOT reset auto-detect or wipe user settings on sign-out!
        // Settings remain safely scoped per userId and are restored on next sign-in.
        prefs.edit()
            .putBoolean(KEY_IS_LOGGED_IN, false)
            .remove(KEY_USER_ID)
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_EMAIL)
            .remove(KEY_USER_PHONE)
            .remove(KEY_AUTH_PROVIDER)
            .remove(KEY_IS_VERIFIED)
            .remove(KEY_REGISTERED_AT)
            .apply()
        _currentUser.value = null
        _initialBalance.value = 0.0
    }

    /**
     * Completely wipes active user preferences, balance figures, and discoverability settings.
     */
    fun wipeAllUserData() {
        val activeUser = _currentUser.value
        val userKey = getCurrentUserKey()
        val email = activeUser?.email?.trim()?.lowercase().orEmpty()
        val phone = activeUser?.phoneNumber?.trim().orEmpty()

        val editor = prefs.edit()
            .remove(getInitialBalanceKey(userKey))
            .remove(getSearchableKey(userKey))
            .remove("${KEY_PRIVACY_POLICY_ACCEPTED}_$userKey")
            .remove("${KEY_PRIVACY_POLICY_ACCEPTED_AT}_$userKey")
        if (email.isNotBlank()) {
            editor.remove("${KEY_PRIVACY_POLICY_ACCEPTED}_$email")
                .remove("${KEY_PRIVACY_POLICY_ACCEPTED_AT}_$email")
        }

        // Remove wiped account from local registered accounts cache
        try {
            val remaining = getAllRegisteredAccounts().filterNot { acc ->
                (userKey != "guest" && acc.id == userKey) ||
                    (email.isNotBlank() && acc.email.equals(email, ignoreCase = true)) ||
                    (phone.isNotBlank() && normalizePhone(acc.phoneNumber) == normalizePhone(phone))
            }
            val jsonArray = JSONArray()
            for (acc in remaining) {
                val obj = JSONObject().apply {
                    put("id", acc.id)
                    put("name", acc.name)
                    put("email", acc.email)
                    put("phoneNumber", acc.phoneNumber)
                    put("authProvider", acc.authProvider)
                    put("isVerified", acc.isVerified)
                    put("registeredAt", acc.registeredAt)
                }
                jsonArray.put(obj)
            }
            editor.putString(KEY_REGISTERED_ACCOUNTS, jsonArray.toString())
        } catch (_: Exception) {}

        editor.apply()

        // Clear user-scoped auxiliary preference files so no cached names, budgets, or recaps survive
        try {
            context.getSharedPreferences("vaulta_budget_prefs", Context.MODE_PRIVATE)
                .edit()
                .remove("monthly_budget_amount_$userKey")
                .remove("budget_pending_sync_$userKey")
                .remove("budget_last_alert_level_$userKey")
                .remove("budget_last_alert_month_$userKey")
                .remove("budget_last_negative_balance_notified_$userKey")
                .apply()
            context.getSharedPreferences("vaulta_creator_names", Context.MODE_PRIVATE).edit().clear().apply()
            context.getSharedPreferences("auto_txn_dedup_history", Context.MODE_PRIVATE).edit().clear().apply()
            context.getSharedPreferences("vaulta_recap_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        } catch (_: Exception) {}

        _isSearchable.value = true
        logout()
    }

    // ==========================================
    // Persistent Account Registry Management
    // ==========================================

    private fun normalizePhone(phone: String): String {
        val digits = phone.filter { it.isDigit() }
        return if (digits.length >= 10) digits.takeLast(10) else digits
    }

    fun getAllRegisteredAccounts(): List<UserProfile> {
        val jsonString = prefs.getString(KEY_REGISTERED_ACCOUNTS, null) ?: return emptyList()
        val list = mutableListOf<UserProfile>()
        try {
            val jsonArray = JSONArray(jsonString)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                list.add(
                    UserProfile(
                        id = obj.optString("id", ""),
                        name = obj.optString("name", ""),
                        email = obj.optString("email", ""),
                        phoneNumber = obj.optString("phoneNumber", ""),
                        authProvider = obj.optString("authProvider", "Supabase Auth (Verified)"),
                        isVerified = obj.optBoolean("isVerified", true),
                        registeredAt = obj.optLong("registeredAt", System.currentTimeMillis())
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    fun saveRegisteredAccount(user: UserProfile) {
        val currentAccounts = getAllRegisteredAccounts().toMutableList()
        val normalizedPhone = normalizePhone(user.phoneNumber)

        // Find existing index by normalized phone or email
        val existingIndex = currentAccounts.indexOfFirst {
            (normalizedPhone.isNotEmpty() && normalizePhone(it.phoneNumber) == normalizedPhone) ||
            (user.email.isNotEmpty() && it.email.equals(user.email, ignoreCase = true))
        }

        if (existingIndex >= 0) {
            currentAccounts[existingIndex] = user
        } else {
            currentAccounts.add(user)
        }

        try {
            val jsonArray = JSONArray()
            for (acc in currentAccounts) {
                val obj = JSONObject().apply {
                    put("id", acc.id)
                    put("name", acc.name)
                    put("email", acc.email)
                    put("phoneNumber", acc.phoneNumber)
                    put("authProvider", acc.authProvider)
                    put("isVerified", acc.isVerified)
                    put("registeredAt", acc.registeredAt)
                }
                jsonArray.put(obj)
            }
            prefs.edit().putString(KEY_REGISTERED_ACCOUNTS, jsonArray.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun findAccountByPhone(phone: String): UserProfile? {
        val normalized = normalizePhone(phone)
        if (normalized.isEmpty()) return null
        return getAllRegisteredAccounts().firstOrNull {
            normalizePhone(it.phoneNumber) == normalized
        }
    }

    fun findAccountByEmail(email: String): UserProfile? {
        val trimmed = email.trim()
        if (trimmed.isEmpty()) return null
        return getAllRegisteredAccounts().firstOrNull {
            it.email.equals(trimmed, ignoreCase = true)
        }
    }

    fun isPhoneRegistered(phone: String): Boolean {
        return findAccountByPhone(phone) != null
    }

    fun getSavedProfile(email: String = "", phone: String = "", id: String = ""): UserProfile? {
        val accounts = getAllRegisteredAccounts()
        if (id.isNotBlank() && id != "guest") {
            accounts.find { it.id == id }?.let { return it }
        }
        if (email.isNotBlank()) {
            accounts.find { it.email.equals(email.trim(), ignoreCase = true) }?.let { return it }
        }
        if (phone.isNotBlank()) {
            val norm = normalizePhone(phone)
            accounts.find { normalizePhone(it.phoneNumber) == norm }?.let { return it }
        }
        return null
    }
}
