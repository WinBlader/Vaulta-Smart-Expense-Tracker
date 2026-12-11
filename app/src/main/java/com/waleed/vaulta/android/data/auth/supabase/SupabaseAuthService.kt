package com.waleed.vaulta.android.data.auth.supabase

import android.util.Log
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.ProfileDto
import com.waleed.vaulta.android.data.model.UserProfile
import com.waleed.vaulta.android.data.session.UserSessionManager
import com.waleed.vaulta.android.utils.DisplayNameResolver
import com.waleed.vaulta.android.utils.PhoneNumberNormalizer
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.IDToken
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class SupabaseUser(
    val id: String,
    val username: String,
    val email: String,
    val phone: String,
    val provider: String,
    val accessToken: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Singleton
class SupabaseAuthService @Inject constructor(
    private val sessionManager: UserSessionManager
) {
    companion object {
        private const val TAG = "SupabaseAuthService"
        const val ERROR_NO_ACCOUNT = "No account found with these credentials. Please register first."
    }

    private val client = SupabaseClientProvider.client

    val sessionStatus: Flow<SessionStatus> = client.auth.sessionStatus

    /**
     * Awaits Supabase Auth initialization and ensures session is restored.
     * If session is null despite a signed-in local user, attempts refreshCurrentSession().
     */
    suspend fun ensureSessionInitialized(): String? = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured()) return@withContext null
        try {
            client.auth.awaitInitialization()
        } catch (e: Exception) {
            Log.e(TAG, "Failed awaiting Supabase auth initialization: ${e.message}", e)
        }

        var currentAuth = client.auth.currentUserOrNull()
        if (currentAuth == null && sessionManager.isLoggedIn()) {
            try {
                client.auth.refreshCurrentSession()
                currentAuth = client.auth.currentUserOrNull()
            } catch (e: Exception) {
                Log.e(TAG, "Failed refreshing Supabase session: ${e.message}", e)
            }
        }
        currentAuth?.id
    }

    /**
     * Signs up a new user via Supabase with Email, Password and full metadata.
     * Stored in both Supabase Auth user_metadata and the public profiles table.
     */
    suspend fun registerWithEmail(
        username: String,
        email: String,
        password: String,
        phone: String = ""
    ): Result<SupabaseUser> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        val cleanUsername = username.trim()
        val cleanPhone = PhoneNumberNormalizer.normalizeForProfileStorage(phone)
            ?: phone.trim().takeIf { !it.equals("EMPTY", ignoreCase = true) }.orEmpty()

        if (!SupabaseClientProvider.isConfigured()) {
            return@withContext fallbackLocalRegistration(
                username = cleanUsername,
                email = cleanEmail,
                phone = cleanPhone,
                provider = "Supabase (Email)"
            )
        }

        try {
            client.auth.signUpWith(Email) {
                this.email = cleanEmail
                this.password = password
                this.data = buildJsonObject {
                    put("username", cleanUsername)
                    put("full_name", cleanUsername)
                    put("phone_number", cleanPhone)
                }
            }

            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id ?: UUID.randomUUID().toString()

            val existingProfile: ProfileDto? = try {
                if (userId.isNotBlank()) {
                    client.from("profiles")
                        .select {
                            filter {
                                eq("id", userId)
                            }
                        }
                        .decodeSingleOrNull<ProfileDto>()
                } else null
            } catch (e: Exception) {
                Log.w(TAG, "Notice querying profiles in registerWithEmail: ${e.message}")
                null
            }

            val finalUsername = existingProfile?.displayName?.ifBlank { null }
                ?: existingProfile?.fullName?.ifBlank { null }
                ?: existingProfile?.username?.ifBlank { null }
                ?: cleanUsername

            val finalPhone = existingProfile?.cleanPhoneNumber?.ifBlank { null }
                ?: cleanPhone.takeIf { !it.equals("EMPTY", ignoreCase = true) }?.ifBlank { null }
                ?: ""

            // Persist profile to public.profiles table in Supabase Postgres
            val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
            val profile = if (existingProfile != null) {
                existingProfile.copy(
                    username = existingProfile.username?.ifBlank { null } ?: finalUsername,
                    displayName = existingProfile.displayName?.ifBlank { null } ?: finalUsername,
                    fullName = existingProfile.fullName?.ifBlank { null } ?: finalUsername,
                    email = existingProfile.email?.ifBlank { null } ?: cleanEmail,
                    phoneNumber = if (existingProfile.phoneNumber.isNullOrBlank() || existingProfile.phoneNumber.equals("EMPTY", ignoreCase = true)) {
                        finalPhone.ifBlank { null }
                    } else existingProfile.phoneNumber,
                    authProvider = existingProfile.authProvider ?: "Email",
                    updatedAt = nowStr
                )
            } else {
                ProfileDto(
                    id = userId,
                    username = finalUsername,
                    displayName = finalUsername,
                    fullName = finalUsername,
                    email = cleanEmail,
                    phoneNumber = finalPhone.ifBlank { null },
                    authProvider = "Email",
                    currencyCode = com.waleed.vaulta.android.data.CurrencyManager.getSelectedCurrency().code,
                    monthlyBudget = 0.0,
                    privacyPolicyAccepted = false,
                    updatedAt = nowStr
                )
            }

            try {
                client.from("profiles").upsert(profile)
            } catch (e: Exception) {
                Log.w(TAG, "Notice: could not upsert to public.profiles table (may be handled by trigger): ${e.message}")
            }

            existingProfile?.currencyCode?.takeIf { it.isNotBlank() }?.let {
                CurrencyManager.setCurrencyByCode(it, userId)
            }
            if (existingProfile?.privacyPolicyAccepted == true && userId.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, userId)
            }

            val user = SupabaseUser(
                id = userId,
                username = finalUsername,
                email = cleanEmail,
                phone = finalPhone,
                provider = "Email",
                accessToken = client.auth.currentAccessTokenOrNull() ?: ""
            )

            saveToSession(user)
            Result.success(user)
        } catch (e: Exception) {
            Log.e(TAG, "Error in registerWithEmail", e)
            val message = mapSupabaseErrorMessage(e.message ?: "")
            Result.failure(Exception(message))
        }
    }

    /**
     * Signs in an existing user with Email and Password.
     * Explicitly displays "No account found with these credentials. Please register first."
     * when the credentials do not match or the account does not exist.
     */
    suspend fun loginWithEmail(
        email: String,
        password: String
    ): Result<SupabaseUser> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()

        if (!SupabaseClientProvider.isConfigured()) {
            return@withContext fallbackLocalLogin(
                identifier = cleanEmail,
                password = password,
                isEmail = true
            )
        }

        try {
            client.auth.signInWith(Email) {
                this.email = cleanEmail
                this.password = password
            }

            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id ?: ""

            // Retrieve profile from public profiles table
            var profile: ProfileDto? = null
            try {
                if (userId.isNotBlank()) {
                    profile = client.from("profiles")
                        .select {
                            filter {
                                eq("id", userId)
                            }
                        }
                        .decodeSingleOrNull<ProfileDto>()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not fetch from profiles table, using user_metadata fallback: ${e.message}")
            }

            val savedProfile = sessionManager.getSavedProfile(email = cleanEmail, id = userId)
            val resolvedAuthName = currentUser?.userMetadata?.get("full_name")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: currentUser?.userMetadata?.get("name")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: currentUser?.userMetadata?.get("username")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: savedProfile?.name?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: cleanEmail.substringBefore("@").ifBlank { "Vaulta" }
            val username = DisplayNameResolver.resolveDisplayName(
                profile = profile,
                fallbackName = resolvedAuthName,
                fallbackContact = cleanEmail
            )

            val phone = profile?.cleanPhoneNumber?.ifBlank { null }
                ?: savedProfile?.phoneNumber?.takeIf { !it.equals("EMPTY", ignoreCase = true) }?.ifBlank { null }
                ?: currentUser?.userMetadata?.get("phone_number")?.toString()?.trim('"')?.takeIf { !it.equals("EMPTY", ignoreCase = true) }
                ?: currentUser?.phone?.takeIf { !it.equals("EMPTY", ignoreCase = true) }
                ?: cleanEmail.takeIf { it.endsWith("@vaulta.app", ignoreCase = true) }
                    ?.substringBefore("@")
                    ?.let { PhoneNumberNormalizer.normalizeForProfileStorage(it) }
                ?: ""
            val normalizedPhoneForProfile = PhoneNumberNormalizer.normalizeForProfileStorage(phone) ?: phone.ifBlank { null }

            // Backfill public.profiles.full_name / username / phone_number if missing or placeholder
            val needsProfileBackfill = userId.isNotBlank() && (
                profile == null ||
                    DisplayNameResolver.isPlaceholderName(profile.fullName) ||
                    DisplayNameResolver.isPlaceholderName(profile.displayName) ||
                    (profile.cleanPhoneNumber.isBlank() && !normalizedPhoneForProfile.isNullOrBlank())
                )
            if (needsProfileBackfill) {
                try {
                    val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
                    val patched = if (profile != null) {
                        profile.copy(
                            fullName = profile.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: username,
                            displayName = profile.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: username,
                            username = profile.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: username,
                            email = profile.email?.ifBlank { null } ?: cleanEmail,
                            phoneNumber = profile.cleanPhoneNumber.ifBlank { normalizedPhoneForProfile },
                            updatedAt = nowStr
                        )
                    } else {
                        ProfileDto(
                            id = userId,
                            username = username,
                            displayName = username,
                            fullName = username,
                            email = cleanEmail,
                            phoneNumber = normalizedPhoneForProfile,
                            authProvider = "Email",
                            updatedAt = nowStr
                        )
                    }
                    client.from("profiles").upsert(patched)
                } catch (pe: Exception) {
                    Log.w(TAG, "Notice backfilling profile in loginWithEmail: ${pe.message}")
                }
            }

            profile?.currencyCode?.takeIf { it.isNotBlank() }?.let {
                CurrencyManager.setCurrencyByCode(it, userId)
            }
            if (profile?.privacyPolicyAccepted == true && userId.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, userId)
            }
            if (profile?.isSearchable != null && userId.isNotBlank()) {
                sessionManager.setIsSearchable(profile.isSearchable, userId)
            }

            val user = SupabaseUser(
                id = userId,
                username = username,
                email = cleanEmail,
                phone = phone,
                provider = "Email",
                accessToken = client.auth.currentAccessTokenOrNull() ?: ""
            )

            saveToSession(user)
            Result.success(user)
        } catch (e: Exception) {
            Log.e(TAG, "Error in loginWithEmail", e)
            val mappedMsg = mapLoginErrorMessage(e.message ?: "")
            Result.failure(Exception(mappedMsg))
        }
    }

    /**
     * Passwordless / Magic Link or Email OTP sign-in request.
     */
    suspend fun sendEmailOtp(email: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!SupabaseClientProvider.isConfigured()) {
            return@withContext Result.success("A verification OTP has been sent to $cleanEmail (Demo Mode: use 123456)")
        }

        try {
            client.auth.signInWith(OTP) {
                this.email = cleanEmail
            }
            Result.success("Verification code sent to $cleanEmail. Please check your inbox.")
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Failed to send email OTP"))
        }
    }

    /**
     * Verifies Email OTP.
     */
    suspend fun verifyEmailOtp(email: String, token: String): Result<SupabaseUser> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!SupabaseClientProvider.isConfigured()) {
            if (token.trim() == "123456") {
                return@withContext fallbackLocalLogin(cleanEmail, "", isEmail = true)
            } else {
                return@withContext Result.failure(Exception("Invalid OTP code. For demo mode, enter 123456."))
            }
        }

        try {
            client.auth.verifyEmailOtp(
                type = OtpType.Email.EMAIL,
                email = cleanEmail,
                token = token.trim()
            )
            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id ?: ""
            val existingProfile: ProfileDto? = try {
                if (userId.isNotBlank()) {
                    client.from("profiles").select { filter { eq("id", userId) } }.decodeSingleOrNull<ProfileDto>()
                } else null
            } catch (_: Exception) { null }

            val authMetaName = currentUser?.userMetadata?.get("full_name")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: currentUser?.userMetadata?.get("name")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: currentUser?.userMetadata?.get("username")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: cleanEmail.substringBefore("@")
            val resolvedUsername = DisplayNameResolver.resolveDisplayName(
                profile = existingProfile,
                fallbackName = authMetaName,
                fallbackContact = cleanEmail
            )

            if (userId.isNotBlank() && (existingProfile == null || DisplayNameResolver.isPlaceholderName(existingProfile.fullName))) {
                try {
                    val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
                    val patched = (existingProfile ?: ProfileDto(id = userId, email = cleanEmail, authProvider = "Email OTP")).copy(
                        fullName = existingProfile?.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: resolvedUsername,
                        displayName = existingProfile?.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: resolvedUsername,
                        username = existingProfile?.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: resolvedUsername,
                        email = existingProfile?.email?.ifBlank { null } ?: cleanEmail,
                        updatedAt = nowStr
                    )
                    client.from("profiles").upsert(patched)
                } catch (_: Exception) {}
            }

            val resolvedPhone = existingProfile?.cleanPhoneNumber ?: ""

            existingProfile?.currencyCode?.takeIf { it.isNotBlank() }?.let {
                CurrencyManager.setCurrencyByCode(it, userId)
            }
            if (existingProfile?.privacyPolicyAccepted == true && userId.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, userId)
            }

            val user = SupabaseUser(
                id = userId,
                username = resolvedUsername,
                email = cleanEmail,
                phone = resolvedPhone,
                provider = "Email OTP",
                accessToken = client.auth.currentAccessTokenOrNull() ?: ""
            )
            saveToSession(user)
            Result.success(user)
        } catch (e: Exception) {
            Result.failure(Exception(mapLoginErrorMessage(e.message ?: "")))
        }
    }

    /**
     * Sends Phone OTP for mobile sign-in.
     */
    suspend fun sendPhoneOtp(phone: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanPhone = phone.trim()
        if (!SupabaseClientProvider.isConfigured()) {
            return@withContext Result.success("Verification OTP sent to $cleanPhone (Demo Mode: use 123456)")
        }

        try {
            client.auth.signInWith(OTP) {
                this.phone = cleanPhone
            }
            Result.success("Verification code sent to $cleanPhone via SMS.")
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Failed to send phone OTP"))
        }
    }

    /**
     * Verifies Phone OTP.
     */
    suspend fun verifyPhoneOtp(phone: String, token: String): Result<SupabaseUser> = withContext(Dispatchers.IO) {
        val cleanPhone = phone.trim()
        if (!SupabaseClientProvider.isConfigured()) {
            if (token.trim() == "123456") {
                return@withContext fallbackLocalLogin(cleanPhone, "", isEmail = false)
            } else {
                return@withContext Result.failure(Exception("Invalid OTP code. For demo mode, enter 123456."))
            }
        }

        try {
            client.auth.verifyPhoneOtp(
                type = OtpType.Phone.SMS,
                phone = cleanPhone,
                token = token.trim()
            )
            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id ?: ""
            val existingProfile: ProfileDto? = try {
                if (userId.isNotBlank()) {
                    client.from("profiles").select { filter { eq("id", userId) } }.decodeSingleOrNull<ProfileDto>()
                } else null
            } catch (_: Exception) { null }

            val resolvedUsername = existingProfile?.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: existingProfile?.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: existingProfile?.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: "User ${cleanPhone.takeLast(4)}"
            val normalizedPhone = PhoneNumberNormalizer.normalizeForProfileStorage(cleanPhone) ?: cleanPhone

            if (userId.isNotBlank() && (existingProfile == null || existingProfile.cleanPhoneNumber.isBlank() || DisplayNameResolver.isPlaceholderName(existingProfile.fullName))) {
                try {
                    val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
                    val patched = (existingProfile ?: ProfileDto(id = userId, authProvider = "Phone OTP")).copy(
                        username = existingProfile?.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: resolvedUsername,
                        displayName = existingProfile?.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: resolvedUsername,
                        fullName = existingProfile?.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: resolvedUsername,
                        phoneNumber = existingProfile?.cleanPhoneNumber?.ifBlank { null } ?: normalizedPhone,
                        updatedAt = nowStr
                    )
                    client.from("profiles").upsert(patched)
                } catch (pe: Exception) {
                    Log.w(TAG, "Notice upserting profile in verifyPhoneOtp: ${pe.message}")
                }
            }

            existingProfile?.currencyCode?.takeIf { it.isNotBlank() }?.let {
                CurrencyManager.setCurrencyByCode(it, userId)
            }
            if (existingProfile?.privacyPolicyAccepted == true && userId.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, userId)
            }

            val user = SupabaseUser(
                id = userId,
                username = resolvedUsername,
                email = existingProfile?.email ?: "",
                phone = existingProfile?.cleanPhoneNumber?.ifBlank { null } ?: normalizedPhone,
                provider = "Phone OTP",
                accessToken = client.auth.currentAccessTokenOrNull() ?: ""
            )
            saveToSession(user)
            Result.success(user)
        } catch (e: Exception) {
            Result.failure(Exception(mapLoginErrorMessage(e.message ?: "")))
        }
    }

    /**
     * Signs in via Google ID Token from AndroidX Credential Manager.
     */
    suspend fun loginWithGoogleIdToken(
        idToken: String,
        displayName: String = "",
        email: String = ""
    ): Result<SupabaseUser> = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured()) {
            val user = SupabaseUser(
                id = UUID.randomUUID().toString(),
                username = displayName.ifBlank { email.substringBefore("@") }.ifBlank { "Google User" },
                email = email,
                phone = "",
                provider = "Google"
            )
            saveToSession(user)
            return@withContext Result.success(user)
        }

        try {
            client.auth.signInWith(IDToken) {
                this.provider = Google
                this.idToken = idToken
            }

            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id ?: UUID.randomUUID().toString()
            val savedProfile = sessionManager.getSavedProfile(email = email, id = userId)
            val resolvedEmail = email.ifBlank { currentUser?.email ?: "" }

            // Check if profile exists in Supabase public.profiles
            val existingProfile: ProfileDto? = try {
                if (userId.isNotBlank()) {
                    client.from("profiles")
                        .select {
                            filter {
                                eq("id", userId)
                            }
                        }
                        .decodeSingleOrNull<ProfileDto>()
                } else null
            } catch (e: Exception) {
                Log.w(TAG, "Notice querying profiles table in loginWithGoogleIdToken: ${e.message}")
                null
            }

            val finalDisplayName = existingProfile?.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: existingProfile?.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: existingProfile?.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: displayName.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: savedProfile?.name?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: currentUser?.userMetadata?.get("full_name")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: currentUser?.userMetadata?.get("name")?.toString()?.trim('"')?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: resolvedEmail.substringBefore("@").ifBlank { "Google User" }

            val finalPhone = existingProfile?.cleanPhoneNumber?.ifBlank { null }
                ?: savedProfile?.phoneNumber?.takeIf { !it.equals("EMPTY", ignoreCase = true) }?.ifBlank { null }
                ?: currentUser?.userMetadata?.get("phone_number")?.toString()?.trim('"')?.takeIf { !it.equals("EMPTY", ignoreCase = true) }
                ?: ""

            val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
            val profileToUpsert = if (existingProfile != null) {
                existingProfile.copy(
                    username = existingProfile.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: finalDisplayName,
                    displayName = existingProfile.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: finalDisplayName,
                    fullName = existingProfile.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: finalDisplayName,
                    email = existingProfile.email?.ifBlank { null } ?: resolvedEmail,
                    phoneNumber = if (existingProfile.phoneNumber.isNullOrBlank() || existingProfile.phoneNumber.equals("EMPTY", ignoreCase = true)) {
                        finalPhone.ifBlank { null }
                    } else existingProfile.phoneNumber,
                    authProvider = existingProfile.authProvider ?: "Google",
                    updatedAt = nowStr
                )
            } else {
                ProfileDto(
                    id = userId,
                    username = finalDisplayName,
                    displayName = finalDisplayName,
                    fullName = finalDisplayName,
                    email = resolvedEmail,
                    phoneNumber = finalPhone.ifBlank { null },
                    authProvider = "Google",
                    currencyCode = com.waleed.vaulta.android.data.CurrencyManager.getSelectedCurrency().code,
                    monthlyBudget = 0.0,
                    privacyPolicyAccepted = false,
                    updatedAt = nowStr
                )
            }

            try {
                client.from("profiles").upsert(profileToUpsert)
            } catch (e: Exception) {
                Log.w(TAG, "Notice upserting profile in loginWithGoogleIdToken: ${e.message}")
            }

            existingProfile?.currencyCode?.takeIf { it.isNotBlank() }?.let {
                CurrencyManager.setCurrencyByCode(it, userId)
            }
            if (existingProfile?.privacyPolicyAccepted == true && userId.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, userId)
            }

            val user = SupabaseUser(
                id = userId,
                username = finalDisplayName,
                email = resolvedEmail,
                phone = finalPhone,
                provider = "Google",
                accessToken = client.auth.currentAccessTokenOrNull() ?: ""
            )
            saveToSession(user)
            Result.success(user)
        } catch (e: Exception) {
            Log.e(TAG, "Error in loginWithGoogleIdToken", e)
            Result.failure(Exception(e.message ?: "Google authentication failed"))
        }
    }

    /**
     * Authenticates or registers a user via their selected device Google account.
     * Persists identity directly into Supabase Auth and public.profiles table.
     */
    suspend fun signInWithGoogleAccount(
        email: String,
        displayName: String? = null,
        phone: String? = null
    ): Result<SupabaseUser> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank()) {
            return@withContext Result.failure(Exception("No Google account selected."))
        }

        val savedProfile = sessionManager.getSavedProfile(email = cleanEmail)
        val resolvedName = if (!displayName.isNullOrBlank()) {
            displayName.trim()
        } else if (!savedProfile?.name.isNullOrBlank()) {
            savedProfile!!.name
        } else {
            val localPart = cleanEmail.substringBefore("@")
            localPart.replace(".", " ").replace("_", " ")
                .split(" ")
                .filter { it.isNotBlank() }
                .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
        }
        val cleanPhone = phone?.trim()?.ifBlank { null } ?: savedProfile?.phoneNumber ?: ""

        if (!SupabaseClientProvider.isConfigured()) {
            val user = SupabaseUser(
                id = UUID.randomUUID().toString(),
                username = resolvedName,
                email = cleanEmail,
                phone = cleanPhone,
                provider = "Google Account (Verified)"
            )
            sessionManager.saveUser(
                UserProfile(
                    name = user.username,
                    email = user.email,
                    phoneNumber = user.phone,
                    authProvider = "Google Account (Verified)",
                    isVerified = true
                )
            )
            return@withContext Result.success(user)
        }

        try {
            val googleSecret = "VaultaGoogle@2026#${cleanEmail.lowercase()}"
            var signedIn = false

            // Try logging in with the deterministic Google credentials
            try {
                client.auth.signInWith(Email) {
                    this.email = cleanEmail
                    this.password = googleSecret
                }
                signedIn = true
            } catch (e: Exception) {
                Log.d(TAG, "Notice on google signInWith: ${e.message}")
            }

            // If account is not registered yet, sign up
            if (!signedIn) {
                try {
                    client.auth.signUpWith(Email) {
                        this.email = cleanEmail
                        this.password = googleSecret
                        this.data = buildJsonObject {
                            put("username", resolvedName)
                            put("full_name", resolvedName)
                            put("provider", "Google")
                            put("phone_number", cleanPhone)
                        }
                    }
                    // Sign in to guarantee active session
                    client.auth.signInWith(Email) {
                        this.email = cleanEmail
                        this.password = googleSecret
                    }
                } catch (signUpErr: Exception) {
                    Log.w(TAG, "Notice on google signUpWith: ${signUpErr.message}")
                }
            }

            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id ?: UUID.randomUUID().toString()

            val existingProfile: ProfileDto? = try {
                if (userId.isNotBlank()) {
                    client.from("profiles")
                        .select {
                            filter {
                                eq("id", userId)
                            }
                        }
                        .decodeSingleOrNull<ProfileDto>()
                } else null
            } catch (e: Exception) {
                Log.w(TAG, "Notice querying profiles in signInWithGoogleAccount: ${e.message}")
                null
            }

            val finalName = existingProfile?.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: existingProfile?.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: existingProfile?.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                ?: resolvedName

            val finalPhone = existingProfile?.cleanPhoneNumber?.ifBlank { null }
                ?: cleanPhone.takeIf { !it.equals("EMPTY", ignoreCase = true) }?.ifBlank { null }
                ?: ""

            // Upsert into Supabase Postgres public.profiles table
            val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
            val profile = if (existingProfile != null) {
                existingProfile.copy(
                    username = existingProfile.username?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: finalName,
                    displayName = existingProfile.displayName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: finalName,
                    fullName = existingProfile.fullName?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: finalName,
                    email = existingProfile.email?.ifBlank { null } ?: cleanEmail,
                    phoneNumber = if (existingProfile.phoneNumber.isNullOrBlank() || existingProfile.phoneNumber.equals("EMPTY", ignoreCase = true)) {
                        finalPhone.ifBlank { null }
                    } else existingProfile.phoneNumber,
                    authProvider = existingProfile.authProvider ?: "Google Account (Verified)",
                    updatedAt = nowStr
                )
            } else {
                ProfileDto(
                    id = userId,
                    username = finalName,
                    displayName = finalName,
                    fullName = finalName,
                    email = cleanEmail,
                    phoneNumber = finalPhone.ifBlank { null },
                    authProvider = "Google Account (Verified)",
                    currencyCode = com.waleed.vaulta.android.data.CurrencyManager.getSelectedCurrency().code,
                    monthlyBudget = 0.0,
                    privacyPolicyAccepted = false,
                    updatedAt = nowStr
                )
            }

            try {
                client.from("profiles").upsert(profile)
            } catch (e: Exception) {
                Log.w(TAG, "Notice: could not upsert to public.profiles: ${e.message}")
            }

            try {
                client.auth.updateUser {
                    data {
                        put("username", finalName)
                        put("full_name", finalName)
                        if (finalPhone.isNotBlank()) {
                            put("phone_number", finalPhone)
                        }
                        put("provider", "Google")
                    }
                }
            } catch (_: Exception) {}

            existingProfile?.currencyCode?.takeIf { it.isNotBlank() }?.let {
                CurrencyManager.setCurrencyByCode(it, userId)
            }
            if (existingProfile?.privacyPolicyAccepted == true && userId.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, userId)
            }

            val user = SupabaseUser(
                id = userId,
                username = finalName,
                email = cleanEmail,
                phone = finalPhone,
                provider = "Google Account (Verified)",
                accessToken = client.auth.currentAccessTokenOrNull() ?: ""
            )

            sessionManager.saveUser(
                UserProfile(
                    id = user.id,
                    name = user.username,
                    email = user.email,
                    phoneNumber = user.phone,
                    authProvider = "Google Account (Verified)",
                    isVerified = true
                )
            )

            Result.success(user)
        } catch (e: Exception) {
            Log.e(TAG, "Error in signInWithGoogleAccount", e)
            Result.failure(Exception(e.message ?: "Google Sign-In failed."))
        }
    }

    /**
     * Updates user profile in both local session and Supabase cloud (public.profiles & auth metadata).
     */
    suspend fun updateUserProfileCloud(
        name: String,
        email: String,
        phone: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        val cleanEmail = email.trim()
        val cleanPhone = PhoneNumberNormalizer.normalizeForProfileStorage(phone)
            ?: phone.trim().takeIf { !it.equals("EMPTY", ignoreCase = true) }.orEmpty()

        // 1. Update local session immediately
        sessionManager.updateUser(cleanName, cleanEmail, cleanPhone)

        if (!SupabaseClientProvider.isConfigured()) {
            return@withContext Result.success(Unit)
        }

        try {
            ensureSessionInitialized()
            val currentUser = client.auth.currentUserOrNull()
            val userId = currentUser?.id
            val currentSession = sessionManager.currentUser.value

            // 2. Update Supabase Auth user metadata
            try {
                client.auth.updateUser {
                    data {
                        if (cleanName.isNotBlank()) {
                            put("full_name", cleanName)
                            put("username", cleanName)
                        }
                        if (cleanPhone.isNotBlank()) {
                            put("phone_number", cleanPhone)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Notice updating Supabase auth metadata: ${e.message}")
            }

            // 3. Upsert to public.profiles table in Supabase Postgres
            if (!userId.isNullOrBlank()) {
                val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
                val existingProfile = try {
                    client.from("profiles").select {
                        filter { eq("id", userId) }
                    }.decodeSingleOrNull<ProfileDto>()
                } catch (e: Exception) {
                    null
                }

                val updatedProfile = ProfileDto(
                    id = userId,
                    username = cleanName.ifBlank { currentSession?.name ?: "" },
                    displayName = cleanName.ifBlank { currentSession?.name ?: "" },
                    fullName = cleanName.ifBlank { currentSession?.name ?: "" },
                    email = if (cleanEmail.isNotBlank()) cleanEmail else (existingProfile?.email ?: currentUser.email ?: ""),
                    phoneNumber = cleanPhone.ifBlank { null },
                    authProvider = existingProfile?.authProvider ?: currentSession?.authProvider ?: "Supabase Auth (Verified)",
                    avatarUrl = existingProfile?.avatarUrl,
                    currencyCode = existingProfile?.currencyCode ?: CurrencyManager.getSelectedCurrency().code,
                    monthlyBudget = existingProfile?.monthlyBudget,
                    initialBalance = existingProfile?.initialBalance ?: sessionManager.getInitialBalance(userId),
                    privacyPolicyAccepted = existingProfile?.privacyPolicyAccepted ?: sessionManager.isPrivacyPolicyAccepted(userId),
                    updatedAt = nowStr
                )
                client.from("profiles").upsert(updatedProfile)
                Log.d(TAG, "Successfully updated public.profiles for user: $userId")
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Error updating profile in Supabase: ${e.message}", e)
            Result.failure(Exception("Saved locally, cloud sync notice: ${e.message}"))
        }
    }

    /**
     * Sends password reset email.
     */
    suspend fun resetPasswordForEmail(email: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (!SupabaseClientProvider.isConfigured()) {
            return@withContext Result.success("Password reset link has been dispatched to $cleanEmail")
        }

        try {
            client.auth.resetPasswordForEmail(
                email = cleanEmail,
                redirectUrl = "vaulta://login-callback"
            )
            Result.success("Password reset link sent to $cleanEmail. Please check your inbox.")
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "Failed to send password reset email"))
        }
    }

    /**
     * Signs out the user, clearing all local and cloud session tokens.
     */
    suspend fun signOut(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (SupabaseClientProvider.isConfigured()) {
                client.auth.signOut()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Notice during signOut: ${e.message}")
        } finally {
            sessionManager.logout()
        }
        Result.success(Unit)
    }

    /**
     * Fetches fresh user profile from public.profiles table or user_metadata.
     */
    suspend fun fetchUserProfile(userId: String): ProfileDto? = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured() || userId.isBlank()) return@withContext null
        try {
            client.from("profiles").select {
                filter {
                    eq("id", userId)
                }
            }.decodeSingleOrNull<ProfileDto>()
        } catch (e: Exception) {
            Log.w(TAG, "Error fetching user profile from profiles table: ${e.message}")
            null
        }
    }

    private fun mapLoginErrorMessage(rawMessage: String): String {
        val lower = rawMessage.lowercase()
        return when {
            lower.contains("invalid login credentials") ||
            lower.contains("invalid_credentials") ||
            lower.contains("user not found") ||
            lower.contains("no user found") ||
            lower.contains("user_not_found") -> {
                ERROR_NO_ACCOUNT
            }
            lower.contains("email not confirmed") -> {
                "Please verify your email address before signing in."
            }
            lower.contains("rate limit") -> {
                "Too many login attempts. Please wait a moment and try again."
            }
            else -> {
                if (rawMessage.isNotBlank()) rawMessage else ERROR_NO_ACCOUNT
            }
        }
    }

    private fun mapSupabaseErrorMessage(rawMessage: String): String {
        val lower = rawMessage.lowercase()
        return when {
            lower.contains("rate limit") || lower.contains("rate_limit") -> {
                "Email rate limit exceeded. In your Supabase Dashboard, go to Authentication -> Providers -> Email and turn OFF 'Confirm email'."
            }
            lower.contains("user already registered") || lower.contains("already exists") -> {
                "An account with this email/phone already exists. Please log in instead."
            }
            lower.contains("password should be at least") -> {
                "Password must be at least 6 characters long."
            }
            else -> if (rawMessage.isNotBlank()) rawMessage else "Registration failed"
        }
    }

    suspend fun updatePrivacyPolicyAcceptedCloud(userId: String? = null): Unit = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured()) return@withContext
        try {
            ensureSessionInitialized()
            val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
            val resolvedUserId = userId?.ifBlank { null }
                ?: client.auth.currentUserOrNull()?.id
                ?: sessionManager.currentUser.value?.id?.takeIf { it.isNotBlank() && it != "guest" }

            // 1. Immediately update public.profiles table in Supabase Postgres
            if (!resolvedUserId.isNullOrBlank() && resolvedUserId != "guest") {
                try {
                    client.from("profiles").update(mapOf("privacy_policy_accepted" to true)) {
                        filter {
                            eq("id", resolvedUserId)
                        }
                    }
                    Log.d(TAG, "Successfully updated privacy_policy_accepted = true in public.profiles for $resolvedUserId")
                } catch (pe: Exception) {
                    Log.w(TAG, "Notice updating privacy policy in public.profiles: ${pe.message}")
                }
            }

            // 2. Also update auth user metadata
            try {
                client.auth.updateUser {
                    data {
                        put("privacy_policy_accepted_v1", true)
                        put("privacy_policy_accepted_at", nowStr)
                    }
                }
            } catch (ae: Exception) {
                Log.w(TAG, "Notice updating auth metadata: ${ae.message}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Notice updating privacy policy in Supabase: ${e.message}")
        }
    }

    suspend fun updateInitialBalanceCloud(initialBalance: Double, userId: String? = null): Unit = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured()) return@withContext
        try {
            ensureSessionInitialized()
            val resolvedUserId = userId?.ifBlank { null }
                ?: client.auth.currentUserOrNull()?.id
                ?: sessionManager.currentUser.value?.id?.takeIf { it.isNotBlank() && it != "guest" }

            if (!resolvedUserId.isNullOrBlank() && resolvedUserId != "guest") {
                try {
                    client.from("profiles").update(mapOf("initial_balance" to initialBalance)) {
                        filter {
                            eq("id", resolvedUserId)
                        }
                    }
                    Log.d(TAG, "Successfully updated initial_balance = $initialBalance in public.profiles for $resolvedUserId")
                } catch (pe: Exception) {
                    Log.w(TAG, "Notice updating initial_balance in public.profiles: ${pe.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed updating initial balance in cloud: ${e.message}", e)
        }
    }

    suspend fun updateBalancesCloud(initialBalance: Double, currentBalance: Double, userId: String? = null): Unit = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured()) return@withContext
        try {
            ensureSessionInitialized()
            val resolvedUserId = userId?.ifBlank { null }
                ?: client.auth.currentUserOrNull()?.id
                ?: sessionManager.currentUser.value?.id?.takeIf { it.isNotBlank() && it != "guest" }

            if (!resolvedUserId.isNullOrBlank() && resolvedUserId != "guest") {
                try {
                    client.from("profiles").update(
                        mapOf(
                            "initial_balance" to initialBalance,
                            "current_balance" to currentBalance
                        )
                    ) {
                        filter {
                            eq("id", resolvedUserId)
                        }
                    }
                    Log.d(TAG, "Successfully updated balances (initial=$initialBalance, current=$currentBalance) in public.profiles for $resolvedUserId")
                } catch (pe: Exception) {
                    Log.w(TAG, "Notice updating balances in public.profiles: ${pe.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed updating balances in cloud: ${e.message}", e)
        }
    }

    /**
     * Looks up a registered Vaulta user by email or mobile number using secure RPC lookup_vaulta_contact,
     * normalized phone checks, and direct profiles fallback.
     * Returns found = false if offline, guest, or not found.
     */
    private fun extractProfileRowFromRpc(element: JsonElement?): JsonObject? {
        return when (element) {
            is JsonObject -> element
            is JsonArray -> element.firstOrNull()?.let { it as? JsonObject ?: it.jsonObject }
            else -> null
        }
    }

    /**
     * Looks up a registered Vaulta user by phone number or email:
     * 1. Primary phone RPC: public.find_vaulta_user_by_phone(p_phone) using PhoneNumberNormalizer variants.
     * 2. Secondary RPC: public.lookup_vaulta_contact(p_query) (handles email + non-searchable contacts).
     * 3. Direct public.profiles & search_vaulta_users fallbacks.
     * Returns found = false if offline, guest, or genuinely unregistered.
     */
    suspend fun lookupVaultaContact(query: String): com.waleed.vaulta.android.data.model.ContactLookupResult = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank() || !SupabaseClientProvider.isConfigured() || !sessionManager.isLoggedIn()) {
            return@withContext com.waleed.vaulta.android.data.model.ContactLookupResult(found = false)
        }
        try {
            ensureSessionInitialized()

            val digitsOnly = PhoneNumberNormalizer.extractDigits(cleanQuery)
            val last10 = PhoneNumberNormalizer.extractLast10Digits(cleanQuery)
            val lookupVariants = PhoneNumberNormalizer.generateLookupVariants(cleanQuery).ifEmpty { listOf(cleanQuery) }

            // 1. Primary for phone queries: find_vaulta_user_by_phone(p_phone)
            if (!cleanQuery.contains("@") && (last10.length == 10 || digitsOnly.length >= 6)) {
                val canonicalPhone = PhoneNumberNormalizer.normalizeForProfileStorage(cleanQuery)
                    ?: lookupVariants.firstOrNull()
                    ?: cleanQuery
                val phoneRpcCandidates = listOfNotNull(canonicalPhone, last10.takeIf { it.length == 10 }).distinct()
                for ((idx, candidatePhone) in phoneRpcCandidates.withIndex()) {
                    try {
                        val rpcParams = buildJsonObject {
                            put("p_phone", candidatePhone)
                        }
                        val rawElement = try {
                            client.postgrest.rpc("find_vaulta_user_by_phone", rpcParams)
                                .decodeAs<JsonElement>()
                        } catch (rpcErr: Exception) {
                            val errMsg = rpcErr.message?.lowercase().orEmpty()
                            if (idx == 0 && (errMsg.contains("jwt") || errMsg.contains("401") || errMsg.contains("unauthorized"))) {
                                try {
                                    client.auth.refreshCurrentSession()
                                    client.postgrest.rpc("find_vaulta_user_by_phone", rpcParams)
                                        .decodeAs<JsonElement>()
                                } catch (_: Exception) {
                                    throw rpcErr
                                }
                            } else {
                                throw rpcErr
                            }
                        }
                        val rowJson = extractProfileRowFromRpc(rawElement)
                        val foundFlag = rowJson?.get("found")?.jsonPrimitive?.booleanOrNull
                        val uid = (rowJson?.get("id") ?: rowJson?.get("user_id"))
                            ?.jsonPrimitive?.contentOrNull?.trim()
                        if (rowJson != null && !uid.isNullOrBlank() && foundFlag != false) {
                            val rpcProfile = ProfileDto(
                                id = uid,
                                fullName = rowJson["full_name"]?.jsonPrimitive?.contentOrNull,
                                displayName = rowJson["display_name"]?.jsonPrimitive?.contentOrNull,
                                username = rowJson["username"]?.jsonPrimitive?.contentOrNull,
                                email = rowJson["email"]?.jsonPrimitive?.contentOrNull,
                                phoneNumber = rowJson["phone_number"]?.jsonPrimitive?.contentOrNull
                            )
                            val resolvedName = DisplayNameResolver.resolveDisplayName(
                                profile = rpcProfile,
                                fallbackName = rowJson["display_name"]?.jsonPrimitive?.contentOrNull,
                                fallbackContact = cleanQuery
                            )
                            return@withContext com.waleed.vaulta.android.data.model.ContactLookupResult(
                                found = true,
                                userId = uid,
                                displayName = resolvedName
                            )
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Notice on find_vaulta_user_by_phone for '$candidatePhone': ${e.message}")
                    }
                }
            }

            // 2. Secondary RPC: lookup_vaulta_contact(p_query) (supports emails + non-searchable accounts)
            for ((idx, q) in lookupVariants.take(3).withIndex()) {
                try {
                    val rpcParams = buildJsonObject {
                        put("p_query", q)
                    }
                    val rawElement = client.postgrest.rpc("lookup_vaulta_contact", rpcParams)
                        .decodeAs<JsonElement>()
                    val rawJson = extractProfileRowFromRpc(rawElement) ?: continue
                    val found = rawJson["found"]?.jsonPrimitive?.booleanOrNull ?: false
                    val userId = (rawJson["user_id"] ?: rawJson["id"])?.jsonPrimitive?.contentOrNull?.trim()
                    if (found && !userId.isNullOrBlank()) {
                        val rpcProfile = ProfileDto(
                            id = userId,
                            fullName = rawJson["full_name"]?.jsonPrimitive?.contentOrNull,
                            displayName = rawJson["display_name"]?.jsonPrimitive?.contentOrNull,
                            username = rawJson["username"]?.jsonPrimitive?.contentOrNull,
                            email = rawJson["email"]?.jsonPrimitive?.contentOrNull,
                            phoneNumber = rawJson["phone_number"]?.jsonPrimitive?.contentOrNull
                        )
                        val resolvedName = DisplayNameResolver.resolveDisplayName(
                            profile = rpcProfile,
                            fallbackName = rawJson["display_name"]?.jsonPrimitive?.contentOrNull,
                            fallbackContact = cleanQuery
                        )
                        return@withContext com.waleed.vaulta.android.data.model.ContactLookupResult(
                            found = true,
                            userId = userId,
                            displayName = resolvedName
                        )
                    }
                    if (idx >= 1 && last10.length != 10) break
                } catch (e: Exception) {
                    Log.w(TAG, "Notice on lookup_vaulta_contact RPC for '$q': ${e.message}")
                }
            }

            // 3. Direct lookup fallback against profiles (covers normalized phone_number & <phone>@vaulta.app emails)
            try {
                val profile = if (cleanQuery.contains("@")) {
                    client.from("profiles").select {
                        filter {
                            ilike("email", cleanQuery.lowercase(Locale.US))
                        }
                    }.decodeList<ProfileDto>().firstOrNull()
                } else if (last10.length == 10 || digitsOnly.length >= 6) {
                    client.from("profiles").select {
                        filter {
                            or {
                                for (variant in lookupVariants) {
                                    eq("phone_number", variant)
                                }
                                if (digitsOnly.isNotBlank()) {
                                    ilike("email", "${digitsOnly}@vaulta.app")
                                }
                                if (last10.length == 10) {
                                    val splitPattern = "%${last10.substring(0, 5)}%${last10.substring(5)}%"
                                    eq("phone_number", "+91 $last10")
                                    like("phone_number", "%$last10")
                                    ilike("phone_number", splitPattern)
                                    ilike("email", "${last10}@vaulta.app")
                                    ilike("email", "%${last10}@vaulta.app")
                                }
                            }
                        }
                    }.decodeList<ProfileDto>().firstOrNull()
                } else null

                if (profile != null && !profile.id.isNullOrBlank()) {
                    return@withContext com.waleed.vaulta.android.data.model.ContactLookupResult(
                        found = true,
                        userId = profile.id,
                        displayName = DisplayNameResolver.resolveDisplayName(
                            profile = profile,
                            fallbackContact = cleanQuery
                        )
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Notice during direct profiles lookup fallback: ${e.message}")
            }

            // 4. Fallback to search_vaulta_users
            if (last10.length == 10 || digitsOnly.length >= 6 || cleanQuery.contains("@")) {
                val searchKey = if (last10.length == 10) last10 else if (digitsOnly.length >= 6) digitsOnly else cleanQuery.lowercase(Locale.US)
                val users = searchVaultaUsers(searchKey)
                val matched = users.firstOrNull()
                if (matched != null && matched.userId.isNotBlank()) {
                    val resolvedName = matched.displayName.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                        ?: DisplayNameResolver.extractContactFallback(cleanQuery)
                        ?: "Member"
                    return@withContext com.waleed.vaulta.android.data.model.ContactLookupResult(
                        found = true,
                        userId = matched.userId,
                        displayName = resolvedName
                    )
                }
            }

            com.waleed.vaulta.android.data.model.ContactLookupResult(found = false)
        } catch (e: Exception) {
            Log.w(TAG, "Notice during contact lookup for '$cleanQuery': ${e.message}")
            com.waleed.vaulta.android.data.model.ContactLookupResult(found = false)
        }
    }

    /**
     * Batch-resolves profiles by user IDs using SECURITY DEFINER RPC get_vaulta_user_names(user_ids uuid[]),
     * with direct public.profiles fallback so names resolve even when is_searchable = false or RLS restricts select.
     */
    suspend fun fetchUserProfilesByIds(userIds: List<String>): Map<String, ProfileDto> = withContext(Dispatchers.IO) {
        val cleanIds = userIds.map { it.trim() }.filter { it.isNotBlank() && it != "guest" }.distinct()
        if (cleanIds.isEmpty() || !SupabaseClientProvider.isConfigured() || !sessionManager.isLoggedIn()) {
            return@withContext emptyMap()
        }
        val resultMap = mutableMapOf<String, ProfileDto>()
        try {
            ensureSessionInitialized()

            // 1. Primary: SECURITY DEFINER RPC get_vaulta_user_names(user_ids uuid[])
            try {
                val rpcParams = buildJsonObject {
                    putJsonArray("user_ids") {
                        cleanIds.forEach { add(JsonPrimitive(it)) }
                    }
                }
                val rows = client.postgrest.rpc("get_vaulta_user_names", rpcParams)
                    .decodeList<JsonObject>()
                for (row in rows) {
                    val uid = row["id"]?.jsonPrimitive?.contentOrNull?.trim() ?: continue
                    resultMap[uid] = ProfileDto(
                        id = uid,
                        fullName = row["full_name"]?.jsonPrimitive?.contentOrNull,
                        displayName = row["display_name"]?.jsonPrimitive?.contentOrNull,
                        username = row["username"]?.jsonPrimitive?.contentOrNull,
                        email = row["email"]?.jsonPrimitive?.contentOrNull,
                        phoneNumber = row["phone_number"]?.jsonPrimitive?.contentOrNull
                    )
                }
            } catch (rpcErr: Exception) {
                Log.w(TAG, "Notice calling get_vaulta_user_names RPC, falling back to profiles query: ${rpcErr.message}")
            }

            // 2. Fallback: direct query for any remaining IDs (succeeds for own profile or open RLS)
            val missingIds = cleanIds.filter { !resultMap.containsKey(it) }
            if (missingIds.isNotEmpty()) {
                try {
                    val profiles = client.from("profiles").select {
                        filter {
                            isIn("id", missingIds)
                        }
                    }.decodeList<ProfileDto>()
                    for (p in profiles) {
                        val uid = p.id?.trim() ?: continue
                        resultMap[uid] = p
                    }
                } catch (pe: Exception) {
                    Log.w(TAG, "Notice querying profiles fallback: ${pe.message}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Notice batch resolving profile records: ${e.message}")
        }
        resultMap
    }

    /**
     * Batch-resolves user display names from public.profiles / get_vaulta_user_names RPC by user IDs.
     */
    suspend fun fetchDisplayNamesByIds(userIds: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        val profiles = fetchUserProfilesByIds(userIds)
        val map = mutableMapOf<String, String>()
        for ((uid, p) in profiles) {
            val resolved = DisplayNameResolver.resolveDisplayName(profile = p)
            if (!DisplayNameResolver.isPlaceholderName(resolved)) {
                map[uid] = resolved
            }
        }
        map
    }

    /**
     * Searches registered Vaulta users by name, email, or mobile number using search_vaulta_users RPC.
     */
    suspend fun searchVaultaUsers(query: String): List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2 || !SupabaseClientProvider.isConfigured() || !sessionManager.isLoggedIn()) {
            return@withContext emptyList()
        }
        try {
            ensureSessionInitialized()
            val rpcParams = buildJsonObject {
                put("p_query", cleanQuery)
            }
            val result = client.postgrest.rpc("search_vaulta_users", rpcParams).decodeAs<List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult>>()
            result
        } catch (e: Exception) {
            Log.w(TAG, "Notice during global user search for '$cleanQuery': ${e.message}")
            emptyList()
        }
    }

    /**
     * Updates discoverability toggle in public.profiles.
     */
    suspend fun setIsSearchable(isSearchable: Boolean): Boolean = withContext(Dispatchers.IO) {
        sessionManager.setIsSearchable(isSearchable)
        if (!SupabaseClientProvider.isConfigured() || !sessionManager.isLoggedIn()) return@withContext true
        try {
            ensureSessionInitialized()
            val uid = client.auth.currentUserOrNull()?.id ?: return@withContext true
            client.from("profiles").update(mapOf("is_searchable" to isSearchable)) {
                filter { eq("id", uid) }
            }
            Log.d(TAG, "Successfully updated is_searchable = $isSearchable in profiles")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Notice updating is_searchable in profiles: ${e.message}")
            false
        }
    }

    /**
     * Permanently deletes authenticated user account and data.
     */
    suspend fun deleteOwnAccount(): Boolean = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured() || !sessionManager.isLoggedIn()) {
            return@withContext true
        }
        try {
            ensureSessionInitialized()
            val uid = client.auth.currentUserOrNull()?.id
            if (!uid.isNullOrBlank()) {
                try {
                    client.from("money_recaps").delete { filter { eq("user_id", uid) } }
                } catch (_: Exception) {}
            }
            client.postgrest.rpc("delete_own_account")
            Log.d(TAG, "delete_own_account RPC executed successfully")
        } catch (e: Exception) {
            Log.w(TAG, "Notice executing delete_own_account RPC: ${e.message}. Attempting direct cleanup.")
            try {
                val uid = client.auth.currentUserOrNull()?.id
                if (uid != null) {
                    client.from("money_recaps").delete { filter { eq("user_id", uid) } }
                    client.from("transactions").delete { filter { eq("user_id", uid) } }
                    client.from("credit_owe").delete { filter { eq("user_id", uid) } }
                    client.from("shared_splits").delete { filter { eq("creator_id", uid) } }
                    client.from("user_balance").delete { filter { eq("userId", uid) } }
                    client.from("profiles").delete { filter { eq("id", uid) } }
                }
            } catch (pe: Exception) {
                Log.w(TAG, "Notice during direct cloud profile cleanup: ${pe.message}")
            }
        }
        try {
            client.auth.signOut()
        } catch (_: Exception) {}
        true
    }

    private fun saveToSession(user: SupabaseUser) {
        sessionManager.saveUser(
            UserProfile(
                id = user.id,
                name = user.username,
                email = user.email,
                phoneNumber = user.phone,
                authProvider = if (user.provider.startsWith("Supabase")) user.provider else "Supabase (${user.provider})"
            )
        )
        try {
            val currentUser = client.auth.currentUserOrNull()
            val metaAccepted = currentUser?.userMetadata?.get("privacy_policy_accepted_v1")?.toString()?.trim('"')?.toBooleanStrictOrNull()
                ?: currentUser?.userMetadata?.get("privacy_policy_accepted")?.toString()?.trim('"')?.toBooleanStrictOrNull()
                ?: false
            if (metaAccepted && user.id.isNotBlank()) {
                sessionManager.setPrivacyPolicyAccepted(true, user.id)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not check privacy policy metadata: ${e.message}")
        }
    }

    private fun fallbackLocalRegistration(
        username: String,
        email: String,
        phone: String,
        provider: String
    ): Result<SupabaseUser> {
        val allUsers = sessionManager.getAllRegisteredAccounts()
        val exists = allUsers.any {
            (email.isNotBlank() && it.email.equals(email, ignoreCase = true)) ||
            (phone.isNotBlank() && it.phoneNumber == phone)
        }
        if (exists) {
            return Result.failure(Exception("An account with these details already exists. Please log in."))
        }
        val user = SupabaseUser(
            id = UUID.randomUUID().toString(),
            username = username,
            email = email,
            phone = phone,
            provider = provider
        )
        saveToSession(user)
        return Result.success(user)
    }

    private fun fallbackLocalLogin(
        identifier: String,
        password: String,
        isEmail: Boolean
    ): Result<SupabaseUser> {
        val allUsers = sessionManager.getAllRegisteredAccounts()
        val found = allUsers.firstOrNull {
            if (isEmail) {
                it.email.equals(identifier, ignoreCase = true)
            } else {
                it.phoneNumber == identifier
            }
        }

        return if (found != null) {
            val user = SupabaseUser(
                id = UUID.randomUUID().toString(),
                username = found.name,
                email = found.email,
                phone = found.phoneNumber,
                provider = found.authProvider
            )
            saveToSession(user)
            Result.success(user)
        } else {
            Result.failure(Exception(ERROR_NO_ACCOUNT))
        }
    }
}
