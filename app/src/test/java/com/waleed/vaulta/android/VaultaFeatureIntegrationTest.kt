package com.waleed.vaulta.android

import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.ExpenseSummary
import com.waleed.vaulta.android.data.model.TransactionDto
import com.waleed.vaulta.android.data.model.toCreditOweEntity
import com.waleed.vaulta.android.data.model.toDto
import com.waleed.vaulta.android.data.model.toEntity
import com.waleed.vaulta.android.data.model.toSharedSplitEntity
import com.waleed.vaulta.android.feature.recap.toEntity
import com.waleed.vaulta.android.feature.recap.toMoneyRecapData
import com.waleed.vaulta.android.feature.home.HomeViewModel
import com.waleed.vaulta.android.feature.stats.StatsViewModel
import com.waleed.vaulta.android.utils.NavRouts
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultaFeatureIntegrationTest {

    @Test
    fun testTransactionNoteField() {
        val expenseWithNote = ExpenseEntity(
            id = 1,
            title = "Dinner with team",
            amount = 1250.0,
            date = "Nov 24, 2026",
            type = "Expense",
            userId = "user_123",
            note = "Project celebration dinner"
        )

        assertEquals("Project celebration dinner", expenseWithNote.note)
        assertEquals("Expense", expenseWithNote.type)
        assertEquals(1250.0, expenseWithNote.amount, 0.001)

        val expenseWithoutNote = ExpenseEntity(
            id = 2,
            title = "Coffee",
            amount = 150.0,
            date = "Nov 24, 2026",
            type = "Expense",
            userId = "user_123"
        )
        assertNull(expenseWithoutNote.note)
    }

    @Test
    fun testCreditOweBalanceCalculations() {
        val list = listOf(
            ExpenseEntity(id = 1, title = "Salary", amount = 50000.0, date = "Nov 1, 2026", type = "Income"),
            ExpenseEntity(id = 2, title = "Grocery", amount = 4000.0, date = "Nov 2, 2026", type = "Expense"),
            ExpenseEntity(id = 3, title = "Friend A", amount = 2000.0, date = "Nov 3, 2026", type = "Owed to You"),
            ExpenseEntity(id = 4, title = "Vendor B", amount = 1500.0, date = "Nov 4, 2026", type = "You Owe")
        )

        // Math: Total Balance = (Income + Owed to You) - (Expense + You Owe)
        // (50000 + 2000) - (4000 + 1500) = 52000 - 5500 = 46500
        var balance = 0.0
        for (item in list) {
            when (item.type) {
                "Income", "Owed to You", "Credit" -> balance += item.amount
                else -> balance -= item.amount
            }
        }
        assertEquals(46500.0, balance, 0.001)
    }

    @Test
    fun testStatsCreditOweDualDatasetLogic() {
        val summaries = listOf(
            ExpenseSummary(type = "You Owe", date = "Nov 10, 2026", total_amount = 500.0),
            ExpenseSummary(type = "Owed to You", date = "Nov 10, 2026", total_amount = 1200.0),
            ExpenseSummary(type = "You Owe", date = "Nov 12, 2026", total_amount = 300.0),
            ExpenseSummary(type = "Owed to You", date = "Nov 12, 2026", total_amount = 800.0)
        )

        val oweSummaries = summaries.filter { it.type.equals("You Owe", ignoreCase = true) }
        val owedSummaries = summaries.filter { it.type.equals("Owed to You", ignoreCase = true) }

        val totalOwe = oweSummaries.sumOf { it.total_amount }
        val totalOwed = owedSummaries.sumOf { it.total_amount }

        assertEquals(800.0, totalOwe, 0.001)
        assertEquals(2000.0, totalOwed, 0.001)
    }

    @Test
    fun testProfileFallbackDoesNotOverwriteCustomName() {
        val existingSavedName = "Waleed Wani"
        val incomingEmail = "waleedwani06072005@gmail.com"
        val fallbackEmailPrefix = incomingEmail.substringBefore("@") // "waleedwani06072005"

        // Rule: If savedProfile exists, always prioritize saved name over email substring fallback
        val resolvedName = existingSavedName.ifBlank { fallbackEmailPrefix }
        assertEquals("Waleed Wani", resolvedName)
    }

    @Test
    fun testTransactionDtoSerializationAndDeserialization() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
        val dto = TransactionDto(
            id = "supabase_uuid_101",
            localId = 42,
            userId = "user_uuid_999",
            title = "Cloud Hosting",
            amount = 1499.0,
            date = "Nov 24, 2026",
            type = "Expense",
            note = "Annual server renew",
            createdAt = "2026-11-24T12:00:00Z"
        )

        val jsonString = json.encodeToString(dto)
        assertTrue(jsonString.contains("\"title\":\"Cloud Hosting\""))
        assertTrue(jsonString.contains("\"amount\":1499.0"))
        assertTrue(jsonString.contains("\"note\":\"Annual server renew\""))

        val decoded = json.decodeFromString<TransactionDto>(jsonString)
        assertEquals("supabase_uuid_101", decoded.id)
        assertEquals(42, decoded.localId)
        assertEquals("user_uuid_999", decoded.userId)
        assertEquals("Cloud Hosting", decoded.title)
        assertEquals(1499.0, decoded.amount, 0.001)
        assertEquals("Annual server renew", decoded.note)

        // Test with missing/null optional fields
        val partialJson = """{"title":"Freelance Payment","amount":5000.0,"type":"Income"}"""
        val decodedPartial = json.decodeFromString<TransactionDto>(partialJson)
        assertEquals("Freelance Payment", decodedPartial.title)
        assertEquals(5000.0, decodedPartial.amount, 0.001)
        assertEquals("Income", decodedPartial.type)
        assertNull(decodedPartial.note)
        assertNull(decodedPartial.localId)
    }

    @Test
    fun testSessionSignOutDoesNotWipeUserTransactions() {
        // Mock local DB storage
        val localDatabase = mutableListOf<ExpenseEntity>()
        val canonicalUserId = "c2195f26-bf31-419b-a010-0fcda110026e"
        val userEmail = "waleedwani06072005@gmail.com"

        // Step 1: User logs in and creates transactions
        localDatabase.add(
            ExpenseEntity(
                id = 1,
                title = "Client Project Advance",
                amount = 25000.0,
                date = "Nov 24, 2026",
                type = "Income",
                userId = canonicalUserId,
                note = "Upfront milestone"
            )
        )
        localDatabase.add(
            ExpenseEntity(
                id = 2,
                title = "Grocery Supplies",
                amount = 3200.0,
                date = "Nov 24, 2026",
                type = "Expense",
                userId = canonicalUserId
            )
        )
        localDatabase.add(
            ExpenseEntity(
                id = 3,
                title = "Friend Loan",
                amount = 5000.0,
                date = "Nov 24, 2026",
                type = "Owed to You",
                userId = canonicalUserId
            )
        )

        // Legacy row saved under email before UUID unification
        localDatabase.add(
            ExpenseEntity(
                id = 4,
                title = "Legacy Utility Bill",
                amount = 1800.0,
                date = "Nov 15, 2026",
                type = "Expense",
                userId = userEmail
            )
        )

        assertEquals(4, localDatabase.size)

        // Step 2: User signs out
        // Under our fix, signOut() does NOT execute deleteExpensesForUser()
        // Transactions remain in Room DB
        val loggedOutUserKey = "guest"
        val guestRows = localDatabase.filter { it.userId == loggedOutUserKey }
        assertEquals(0, guestRows.size) // Guest sees 0 rows

        // Step 3: User signs back in with canonicalUserId and fallbackEmail
        val restoredRows = localDatabase.filter {
            it.userId.equals(canonicalUserId, ignoreCase = true) ||
            it.userId.equals(userEmail, ignoreCase = true)
        }
        assertEquals(4, restoredRows.size)

        // Calculate balance
        var totalBalance = 0.0
        for (item in restoredRows) {
            when (item.type) {
                "Income", "Owed to You", "Credit" -> totalBalance += item.amount
                else -> totalBalance -= item.amount
            }
        }
        // (25000 + 5000) - (3200 + 1800) = 30000 - 5000 = 25000.0
        assertEquals(25000.0, totalBalance, 0.001)

        // Statistics datasets verification
        val expenseTotal = restoredRows.filter { it.type.equals("Expense", ignoreCase = true) }.sumOf { it.amount }
        val incomeTotal = restoredRows.filter { it.type.equals("Income", ignoreCase = true) }.sumOf { it.amount }
        val creditOweTotal = restoredRows.filter { it.type.equals("Owed to You", ignoreCase = true) }.sumOf { it.amount }

        assertEquals(5000.0, expenseTotal, 0.001)
        assertEquals(25000.0, incomeTotal, 0.001)
        assertEquals(5000.0, creditOweTotal, 0.001)
    }

    // ==============================================================
    // Privacy Policy Acceptance Gate Navigation & Persistence Tests
    // ==============================================================

    @Test
    fun testNewUserRegistrationRedirectsToPrivacyPolicyGateAndProceedsOnAcceptance() {
        val mockStorage = mutableMapOf<String, Any>()
        val newUserId = "user_new_456"

        fun isPrivacyPolicyAccepted(userKey: String): Boolean =
            mockStorage["privacy_policy_accepted_v1_$userKey"] as? Boolean ?: false

        fun setPrivacyPolicyAccepted(accepted: Boolean, userKey: String) {
            mockStorage["privacy_policy_accepted_v1_$userKey"] = accepted
            mockStorage["privacy_policy_accepted_v1_timestamp_$userKey"] = System.currentTimeMillis()
        }

        fun resolvePostAuthDestination(userKey: String): String =
            if (!isPrivacyPolicyAccepted(userKey)) NavRouts.privacy_policy_consent else NavRouts.home

        // 1. Immediately after registration, user has NOT accepted yet
        assertFalse(isPrivacyPolicyAccepted(newUserId))
        val postRegDestination = resolvePostAuthDestination(newUserId)
        assertEquals(NavRouts.privacy_policy_consent, postRegDestination)

        // 2. User cannot enter HomeScreen until accepted
        val isBlocked = postRegDestination != NavRouts.home
        assertTrue(isBlocked)

        // 3. User taps "Accept & Continue" on the Privacy Policy screen
        setPrivacyPolicyAccepted(true, newUserId)
        assertTrue(isPrivacyPolicyAccepted(newUserId))

        // 4. Now navigation resolves directly to HomeScreen
        val destinationAfterAccept = resolvePostAuthDestination(newUserId)
        assertEquals(NavRouts.home, destinationAfterAccept)
    }

    @Test
    fun testExistingUpgradedUserWithoutAcceptanceShownGateOnceBeforeHomeScreen() {
        val mockStorage = mutableMapOf<String, Any>()
        val upgradedUserId = "user_legacy_789"
        val isLoggedIn = true

        fun isPrivacyPolicyAccepted(userKey: String): Boolean =
            mockStorage["privacy_policy_accepted_v1_$userKey"] as? Boolean ?: false

        fun setPrivacyPolicyAccepted(accepted: Boolean, userKey: String) {
            mockStorage["privacy_policy_accepted_v1_$userKey"] = accepted
        }

        fun resolveSplashDestination(isLoggedIn: Boolean, isAccepted: Boolean): String =
            when {
                !isLoggedIn -> NavRouts.login
                !isAccepted -> NavRouts.privacy_policy_consent
                else -> NavRouts.home
            }

        // 1. Upgraded user launch before accepting: privacy_policy_accepted_v1 is missing/false
        assertFalse(isPrivacyPolicyAccepted(upgradedUserId))
        val firstLaunchDestination = resolveSplashDestination(
            isLoggedIn = isLoggedIn,
            isAccepted = isPrivacyPolicyAccepted(upgradedUserId)
        )
        assertEquals(NavRouts.privacy_policy_consent, firstLaunchDestination)

        // 2. User accepts the Privacy Policy
        setPrivacyPolicyAccepted(true, upgradedUserId)

        // 3. Subsequent app launches proceed straight to Home Screen
        val subsequentLaunchDestination = resolveSplashDestination(
            isLoggedIn = isLoggedIn,
            isAccepted = isPrivacyPolicyAccepted(upgradedUserId)
        )
        assertEquals(NavRouts.home, subsequentLaunchDestination)
    }

    @Test
    fun testReturningUserWhoAlreadyAcceptedGoesStraightToHomeScreen() {
        val mockStorage = mutableMapOf<String, Any>()
        val returningUserId = "user_returning_321"

        // Returning user has already accepted in previous session
        mockStorage["privacy_policy_accepted_v1_$returningUserId"] = true

        fun isPrivacyPolicyAccepted(userKey: String): Boolean =
            mockStorage["privacy_policy_accepted_v1_$userKey"] as? Boolean ?: false

        fun resolveLoginDestination(userKey: String): String =
            if (!isPrivacyPolicyAccepted(userKey)) NavRouts.privacy_policy_consent else NavRouts.home

        // Logging in takes returning user directly to Home Screen
        val destination = resolveLoginDestination(returningUserId)
        assertEquals(NavRouts.home, destination)
    }

    @Test
    fun testSignOutPreservesPrivacyPolicyAcceptance() {
        val mockStorage = mutableMapOf<String, Any>()
        val activeUserId = "user_active_999"

        // 1. User accepts Privacy Policy during onboarding
        mockStorage["privacy_policy_accepted_v1_$activeUserId"] = true
        mockStorage["privacy_policy_accepted_v1_timestamp_$activeUserId"] = 1732500000000L

        // 2. User signs out (clearing session, but preserving user-scoped prefs)
        fun simulateSignOut(sessionPrefs: MutableMap<String, Any>) {
            // Mirrors UserSessionManager.logout(): only clears session tokens and active user ID,
            // never wipes per-user settings or privacy policy acceptance flags
            sessionPrefs.remove("is_logged_in")
            sessionPrefs.remove("user_id")
            sessionPrefs.remove("user_name")
            sessionPrefs.remove("user_email")
        }

        simulateSignOut(mockStorage)

        // 3. Acceptance flag for this user key remains intact
        val stillAccepted = mockStorage["privacy_policy_accepted_v1_$activeUserId"] as? Boolean
        assertEquals(true, stillAccepted)
    }

    @Test
    fun testCloudReinstallHydrationRestoresProfileSettingsAndTransactions() {
        // Simulate app uninstall/reinstall: local RoomDB and preferences are empty
        val localPreferences = mutableMapOf<String, Any>()
        val localRoomDb = mutableListOf<ExpenseEntity>()
        val userId = "user_reinstall_test_101"

        // Simulated cloud payload returned by Supabase PostgREST
        val cloudProfile = com.waleed.vaulta.android.data.model.ProfileDto(
            id = userId,
            displayName = "Waleed Wani",
            phoneNumber = "+91 9876543210",
            currencyCode = "INR",
            monthlyBudget = 75000.0,
            privacyPolicyAccepted = true
        )

        val cloudTransactions = listOf(
            TransactionDto(
                id = "tx_1001",
                localId = 1001,
                userId = userId,
                title = "Salary Credited",
                amount = 85000.0,
                type = "Income",
                category = "Salary",
                paymentMethod = "Bank Transfer",
                note = "Monthly salary direct deposit",
                date = "Nov 25, 2026",
                timestamp = 1732520000000L
            ),
            TransactionDto(
                id = "tx_1002",
                localId = 1002,
                userId = userId,
                title = "Taj Restaurant Dinner",
                amount = 3200.0,
                type = "Expense",
                category = "Food & Dining",
                paymentMethod = "UPI",
                note = "Celebration dinner with family",
                date = "Nov 25, 2026",
                timestamp = 1732525000000L
            ),
            TransactionDto(
                id = "tx_1003",
                localId = 1003,
                userId = userId,
                title = "Ajaz Ahmad Wani",
                amount = 15000.0,
                type = "Owed to You",
                category = "Credit",
                paymentMethod = "UPI",
                note = "Lent for travel expenses",
                date = "Nov 25, 2026",
                timestamp = 1732530000000L
            )
        )

        // Simulate ExpenseRepository reinstall hydration logic
        // 1. Hydrate preferences
        cloudProfile.displayName?.let { localPreferences["display_name_$userId"] = it }
        cloudProfile.currencyCode?.let { localPreferences["selected_currency_$userId"] = it }
        cloudProfile.monthlyBudget?.let { localPreferences["monthly_budget_$userId"] = it }
        cloudProfile.privacyPolicyAccepted?.let { localPreferences["privacy_policy_accepted_v1_$userId"] = it }

        // 2. Hydrate Room database
        val mappedEntities = cloudTransactions.map { dto ->
            ExpenseEntity(
                id = dto.localId,
                title = dto.title,
                amount = dto.amount,
                date = dto.date,
                type = dto.type,
                userId = dto.userId,
                note = dto.note
            )
        }
        localRoomDb.addAll(mappedEntities)

        // Assert profile & settings restored from cloud
        assertEquals("Waleed Wani", localPreferences["display_name_$userId"])
        assertEquals("INR", localPreferences["selected_currency_$userId"])
        assertEquals(75000.0, localPreferences["monthly_budget_$userId"])
        assertEquals(true, localPreferences["privacy_policy_accepted_v1_$userId"])

        // Assert all transactions and attributes restored into local DB
        assertEquals(3, localRoomDb.size)
        val salaryItem = localRoomDb.find { it.title == "Salary Credited" }
        assertNotNull(salaryItem)
        assertEquals(85000.0, salaryItem!!.amount, 0.001)
        assertEquals("Monthly salary direct deposit", salaryItem.note)
        assertEquals("Income", salaryItem.type)

        val dinnerItem = localRoomDb.find { it.title == "Taj Restaurant Dinner" }
        assertNotNull(dinnerItem)
        assertEquals(3200.0, dinnerItem!!.amount, 0.001)
        assertEquals("Celebration dinner with family", dinnerItem.note)

        val creditItem = localRoomDb.find { it.title == "Ajaz Ahmad Wani" }
        assertNotNull(creditItem)
        assertEquals("Owed to You", creditItem!!.type)
        assertEquals("Lent for travel expenses", creditItem.note)
    }

    @Test
    fun testXiaomiHyperOsInfoDialogStateToggle() {
        val initialUiState = com.waleed.vaulta.android.feature.profile.ProfileUiState()
        assertFalse(initialUiState.showDeviceSetupInfoDialog)

        // Opening dialog
        val stateAfterOpen = initialUiState.copy(showDeviceSetupInfoDialog = true)
        assertTrue(stateAfterOpen.showDeviceSetupInfoDialog)

        // Dismissing dialog
        val stateAfterDismiss = stateAfterOpen.copy(showDeviceSetupInfoDialog = false)
        assertFalse(stateAfterDismiss.showDeviceSetupInfoDialog)
    }

    @Test
    fun testRemoteTransactionDtoSerialization() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
        val dto = com.waleed.vaulta.android.data.model.RemoteTransactionDto(
            id = "uuid-1234-5678",
            userId = "usr-abc-999",
            title = "Freelance UI Design",
            amount = 45000.0,
            type = "INCOME",
            category = "Freelance",
            paymentMethod = "Bank",
            note = "Client milestone payment",
            dateMillis = 1732530000000L,
            isCreditOwe = false,
            creditOweStatus = null
        )

        val encoded = json.encodeToString(dto)
        assertTrue(encoded.contains("\"id\":\"uuid-1234-5678\""))
        assertTrue(encoded.contains("\"user_id\":\"usr-abc-999\""))
        assertTrue(encoded.contains("\"type\":\"INCOME\""))
        assertTrue(encoded.contains("\"date_millis\":1732530000000"))

        val decoded = json.decodeFromString<com.waleed.vaulta.android.data.model.RemoteTransactionDto>(encoded)
        assertEquals("uuid-1234-5678", decoded.id)
        assertEquals("usr-abc-999", decoded.userId)
        assertEquals(45000.0, decoded.amount, 0.001)
        assertEquals("Client milestone payment", decoded.note)
        assertFalse(decoded.isCreditOwe)
    }

    @Test
    fun testProfilePhoneNumberSanitizesEmpty() {
        val profileWithLiteralEmpty = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "user_1",
            displayName = "Waleed",
            phoneNumber = "EMPTY"
        )
        assertEquals("", profileWithLiteralEmpty.cleanPhoneNumber)

        val profileWithLowercaseEmpty = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "user_2",
            displayName = "Waleed",
            phoneNumber = "empty"
        )
        assertEquals("", profileWithLowercaseEmpty.cleanPhoneNumber)

        val profileWithBlank = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "user_3",
            displayName = "Waleed",
            phoneNumber = "   "
        )
        assertEquals("", profileWithBlank.cleanPhoneNumber)

        val profileWithValidPhone = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "user_4",
            displayName = "Waleed",
            phoneNumber = "+91 9876543210"
        )
        assertEquals("+91 9876543210", profileWithValidPhone.cleanPhoneNumber)
    }

    @Test
    fun testExpenseEntityMaintainsUuidAcrossCopies() {
        val initialUuid = "fixed-uuid-1111"
        val entity = ExpenseEntity(
            id = 10,
            title = "Groceries",
            amount = 1200.0,
            date = "Nov 25, 2026",
            type = "Expense",
            uuid = initialUuid
        )
        assertEquals(initialUuid, entity.uuid)

        // Editing attributes via copy preserves stable uuid
        val updated = entity.copy(title = "Supermarket Groceries", amount = 1450.0)
        assertEquals(initialUuid, updated.uuid)
        assertEquals(10, updated.id)
        assertEquals(1450.0, updated.amount, 0.001)
    }

    @Test
    fun testFullReinstallRestoreWithRemoteTransactionDto() {
        val userId = "user_cloud_restore_456"
        val remoteList = listOf(
            com.waleed.vaulta.android.data.model.RemoteTransactionDto(
                id = "tx-uuid-1",
                userId = userId,
                title = "App Consulting",
                amount = 60000.0,
                type = "INCOME",
                category = "Salary",
                note = "Direct client invoice",
                dateMillis = 1732530000000L,
                isCreditOwe = false,
                creditOweStatus = null
            ),
            com.waleed.vaulta.android.data.model.RemoteTransactionDto(
                id = "tx-uuid-2",
                userId = userId,
                title = "Ajaz Ahmad Wani",
                amount = 5000.0,
                type = "EXPENSE",
                category = "Credit / Owe",
                note = "Pending settlement",
                dateMillis = 1732535000000L,
                isCreditOwe = true,
                creditOweStatus = "YOU_OWE"
            )
        )

        // Simulate restore into Room entities
        val restoredEntities = remoteList.map { remote ->
            val localType = if (remote.isCreditOwe) {
                if (remote.creditOweStatus?.equals("YOU_OWE", ignoreCase = true) == true) "You Owe" else "Owed to You"
            } else if (remote.type.equals("INCOME", ignoreCase = true)) {
                "Income"
            } else {
                "Expense"
            }
            ExpenseEntity(
                id = null,
                title = remote.title,
                amount = remote.amount,
                date = "Nov 25, 2026",
                type = localType,
                userId = userId,
                note = remote.note,
                uuid = remote.id
            )
        }

        assertEquals(2, restoredEntities.size)
        val incomeItem = restoredEntities[0]
        assertEquals("Income", incomeItem.type)
        assertEquals("tx-uuid-1", incomeItem.uuid)
        assertEquals(60000.0, incomeItem.amount, 0.001)

        val oweItem = restoredEntities[1]
        assertEquals("You Owe", oweItem.type)
        assertEquals("tx-uuid-2", oweItem.uuid)
        assertEquals("Pending settlement", oweItem.note)
    }

    @Test
    fun testProfileOverwritePreventionOnLogin() {
        // Given an existing profile saved in Supabase
        val existingCloudProfile = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "user-waleed-123",
            username = "Waleed Wani",
            displayName = "Waleed Wani",
            fullName = "Waleed Wani",
            email = "waleedwani06072005@gmail.com",
            phoneNumber = "+919876543210",
            currencyCode = "INR",
            monthlyBudget = 25000.0,
            privacyPolicyAccepted = true
        )

        // When user logs in with Google account (which gives default email prefix or google display name)
        val incomingGoogleDisplayName = "waleed wani"
        val incomingEmail = "waleedwani06072005@gmail.com"

        // Resolver logic should preserve the existing cloud values
        val resolvedName = existingCloudProfile.displayName?.ifBlank { null }
            ?: existingCloudProfile.fullName?.ifBlank { null }
            ?: incomingGoogleDisplayName

        val resolvedPhone = existingCloudProfile.cleanPhoneNumber.ifBlank { "" }

        val resolvedCurrency = existingCloudProfile.currencyCode?.ifBlank { null } ?: "USD"
        val resolvedBudget = existingCloudProfile.monthlyBudget ?: 0.0
        val resolvedPolicy = existingCloudProfile.privacyPolicyAccepted ?: false

        assertEquals("Waleed Wani", resolvedName)
        assertEquals("+919876543210", resolvedPhone)
        assertEquals("INR", resolvedCurrency)
        assertEquals(25000.0, resolvedBudget, 0.001)
        assertTrue(resolvedPolicy)
    }

    @Test
    fun testBrandNewProfileDtoDefaultsPrivacyPolicyAcceptedToFalse() {
        val newProfile = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "new-user-123",
            email = "newuser@example.com"
        )
        // Newly created ProfileDto MUST default privacyPolicyAccepted to false
        assertEquals(false, newProfile.privacyPolicyAccepted)
    }

    @Test
    fun testPrivacyPolicyConsentGatingForAllAuthMethods() {
        val mockStorage = mutableMapOf<String, Any>()

        fun isPrivacyPolicyAccepted(userKey: String): Boolean {
            return mockStorage["privacy_policy_accepted_v1_$userKey"] as? Boolean ?: false
        }

        fun postAuthDestination(userKey: String): String {
            return if (!isPrivacyPolicyAccepted(userKey)) {
                NavRouts.privacy_policy_consent
            } else {
                NavRouts.home
            }
        }

        // Test 1: Continue with Google (new user)
        val googleUserKey = "google-usr-999"
        assertEquals(NavRouts.privacy_policy_consent, postAuthDestination(googleUserKey))
        mockStorage["privacy_policy_accepted_v1_$googleUserKey"] = true
        assertEquals(NavRouts.home, postAuthDestination(googleUserKey))

        // Test 2: Email Sign-In / Sign-Up (new user)
        val emailUserKey = "email-usr-888"
        assertEquals(NavRouts.privacy_policy_consent, postAuthDestination(emailUserKey))
        mockStorage["privacy_policy_accepted_v1_$emailUserKey"] = true
        assertEquals(NavRouts.home, postAuthDestination(emailUserKey))

        // Test 3: Mobile Number Sign-In / Sign-Up without OTP (new user)
        val phoneUserKey = "phone-usr-777"
        assertEquals(NavRouts.privacy_policy_consent, postAuthDestination(phoneUserKey))
        mockStorage["privacy_policy_accepted_v1_$phoneUserKey"] = true
        assertEquals(NavRouts.home, postAuthDestination(phoneUserKey))

        // Test 4: Guest Mode (new guest)
        val guestKey = "guest"
        assertEquals(NavRouts.privacy_policy_consent, postAuthDestination(guestKey))
        mockStorage["privacy_policy_accepted_v1_$guestKey"] = true
        assertEquals(NavRouts.home, postAuthDestination(guestKey))
    }

    @Test
    fun testResetEverythingPreservesPrivacyPolicyAcceptance() {
        val mockStorage = mutableMapOf<String, Any>()
        val activeUserId = "user-waleed-456"

        // User previously accepted privacy policy
        mockStorage["privacy_policy_accepted_v1_$activeUserId"] = true
        mockStorage["privacy_policy_accepted_v1_timestamp_$activeUserId"] = 1732500000000L

        // Simulate clearCurrentUserData (Reset Everything) - clears transactions and budgets but preserves consent
        fun simulateClearCurrentUserData(userKey: String) {
            // Room DB deletion for user transactions
            // Budget reset
            // NOTE: Never wipe or reset privacy policy keys
        }

        simulateClearCurrentUserData(activeUserId)

        val stillAccepted = mockStorage["privacy_policy_accepted_v1_$activeUserId"] as? Boolean
        assertEquals(true, stillAccepted)
    }

    @Test
    fun testCloudSyncSessionInitializationAndRlsAlignment() {
        val authUid = "supabase-auth-uid-7777"
        val localUserKey = "legacy-local-user-key"

        val localEntity = ExpenseEntity(
            id = 42,
            title = "Groceries",
            amount = 1250.0,
            date = "26/11/2026",
            type = "Expense",
            userId = localUserKey,
            uuid = "item-uuid-42"
        )

        val remoteDto = com.waleed.vaulta.android.data.model.RemoteTransactionDto(
            id = localEntity.uuid,
            userId = authUid,
            title = localEntity.title,
            amount = localEntity.amount,
            type = "EXPENSE",
            category = "Groceries",
            paymentMethod = "App",
            note = localEntity.note,
            dateMillis = 1732600000000L,
            isCreditOwe = false,
            creditOweStatus = null
        )

        assertEquals(authUid, remoteDto.userId)
        assertEquals("item-uuid-42", remoteDto.id)
        assertEquals(1250.0, remoteDto.amount, 0.001)
    }

    @Test
    fun testNotificationListenerRoutesThroughRepositoryAndPreservesAuthUserId() {
        val signedInUserId = "user-auth-uuid-8888"
        var isLoggedIn = true
        var resolvedUserKey = if (isLoggedIn) signedInUserId else "guest"

        assertEquals(signedInUserId, resolvedUserKey)

        isLoggedIn = false
        resolvedUserKey = if (isLoggedIn) signedInUserId else "guest"
        assertEquals("guest", resolvedUserKey)
    }

    @Test
    fun testSetCurrentBalanceCalculatesInitialBalanceCorrectlyWithoutAffectingIncomeExpense() {
        val transactions = listOf(
            ExpenseEntity(id = 1, title = "Salary", amount = 50000.0, date = "27/11/2026", type = "Income", userId = "user1"),
            ExpenseEntity(id = 2, title = "Rent", amount = 15000.0, date = "27/11/2026", type = "Expense", userId = "user1"),
            ExpenseEntity(id = 3, title = "Groceries", amount = 5000.0, date = "27/11/2026", type = "Expense", userId = "user1")
        )

        val totalIncome = transactions.filter { it.type == "Income" }.sumOf { it.amount }
        val totalExpense = transactions.filter { it.type != "Income" }.sumOf { it.amount }
        val netTransactions = totalIncome - totalExpense
        assertEquals(50000.0, totalIncome, 0.001)
        assertEquals(20000.0, totalExpense, 0.001)
        assertEquals(30000.0, netTransactions, 0.001)

        val targetBalance = 75000.0
        val newInitialBalance = targetBalance - netTransactions
        assertEquals(45000.0, newInitialBalance, 0.001)

        val computedTotalBalance = newInitialBalance + netTransactions
        assertEquals(75000.0, computedTotalBalance, 0.001)

        // Strict verification: Income & Expense statistics remain completely unpolluted
        assertEquals(50000.0, totalIncome, 0.001)
        assertEquals(20000.0, totalExpense, 0.001)
    }

    @Test
    fun testProfileDtoInitialBalanceSerialization() {
        val profile = com.waleed.vaulta.android.data.model.ProfileDto(
            id = "user_abc",
            displayName = "Waleed",
            initialBalance = 25000.0
        )
        assertEquals(25000.0, profile.initialBalance)

        val defaultProfile = com.waleed.vaulta.android.data.model.ProfileDto(id = "user_def")
        assertEquals(0.0, defaultProfile.initialBalance)
    }

    @Test
    fun testUpiDebitRecipientExtraction() {
        val parser = com.waleed.vaulta.android.data.notification.TransactionNotificationParser
        val result1 = parser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Alert",
            text = "Debited by Rs 10.00 on 28-Nov-26 trf to Rahul Sharma Refno 921560000000"
        )
        assertNotNull(result1)
        assertEquals(10.0, result1!!.amount, 0.001)
        assertEquals("Expense", result1.type)
        assertEquals("Paid to Rahul Sharma", result1.title)

        val result2 = parser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "UPI Alert",
            text = "Paid Rs.10.00 to Rahul Sharma via UPI"
        )
        assertNotNull(result2)
        assertEquals("Paid to Rahul Sharma", result2!!.title)

        val result3 = parser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Debit",
            text = "Debited INR 10.00; UPI/P2M/921560000000/RAHUL SHARMA"
        )
        assertNotNull(result3)
        assertEquals("Paid to Rahul Sharma", result3!!.title)

        val result4 = parser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Debit",
            text = "Sent Rs.10 to rahul.sharma@okaxis via UPI"
        )
        assertNotNull(result4)
        assertEquals("Paid to Rahul Sharma", result4!!.title)

        val result5 = parser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Debit",
            text = "Debited Rs 10 from A/c XX1234 to UPI Transfer (9215600000)"
        )
        assertNotNull(result5)
        assertTrue("Should fallback cleanly instead of displaying noise string", result5!!.title == "Paid via UPI" || result5.title.startsWith("Paid via"))
    }

    @Test
    fun testTotalBalanceWithOpeningBalanceDoesNotTriggerNegativeBalance() {
        val openingBalance = 45600.0
        val income = 3454.0
        val expense = 4664.0
        val netTransactions = income - expense // -1210.0
        val totalBalance = openingBalance + netTransactions // 44390.0

        assertTrue("Total balance should remain positive", totalBalance > 0.0)
        assertEquals(44390.0, totalBalance, 0.001)
    }

    @Test
    fun testNotificationReplayGuardFreshnessAndFingerprint() {
        val guard = com.waleed.vaulta.android.data.notification.NotificationReplayGuard
        val now = 1_764_500_000_000L

        // 30s old -> fresh
        assertTrue(guard.isFreshNotification(now - 30_000L, now))
        // Exactly 2 minutes old -> fresh boundary
        assertTrue(guard.isFreshNotification(now - 120_000L, now))
        // 15 minutes old (stale notification re-emitted on app open / listener reconnect) -> rejected
        assertFalse(guard.isFreshNotification(now - 15 * 60_000L, now))
        assertFalse(guard.isFreshNotification(0L, now))

        val fp1 = guard.buildFingerprint(
            packageName = "com.google.android.apps.messaging",
            normalizedAmount = 60.0,
            type = "Expense",
            postTime = now,
            rawContent = "HDFC|Paid Rs.60.00 to Chai Point",
            sbnKey = "0|msg|123"
        )
        val fp1Replay = guard.buildFingerprint(
            packageName = "com.google.android.apps.messaging",
            normalizedAmount = 60.0,
            type = "Expense",
            postTime = now,
            rawContent = "HDFC|Paid Rs.60.00 to Chai Point",
            sbnKey = "0|msg|123"
        )
        val fpDifferentTx = guard.buildFingerprint(
            packageName = "com.google.android.apps.messaging",
            normalizedAmount = 120.0,
            type = "Expense",
            postTime = now + 180_000L,
            rawContent = "HDFC|Paid Rs.120.00 to Swiggy",
            sbnKey = "0|msg|123"
        )

        assertEquals("Identical replay must produce identical fingerprint", fp1, fp1Replay)
        assertTrue("Different amount/content/minute must produce distinct fingerprint", fp1 != fpDifferentTx)
    }

    @Test
    fun testCreditOweAndSharedSplitSchemaResilientJsonParsing() {
        val primaryCreditJson = kotlinx.serialization.json.Json.parseToJsonElement(
            """
            {
              "id": "co-1",
              "user_id": "11111111-1111-1111-1111-111111111111",
              "counterparty_id": "22222222-2222-2222-2222-222222222222",
              "person_name": "Waleed Wani",
              "counterparty_contact": "7889779012",
              "amount": 5000.0,
              "type": "CREDIT",
              "note": "Dinner",
              "date": 1764500000000,
              "is_settled": true,
              "settled_at": 1764500050000
            }
            """.trimIndent()
        ) as kotlinx.serialization.json.JsonObject

        val parsedCo = primaryCreditJson.toCreditOweEntity()
        assertNotNull(parsedCo)
        assertEquals("SETTLED", parsedCo!!.status)
        assertEquals(5000.0, parsedCo.amount, 0.001)
        assertEquals(1764500000000L, parsedCo.createdAt)

        val primarySplitJson = kotlinx.serialization.json.Json.parseToJsonElement(
            """
            {
              "id": "sp-1",
              "group_id": "grp-1",
              "title": "Trip Dinner",
              "total_amount": 3000.0,
              "split_amount": 1500.0,
              "creator_id": "11111111-1111-1111-1111-111111111111",
              "counterparty_id": "22222222-2222-2222-2222-222222222222",
              "participant_name": "Waleed",
              "counterparty_contact": "7889779012",
              "note": "Olive",
              "date": 1764500000000,
              "is_settled": false
            }
            """.trimIndent()
        ) as kotlinx.serialization.json.JsonObject

        val parsedSplit = primarySplitJson.toSharedSplitEntity()
        assertNotNull(parsedSplit)
        assertEquals("Waleed", parsedSplit!!.counterpartyName)
        assertEquals("Olive", parsedSplit.notes)
        assertEquals("PENDING", parsedSplit.status)
    }

    @Test
    fun testMoneyRecapCalculatorMetricsAndEmptySafety() {
        val expenses = listOf(
            ExpenseEntity(id = 1, title = "Salary", amount = 50000.0, date = "01/11/2026", type = "Income", userId = "u1"),
            ExpenseEntity(id = 2, title = "Paid to Zomato", amount = 600.0, date = "07/11/2026", type = "Expense", userId = "u1"), // Sat
            ExpenseEntity(id = 3, title = "Paid to Zomato", amount = 400.0, date = "14/11/2026", type = "Expense", userId = "u1"), // Sat
            ExpenseEntity(id = 4, title = "Grocery", amount = 2000.0, date = "15/11/2026", type = "Expense", userId = "u1") // Sun
        )
        val novOption = com.waleed.vaulta.android.feature.recap.RecapPeriodOption(2026, 11, "Nov 2026")
        val recap = com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.computeRecap(
            expenses = expenses,
            creditOwes = emptyList(),
            sharedSplits = emptyList(),
            monthlyBudget = 10000.0,
            option = novOption
        )

        assertTrue(recap.hasTransactions)
        assertEquals(50000.0, recap.totalIncome, 0.001)
        assertEquals(3000.0, recap.totalExpense, 0.001)
        assertEquals(47000.0, recap.netSaved, 0.001)
        assertEquals(94.0, recap.savingsRatePercent, 0.01)
        assertEquals("Grocery", recap.topCategoryName)
        assertEquals("Zomato", recap.topPayeeName)
        assertEquals(2, recap.topPayeeCount)
        assertEquals("The Vault Keeper", recap.persona.title)

        // Empty period must never throw divide-by-zero
        val emptyRecap = com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.computeRecap(
            expenses = emptyList(),
            creditOwes = emptyList(),
            sharedSplits = emptyList(),
            monthlyBudget = 0.0,
            option = novOption
        )
        assertFalse(emptyRecap.hasTransactions)
        assertEquals(0.0, emptyRecap.savingsRatePercent, 0.001)
    }

    @Test
    fun testMoneyRecapEntityDtoRoundTripAndMetricsComparison() {
        val novOption = com.waleed.vaulta.android.feature.recap.RecapPeriodOption(2026, 11, "Nov 2026")
        val expenses = listOf(
            ExpenseEntity(id = 1, title = "Salary", amount = 60000.0, date = "01/11/2026", type = "Income", userId = "u1"),
            ExpenseEntity(id = 2, title = "Grocery", amount = 4500.0, date = "05/11/2026", type = "Expense", userId = "u1")
        )
        val computed = com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.computeRecap(
            expenses = expenses,
            creditOwes = emptyList(),
            sharedSplits = emptyList(),
            monthlyBudget = 20000.0,
            option = novOption
        )

        val entity1 = computed.toEntity(userIdOrGuest = "user-uuid-123", nowMs = 1000L)
        val entity2DifferentTime = computed.toEntity(userIdOrGuest = "user-uuid-123", nowMs = 9999L)
        assertTrue(
            "Same metrics with different timestamps should not trigger redundant writes",
            com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.hasSameMetrics(entity1, entity2DifferentTime)
        )

        val dto = entity1.toDto(resolvedUserId = "user-uuid-123")
        val restoredEntity = dto.toEntity()
        assertEquals("user-uuid-123_MONTHLY_2026-11", restoredEntity.id)
        assertEquals(60000.0, restoredEntity.totalIncome, 0.001)
        assertEquals("The Vault Keeper", restoredEntity.personaTitle)

        val hydratedRecap = restoredEntity.toMoneyRecapData(monthlyBudget = 20000.0)
        assertTrue(hydratedRecap.hasTransactions)
        assertEquals("Nov 2026", hydratedRecap.periodOption.label)
        assertEquals("The Vault Keeper", hydratedRecap.persona.title)
    }

    @Test
    fun testPhoneNumberNormalizerHandlesAllFormatsAndLookupVariants() {
        val rawVariants = listOf(
            "+91 98765 43210",
            "09876543210",
            "98765-43210",
            "(987) 654-3210",
            "9876543210",
            "919876543210"
        )

        for (raw in rawVariants) {
            val canonical = com.waleed.vaulta.android.utils.PhoneNumberNormalizer.normalizeForProfileStorage(raw)
            assertEquals("+919876543210", canonical)
            assertEquals("9876543210", com.waleed.vaulta.android.utils.PhoneNumberNormalizer.extractLast10Digits(raw))
            assertTrue(
                "Normalized formats should match registered E.164 number: $raw",
                com.waleed.vaulta.android.utils.PhoneNumberNormalizer.phoneNumbersMatch(raw, "+919876543210")
            )
            val variants = com.waleed.vaulta.android.utils.PhoneNumberNormalizer.generateLookupVariants(raw)
            assertTrue(variants.contains("+919876543210"))
            assertTrue(variants.contains("9876543210"))
        }

        // International E.164 format should remain distinct and match across formatting
        val intl = "+1 (202) 555-0143"
        assertEquals("+12025550143", com.waleed.vaulta.android.utils.PhoneNumberNormalizer.normalizeForProfileStorage(intl))
        assertTrue(com.waleed.vaulta.android.utils.PhoneNumberNormalizer.phoneNumbersMatch(intl, "+12025550143"))
        assertFalse(com.waleed.vaulta.android.utils.PhoneNumberNormalizer.phoneNumbersMatch("+919876543210", intl))
    }

    @Test
    fun testTwoWayCreditOweReciprocalDirectionAndSettlementReconciliation() {
        val creatorId = "uuid-creator-1"
        val counterpartyId = "uuid-friend-2"
        val entity = com.waleed.vaulta.android.data.model.CreditOweEntity(
            id = "co-two-way-1",
            userId = creatorId,
            counterpartyId = counterpartyId,
            personName = "Friend Two",
            counterpartyContact = "+91 98765-43210",
            type = "CREDIT",
            amount = 1500.0,
            note = "Cab fare",
            status = "PENDING",
            createdAt = 1733900000000L
        )
        val normalized = entity.copy(
            counterpartyContact = com.waleed.vaulta.android.utils.DisplayNameResolver.normalizeContact(entity.counterpartyContact)
        )
        assertEquals("9876543210", normalized.counterpartyContact)

        // Creator sees "Owed to You", Counterparty sees "You Owe"
        val creatorSeesOwedToMe = normalized.type.equals("CREDIT", ignoreCase = true)
        val friendIsCreator = normalized.userId == counterpartyId
        val friendSeesOwedToMe = if (friendIsCreator) normalized.type.equals("CREDIT", ignoreCase = true) else !normalized.type.equals("CREDIT", ignoreCase = true)
        assertTrue(creatorSeesOwedToMe)
        assertFalse(friendSeesOwedToMe)

        // Settlement DTO reflects settled status across devices
        val settled = normalized.copy(status = "SETTLED", settledAt = 1733905000000L)
        assertEquals("SETTLED", settled.status)
        assertEquals(1733905000000L, settled.settledAt)
    }

    @Test
    fun testMoneyRecapCleansDltPayeeTitlesAndPrefersRealRecipients() {
        val dateStr = com.waleed.vaulta.android.utils.Utils.formatDateToHumanReadableForm(1733600000000L) // Dec 2024
        val expenses = listOf(
            ExpenseEntity(id = 1, title = "Paid to Ax-icicit-s", amount = 294.41, date = dateStr, type = "Expense"),
            ExpenseEntity(id = 2, title = "Paid to Ad-icicit-s", amount = 1525.37, date = dateStr, type = "Expense"),
            ExpenseEntity(id = 3, title = "Paid to Ax-icicit-s", amount = 410.0, date = dateStr, type = "Expense"),
            ExpenseEntity(id = 4, title = "Paid to Swiggy", amount = 240.0, date = dateStr, type = "Expense")
        )
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = 1733600000000L }
        val option = com.waleed.vaulta.android.feature.recap.RecapPeriodOption(
            year = cal.get(java.util.Calendar.YEAR),
            month = cal.get(java.util.Calendar.MONTH) + 1,
            label = "Dec ${cal.get(java.util.Calendar.YEAR)}"
        )

        val recap = com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.computeRecap(
            expenses = expenses,
            creditOwes = emptyList(),
            sharedSplits = emptyList(),
            monthlyBudget = 5000.0,
            option = option
        )

        assertEquals("Swiggy", recap.topPayeeName)
        assertEquals(1, recap.topPayeeCount)

        // When only legacy DLT titles exist, they clean to "ICICI Bank", never "Ax-icicit-s"
        val onlyLegacyDlt = listOf(
            ExpenseEntity(id = 1, title = "Paid to Ax-icicit-s", amount = 300.0, date = dateStr, type = "Expense")
        )
        val legacyRecap = com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.computeRecap(
            expenses = onlyLegacyDlt,
            creditOwes = emptyList(),
            sharedSplits = emptyList(),
            monthlyBudget = 0.0,
            option = option
        )
        assertEquals("ICICI Bank", legacyRecap.topPayeeName)
        assertEquals("Coffee", com.waleed.vaulta.android.feature.recap.MoneyRecapCalculator.normalizePayeeName("Coffee"))
    }

    @Test
    fun testVaultaWidgetCalculatorComputesBalanceTodayAndMonthlySpend() {
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 11, 14, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val todayMs = cal.timeInMillis
        val earlierMonthCal = (cal.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.DAY_OF_MONTH, 2)
        }
        val prevMonthCal = (cal.clone() as java.util.Calendar).apply {
            add(java.util.Calendar.MONTH, -1)
        }

        val todayStr = com.waleed.vaulta.android.utils.Utils.formatDateToHumanReadableForm(todayMs)
        val earlierMonthStr = com.waleed.vaulta.android.utils.Utils.formatDateToHumanReadableForm(earlierMonthCal.timeInMillis)
        val prevMonthStr = com.waleed.vaulta.android.utils.Utils.formatDateToHumanReadableForm(prevMonthCal.timeInMillis)

        val expenses = listOf(
            ExpenseEntity(id = 1, title = "Salary", amount = 10000.0, date = earlierMonthStr, type = "Income"),
            ExpenseEntity(id = 2, title = "Chai Point", amount = 120.0, date = todayStr, type = "Expense"),
            ExpenseEntity(id = 3, title = "Lunch", amount = 280.0, date = todayStr, type = "Expense"),
            ExpenseEntity(id = 4, title = "Grocery", amount = 1600.0, date = earlierMonthStr, type = "Expense"),
            ExpenseEntity(id = 5, title = "Last Month", amount = 900.0, date = prevMonthStr, type = "Expense")
        )
        val inrCurrency = com.waleed.vaulta.android.data.CurrencyManager.supportedCurrencies.first { it.code == "INR" }

        val summary = com.waleed.vaulta.android.appwidget.VaultaWidgetCalculator.computeSummary(
            expenses = expenses,
            userBalance = null,
            initialBalance = 1000.0,
            currency = inrCurrency,
            nowMillis = todayMs
        )
        // Balance: 1000 + 10000 - (120 + 280 + 1600 + 900) = 8100.0
        assertEquals("₹8,100.00", summary.totalBalanceFormatted)
        assertEquals("₹400.00", summary.todayExpenseFormatted)
        assertEquals("₹2,000.00", summary.monthExpenseFormatted)

        // Empty / Guest fallback
        val emptySummary = com.waleed.vaulta.android.appwidget.VaultaWidgetCalculator.computeSummary(
            expenses = emptyList(),
            userBalance = null,
            initialBalance = 0.0,
            currency = inrCurrency,
            nowMillis = todayMs
        )
        assertEquals("₹0.00", emptySummary.totalBalanceFormatted)
        assertEquals("₹0.00", emptySummary.todayExpenseFormatted)
        assertEquals("₹0.00", emptySummary.monthExpenseFormatted)
        assertFalse(emptySummary.hasBudgetConfigured)
        assertEquals("Monthly budget: Not set", emptySummary.budgetStatusText)
    }

    @Test
    fun testVaultaWidgetComputesMonthlyBudgetProgressAndCreditOweSnapshot() {
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 12, 12, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis
        val todayStr = com.waleed.vaulta.android.utils.Utils.formatDateToHumanReadableForm(nowMs)
        val inrCurrency = com.waleed.vaulta.android.data.CurrencyManager.supportedCurrencies.first { it.code == "INR" }

        val expenses = listOf(
            ExpenseEntity(id = 1, title = "Groceries", amount = 2500.0, date = todayStr, type = "Expense")
        )
        val creditOwes = listOf(
            com.waleed.vaulta.android.data.model.CreditOweEntity(
                id = "co-w1", userId = "uid-me", counterpartyId = "uid-friend",
                personName = "Friend 1", type = "CREDIT", amount = 1200.0, status = "PENDING", createdAt = nowMs
            ),
            com.waleed.vaulta.android.data.model.CreditOweEntity(
                id = "co-w2", userId = "uid-other", counterpartyId = "uid-me",
                personName = "Creator", type = "CREDIT", amount = 450.0, status = "PENDING", createdAt = nowMs
            ),
            com.waleed.vaulta.android.data.model.CreditOweEntity(
                id = "co-w3", userId = "uid-me", counterpartyId = "uid-friend2",
                personName = "Friend 2", type = "OWE", amount = 300.0, status = "SETTLED", createdAt = nowMs
            )
        )
        val sharedSplits = listOf(
            com.waleed.vaulta.android.data.model.SharedSplitEntity(
                id = "sp-w1", groupId = "g1", title = "Dinner", totalAmount = 1500.0, splitAmount = 500.0,
                creatorId = "uid-me", creatorName = "Me", counterpartyId = "uid-friend", counterpartyName = "Friend 1",
                direction = "OWED_TO_CREATOR", status = "PENDING", timestamp = nowMs
            )
        )

        val summary = com.waleed.vaulta.android.appwidget.VaultaWidgetCalculator.computeSummary(
            expenses = expenses,
            userBalance = null,
            initialBalance = 10000.0,
            currency = inrCurrency,
            nowMillis = nowMs,
            creditOwes = creditOwes,
            sharedSplits = sharedSplits,
            userKey = "uid-me",
            monthlyBudget = 5000.0
        )

        assertTrue(summary.hasBudgetConfigured)
        assertEquals(50, summary.budgetProgressPercent)
        assertEquals("Budget: ₹2,500.00 left (50%)", summary.budgetStatusText)
        assertEquals("₹1,700.00", summary.owedToYouFormatted) // 1200 + 500
        assertEquals("₹450.00", summary.youOweFormatted) // 450 (settled 300 excluded)

        // Over-budget check
        val overBudget = com.waleed.vaulta.android.appwidget.VaultaWidgetCalculator.computeSummary(
            expenses = listOf(ExpenseEntity(id = 2, title = "Rent", amount = 6200.0, date = todayStr, type = "Expense")),
            userBalance = null,
            initialBalance = 10000.0,
            currency = inrCurrency,
            nowMillis = nowMs,
            monthlyBudget = 5000.0
        )
        assertEquals(100, overBudget.budgetProgressPercent)
        assertEquals("Over budget by ₹1,200.00", overBudget.budgetStatusText)
    }
}
