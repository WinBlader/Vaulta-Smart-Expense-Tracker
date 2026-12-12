# Privacy Policy for Vaulta - Smart Expense Tracker

**Last updated:** December 12th, 2026

**Vaulta - Smart Expense Tracker** ("Vaulta", "we", "us", or "our"), developed by winblader.org, respects your privacy and is committed to protecting the personal data of our users. This Privacy Policy explains how your information is collected, used, and stored when you use the Vaulta Android application (`com.waleed.vaulta.android`).

---

## 1. Information We Collect

### A. Personal Information (When Creating an Account)
When you choose to register or sign in using Email, Mobile Number, or Google Sign-In, we collect:
- **Name / Display Name:** Used to personalize your dashboard greeting and identify you to friends in shared splits.
- **Email Address:** Used as your account identifier and for account recovery / verification.
- **Phone Number (Optional):** Provided if you register or sign in via mobile number or add one in your Profile settings (never stored as placeholders; blank values remain empty).

> **Guest Mode:** If you choose **"Continue as Guest"**, no personal information (name, email, phone) is collected or transmitted to any server.

### B. Financial & Expense Data
- **Transaction & Credit/Owe Records:** Titles, amounts, categories, dates, transaction types (Expense, Income, Owed to You, or You Owe), payment methods, and optional transaction notes.
- **Account, Budget, Balance & Recap Backup:** Profile preferences—including your selected currency (across 178 supported country currencies), monthly budget limits, user-set initial/current balances, and Monthly & Yearly Money Recap summaries—are stored locally on your device in a secure SQLite database (Room) and, when signed in, synced to our secure backend for backup and cross-device restore. In Guest Mode, all balance and transaction data remains strictly on your device.
- **Shared Splits, Universal Ledger & Contact Lookup:** When you create a group bill split or Credit/Owe entry and enter a participant's email address or phone number, our secure backend performs an exact-match lookup solely to verify if a registered Vaulta account exists and confirm their display name so the split can be automatically linked to them. The lookup only confirms registration status and display name; it never exposes user directories, contact lists, or non-matching accounts. Users can add or update their phone number in their Profile to retroactively link any shared splits previously assigned to their contact information. Entries created without a linked contact remain private to your own account and device. Participants can be entered manually or selected using the optional on-device contact picker.
- **Budget & Regional Preferences:** Monthly budget caps, spending limits, and selected currency preference (`currency_code`).
- **Dedicated Credit & Owe Ledger:** Credit and Owe obligations and group split shares are maintained in dedicated database tables (`credit_owe` and `shared_splits`), ensuring your personal spending statistics, monthly budget charts, and income analytics are never inflated or polluted.
- **Storage & Cloud Backup:** By default, all financial data is stored locally on your device in a secure SQLite database (Room). When signed in with an authenticated account, your profile, transaction records, Credit/Owe obligations, shared splits, Money Recap snapshots, notes, monthly budget, balances, and currency preference synchronize with our secure backend protected by Row-Level Security (`auth.uid() = user_id`) so your data is preserved across app uninstalls, device switches, and reinstalls. Before leaving your device for optional cloud sync, descriptive transaction fields (`title`, `category`, `note`), shared split and Credit/Owe descriptions (`title`, participant/person display names, notes), and Money Recap summaries are encrypted client-side using **AES-256-GCM** (`enc:v1:...`).
- **Home Screen Widget:** Vaulta offers an optional on-device Android Home Screen Widget (`Vaulta Finance Summary`) that displays your locally stored Total Balance, Today's spends, and Monthly expenses directly from RoomDB preferences/tables without any extra network calls or tracking.

### C. Device Permissions & Services
- **Contacts (`READ_CONTACTS`):** Strictly optional permission used solely to open an on-device contact picker when adding participants in Split Bill or Credit/Owe. Vaulta accesses contact details locally on your device only when you explicitly tap "Pick Contact" to auto-fill the participant's name and phone number. Vaulta never uploads, syncs, bulk-scans, or stores your device address book; only the single contact you intentionally pick is looked up via exact match against our secure backend to link registered accounts.
- **Notifications (`POST_NOTIFICATIONS`):** Used to alert you when your spending approaches or exceeds budget limits, when your account balance falls below zero, and to confirm automatically logged transactions when Auto-Detect is enabled. We do not send marketing notifications.
- **Notification Access Service (`NotificationListenerService` / `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE`):** Optional, strictly opt-in capability used solely for the on-device **Auto-Detect Transactions** feature to read verified debit/credit alerts from **SMS, Indian & international UPI/payment apps, banking apps, WhatsApp Pay alerts, and verified bank transaction email notifications** (e.g., Google Messages, GPay/PhonePe/Paytm/PayPal/Revolut/Wise, global & Indian bank apps, or bank transaction previews in Gmail/Outlook). All parsing and temporary deduplication run locally on your device, raw notification text is never transmitted to external servers, and Vaulta does not request `READ_SMS`, `RECEIVE_SMS`, or `GET_ACCOUNTS` permissions. Personal chats (regular WhatsApp, Telegram, Instagram, Discord, etc.), personal emails, newsletters, and promotional money offers are strictly ignored.
- **Vibration (`VIBRATE`):** Used to provide haptic feedback during alerts and reminders.
- **Network Access (`INTERNET`, `ACCESS_NETWORK_STATE`):** Used to communicate with backend authentication and cloud sync services.

### D. Optional On-Device Transaction Auto-Detection (SMS, UPI, Bank & Transaction Email Alerts)
When you explicitly enable **Auto-Detect Transactions** in your Profile settings and grant Android Notification Access:
- **Restricted to Verified Transaction Alerts:** Auto-detection listens only to recognized SMS messaging apps, Indian & international payment/banking apps, and explicit bank/UPI transaction email notifications (such as debit/credit alerts when banks skip low-value SMS). Personal chat apps, casual emails, promotional newsletters, and social media notifications are strictly ignored.
- **100% Local On-Device Processing:** Notification content is processed locally in memory on your device with zero `READ_SMS` or `GET_ACCOUNTS` permissions.
- **Zero Raw Text Uploads:** Raw notification contents, sender details, email previews, and message bodies are **never saved, cached, or transmitted** to any cloud server or external third party.
- **Strict Anti-Promo & Noise Filtering:** Non-transaction and promotional notifications—including One-Time Passwords (OTPs), authentication codes, bank e-statements, payment/collect requests, personal texts, cashback lures, pre-approved loan offers, credit limit increase promos, voucher/coupon/referral messages, and ending account balance alerts—are strictly discarded and never logged.
- **User Control & Revocation:** Auto-Detect is disabled by default. You can turn it off at any time directly in the Vaulta Profile screen or revoke Notification Access in your device's Android System Settings.

---

## 2. Third-Party Services
Vaulta integrates with trusted third-party services for authentication and database management:
- **Secure Backend:** Provides secure user authentication, token management, and optional cloud database sync.
- **Google Play Services / Google Identity:** Facilitates seamless "Continue with Google" sign-in via Android's Credential Manager. (Privacy Policy: https://policies.google.com/privacy)

We do **not** use third-party advertising SDKs, and we do **not** sell, rent, or trade your personal or financial data to data brokers or third parties.

---

## 3. Data Storage & Security
- **Data in Transit:** All network requests (authentication, API sync) are encrypted using HTTPS / TLS encryption.
- **Data at Rest:** Data stored locally on your device is protected by the Android sandbox operating system security. Cloud-synced descriptive text fields (transaction titles, categories, and notes; split bill & Credit/Owe titles, names, and notes; and Money Recap summaries) are additionally encrypted client-side on-device using **AES-256-GCM** before upload and stored behind authenticated, row-level security policies.

---

## 4. Data Retention & Deletion
You maintain complete ownership of your data:
- **Transaction Editing & Modification:** You can edit and update any logged transaction (including title, amount, type, and date) at any time directly in the app. Edits persist immediately to your local database and sync securely to your account.
- **Individual Transaction Deletion:** You can delete any individual expense or income entry at any time via Swipe-to-Delete on the Home or Transaction List screens, or via the Delete button inside the Transaction Receipt dialog. A brief "Undo" action allows instant recovery if dismissed by mistake.
- **Friend-Search Visibility & Privacy Masking:** You can toggle profile discoverability (`Allow friends to find me by name`) anytime in `Profile > Data & Privacy`, and toggle Privacy Mode inside `Money Recap` to mask exact amounts before viewing or sharing recap cards.
- **In-App Data Reset ("Reset Everything"):** You can instantly erase all stored transactions, Credit/Owe entries, shared splits, and Money Recaps, reset monthly budget thresholds and balances to zero, and purge auto-detection configurations directly in the application under `Profile > Data & Privacy > Reset Everything`. When signed in, this also permanently purges all your remote transactions, splits, Credit/Owe entries, and Money Recaps from the secure backend and resets your cloud monthly budget and balance figures to `0.0`.
- **Direct In-App Account & Data Deletion:** You can permanently delete your entire account, cloud backups, profile information, shared splits, and all recorded transactions at any time directly within the app under `Profile > Delete Account & All Data`. Confirming this action immediately and irreversibly wipes all local device data (Room database, session, and preferences) and purges all remote records from our secure backend. In Guest Mode, tapping `Clear Local Data` wipes all on-device records instantly.
- **Operating System Deletion:** You can erase all locally stored data at any time by clearing the application's storage in your Android device's Settings (`Settings > Apps > Vaulta > Storage > Clear Data`) or by uninstalling the application.
- **Account & Cloud Data Deletion (Secondary Contact):** Alternatively, you may also request the permanent deletion of your cloud account and associated data by emailing **winblader.org@gmail.com** with the subject *"Account Deletion Request"*.

---

## 5. Children's Privacy
Vaulta is designed for individuals aged 13 and older and does not collect, store, or process personal information from children under 13.

---

## 6. Changes to This Privacy Policy
We may update this Privacy Policy from time to time. Any changes will be posted within the application and reflected with an updated "Last updated" date.

---

## 7. Contact Us
If you have any questions, feedback, or data privacy requests, please contact us at:

- **Email:** [winblader.org@gmail.com](mailto:winblader.org@gmail.com)
- **Developer / Organization:** winblader.org
