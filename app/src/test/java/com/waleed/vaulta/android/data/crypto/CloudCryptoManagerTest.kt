package com.waleed.vaulta.android.data.crypto

import com.waleed.vaulta.android.data.model.CreditOweEntity
import com.waleed.vaulta.android.data.model.MoneyRecapEntity
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.data.model.hasUnencryptedCreditOweFields
import com.waleed.vaulta.android.data.model.hasUnencryptedFields
import com.waleed.vaulta.android.data.model.hasUnencryptedSharedSplitFields
import com.waleed.vaulta.android.data.model.toCreditOweEntity
import com.waleed.vaulta.android.data.model.toDto
import com.waleed.vaulta.android.data.model.toEntity
import com.waleed.vaulta.android.data.model.toSharedSplitEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
class CloudCryptoManagerTest {

    private val testKey = CloudCryptoManager.generateNewBase64Key()
    private val crypto = CloudCryptoManager(testKey)

    @Test
    fun encryptDecryptRoundTripProducesValidGcmFormatAndRandomIv() {
        val plaintext = "Dinner at Zomato • ₹845.50 🍕"
        val cipher1 = crypto.encrypt(plaintext)
        val cipher2 = crypto.encrypt(plaintext)

        assertTrue(cipher1.startsWith(CloudCryptoManager.PREFIX))
        assertTrue(cipher2.startsWith(CloudCryptoManager.PREFIX))
        assertNotEquals("Each encryption call must use a fresh random 12-byte IV", cipher1, cipher2)

        assertEquals(plaintext, crypto.decrypt(cipher1))
        assertEquals(plaintext, crypto.decrypt(cipher2))
        assertTrue(crypto.isEncrypted(cipher1))
        assertFalse(crypto.isEncrypted(plaintext))

        // Idempotent guard: already encrypted strings must not double-encrypt
        assertEquals(cipher1, crypto.encrypt(cipher1))
    }

    @Test
    fun legacyPlaintextFallsBackGracefullyWithoutPrefix() {
        val legacyPlain = "Monthly Grocery"
        assertEquals(legacyPlain, crypto.decrypt(legacyPlain))
        assertEquals(legacyPlain, crypto.decryptSafe(legacyPlain))
        assertNull(crypto.decryptNullableSafe(null))
        assertEquals("Legacy Note", crypto.decryptNullableSafe("Legacy Note"))
    }

    @Test(expected = GeneralSecurityException::class)
    fun tamperedCiphertextFailsGcmAuthenticationTag() {
        val cipher = crypto.encrypt("Paid to Swiggy")
        val raw = Base64.Default.decode(cipher.removePrefix(CloudCryptoManager.PREFIX))
        // Flip a bit in the ciphertext / tag region
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 0xFF).toByte()
        val tampered = CloudCryptoManager.PREFIX + Base64.Default.encode(raw)

        crypto.decrypt(tampered)
    }

    @Test(expected = GeneralSecurityException::class)
    fun wrongMasterKeyFailsDecryption() {
        val cipher = crypto.encrypt("Secret Rent Payment")
        val otherCrypto = CloudCryptoManager(CloudCryptoManager.generateNewBase64Key())
        otherCrypto.decrypt(cipher)
    }

    @Test
    fun decryptSafeNeverCrashesOrExposesRawCiphertextOnTamper() {
        val cipher = crypto.encrypt("Private Salary")
        val raw = Base64.Default.decode(cipher.removePrefix(CloudCryptoManager.PREFIX))
        raw[14] = (raw[14].toInt() xor 0x01).toByte()
        val tampered = CloudCryptoManager.PREFIX + Base64.Default.encode(raw)

        assertEquals("Encrypted Record", crypto.decryptSafe(tampered))
        assertNull(crypto.decryptNullableSafe(tampered))
    }

    @Test
    fun unconfiguredKeyDisablesEncryptionCleanlyForCiAndOfflineTests() {
        val unconfigured = CloudCryptoManager("")
        assertFalse(unconfigured.isEnabled)
        assertEquals("Coffee", unconfigured.encrypt("Coffee"))
        assertEquals("Coffee", unconfigured.decrypt("Coffee"))
    }

    @Test
    fun dtoMappingEncryptsSensitiveTextWhilePreservingIdsAmountsAndBackfillDetection() {
        val json = Json { ignoreUnknownKeys = true }

        // 1. CreditOwe round-trip + legacy check
        val coEntity = CreditOweEntity(
            id = "co-1",
            userId = "user-a",
            counterpartyId = "user-b",
            personName = "Asra Wani",
            counterpartyContact = "+919876543210",
            type = "CREDIT",
            amount = 750.0,
            note = "Airport cab split",
            status = "PENDING",
            createdAt = 1734000000000L
        )
        val encryptedCoDto = coEntity.toDto(cryptoManager = crypto)
        assertTrue(crypto.isEncrypted(encryptedCoDto.personName))
        assertTrue(crypto.isEncrypted(encryptedCoDto.note))
        assertEquals("+919876543210", encryptedCoDto.counterpartyContact)
        assertEquals(750.0, encryptedCoDto.amount, 0.001)

        val encryptedCoJson = json.encodeToJsonElement(encryptedCoDto).jsonObject
        assertFalse(encryptedCoJson.hasUnencryptedCreditOweFields(crypto))
        val decryptedCo = encryptedCoJson.toCreditOweEntity(cryptoManager = crypto)!!
        assertEquals("Asra Wani", decryptedCo.personName)
        assertEquals("Airport cab split", decryptedCo.note)

        val legacyCoJson = json.encodeToJsonElement(coEntity.toDto(cryptoManager = null)).jsonObject
        assertTrue(legacyCoJson.hasUnencryptedCreditOweFields(crypto))
        assertEquals("Asra Wani", legacyCoJson.toCreditOweEntity(cryptoManager = crypto)?.personName)

        // 2. SharedSplit round-trip + legacy check
        val splitEntity = SharedSplitEntity(
            id = "sp-1",
            groupId = "grp-1",
            title = "Goa Dinner",
            totalAmount = 2400.0,
            splitAmount = 800.0,
            creatorId = "user-a",
            creatorName = "Waleed",
            counterpartyId = "user-b",
            counterpartyName = "Rahul Sharma",
            counterpartyContact = "+919999988888",
            direction = "OWED_TO_CREATOR",
            status = "PENDING",
            timestamp = 1734000000000L,
            notes = "Beach shack"
        )
        val encryptedSplitDto = splitEntity.toDto(cryptoManager = crypto)
        assertTrue(crypto.isEncrypted(encryptedSplitDto.title))
        assertTrue(crypto.isEncrypted(encryptedSplitDto.participantName))
        assertTrue(crypto.isEncrypted(encryptedSplitDto.note))
        assertEquals("+919999988888", encryptedSplitDto.counterpartyContact)

        val encryptedSplitJson = json.encodeToJsonElement(encryptedSplitDto).jsonObject
        assertFalse(encryptedSplitJson.hasUnencryptedSharedSplitFields(crypto))
        val decryptedSplit = encryptedSplitJson.toSharedSplitEntity(cryptoManager = crypto)!!
        assertEquals("Goa Dinner", decryptedSplit.title)
        assertEquals("Rahul Sharma", decryptedSplit.counterpartyName)
        assertEquals("Beach shack", decryptedSplit.notes)

        val legacySplitJson = json.encodeToJsonElement(splitEntity.toDto(cryptoManager = null)).jsonObject
        assertTrue(legacySplitJson.hasUnencryptedSharedSplitFields(crypto))

        // 3. MoneyRecap round-trip + legacy check
        val recapEntity = MoneyRecapEntity(
            id = "recap-1",
            userId = "user-a",
            periodType = "MONTHLY",
            periodKey = "2026-12",
            totalIncome = 50000.0,
            totalExpense = 12000.0,
            netSaved = 38000.0,
            savingsRate = 76.0,
            topCategory = "Food",
            topCategoryAmount = 4500.0,
            topPayee = "Swiggy",
            topPayeeCount = 7,
            peakDayOfWeek = "Saturdays",
            biggestExpenseTitle = "Flight Ticket",
            biggestExpenseAmount = 6500.0,
            splitsCount = 3,
            settledAmount = 1500.0,
            personaTitle = "The Vault Keeper",
            updatedAt = 1734000000000L
        )
        val encryptedRecapDto = recapEntity.toDto(cryptoManager = crypto)
        assertTrue(crypto.isEncrypted(encryptedRecapDto.topCategory))
        assertTrue(crypto.isEncrypted(encryptedRecapDto.topPayee))
        assertTrue(crypto.isEncrypted(encryptedRecapDto.peakDayOfWeek))
        assertTrue(crypto.isEncrypted(encryptedRecapDto.biggestExpenseTitle))
        assertTrue(crypto.isEncrypted(encryptedRecapDto.personaTitle))
        assertFalse(encryptedRecapDto.hasUnencryptedFields(crypto))

        val decryptedRecap = encryptedRecapDto.toEntity(cryptoManager = crypto)
        assertEquals("Food", decryptedRecap.topCategory)
        assertEquals("Swiggy", decryptedRecap.topPayee)
        assertEquals("Saturdays", decryptedRecap.peakDayOfWeek)
        assertEquals("Flight Ticket", decryptedRecap.biggestExpenseTitle)
        assertEquals("The Vault Keeper", decryptedRecap.personaTitle)

        val legacyRecapDto = recapEntity.toDto(cryptoManager = null)
        assertTrue(legacyRecapDto.hasUnencryptedFields(crypto))
    }
}
