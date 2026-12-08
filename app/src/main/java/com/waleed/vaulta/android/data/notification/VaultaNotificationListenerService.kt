package com.waleed.vaulta.android.data.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.waleed.vaulta.android.MainActivity
import com.waleed.vaulta.android.R
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.repository.ExpenseRepository
import com.waleed.vaulta.android.data.session.UserSessionManager
import com.waleed.vaulta.android.data.sync.CloudSyncWorker
import com.waleed.vaulta.android.utils.Utils
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@AndroidEntryPoint
class VaultaNotificationListenerService : NotificationListenerService() {

    @Inject
    lateinit var expenseRepository: ExpenseRepository

    @Inject
    lateinit var userSessionManager: UserSessionManager

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ListenerEntryPoint {
        fun expenseRepository(): ExpenseRepository
        fun userSessionManager(): UserSessionManager
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val TAG = "VaultaAutoDetect"
        const val CHANNEL_ID = "vaulta_autodetect_channel"
        const val CHANNEL_NAME = "Vaulta Auto-Detect"
        const val CHANNEL_DESC = "Confirms transactions automatically logged from bank and payment alerts"
        private const val PREFS_DEDUP = "auto_txn_dedup_history"
        private val processingMutex = Mutex()
        private var notificationCounter = 2000

        @Volatile
        var isServiceConnected: Boolean = false
    }

    private fun buildDedupTracker(): AutoTransactionDedupTracker {
        val prefs = applicationContext.getSharedPreferences(PREFS_DEDUP, Context.MODE_PRIVATE)
        val map = ConcurrentHashMap<String, Long>()
        for ((key, value) in prefs.all) {
            if (value is Long && !key.startsWith("room_auto_")) {
                map[key] = value
            }
        }
        return AutoTransactionDedupTracker(store = map) { updated ->
            val editor = prefs.edit()
            for ((existingKey, _) in prefs.all) {
                if (!existingKey.startsWith("room_auto_") && !updated.containsKey(existingKey)) {
                    editor.remove(existingKey)
                }
            }
            for ((k, ts) in updated) {
                editor.putLong(k, ts)
            }
            editor.apply()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureDependencies()
        createNotificationChannel()
        Log.d(TAG, "VaultaNotificationListenerService created")
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceConnected = false
        serviceScope.cancel()
        Log.d(TAG, "VaultaNotificationListenerService destroyed")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isServiceConnected = true
        Log.d(TAG, "Notification listener connected successfully")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isServiceConnected = false
        Log.d(TAG, "Notification listener disconnected, requesting rebind")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                requestRebind(ComponentName(this, VaultaNotificationListenerService::class.java))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to request rebind", e)
            }
        }
    }

    private fun ensureDependencies() {
        if (!::expenseRepository.isInitialized || !::userSessionManager.isInitialized) {
            try {
                val entryPoint = EntryPointAccessors.fromApplication(
                    applicationContext,
                    ListenerEntryPoint::class.java
                )
                if (!::expenseRepository.isInitialized) {
                    expenseRepository = entryPoint.expenseRepository()
                }
                if (!::userSessionManager.isInitialized) {
                    userSessionManager = entryPoint.userSessionManager()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to resolve Hilt dependencies via EntryPoint", e)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)

        if (sbn == null) return
        if (sbn.packageName == packageName) return

        // 0. Strict Freshness Window: ignore delayed/active status-bar notifications older than 2 minutes
        val postedAt = sbn.postTime
        val nowMs = System.currentTimeMillis()
        if (!NotificationReplayGuard.isFreshNotification(postedAt, nowMs)) {
            Log.d(TAG, "Notification ignored: stale postTime (age=${nowMs - postedAt}ms) from pkg=${sbn.packageName}")
            return
        }

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        ensureDependencies()

        val userKey = if (::userSessionManager.isInitialized) {
            val key = userSessionManager.getCurrentUserKey()
            if ((key.isBlank() || key == "guest") && userSessionManager.isLoggedIn()) {
                val profile = userSessionManager.currentUser.value
                val resolved = profile?.id?.takeIf { it.isNotBlank() && it != "guest" }
                    ?: profile?.email?.takeIf { it.isNotBlank() }
                resolved ?: key
            } else {
                key
            }
        } else {
            "guest"
        }

        // 1. Check if user has enabled Auto-Detect
        if (!NotificationAccessHelper.isAutoDetectEnabled(this, userKey)) {
            return
        }

        // 2. Authorized SMS, UPI, and banking app package filtering
        // Explicitly rejects WhatsApp, Telegram, Instagram, Discord, and non-financial apps.
        val defaultSmsPackage = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                android.provider.Telephony.Sms.getDefaultSmsPackage(this)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve default SMS package", e)
            null
        }

        if (!TransactionNotificationParser.isAllowedNotificationPackage(sbn.packageName, defaultSmsPackage)) {
            Log.d(TAG, "Notification ignored: package '${sbn.packageName}' is not an authorized SMS, UPI, or banking app")
            return
        }

        // 3. Safe text extraction supporting CharSequence / SpannableString across all Android notification styles
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.filterNotNull()
            ?.map { it.toString().trim() }
            ?.filter { it.isNotBlank() }
            ?.joinToString(" ")

        // Skip Android group summary notifications completely (e.g. stacked Gmail/Messages/UPI summaries)
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isGroupSummary) {
            Log.d(TAG, "Notification ignored: FLAG_GROUP_SUMMARY from pkg=${sbn.packageName}")
            return
        }

        if (title.isBlank() && text.isBlank() && bigText.isNullOrBlank() && textLines.isNullOrBlank()) {
            return
        }

        Log.d(TAG, "Notification received from pkg=${sbn.packageName}, titleLen=${title.length}, textLen=${text.length}, hasBigText=${bigText != null}, hasLines=${textLines != null}")

        serviceScope.launch {
            processingMutex.withLock {
                try {
                    val parsed = TransactionNotificationParser.parse(
                        packageName = sbn.packageName,
                        title = title,
                        text = text,
                        bigText = bigText,
                        subText = subText,
                        textLines = textLines,
                        postTime = sbn.postTime,
                        defaultSmsPackage = defaultSmsPackage
                    )

                    if (parsed == null) {
                        Log.d(TAG, "Notification skipped: not recognized as completed financial transaction from pkg=${sbn.packageName}")
                        return@withLock
                    }

                    // Layer 1: Serialized cross-channel deduplication (UTR 24h + 5-min exact type/amount window + exact fingerprint)
                    val rawContent = "$title|$text|${bigText ?: ""}|${textLines ?: ""}"
                    val fingerprint = NotificationReplayGuard.buildFingerprint(
                        packageName = sbn.packageName,
                        normalizedAmount = parsed.amount,
                        type = parsed.type,
                        postTime = postedAt,
                        rawContent = rawContent,
                        sbnKey = sbn.key ?: ""
                    )
                    val refId = NotificationReplayGuard.extractTransactionRefId(rawContent)
                    val eventNowMs = System.currentTimeMillis()
                    val dedupTracker = buildDedupTracker()

                    if (dedupTracker.isDuplicate(
                            amount = parsed.amount,
                            type = parsed.type,
                            utr = refId,
                            exactFingerprint = fingerprint,
                            nowMs = eventNowMs
                        )
                    ) {
                        Log.d(TAG, "Cross-channel/5-min duplicate suppressed: ${parsed.type} ${parsed.amount} ref=$refId")
                        return@withLock
                    }

                    // In-memory 25s rapid burst guard
                    val merchantKey = parsed.rawMerchant ?: parsed.title
                    if (TransactionDeduplicator.isDuplicate(parsed.amount, parsed.type, merchantKey, parsed.timestamp)) {
                        Log.d(TAG, "Duplicate transaction suppressed: ${parsed.amount} ${parsed.type} ($merchantKey)")
                        return@withLock
                    }

                    // Re-verify Auto-Detect toggle state right before inserting
                    if (!NotificationAccessHelper.isAutoDetectEnabled(this@VaultaNotificationListenerService, userKey)) {
                        Log.d(TAG, "Notification aborted: auto-detect disabled for userKey=$userKey")
                        return@withLock
                    }

                    // If user hasn't explicitly customized their currency yet, adopt detected currency
                    if (!CurrencyManager.hasUserSetCurrency() && parsed.currencyCode != null) {
                        CurrencyManager.setCurrencyByCode(parsed.currencyCode)
                    }

                    // Clean title without raw currency code brackets or redundant "Paid You" phrases
                    var displayTitle = parsed.title.replace(Regex("""(?i)\s*\[[A-Z]{3}\]"""), "").trim()
                    displayTitle = displayTitle
                        .replace(Regex("""(?i)\s+(?:has\s+)?(?:paid|sent|transferred)\s+you(?:\s+(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)?\s*[\d,.]+)?.*$"""), "")
                        .replace(Regex("""(?i)\s+(?:has\s+)?(?:paid|sent|transferred)\s+you.*$"""), "")
                        .trim()
                    if (displayTitle.isBlank()) {
                        displayTitle = if (parsed.type == "Income") "Income" else "Expense"
                    }

                    val expense = ExpenseEntity(
                        id = null,
                        title = displayTitle,
                        amount = parsed.amount,
                        date = Utils.formatDateToHumanReadableForm(parsed.timestamp),
                        type = parsed.type,
                        userId = userKey
                    )

                    // Layer 2: Secondary RoomDB 5-minute duplicate safety check inside insertAutoDetectedExpense
                    val inserted = expenseRepository.insertAutoDetectedExpense(expense, eventNowMs)
                    Log.d(TAG, "Transaction auto-logged to DB: success=$inserted, amount=${parsed.amount}, type=${parsed.type}, userKey=$userKey, title=$displayTitle")

                    if (inserted) {
                        dedupTracker.recordLoggedTransaction(
                            amount = parsed.amount,
                            type = parsed.type,
                            utr = refId,
                            exactFingerprint = fingerprint,
                            nowMs = eventNowMs
                        )
                        postConfirmationNotification(parsed)
                        if (userKey != "guest" && userKey.isNotBlank()) {
                            CloudSyncWorker.enqueue(applicationContext)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error processing notification in listener service", e)
                }
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = CHANNEL_DESC
                enableVibration(true)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(channel)
        }
    }

    private fun postConfirmationNotification(transaction: ParsedTransaction) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPermission) return
        }

        val formattedAmount = Utils.formatCurrency(transaction.amount)
        val merchantDisplay = transaction.rawMerchant ?: transaction.category
        val contentText = "Vaulta logged $formattedAmount ${transaction.type} • $merchantDisplay"

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getActivity(this, 0, openIntent, flags)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vaulta_notification)
            .setColor(Color.parseColor("#2F7E79"))
            .setContentTitle("Transaction Auto-Detected")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        try {
            val notificationId = synchronized(this) { notificationCounter++ }
            NotificationManagerCompat.from(this).notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Handled when POST_NOTIFICATIONS is disabled
        }
    }
}
