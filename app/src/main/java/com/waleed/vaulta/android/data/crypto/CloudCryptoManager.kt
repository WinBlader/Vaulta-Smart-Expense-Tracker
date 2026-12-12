package com.waleed.vaulta.android.data.crypto

import com.waleed.vaulta.android.BuildConfig
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Client-side AES-256-GCM encryption utility for Vaulta's optional Supabase cloud sync.
 *
 * Ciphertext format:
 *   "enc:v1:" + Base64( 12-byte random IV || ciphertext || 16-byte GCM auth tag )
 *
 * RoomDB remains plaintext locally so offline mode, widgets, search, analytics, and
 * PDF/PNG exports execute with zero overhead.
 */
@OptIn(ExperimentalEncodingApi::class)
@Singleton
class CloudCryptoManager internal constructor(
    base64MasterKey: String
) {
    @Inject
    constructor() : this(BuildConfig.VAULTA_CLOUD_ENC_KEY)

    private val secureRandom = SecureRandom()

    private val secretKey: SecretKeySpec? = parseMasterKey(base64MasterKey)

    val isEnabled: Boolean
        get() = secretKey != null

    fun isEncrypted(value: String?): Boolean = value?.startsWith(PREFIX) == true

    fun encrypt(plaintext: String): String {
        val key = secretKey ?: return plaintext
        if (plaintext.startsWith(PREFIX)) return plaintext

        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val cipherWithTag = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(IV_LENGTH_BYTES + cipherWithTag.size)
        System.arraycopy(iv, 0, combined, 0, IV_LENGTH_BYTES)
        System.arraycopy(cipherWithTag, 0, combined, IV_LENGTH_BYTES, cipherWithTag.size)

        return PREFIX + Base64.Default.encode(combined)
    }

    fun encryptNullable(plaintext: String?): String? {
        if (plaintext == null) return null
        if (plaintext.isBlank()) return plaintext
        return encrypt(plaintext)
    }

    /**
     * Decrypts an "enc:v1:..." value using AES-256-GCM.
     * Legacy plaintext values (not starting with "enc:v1:") pass through unchanged.
     * Throws [GeneralSecurityException] if the ciphertext was tampered with or the tag fails verification.
     */
    @Throws(GeneralSecurityException::class)
    fun decrypt(value: String): String {
        if (!value.startsWith(PREFIX)) return value
        val key = secretKey ?: throw GeneralSecurityException("Master encryption key is not configured")

        val encodedPayload = value.removePrefix(PREFIX)
        val combined = try {
            Base64.Default.decode(encodedPayload)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Malformed base64 ciphertext", e)
        }

        if (combined.size < IV_LENGTH_BYTES + TAG_LENGTH_BYTES) {
            throw GeneralSecurityException("Ciphertext payload too short for GCM IV + auth tag")
        }

        val iv = combined.copyOfRange(0, IV_LENGTH_BYTES)
        val cipherWithTag = combined.copyOfRange(IV_LENGTH_BYTES, combined.size)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val plainBytes = cipher.doFinal(cipherWithTag)
        return String(plainBytes, Charsets.UTF_8)
    }

    /**
     * Fault-tolerant decrypt helper for cloud pull mappers so malformed/corrupted payloads
     * never crash synchronization or leak raw "enc:v1:..." blobs into UI.
     */
    fun decryptSafe(value: String, fallback: String = "Encrypted Record"): String {
        if (!value.startsWith(PREFIX)) return value
        return try {
            decrypt(value)
        } catch (_: Exception) {
            fallback
        }
    }

    fun decryptNullableSafe(value: String?, fallback: String? = null): String? {
        if (value == null) return null
        if (!value.startsWith(PREFIX)) return value
        return try {
            decrypt(value)
        } catch (_: Exception) {
            fallback
        }
    }

    private fun parseMasterKey(raw: String): SecretKeySpec? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        return try {
            val decoded = Base64.Default.decode(trimmed)
            if (decoded.size == KEY_LENGTH_BYTES) {
                SecretKeySpec(decoded, KEY_ALGORITHM)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val PREFIX = "enc:v1:"
        private const val KEY_ALGORITHM = "AES"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_LENGTH_BYTES = 32
        private const val IV_LENGTH_BYTES = 12
        private const val TAG_LENGTH_BYTES = 16
        private const val TAG_LENGTH_BITS = 128

        fun generateNewBase64Key(): String {
            val bytes = ByteArray(KEY_LENGTH_BYTES)
            SecureRandom().nextBytes(bytes)
            return Base64.Default.encode(bytes)
        }
    }
}
