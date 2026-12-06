package com.waleed.vaulta.android.data.repository

import android.content.Context
import android.util.Log
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider
import com.waleed.vaulta.android.data.budget.BudgetManager
import com.waleed.vaulta.android.data.dao.ExpenseDao
import com.waleed.vaulta.android.data.dao.SharedSplitDao
import com.waleed.vaulta.android.data.dao.UserBalanceDao
import com.waleed.vaulta.android.data.model.CreditOweDto
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.ExpenseSummary
import com.waleed.vaulta.android.data.model.LegacyCreditOweDto
import com.waleed.vaulta.android.data.model.LegacySharedSplitDto
import com.waleed.vaulta.android.data.model.MoneyRecapDto
import com.waleed.vaulta.android.data.model.MoneyRecapEntity
import com.waleed.vaulta.android.data.model.ProfileDto
import com.waleed.vaulta.android.data.model.RemoteTransactionDto
import com.waleed.vaulta.android.data.model.SharedSplitDto
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.data.model.UserBalanceEntity
import com.waleed.vaulta.android.data.model.toCreditOweEntity
import com.waleed.vaulta.android.data.model.toDto
import com.waleed.vaulta.android.data.model.toEntity
import com.waleed.vaulta.android.data.model.toLegacyDto
import com.waleed.vaulta.android.data.model.toSharedSplitEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.waleed.vaulta.android.data.session.UserSessionManager
import com.waleed.vaulta.android.data.sync.CloudSyncWorker
import com.waleed.vaulta.android.utils.DisplayNameResolver
import com.waleed.vaulta.android.utils.Utils
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface ExpenseRepository {
    fun getAllExpenses(): Flow<List<ExpenseEntity>>
    fun getTopExpenses(): Flow<List<ExpenseEntity>>
    fun getTopIncomes(): Flow<List<ExpenseEntity>>
    fun getTopCreditOwe(): Flow<List<ExpenseEntity>>
    fun getAllExpenseByDate(type: String): Flow<List<ExpenseSummary>>
    fun getCreditOweExpenseByDate(): Flow<List<ExpenseSummary>>
    suspend fun insertExpense(expense: ExpenseEntity): Boolean
    suspend fun updateExpense(expense: ExpenseEntity): Boolean
    suspend fun deleteExpense(expense: ExpenseEntity): Boolean
    suspend fun syncUserTransactions()
    suspend fun syncAllCloudData(userId: String)
    suspend fun clearCurrentUserData()

    // User Balance Persistence
    fun observeUserBalance(userId: String): Flow<UserBalanceEntity?>
    suspend fun getUserBalance(userId: String): UserBalanceEntity?
    suspend fun recomputeAndPersistBalance(userId: String? = null)

    // Shared Splits & Universal Ledger
    fun getAllSharedSplits(): Flow<List<SharedSplitEntity>>
    suspend fun insertSharedSplit(split: SharedSplitEntity): Boolean
    suspend fun insertSharedSplits(splits: List<SharedSplitEntity>): Boolean
    suspend fun updateSharedSplit(split: SharedSplitEntity): Boolean
    suspend fun settleSharedSplit(id: String): Boolean
    suspend fun deleteSharedSplit(id: String): Boolean
    suspend fun syncSharedSplits()
    suspend fun lookupVaultaContact(query: String): com.waleed.vaulta.android.data.model.ContactLookupResult
    suspend fun searchVaultaUsers(query: String): List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult>
    suspend fun setIsSearchable(isSearchable: Boolean): Boolean

    // Dedicated Credit / Owe Ledger
    fun getAllCreditOwe(): Flow<List<com.waleed.vaulta.android.data.model.CreditOweEntity>>
    suspend fun getCreditOweById(id: String): com.waleed.vaulta.android.data.model.CreditOweEntity?
    fun getUnifiedTransactions(): Flow<List<ExpenseEntity>>
    suspend fun insertCreditOwe(entry: com.waleed.vaulta.android.data.model.CreditOweEntity): Boolean
    suspend fun updateCreditOwe(entry: com.waleed.vaulta.android.data.model.CreditOweEntity): Boolean
    suspend fun settleCreditOwe(id: String): Boolean
    suspend fun deleteCreditOwe(id: String): Boolean
    suspend fun syncCreditOwe()

    // Monthly & Yearly Money Recap Two-Tier Persistence
    fun getAllMoneyRecaps(): Flow<List<MoneyRecapEntity>>
    suspend fun upsertMoneyRecap(recap: MoneyRecapEntity): Boolean
    suspend fun syncMoneyRecaps()

    // Instant Realtime & Foreground Delta Sync
    suspend fun syncLedgerDelta() {}
    fun startRealtimeLedgerSync() {}
    fun stopRealtimeLedgerSync() {}
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ExpenseRepositoryImpl @Inject constructor(
    private val dao: ExpenseDao,
    private val sharedSplitDao: SharedSplitDao,
    private val userBalanceDao: UserBalanceDao,
    private val creditOweDao: com.waleed.vaulta.android.data.dao.CreditOweDao,
    private val moneyRecapDao: com.waleed.vaulta.android.data.dao.MoneyRecapDao,
    private val budgetManager: BudgetManager,
    private val sessionManager: UserSessionManager,
    private val supabaseAuthService: com.waleed.vaulta.android.data.auth.supabase.SupabaseAuthService,
    @ApplicationContext private val context: Context? = null
) : ExpenseRepository {

    private val creatorNameCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val resolvedProfileCache = java.util.concurrent.ConcurrentHashMap<String, ProfileDto>()
    private val repoWriteMutex = Mutex()
    private val ledgerDeltaMutex = Mutex()
    private val realtimeLifecycleMutex = Mutex()
    private val realtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var realtimeJob: Job? = null
    @Volatile
    private var deltaDebounceJob: Job? = null
    @Volatile
    private var activeRealtimeChannel: RealtimeChannel? = null
    @Volatile
    private var activeRealtimeUserId: String? = null
    private val recentInsertTimestamps = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val insertDedupWindowMs = 1500L

    private fun buildExpenseDedupKey(expense: ExpenseEntity, userId: String): String {
        return "exp|$userId|${expense.type}|${expense.title.trim()}|${expense.amount}|${expense.date}|${expense.note?.trim().orEmpty()}"
    }

    private fun buildCreditOweDedupKey(entry: com.waleed.vaulta.android.data.model.CreditOweEntity): String {
        return "co|${entry.userId}|${entry.type}|${entry.personName.trim()}|${entry.amount}|${entry.counterpartyContact.orEmpty()}|${entry.note.orEmpty()}"
    }

    private fun buildSplitDedupKey(splits: List<SharedSplitEntity>): String {
        val first = splits.firstOrNull() ?: return "sp|empty"
        val members = splits.joinToString(",") { "${it.counterpartyName.trim()}:${it.splitAmount}" }
        return "sp|${first.creatorId}|${first.title.trim()}|${first.totalAmount}|$members|${first.notes.orEmpty()}"
    }
    private val creatorPrefs by lazy {
        context?.getSharedPreferences("vaulta_creator_names", Context.MODE_PRIVATE)
    }

    private fun extractLast10Digits(phone: String?): String {
        return DisplayNameResolver.extractLast10Digits(phone)
    }

    private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    private fun isValidUuid(value: String?): Boolean {
        val trimmed = value?.trim() ?: return false
        return uuidRegex.matches(trimmed)
    }

    private fun isSchemaColumnMismatchError(e: Throwable): Boolean {
        val msg = (e.message ?: "").lowercase()
        return msg.contains("pgrst204") ||
            msg.contains("42703") ||
            msg.contains("could not find") ||
            msg.contains("column") && msg.contains("does not exist")
    }

    private fun normalizeContactForSync(raw: String?): String? {
        return DisplayNameResolver.normalizeContact(raw)
    }

    private fun cacheCreatorProfile(userId: String?, profile: ProfileDto) {
        val uid = userId?.trim()?.takeIf { it.isNotBlank() && it != "guest" } ?: return
        resolvedProfileCache[uid] = profile
        val resolved = DisplayNameResolver.resolveDisplayName(profile = profile)
        if (!DisplayNameResolver.isPlaceholderName(resolved)) {
            cacheCreatorDisplayName(uid, resolved)
        }
    }

    private fun cacheCreatorDisplayName(userId: String?, displayName: String?) {
        val uid = userId?.trim()?.takeIf { it.isNotBlank() && it != "guest" } ?: return
        val name = displayName?.trim()?.takeIf { !DisplayNameResolver.isPlaceholderName(it) } ?: return
        creatorNameCache[uid] = name
        try {
            creatorPrefs?.edit()?.putString("name_$uid", name)?.apply()
        } catch (_: Exception) {}
    }

    private fun getCachedCreatorName(userId: String?): String? {
        val uid = userId?.trim()?.takeIf { it.isNotBlank() && it != "guest" } ?: return null
        creatorNameCache[uid]?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }?.let { return it }
        val persisted = try {
            creatorPrefs?.getString("name_$uid", null)
        } catch (_: Exception) {
            null
        }
        if (!persisted.isNullOrBlank() && !DisplayNameResolver.isPlaceholderName(persisted)) {
            creatorNameCache[uid] = persisted
            return persisted
        }
        return null
    }

    private fun resolveCreditOweCounterpartyTitle(
        creatorId: String,
        fallbackPersonName: String,
        currentUserName: String,
        fallbackContact: String? = null
    ): String {
        val cachedProfile = resolvedProfileCache[creatorId.trim()]
        val cachedName = getCachedCreatorName(creatorId)
        val cleanRowName = fallbackPersonName.trim()
            .takeIf {
                !DisplayNameResolver.isPlaceholderName(it) &&
                    !it.equals(currentUserName.trim(), ignoreCase = true)
            }
            ?: cachedName
        return DisplayNameResolver.resolveDisplayName(
            profile = cachedProfile,
            fallbackName = cleanRowName,
            fallbackContact = fallbackContact
        )
    }

    private suspend fun ensureAuthenticatedSession(): String? {
        if (!SupabaseClientProvider.isConfigured()) return null
        val client = SupabaseClientProvider.client
        try {
            client.auth.awaitInitialization()
        } catch (e: Exception) {
            Log.e("VaultaCloudSync", "Failed awaiting Supabase auth initialization: ${e.message}", e)
        }

        var currentAuth = client.auth.currentUserOrNull()
        if (currentAuth == null && sessionManager.isLoggedIn()) {
            try {
                client.auth.refreshCurrentSession()
                currentAuth = client.auth.currentUserOrNull()
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Failed refreshing Supabase session: ${e.message}", e)
            }
        }
        return currentAuth?.id
    }

    override fun getAllExpenses(): Flow<List<ExpenseEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email ?: ""
            dao.getAllExpenseForUser(userKey, fallbackEmail)
        }
    }

    override fun getTopExpenses(): Flow<List<ExpenseEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email ?: ""
            dao.getTopExpensesForUser(userKey, fallbackEmail)
        }
    }

    override fun getTopIncomes(): Flow<List<ExpenseEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email ?: ""
            dao.getTopIncomesForUser(userKey, fallbackEmail)
        }
    }

    override fun getTopCreditOwe(): Flow<List<ExpenseEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email?.trim() ?: ""
            val userPhone = user?.phoneNumber?.trim() ?: ""
            val userPhoneLast10 = extractLast10Digits(userPhone)
            val currentUserName = user?.name ?: ""

            kotlinx.coroutines.flow.combine(
                creditOweDao.getCreditOweForUser(userKey, fallbackEmail, userPhoneLast10),
                sharedSplitDao.getSharedSplitsForUser(userKey, fallbackEmail, userPhoneLast10)
            ) { creditOwes, sharedSplits ->
                for (ss in sharedSplits) {
                    cacheCreatorDisplayName(ss.creatorId, ss.creatorName)
                }
                val list = mutableListOf<ExpenseEntity>()

                for (co in creditOwes) {
                    if (co.status.equals("PENDING", ignoreCase = true)) {
                        val isCreator = co.userId == userKey ||
                            (fallbackEmail.isNotBlank() && co.userId.equals(fallbackEmail, ignoreCase = true))
                        val isOwedToMe = if (isCreator) co.type.equals("CREDIT", ignoreCase = true) else !co.type.equals("CREDIT", ignoreCase = true)
                        val titleName = if (isCreator) {
                            val cleanEntered = co.personName.trim().takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                            cleanEntered ?: DisplayNameResolver.resolveDisplayName(
                                profile = co.counterpartyId?.let { resolvedProfileCache[it.trim()] },
                                fallbackName = co.personName,
                                fallbackContact = co.counterpartyContact
                            )
                        } else {
                            resolveCreditOweCounterpartyTitle(co.userId, co.personName, currentUserName)
                        }
                        list.add(
                            ExpenseEntity(
                                id = ("co_${co.id}".hashCode() and 0x7FFFFFFF),
                                title = titleName,
                                amount = if (co.amount.isNaN()) 0.0 else co.amount.coerceAtLeast(0.0),
                                date = Utils.formatDateToHumanReadableForm(co.createdAt),
                                type = if (isOwedToMe) "Owed to You" else "You Owe",
                                userId = userKey,
                                note = co.note ?: if (isOwedToMe) "Owed to you" else "You owe",
                                uuid = "co_${co.id}"
                            )
                        )
                    }
                }

                for (ss in sharedSplits) {
                    if (ss.status.equals("PENDING", ignoreCase = true)) {
                        val creatorLast10 = extractLast10Digits(ss.creatorContact)
                        val isCreator = ss.creatorId == userKey ||
                            (!ss.creatorContact.isNullOrBlank() && (
                                ss.creatorContact.equals(fallbackEmail, ignoreCase = true) ||
                                (userPhoneLast10.isNotBlank() && creatorLast10 == userPhoneLast10)
                            ))
                        val isOwedToMe = if (isCreator) ss.direction == "OWED_TO_CREATOR" else ss.direction != "OWED_TO_CREATOR"
                        val personName = if (isCreator) {
                            val cleanEntered = ss.counterpartyName.trim().takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                            cleanEntered ?: DisplayNameResolver.resolveDisplayName(
                                profile = ss.counterpartyId?.let { resolvedProfileCache[it.trim()] },
                                fallbackName = ss.counterpartyName,
                                fallbackContact = ss.counterpartyContact
                            )
                        } else {
                            DisplayNameResolver.resolveDisplayName(
                                profile = resolvedProfileCache[ss.creatorId.trim()],
                                fallbackName = ss.creatorName.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                                    ?: getCachedCreatorName(ss.creatorId),
                                fallbackContact = ss.creatorContact
                            )
                        }
                        list.add(
                            ExpenseEntity(
                                id = ("sp_${ss.id}".hashCode() and 0x7FFFFFFF),
                                title = personName,
                                amount = if (ss.splitAmount.isNaN()) 0.0 else ss.splitAmount.coerceAtLeast(0.0),
                                date = Utils.formatDateToHumanReadableForm(ss.timestamp),
                                type = if (isOwedToMe) "Owed to You" else "You Owe",
                                userId = userKey,
                                note = ss.title,
                                uuid = "sp_${ss.id}"
                            )
                        )
                    }
                }

                list.sortedByDescending { it.amount }
            }
        }
    }

    override fun getUnifiedTransactions(): Flow<List<ExpenseEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email?.trim() ?: ""
            val userPhone = user?.phoneNumber?.trim() ?: ""
            val userPhoneLast10 = extractLast10Digits(userPhone)
            val currentUserName = user?.name ?: ""

            kotlinx.coroutines.flow.combine(
                dao.getAllExpenseForUser(userKey, fallbackEmail),
                creditOweDao.getCreditOweForUser(userKey, fallbackEmail, userPhoneLast10),
                sharedSplitDao.getSharedSplitsForUser(userKey, fallbackEmail, userPhoneLast10)
            ) { expenses, creditOwes, sharedSplits ->
                for (ss in sharedSplits) {
                    cacheCreatorDisplayName(ss.creatorId, ss.creatorName)
                }
                val combined = mutableListOf<ExpenseEntity>()
                combined.addAll(expenses)

                for (co in creditOwes) {
                    val isCreator = co.userId == userKey ||
                        (fallbackEmail.isNotBlank() && co.userId.equals(fallbackEmail, ignoreCase = true))
                    val isOwedToMe = if (isCreator) co.type.equals("CREDIT", ignoreCase = true) else !co.type.equals("CREDIT", ignoreCase = true)
                    val isPending = co.status.equals("PENDING", ignoreCase = true)
                    val noteSuffix = if (isPending) "" else " [SETTLED]"
                    val titleName = if (isCreator) {
                        val cleanEntered = co.personName.trim().takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                        cleanEntered ?: DisplayNameResolver.resolveDisplayName(
                            profile = co.counterpartyId?.let { resolvedProfileCache[it.trim()] },
                            fallbackName = co.personName,
                            fallbackContact = co.counterpartyContact
                        )
                    } else {
                        resolveCreditOweCounterpartyTitle(co.userId, co.personName, currentUserName)
                    }
                    combined.add(
                        ExpenseEntity(
                            id = ("co_${co.id}".hashCode() and 0x7FFFFFFF),
                            title = titleName,
                            amount = if (co.amount.isNaN()) 0.0 else co.amount.coerceAtLeast(0.0),
                            date = Utils.formatDateToHumanReadableForm(co.createdAt),
                            type = if (isOwedToMe) "Owed to You" else "You Owe",
                            userId = userKey,
                            note = (co.note ?: if (isOwedToMe) "Owed to you" else "You owe") + noteSuffix,
                            uuid = "co_${co.id}"
                        )
                    )
                }

                for (ss in sharedSplits) {
                    val creatorLast10 = extractLast10Digits(ss.creatorContact)
                    val isCreator = ss.creatorId == userKey ||
                        (!ss.creatorContact.isNullOrBlank() && (
                            ss.creatorContact.equals(fallbackEmail, ignoreCase = true) ||
                            (userPhoneLast10.isNotBlank() && creatorLast10 == userPhoneLast10)
                        ))
                    val isOwedToMe = if (isCreator) ss.direction == "OWED_TO_CREATOR" else ss.direction != "OWED_TO_CREATOR"
                    val personName = if (isCreator) {
                        val cleanEntered = ss.counterpartyName.trim().takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                        cleanEntered ?: DisplayNameResolver.resolveDisplayName(
                            profile = ss.counterpartyId?.let { resolvedProfileCache[it.trim()] },
                            fallbackName = ss.counterpartyName,
                            fallbackContact = ss.counterpartyContact
                        )
                    } else {
                        DisplayNameResolver.resolveDisplayName(
                            profile = resolvedProfileCache[ss.creatorId.trim()],
                            fallbackName = ss.creatorName.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                                ?: getCachedCreatorName(ss.creatorId),
                            fallbackContact = ss.creatorContact
                        )
                    }
                    val isPending = ss.status.equals("PENDING", ignoreCase = true)
                    val noteSuffix = if (isPending) "" else " [SETTLED]"
                    combined.add(
                        ExpenseEntity(
                            id = ("sp_${ss.id}".hashCode() and 0x7FFFFFFF),
                            title = personName,
                            amount = if (ss.splitAmount.isNaN()) 0.0 else ss.splitAmount.coerceAtLeast(0.0),
                            date = Utils.formatDateToHumanReadableForm(ss.timestamp),
                            type = "Split",
                            userId = userKey,
                            note = ss.title + (if (isOwedToMe) " (owes you)" else " (you owe)") + noteSuffix,
                            uuid = "sp_${ss.id}"
                        )
                    )
                }

                combined.sortedByDescending { Utils.getMillisFromDate(it.date) }
            }
        }
    }

    override fun getAllExpenseByDate(type: String): Flow<List<ExpenseSummary>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email ?: ""
            dao.getAllExpenseByDateForUser(type, userKey, fallbackEmail)
        }
    }

    override fun getCreditOweExpenseByDate(): Flow<List<ExpenseSummary>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val fallbackEmail = user?.email?.trim() ?: ""
            val userPhone = user?.phoneNumber?.trim() ?: ""
            val userPhoneLast10 = extractLast10Digits(userPhone)

            kotlinx.coroutines.flow.combine(
                creditOweDao.getCreditOweForUser(userKey, fallbackEmail, userPhoneLast10),
                sharedSplitDao.getSharedSplitsForUser(userKey, fallbackEmail, userPhoneLast10)
            ) { creditOwes, sharedSplits ->
                val summaries = mutableListOf<ExpenseSummary>()

                for (co in creditOwes) {
                    if (co.status.equals("PENDING", ignoreCase = true)) {
                        val isCreator = co.userId == userKey ||
                            (fallbackEmail.isNotBlank() && co.userId.equals(fallbackEmail, ignoreCase = true))
                        val typeStr = if (isCreator) {
                            if (co.type.equals("CREDIT", ignoreCase = true)) "Owed to You" else "You Owe"
                        } else {
                            if (co.type.equals("CREDIT", ignoreCase = true)) "You Owe" else "Owed to You"
                        }
                        summaries.add(
                            ExpenseSummary(
                                type = typeStr,
                                date = Utils.formatDateToHumanReadableForm(co.createdAt),
                                total_amount = co.amount
                            )
                        )
                    }
                }

                for (ss in sharedSplits) {
                    if (ss.status.equals("PENDING", ignoreCase = true)) {
                        val creatorLast10 = extractLast10Digits(ss.creatorContact)
                        val isCreator = ss.creatorId == userKey ||
                            (!ss.creatorContact.isNullOrBlank() && (
                                ss.creatorContact.equals(fallbackEmail, ignoreCase = true) ||
                                (userPhoneLast10.isNotBlank() && creatorLast10 == userPhoneLast10)
                            ))
                        val typeStr = if (isCreator) {
                            if (ss.direction == "OWED_TO_CREATOR") "Owed to You" else "You Owe"
                        } else {
                            if (ss.direction == "OWED_TO_CREATOR") "You Owe" else "Owed to You"
                        }
                        summaries.add(
                            ExpenseSummary(
                                type = typeStr,
                                date = Utils.formatDateToHumanReadableForm(ss.timestamp),
                                total_amount = ss.splitAmount
                            )
                        )
                    }
                }

                summaries.groupBy { "${it.date}_${it.type}" }
                    .values
                    .map { group ->
                        val first = group.first()
                        ExpenseSummary(
                            type = first.type,
                            date = first.date,
                            total_amount = group.sumOf { it.total_amount }
                        )
                    }
            }
        }
    }

    override suspend fun insertExpense(expense: ExpenseEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val userKey = sessionManager.getCurrentUserKey()
                val stableUuid = if (expense.uuid.isNotBlank()) expense.uuid else UUID.randomUUID().toString()
                val resolvedUserId = if (expense.userId.isBlank() || expense.userId == "guest") {
                    if (userKey.isNotBlank() && userKey != "guest") userKey else expense.userId
                } else {
                    expense.userId
                }
                if (expense.uuid.isNotBlank() && dao.getExpenseByUuid(stableUuid) != null) {
                    return@withLock true
                }
                val now = System.currentTimeMillis()
                val dedupKey = buildExpenseDedupKey(expense, resolvedUserId)
                val lastInsertedAt = recentInsertTimestamps[dedupKey] ?: 0L
                if (now - lastInsertedAt < insertDedupWindowMs) {
                    Log.d("VaultaCloudSync", "Suppressed duplicate insertExpense within ${insertDedupWindowMs}ms")
                    return@withLock true
                }
                recentInsertTimestamps[dedupKey] = now

                val toSave = expense.copy(
                    userId = resolvedUserId,
                    uuid = stableUuid
                )
                dao.insertExpense(toSave)
                val updated = dao.getAllExpenseForUser(if (resolvedUserId.isNotBlank()) resolvedUserId else userKey).first()
                budgetManager.checkBudgetAndNotify(updated)
                recomputeAndPersistBalance(resolvedUserId)

                // Asynchronously sync to Supabase if authenticated (skip guest)
                pushTransactionToCloud(toSave)
                true
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Failed inserting expense locally: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun updateExpense(expense: ExpenseEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val userKey = sessionManager.getCurrentUserKey()
                val stableUuid = if (expense.uuid.isNotBlank()) expense.uuid else UUID.randomUUID().toString()
                val resolvedUserId = if (expense.userId.isBlank() || expense.userId == "guest") {
                    if (userKey.isNotBlank() && userKey != "guest") userKey else expense.userId
                } else {
                    expense.userId
                }
                val toSave = expense.copy(
                    userId = resolvedUserId,
                    uuid = stableUuid
                )
                dao.updateExpense(toSave)
                val updated = dao.getAllExpenseForUser(if (resolvedUserId.isNotBlank()) resolvedUserId else userKey).first()
                budgetManager.checkBudgetAndNotify(updated)
                recomputeAndPersistBalance(resolvedUserId)

                pushTransactionToCloud(toSave)
                true
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Failed updating expense locally: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun deleteExpense(expense: ExpenseEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val userKey = sessionManager.getCurrentUserKey()
                val resolvedUserId = if (expense.userId.isBlank() || expense.userId == "guest") {
                    if (userKey.isNotBlank() && userKey != "guest") userKey else expense.userId
                } else {
                    expense.userId
                }
                recentInsertTimestamps.remove(buildExpenseDedupKey(expense, resolvedUserId))
                recentInsertTimestamps.remove(buildExpenseDedupKey(expense, expense.userId))
                dao.deleteExpense(expense)

                if (SupabaseClientProvider.isConfigured() && userKey != "guest" && userKey.isNotBlank()) {
                    val authUid = ensureAuthenticatedSession()
                    if (!authUid.isNullOrBlank()) {
                        try {
                            val client = SupabaseClientProvider.client
                            val targetUuid = expense.uuid.ifBlank { null }
                            client.from("transactions").delete {
                                filter {
                                    eq("user_id", authUid)
                                    if (targetUuid != null) {
                                        eq("id", targetUuid)
                                    } else {
                                        eq("title", expense.title)
                                        eq("amount", expense.amount)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("VaultaCloudSync", "Notice during cloud transaction delete: ${e.message}", e)
                        }
                    }
                }

                val updated = dao.getAllExpenseForUser(userKey).first()
                budgetManager.checkBudgetAndNotify(updated)
                recomputeAndPersistBalance(userKey)
                true
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Failed deleting expense: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun syncUserTransactions() = withContext(Dispatchers.IO) {
        val userKey = sessionManager.getCurrentUserKey()
        syncAllCloudData(userKey)
    }

    /**
     * Complete Supabase cloud backup and reinstall restore for ALL user data:
     * - Profiles & preferences (display name, phone number, currency code, monthly budget, privacy policy)
     * - Transactions & Credit/Owe obligations (synced via RemoteTransactionDto)
     * - Offline-first: pushes unsynced local rows and restores missing remote rows into RoomDB
     */
    override suspend fun syncAllCloudData(userId: String) = withContext(Dispatchers.IO) {
        if (userId.isBlank() || userId == "guest") return@withContext
        val currentUser = sessionManager.currentUser.value
        val fallbackEmail = currentUser?.email ?: ""

        val authUid = ensureAuthenticatedSession()
        val effectiveUserId = authUid ?: userId

        // 1. Claim any guest transactions created prior to sign-in
        try {
            dao.claimGuestExpenses(userId)
            if (effectiveUserId != userId) {
                dao.claimGuestExpenses(effectiveUserId)
            }
        } catch (e: Exception) {
            Log.e("VaultaCloudSync", "Notice claiming guest expenses: ${e.message}", e)
        }

        // 2. Local legacy migration if email exists
        if (fallbackEmail.isNotBlank()) {
            try {
                dao.migrateLegacyUserRows(effectiveUserId, fallbackEmail)
                if (effectiveUserId != userId) {
                    dao.migrateLegacyUserRows(userId, fallbackEmail)
                }
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Notice migrating legacy rows: ${e.message}", e)
            }
        }

        // 3. Ensure any local rows missing a UUID get assigned a stable UUID
        val initialLocalList = dao.getExpensesListForUser(effectiveUserId, fallbackEmail)
        for (item in initialLocalList) {
            if (item.uuid.isBlank() && item.id != null) {
                val generatedUuid = UUID.randomUUID().toString()
                dao.updateExpenseUuid(item.id, generatedUuid)
            }
        }

        // 4. Supabase Cloud Sync & Restore (Authenticated Users Only)
        if (SupabaseClientProvider.isConfigured() && !authUid.isNullOrBlank()) {
            val client = SupabaseClientProvider.client

            // 4a. Reinstall Hydration: Restore Cloud Profile details & Settings
            try {
                val remoteProfile = client.from("profiles").select {
                    filter {
                        or {
                            eq("id", authUid)
                            if (userId != authUid) {
                                eq("id", userId)
                            }
                            if (fallbackEmail.isNotBlank()) {
                                eq("email", fallbackEmail)
                            }
                        }
                    }
                }.decodeSingleOrNull<ProfileDto>()

                if (remoteProfile != null) {
                    val restoredName = remoteProfile.displayName?.ifBlank { null }
                        ?: remoteProfile.fullName?.ifBlank { null }
                        ?: remoteProfile.username?.ifBlank { null }

                    // Map "EMPTY" or blank phone numbers to "" locally
                    val cleanPhone = remoteProfile.cleanPhoneNumber

                    if (!restoredName.isNullOrBlank()) {
                        sessionManager.updateUser(
                            name = restoredName,
                            email = remoteProfile.email ?: fallbackEmail,
                            phoneNumber = cleanPhone
                        )
                    } else if (cleanPhone.isNotBlank()) {
                        sessionManager.updateUser(
                            phoneNumber = cleanPhone
                        )
                    }

                    val restoredCurrency = remoteProfile.currencyCode?.ifBlank { null } ?: "INR"
                    CurrencyManager.setCurrencyByCode(restoredCurrency, effectiveUserId)

                    val restoredBudget = remoteProfile.monthlyBudget ?: 0.0
                    if (restoredBudget > 0.0) {
                        budgetManager.setMonthlyBudget(restoredBudget)
                    }

                    val restoredInitialBalance = remoteProfile.initialBalance ?: 0.0
                    if (restoredInitialBalance != 0.0 || sessionManager.getInitialBalance(effectiveUserId) == 0.0) {
                        sessionManager.setInitialBalance(restoredInitialBalance, effectiveUserId)
                    }

                    // Restore or initialize local UserBalanceEntity
                    val restoredCurrentBalance = remoteProfile.currentBalance ?: restoredInitialBalance
                    userBalanceDao.upsert(
                        UserBalanceEntity(
                            userId = effectiveUserId,
                            initialBalance = restoredInitialBalance,
                            currentBalance = restoredCurrentBalance,
                            updatedAt = System.currentTimeMillis()
                        )
                    )

                    if (remoteProfile.privacyPolicyAccepted == true) {
                        sessionManager.setPrivacyPolicyAccepted(true, effectiveUserId)
                    }
                }
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Notice restoring cloud profile: ${e.message}", e)
            }

            // 4b. Reinstall Hydration: Restore Cloud Transactions
            try {
                val remoteTransactions = client.from("transactions").select {
                    filter {
                        or {
                            eq("user_id", authUid)
                            if (userId != authUid) {
                                eq("user_id", userId)
                            }
                        }
                    }
                }.decodeList<RemoteTransactionDto>()

                val currentLocalList = dao.getExpensesListForUser(effectiveUserId, fallbackEmail)

                for (remote in remoteTransactions) {
                    val localType = if (remote.isCreditOwe) {
                        if (remote.creditOweStatus?.equals("YOU_OWE", ignoreCase = true) == true) {
                            "You Owe"
                        } else {
                            "Owed to You"
                        }
                    } else if (remote.type.equals("INCOME", ignoreCase = true)) {
                        "Income"
                    } else {
                        "Expense"
                    }

                    val formattedDate = Utils.formatDayMonthYear(remote.dateMillis)

                    // Find if matching record already exists locally by uuid
                    val localByUuid = dao.getExpenseByUuid(remote.id)
                    if (localByUuid != null) {
                        // Update in place if attributes changed
                        if (localByUuid.title != remote.title ||
                            Math.abs(localByUuid.amount - remote.amount) >= 0.001 ||
                            localByUuid.type != localType ||
                            localByUuid.note != remote.note) {
                            dao.updateExpense(
                                localByUuid.copy(
                                    title = remote.title,
                                    amount = remote.amount,
                                    type = localType,
                                    date = formattedDate,
                                    note = remote.note,
                                    userId = effectiveUserId
                                )
                            )
                        }
                    } else {
                        // Check if an existing row matches by title + amount + date without uuid
                        val matchWithoutUuid = currentLocalList.find { local ->
                            (local.uuid.isBlank() || local.uuid == remote.id) &&
                            local.title.equals(remote.title, ignoreCase = true) &&
                            Math.abs(local.amount - remote.amount) < 0.001 &&
                            (local.date == formattedDate || Math.abs(Utils.getMillisFromDate(local.date) - remote.dateMillis) < 86400000L)
                        }

                        if (matchWithoutUuid != null) {
                            dao.updateExpense(
                                matchWithoutUuid.copy(
                                    uuid = remote.id,
                                    type = localType,
                                    note = remote.note ?: matchWithoutUuid.note,
                                    userId = effectiveUserId
                                )
                            )
                        } else {
                            dao.insertExpense(
                                ExpenseEntity(
                                    id = null,
                                    title = remote.title,
                                    amount = remote.amount,
                                    date = formattedDate,
                                    type = localType,
                                    userId = effectiveUserId,
                                    note = remote.note,
                                    uuid = remote.id
                                )
                            )
                        }
                    }
                }

                // 4c. Push any unsynced local rows to Cloud
                val latestLocalList = dao.getExpensesListForUser(effectiveUserId, fallbackEmail)
                for (local in latestLocalList) {
                    val matchingRemote = remoteTransactions.find { remote ->
                        remote.id == local.uuid ||
                        (local.title.equals(remote.title, ignoreCase = true) &&
                         Math.abs(local.amount - remote.amount) < 0.001 &&
                         Math.abs(Utils.getMillisFromDate(local.date) - remote.dateMillis) < 86400000L)
                    }
                    val isMissingOrOutdated = matchingRemote == null ||
                        Math.abs(matchingRemote.amount - local.amount) >= 0.001 ||
                        matchingRemote.title != local.title ||
                        matchingRemote.note != local.note

                    if (isMissingOrOutdated) {
                        pushTransactionToCloud(local)
                    }
                }

                val finalLocalList = dao.getExpensesListForUser(effectiveUserId, fallbackEmail)
                budgetManager.checkBudgetAndNotify(finalLocalList)
                recomputeAndPersistBalance(effectiveUserId)

                // 4d. Reinstall Hydration & Sync: Shared Splits & Universal Ledger
                val latestUser = sessionManager.currentUser.value
                val latestEmail = latestUser?.email?.ifBlank { fallbackEmail } ?: fallbackEmail
                val latestPhone = latestUser?.phoneNumber ?: ""
                syncSharedSplitsInternal(effectiveUserId, authUid, latestEmail, latestPhone)

                // 4e. Reinstall Hydration & Sync: Dedicated Credit / Owe Ledger
                syncCreditOweInternal(effectiveUserId, authUid, latestEmail, latestPhone)

                // 4f. Reinstall Hydration & Sync: Monthly & Yearly Money Recaps
                syncMoneyRecapsInternal(effectiveUserId, authUid)

                // 4g. Ensure live Supabase Realtime subscription is active
                startRealtimeLedgerSync()
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Failed during Supabase pull/push sync: ${e.message}", e)
                context?.let { CloudSyncWorker.enqueue(it) }
            }
        }
    }

    override suspend fun syncLedgerDelta(): Unit = withContext(Dispatchers.IO) {
        if (!SupabaseClientProvider.isConfigured()) return@withContext
        val userKey = sessionManager.getCurrentUserKey()
        if (userKey.isBlank() || userKey == "guest") return@withContext
        val authUid = ensureAuthenticatedSession() ?: return@withContext

        ledgerDeltaMutex.withLock {
            try {
                val user = sessionManager.currentUser.value
                val email = user?.email ?: ""
                val phone = user?.phoneNumber ?: ""
                coroutineScope {
                    launch { syncSharedSplitsInternal(userKey, authUid, email, phone) }
                    launch { syncCreditOweInternal(userKey, authUid, email, phone) }
                }
                recomputeAndPersistBalance(userKey)
            } catch (e: Exception) {
                Log.w("VaultaRealtime", "Notice during syncLedgerDelta: ${e.message}")
            }
        }
    }

    private fun triggerDebouncedDeltaSync() {
        deltaDebounceJob?.cancel()
        deltaDebounceJob = realtimeScope.launch {
            delay(200L)
            syncLedgerDelta()
        }
    }

    override fun startRealtimeLedgerSync() {
        if (!SupabaseClientProvider.isConfigured()) return
        val userKey = sessionManager.getCurrentUserKey()
        if (userKey.isBlank() || userKey == "guest") return

        realtimeScope.launch {
            realtimeLifecycleMutex.withLock {
                val authUid = ensureAuthenticatedSession() ?: return@withLock
                if (activeRealtimeUserId == authUid && realtimeJob?.isActive == true) {
                    return@withLock
                }

                cleanupRealtimeChannelLocked()
                activeRealtimeUserId = authUid

                realtimeJob = realtimeScope.launch {
                    try {
                        val client = SupabaseClientProvider.client
                        val channel = client.realtime.channel("vaulta-ledger-$authUid")
                        activeRealtimeChannel = channel

                        val creditOweChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                            table = "credit_owe"
                        }
                        val sharedSplitChanges = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                            table = "shared_splits"
                        }

                        launch {
                            creditOweChanges.collect {
                                Log.d("VaultaRealtime", "Realtime change detected on public.credit_owe")
                                triggerDebouncedDeltaSync()
                            }
                        }
                        launch {
                            sharedSplitChanges.collect {
                                Log.d("VaultaRealtime", "Realtime change detected on public.shared_splits")
                                triggerDebouncedDeltaSync()
                            }
                        }

                        channel.subscribe(blockUntilSubscribed = true)
                        Log.d("VaultaRealtime", "Subscribed to Supabase Realtime for credit_owe & shared_splits (uid=$authUid)")
                    } catch (e: Exception) {
                        Log.w("VaultaRealtime", "Notice subscribing to Supabase Realtime: ${e.message}")
                        activeRealtimeUserId = null
                    }
                }
            }
        }
    }

    override fun stopRealtimeLedgerSync() {
        realtimeScope.launch {
            realtimeLifecycleMutex.withLock {
                cleanupRealtimeChannelLocked()
            }
        }
    }

    private suspend fun cleanupRealtimeChannelLocked() {
        deltaDebounceJob?.cancel()
        deltaDebounceJob = null
        realtimeJob?.cancel()
        realtimeJob = null
        val channelToRemove = activeRealtimeChannel
        activeRealtimeChannel = null
        activeRealtimeUserId = null
        if (channelToRemove != null) {
            try {
                SupabaseClientProvider.client.realtime.removeChannel(channelToRemove)
            } catch (e: Exception) {
                Log.w("VaultaRealtime", "Notice removing Realtime channel: ${e.message}")
            }
        }
    }

    private suspend fun pushTransactionToCloud(expense: ExpenseEntity) {
        if (!SupabaseClientProvider.isConfigured() || expense.userId == "guest" || expense.userId.isBlank()) {
            return
        }

        val authUid = ensureAuthenticatedSession()
        if (authUid.isNullOrBlank()) {
            Log.w("VaultaCloudSync", "No active Supabase auth session for pushTransactionToCloud (user=${expense.userId}), enqueuing WorkManager retry")
            context?.let { CloudSyncWorker.enqueue(it) }
            return
        }

        try {
            val client = SupabaseClientProvider.client
            val stableUuid = if (expense.uuid.isNotBlank()) expense.uuid else UUID.randomUUID().toString()
            if (expense.uuid.isBlank() && expense.id != null) {
                dao.updateExpenseUuid(expense.id, stableUuid)
            }

            val isCreditOwe = expense.type.equals("Owed to You", ignoreCase = true) ||
                              expense.type.equals("You Owe", ignoreCase = true) ||
                              expense.type.equals("Credit", ignoreCase = true) ||
                              expense.type.equals("Owe", ignoreCase = true)

            val creditOweStatus = if (isCreditOwe) {
                if (expense.type.equals("You Owe", ignoreCase = true) || expense.type.equals("Owe", ignoreCase = true)) {
                    "YOU_OWE"
                } else {
                    "OWED_TO_YOU"
                }
            } else {
                null
            }

            val normalizedType = if (expense.type.equals("Income", ignoreCase = true) ||
                                    expense.type.equals("Owed to You", ignoreCase = true) ||
                                    expense.type.equals("Credit", ignoreCase = true)) {
                "INCOME"
            } else {
                "EXPENSE"
            }

            val dateMillis = Utils.getMillisFromDate(expense.date)

            val remoteDto = RemoteTransactionDto(
                id = stableUuid,
                userId = authUid,
                title = expense.title,
                amount = expense.amount,
                type = normalizedType,
                category = if (isCreditOwe) "Credit / Owe" else expense.title.ifBlank { "General" },
                paymentMethod = "App",
                note = expense.note,
                dateMillis = dateMillis,
                isCreditOwe = isCreditOwe,
                creditOweStatus = creditOweStatus
            )

            client.from("transactions").upsert(remoteDto)
            Log.d("VaultaCloudSync", "Successfully pushed transaction $stableUuid to Supabase for auth user $authUid")
        } catch (e: Exception) {
            Log.e("VaultaCloudSync", "Failed pushing transaction ${expense.uuid} to Supabase: ${e.message}", e)
            context?.let { CloudSyncWorker.enqueue(it) }
        }
    }

    override suspend fun clearCurrentUserData(): Unit = withContext(Dispatchers.IO) {
        try {
            stopRealtimeLedgerSync()
            val userKey = sessionManager.getCurrentUserKey()
            dao.deleteExpensesForUser(userKey)
            sharedSplitDao.deleteSharedSplitsForUser(userKey)
            creditOweDao.deleteCreditOweForUser(userKey)
            moneyRecapDao.deleteMoneyRecapsForUser(userKey)
            userBalanceDao.deleteForUser(userKey)
            budgetManager.resetBudgetForUser(userKey)
            sessionManager.setInitialBalance(0.0, userKey)

            if (SupabaseClientProvider.isConfigured() && userKey != "guest" && userKey.isNotBlank()) {
                val authUid = ensureAuthenticatedSession()
                if (!authUid.isNullOrBlank()) {
                    try {
                        val client = SupabaseClientProvider.client
                        // 1. Delete all remote transactions for this user
                        client.from("transactions").delete {
                            filter {
                                eq("user_id", authUid)
                            }
                        }
                        // 2. Delete all remote money recaps for this user
                        try {
                            client.from("money_recaps").delete {
                                filter { eq("user_id", authUid) }
                            }
                        } catch (_: Exception) {}
                        // 3. Reset monthly_budget = 0.0, initial_balance = 0.0, current_balance = 0.0 in public.profiles
                        client.from("profiles").update(mapOf("monthly_budget" to 0.0, "initial_balance" to 0.0, "current_balance" to 0.0)) {
                            filter {
                                eq("id", authUid)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("VaultaCloudSync", "Notice during cloud reset: ${e.message}", e)
                    }
                }
            }

            budgetManager.checkBudgetAndNotify(emptyList())
            budgetManager.checkBalanceAndNotify(emptyList(), computedTotalBalance = 0.0)
        } catch (e: Exception) {
            Log.e("VaultaCloudSync", "Notice during clearCurrentUserData: ${e.message}", e)
        }
        Unit
    }

    // ==========================================
    // User Balance Persistence Implementation
    // ==========================================

    override fun observeUserBalance(userId: String): Flow<UserBalanceEntity?> {
        return userBalanceDao.observeBalance(userId)
    }

    override suspend fun getUserBalance(userId: String): UserBalanceEntity? {
        return userBalanceDao.getBalance(userId)
    }

    override suspend fun recomputeAndPersistBalance(userId: String?): Unit = withContext(Dispatchers.IO) {
        try {
            val userKey = userId?.ifBlank { null } ?: sessionManager.getCurrentUserKey()
            val initialBalance = sessionManager.getInitialBalance(userKey)

            val expenses = dao.getExpensesListForUser(userKey, "")
            var netTransactions = 0.0
            for (expense in expenses) {
                if (expense.type.equals("Income", ignoreCase = true)) {
                    netTransactions += expense.amount
                } else {
                    netTransactions -= expense.amount
                }
            }

            // 1. Credit / Owe cash balance impact
            val creditOweList = creditOweDao.getCreditOweCreatedByUser(userKey)
            var creditOweNet = 0.0
            for (item in creditOweList) {
                if (item.status.equals("PENDING", ignoreCase = true)) {
                    if (item.type.equals("CREDIT", ignoreCase = true)) {
                        creditOweNet -= item.amount // lent out: cash leaves
                    } else {
                        creditOweNet += item.amount // borrowed: cash arrives
                    }
                }
            }

            // 2. Split Bill cash balance impact
            val userSplits = sharedSplitDao.getSplitsCreatedByUser(userKey)
            val splitGroups = userSplits.groupBy { it.groupId ?: "${it.title}_${it.timestamp}" }
            var splitBillNet = 0.0
            for ((_, splitsInGroup) in splitGroups) {
                val totalBillPaid = splitsInGroup.firstOrNull()?.totalAmount ?: 0.0
                val settledReimbursed = splitsInGroup.filter { it.status.equals("SETTLED", ignoreCase = true) }.sumOf { it.splitAmount }
                splitBillNet += (-totalBillPaid + settledReimbursed)
            }

            val liveCurrentBalance = initialBalance + netTransactions + creditOweNet + splitBillNet
            val balanceEntity = UserBalanceEntity(
                userId = userKey,
                initialBalance = initialBalance,
                currentBalance = liveCurrentBalance,
                updatedAt = System.currentTimeMillis()
            )
            userBalanceDao.upsert(balanceEntity)

            // Trigger negative balance check with true totalBalance
            budgetManager.checkBalanceAndNotify(expenses, computedTotalBalance = liveCurrentBalance)

            // If userKey is authenticated, push updated balances to Supabase public.profiles
            if (SupabaseClientProvider.isConfigured() && userKey != "guest" && userKey.isNotBlank()) {
                val authUid = ensureAuthenticatedSession()
                if (!authUid.isNullOrBlank()) {
                    try {
                        SupabaseClientProvider.client.from("profiles").update(
                            mapOf(
                                "initial_balance" to initialBalance,
                                "current_balance" to liveCurrentBalance
                            )
                        ) {
                            filter {
                                eq("id", authUid)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("VaultaCloudSync", "Notice updating balance in cloud: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("VaultaCloudSync", "Error recomputing user balance: ${e.message}", e)
        }
    }

    // ==========================================
    // Shared Splits & Universal Ledger Implementation
    // ==========================================

    override fun getAllSharedSplits(): Flow<List<SharedSplitEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val email = user?.email?.trim() ?: ""
            val phoneLast10 = extractLast10Digits(user?.phoneNumber)
            sharedSplitDao.getSharedSplitsForUser(userKey, email, phoneLast10)
        }
    }

    override suspend fun insertSharedSplit(split: SharedSplitEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                if (sharedSplitDao.getSharedSplitById(split.id) != null) {
                    return@withLock true
                }
                val normalizedSplit = split.copy(
                    counterpartyContact = normalizeContactForSync(split.counterpartyContact) ?: split.counterpartyContact?.trim()?.ifBlank { null }
                )
                val now = System.currentTimeMillis()
                val dedupKey = buildSplitDedupKey(listOf(normalizedSplit))
                val lastInsertedAt = recentInsertTimestamps[dedupKey] ?: 0L
                if (now - lastInsertedAt < insertDedupWindowMs) {
                    Log.d("VaultaCloudSync", "Suppressed duplicate insertSharedSplit within ${insertDedupWindowMs}ms")
                    return@withLock true
                }
                recentInsertTimestamps[dedupKey] = now

                sharedSplitDao.insertSharedSplit(normalizedSplit)
                pushSharedSplitToCloud(normalizedSplit)
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Error inserting shared split: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun insertSharedSplits(splits: List<SharedSplitEntity>): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                if (splits.isEmpty()) return@withLock true
                val normalizedSplits = splits.map { s ->
                    s.copy(
                        counterpartyContact = normalizeContactForSync(s.counterpartyContact) ?: s.counterpartyContact?.trim()?.ifBlank { null }
                    )
                }
                val now = System.currentTimeMillis()
                val dedupKey = buildSplitDedupKey(normalizedSplits)
                val lastInsertedAt = recentInsertTimestamps[dedupKey] ?: 0L
                if (now - lastInsertedAt < insertDedupWindowMs) {
                    Log.d("VaultaCloudSync", "Suppressed duplicate insertSharedSplits within ${insertDedupWindowMs}ms")
                    return@withLock true
                }
                recentInsertTimestamps[dedupKey] = now

                sharedSplitDao.insertSharedSplits(normalizedSplits)
                for (split in normalizedSplits) {
                    pushSharedSplitToCloud(split)
                }
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Error inserting shared splits: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun updateSharedSplit(split: SharedSplitEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val normalizedSplit = split.copy(
                    counterpartyContact = normalizeContactForSync(split.counterpartyContact) ?: split.counterpartyContact?.trim()?.ifBlank { null }
                )
                sharedSplitDao.updateSharedSplit(normalizedSplit)
                pushSharedSplitToCloud(normalizedSplit)
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaCloudSync", "Error updating shared split: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun settleSharedSplit(id: String): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val existing = sharedSplitDao.getSharedSplitById(id)
                if (existing == null || existing.status.equals("SETTLED", ignoreCase = true)) {
                    return@withLock true
                }
                val now = System.currentTimeMillis()
                sharedSplitDao.updateStatus(id, "SETTLED")
                val split = sharedSplitDao.getSharedSplitById(id)
                if (SupabaseClientProvider.isConfigured()) {
                    val authUid = ensureAuthenticatedSession()
                    if (!authUid.isNullOrBlank()) {
                        try {
                            val payload = buildJsonObject {
                                put("is_settled", true)
                                put("settled_at", now)
                            }
                            SupabaseClientProvider.client.from("shared_splits").update(payload) {
                                filter {
                                    eq("id", id)
                                }
                            }
                        } catch (e: Exception) {
                            if (isSchemaColumnMismatchError(e)) {
                                try {
                                    val legacyPayload = buildJsonObject {
                                        put("status", "SETTLED")
                                    }
                                    SupabaseClientProvider.client.from("shared_splits").update(legacyPayload) {
                                        filter { eq("id", id) }
                                    }
                                } catch (le: Exception) {
                                    Log.e("VaultaSync", "Failed legacy shared_splits settle update for $id: ${le.message}", le)
                                }
                            } else {
                                Log.e("VaultaSync", "Error updating settled status on shared_splits $id, falling back to upsert: ${e.message}", e)
                                if (split != null) {
                                    pushSharedSplitToCloud(split)
                                }
                            }
                        }
                    }
                }
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaSync", "Error settling shared split $id: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun deleteSharedSplit(id: String): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                sharedSplitDao.deleteSharedSplitById(id)
                if (SupabaseClientProvider.isConfigured()) {
                    val authUid = ensureAuthenticatedSession()
                    if (!authUid.isNullOrBlank()) {
                        try {
                            SupabaseClientProvider.client.from("shared_splits").delete {
                                filter {
                                    eq("id", id)
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("VaultaSync", "Failed deleting remote shared split $id: ${e.message}", e)
                        }
                    }
                }
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaSync", "Error deleting shared split $id: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun syncSharedSplits(): Unit = withContext(Dispatchers.IO) {
        val user = sessionManager.currentUser.first()
        val userKey = sessionManager.getCurrentUserKey()
        val authUid = ensureAuthenticatedSession()
        if (!authUid.isNullOrBlank()) {
            syncSharedSplitsInternal(userKey, authUid, user?.email ?: "", user?.phoneNumber ?: "")
        }
    }

    private suspend fun syncSharedSplitsInternal(
        userKey: String,
        authUid: String,
        email: String,
        phone: String
    ) {
        if (!SupabaseClientProvider.isConfigured() || authUid.isBlank()) return
        try {
            val client = SupabaseClientProvider.client
            val digits = DisplayNameResolver.extractDigits(phone)
            val last10 = DisplayNameResolver.extractLast10Digits(phone)
            val normalizedPhone = DisplayNameResolver.normalizeContact(phone)
            val cleanEmail = email.trim().lowercase()

            // 1. Fetch remote splits involving this user (as creator, counterparty, or contact match)
            val remoteJsonRows = client.from("shared_splits").select {
                filter {
                    or {
                        eq("creator_id", authUid)
                        if (userKey != authUid && isValidUuid(userKey)) {
                            eq("creator_id", userKey)
                        }
                        eq("counterparty_id", authUid)
                        if (cleanEmail.isNotBlank()) {
                            ilike("counterparty_contact", cleanEmail)
                        }
                        if (phone.isNotBlank()) {
                            eq("counterparty_contact", phone.trim())
                        }
                        if (!normalizedPhone.isNullOrBlank()) {
                            eq("counterparty_contact", normalizedPhone)
                        }
                        if (digits.isNotBlank()) {
                            eq("counterparty_contact", digits)
                        }
                        if (last10.length == 10) {
                            eq("counterparty_contact", last10)
                            eq("counterparty_contact", "+91$last10")
                            eq("counterparty_contact", "+91 $last10")
                            eq("counterparty_contact", "0$last10")
                            ilike("counterparty_contact", "%$last10")
                        }
                    }
                }
            }.decodeList<JsonObject>()

            val parsedRemote = remoteJsonRows.mapNotNull { it.toSharedSplitEntity() }

            // Resolve creator & counterparty profiles via SECURITY DEFINER RPC get_vaulta_user_names(user_ids)
            val foreignIds = (parsedRemote.map { it.creatorId.trim() } +
                parsedRemote.mapNotNull { it.counterpartyId?.trim() })
                .filter { it.isNotBlank() && it != authUid && it != userKey }
                .distinct()
            val resolvedProfiles = if (foreignIds.isNotEmpty()) {
                supabaseAuthService.fetchUserProfilesByIds(foreignIds)
            } else emptyMap()
            for ((uid, profile) in resolvedProfiles) {
                cacheCreatorProfile(uid, profile)
            }

            val remoteSplits = parsedRemote.map { split ->
                val creatorProfile = resolvedProfiles[split.creatorId.trim()] ?: resolvedProfileCache[split.creatorId.trim()]
                val resolvedCreator = DisplayNameResolver.resolveDisplayName(
                    profile = creatorProfile,
                    fallbackName = split.creatorName.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                        ?: getCachedCreatorName(split.creatorId),
                    fallbackContact = split.creatorContact
                )
                cacheCreatorDisplayName(split.creatorId, resolvedCreator)
                val cpProfile = split.counterpartyId?.trim()?.let { resolvedProfiles[it] ?: resolvedProfileCache[it] }
                val resolvedCounterparty = if (DisplayNameResolver.isPlaceholderName(split.counterpartyName)) {
                    DisplayNameResolver.resolveDisplayName(
                        profile = cpProfile,
                        fallbackName = split.counterpartyName,
                        fallbackContact = split.counterpartyContact
                    )
                } else split.counterpartyName
                split.copy(
                    creatorName = resolvedCreator,
                    counterpartyName = resolvedCounterparty
                )
            }

            for (remote in remoteSplits) {
                // Auto-backfill counterparty_id if contact matches current user's normalized email or phone
                val phoneMatches = DisplayNameResolver.contactsMatch(remote.counterpartyContact, phone) ||
                    DisplayNameResolver.contactsMatch(remote.counterpartyContact, normalizedPhone)
                val emailMatches = cleanEmail.isNotBlank() && DisplayNameResolver.contactsMatch(remote.counterpartyContact, cleanEmail)
                val shouldClaimCounterparty = remote.counterpartyId.isNullOrBlank() && (phoneMatches || emailMatches)

                val effectiveCounterpartyId = if (shouldClaimCounterparty) authUid else remote.counterpartyId

                val entity = remote.copy(counterpartyId = effectiveCounterpartyId)
                sharedSplitDao.insertSharedSplit(entity)

                if (shouldClaimCounterparty) {
                    try {
                        val claimPayload = buildJsonObject {
                            put("counterparty_id", authUid)
                        }
                        client.from("shared_splits").update(claimPayload) {
                            filter {
                                eq("id", remote.id)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("VaultaSync", "Failed claiming counterparty_id on shared_splits ${remote.id}: ${e.message}", e)
                    }
                }
            }

            // 2. Pending-sync retry: push any local splits missing remotely, needing link, or locally settled
            val localCreated = (sharedSplitDao.getSplitsCreatedByUser(userKey) +
                (if (authUid != userKey) sharedSplitDao.getSplitsCreatedByUser(authUid) else emptyList()))
                .distinctBy { it.id }

            for (local in localCreated) {
                val remoteMatch = remoteSplits.firstOrNull { it.id == local.id }
                val needsLink = remoteMatch != null &&
                    remoteMatch.counterpartyId.isNullOrBlank() &&
                    !local.counterpartyContact.isNullOrBlank()
                val needsSettlementPush = remoteMatch != null &&
                    local.status.equals("SETTLED", ignoreCase = true) &&
                    !remoteMatch.status.equals("SETTLED", ignoreCase = true)
                if (remoteMatch == null || needsLink || needsSettlementPush) {
                    pushSharedSplitToCloud(local)
                }
            }
        } catch (e: Exception) {
            Log.e("VaultaSync", "Failed syncing shared_splits: ${e.message}", e)
        }
    }

    override suspend fun lookupVaultaContact(query: String): com.waleed.vaulta.android.data.model.ContactLookupResult {
        return supabaseAuthService.lookupVaultaContact(query)
    }

    override suspend fun searchVaultaUsers(query: String): List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult> {
        return supabaseAuthService.searchVaultaUsers(query)
    }

    override suspend fun setIsSearchable(isSearchable: Boolean): Boolean {
        return supabaseAuthService.setIsSearchable(isSearchable)
    }

    private suspend fun pushSharedSplitToCloud(split: SharedSplitEntity) {
        if (!SupabaseClientProvider.isConfigured()) return
        val authUid = ensureAuthenticatedSession()
        if (authUid.isNullOrBlank()) {
            Log.e("VaultaSync", "Cannot push shared_split ${split.id}: no active authenticated Supabase session")
            return
        }
        try {
            var counterpartyId = split.counterpartyId?.trim()?.takeIf { isValidUuid(it) }
            val normalizedContact = normalizeContactForSync(split.counterpartyContact)
            val contactToLookup = split.counterpartyContact?.trim()
            if (counterpartyId == null && !contactToLookup.isNullOrBlank()) {
                val lookup = lookupVaultaContact(contactToLookup)
                if (lookup.found && isValidUuid(lookup.userId)) {
                    counterpartyId = lookup.userId?.trim()
                    val updatedEntity = split.copy(
                        counterpartyId = counterpartyId,
                        counterpartyContact = normalizedContact ?: contactToLookup
                    )
                    sharedSplitDao.updateSharedSplit(updatedEntity)
                }
            }

            val resolvedCreatorId = if (isValidUuid(split.creatorId)) split.creatorId.trim() else authUid
            val currentSessionUser = sessionManager.currentUser.value
            val resolvedCreatorName = DisplayNameResolver.resolveDisplayName(
                profile = resolvedProfileCache[resolvedCreatorId],
                fallbackName = split.creatorName.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
                    ?: currentSessionUser?.name?.takeIf { !DisplayNameResolver.isPlaceholderName(it) },
                fallbackContact = currentSessionUser?.email?.ifBlank { currentSessionUser.phoneNumber }
            )

            val preparedSplit = split.copy(
                creatorId = resolvedCreatorId,
                creatorName = resolvedCreatorName,
                counterpartyId = counterpartyId,
                counterpartyContact = normalizedContact ?: split.counterpartyContact?.trim()?.ifBlank { null }
            )

            val client = SupabaseClientProvider.client
            val primaryDto = preparedSplit.toDto(resolvedCreatorId = resolvedCreatorId)
            var pushed = false
            for (attempt in 1..2) {
                try {
                    client.from("shared_splits").upsert(primaryDto) {
                        onConflict = "id"
                    }
                    Log.d("VaultaSync", "Successfully pushed shared_split ${split.id} to Supabase (primary schema, attempt=$attempt)")
                    pushed = true
                    break
                } catch (primaryErr: Exception) {
                    if (isSchemaColumnMismatchError(primaryErr)) {
                        Log.w("VaultaSync", "Primary shared_splits upsert schema mismatch (${primaryErr.message}), retrying legacy schema")
                        val legacyDto = preparedSplit.toLegacyDto(
                            resolvedCreatorId = resolvedCreatorId,
                            resolvedCreatorName = resolvedCreatorName
                        )
                        client.from("shared_splits").upsert(legacyDto) {
                            onConflict = "id"
                        }
                        Log.d("VaultaSync", "Successfully pushed shared_split ${split.id} to Supabase (legacy schema)")
                        pushed = true
                        break
                    } else if (attempt == 1) {
                        Log.w("VaultaSync", "Transient error pushing shared_split ${split.id}, retrying immediately: ${primaryErr.message}")
                        delay(500L)
                    } else {
                        Log.e("VaultaSync", "Failed pushing shared_split ${split.id} to Supabase: ${primaryErr.message}", primaryErr)
                    }
                }
            }
            if (!pushed) {
                context?.let { CloudSyncWorker.enqueue(it) }
            }
        } catch (e: Exception) {
            Log.e("VaultaSync", "Error in pushSharedSplitToCloud ${split.id}: ${e.message}", e)
            context?.let { CloudSyncWorker.enqueue(it) }
        }
    }

    // ==========================================
    // Dedicated Credit / Owe Ledger Implementation
    // ==========================================

    override fun getAllCreditOwe(): Flow<List<com.waleed.vaulta.android.data.model.CreditOweEntity>> {
        return sessionManager.currentUser.flatMapLatest { user ->
            val userKey = sessionManager.getCurrentUserKey()
            val email = user?.email?.trim() ?: ""
            val phoneLast10 = extractLast10Digits(user?.phoneNumber)
            creditOweDao.getCreditOweForUser(userKey, email, phoneLast10)
        }
    }

    override suspend fun getCreditOweById(id: String): com.waleed.vaulta.android.data.model.CreditOweEntity? = withContext(Dispatchers.IO) {
        creditOweDao.getCreditOweById(id)
    }

    override suspend fun insertCreditOwe(entry: com.waleed.vaulta.android.data.model.CreditOweEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                if (creditOweDao.getCreditOweById(entry.id) != null) {
                    return@withLock true
                }
                val normalizedEntry = entry.copy(
                    counterpartyContact = normalizeContactForSync(entry.counterpartyContact) ?: entry.counterpartyContact?.trim()?.ifBlank { null }
                )
                val now = System.currentTimeMillis()
                val dedupKey = buildCreditOweDedupKey(normalizedEntry)
                val lastInsertedAt = recentInsertTimestamps[dedupKey] ?: 0L
                if (now - lastInsertedAt < insertDedupWindowMs) {
                    Log.d("VaultaSync", "Suppressed duplicate insertCreditOwe within ${insertDedupWindowMs}ms")
                    return@withLock true
                }
                recentInsertTimestamps[dedupKey] = now

                creditOweDao.insertCreditOwe(normalizedEntry)
                pushCreditOweToCloud(normalizedEntry)
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaSync", "Error inserting credit_owe: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun updateCreditOwe(entry: com.waleed.vaulta.android.data.model.CreditOweEntity): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val normalizedEntry = entry.copy(
                    counterpartyContact = normalizeContactForSync(entry.counterpartyContact) ?: entry.counterpartyContact?.trim()?.ifBlank { null }
                )
                creditOweDao.updateCreditOwe(normalizedEntry)
                pushCreditOweToCloud(normalizedEntry)
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaSync", "Error updating credit_owe: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun settleCreditOwe(id: String): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val existing = creditOweDao.getCreditOweById(id)
                if (existing == null || existing.status.equals("SETTLED", ignoreCase = true)) {
                    return@withLock true
                }
                val now = System.currentTimeMillis()
                creditOweDao.updateStatus(id, "SETTLED", now)
                val entry = creditOweDao.getCreditOweById(id)
                if (SupabaseClientProvider.isConfigured()) {
                    val authUid = ensureAuthenticatedSession()
                    if (!authUid.isNullOrBlank()) {
                        val client = SupabaseClientProvider.client
                        try {
                            val payload = buildJsonObject {
                                put("is_settled", true)
                                put("settled_at", now)
                            }
                            client.from("credit_owe").update(payload) {
                                filter {
                                    eq("id", id)
                                }
                            }
                        } catch (e: Exception) {
                            if (isSchemaColumnMismatchError(e)) {
                                try {
                                    val legacyPayload = buildJsonObject {
                                        put("status", "SETTLED")
                                        put("settled_at", now)
                                    }
                                    client.from("credit_owe").update(legacyPayload) {
                                        filter { eq("id", id) }
                                    }
                                } catch (le: Exception) {
                                    Log.e("VaultaSync", "Failed legacy credit_owe settle update $id: ${le.message}", le)
                                }
                            } else {
                                Log.e("VaultaSync", "Error updating settled status on credit_owe $id, falling back to upsert: ${e.message}", e)
                                if (entry != null) {
                                    pushCreditOweToCloud(entry)
                                }
                            }
                        }
                    }
                }
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaSync", "Error settling credit_owe $id: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun deleteCreditOwe(id: String): Boolean = withContext(Dispatchers.IO) {
        repoWriteMutex.withLock {
            try {
                val existing = creditOweDao.getCreditOweById(id)
                if (existing != null) {
                    recentInsertTimestamps.remove(buildCreditOweDedupKey(existing))
                }
                creditOweDao.deleteCreditOweById(id)
                if (SupabaseClientProvider.isConfigured()) {
                    val authUid = ensureAuthenticatedSession()
                    if (!authUid.isNullOrBlank()) {
                        try {
                            val client = SupabaseClientProvider.client
                            client.from("credit_owe").delete {
                                filter {
                                    eq("id", id)
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("VaultaSync", "Failed deleting remote credit_owe $id: ${e.message}", e)
                        }
                    }
                }
                recomputeAndPersistBalance()
                true
            } catch (e: Exception) {
                Log.e("VaultaSync", "Error deleting credit_owe $id: ${e.message}", e)
                false
            }
        }
    }

    override suspend fun syncCreditOwe(): Unit = withContext(Dispatchers.IO) {
        val user = sessionManager.currentUser.first()
        val userKey = sessionManager.getCurrentUserKey()
        val authUid = ensureAuthenticatedSession()
        if (!authUid.isNullOrBlank()) {
            syncCreditOweInternal(userKey, authUid, user?.email ?: "", user?.phoneNumber ?: "")
        }
    }

    private suspend fun syncCreditOweInternal(
        userKey: String,
        authUid: String,
        email: String,
        phone: String
    ) {
        if (!SupabaseClientProvider.isConfigured() || authUid.isBlank()) return
        try {
            val client = SupabaseClientProvider.client
            val digits = DisplayNameResolver.extractDigits(phone)
            val last10 = DisplayNameResolver.extractLast10Digits(phone)
            val normalizedPhone = DisplayNameResolver.normalizeContact(phone)
            val cleanEmail = email.trim().lowercase()

            val remoteJsonRows = client.from("credit_owe").select {
                filter {
                    or {
                        eq("user_id", authUid)
                        if (userKey != authUid && isValidUuid(userKey)) {
                            eq("user_id", userKey)
                        }
                        eq("counterparty_id", authUid)
                        if (cleanEmail.isNotBlank()) {
                            ilike("counterparty_contact", cleanEmail)
                        }
                        if (phone.isNotBlank()) {
                            eq("counterparty_contact", phone.trim())
                        }
                        if (!normalizedPhone.isNullOrBlank()) {
                            eq("counterparty_contact", normalizedPhone)
                        }
                        if (digits.isNotBlank()) {
                            eq("counterparty_contact", digits)
                        }
                        if (last10.length == 10) {
                            eq("counterparty_contact", last10)
                            eq("counterparty_contact", "+91$last10")
                            eq("counterparty_contact", "+91 $last10")
                            eq("counterparty_contact", "0$last10")
                            ilike("counterparty_contact", "%$last10")
                        }
                    }
                }
            }.decodeList<JsonObject>()

            val remoteEntries = remoteJsonRows.mapNotNull { it.toCreditOweEntity() }

            // Resolve creator & counterparty profiles via SECURITY DEFINER RPC get_vaulta_user_names(user_ids)
            val foreignIds = (remoteEntries.map { it.userId.trim() } +
                remoteEntries.mapNotNull { it.counterpartyId?.trim() })
                .filter { it.isNotBlank() && it != authUid && it != userKey }
                .distinct()
            if (foreignIds.isNotEmpty()) {
                val resolvedProfiles = supabaseAuthService.fetchUserProfilesByIds(foreignIds)
                for ((uid, profile) in resolvedProfiles) {
                    cacheCreatorProfile(uid, profile)
                }
            }

            for (remote in remoteEntries) {
                val phoneMatches = DisplayNameResolver.contactsMatch(remote.counterpartyContact, phone) ||
                    DisplayNameResolver.contactsMatch(remote.counterpartyContact, normalizedPhone)
                val emailMatches = cleanEmail.isNotBlank() && DisplayNameResolver.contactsMatch(remote.counterpartyContact, cleanEmail)
                val shouldClaimCounterparty = remote.counterpartyId.isNullOrBlank() && (phoneMatches || emailMatches)

                val effectiveCounterpartyId = if (shouldClaimCounterparty) authUid else remote.counterpartyId
                val cpProfile = effectiveCounterpartyId?.let { resolvedProfileCache[it.trim()] }
                val enrichedPersonName = if (remote.userId == authUid && DisplayNameResolver.isPlaceholderName(remote.personName)) {
                    DisplayNameResolver.resolveDisplayName(
                        profile = cpProfile,
                        fallbackName = remote.personName,
                        fallbackContact = remote.counterpartyContact
                    )
                } else remote.personName

                val entity = remote.copy(
                    counterpartyId = effectiveCounterpartyId,
                    personName = enrichedPersonName
                )
                creditOweDao.insertCreditOwe(entity)

                if (shouldClaimCounterparty) {
                    try {
                        val claimPayload = buildJsonObject {
                            put("counterparty_id", authUid)
                        }
                        client.from("credit_owe").update(claimPayload) {
                            filter {
                                eq("id", remote.id)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("VaultaSync", "Failed claiming counterparty_id on credit_owe ${remote.id}: ${e.message}", e)
                    }
                }
            }

            val localCreated = (creditOweDao.getCreditOweCreatedByUser(userKey) +
                (if (authUid != userKey) creditOweDao.getCreditOweCreatedByUser(authUid) else emptyList()))
                .distinctBy { it.id }

            for (local in localCreated) {
                val remoteMatch = remoteEntries.firstOrNull { it.id == local.id }
                val needsLink = remoteMatch != null &&
                    remoteMatch.counterpartyId.isNullOrBlank() &&
                    !local.counterpartyContact.isNullOrBlank()
                val needsSettlementPush = remoteMatch != null &&
                    local.status.equals("SETTLED", ignoreCase = true) &&
                    !remoteMatch.status.equals("SETTLED", ignoreCase = true)
                if (remoteMatch == null || needsLink || needsSettlementPush) {
                    pushCreditOweToCloud(local)
                }
            }
            recomputeAndPersistBalance(userKey)
        } catch (e: Exception) {
            Log.e("VaultaSync", "Failed syncing credit_owe: ${e.message}", e)
        }
    }

    private suspend fun pushCreditOweToCloud(entry: com.waleed.vaulta.android.data.model.CreditOweEntity) {
        if (!SupabaseClientProvider.isConfigured()) return
        val authUid = ensureAuthenticatedSession()
        if (authUid.isNullOrBlank()) {
            Log.e("VaultaSync", "Cannot push credit_owe ${entry.id}: no active authenticated Supabase session")
            return
        }
        try {
            var counterpartyId = entry.counterpartyId?.trim()?.takeIf { isValidUuid(it) }
            val normalizedContact = normalizeContactForSync(entry.counterpartyContact)
            val contactToLookup = entry.counterpartyContact?.trim()
            if (counterpartyId == null && !contactToLookup.isNullOrBlank()) {
                val lookup = lookupVaultaContact(contactToLookup)
                if (lookup.found && isValidUuid(lookup.userId)) {
                    counterpartyId = lookup.userId?.trim()
                    val updatedEntity = entry.copy(
                        counterpartyId = counterpartyId,
                        counterpartyContact = normalizedContact ?: contactToLookup
                    )
                    creditOweDao.updateCreditOwe(updatedEntity)
                }
            }

            val resolvedUserId = if (isValidUuid(entry.userId)) entry.userId.trim() else authUid
            val preparedEntry = entry.copy(
                userId = resolvedUserId,
                counterpartyId = counterpartyId,
                counterpartyContact = normalizedContact ?: entry.counterpartyContact?.trim()?.ifBlank { null }
            )

            val client = SupabaseClientProvider.client
            val primaryDto = preparedEntry.toDto(resolvedUserId = resolvedUserId)
            var pushed = false
            for (attempt in 1..2) {
                try {
                    client.from("credit_owe").upsert(primaryDto) {
                        onConflict = "id"
                    }
                    Log.d("VaultaSync", "Successfully pushed credit_owe ${entry.id} to Supabase (primary schema, attempt=$attempt)")
                    pushed = true
                    break
                } catch (primaryErr: Exception) {
                    if (isSchemaColumnMismatchError(primaryErr)) {
                        Log.w("VaultaSync", "Primary credit_owe upsert schema mismatch (${primaryErr.message}), retrying legacy schema")
                        val legacyDto = preparedEntry.toLegacyDto(resolvedUserId = resolvedUserId)
                        client.from("credit_owe").upsert(legacyDto) {
                            onConflict = "id"
                        }
                        Log.d("VaultaSync", "Successfully pushed credit_owe ${entry.id} to Supabase (legacy schema)")
                        pushed = true
                        break
                    } else if (attempt == 1) {
                        Log.w("VaultaSync", "Transient error pushing credit_owe ${entry.id}, retrying immediately: ${primaryErr.message}")
                        delay(500L)
                    } else {
                        Log.e("VaultaSync", "Failed pushing credit_owe ${entry.id} to Supabase: ${primaryErr.message}", primaryErr)
                    }
                }
            }
            if (!pushed) {
                context?.let { CloudSyncWorker.enqueue(it) }
            }
        } catch (e: Exception) {
            Log.e("VaultaSync", "Error in pushCreditOweToCloud ${entry.id}: ${e.message}", e)
            context?.let { CloudSyncWorker.enqueue(it) }
        }
    }

    // ==========================================
    // Money Recap Two-Tier Persistence (RoomDB + Supabase)
    // ==========================================

    override fun getAllMoneyRecaps(): Flow<List<MoneyRecapEntity>> {
        return sessionManager.currentUser.flatMapLatest { _ ->
            val userKey = sessionManager.getCurrentUserKey()
            moneyRecapDao.getMoneyRecapsForUser(userKey)
        }
    }

    override suspend fun upsertMoneyRecap(recap: MoneyRecapEntity): Boolean = withContext(Dispatchers.IO) {
        try {
            moneyRecapDao.upsertMoneyRecap(recap)
            pushMoneyRecapToCloud(recap)
            true
        } catch (e: Exception) {
            Log.e("VaultaSync", "Error upserting money_recap ${recap.id}: ${e.message}", e)
            false
        }
    }

    override suspend fun syncMoneyRecaps(): Unit = withContext(Dispatchers.IO) {
        val userKey = sessionManager.getCurrentUserKey()
        val authUid = ensureAuthenticatedSession()
        if (!authUid.isNullOrBlank()) {
            syncMoneyRecapsInternal(userKey, authUid)
        }
    }

    private suspend fun syncMoneyRecapsInternal(userKey: String, authUid: String) {
        if (!SupabaseClientProvider.isConfigured() || authUid.isBlank()) return
        try {
            if (userKey != "guest" && userKey.isNotBlank()) {
                try {
                    moneyRecapDao.claimGuestMoneyRecaps(userKey)
                } catch (_: Exception) {}
            }

            val client = SupabaseClientProvider.client
            val remoteList = client.from("money_recaps").select {
                filter {
                    eq("user_id", authUid)
                }
            }.decodeList<MoneyRecapDto>()

            val localList = (moneyRecapDao.getMoneyRecapsListForUser(userKey) +
                (if (authUid != userKey) moneyRecapDao.getMoneyRecapsListForUser(authUid) else emptyList()))
                .distinctBy { it.id }

            // Pull remote recaps that are missing locally or newer than local
            for (remote in remoteList) {
                val localMatch = localList.firstOrNull { it.id == remote.id }
                if (localMatch == null || remote.updatedAt >= localMatch.updatedAt) {
                    val entity = remote.toEntity().copy(
                        userId = if (isValidUuid(remote.userId)) remote.userId else userKey
                    )
                    moneyRecapDao.upsertMoneyRecap(entity)
                }
            }

            // Push any local recaps missing from remote or newer than remote
            for (local in localList) {
                val remoteMatch = remoteList.firstOrNull { it.id == local.id }
                if (remoteMatch == null || local.updatedAt > remoteMatch.updatedAt) {
                    pushMoneyRecapToCloud(local)
                }
            }
        } catch (e: Exception) {
            Log.e("VaultaSync", "Failed syncing money_recaps: ${e.message}", e)
        }
    }

    private suspend fun pushMoneyRecapToCloud(recap: MoneyRecapEntity) {
        if (!SupabaseClientProvider.isConfigured() || recap.userId == "guest" || recap.userId.isBlank()) {
            return
        }
        val authUid = ensureAuthenticatedSession()
        if (authUid.isNullOrBlank()) {
            Log.w("VaultaSync", "No active Supabase auth session for pushMoneyRecapToCloud (${recap.id})")
            return
        }
        try {
            val resolvedUserId = if (isValidUuid(recap.userId)) recap.userId.trim() else authUid
            val dto = recap.toDto(resolvedUserId = resolvedUserId)
            SupabaseClientProvider.client.from("money_recaps").upsert(dto) {
                onConflict = "id"
            }
            Log.d("VaultaSync", "Successfully pushed money_recap ${recap.id} to Supabase")
        } catch (e: Exception) {
            Log.e("VaultaSync", "Failed pushing money_recap ${recap.id} to Supabase: ${e.message}", e)
        }
    }
}
