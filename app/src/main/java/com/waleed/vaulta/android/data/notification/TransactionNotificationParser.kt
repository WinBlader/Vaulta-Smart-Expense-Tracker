package com.waleed.vaulta.android.data.notification

import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure freshness and deterministic fingerprint helpers to prevent delayed or active status-bar
 * notifications from replaying in a batch when NotificationListenerService reconnects or Vaulta opens.
 */
object NotificationReplayGuard {
    const val MAX_NOTIFICATION_AGE_MS: Long = 120_000L // 2 minutes
    const val CROSS_CHANNEL_WINDOW_MS: Long = 300_000L // 5 minutes
    const val DEDUP_RETENTION_MS: Long = 24L * 60L * 60L * 1000L // 24 hours

    fun isFreshNotification(postTime: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (postTime <= 0L) return false
        val ageMs = nowMs - postTime
        return ageMs <= MAX_NOTIFICATION_AGE_MS
    }

    fun normalizeTypeForDedup(type: String): String {
        return when {
            type.equals("Income", ignoreCase = true) || type.equals("INCOME", ignoreCase = true) -> "INCOME"
            type.equals("Expense", ignoreCase = true) || type.equals("EXPENSE", ignoreCase = true) -> "EXPENSE"
            else -> type.trim().uppercase(Locale.US)
        }
    }

    fun buildAmountTypeKey(type: String, normalizedAmount: Double): String {
        val normType = normalizeTypeForDedup(type)
        val amtStr = String.format(Locale.US, "%.2f", normalizedAmount)
        return "${normType}_$amtStr"
    }

    fun buildUtrKey(type: String, utr: String): String {
        val normType = normalizeTypeForDedup(type)
        return "utr_${normType}_${utr.trim().uppercase(Locale.US)}"
    }

    fun buildFingerprint(
        packageName: String,
        normalizedAmount: Double,
        type: String,
        postTime: Long,
        rawContent: String,
        sbnKey: String
    ): String {
        val minuteBucket = postTime / 60_000L
        val amtStr = String.format(Locale.US, "%.2f", normalizedAmount)
        val contentHash = sha256Hex(rawContent.trim())
        val rawFingerprint = "${packageName.trim()}|$amtStr|${normalizeTypeForDedup(type)}|$minuteBucket|$contentHash|${sbnKey.trim()}"
        return "fp_${sha256Hex(rawFingerprint)}"
    }

    /**
     * Cross-channel 3-minute transaction bucket key (`type + roundedAmount + 3-minute bucket`)
     * preserved for backwards compatibility with callers/tests.
     */
    fun buildCrossChannelKey(
        normalizedAmount: Double,
        type: String,
        postTime: Long
    ): String {
        val bucket3Min = postTime / 180_000L
        val roundedAmt = kotlin.math.round(normalizedAmount)
        val raw = "${normalizeTypeForDedup(type)}|$roundedAmt|$bucket3Min"
        return "cc_${sha256Hex(raw)}"
    }

    /**
     * Extracts an explicit UTR / RRN / Reference / Transaction ID or 9–16 digit UPI/IMPS/NEFT rail reference.
     */
    fun extractTransactionRefId(rawContent: String): String? {
        val explicitRefRegex = Regex("""(?i)\b(?:utr|rrn|ref(?:\s*no\.?)?|txn(?:\s*id)?)\s*[:#/\-]?\s*([A-Za-z0-9]{6,22})\b""")
        explicitRefRegex.find(rawContent)?.groupValues?.getOrNull(1)?.trim()?.uppercase(Locale.US)?.let {
            return it
        }
        val railRefRegex = Regex("""(?i)\b(?:upi|imps|neft)(?:/[A-Za-z0-9]{1,8})?/(\d{9,16})\b""")
        return railRefRegex.find(rawContent)?.groupValues?.getOrNull(1)?.trim()?.uppercase(Locale.US)
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Pure-Kotlin channel-agnostic deduplication engine shared by [VaultaNotificationListenerService]
 * (backed by Android SharedPreferences `"auto_txn_dedup_history"`) and JVM unit tests.
 */
class AutoTransactionDedupTracker(
    private val store: MutableMap<String, Long> = ConcurrentHashMap(),
    private val onPersist: ((allEntries: Map<String, Long>) -> Unit)? = null
) {
    private val lock = Any()

    fun isDuplicate(
        amount: Double,
        type: String,
        utr: String? = null,
        exactFingerprint: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        synchronized(lock) {
            pruneExpiredLocked(nowMs)

            if (!exactFingerprint.isNullOrBlank()) {
                val fpTs = store[exactFingerprint]
                if (fpTs != null && (nowMs - fpTs) <= NotificationReplayGuard.DEDUP_RETENTION_MS) {
                    return true
                }
            }

            if (!utr.isNullOrBlank()) {
                val utrKey = NotificationReplayGuard.buildUtrKey(type, utr)
                val utrTs = store[utrKey]
                if (utrTs != null && (nowMs - utrTs) <= NotificationReplayGuard.DEDUP_RETENTION_MS) {
                    return true
                }
            }

            val normType = NotificationReplayGuard.normalizeTypeForDedup(type)
            val prefix = "${normType}_"
            for ((key, ts) in store) {
                if (!key.startsWith(prefix)) continue
                val storedAmount = key.removePrefix(prefix).toDoubleOrNull() ?: continue
                if (kotlin.math.abs(storedAmount - amount) < 0.01 &&
                    (nowMs - ts) in 0L..NotificationReplayGuard.CROSS_CHANNEL_WINDOW_MS
                ) {
                    return true
                }
            }
            return false
        }
    }

    fun recordLoggedTransaction(
        amount: Double,
        type: String,
        utr: String? = null,
        exactFingerprint: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            store[NotificationReplayGuard.buildAmountTypeKey(type, amount)] = nowMs
            if (!utr.isNullOrBlank()) {
                store[NotificationReplayGuard.buildUtrKey(type, utr)] = nowMs
            }
            if (!exactFingerprint.isNullOrBlank()) {
                store[exactFingerprint] = nowMs
            }
            onPersist?.invoke(store.toMap())
        }
    }

    private fun pruneExpiredLocked(nowMs: Long) {
        val iterator = store.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if ((nowMs - entry.value) > NotificationReplayGuard.DEDUP_RETENTION_MS) {
                iterator.remove()
            }
        }
    }
}

data class ParsedTransaction(
    val title: String,
    val amount: Double,
    val type: String, // "Income" or "Expense"
    val category: String,
    val currencyCode: String?,
    val originalCurrencySymbol: String?,
    val rawMerchant: String?,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Thread-safe deduplication engine to suppress duplicate and contradictory transaction logs
 * (e.g. when Bank SMS and UPI/Wallet push alert fire simultaneously for the exact same transaction).
 * Uses a 25-second window keyed on amount and merchant/sender name to prevent:
 * 1. Duplicate entries (same amount + matching sender within 25s)
 * 2. Contradictory credit + debit entries (e.g. Income ₹101 and Expense ₹101 for the same event)
 */
object TransactionDeduplicator {
    private const val DEDUP_WINDOW_MILLIS = 25_000L // 25 seconds

    private data class RecordedTx(
        val amount: Double,
        val type: String,
        val merchant: String,
        val timestamp: Long
    )

    private val recentTransactions = ConcurrentHashMap<String, RecordedTx>()

    @Synchronized
    fun isDuplicate(
        amount: Double,
        type: String,
        merchant: String = "",
        currentTime: Long = System.currentTimeMillis()
    ): Boolean {
        // Purge expired records older than the deduplication window
        val iterator = recentTransactions.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (currentTime - entry.value.timestamp > DEDUP_WINDOW_MILLIS) {
                iterator.remove()
            }
        }

        val normMerchant = merchant.trim().lowercase(Locale.US)
            .replace(Regex("""\s+"""), " ")

        // Check against active recent transactions
        for (recorded in recentTransactions.values) {
            val isSameAmount = kotlin.math.abs(recorded.amount - amount) < 0.009
            if (isSameAmount && (currentTime - recorded.timestamp) <= DEDUP_WINDOW_MILLIS) {
                val recordedMerchant = recorded.merchant
                val merchantsMatch = normMerchant.isBlank() || recordedMerchant.isBlank() ||
                        normMerchant == recordedMerchant ||
                        normMerchant.contains(recordedMerchant) ||
                        recordedMerchant.contains(normMerchant)

                if (merchantsMatch) {
                    // Scenario 1: Same type and amount and merchant -> Duplicate alert (e.g. SMS + Push)
                    if (recorded.type.equals(type, ignoreCase = true)) {
                        return true
                    }
                    // Scenario 2: Contradictory type (one Income, one Expense) for the same amount and merchant within 25s
                    // Never allow an incoming credit and outgoing debit for the same party/amount simultaneously!
                    return true
                }
            }
        }

        val entryKey = "${type.uppercase(Locale.US)}_${String.format(Locale.US, "%.2f", amount)}_$normMerchant"
        recentTransactions[entryKey] = RecordedTx(
            amount = amount,
            type = type,
            merchant = normMerchant,
            timestamp = currentTime
        )
        return false
    }

    @Synchronized
    fun clear() {
        recentTransactions.clear()
    }
}

/**
 * High-performance, pure-Kotlin, privacy-preserving notification parser for
 * Indian UPI & SMS alerts and global multi-currency payment notifications.
 */
object TransactionNotificationParser {

    private const val SELF_PACKAGE = "com.waleed.vaulta.android"

    // Standard SMS / MMS messaging packages across Google, OEM vendors, and trusted SMS organizers
    val ALLOWED_SMS_PACKAGES = setOf(
        "com.google.android.apps.messaging",  // Google Messages
        "com.android.mms",                    // Standard Android / AOSP MMS
        "com.android.messaging",              // AOSP Messaging
        "com.samsung.android.messaging",      // Samsung Messages
        "com.miui.mms",                       // Xiaomi / MIUI / HyperOS Messaging
        "com.xiaomi.midrop",                  // Xiaomi messaging / forwarder package
        "com.android.mms.service",            // MMS Service
        "com.oneplus.mms",                    // OnePlus SMS
        "com.oppo.mms",                       // Oppo SMS
        "com.coloros.mms",                    // ColorOS / Realme SMS
        "com.realme.mms",                     // Realme SMS
        "com.vivo.message",                   // Vivo SMS
        "com.hihonor.mms",                    // Honor SMS
        "com.nothing.mms",                    // Nothing SMS
        "com.microsoft.android.smsorganizer", // Microsoft SMS Organizer
        "com.motorola.messaging",             // Motorola Messages
        "com.huawei.message",                 // Huawei Messages
        "com.huawei.mms",                     // Huawei MMS
        "com.asus.message",                   // Asus Messages
        "com.sonyericsson.conversations"      // Sony Xperia Messages
    )

    // Major Indian UPI apps, wallets, and banking applications
    val ALLOWED_UPI_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",                        // PhonePe
        "com.phonepe.app.business",               // PhonePe Business
        "net.one97.paytm",                        // Paytm
        "com.paytm.business",                     // Paytm for Business
        "in.org.npci.upiapp",                     // BHIM UPI
        "com.dreamplug.androidapp",               // CRED
        "in.amazon.mShop.android.shopping",       // Amazon Pay
        "com.naviapp",                            // Navi UPI
        "money.super.upi",                        // super.money
        "com.mobikwik_new",                       // MobiKwik
        "com.freecharge.android",                 // Freecharge
        "com.fampay.in",                          // FamPay
        "indwin.c3.shareapp",                     // Slice
        "money.jupiter",                          // Jupiter
        "com.epifi.paisa",                        // Fi Money
        "com.bharatpe.app",                       // BharatPe
        "in.co.bharatpe.merchant"                 // BharatPe Merchant
    )

    val ALLOWED_BANK_PACKAGES = setOf(
        "com.sbi.lotusintouch",                   // SBI YONO
        "com.sbi.SBIFreedomPlus",                 // SBI YONO Lite
        "com.snapwork.hdfc",                      // HDFC MobileBanking
        "com.hdfc.payzapp",                       // HDFC PayZapp
        "com.enstage.wibmo.hdfc",                 // HDFC PayZapp Legacy
        "com.csam.icici.bank.imobile",            // ICICI iMobile Pay
        "com.axis.mobile",                        // Axis Mobile
        "com.msf.kbank.mobile",                   // Kotak Mobile Banking
        "com.kotak.bank.mobile",                  // Kotak Mobile Banking
        "com.kotak811.mobile",                    // Kotak 811
        "com.Version1",                           // PNB One
        "com.pnb.one",                            // PNB One
        "com.bankofbaroda.mconnect",              // BOB World / mConnect
        "com.baroda.mpassbook",                   // BOB mPassbook
        "com.lcode.jkbank",                       // J&K Bank
        "com.jkb.jkbank",                         // J&K Bank mPay
        "com.mgs.jkbank",                         // J&K Bank mPay
        "com.jkb.mpay",                           // J&K Bank mPay Delight
        "com.infrasofttech.jkbank",               // J&K Bank Mobile
        "com.canara.mobilebanking",               // Canara ai1
        "com.infrasofttech.CentralBank",          // Central Bank of India
        "com.idfcfirstbank.optimus",              // IDFC FIRST Bank
        "com.fedmobile",                          // Federal Bank FedMobile
        "com.indusind.mobile",                    // IndusMobile
        "com.yesbank",                            // IRIS by YES Bank
        "com.aubank.aumb",                        // AU 0101
        "com.myairtelapp"                         // Airtel Thanks / Payments Bank
    )

    // Email clients evaluated ONLY when the notification clearly comes from a bank/UPI sender with a debit/credit alert
    val ALLOWED_EMAIL_PACKAGES = setOf(
        "com.google.android.gm",                  // Gmail
        "com.microsoft.office.outlook",           // Outlook
        "com.yahoo.mobile.client.android.mail",   // Yahoo Mail
        "com.samsung.android.email.provider",     // Samsung Email
        "ch.protonmail.android"                   // ProtonMail
    )

    val ALLOWED_PAYMENT_AND_BANK_PACKAGES = ALLOWED_UPI_PACKAGES + ALLOWED_BANK_PACKAGES

    // Explicitly blocked social, instant messaging, and chat apps (WhatsApp is evaluated ONLY for explicit WhatsApp Pay alerts)
    val BLOCKED_PACKAGES = setOf(
        "org.telegram.messenger",
        "org.telegram.plus",
        "org.thunderdog.challegram",
        "com.instagram.android",
        "com.discord",
        "com.snapchat.android",
        "com.facebook.orca",
        "com.facebook.katana",
        "com.facebook.lite",
        "com.linkedin.android",
        "com.slack",
        "com.twitter.android",
        "com.x.android",
        "com.viber.voip",
        "com.skype.raider",
        "com.tencent.mm",
        "jp.naver.line.android",
        "org.thoughtcrime.securesms",
        "com.reddit.frontpage"
    )

    /**
     * Checks whether the incoming notification package belongs to an authorized SMS messaging app
     * or the device's currently configured default SMS application.
     */
    fun isSmsPackage(packageName: String, defaultSmsPackage: String? = null): Boolean {
        if (packageName.isBlank()) return false
        if (packageName == SELF_PACKAGE) return false
        if (packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b") return false
        if (BLOCKED_PACKAGES.contains(packageName)) return false

        // 1. Check if matches dynamically detected system default SMS package
        if (!defaultSmsPackage.isNullOrBlank() && packageName.equals(defaultSmsPackage, ignoreCase = true)) {
            return true
        }

        // 2. Check recognized standard SMS allowlist
        return ALLOWED_SMS_PACKAGES.contains(packageName)
    }

    /**
     * Checks whether the notification package is an authorized SMS app, UPI/banking app, or supported email client.
     * Note: Email apps and WhatsApp are strictly gated by sender/content validation inside [parse].
     */
    fun isAllowedNotificationPackage(packageName: String, defaultSmsPackage: String? = null): Boolean {
        if (packageName.isBlank()) return false
        if (packageName == SELF_PACKAGE) return false
        if (packageName == "com.whatsapp.w4b") return false
        if (BLOCKED_PACKAGES.contains(packageName)) return false

        return isSmsPackage(packageName, defaultSmsPackage) ||
            ALLOWED_PAYMENT_AND_BANK_PACKAGES.contains(packageName) ||
            ALLOWED_EMAIL_PACKAGES.contains(packageName) ||
            packageName == "com.whatsapp"
    }

    fun isEmailPackage(packageName: String): Boolean = ALLOWED_EMAIL_PACKAGES.contains(packageName)

    private val EMAIL_BANK_SENDER_REGEX = Regex(
        """(?i)\b(?:icici|hdfc|sbi|axis|kotak|pnb|bob|bank\s+of\s+baroda|canara|union\s+bank|j\s*&\s*k\s+bank|jk\s*bank|idfc|indusind|yes\s+bank|au\s+bank|federal\s+bank|paytm\s+payments\s+bank|upi|bank\s+alert|transaction\s+alert|alerts?@)\b"""
    )

    private val EMAIL_EXCLUSION_REGEX = Regex(
        """(?i)\b(?:e-statement|estatement|monthly\s+statement|credit\s+card\s+statement|account\s+statement|statement\s+(?:is\s+)?(?:ready|for|attached|generated)|credit\s+card\s+bill|minimum\s+amount\s+due|newsletter|unsubscribe|promotional|offer\s+valid)\b"""
    )

    // Strict Noise & Scam Filter:
    // Notice: Disclaimers like "Bank never asks for OTP" or "Do not share OTP" are NOT treated as OTP prompts!
    // Only real OTP/auth challenges or failed/declined transactions are filtered.
    private val OTP_PROMPT_REGEX = Regex(
        """(?i)\b(?:is\s+your\s+otp|otp\s+is\s*:?\s*\d+|\byour\s+otp\s+(?:for|is|:)\b|\buse\s+(?:the\s+)?otp\s+\d+|\bone[- ]time\s+password(?:\s+is|\s*:|\s+for)|\bverification\s+code(?:\s+is|\s*:)\s*\d+|\buse\s+code\s+\d+\s+to\b|\blogin\s+otp\b|\botp\s+to\s+verify\b|\benter\s+otp\b|\bsecret\s+code\s+is\b)"""
    )

    private val FAILED_TRANSACTION_REGEX = Regex(
        """(?i)\b(?:(?:transaction|payment|transfer|order)\s+(?:of\s+.*?\s+)?(?:has\s+|was\s+)?(?:failed|declined|cancelled|canceled|rejected|unsuccessful|reversed)|(?:failed|declined|unsuccessful|rejected)\s+(?:to\s+debit|to\s+credit|transaction|payment|transfer)|insufficient\s+(?:funds|balance)|payment\s+reversed\s+due\s+to\s+failure)\b"""
    )

    private val REQUEST_OR_MANDATE_REGEX = Regex(
        """(?i)\b(?:has\s+requested|requested\s+(?:money|payment|[₹$€£]|rs\.?|inr|usd)|approve\s+payment|collect\s+request|payment\s+request|bill\s+reminder|(?:payment|bill|amount|emi)\s+due\b|due\s+(?:on|by)\s+\d|autopay\s+mandate\s+created|mandate\s+registered|request\s+received)\b"""
    )

    private val PROMO_REGEX = Regex(
        """(?i)\b(?:win\s+up\s+to|cashback\s+offer|flat\s+\d+%\s+off|pre[- ]approved\s+loan|apply\s+now|claim\s+your|special\s+offer|congratulations\s+you\s+won|credit\s+score|cibil\s+score|credit\s+report|instant\s+loan|\boffer\b)\b"""
    )

    // Financial & banking context verification
    // Matches currency + transaction indicator across Indian UPI apps and bank SMS/app alerts
    // while keeping casual chat messages cleanly excluded.
    private val FINANCIAL_CONTEXT_REGEX = Regex(
        """(?i)(?:\b(?:a/c|acct|account|card\b|ending\s+(?:in\s+)?(?:\d+|x+)|upi|vpa|utr|ref(?:\s*no\.?)?|txn|trans|transfer|transferred|bank|neft|rtgs|imps|pos\b|atm\b|bal(?:ance)?|avl\.?\s*bal|debited|credited|paid|sent|received|deposited|withdrawn|withdrawal|spent|purchase|purchased|payment)\b|upi/(?:dr|cr))"""
    )

    // Explicit incoming P2P / user-credit indicators (money coming IN to the user)
    private val EXPLICIT_INCOMING_P2P_REGEX = Regex(
        """(?i)\b(?:(?:has\s+)?(?:paid|sent|transferred)\s+you|paid\s+to\s+you|you\s+received|received\s+from|received(?:\s*[:\-])?\s*(?:[₹$€£]|rs\.?|inr|usd|eur|gbp|aed|sar|sgd|aud|cad|jpy)\s*[\d,.]|money\s+received|payment\s+from)\b"""
    )

    // Explicit user-account debit indicators — checked FIRST so "debited ... and credited to <merchant>"
    // and credit-card spend alerts always classify as Expense.
    private val EXPLICIT_DEBIT_REGEX = Regex(
        """(?i)(?:\b(?:debited\s+(?:from|by|with|for)|is\s+debited|has\s+been\s+debited|amt\.?\s*debited|amount\s+debited|debited|money\s+sent|paid\s+to|paid\s+at|paid(?:\s*[:\-])?\s*(?:[₹$€£]|rs\.?|inr|usd|eur|gbp|aed|sar)|you\s+paid|you\s+sent|sent\s+to|sent(?:\s*[:\-])?\s*(?:[₹$€£]|rs\.?|inr|usd|eur|gbp|aed|sar)|payment\s+of|spent\s+on|spent\s+at|withdrawn|withdrawal|purchase\s+of|purchase\s+at|purchased|transferred\s+to(?!\s+you\b|\s+your\b)|trf\s+to)\b|upi/dr)"""
    )

    // Explicit user-account credit indicators — excludes generic "credited to <merchant>" and "credit card"
    private val EXPLICIT_CREDIT_REGEX = Regex(
        """(?i)(?:\b(?:credited\s+to\s+(?:your|a/c|acct|account)|(?:your\s+)?(?:a/c|acct|account)\b.{0,40}?\bis\s+credited|is\s+credited|has\s+been\s+credited|credited\s+with|credited\s+by|deposited\s+(?:in|into)|refunded|refund\s+of|cashback|salary)\b|upi/cr)"""
    )

    // Fallback income indicators (avoid matching "credit card" / "credit score")
    private val INCOME_REGEX = Regex(
        """(?i)\b(paid\s+you|has\s+paid\s+you|sent\s+you|has\s+sent\s+you|transferred\s+to\s+you|paid\s+to\s+you|payment\s+from|received\s+from|credited\s+to\s+(?:your|a/c|acct|account)|credited\s+with|credited\s+by|credited\s+for|deposited\s+in|deposited\s+into|credited|credit(?!\s+card\b|\s+score\b|\s+limit\b|\s+report\b)|received|deposited|deposit|refund|refunded|cashback|salary|payout|transfer\s+from|transferred\s+from|you\s+received|money\s+received)\b"""
    )

    // Fallback expense indicators (avoid matching "paid you" / "sent you")
    private val EXPENSE_REGEX = Regex(
        """(?i)(?:\b(you\s+paid|paid\s+to|paid\s+at|payment\s+to|payment\s+of|you\s+sent|sent\s+to|transfer\s+to|transferred\s+to(?!\s+you\b|\s+your\b)|trf\s+to|debited\s+from|debited\s+by|debited\s+with|debited\s+for|debited|debit|spent|withdrawn|withdrawal|purchased|purchase|charged|charge|pos\s+txn|atm|paid(?!\s+you\b)|sent(?!\s+you\b))\b|upi/dr)"""
    )

    // Balances to strip before amount search so available balances are not mistaken for transaction amounts
    private val BALANCE_REGEX = Regex(
        """(?i)\b(?:(?:total|available|avl\.?)\s+)*(?:bal(?:ance)?|a/c\s+bal)\s*(?:is|:|=|-|\s)\s*(?:([₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*([\d,.]+)|([\d,.]+)\s*([₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY))""",
        RegexOption.IGNORE_CASE
    )

    private val BALANCE_SIMPLE_REGEX = Regex(
        """(?i)\b(?:avl\.?\s*bal(?:ance)?|bal(?:ance)?)\s*[:=]\s*(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)?\s*[\d,.]+""",
        RegexOption.IGNORE_CASE
    )

    // Account & card references to strip
    private val ACCOUNT_CARD_REGEX = Regex(
        """(?i)\b(?:a/c(?:\s*no\.?)?|acct(?:\s*no\.?)?|account(?:\s*no\.?)?|card(?:\s*ending(?:\s*in)?)?)\s*(?:[*xX\d]+)""",
        RegexOption.IGNORE_CASE
    )

    // Currency & Amount extraction pattern
    // Supported currencies: ₹, Rs., Rs, INR, $, USD, €, EUR, £, GBP, AED, SAR, SGD, AUD, CAD, JPY
    // Also matches numbers directly preceded by transaction verbs like "paid you 101.00", "sent you 101.00", or "sent 150.75 AED"
    private val AMOUNT_PATTERN = Regex(
        """(?i)(?:([₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*(\d[\d,.]*)|\b(\d[\d,.]*)\s*([₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)|\b(?:paid|sent|received|credited|debited)\s+(?:you\s+)?(?:of\s+)?(?:for\s+)?(?:by\s+)?([₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)?\s*(\d[\d,.]*)\s*([₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)?)"""
    )

    /**
     * Parses a notification from its package, title, and body text fields.
     * Enforces strict SMS-only package filtering and financial context validation.
     * Returns a valid [ParsedTransaction] or null if the notification is not a completed financial transaction.
     */
    fun parse(
        packageName: String,
        title: String,
        text: String,
        bigText: String? = null,
        subText: String? = null,
        textLines: String? = null,
        postTime: Long = System.currentTimeMillis(),
        defaultSmsPackage: String? = null
    ): ParsedTransaction? {
        // Enforce recognized SMS, UPI, and bank package filtering (reject chat, social, or unauthorized apps)
        if (!isAllowedNotificationPackage(packageName, defaultSmsPackage)) {
            return null
        }

        // Collect all available text sources
        val bodyParts = listOfNotNull(bigText, textLines, text, subText)
            .filter { it.isNotBlank() }
            .distinct()
        val fullBody = if (bodyParts.isNotEmpty()) bodyParts.joinToString(" ") else text
        val combinedText = "$title $fullBody".trim()

        if (combinedText.isBlank()) return null

        // Enforce strict WhatsApp Pay gating so normal WhatsApp chats are always rejected
        if (packageName == "com.whatsapp") {
            val isWhatsAppPay = title.contains("whatsapp pay", ignoreCase = true) ||
                combinedText.contains("whatsapp pay", ignoreCase = true) ||
                combinedText.contains("via whatsapp payment", ignoreCase = true)
            if (!isWhatsAppPay) return null
        }

        // Enforce strict Bank/UPI Email gating for Gmail/Outlook/Yahoo/Samsung Email/ProtonMail
        if (isEmailPackage(packageName)) {
            if (!EMAIL_BANK_SENDER_REGEX.containsMatchIn(combinedText)) {
                return null
            }
            if (EMAIL_EXCLUSION_REGEX.containsMatchIn(combinedText)) {
                return null
            }
        }

        // 1. Noise, scam, OTP, failure, promo, and financial context filtering
        if (OTP_PROMPT_REGEX.containsMatchIn(combinedText)) {
            return null
        }
        if (FAILED_TRANSACTION_REGEX.containsMatchIn(combinedText)) {
            return null
        }
        if (REQUEST_OR_MANDATE_REGEX.containsMatchIn(combinedText)) {
            return null
        }
        if (PROMO_REGEX.containsMatchIn(combinedText)) {
            return null
        }
        if (!FINANCIAL_CONTEXT_REGEX.containsMatchIn(combinedText)) {
            return null
        }

        // 2. Strict Debit-First Disambiguation (Classify Expense vs Income)
        val hasExplicitIncomingP2p = EXPLICIT_INCOMING_P2P_REGEX.containsMatchIn(combinedText)
        val hasExplicitDebit = EXPLICIT_DEBIT_REGEX.containsMatchIn(combinedText)
        val hasExplicitCredit = EXPLICIT_CREDIT_REGEX.containsMatchIn(combinedText)
        val hasIncome = INCOME_REGEX.containsMatchIn(combinedText)
        val hasExpense = EXPENSE_REGEX.containsMatchIn(combinedText)

        if (!hasExplicitIncomingP2p && !hasExplicitDebit && !hasExplicitCredit && !hasIncome && !hasExpense) {
            return null
        }

        val type = when {
            hasExplicitIncomingP2p && !hasExplicitDebit -> "Income"
            // Check explicit user-account debit FIRST so "debited ... and credited to <merchant>" classifies as Expense
            hasExplicitDebit && !hasExplicitCredit && !hasExplicitIncomingP2p -> "Expense"
            hasExplicitCredit && !hasExplicitDebit -> "Income"
            hasExplicitDebit -> "Expense"
            hasIncome && !hasExpense -> "Income"
            hasExpense && !hasIncome -> "Expense"
            else -> {
                val incomeMatch = INCOME_REGEX.find(combinedText)
                val expenseMatch = EXPENSE_REGEX.find(combinedText)
                if (incomeMatch != null && expenseMatch != null) {
                    if (expenseMatch.range.first <= incomeMatch.range.first) "Expense" else "Income"
                } else if (hasIncome) {
                    "Income"
                } else {
                    "Expense"
                }
            }
        }

        // 3. Clean text by removing balances & card/account numbers so they aren't parsed as transaction amounts
        val strippedText = combinedText
            .replace(BALANCE_REGEX, " ")
            .replace(BALANCE_SIMPLE_REGEX, " ")
            .replace(ACCOUNT_CARD_REGEX, " ")

        // 4. Extract amount and currency
        val amountMatch = AMOUNT_PATTERN.find(strippedText) ?: return null

        val rawCurrency = (amountMatch.groups[1]?.value ?: amountMatch.groups[4]?.value ?: amountMatch.groups[5]?.value ?: amountMatch.groups[7]?.value ?: "").trim()
        val rawAmountStr = (amountMatch.groups[2]?.value ?: amountMatch.groups[3]?.value ?: amountMatch.groups[6]?.value ?: "").trim()

        val amount = parseAmount(rawAmountStr) ?: return null
        if (amount <= 0.0) return null

        val (currencyCode, currencySymbol) = normalizeCurrency(rawCurrency)

        // 5. Extract merchant / payee name and determine category
        val rawMerchant = if (type == "Expense") {
            extractDebitPayee(combinedText) ?: extractMerchant(title, fullBody, packageName)
        } else {
            extractMerchant(title, fullBody, packageName)
        }
        val category = mapCategory(rawMerchant, combinedText, type)

        val appNames = listOf(
            "google pay", "gpay", "phonepe", "paytm", "bhim", "cred", "amazon pay", "paypal",
            "venmo", "cash app", "zelle", "revolut", "wise", "monzo", "apple pay", "wallet",
            "messages", "sms", "message", "messaging"
        )
        val titleIsAppName = appNames.any { title.contains(it, ignoreCase = true) }

        val displayTitle = if (!rawMerchant.isNullOrBlank()) {
            if (type == "Expense") {
                if (rawMerchant.startsWith("Paid to", ignoreCase = true) || rawMerchant.startsWith("Paid at", ignoreCase = true)) {
                    rawMerchant
                } else {
                    "Paid to $rawMerchant"
                }
            } else {
                if (rawMerchant.startsWith("Received from", ignoreCase = true)) {
                    rawMerchant
                } else {
                    "Received from $rawMerchant"
                }
            }
        } else {
            val fallbackBank = if (!titleIsAppName && title.isNotBlank() && title.length in 2..30) {
                cleanMerchantName(title).ifBlank { null }
            } else null

            if (fallbackBank != null) {
                if (type == "Expense") "Paid via $fallbackBank" else "Received via $fallbackBank"
            } else {
                if (type == "Expense") {
                    val isUpi = ALLOWED_UPI_PACKAGES.contains(packageName) ||
                        combinedText.contains("upi", ignoreCase = true) ||
                        combinedText.contains("vpa", ignoreCase = true)
                    if (isUpi) "Paid via UPI" else "Bank Debit"
                } else {
                    "Received via UPI"
                }
            }
        }

        return ParsedTransaction(
            title = displayTitle,
            amount = amount,
            type = type,
            category = category,
            currencyCode = currencyCode,
            originalCurrencySymbol = currencySymbol,
            rawMerchant = rawMerchant,
            timestamp = postTime
        )
    }

    /**
     * Parses amounts with support for US/Indian formats (1,250.50) and European formats (19,99 or 1.250,50).
     */
    fun parseAmount(raw: String): Double? {
        val clean = raw.trim().trimEnd('.', ',')
        if (clean.isBlank()) return null
        return try {
            if (clean.contains(",") && clean.contains(".")) {
                val lastComma = clean.lastIndexOf(',')
                val lastDot = clean.lastIndexOf('.')
                if (lastComma > lastDot) {
                    // European style e.g. 1.250,50 -> 1250.50
                    clean.replace(".", "").replace(",", ".").toDouble()
                } else {
                    // US / Indian style e.g. 1,250.50 -> 1250.50
                    clean.replace(",", "").toDouble()
                }
            } else if (clean.contains(",")) {
                val commaIndex = clean.lastIndexOf(',')
                val digitsAfter = clean.length - commaIndex - 1
                if (digitsAfter in 1..2) {
                    // European decimal e.g. 19,99 -> 19.99
                    clean.replace(",", ".").toDouble()
                } else {
                    // Thousand separator e.g. 1,000 -> 1000.00
                    clean.replace(",", "").toDouble()
                }
            } else {
                clean.toDouble()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeCurrency(raw: String): Pair<String?, String?> {
        val upper = raw.uppercase(Locale.US).trim()
        return when {
            upper == "₹" || upper == "RS." || upper == "RS" || upper == "INR" -> Pair("INR", "₹")
            upper == "$" || upper == "USD" -> Pair("USD", "$")
            upper == "€" || upper == "EUR" -> Pair("EUR", "€")
            upper == "£" || upper == "GBP" -> Pair("GBP", "£")
            upper == "AED" -> Pair("AED", "AED")
            upper == "SAR" -> Pair("SAR", "﷼")
            upper == "SGD" -> Pair("SGD", "S$")
            upper == "AUD" -> Pair("AUD", "A$")
            upper == "CAD" -> Pair("CAD", "C$")
            upper == "JPY" || upper == "¥" -> Pair("JPY", "¥")
            else -> Pair(upper.ifBlank { null }, raw.ifBlank { null })
        }
    }

    /**
     * Extracts merchant or sender name from notification title/body using financial regex rules.
     */
    private fun extractMerchant(title: String, body: String, packageName: String): String? {
        val appNames = listOf(
            "google pay", "gpay", "phonepe", "paytm", "bhim", "cred", "amazon pay", "paypal",
            "venmo", "cash app", "zelle", "revolut", "wise", "monzo", "apple pay", "wallet",
            "messages", "sms", "message", "messaging"
        )
        val titleIsAppName = appNames.any { title.contains(it, ignoreCase = true) }

        val candidatePatterns = listOf(
            // "to VPA: <upi_id>" or "to VPA <upi_id>"
            Regex("""(?i)\b(?:to|at)\s+(?:vpa\s*:?\s*)([A-Za-z0-9\.\-_@]+)"""),
            // "from VPA: <upi_id>" or "from VPA <upi_id>"
            Regex("""(?i)\b(?:from|by)\s+(?:vpa\s*:?\s*)([A-Za-z0-9\.\-_@]+)"""),
            // "VPA <upi_id>"
            Regex("""(?i)\bvpa\s*:?\s*([A-Za-z0-9\.\-_@]+)"""),
            // Specific recipient matching after transfer tokens, ignoring noise tokens e.g. "trf to Rahul Sharma Refno..."
            Regex("""(?i)\b(?:paid to|sent to|trf to|transferred to|toward[s]?)\s+([A-Za-z][A-Za-z0-9\s&'’\.\-_]{1,40}?)(?:\s+(?:via\s+upi|using\s+upi|with\s+upi|ref|refno|rrn|avl|bal|on\s+\d|\.|\band\b|$))"""),
            // "<Sender> (has) paid / sent you" e.g. "AJAZ Ahmad WANI paid you 101.00" or "Ajaz sent you ₹101"
            Regex("""(?i)\b([A-Za-z0-9\s&'’\.\-_]+?)\s+(?:has\s+)?(?:paid|sent)\s+you\b"""),
            // "sent ... to <Recipient>" e.g. "sent Rs.500 to Rahul Sharma"
            Regex("""(?i)\bsent\s+(?:(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*[\d,.]+|[\d,.]+\s*(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*)?(?:of\s+[^.]*?)?to\s+([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+on\s+\d|\s+ref|\s+refno|\s+rrn|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "paid ... to/at <Merchant>" e.g. "paid ₹250 to Swiggy"
            Regex("""(?i)\bpaid\s+(?:(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*[\d,.]+|[\d,.]+\s*(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*)?(?:of\s+[^.]*?)?(?:to|at)\s+([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+on\s+\d|\s+ref|\s+refno|\s+rrn|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "received ... from <Sender>" e.g. "received Rs.1,000 from Amit Kumar"
            Regex("""(?i)\breceived\s+(?:(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*[\d,.]+|[\d,.]+\s*(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)\s*)?(?:of\s+[^.]*?)?from\s+([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+on\s+\d|\s+ref|\s+refno|\s+rrn|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "credited ... from (VPA) <Sender>" e.g. "credited ... from VPA abc@ybl"
            Regex("""(?i)\bcredited\s+.*?(?:(?:by\s+)?transfer\s+from|from|by)\s+(?!(?:your\s+)?(?:a/c|acct|account|card|bank)\b)(?:vpa\s*:?\s*)?([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+to|\s+on\s+\d|\s+ref|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "debited ... to (VPA) <Recipient>" e.g. "debited ... to VPA xyz@okicici"
            Regex("""(?i)\bdebited\s+.*?(?:to|towards)\s+(?!(?:your\s+)?(?:a/c|acct|account|card|bank)\b)(?:vpa\s*:?\s*)?([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+successful|\s+using|\s+via|\s+from|\s+on\s+\d|\s+ref|\s+refno|\s+rrn|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "to/at <Merchant>"
            Regex("""(?i)\b(?:to|at)\s+([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+successful|\s+using|\s+via|\s+from|\s+on\s+\d|\s+ref|\s+refno|\s+rrn|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "(by transfer) from <Sender>"
            Regex("""(?i)\b(?:(?:by\s+)?transfer\s+from|from|by)\s+(?!(?:your\s+)?(?:a/c|acct|account|card|bank)\b)([A-Za-z0-9\s&'’\.\-_@]+?)(?:\s+to|\s+on\s+\d|\s+ref|\s+avl|\s+bal|\.|\band\b|$)"""),
            // "Info: <Merchant>" e.g. Info: UPI/Uber or Info: Amazon Retail
            Regex("""(?i)\b(?:info:?|ref:?)\s*([A-Za-z0-9\s&'’\.\-_/]+?)(?:\s*\.|\s+Total|\s+Avl|\s+Bal|$)"""),
            // "<Sender> has sent / transferred / credited to you or account"
            Regex("""(?i)\b([A-Za-z0-9\s&'’\.\-_]+?)\s+(?:has\s+)?(?:sent|transferred|credited)\s+(?:to\s+you|in|into|to)\s+(?:your\s+)?([A-Za-z0-9\s]+?)(?:account|a/c|\.|$)"""),
            // "<Sender> deposited in your <Bank> account"
            Regex("""(?i)\b([A-Za-z0-9\s&'’\.\-_]+?)\s+(?:has\s+)?deposited\s+(?:in|into|to)\s+(?:your\s+)?([A-Za-z0-9\s]+?)(?:account|a/c|\.|$)""")
        )

        val fullText = "$title $body"
        for (pattern in candidatePatterns) {
            val match = pattern.find(fullText)
            if (match != null) {
                var candidate = match.groupValues[1].trim()
                if (candidate.contains("/")) {
                    candidate = candidate.substringAfterLast("/").trim()
                }
                if (candidate.startsWith("UPI-", ignoreCase = true)) {
                    candidate = candidate.substring(4).trim()
                }
                val cleaned = cleanMerchantName(candidate)
                if (cleaned.isNotBlank() && cleaned.length >= 2) {
                    return cleaned
                }
            }
        }

        // If title is a distinct entity and not an app name, clean and use title
        if (!titleIsAppName && title.isNotBlank() && title.length in 2..50) {
            val cleanedTitle = cleanMerchantName(title)
            if (cleanedTitle.isNotBlank()) return cleanedTitle
        }

        return null
    }

    /**
     * Extracts outgoing UPI / bank debit payee names from SMS text, checking slash-delimited segments,
     * explicit payee verbs, and VPA formats, while strictly ignoring noise tokens and digits.
     */
    fun extractDebitPayee(fullText: String): String? {
        // 1. Slash-delimited bank UPI strings like UPI/P2P/<ref>/<PAYEE NAME> or UPI/<ref>/<PAYEE NAME>
        // Pick the alphabetic segment that is not UPI, P2P, P2M, DR, CR, or a bank code.
        val slashUpiPattern = Regex("""(?i)\bUPI/([A-Za-z0-9/._\- ]+)""")
        val slashMatch = slashUpiPattern.find(fullText)
        if (slashMatch != null) {
            val segments = slashMatch.groupValues[1].split("/").map { it.trim() }.filter { it.isNotBlank() }
            val noiseSegmentTokens = setOf(
                "UPI", "P2P", "P2M", "DR", "CR", "NA", "REF", "PAYMENT", "TRANSFER",
                "HDFC", "ICICI", "SBI", "AXIS", "KOTAK", "PNB", "BOB", "YES", "PAYTM"
            )
            for (seg in segments.reversed()) {
                val segUpper = seg.uppercase(Locale.US)
                if (noiseSegmentTokens.contains(segUpper)) continue
                if (seg.matches(Regex("""^\d+$""")) || seg.matches(Regex("""^(?i)(?:ref(?:no)?\.?\s*)?\d{4,}$"""))) continue
                if (seg.count { it.isLetter() } >= 2) {
                    val cleaned = cleanMerchantName(seg)
                    if (cleaned.isNotBlank()) return cleaned
                }
            }
        }

        // 2. Explicit outgoing phrases:
        // "credited to <merchant>", "transferred to <name>", "paid to <name>", "sent to <name>", "spent at <merchant>", "to <vpa/name>"
        val explicitPayeePattern = Regex(
            """(?i)\b(?:credited\s+to|transferred\s+to|trf\s+to|paid\s+to|sent\s+to|spent\s+(?:at|on)|purchase\s+at|to|paid)\s+(?:vpa\s*:?\s*)?([A-Za-z0-9][A-Za-z0-9\s.&'_@-]{1,40}?)(?=\s+(?:via|using|with|on\s+\d|ref|refno|rrn|upi|from|a/c|acct|at|bal|avl|and\b|[₹$€£]|rs\.?|inr|usd|eur|gbp)|\.\s|\.$|\r?\n|$)"""
        )
        val explicitMatches = explicitPayeePattern.findAll(fullText)
        for (m in explicitMatches) {
            val rawCandidate = m.groupValues[1].trim()
            if (rawCandidate.matches(Regex("""^(?i)(?:your|a/c|acct|account)\b.*$"""))) continue
            if (rawCandidate.contains("@")) {
                formatVpaHandle(rawCandidate)?.let { return it }
                continue
            }
            val cleaned = cleanMerchantName(rawCandidate)
            if (cleaned.isNotBlank()) {
                return cleaned
            }
        }

        // 3. VPA fallback: if a UPI ID like rahul.sharma@okicici or 9876543210@ybl is present
        val vpaPattern = Regex("""(?i)\b([A-Za-z0-9][A-Za-z0-9.\-_]{1,30}@[A-Za-z0-9]{2,15})\b""")
        val vpaMatch = vpaPattern.find(fullText)
        if (vpaMatch != null) {
            formatVpaHandle(vpaMatch.groupValues[1])?.let { return it }
        }

        return null
    }

    private fun formatVpaHandle(rawVpa: String): String? {
        val vpaUser = rawVpa.substringBefore("@").trim()
        val vpaBank = rawVpa.substringAfter("@", "").trim()
        if (vpaUser.isBlank() || vpaBank.isBlank()) return null
        if (vpaUser.all { it.isDigit() }) {
            return "${vpaUser}@${vpaBank.lowercase(Locale.US)}"
        }
        val cleanedUser = vpaUser.replace(Regex("""[._\-]+"""), " ").trim()
        if (cleanedUser.count { it.isLetter() } < 2 || cleanedUser.matches(Regex("""^\d+$"""))) {
            return null
        }
        val formatted = cleanedUser.split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.lowercase(Locale.US).replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
        return cleanMerchantName(formatted).takeIf { it.isNotBlank() }
    }

    private fun cleanMerchantName(name: String): String {
        val trimmed = name.trim()

        // 1. If pure phone number or reference digits, never use as merchant/recipient name
        if (trimmed.matches(Regex("""^\+?\d{6,15}$"""))) {
            return ""
        }

        // If candidate is a date format like "22-Nov-26" or "22/11/2026", discard
        if (trimmed.matches(Regex("""(?i)^\d{1,2}[-/\s](?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|\d{1,2})[-/\s]\d{2,4}$"""))) {
            return ""
        }

        // If candidate is simply an account or card label, discard
        if (trimmed.matches(Regex("""(?i)^(?:your\s+)?(?:a/c|acct|account|card|bank)\b.*$"""))) {
            return ""
        }

        // If candidate contains an embedded amount like "Rs. 101.00" or "$50", it's a dirty sentence match
        if (trimmed.contains(Regex("""(?i)(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED)\s*[\d,.]+"""))) {
            return ""
        }

        // Discard pure numeric strings or reference IDs like "92156..." or "Ref 12345"
        if (trimmed.matches(Regex("""^(?i)(?:ref(?:no)?\.?\s*)?\d{4,}$"""))) {
            return ""
        }

        // 2. Strip banking boilerplate phrases & trailing "paid you 101.00", "sent you", etc.
        var stripped = trimmed
            .replace(Regex("""(?i)^(?:(?:by\s+)?transfer\s+from|from|by)\s+"""), "")
            .replace(Regex("""(?i)\s+(?:has\s+)?(?:paid|sent|transferred)\s+you(?:\s+(?:[₹$€£]|Rs\.?|INR|USD|EUR|GBP|AED|SAR|SGD|AUD|CAD|JPY)?\s*[\d,.]+)?.*$"""), "")
            .replace(Regex("""(?i)\s+(?:has\s+)?(?:paid|sent|transferred)\s+(?:to\s+you|from).*$"""), "")
            .replace(Regex("""(?i)\b(?:deposited\s+in|deposited\s+into|credited\s+to|debited\s+from|transferred\s+to|spent\s+on)\s+(?:your\s+)?[A-Za-z0-9\s]+?(?:account|a/c|card|bank)\b.*$"""), "")
            .replace(Regex("""(?i)\b(?:in|into|from|to)\s+your\s+[A-Za-z0-9\s]+?(?:account|a/c|bank)\b.*$"""), "")
            .replace(Regex("""(?i)\s*\[?(?:INR|USD|EUR|GBP|AED|SAR|Rs\.?|₹|\$)\]?\s*"""), " ")
            .replace(Regex("""(?i)^(the|m/s|vpa)\s+"""), "")
            .replace(Regex("""(?i)\s+(?:successful|completed|via\s+upi|using\s+upi|with\s+upi|upi\s+ref|ref\s*no|refno|rrn).*$"""), "")
            .replace(Regex("""[.,\-_/]+$"""), "")
            .trim()

        // Explicitly check for generic noise tokens that shouldn't serve as a person/merchant name alone
        val noiseTokens = setOf(
            "UPI", "UPI TRANSFER", "TRANSFER", "BANK", "ACCOUNT", "A/C", "VPA", "REF", "REFNO",
            "IMPS", "NEFT", "RTGS", "PAYMENT", "PAYMENT TO", "PAID VIA UPI", "DEBIT", "DEBITED", "CR", "DR"
        )
        val upperStripped = stripped.uppercase(Locale.US)
        if (noiseTokens.contains(upperStripped) ||
            upperStripped.startsWith("UPI TRANSFER") ||
            upperStripped.startsWith("UPI-") ||
            stripped.matches(Regex("""^(?i)(?:upi\s+)?transfer(?:\s*\(.*\))?$"""))
        ) {
            return ""
        }

        // If stripped is empty or just generic word
        if (stripped.isBlank() || stripped.equals("Deposited", ignoreCase = true) || stripped.equals("Credited", ignoreCase = true) || stripped.equals("Debited", ignoreCase = true)) {
            val upperName = name.uppercase(Locale.US)
            return when {
                upperName.contains("ICICI") -> "ICICI Bank"
                upperName.contains("HDFC") -> "HDFC Bank"
                upperName.contains("SBI") -> "SBI"
                upperName.contains("AXIS") -> "Axis Bank"
                upperName.contains("KOTAK") -> "Kotak Bank"
                upperName.contains("PAYTM") -> "Paytm"
                else -> ""
            }
        }

        // 3. Format words: Title Case for regular words, preserve uppercase for short acronyms
        val acronyms = setOf("ICICI", "HDFC", "SBI", "PNB", "BOB", "UPI", "ATM", "POS", "VPA", "NEFT", "RTGS", "IMPS", "LTD", "PVT", "LLP")
        return stripped
            .split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                if (word.contains("@")) {
                    word.lowercase(Locale.US)
                } else {
                    val upperWord = word.uppercase(Locale.US)
                    if (acronyms.contains(upperWord) || (word.length <= 4 && word.all { it.isLetter() } && word.all { it.isUpperCase() })) {
                        upperWord
                    } else {
                        word.lowercase(Locale.US).replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
                    }
                }
            }
    }

    /**
     * Maps merchant name or transaction text to Vaulta's predefined categories.
     */
    fun mapCategory(merchant: String?, fullText: String, type: String): String {
        val text = "${merchant ?: ""} $fullText".lowercase(Locale.US)

        return when {
            // Food & Dining
            listOf("swiggy", "zomato", "mcdonald", "kfc", "starbucks", "domino", "uber eats",
                "doordash", "restaurant", "cafe", "burger", "pizza", "bakery", "diner", "subway",
                "taco", "chipotle", "chai point", "food", "dining", "barista").any { text.contains(it) } -> "Food"

            // Grocery
            listOf("blinkit", "zepto", "instamart", "walmart", "target", "groceries", "grocery",
                "supermarket", "mart", "bigbasket", "costco", "trader joe", "whole foods",
                "safeway", "tesco", "carrefour", "spencer").any { text.contains(it) } -> "Grocery"

            // Transport
            listOf("uber", "ola", "lyft", "grab", "taxi", "cab", "metro", "fuel", "petrol",
                "diesel", "shell", "gas station", "irctc", "transit", "parking", "train",
                "bus", "toll", "fastag", "chevron", "bp").any { text.contains(it) } -> "Transport"

            // Shopping
            listOf("amazon", "flipkart", "myntra", "ebay", "zara", "h&m", "shop", "retail",
                "store", "aliexpress", "etsy", "nike", "adidas", "apple store", "clothing",
                "fashion", "ajio", "nykaa").any { text.contains(it) } -> "Shopping"

            // Utilities & Bills
            listOf("electric", "water", "gas", "electricity", "broadband", "wifi", "utility",
                "utilities", "billdesk", "airtel", "jio", "vi", "recharge", "telecom", "power",
                "bill", "postpaid", "prepaid", "bescom", "tneb").any { text.contains(it) } -> "Utilities"

            // Entertainment
            listOf("netflix", "spotify", "youtube", "hotstar", "hulu", "disney", "prime video",
                "cinema", "movie", "bookmyshow", "steam", "playstation", "xbox", "nintendo",
                "pvr", "inox").any { text.contains(it) } -> "Entertainment"

            // Healthcare
            listOf("pharmacy", "hospital", "clinic", "apollo", "1mg", "medical", "medicine",
                "doctor", "dental", "walgreens", "cvs", "chemist", "pharmeasy").any { text.contains(it) } -> "Healthcare"

            // Income Specifics
            type == "Income" && listOf("salary", "payroll", "wage", "stipend").any { text.contains(it) } -> "Salary"
            type == "Income" && listOf("freelance", "upwork", "fiverr").any { text.contains(it) } -> "Freelance"
            type == "Income" && listOf("dividend", "interest", "stock", "mutual fund").any { text.contains(it) } -> "Investments"
            type == "Income" && listOf("cashback", "reward").any { text.contains(it) } -> "Other Income"

            // Fallback
            type == "Income" -> "Other Income"
            else -> "Other Expenses"
        }
    }
}
