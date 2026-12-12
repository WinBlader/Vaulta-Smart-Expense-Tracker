# 💰 Vaulta — Smart Personal Finance & Expense Tracker

<p align="center">
  <img src="https://raw.githubusercontent.com/WinBlader/Vaulta-Smart-Expense-Tracker/main/app/src/main/res/drawable/ic_playstore_launcher.jpg?v=1522" width="130" alt="Vaulta Logo"/>
</p>

<p align="center">
  <strong>Take control of your personal finances with clarity, speed, and privacy.</strong><br/>
  An offline-first Android expense tracker, shared split/credit ledger, and budget manager (<code>com.waleed.vaulta.android</code>) built natively with Jetpack Compose, Material 3, Room Database, and cloud sync.<br/>
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.waleed.vaulta.android"><img src="https://img.shields.io/badge/Google%20Play-Download-00C853?style=for-the-badge&logo=google-play&logoColor=white" alt="Google Play"/></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin"/></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=android&logoColor=white" alt="Jetpack Compose"/></a>
  <a href="https://developer.android.com/training/data-storage/room"><img src="https://img.shields.io/badge/Room%20DB-Offline--First-3DDC84?style=for-the-badge&logo=sqlite&logoColor=white" alt="Room Database"/></a>
  <a href="https://supabase.com/"><img src="https://img.shields.io/badge/Supabase-Auth%20%26%20Sync-3ECF8E?style=for-the-badge&logo=supabase&logoColor=white" alt="Supabase"/></a>
  <a href="https://developer.android.com/training/dependency-injection/hilt-android"><img src="https://img.shields.io/badge/Dagger%20Hilt-2.59.2-F44336?style=for-the-badge&logo=dagger&logoColor=white" alt="Dagger Hilt"/></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue?style=for-the-badge" alt="License"/></a>
</p>

---

## 📖 Table of Contents

- [About Vaulta](#-about-vaulta)
- [Core Features](#-core-features)
- [Visual App Showcase](#-visual-app-showcase)
- [Tech Stack & Architecture](#-tech-stack--architecture)
- [Project Directory Structure](#-project-directory-structure)
- [Getting Started & Installation](#-getting-started--installation)
- [Privacy & Security](#-privacy--security)
- [License & Author](#-license--author)

---

## 📱 About Vaulta

**Vaulta** (`com.waleed.vaulta.android`) is a privacy-focused personal finance application for Android available on [Google Play](https://play.google.com/store/apps/details?id=com.waleed.vaulta.android). Built around an **offline-first architecture**, it works seamlessly with or without an internet connection—allowing you to track daily expenses and income, manage monthly budgets, split group bills, track money lent or borrowed, analyze spending trends, auto-log SMS, UPI app, banking app, and bank transaction email alerts on-device, and export formatted PDF/PNG receipts and statements.

---

## ✨ Core Features

### 1. 💸 Expense, Income & Balance Tracking
- **Fast Cash Flow Entry:** Dedicated entry screens for expenses and income with quick category presets, custom merchant/project titles, optional notes, and date selection.
- **Total & Opening Balance Control:** View live net balance computed across opening balance, income, expenses, and settled/pending credit obligations without distorting monthly spending analytics.
- **Home Screen Widget:** Resizable `4x3` Android Home Screen Widget (`Vaulta Finance Summary`, supporting both horizontal & vertical resizing with compact and expanded layouts) showing live Total Balance, Today's & Monthly expenses, Monthly Budget progress bar, `Owed to You` / `You Owe` totals, and 4 direct quick-action shortcuts (`+ Expense`, `+ Income`, `Split`, `Credit`).
- **Multi-Currency Support (178 Countries):** Switch seamlessly across **178 country currency options** (spanning Rupee, Dollar, Pound, Riyal, Dirham, Dinar, Euro, and local regional currencies) with instant country/code search from profile settings.
- **Safe Editing & Deletion:** Inspect full details, edit any record in place, or delete via swipe or long-press menu with confirmation dialogs and instant Undo support.

### 2. 🤝 Split Bills & Shared Credit / Owe Ledger
- **Group Bill Splitting:** Split bills among multiple participants using either **Equal Split** or **Custom Split** amounts, with an option to log your personal share separately.
- **Dedicated Credit & Owe Ledger:** Keep money owed to you and money you owe separated from personal expense budgets while still reflecting real obligations in net balance calculations.
- **Contacts & Real-Time Two-Way Sync:** Pick participants effortlessly from device contacts, normalize phone formats automatically across country codes and spacing (`PhoneNumberNormalizer`), resolve registered Vaulta profiles reliably, batch-sync group splits and Credit/Owe entries to RoomDB + cloud in real time, and apply offline settlements seamlessly.
- **Flexible Settlements:** Settle individual entries, settle entire split groups in one tap, or apply custom partial settlement amounts.

### 3. ⚡ On-Device Smart UPI, Bank & Email Alert Auto-Detection
- **Opt-In Global & Indian Multi-Channel Alert Parsing:** Uses Android's `NotificationListenerService` (with zero `READ_SMS`, `RECEIVE_SMS`, or `GET_ACCOUNTS` permissions) when enabled by the user to capture both micro-transactions (`₹1`–`₹500`) and standard multi-currency payments across **Indian & international UPI/payment apps** (Google Pay, Google Wallet, PhonePe, Paytm, BHIM, CRED, Amazon Pay, WhatsApp Pay, PayPal, Venmo, Cash App, Revolut, Wise, Monzo, Alipay, GrabPay, M-Pesa, etc.), **Indian & global banking apps** (iMobile Pay, YONO, Axis, HDFC, Kotak, Union Bank, J&K Bank, Chase, BofA, Citi, Barclays, HSBC, Emirates NBD, DBS, etc.), **system SMS apps**, and **verified bank transaction email alerts** (Gmail, Outlook, Yahoo, Samsung Email, ProtonMail)—including dual-keyword debits (`"debited ... and credited to merchant"`), bank beneficiary alerts (`"; <Payee> credited"`), and card spends while filtering DLT SMS sender headers (`AX-ICICIT-S`, `AD-ICICIT-S`, etc.) into clean bank metadata rather than payees.
- **Cross-Channel Deduplication & Strict Anti-Promo Filtering:** Combines serialized notification processing, 24-hour UTR/reference matching, a rolling 5-minute amount/type window, and local database duplicate checks to prevent double-logging across SMS, UPI push, and bank email alerts—while strictly discarding OTPs, e-statements, payment requests, bill reminders, failed alerts, personal chats/emails, and **promotional money spam** (cashback lures, win/earn offers, pre-approved loans, credit limit bumps, vouchers, coupons, and KYC promos).
- **Private On-Device Processing:** Raw notification content is parsed locally in memory and is never saved or uploaded.

### 4. 📊 Analytics, Monthly Budgets & Money Recap
- **Interactive Trend Charts:** Explore Expense velocity, Income trends, and dual Credit / Owe curves powered by MPAndroidChart alongside ranked top-item breakdowns.
- **Spends Dashboard & Budget Alerts:** Monitor category-wise monthly spending progress against customizable monthly budget limits, with alerts when approaching (80%) or exceeding (100%) your target.
- **Vaulta Money Recap:** View interactive Monthly and Yearly spending story decks summarizing savings rate, top categories, peak spending days, frequent payees, split activity, and spending personas—complete with an optional privacy mask and shareable recap card export.

### 5. 🔍 Full History, Filtering & PDF / PNG Export
- **Search & Multi-Filter Ledger:** Search transactions in real time and filter by type (*All*, *Income*, *Expense*, *Credit / Owe*, *Shared Splits*), category, or preset/custom date ranges with live Income / Expense / Net totals.
- **Receipts & Full Statements:** Generate branded single-transaction receipts or full filtered statements as A4 **PDF documents** or **PNG images**, save directly to `Downloads/Vaulta/`, or share via Android's share sheet.

### 6. 🔐 Flexible Authentication, Guest Mode & Cloud Sync
- **Multiple Sign-In Options:** Supports Google Sign-In (AndroidX Credential Manager), Email & Password, Mobile Number & Password with international country code support, and Email/Phone OTP.
- **Offline Guest Mode:** Full local functionality without creating an account or requiring network access.
- **Account-Scoped Cloud Backup & Client-Side AES-256-GCM Encryption:** Authenticated accounts synchronize transactions, Credit/Owe ledgers, shared splits, money recaps, balances, and budget settings across devices via a secure backend with automatic background retry via WorkManager. Descriptive text payloads (`title`, `category`, `note`, split/credit descriptions & display names, and Money Recap summaries) are encrypted client-side on-device using **AES-256-GCM** (`enc:v1:...` with per-record random 12-byte IVs) before upload—with automatic background backfill for legacy plaintext cloud rows—while RoomDB stays plaintext locally for fast search, widgets, analytics, and exports.
- **One-Tap Home Screen Widget Pinning:** Add the `Vaulta Finance Summary` widget directly from `Profile → Add Home Screen Widget` (with repeat-safe launcher prompting and an `"Open Home Screen"` guided helper for OEM launchers such as MIUI/HyperOS).
- **Full Data Control:** Reset local workspace data anytime or permanently delete your account and associated cloud data directly from the Profile screen.

---

## 📸 Visual App Showcase

| 🌟 Brand Splash Screen | 🔐 Sign In Across Devices | 📝 Instant Sign-Up & Guest Mode |
| :---: | :---: | :---: |
| <img src="screenshots/01_splash_screen.png" width="270" alt="Splash Screen"/> | <img src="screenshots/02_login_screen.jpg" width="270" alt="Login Screen"/> | <img src="screenshots/03_signup_screen.jpg" width="270" alt="Registration Screen"/> |
| *Brand splash screen with animated logo.* | *Sign in via Email, Mobile, Google, or Guest Mode.* | *Create an account or start offline right away.* |

| 🏠 All Your Finances in One Place | 🟢 Record Every Income Source | 🔴 Log Expenses in Seconds |
| :---: | :---: | :---: |
| <img src="screenshots/04_home_dashboard.jpg" width="270" alt="Home Dashboard"/> | <img src="screenshots/05_add_income.jpg" width="270" alt="Add Income Screen"/> | <img src="screenshots/06_add_expense.jpg" width="270" alt="Add Expense Screen"/> |
| *Real-time balance, income, expenses, and quick-add actions.* | *Track salary, freelance, and rental earnings cleanly.* | *Quickly record custom title, amount, date, and notes.* |

| 🤝 Track What You Lend & Borrow | 📊 Category Spends & Budgets | 🔍 Searchable History & Receipts |
| :---: | :---: | :---: |
| <img src="screenshots/07_credit_and_owe.jpg" width="270" alt="Credit and Owe Modal"/> | <img src="screenshots/08_spends_dashboard.jpg" width="270" alt="Spends Dashboard"/> | <img src="screenshots/09_transactions_history.jpg" width="270" alt="Transactions History"/> |
| *Owed to You vs You Owe with contact sync and one-tap Settle Up.* | *Track monthly limits and top spending categories.* | *Filter every entry and export PDF or PNG reports.* |

| ⚡ Settle Credit & Splits Fast | ✨ Monthly & Yearly Money Recap | 🔔 Auto-Log UPI, SMS & Email Alerts |
| :---: | :---: | :---: |
| <img src="screenshots/10_statistics_credit_owe.jpg" width="270" alt="Credit and Owe Statistics"/> | <img src="screenshots/11_money_recap.jpg" width="270" alt="Money Recap"/> | <img src="screenshots/12_smart_alerts.jpg" width="270" alt="Smart Payment Alerts"/> |
| *View Owed to You vs You Owe curves and settle splits in one tap.* | *Your personal finance story deck and savings insights.* | *On-device detection for transactions under ₹500 — fully private.* |

---

## 🏗️ Tech Stack & Architecture

Vaulta follows **MVVM (Model-View-ViewModel)** with repository-backed **Unidirectional Data Flow (UDF)** and **Dagger Hilt** dependency injection:

```
┌────────────────────────────────────────────────────────┐
│                   UI Layer (View)                      │
│        Jetpack Compose (Material 3 Components)         │
│  Home | AddExpense | Statistics | Spends | Transactions│
│  MoneyRecap | Profile | Auth                           │
└──────────────────────────▲─────────────────────────────┘
                           │ StateFlow / Compose State
                           │ UI Events
┌──────────────────────────┴─────────────────────────────┐
│                   ViewModel Layer                      │
│   HomeViewModel | AddExpenseViewModel | StatsViewModel │
│   TransactionListViewModel | SpendsDashboardViewModel  │
│   MoneyRecapViewModel | ProfileViewModel | AuthViewModel│
└──────────────────────────▲─────────────────────────────┘
                           │ Kotlin Flow & Coroutines
┌──────────────────────────┴─────────────────────────────┐
│                  Repository Layer                      │
│    ExpenseRepository | AuthRepository | BudgetRepository│
└──────────────────────────▲─────────────────────────────┘
              ┌────────────┴────────────┐
              ▼                         ▼
┌──────────────────────────┐  ┌──────────────────────────┐
│      Local Storage       │  │      Cloud Backend       │
│      Room Database       │  │      Supabase 3.0        │
│   (Offline-First SQLite) │  │   (Auth + PostgreSQL RLS)│
└──────────────────────────┘  └──────────────────────────┘
```

### 🛠️ Technology Breakdown

| Component | Technology | Details |
|---|---|---|
| **Language & Async** | [Kotlin](https://kotlinlang.org/) | `2.2.10` (AGP built-in Kotlin) with Coroutines, `StateFlow` & lifecycle-aware collectors |
| **UI Toolkit** | [Jetpack Compose BOM](https://developer.android.com/jetpack/compose) | Declarative Material 3 UI (`2025.12.00`) with Android 15+ edge-to-edge & `collectAsStateWithLifecycle()` |
| **Architecture** | MVVM & Clean Repository | Hilt-injected repositories, unidirectional data flow & `Mutex` write guards |
| **Local Database** | [Room Database](https://developer.android.com/training/data-storage/room) | `2.8.4` offline-first SQLite (`v10`) with non-destructive migrations & sync outbox tracking |
| **Cloud Backend** | [Supabase Kotlin](https://supabase.com/) | `3.0.0` Auth, PostgreSQL storage, Realtime sync, triggers, RPCs & Row Level Security |
| **Background Sync** | AndroidX WorkManager | Network-aware cloud synchronization (`CloudSyncWorker`) |
| **Dependency Injection** | [Dagger Hilt](https://dagger.dev/hilt/) | `2.59.2` modular DI across database, auth, and repositories |
| **Google Sign-In** | [AndroidX Credentials](https://developer.android.com/training/sign-in/credential-manager) | `1.6.0` Google ID integration via Credential Manager |
| **Charts** | [MPAndroidChart](https://github.com/PhilJay/MPAndroidChart) | `v3.1.0` interactive line charts for Expenses, Income, and Credit/Owe |
| **Document Export** | `PdfDocument` & `MediaStore` | Vector PDF & recycled `RGB_565` PNG receipts/statements saved to `Downloads/Vaulta/` |
| **Build Optimization** | AGP 9.0.1 & R8 Shrinking | Gradle `9.1.0`, AGP `9.0.1` R8 release minification (`isMinifyEnabled`) & resource shrinking |

---

## 📂 Project Directory Structure

```text
Vaulta-Smart-Expense-Tracker/
├── app/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/com/waleed/vaulta/android/
│   │   │   │   ├── appwidget/               # Android Home Screen Widget provider & summary helper
│   │   │   │   ├── base/                    # Base ViewModels & navigation event contracts
│   │   │   │   ├── data/
│   │   │   │   │   ├── auth/                # Auth services, OTP manager & phone normalization
│   │   │   │   │   ├── budget/              # BudgetManager & spending/balance notification helpers
│   │   │   │   │   ├── crypto/              # Client-side AES-256-GCM CloudCryptoManager
│   │   │   │   │   ├── dao/                 # Room DAOs (expenses, credit/owe, splits, balance, recaps)
│   │   │   │   │   ├── model/               # Room entities & network DTOs
│   │   │   │   │   ├── notification/        # On-device NotificationListenerService & multi-channel parser
│   │   │   │   │   ├── repository/          # ExpenseRepository, AuthRepository, BudgetRepository
│   │   │   │   │   ├── session/             # UserSessionManager & local account preferences
│   │   │   │   │   ├── sync/                # Background WorkManager cloud sync worker
│   │   │   │   │   ├── CurrencyManager.kt   # 178-country currency catalog & formatting
│   │   │   │   │   └── ExpenseDatabase.kt   # Room Database configuration & migrations
│   │   │   │   ├── di/                      # Hilt dependency injection modules
│   │   │   │   ├── feature/
│   │   │   │   │   ├── add_expense/         # Add Expense & Add Income flow
│   │   │   │   │   ├── auth/                # Login, registration, Google Sign-In, OTP & privacy gate
│   │   │   │   │   ├── budget/              # Spends Dashboard & monthly budget configuration
│   │   │   │   │   ├── home/                # Home dashboard, Credit/Owe, Split Bill & settle dialogs
│   │   │   │   │   ├── profile/             # Profile details, settings, privacy & account controls
│   │   │   │   │   ├── recap/               # Monthly & Yearly Money Recap story deck & PNG share
│   │   │   │   │   ├── splash/              # Brand launch screen
│   │   │   │   │   ├── stats/               # Interactive analytics charts & top entries
│   │   │   │   │   └── transactionlist/     # Full searchable/filtered ledger, editor & receipts
│   │   │   │   ├── ui/theme/                # Material 3 colors, typography & theme definitions
│   │   │   │   ├── utils/                   # Receipt export, name/contact helpers & formatting utils
│   │   │   │   ├── widget/                  # Contact picker sheet, snackbars & reusable text views
│   │   │   │   ├── MainActivity.kt          # Single-activity entry point
│   │   │   │   ├── NavHostScreen.kt         # Navigation graph & bottom navigation bar
│   │   │   │   └── Vaulta.kt                # Application entry class (@HiltAndroidApp)
│   │   │   └── res/                         # Vector drawables, launcher assets & resources
│   │   └── test/                            # Unit & integration tests
│   ├── build.gradle.kts                     # Android application configuration
│   └── proguard-rules.pro                   # R8 / ProGuard rules
├── screenshots/                             # Showcase screenshots
├── PRIVACY_POLICY.md                        # Application Privacy Policy
├── SUPABASE_SETUP.sql                       # Supabase PostgreSQL schema, RPCs & RLS policies
├── supabase/
│   └── admin_decrypt.sql                    # Admin-only pgsodium AES-256-GCM decryption helper
└── README.md                                # Project documentation
```

---

## 🚀 Getting Started & Installation

### Prerequisites
- **Android Studio:** Iguana / Jellyfish or newer
- **JDK:** Java 17+
- **Android SDK:** Compile/Target SDK 36 (`minSdk 24`, Android 7.0+)

### Setup Steps

1. **Clone the repository:**
   ```bash
   git clone https://github.com/WinBlader/Vaulta-Smart-Expense-Tracker.git
   cd Vaulta-Smart-Expense-Tracker
   ```

2. **Configure `local.properties`:**
   Copy the example configuration and set your Android SDK path (and optional Supabase / Google Sign-In keys):
   ```bash
   cp local.properties.example local.properties
   ```
   ```properties
   sdk.dir=/path/to/your/android/sdk
   SUPABASE_URL=https://your-project-ref.supabase.co
   SUPABASE_ANON_KEY=your-supabase-anon-key
   GOOGLE_WEB_CLIENT_ID=your-google-web-client-id.apps.googleusercontent.com
   VAULTA_CLOUD_ENC_KEY=your-32-byte-base64-aes-256-key
   ```
   *(If backend keys are omitted, Vaulta still builds and runs cleanly in offline Guest Mode and unit/CI tests use a safe fallback.)*

3. **Optional Cloud Backend Setup:**
   If connecting your own Supabase project, run [`SUPABASE_SETUP.sql`](SUPABASE_SETUP.sql) in the Supabase SQL Editor to configure tables, normalized phone/contact lookup RPCs (`find_vaulta_user_by_phone`, `lookup_vaulta_contact`, `search_vaulta_users`), Row Level Security policies, and realtime two-way sync.

4. **Install from Google Play or Build Locally:**
   - **Google Play:** [Install Vaulta on Google Play](https://play.google.com/store/apps/details?id=com.waleed.vaulta.android)
   - **Local Build & Test:**
     ```bash
     ./gradlew testDebugUnitTest assembleDebug assembleRelease
     ```

5. **Run on Device or Emulator:**
   Open the project in Android Studio and click **Run ▶**.

---

## 🔒 Privacy & Security

- **Offline-First & Client-Side Cloud Encryption:** Transactions, budgets, and ledgers are stored locally on your device; when cloud sync is enabled by signing in, descriptive fields are encrypted client-side via **AES-256-GCM** (`enc:v1:...`) before upload to the secure backend.
- **On-Device Alert Parsing:** When transaction auto-detection is enabled by the user, incoming SMS, UPI, banking app, and bank transaction email alerts are parsed strictly in memory on-device (without `READ_SMS` or `GET_ACCOUNTS`); raw notification text is never uploaded.
- **No Data Selling or Ads:** Personal and financial data is never shared with advertisers or third-party data brokers.
- **User Control:** Users can accept/review privacy disclosures upfront, reset local records, or permanently delete their account and cloud data in-app at any time.

For complete details, read [**PRIVACY_POLICY.md**](PRIVACY_POLICY.md).

---

## 📜 License & Author

Distributed under the **MIT License**. See [`LICENSE`](LICENSE) for full details.

### Author & Contact
**winblader.org**
- **GitHub:** [@WinBlader](https://github.com/WinBlader)
- **Email:** `winblader.org@gmail.com`
- **Repository:** [WinBlader/Vaulta-Smart-Expense-Tracker](https://github.com/WinBlader/Vaulta-Smart-Expense-Tracker)

<p align="center">
  If you find Vaulta useful, consider giving this repository a ⭐️!
</p>
