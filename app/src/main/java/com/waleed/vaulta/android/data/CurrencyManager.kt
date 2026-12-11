package com.waleed.vaulta.android.data

import android.content.Context
import android.content.SharedPreferences
import com.waleed.vaulta.android.data.model.CurrencyItem
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

object CurrencyManager {
    private const val PREFS_NAME = "vaulta_currency_prefs"
    private const val KEY_CURRENCY_CODE = "currency_code"

    val defaultCurrency = CurrencyItem(
        code = "USD",
        symbol = "$",
        name = "US Dollar",
        country = "United States",
        flag = "🇺🇸",
        category = "Dollar"
    )

    val supportedCurrencies: List<CurrencyItem> = listOf(
        // Rupees & South Asian (9)
        CurrencyItem("INR", "₹", "Indian Rupee", "India", "🇮🇳", "Rupee"),
        CurrencyItem("PKR", "₨", "Pakistani Rupee", "Pakistan", "🇵🇰", "Rupee"),
        CurrencyItem("NPR", "रू", "Nepalese Rupee", "Nepal", "🇳🇵", "Rupee"),
        CurrencyItem("LKR", "Rs", "Sri Lankan Rupee", "Sri Lanka", "🇱🇰", "Rupee"),
        CurrencyItem("BDT", "৳", "Bangladeshi Taka", "Bangladesh", "🇧🇩", "Rupee"),
        CurrencyItem("MVR", "Rf", "Maldivian Rufiyaa", "Maldives", "🇲🇻", "Rupee"),
        CurrencyItem("MUR", "₨", "Mauritian Rupee", "Mauritius", "🇲🇺", "Rupee"),
        CurrencyItem("SCR", "₨", "Seychellois Rupee", "Seychelles", "🇸🇨", "Rupee"),
        CurrencyItem("BTN", "Nu.", "Bhutanese Ngultrum", "Bhutan", "🇧🇹", "Rupee"),

        // Dollars & Peso Dollars (35)
        CurrencyItem("USD", "$", "US Dollar", "United States", "🇺🇸", "Dollar"),
        CurrencyItem("CAD", "C$", "Canadian Dollar", "Canada", "🇨🇦", "Dollar"),
        CurrencyItem("AUD", "A$", "Australian Dollar", "Australia", "🇦🇺", "Dollar"),
        CurrencyItem("NZD", "NZ$", "New Zealand Dollar", "New Zealand", "🇳🇿", "Dollar"),
        CurrencyItem("SGD", "S$", "Singapore Dollar", "Singapore", "🇸🇬", "Dollar"),
        CurrencyItem("HKD", "HK$", "Hong Kong Dollar", "Hong Kong", "🇭🇰", "Dollar"),
        CurrencyItem("TWD", "NT$", "New Taiwan Dollar", "Taiwan", "🇹🇼", "Dollar"),
        CurrencyItem("BND", "B$", "Brunei Dollar", "Brunei", "🇧🇳", "Dollar"),
        CurrencyItem("FJD", "FJ$", "Fijian Dollar", "Fiji", "🇫🇯", "Dollar"),
        CurrencyItem("SBD", "SI$", "Solomon Islands Dollar", "Solomon Islands", "🇸🇧", "Dollar"),
        CurrencyItem("JMD", "J$", "Jamaican Dollar", "Jamaica", "🇯🇲", "Dollar"),
        CurrencyItem("TTD", "TT$", "Trinidad & Tobago Dollar", "Trinidad and Tobago", "🇹🇹", "Dollar"),
        CurrencyItem("BSD", "B$", "Bahamian Dollar", "Bahamas", "🇧🇸", "Dollar"),
        CurrencyItem("BBD", "Bds$", "Barbadian Dollar", "Barbados", "🇧🇧", "Dollar"),
        CurrencyItem("BZD", "BZ$", "Belize Dollar", "Belize", "🇧🇿", "Dollar"),
        CurrencyItem("GYD", "G$", "Guyanese Dollar", "Guyana", "🇬🇾", "Dollar"),
        CurrencyItem("SRD", "$", "Surinamese Dollar", "Suriname", "🇸🇷", "Dollar"),
        CurrencyItem("XCD", "EC$", "East Caribbean Dollar", "Antigua and Barbuda", "🇦🇬", "Dollar"),
        CurrencyItem("XCD", "EC$", "East Caribbean Dollar", "Dominica", "🇩🇲", "Dollar"),
        CurrencyItem("XCD", "EC$", "East Caribbean Dollar", "Grenada", "🇬🇩", "Dollar"),
        CurrencyItem("XCD", "EC$", "East Caribbean Dollar", "Saint Lucia", "🇱🇨", "Dollar"),
        CurrencyItem("XCD", "EC$", "East Caribbean Dollar", "Saint Vincent and the Grenadines", "🇻🇨", "Dollar"),
        CurrencyItem("XCD", "EC$", "East Caribbean Dollar", "Saint Kitts and Nevis", "🇰🇳", "Dollar"),
        CurrencyItem("NAD", "N$", "Namibian Dollar", "Namibia", "🇳🇦", "Dollar"),
        CurrencyItem("LRD", "L$", "Liberian Dollar", "Liberia", "🇱🇷", "Dollar"),
        CurrencyItem("ZWL", "Z$", "Zimbabwean Gold / Dollar", "Zimbabwe", "🇿🇼", "Dollar"),
        CurrencyItem("USD", "$", "US Dollar", "Ecuador", "🇪🇨", "Dollar"),
        CurrencyItem("USD", "$", "US Dollar", "El Salvador", "🇸🇻", "Dollar"),
        CurrencyItem("PAB", "B/.", "Panamanian Balboa", "Panama", "🇵🇦", "Dollar"),
        CurrencyItem("MXN", "Mex$", "Mexican Peso", "Mexico", "🇲🇽", "Dollar"),
        CurrencyItem("ARS", "$", "Argentine Peso", "Argentina", "🇦🇷", "Dollar"),
        CurrencyItem("CLP", "CLP$", "Chilean Peso", "Chile", "🇨🇱", "Dollar"),
        CurrencyItem("COP", "COL$", "Colombian Peso", "Colombia", "🇨🇴", "Dollar"),
        CurrencyItem("UYU", "\$U", "Uruguayan Peso", "Uruguay", "🇺🇾", "Dollar"),
        CurrencyItem("DOP", "RD$", "Dominican Peso", "Dominican Republic", "🇩🇴", "Dollar"),

        // Pounds (6)
        CurrencyItem("GBP", "£", "British Pound", "United Kingdom", "🇬🇧", "Pound"),
        CurrencyItem("EGP", "E£", "Egyptian Pound", "Egypt", "🇪🇬", "Pound"),
        CurrencyItem("LBP", "L£", "Lebanese Pound", "Lebanon", "🇱🇧", "Pound"),
        CurrencyItem("SYP", "£S", "Syrian Pound", "Syria", "🇸🇾", "Pound"),
        CurrencyItem("SDG", "SDG", "Sudanese Pound", "Sudan", "🇸🇩", "Pound"),
        CurrencyItem("SSP", "SS£", "South Sudanese Pound", "South Sudan", "🇸🇸", "Pound"),

        // Riyals & Rials (5)
        CurrencyItem("SAR", "﷼", "Saudi Riyal", "Saudi Arabia", "🇸🇦", "Riyal"),
        CurrencyItem("QAR", "﷼", "Qatari Riyal", "Qatar", "🇶🇦", "Riyal"),
        CurrencyItem("OMR", "﷼", "Omani Rial", "Oman", "🇴🇲", "Riyal"),
        CurrencyItem("YER", "﷼", "Yemeni Rial", "Yemen", "🇾🇪", "Riyal"),
        CurrencyItem("IRR", "﷼", "Iranian Rial", "Iran", "🇮🇷", "Riyal"),

        // Dirhams (2)
        CurrencyItem("AED", "AED", "UAE Dirham", "United Arab Emirates", "🇦🇪", "Dirham"),
        CurrencyItem("MAD", "MAD", "Moroccan Dirham", "Morocco", "🇲🇦", "Dirham"),

        // Dinars (9)
        CurrencyItem("KWD", "KD", "Kuwaiti Dinar", "Kuwait", "🇰🇼", "Dinar"),
        CurrencyItem("BHD", "BD", "Bahraini Dinar", "Bahrain", "🇧🇭", "Dinar"),
        CurrencyItem("JOD", "JD", "Jordanian Dinar", "Jordan", "🇯🇴", "Dinar"),
        CurrencyItem("IQD", "IQD", "Iraqi Dinar", "Iraq", "🇮🇶", "Dinar"),
        CurrencyItem("DZD", "DA", "Algerian Dinar", "Algeria", "🇩🇿", "Dinar"),
        CurrencyItem("TND", "DT", "Tunisian Dinar", "Tunisia", "🇹🇳", "Dinar"),
        CurrencyItem("LYD", "LD", "Libyan Dinar", "Libya", "🇱🇾", "Dinar"),
        CurrencyItem("RSD", "дин.", "Serbian Dinar", "Serbia", "🇷🇸", "Dinar"),
        CurrencyItem("MKD", "ден", "Macedonian Denar", "North Macedonia", "🇲🇰", "Dinar"),

        // Eurozone & European Union (21)
        CurrencyItem("EUR", "€", "Euro", "European Union", "🇪🇺", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Germany", "🇩🇪", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "France", "🇫🇷", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Italy", "🇮🇹", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Spain", "🇪🇸", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Netherlands", "🇳🇱", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Belgium", "🇧🇪", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Austria", "🇦🇹", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Ireland", "🇮🇪", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Portugal", "🇵🇹", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Finland", "🇫🇮", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Greece", "🇬🇷", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Slovakia", "🇸🇰", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Slovenia", "🇸🇮", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Estonia", "🇪🇪", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Latvia", "🇱🇻", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Lithuania", "🇱🇹", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Luxembourg", "🇱🇺", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Malta", "🇲🇹", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Cyprus", "🇨🇾", "Euro"),
        CurrencyItem("EUR", "€", "Euro", "Croatia", "🇭🇷", "Euro"),

        // Global Asia-Pacific, Europe, Middle East, Africa & Americas (91)
        CurrencyItem("JPY", "¥", "Japanese Yen", "Japan", "🇯🇵", "Other"),
        CurrencyItem("CNY", "¥", "Chinese Yuan", "China", "🇨🇳", "Other"),
        CurrencyItem("KRW", "₩", "South Korean Won", "South Korea", "🇰🇷", "Other"),
        CurrencyItem("CHF", "CHF", "Swiss Franc", "Switzerland", "🇨🇭", "Other"),
        CurrencyItem("TRY", "₺", "Turkish Lira", "Turkey", "🇹🇷", "Other"),
        CurrencyItem("BRL", "R$", "Brazilian Real", "Brazil", "🇧🇷", "Other"),
        CurrencyItem("RUB", "₽", "Russian Ruble", "Russia", "🇷🇺", "Other"),
        CurrencyItem("ZAR", "R", "South African Rand", "South Africa", "🇿🇦", "Other"),
        CurrencyItem("SEK", "kr", "Swedish Krona", "Sweden", "🇸🇪", "Other"),
        CurrencyItem("NOK", "kr", "Norwegian Krone", "Norway", "🇳🇴", "Other"),
        CurrencyItem("DKK", "kr", "Danish Krone", "Denmark", "🇩🇰", "Other"),
        CurrencyItem("PLN", "zł", "Polish Złoty", "Poland", "🇵🇱", "Other"),
        CurrencyItem("NGN", "₦", "Nigerian Naira", "Nigeria", "🇳🇬", "Other"),
        CurrencyItem("MYR", "RM", "Malaysian Ringgit", "Malaysia", "🇲🇾", "Other"),
        CurrencyItem("IDR", "Rp", "Indonesian Rupiah", "Indonesia", "🇮🇩", "Other"),
        CurrencyItem("THB", "฿", "Thai Baht", "Thailand", "🇹🇭", "Other"),
        CurrencyItem("PHP", "₱", "Philippine Peso", "Philippines", "🇵🇭", "Other"),
        CurrencyItem("VND", "₫", "Vietnamese Dong", "Vietnam", "🇻🇳", "Other"),
        CurrencyItem("ISK", "kr", "Icelandic Króna", "Iceland", "🇮🇸", "Other"),
        CurrencyItem("CZK", "Kč", "Czech Koruna", "Czech Republic", "🇨🇿", "Other"),
        CurrencyItem("HUF", "Ft", "Hungarian Forint", "Hungary", "🇭🇺", "Other"),
        CurrencyItem("RON", "lei", "Romanian Leu", "Romania", "🇷🇴", "Other"),
        CurrencyItem("BGN", "лв", "Bulgarian Lev", "Bulgaria", "🇧🇬", "Other"),
        CurrencyItem("UAH", "₴", "Ukrainian Hryvnia", "Ukraine", "🇺🇦", "Other"),
        CurrencyItem("BYN", "Br", "Belarusian Ruble", "Belarus", "🇧🇾", "Other"),
        CurrencyItem("MDL", "L", "Moldovan Leu", "Moldova", "🇲🇩", "Other"),
        CurrencyItem("ALL", "L", "Albanian Lek", "Albania", "🇦🇱", "Other"),
        CurrencyItem("BAM", "KM", "Bosnia-Herzegovina Mark", "Bosnia and Herzegovina", "🇧🇦", "Other"),
        CurrencyItem("GEL", "₾", "Georgian Lari", "Georgia", "🇬🇪", "Other"),
        CurrencyItem("AMD", "֏", "Armenian Dram", "Armenia", "🇦🇲", "Other"),
        CurrencyItem("AZN", "₼", "Azerbaijani Manat", "Azerbaijan", "🇦🇿", "Other"),
        CurrencyItem("KZT", "₸", "Kazakhstani Tenge", "Kazakhstan", "🇰🇿", "Other"),
        CurrencyItem("UZS", "so'm", "Uzbekistani Som", "Uzbekistan", "🇺🇿", "Other"),
        CurrencyItem("KGS", "с", "Kyrgyzstani Som", "Kyrgyzstan", "🇰🇬", "Other"),
        CurrencyItem("TJS", "SM", "Tajikistani Somoni", "Tajikistan", "🇹🇯", "Other"),
        CurrencyItem("TMT", "m", "Turkmenistani Manat", "Turkmenistan", "🇹🇲", "Other"),
        CurrencyItem("MNT", "₮", "Mongolian Tögrög", "Mongolia", "🇲🇳", "Other"),
        CurrencyItem("AFN", "؋", "Afghan Afghani", "Afghanistan", "🇦🇫", "Other"),
        CurrencyItem("MMK", "K", "Myanmar Kyat", "Myanmar", "🇲🇲", "Other"),
        CurrencyItem("LAK", "₭", "Lao Kip", "Laos", "🇱🇦", "Other"),
        CurrencyItem("KHR", "៛", "Cambodian Riel", "Cambodia", "🇰🇭", "Other"),
        CurrencyItem("MOP", "MOP$", "Macanese Pataca", "Macau", "🇲🇴", "Other"),
        CurrencyItem("PGK", "K", "Papua New Guinean Kina", "Papua New Guinea", "🇵🇬", "Other"),
        CurrencyItem("WST", "WS$", "Samoan Tālā", "Samoa", "🇼🇸", "Other"),
        CurrencyItem("TOP", "T$", "Tongan Paʻanga", "Tonga", "🇹🇴", "Other"),
        CurrencyItem("VUV", "VT", "Vanuatu Vatu", "Vanuatu", "🇻🇺", "Other"),
        CurrencyItem("ILS", "₪", "Israeli New Shekel", "Israel", "🇮🇱", "Other"),
        CurrencyItem("ILS", "₪", "New Shekel", "Palestine", "🇵🇸", "Other"),
        CurrencyItem("KES", "KSh", "Kenyan Shilling", "Kenya", "🇰🇪", "Other"),
        CurrencyItem("TZS", "TSh", "Tanzanian Shilling", "Tanzania", "🇹🇿", "Other"),
        CurrencyItem("UGX", "USh", "Ugandan Shilling", "Uganda", "🇺🇬", "Other"),
        CurrencyItem("RWF", "FRw", "Rwandan Franc", "Rwanda", "🇷🇼", "Other"),
        CurrencyItem("BIF", "FBu", "Burundian Franc", "Burundi", "🇧🇮", "Other"),
        CurrencyItem("ETB", "Br", "Ethiopian Birr", "Ethiopia", "🇪🇹", "Other"),
        CurrencyItem("SOS", "Sh", "Somali Shilling", "Somalia", "🇸🇴", "Other"),
        CurrencyItem("DJF", "Fdj", "Djiboutian Franc", "Djibouti", "🇩🇯", "Other"),
        CurrencyItem("ERN", "Nfk", "Eritrean Nakfa", "Eritrea", "🇪🇷", "Other"),
        CurrencyItem("GHS", "₵", "Ghanaian Cedi", "Ghana", "🇬🇭", "Other"),
        CurrencyItem("SLE", "Le", "Sierra Leonean Leone", "Sierra Leone", "🇸🇱", "Other"),
        CurrencyItem("GMD", "D", "Gambian Dalasi", "Gambia", "🇬🇲", "Other"),
        CurrencyItem("GNF", "FG", "Guinean Franc", "Guinea", "🇬🇳", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Senegal", "🇸🇳", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Ivory Coast", "🇨🇮", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Mali", "🇲🇱", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Burkina Faso", "🇧🇫", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Niger", "🇳🇪", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Togo", "🇹🇬", "Other"),
        CurrencyItem("XOF", "CFA", "West African CFA Franc", "Benin", "🇧🇯", "Other"),
        CurrencyItem("XAF", "FCFA", "Central African CFA Franc", "Cameroon", "🇨🇲", "Other"),
        CurrencyItem("XAF", "FCFA", "Central African CFA Franc", "Gabon", "🇬🇦", "Other"),
        CurrencyItem("XAF", "FCFA", "Central African CFA Franc", "Republic of the Congo", "🇨🇬", "Other"),
        CurrencyItem("XAF", "FCFA", "Central African CFA Franc", "Chad", "🇹🇩", "Other"),
        CurrencyItem("CDF", "FC", "Congolese Franc", "DR Congo", "🇨🇩", "Other"),
        CurrencyItem("AOA", "Kz", "Angolan Kwanza", "Angola", "🇦🇴", "Other"),
        CurrencyItem("ZMW", "ZK", "Zambian Kwacha", "Zambia", "🇿🇲", "Other"),
        CurrencyItem("MWK", "MK", "Malawian Kwacha", "Malawi", "🇲🇼", "Other"),
        CurrencyItem("MZN", "MT", "Mozambican Metical", "Mozambique", "🇲🇿", "Other"),
        CurrencyItem("BWP", "P", "Botswana Pula", "Botswana", "🇧🇼", "Other"),
        CurrencyItem("MGA", "Ar", "Malagasy Ariary", "Madagascar", "🇲🇬", "Other"),
        CurrencyItem("SZL", "L", "Swazi Lilangeni", "Eswatini", "🇸🇿", "Other"),
        CurrencyItem("LSL", "L", "Lesotho Loti", "Lesotho", "🇱🇸", "Other"),
        CurrencyItem("CVE", "$", "Cape Verdean Escudo", "Cape Verde", "🇨🇻", "Other"),
        CurrencyItem("MRU", "UM", "Mauritanian Ouguiya", "Mauritania", "🇲🇷", "Other"),
        CurrencyItem("PEN", "S/", "Peruvian Sol", "Peru", "🇵🇪", "Other"),
        CurrencyItem("BOB", "Bs", "Bolivian Boliviano", "Bolivia", "🇧🇴", "Other"),
        CurrencyItem("PYG", "₲", "Paraguayan Guaraní", "Paraguay", "🇵🇾", "Other"),
        CurrencyItem("VES", "Bs.S", "Venezuelan Bolívar", "Venezuela", "🇻🇪", "Other"),
        CurrencyItem("CRC", "₡", "Costa Rican Colón", "Costa Rica", "🇨🇷", "Other"),
        CurrencyItem("GTQ", "Q", "Guatemalan Quetzal", "Guatemala", "🇬🇹", "Other"),
        CurrencyItem("HNL", "L", "Honduran Lempira", "Honduras", "🇭🇳", "Other"),
        CurrencyItem("NIO", "C$", "Nicaraguan Córdoba", "Nicaragua", "🇳🇮", "Other")
    )

    private var sharedPreferences: SharedPreferences? = null
    private var appContext: Context? = null
    private val _selectedCurrency = MutableStateFlow(defaultCurrency)
    val selectedCurrency: StateFlow<CurrencyItem> = _selectedCurrency.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        if (sharedPreferences == null) {
            sharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val localeDefault = try {
                val country = Locale.getDefault().country
                if (country.equals("IN", ignoreCase = true)) {
                    supportedCurrencies.find { it.code == "INR" } ?: defaultCurrency
                } else {
                    val code = java.util.Currency.getInstance(Locale.getDefault())?.currencyCode
                    supportedCurrencies.find { it.code.equals(code, ignoreCase = true) } ?: defaultCurrency
                }
            } catch (_: Exception) {
                defaultCurrency
            }
            val savedCode = sharedPreferences?.getString(KEY_CURRENCY_CODE, localeDefault.code) ?: localeDefault.code
            val found = supportedCurrencies.find { it.code.equals(savedCode, ignoreCase = true) } ?: localeDefault
            _selectedCurrency.value = found
        }
    }

    fun hasUserSetCurrency(userKey: String = ""): Boolean {
        if (userKey.isNotBlank()) {
            return sharedPreferences?.contains("${KEY_CURRENCY_CODE}_$userKey") == true ||
                    sharedPreferences?.contains(KEY_CURRENCY_CODE) == true
        }
        return sharedPreferences?.contains(KEY_CURRENCY_CODE) == true
    }

    fun loadCurrencyForUser(userKey: String = "guest") {
        val userSpecificCode = sharedPreferences?.getString("${KEY_CURRENCY_CODE}_$userKey", null)
        val fallbackCode = sharedPreferences?.getString(KEY_CURRENCY_CODE, defaultCurrency.code) ?: defaultCurrency.code
        val targetCode = userSpecificCode ?: fallbackCode
        val found = supportedCurrencies.find { it.code.equals(targetCode, ignoreCase = true) } ?: defaultCurrency
        _selectedCurrency.value = found
    }

    fun setCurrencyByCode(code: String, userKey: String = "") {
        val found = supportedCurrencies.find { it.code.equals(code, ignoreCase = true) }
        if (found != null) {
            setCurrency(found, userKey)
        }
    }

    fun setCurrency(currency: CurrencyItem, userKey: String = "") {
        _selectedCurrency.value = currency
        val editor = sharedPreferences?.edit()?.putString(KEY_CURRENCY_CODE, currency.code)
        if (userKey.isNotBlank()) {
            editor?.putString("${KEY_CURRENCY_CODE}_$userKey", currency.code)
        }
        editor?.apply()
        com.waleed.vaulta.android.appwidget.WidgetUpdateHelper.refreshWidgets(appContext)

        if (userKey.isNotBlank() && userKey != "guest" && com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.isConfigured()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val client = com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.client
                    val targetId = client.auth.currentUserOrNull()?.id ?: userKey
                    client.from("profiles").update(
                        mapOf("currency_code" to currency.code)
                    ) {
                        filter {
                            eq("id", targetId)
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    fun getSelectedCurrency(): CurrencyItem {
        return _selectedCurrency.value
    }

    fun getSelectedCurrencySymbol(): String {
        return _selectedCurrency.value.symbol
    }

    fun formatAmount(amount: Double, currency: CurrencyItem = getSelectedCurrency()): String {
        val isNegative = amount < 0
        val absAmount = kotlin.math.abs(amount)
        val formattedNumber = String.format(Locale.US, "%,.2f", absAmount)
        val symbol = currency.symbol
        val hasLetters = symbol.any { it.isLetter() }
        val formattedWithSymbol = if (hasLetters) "$symbol $formattedNumber" else "$symbol$formattedNumber"
        return if (isNegative) "-$formattedWithSymbol" else formattedWithSymbol
    }
}
