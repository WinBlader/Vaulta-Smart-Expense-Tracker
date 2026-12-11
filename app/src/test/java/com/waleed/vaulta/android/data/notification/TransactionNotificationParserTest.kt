package com.waleed.vaulta.android.data.notification

import com.waleed.vaulta.android.data.CurrencyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TransactionNotificationParserTest {

    @Before
    fun setUp() {
        TransactionDeduplicator.clear()
    }

    // ============================================================
    // 1. SMS-Only Package Filtering Tests (Reject Chat / Social Apps)
    // ============================================================

    @Test
    fun testChatAndSocialAppsAreStrictlyIgnored() {
        val nonSmsPackages = listOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.telegram.plus",
            "com.instagram.android",
            "com.discord",
            "com.snapchat.android",
            "com.facebook.orca",
            "com.facebook.katana",
            "com.slack",
            "com.twitter.android",
            "com.viber.voip",
            "com.skype.raider",
            "com.unknown.randomchat"
        )

        for (pkg in nonSmsPackages) {
            val result = TransactionNotificationParser.parse(
                packageName = pkg,
                title = "Incoming Message",
                text = "Paid Rs. 500 to Swiggy from A/c XX1234"
            )
            assertNull("Expected notification from $pkg to be strictly ignored", result)
        }
    }

    @Test
    fun testDefaultSmsPackageIsDynamicallyAllowed() {
        val customOemSms = "com.custom.oem.messaging"

        // When custom package is NOT the default SMS package, it is rejected
        val rejected = TransactionNotificationParser.parse(
            packageName = customOemSms,
            title = "Bank Alert",
            text = "Rs. 500.00 debited from A/c XX1234 on 24-Nov-26. Info: Swiggy. Avl Bal: Rs 12,000.00",
            defaultSmsPackage = null
        )
        assertNull(rejected)

        // When custom package IS configured as the active system default SMS package, it is accepted
        val accepted = TransactionNotificationParser.parse(
            packageName = customOemSms,
            title = "Bank Alert",
            text = "Rs. 500.00 debited from A/c XX1234 on 24-Nov-26. Info: Swiggy. Avl Bal: Rs 12,000.00",
            defaultSmsPackage = customOemSms
        )
        assertNotNull(accepted)
        assertEquals(500.0, accepted!!.amount, 0.01)
        assertEquals("Expense", accepted.type)
    }

    @Test
    fun testStandardAllowedSmsPackagesAreAccepted() {
        val allowedSmsPackages = listOf(
            "com.google.android.apps.messaging",
            "com.android.mms",
            "com.samsung.android.messaging",
            "com.miui.mms",
            "com.oneplus.mms",
            "com.oppo.mms",
            "com.coloros.mms",
            "com.vivo.message",
            "com.microsoft.android.smsorganizer",
            "com.motorola.messaging"
        )

        for (pkg in allowedSmsPackages) {
            assertTrue("Expected $pkg to be recognized as an authorized SMS app",
                TransactionNotificationParser.isSmsPackage(pkg)
            )
        }
    }

    // ============================================================
    // 2. Casual Chat / Non-Financial Text Elimination Tests
    // ============================================================

    @Test
    fun testCasualSmsMessagesWithoutFinancialContextAreIgnored() {
        val casualMessages = listOf(
            "Hey bro, do you have 500 credit on your phone?",
            "I need 20 dollars credit to play the game.",
            "Can you lend me 50 bucks debit?",
            "Your credit score is 750, check your report online.",
            "Get flat 50% off on your next credit card purchase!",
            "You have earned 100 bonus credit points today.",
            "Hey buddy, check out this 500 rupee movie ticket.",
            "Thanks for the 200 credits in the arcade."
        )

        for (msg in casualMessages) {
            val result = TransactionNotificationParser.parse(
                packageName = "com.google.android.apps.messaging",
                title = "Friend",
                text = msg
            )
            assertNull("Expected casual message '$msg' to be rejected", result)
        }
    }

    // ============================================================
    // 3. Real-World Indian Bank & Payment SMS Alerts
    // ============================================================

    @Test
    fun testStandardIndianBankSmsFormats() {
        // Rs. 500.00 debited from A/c XX1234
        val res1 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Alert",
            text = "Rs. 500.00 debited from A/c XX1234 on 23-Nov-26. Info: Swiggy. Avl Bal: Rs 12,000.00"
        )
        assertNotNull(res1)
        assertEquals("Expense", res1!!.type)
        assertEquals(500.0, res1.amount, 0.01)
        assertEquals("Food", res1.category)

        // INR 1,250.00 credited to A/c
        val res2 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Alert",
            text = "INR 1,250.00 credited to A/c XX4321 by transfer from Rahul. Avl bal: INR 15,000.00"
        )
        assertNotNull(res2)
        assertEquals("Income", res2!!.type)
        assertEquals(1250.0, res2.amount, 0.01)

        // Sent Rs.250 to Merchant via UPI
        val res3 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Google Pay SMS",
            text = "Sent Rs.250 to Chai Point via UPI from A/c XX1234"
        )
        assertNotNull(res3)
        assertEquals("Expense", res3!!.type)
        assertEquals(250.0, res3.amount, 0.01)
        assertEquals("Food", res3.category)
        assertTrue(res3.title.contains("Chai Point", ignoreCase = true))

        // Paid ₹180.00 to Zomato
        val res4 = TransactionNotificationParser.parse(
            packageName = "com.samsung.android.messaging",
            title = "PhonePe SMS",
            text = "Paid ₹180.00 to Zomato using UPI"
        )
        assertNotNull(res4)
        assertEquals("Expense", res4!!.type)
        assertEquals(180.0, res4.amount, 0.01)
        assertEquals("Food", res4.category)
        assertTrue(res4.title.contains("Zomato", ignoreCase = true))

        // Acct XX987 debited with INR 450.00
        val res5 = TransactionNotificationParser.parse(
            packageName = "com.android.mms",
            title = "Axis Bank",
            text = "Acct XX987 debited with INR 450.00 on 23-Nov-26 at McDonald. Avl Bal: INR 8,400.00"
        )
        assertNotNull(res5)
        assertEquals("Expense", res5!!.type)
        assertEquals(450.0, res5.amount, 0.01)
        assertEquals("Food", res5.category)

        // Received Rs 1000 from ...
        val res6 = TransactionNotificationParser.parse(
            packageName = "com.microsoft.android.smsorganizer",
            title = "Paytm SMS",
            text = "Received Rs 1000 from Priya via UPI in your A/c XX99"
        )
        assertNotNull(res6)
        assertEquals("Income", res6!!.type)
        assertEquals(1000.0, res6.amount, 0.01)

        // Debited by Rs 99
        val res7 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "SBI",
            text = "A/c *8901 is debited by Rs 99.00 on 23-Nov-26 at Netflix. Avl Bal: Rs 4,500.00"
        )
        assertNotNull(res7)
        assertEquals("Expense", res7!!.type)
        assertEquals(99.0, res7.amount, 0.01)
        assertEquals("Entertainment", res7.category)

        // Spent Rs. 1,499 on HDFC Card
        val res8 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "HDFC Bank",
            text = "Spent Rs. 1,499 on HDFC Card ending 1234 at Amazon Retail on 23-Nov-26."
        )
        assertNotNull(res8)
        assertEquals("Expense", res8!!.type)
        assertEquals(1499.0, res8.amount, 0.01)
        assertEquals("Shopping", res8.category)
        assertTrue(res8.title.contains("Amazon", ignoreCase = true))
    }

    @Test
    fun testHdfcBankDebitSms() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "HDFC Bank",
            text = "HDFC Bank: Rs 1,450.00 debited from a/c **1234 on 22-11-26 at SWIGGY. Avl bal: Rs 25,600.50"
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(1450.0, result.amount, 0.01)
        assertEquals("Food", result.category)
        assertTrue(result.title.contains("Swiggy", ignoreCase = true))
    }

    @Test
    fun testIciciBankDebitSms() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "ICICI Bank",
            text = "Dear Customer, your ICICI Bank Acc XX567 is debited for INR 2,999.00 on 22-Nov-26. Info: Amazon Retail. Avl Bal: INR 15,200.00"
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(2999.0, result.amount, 0.01)
        assertEquals("Shopping", result.category)
        assertTrue(result.title.contains("Amazon", ignoreCase = true))
    }

    @Test
    fun testSbiBankDebitSms() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.android.mms",
            title = "SBI Bank",
            text = "Dear SBI User, A/c *8901 debited by Rs. 350.00 on 22Nov26 transfer to Uber. Avl Bal Rs 4,500.00"
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(350.0, result.amount, 0.01)
        assertEquals("Transport", result.category)
        assertTrue(result.title.contains("Uber", ignoreCase = true))
    }

    @Test
    fun testKotakBankDebitSms() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Kotak Bank",
            text = "Sent Rs. 650.00 from Kotak Bank A/c 9876 to Blinkit on 23-11-2026. Ref no: 8493021."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(650.0, result.amount, 0.01)
        assertEquals("Grocery", result.category)
    }

    @Test
    fun testNaviLimitedCreditSms() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "ICICI Bank",
            text = "NAVI LIMITED Deposited IN YOUR ICICI BANK Account XX123 INR 5,000.00 on 23-Nov-26. Avl Bal: INR 25,000.00"
        )
        assertNotNull(result)
        assertEquals("Income", result!!.type)
        assertEquals(5000.0, result.amount, 0.01)
    }

    @Test
    fun testJnKBankCreditSalarySms() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.samsung.android.messaging",
            title = "J&K Bank",
            text = "J&K Bank: Rs 50,000.00 credited to your A/c XX4321 on 22-11-2026 by Salary. Avl Bal Rs 52,100.00"
        )
        assertNotNull(result)
        assertEquals("Income", result!!.type)
        assertEquals(50000.0, result.amount, 0.01)
        assertEquals("Salary", result.category)
    }

    // ============================================================
    // 4. OTP Disclaimer Tolerance (Must NOT reject real transaction)
    // ============================================================

    @Test
    fun testSmsWithBankOtpDisclaimerIsNotRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "SBI",
            text = "Dear Customer, Rs.500.00 has been debited from account **1234 on 23-11-2026. Info: Swiggy. Bank never asks for OTP or PIN. Never share with anyone."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(500.0, result.amount, 0.01)
        assertEquals("Food", result.category)
    }

    @Test
    fun testSmsWithReferenceAndUtrNumbers() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "HDFC Bank",
            text = "INR 2,400.00 debited from A/c XX4567 on 23-Nov-26 to Zomato. Ref: UPI/234901823/UTR 987654. Do not share password."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(2400.0, result.amount, 0.01)
        assertEquals("Food", result.category)
    }

    // ============================================================
    // 5. Multi-Field Extraction (BigText, SubText, TextLines)
    // ============================================================

    @Test
    fun testExtractionFromBigTextAndTextLines() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "ICICI Bank",
            text = "1 new message",
            bigText = "Dear Customer, your ICICI Bank Acc XX567 is debited for INR 1,200.00 on 23-Nov-26. Info: Apollo Pharmacy.",
            textLines = "ICICI Bank: debited for INR 1,200.00 at Apollo Pharmacy"
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(1200.0, result.amount, 0.01)
        assertEquals("Healthcare", result.category)
    }

    // ============================================================
    // 6. Global Multi-Currency Bank SMS Alerts
    // ============================================================

    @Test
    fun testChaseUsdAlert() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Chase Bank",
            text = "Chase: You made a $42.50 purchase at STARBUCKS with card ending 1234."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(42.50, result.amount, 0.01)
        assertEquals("USD", result.currencyCode)
        assertEquals("Food", result.category)
        assertTrue(result.title.contains("Starbucks", ignoreCase = true))
    }

    @Test
    fun testRevolutEurAlertWithEuropeanComma() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Revolut SMS",
            text = "Revolut: You spent €19,99 at Spotify from your card."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(19.99, result.amount, 0.01)
        assertEquals("EUR", result.currencyCode)
        assertEquals("Entertainment", result.category)
        assertTrue(result.title.contains("Spotify", ignoreCase = true))
    }

    @Test
    fun testMonzoGbpAlert() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Monzo SMS",
            text = "Monzo: £85.00 spent at Tesco from account ending in 4321."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(85.0, result.amount, 0.01)
        assertEquals("GBP", result.currencyCode)
        assertEquals("Grocery", result.category)
        assertTrue(result.title.contains("Tesco", ignoreCase = true))
    }

    @Test
    fun testWiseAedTransferAlert() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Wise SMS",
            text = "Wise: You sent 150.75 AED to Ahmed from your account."
        )
        assertNotNull(result)
        assertEquals("Expense", result!!.type)
        assertEquals(150.75, result.amount, 0.01)
        assertEquals("AED", result.currencyCode)
        assertTrue(result.title.contains("Ahmed", ignoreCase = true))
    }

    @Test
    fun testPayPalIncomeAlert() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "PayPal SMS",
            text = "PayPal: You received $120.00 USD from Client LLC in your balance."
        )
        assertNotNull(result)
        assertEquals("Income", result!!.type)
        assertEquals(120.0, result.amount, 0.01)
        assertEquals("USD", result.currencyCode)
        assertTrue(result.title.contains("Client LLC", ignoreCase = true))
    }

    // ============================================================
    // 7. Balance Exclusion Tests (Avl Bal must NOT override amount)
    // ============================================================

    @Test
    fun testBalanceExclusionDoesNotOverrideTransactionAmount() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Alert",
            text = "Acct XX1234 debited by Rs 150.00. Avl Bal: Rs 45,000.00"
        )
        assertNotNull(result)
        assertEquals(150.0, result!!.amount, 0.01)
    }

    @Test
    fun testBalanceExclusionWithMultipleBalances() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "HDFC Bank",
            text = "Dear Customer, INR 520.00 debited from A/c XX9900 on 22-11-26. Total Available Balance is INR 88,320.50."
        )
        assertNotNull(result)
        assertEquals(520.0, result!!.amount, 0.01)
    }

    // ============================================================
    // 8. Noise, Scam, OTP, Declined & Balance-Only Rejections
    // ============================================================

    @Test
    fun testPureOtpMessageIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank OTP",
            text = "Your OTP for transaction of Rs 500 at Amazon is 492011. Do not share with anyone."
        )
        assertNull(result)
    }

    @Test
    fun testDeclinedTransactionIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Chase Alert",
            text = "Your transaction of $45.00 at Walmart was declined due to insufficient funds."
        )
        assertNull(result)
    }

    @Test
    fun testFailedPaymentIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "PhonePe SMS",
            text = "Payment of ₹1,000 to John failed. Amount if deducted will be refunded to your account."
        )
        assertNull(result)
    }

    @Test
    fun testPaymentRequestIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Venmo SMS",
            text = "Jane Doe has requested $25.00 from you on Venmo."
        )
        assertNull(result)
    }

    @Test
    fun testAutopayMandateIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Mandate",
            text = "Autopay mandate created for Rs 499 on your A/c XX1234."
        )
        assertNull(result)
    }

    @Test
    fun testPromotionalMarketingIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Paytm Offers",
            text = "Win up to ₹500 cashback on your next recharge! Apply now."
        )
        assertNull(result)
    }

    @Test
    fun testBalanceOnlyAlertIsRejected() {
        val result = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "SBI Bank",
            text = "Your available balance in A/c XX1234 is Rs. 15,000.00."
        )
        assertNull(result)
    }

    // ============================================================
    // 9. Deduplication & Contradictory Credit/Debit Suppression Tests
    // ============================================================

    @Test
    fun testIncomingP2pTransferPaidYouIsClassifiedAsIncomeAndCleansTitle() {
        val res1 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "UPI Alert",
            text = "AJAZ Ahmad WANI paid you ₹101.00 via UPI"
        )
        assertNotNull(res1)
        assertEquals("Income", res1!!.type)
        assertEquals(101.0, res1.amount, 0.01)
        assertTrue(res1.title.contains("AJAZ Ahmad WANI", ignoreCase = true))
        assertFalse(res1.title.contains("paid you", ignoreCase = true))

        val res2 = TransactionNotificationParser.parse(
            packageName = "com.samsung.android.messaging",
            title = "AJAZ Ahmad WANI Paid You 101.00",
            text = "AJAZ Ahmad WANI paid you 101.00 via UPI"
        )
        assertNotNull(res2)
        assertEquals("Income", res2!!.type)
        assertEquals(101.0, res2.amount, 0.01)
        assertTrue(res2.title.contains("AJAZ Ahmad WANI", ignoreCase = true))
        assertFalse(res2.title.contains("paid you", ignoreCase = true))
    }

    @Test
    fun testIncomingP2pSentYouAndReceivedFromClassifiedAsIncome() {
        val res1 = TransactionNotificationParser.parse(
            packageName = "com.samsung.android.messaging",
            title = "UPI SMS",
            text = "AJAZ Ahmad WANI sent you Rs. 101.00 via UPI"
        )
        assertNotNull(res1)
        assertEquals("Income", res1!!.type)
        assertEquals(101.0, res1.amount, 0.01)
        assertTrue(res1.title.contains("AJAZ Ahmad WANI", ignoreCase = true))

        val res2 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Bank Alert",
            text = "Received Rs. 101.00 from AJAZ Ahmad WANI on 23-Nov-26. Avl Bal: Rs 5,000.00"
        )
        assertNotNull(res2)
        assertEquals("Income", res2!!.type)
        assertEquals(101.0, res2.amount, 0.01)
        assertTrue(res2.title.contains("AJAZ Ahmad WANI", ignoreCase = true))

        val res3 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "SBI",
            text = "Rs. 101.00 credited to your account XX1234 by transfer from AJAZ Ahmad WANI"
        )
        assertNotNull(res3)
        assertEquals("Income", res3!!.type)
        assertEquals(101.0, res3.amount, 0.01)
        assertTrue(res3.title.contains("AJAZ Ahmad WANI", ignoreCase = true))
    }

    @Test
    fun testOutgoingDebitSentToAndPaidToClassifiedAsExpense() {
        val res1 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "UPI SMS",
            text = "Paid Rs. 101.00 to AJAZ Ahmad WANI via UPI"
        )
        assertNotNull(res1)
        assertEquals("Expense", res1!!.type)
        assertEquals(101.0, res1.amount, 0.01)
        assertTrue(res1.title.contains("AJAZ Ahmad WANI", ignoreCase = true))

        val res2 = TransactionNotificationParser.parse(
            packageName = "com.android.mms",
            title = "Bank SMS",
            text = "You paid Rs. 101.00 to AJAZ Ahmad WANI from A/c XX1234"
        )
        assertNotNull(res2)
        assertEquals("Expense", res2!!.type)
        assertEquals(101.0, res2.amount, 0.01)

        val res3 = TransactionNotificationParser.parse(
            packageName = "com.samsung.android.messaging",
            title = "PhonePe SMS",
            text = "Sent Rs. 101.00 to AJAZ Ahmad WANI using UPI"
        )
        assertNotNull(res3)
        assertEquals("Expense", res3!!.type)
        assertEquals(101.0, res3.amount, 0.01)

        val res4 = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "HDFC Bank",
            text = "Rs. 101.00 debited from A/c XX1234 to AJAZ Ahmad WANI on 23-Nov-26"
        )
        assertNotNull(res4)
        assertEquals("Expense", res4!!.type)
        assertEquals(101.0, res4.amount, 0.01)
    }

    @Test
    fun testContradictoryCreditAndDebitDeduplicationWithinWindow() {
        val now = 1000000000L

        // 1. First event: Bank SMS informs Income ₹101 from AJAZ Ahmad WANI
        val isFirstDuplicate = TransactionDeduplicator.isDuplicate(101.0, "Income", "AJAZ Ahmad WANI", now)
        assertFalse(isFirstDuplicate)

        // 2. Second event: Duplicate alert arrives 2s later
        val isDuplicateIncome = TransactionDeduplicator.isDuplicate(101.0, "Income", "AJAZ Ahmad WANI", now + 2_000L)
        assertTrue(isDuplicateIncome)

        // 3. Third event: Contradictory entry (Expense ₹101 for same person within 25s) is rejected
        val isContradictoryExpense = TransactionDeduplicator.isDuplicate(101.0, "Expense", "AJAZ Ahmad WANI", now + 4_000L)
        assertTrue(isContradictoryExpense)

        // 4. Different merchant for the same amount ₹101 is NOT duplicate
        val isDifferentMerchantDuplicate = TransactionDeduplicator.isDuplicate(101.0, "Expense", "Zomato", now + 6_000L)
        assertFalse(isDifferentMerchantDuplicate)

        // 5. Same AJAZ Ahmad WANI after the 25-second window (> 25_000ms) is allowed
        val isAfterWindowDuplicate = TransactionDeduplicator.isDuplicate(101.0, "Income", "AJAZ Ahmad WANI", now + 26_000L)
        assertFalse(isAfterWindowDuplicate)
    }

    @Test
    fun testTightDeduplicationEngine() {
        val now = 1000000000L

        // First notification: Bank SMS for Rs 250 at Swiggy
        val isFirstDuplicate = TransactionDeduplicator.isDuplicate(250.0, "Expense", "Swiggy", now)
        assertFalse(isFirstDuplicate)

        // Second notification: Duplicate SMS alert 3 seconds later for same Rs 250 at Swiggy -> duplicate!
        val isSecondDuplicate = TransactionDeduplicator.isDuplicate(250.0, "Expense", "Swiggy", now + 3_000L)
        assertTrue(isSecondDuplicate)

        // Third notification: Same Rs 250, but at Chai Point 5 seconds later -> NOT a duplicate!
        val isDifferentMerchantDuplicate = TransactionDeduplicator.isDuplicate(250.0, "Expense", "Chai Point", now + 5_000L)
        assertFalse(isDifferentMerchantDuplicate)

        // Fourth notification: Same Swiggy Rs 250, but 30 seconds later (> 25s window) -> NOT a duplicate!
        val isAfterWindowDuplicate = TransactionDeduplicator.isDuplicate(250.0, "Expense", "Swiggy", now + 30_000L)
        assertFalse(isAfterWindowDuplicate)
    }

    // ============================================================
    // 10. Indian UPI & Bank Outgoing Debit / Dual-Keyword Tests (v1.5.15)
    // ============================================================

    @Test
    fun testUpiAppOutgoingDebitsWithoutWordDebited() {
        val gpay = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Paid ₹250.00 to Zomato"
        )
        assertNotNull(gpay)
        assertEquals("Expense", gpay!!.type)
        assertEquals(250.0, gpay.amount, 0.01)
        assertTrue(gpay.title.contains("Zomato", ignoreCase = true))

        val phonepe = TransactionNotificationParser.parse(
            packageName = "com.phonepe.app",
            title = "PhonePe",
            text = "You paid ₹1,200 to Rahul Sharma"
        )
        assertNotNull(phonepe)
        assertEquals("Expense", phonepe!!.type)
        assertEquals(1200.0, phonepe.amount, 0.01)
        assertEquals("Paid to Rahul Sharma", phonepe.title)

        val paytm = TransactionNotificationParser.parse(
            packageName = "net.one97.paytm",
            title = "Paytm",
            text = "Sent Rs. 500 to 9876543210@ybl"
        )
        assertNotNull(paytm)
        assertEquals("Expense", paytm!!.type)
        assertEquals(500.0, paytm.amount, 0.01)
        assertEquals("Paid to 9876543210@ybl", paytm.title)
    }

    @Test
    fun testDualKeywordBankDebitAndCreditedToMerchantClassifiedAsExpense() {
        val dualKeywordVpa = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "Axis Bank",
            text = "Your A/c XX4321 is debited by Rs.450.00 and credited to MERCHANT@okaxis"
        )
        assertNotNull(dualKeywordVpa)
        assertEquals("Expense", dualKeywordVpa!!.type)
        assertEquals(450.0, dualKeywordVpa.amount, 0.01)

        val dualKeywordMerchant = TransactionNotificationParser.parse(
            packageName = "com.android.mms",
            title = "SBI",
            text = "Your A/c XX1234 is debited for Rs.500.00 and credited to Zomato"
        )
        assertNotNull(dualKeywordMerchant)
        assertEquals("Expense", dualKeywordMerchant!!.type)
        assertEquals(500.0, dualKeywordMerchant.amount, 0.01)
        assertTrue(dualKeywordMerchant.title.contains("Zomato", ignoreCase = true))

        val creditCardPurchase = TransactionNotificationParser.parse(
            packageName = "com.snapwork.hdfc",
            title = "HDFC Bank",
            text = "HDFC Credit Card: Purchase of Rs 1,200 at Amazon"
        )
        assertNotNull(creditCardPurchase)
        assertEquals("Expense", creditCardPurchase!!.type)
        assertEquals(1200.0, creditCardPurchase.amount, 0.01)
    }

    @Test
    fun testIndianIncomingCreditsClassifiedAsIncome() {
        val uPiCredit = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Received ₹1,500 from Asra Wani"
        )
        assertNotNull(uPiCredit)
        assertEquals("Income", uPiCredit!!.type)
        assertEquals(1500.0, uPiCredit.amount, 0.01)
        assertEquals("Received from Asra Wani", uPiCredit.title)

        val bankCredit = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "J&K Bank",
            text = "Rs 2000.00 credited to your A/c XX4321"
        )
        assertNotNull(bankCredit)
        assertEquals("Income", bankCredit!!.type)
        assertEquals(2000.0, bankCredit.amount, 0.01)
    }

    @Test
    fun testRequestsOtpsAndFailedPaymentsAreIgnored() {
        assertNull(
            TransactionNotificationParser.parse(
                packageName = "com.google.android.apps.nbu.paisa.user",
                title = "Google Pay",
                text = "Rahul requested ₹500"
            )
        )
        assertNull(
            TransactionNotificationParser.parse(
                packageName = "com.google.android.apps.messaging",
                title = "HDFC Bank",
                text = "OTP is 482910 for txn of Rs 500 on A/c XX1234"
            )
        )
        assertNull(
            TransactionNotificationParser.parse(
                packageName = "com.phonepe.app",
                title = "PhonePe",
                text = "Payment of ₹300 failed"
            )
        )
        assertNull(
            TransactionNotificationParser.parse(
                packageName = "com.google.android.apps.messaging",
                title = "SBI",
                text = "Approve payment of ₹999 for A/c XX1234"
            )
        )
    }

    @Test
    fun testDebitFallbackTitlesWhenNoPayeePresent() {
        val upiFallback = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Paid ₹150.00 via UPI Ref 123456"
        )
        assertNotNull(upiFallback)
        assertEquals("Expense", upiFallback!!.type)
        assertEquals("Paid via UPI", upiFallback.title)

        val bankFallback = TransactionNotificationParser.parse(
            packageName = "com.xiaomi.midrop",
            title = "Messages",
            text = "A/c XX1234 is debited by Rs.200.00 Ref 998877"
        )
        assertNotNull(bankFallback)
        assertEquals("Expense", bankFallback!!.type)
        assertEquals("Bank Debit", bankFallback.title)
    }

    // ============================================================
    // 11. Sub-₹500 UPI, Bank Email & Cross-Channel Dedup Tests (v1.5.16)
    // ============================================================

    @Test
    fun testSub500UpiNotificationsWithoutAccountNumber() {
        val metro = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Paid ₹85 to Metro Station"
        )
        assertNotNull(metro)
        assertEquals("Expense", metro!!.type)
        assertEquals(85.0, metro.amount, 0.01)
        assertTrue(metro.title.contains("Metro Station", ignoreCase = true))

        val chai = TransactionNotificationParser.parse(
            packageName = "com.phonepe.app",
            title = "PhonePe",
            text = "Paid ₹120 to Chai Point"
        )
        assertNotNull(chai)
        assertEquals("Expense", chai!!.type)
        assertEquals(120.0, chai.amount, 0.01)

        val moneySent = TransactionNotificationParser.parse(
            packageName = "net.one97.paytm",
            title = "Paytm",
            text = "Money sent: ₹80"
        )
        assertNotNull(moneySent)
        assertEquals("Expense", moneySent!!.type)
        assertEquals(80.0, moneySent.amount, 0.01)

        val smallCredit = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Received ₹150 from Asra"
        )
        assertNotNull(smallCredit)
        assertEquals("Income", smallCredit!!.type)
        assertEquals(150.0, smallCredit.amount, 0.01)
    }

    @Test
    fun testBankTransactionEmailNotificationIsParsed() {
        val iciciEmail = TransactionNotificationParser.parse(
            packageName = "com.google.android.gm",
            title = "ICICI Bank",
            text = "Dear Customer, your ICICI Bank Account XX123 is debited with INR 240.00 on 07-Jan-27 towards UPI/swiggy@icici"
        )
        assertNotNull(iciciEmail)
        assertEquals("Expense", iciciEmail!!.type)
        assertEquals(240.0, iciciEmail.amount, 0.01)
        assertEquals("Food", iciciEmail.category)
        assertTrue(iciciEmail.title.contains("swiggy", ignoreCase = true))
    }

    @Test
    fun testBankEStatementPromoAndPersonalEmailsAreIgnored() {
        // Monthly e-statement email from bank must be ignored
        assertNull(
            TransactionNotificationParser.parse(
                packageName = "com.google.android.gm",
                title = "ICICI Bank",
                text = "Your Monthly e-Statement for INR 12,450.00 is ready"
            )
        )
        // Personal non-bank email mentioning currency must be ignored
        assertNull(
            TransactionNotificationParser.parse(
                packageName = "com.microsoft.office.outlook",
                title = "Alex",
                text = "Hey, paid ₹250 for lunch earlier"
            )
        )
    }

    @Test
    fun testCrossChannel3MinuteBucketAndRefExtraction() {
        val bucket1Time = 180_000L * 1000L + 10_000L
        val sameBucketLater = bucket1Time + 45_000L
        val nextBucketTime = bucket1Time + 200_000L // > 3 minutes later

        val gpayKey = NotificationReplayGuard.buildCrossChannelKey(250.0, "Expense", bucket1Time)
        val emailKey = NotificationReplayGuard.buildCrossChannelKey(250.0, "Expense", sameBucketLater)
        val nextBucketKey = NotificationReplayGuard.buildCrossChannelKey(250.0, "Expense", nextBucketTime)

        assertEquals(gpayKey, emailKey)
        assertFalse(gpayKey == nextBucketKey)

        val ref1 = NotificationReplayGuard.extractTransactionRefId("Debited INR 250 Ref No 928374651")
        val ref2 = NotificationReplayGuard.extractTransactionRefId("Debited INR 250 UTR 112233445")
        val ref3 = NotificationReplayGuard.extractTransactionRefId("UPI/123456789012/AJAZ")
        assertEquals("928374651", ref1)
        assertEquals("112233445", ref2)
        assertEquals("123456789012", ref3)
    }

    // ============================================================
    // 12. Three-Layer Cross-Channel Deduplication Tests (v1.5.17)
    // ============================================================

    @Test
    fun testCrossChannelGpayThenSmsOrGmailWithin5MinutesLogsOnlyOnce() {
        val tracker = AutoTransactionDedupTracker()
        val t0 = 1_700_000_000_000L

        // 1. GPay credit notification: "AJAZ Ahmad paid you ₹295"
        val gpayParsed = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "AJAZ Ahmad paid you ₹295",
            postTime = t0
        )
        assertNotNull(gpayParsed)
        assertEquals("Income", gpayParsed!!.type)
        assertEquals(295.0, gpayParsed.amount, 0.01)

        assertFalse(tracker.isDuplicate(gpayParsed.amount, gpayParsed.type, utr = null, nowMs = t0))
        tracker.recordLoggedTransaction(gpayParsed.amount, gpayParsed.type, utr = null, nowMs = t0)

        // 2. 15 seconds later: Bank SMS / Gmail alert arrives for the exact same Rs. 295.00 credit
        val smsTime = t0 + 15_000L
        val smsParsed = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "HDFC Bank",
            text = "Rs. 295.00 credited to A/c XX123 on 08-Dec-26. Ref No 412345678901",
            postTime = smsTime
        )
        assertNotNull(smsParsed)
        assertEquals("Income", smsParsed!!.type)
        assertEquals(295.0, smsParsed.amount, 0.01)

        val utr = NotificationReplayGuard.extractTransactionRefId("Rs. 295.00 credited to A/c XX123 on 08-Dec-26. Ref No 412345678901")
        assertTrue(
            "Expected SMS/Gmail alert 15s after GPay credit to be suppressed as duplicate",
            tracker.isDuplicate(smsParsed.amount, smsParsed.type, utr = utr, nowMs = smsTime)
        )
    }

    @Test
    fun testUpdatedOrRepostedNotificationWithin2SecondsLogsOnlyOnce() {
        val tracker = AutoTransactionDedupTracker()
        val t0 = 1_700_000_000_000L

        val initial = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "AJAZ Ahmad paid you ₹295.00",
            postTime = t0
        )
        assertNotNull(initial)
        assertFalse(tracker.isDuplicate(initial!!.amount, initial.type, nowMs = t0))
        tracker.recordLoggedTransaction(initial.amount, initial.type, nowMs = t0)

        // 2 seconds later: Android updates/expands notification
        val t2s = t0 + 2_000L
        val updated = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Received ₹295.00 from AJAZ Ahmad WANI",
            bigText = "Money credited via UPI. Ref: 998877665544",
            postTime = t2s
        )
        assertNotNull(updated)
        assertTrue(
            "Updated notification 2s later must be suppressed",
            tracker.isDuplicate(updated!!.amount, updated.type, nowMs = t2s)
        )
    }

    @Test
    fun testDistinctSameAmountPayments10MinutesApartBothLog() {
        val tracker = AutoTransactionDedupTracker()
        val t0 = 1_700_000_000_000L

        assertFalse(tracker.isDuplicate(295.0, "Income", utr = "111111111111", nowMs = t0))
        tracker.recordLoggedTransaction(295.0, "Income", utr = "111111111111", nowMs = t0)

        // 10 minutes (600,000 ms > 300,000 ms) later with a distinct transaction
        val t10Min = t0 + 600_000L
        assertFalse(
            "Distinct +295.00 payment 10 minutes later must NOT be suppressed",
            tracker.isDuplicate(295.0, "Income", utr = "222222222222", nowMs = t10Min)
        )

        // Same UTR even 2 hours later MUST still be suppressed across 24h UTR window
        val t2Hours = t0 + 2 * 60 * 60 * 1000L
        assertTrue(
            "Duplicate alert with identical UTR within 24h must be suppressed",
            tracker.isDuplicate(295.0, "Income", utr = "111111111111", nowMs = t2Hours)
        )
    }

    // ============================================================
    // 13. Strict Anti-Promo, International Banks/UPIs & 178 Currencies (v1.5.20)
    // ============================================================

    @Test
    fun testPromotionalMoneyNotificationsAndSmsAreRejected() {
        val promos = listOf(
            Triple("com.google.android.apps.nbu.paisa.user", "Google Pay", "Get ₹100 cashback on your first UPI payment today!"),
            Triple("com.phonepe.app", "PhonePe", "Unlock ₹250 reward on paying ₹500 via PhonePe Wallet"),
            Triple("net.one97.paytm", "Paytm", "Congrats! You won ₹1,000 scratch card. Claim before expiry!"),
            Triple("com.google.android.apps.messaging", "HDFCBK", "Congratulations! Pre-approved personal loan of ₹5,00,000 ready in A/c XX4321. Click link"),
            Triple("com.google.android.apps.messaging", "ICICIB", "Your ICICI credit limit has been increased to ₹3,50,000. Upgrade now!"),
            Triple("com.google.android.apps.messaging", "SBIINB", "Refer & earn ₹200 bonus for every friend you invite to YONO UPI!"),
            Triple("com.google.android.gm", "ICICI Bank", "Special offer: Enjoy 20% off up to Rs. 500 on dining using your debit card"),
            Triple("com.google.android.apps.messaging", "AXISBK", "Complete KYC immediately to unlock ₹1,500 voucher. EMI starting at Rs. 499")
        )

        for ((pkg, title, body) in promos) {
            val result = TransactionNotificationParser.parse(
                packageName = pkg,
                title = title,
                text = body
            )
            assertNull("Promotional money message must be rejected: $body", result)
        }
    }

    @Test
    fun testInternationalBankAndWalletNotificationsAreParsed() {
        val chaseDebit = TransactionNotificationParser.parse(
            packageName = "com.chase.sig.android",
            title = "Chase Alert",
            text = "You made a $42.50 purchase at Trader Joe's with card ending 8821"
        )
        assertNotNull(chaseDebit)
        assertEquals("Expense", chaseDebit!!.type)
        assertEquals(42.50, chaseDebit.amount, 0.01)
        assertEquals("USD", chaseDebit.currencyCode)

        val paypalCredit = TransactionNotificationParser.parse(
            packageName = "com.paypal.android.p2pmobile",
            title = "PayPal",
            text = "You received $120.00 USD from Sarah Jenkins"
        )
        assertNotNull(paypalCredit)
        assertEquals("Income", paypalCredit!!.type)
        assertEquals(120.0, paypalCredit.amount, 0.01)
        assertEquals("USD", paypalCredit.currencyCode)

        val revolutSpend = TransactionNotificationParser.parse(
            packageName = "com.revolut.revolut",
            title = "Revolut",
            text = "You spent €24.80 at Pret A Manger"
        )
        assertNotNull(revolutSpend)
        assertEquals("Expense", revolutSpend!!.type)
        assertEquals(24.80, revolutSpend.amount, 0.01)
        assertEquals("EUR", revolutSpend.currencyCode)

        val wiseSend = TransactionNotificationParser.parse(
            packageName = "com.transferwise.android",
            title = "Wise",
            text = "You sent 150.75 AED to Emirates Airlines"
        )
        assertNotNull(wiseSend)
        assertEquals("Expense", wiseSend!!.type)
        assertEquals(150.75, wiseSend.amount, 0.01)
        assertEquals("AED", wiseSend.currencyCode)

        val hsbcUkCredit = TransactionNotificationParser.parse(
            packageName = "com.barclays.android.barclaysmobilebanking",
            title = "Barclays",
            text = "£85.00 credited to your account from Acme Ltd"
        )
        assertNotNull(hsbcUkCredit)
        assertEquals("Income", hsbcUkCredit!!.type)
        assertEquals(85.0, hsbcUkCredit.amount, 0.01)
        assertEquals("GBP", hsbcUkCredit.currencyCode)
    }

    @Test
    fun testCurrencyManagerHas178UniqueCountryEntries() {
        val list = CurrencyManager.supportedCurrencies
        assertEquals("Supported currencies must contain 178 country options", 178, list.size)

        val uniqueKeys = list.map { "${it.code}_${it.country}" }.toSet()
        assertEquals("Every country currency entry must have a unique code+country key", 178, uniqueKeys.size)

        // Spot check India and diverse international entries
        assertTrue(list.any { it.code == "INR" && it.symbol == "₹" && it.country == "India" })
        assertTrue(list.any { it.code == "USD" && it.symbol == "$" && it.country == "United States" })
        assertTrue(list.any { it.code == "EUR" && it.symbol == "€" && it.country == "Germany" })
        assertTrue(list.any { it.code == "GBP" && it.symbol == "£" && it.country == "United Kingdom" })
        assertTrue(list.any { it.code == "JPY" && it.symbol == "¥" && it.country == "Japan" })
        assertTrue(list.any { it.code == "AED" && it.country == "United Arab Emirates" })
        assertTrue(list.any { it.code == "SAR" && it.country == "Saudi Arabia" })
        assertTrue(list.any { it.code == "NGN" && it.country == "Nigeria" })
        assertTrue(list.any { it.code == "BRL" && it.country == "Brazil" })
    }

    // ============================================================
    // 14. Debit Alert Recipient Extraction & DLT Sender Exclusion (v1.5.23)
    // ============================================================

    @Test
    fun testDltSenderIdsAreDetectedAndNeverUsedAsDebitPayee() {
        assertTrue(TransactionNotificationParser.isDltSenderHeader("AX-ICICIT-S"))
        assertTrue(TransactionNotificationParser.isDltSenderHeader("AD-ICICIT-S"))
        assertTrue(TransactionNotificationParser.isDltSenderHeader("Ax-icicit-s"))
        assertTrue(TransactionNotificationParser.isDltSenderHeader("VM-HDFCBK-S"))
        assertTrue(TransactionNotificationParser.isDltSenderHeader("ICICIT"))
        assertTrue(TransactionNotificationParser.isDltSenderHeader("ICICIB"))

        assertFalse(TransactionNotificationParser.isDltSenderHeader("Zomato"))
        assertFalse(TransactionNotificationParser.isDltSenderHeader("Chai Point"))
        assertFalse(TransactionNotificationParser.isDltSenderHeader("Al-Baik"))

        // Case 1: ICICI debit SMS with "; <Payee> credited."
        val iciciAjaz = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "AX-ICICIT-S",
            text = "ICICI Bank Acct XX123 debited for Rs 294.41 on 07-Dec-26; AJAZ AHMAD credited. UPI:634109876543."
        )
        assertNotNull(iciciAjaz)
        assertEquals("Expense", iciciAjaz!!.type)
        assertEquals(294.41, iciciAjaz.amount, 0.01)
        assertEquals("AJAZ Ahmad", iciciAjaz.rawMerchant)
        assertEquals("Paid to AJAZ Ahmad", iciciAjaz.title)

        // Case 2: ICICI debit SMS from AD-ICICIT-S with Asra Wani
        val iciciAsra = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "AD-ICICIT-S",
            text = "ICICI Bank Acct XX123 debited for Rs 1,525.37 on 07-Dec-26; ASRA WANI credited. UPI:634109876544."
        )
        assertNotNull(iciciAsra)
        assertEquals("Expense", iciciAsra!!.type)
        assertEquals(1525.37, iciciAsra.amount, 0.01)
        assertEquals("ASRA WANI", iciciAsra.rawMerchant)
        assertEquals("Paid to ASRA WANI", iciciAsra.title)

        // Case 3: HDFC SMS with "To <Merchant>"
        val hdfcZomato = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "VM-HDFCBK-S",
            text = "Amt Sent Rs.450.00 From HDFC Bank A/C *1234 To Zomato On 07-12-26 Ref 6341009911"
        )
        assertNotNull(hdfcZomato)
        assertEquals("Expense", hdfcZomato!!.type)
        assertEquals("Paid to Zomato", hdfcZomato.title)

        // Case 4: Debit SMS with NO recipient name must fall back to clean bank source, never Ax-icicit-s
        val iciciNoPayee = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "AX-ICICIT-S",
            text = "Dear Customer, Acct XX123 is debited for Rs 500.00 on 07-Dec-26. Avl Bal Rs 12,000.00"
        )
        assertNotNull(iciciNoPayee)
        assertEquals("Expense", iciciNoPayee!!.type)
        assertNull(iciciNoPayee.rawMerchant)
        assertEquals("Paid via ICICI Bank", iciciNoPayee.title)
        assertFalse(iciciNoPayee.title.contains("Ax-icicit-s", ignoreCase = true))

        // Case 5: Promo from DLT header remains blocked
        val promoFromDlt = TransactionNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "AX-ICICIT-S",
            text = "Get Rs.500 cashback on your first ICICI UPI spend today! Offer valid."
        )
        assertNull(promoFromDlt)
    }
}
