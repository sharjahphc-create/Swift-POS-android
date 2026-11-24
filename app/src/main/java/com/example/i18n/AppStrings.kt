package com.example.i18n

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.LayoutDirection
import java.util.Locale

@Immutable
data class LanguageOption(
    val code: String,
    val nativeName: String,
    val englishName: String,
    val isRtl: Boolean
)

@Immutable
data class CurrencyInfo(
    val code: String,
    val symbol: String,
    val name: String,
    val country: String
)

object SupportedLocales {
    val languages = listOf(
        LanguageOption("en", "English", "English", false),
        LanguageOption("ar", "العربية", "Arabic (RTL)", true),
        LanguageOption("tl", "Filipino", "Filipino / Tagalog", false),
        LanguageOption("hi", "हिन्दी", "Hindi", false),
        LanguageOption("ur", "اردو", "Urdu (RTL)", true)
    )

    val currencies = listOf(
        CurrencyInfo("AED", "AED ", "UAE Dirham", "United Arab Emirates"),
        CurrencyInfo("PHP", "₱", "Philippine Peso", "Philippines"),
        CurrencyInfo("USD", "$", "US Dollar", "United States"),
        CurrencyInfo("SAR", "SAR ", "Saudi Riyal", "Saudi Arabia"),
        CurrencyInfo("EUR", "€", "Euro", "Eurozone"),
        CurrencyInfo("GBP", "£", "British Pound", "United Kingdom"),
        CurrencyInfo("INR", "₹", "Indian Rupee", "India"),
        CurrencyInfo("PKR", "Rs ", "Pakistani Rupee", "Pakistan"),
        CurrencyInfo("EGP", "EGP ", "Egyptian Pound", "Egypt"),
        CurrencyInfo("QAR", "QAR ", "Qatari Riyal", "Qatar"),
        CurrencyInfo("KWD", "KWD ", "Kuwaiti Dinar", "Kuwait"),
        CurrencyInfo("OMR", "OMR ", "Omani Rial", "Oman"),
        CurrencyInfo("BHD", "BHD ", "Bahraini Dinar", "Bahrain"),
        CurrencyInfo("MYR", "RM", "Malaysian Ringgit", "Malaysia"),
        CurrencyInfo("SGD", "S$", "Singapore Dollar", "Singapore"),
        CurrencyInfo("IDR", "Rp", "Indonesian Rupiah", "Indonesia"),
        CurrencyInfo("AUD", "A$", "Australian Dollar", "Australia"),
        CurrencyInfo("CAD", "C$", "Canadian Dollar", "Canada"),
        CurrencyInfo("JPY", "¥", "Japanese Yen", "Japan")
    )

    fun currencyFor(code: String): CurrencyInfo =
        currencies.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: currencies.first()

    fun formatMoney(amount: Double, currencyCode: String): String {
        val c = currencyFor(currencyCode)
        val formatted = if (c.code == "JPY" || c.code == "IDR") {
            String.format(Locale.US, "%,.0f", amount)
        } else {
            String.format(Locale.US, "%,.2f", amount)
        }
        return "${c.symbol}$formatted"
    }

    fun layoutDirectionFor(languageCode: String): LayoutDirection =
        if (languages.firstOrNull { it.code == languageCode }?.isRtl == true) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
}

@Immutable
data class AppStrings(
    val appTitle: String,
    val pinTitle: String,
    val pinSubtitle: String,
    val invalidPin: String,
    val clear: String,
    val signInGoogleOwner: String,
    val registerTab: String,
    val inventoryTab: String,
    val historyTab: String,
    val reportsTab: String,
    val settingsTab: String,
    val searchProductsHint: String,
    val allCategories: String,
    val cartTitle: String,
    val emptyCartTitle: String,
    val emptyCartHint: String,
    val addMoreItems: String,
    val holdOrder: String,
    val heldOrders: String,
    val checkout: String,
    val subtotal: String,
    val discount: String,
    val vat: String,
    val total: String,
    val cash: String,
    val card: String,
    val split: String,
    val creditUtang: String,
    val customerName: String,
    val mobileNumber: String,
    val smsPreview: String,
    val completeSale: String,
    val addProduct: String,
    val editProduct: String,
    val lowStock: String,
    val expiringSoon: String,
    val expired: String,
    val stockLogs: String,
    val importCsv: String,
    val exportCsv: String,
    val exportExcel: String,
    val exportPdf: String,
    val unpaidCredit: String,
    val paidCredit: String,
    val markPaid: String,
    val resendSms: String,
    val refund: String,
    val taxInvoice: String,
    val thermalPrint: String,
    val systemPrint: String,
    val shareImage: String,
    val today: String,
    val days7: String,
    val days30: String,
    val allTime: String,
    val grossSales: String,
    val netRevenue: String,
    val ordersCount: String,
    val unpaidCreditsTotal: String,
    val creditCustomersSummary: String,
    val cloudSyncTitle: String,
    val usersPinAccess: String,
    val storeProfile: String,
    val themeMode: String,
    val languageLabel: String,
    val currencyLabel: String,
    val printerSettings: String,
    val logoutLock: String,
    val pressBackAgainToExit: String,
    val adminOnlyFeature: String,
    val scanBarcode: String,
    val tapEmptyToReturn: String,
    val syncLocalOnly: String,
    val syncLive: String,
    val syncOfflineQueued: String,
    val syncSyncing: String
)

object Translations {
    fun forCode(code: String): AppStrings = when (code) {
        "ar" -> arabic
        "tl" -> filipino
        "hi" -> hindi
        "ur" -> urdu
        else -> english
    }

    private val english = AppStrings(
        appTitle = "SwiftPOS",
        pinTitle = "Staff PIN Access",
        pinSubtitle = "Enter your PIN to open register",
        invalidPin = "Incorrect PIN. Try again.",
        clear = "Clear",
        signInGoogleOwner = "Owner Cloud Sync (Google)",
        registerTab = "Register",
        inventoryTab = "Inventory",
        historyTab = "History",
        reportsTab = "Reports",
        settingsTab = "Settings",
        searchProductsHint = "Search name, SKU or scan barcode...",
        allCategories = "All",
        cartTitle = "Current Cart",
        emptyCartTitle = "Cart is empty",
        emptyCartHint = "Tap products or scan a barcode to start a sale",
        addMoreItems = "Add More Items",
        holdOrder = "Hold",
        heldOrders = "Held",
        checkout = "Checkout",
        subtotal = "Subtotal",
        discount = "Discount",
        vat = "VAT",
        total = "Total",
        cash = "Cash",
        card = "Card",
        split = "Split",
        creditUtang = "Credit (Utang)",
        customerName = "Customer Name",
        mobileNumber = "Mobile Number",
        smsPreview = "SMS Notice Preview",
        completeSale = "Complete Sale",
        addProduct = "Add Product",
        editProduct = "Edit Product",
        lowStock = "Low Stock",
        expiringSoon = "Expiring <30d",
        expired = "EXPIRED",
        stockLogs = "Stock Logs",
        importCsv = "Import CSV",
        exportCsv = "CSV",
        exportExcel = "Excel (.xlsx)",
        exportPdf = "PDF",
        unpaidCredit = "Unpaid Credit",
        paidCredit = "Paid Credit",
        markPaid = "Mark Paid",
        resendSms = "Resend SMS",
        refund = "Refund",
        taxInvoice = "Tax Invoice Receipt",
        thermalPrint = "BT Thermal Print",
        systemPrint = "Print",
        shareImage = "Share Image",
        today = "Today",
        days7 = "7 Days",
        days30 = "30 Days",
        allTime = "All Time",
        grossSales = "Gross Sales",
        netRevenue = "Net Revenue",
        ordersCount = "Orders",
        unpaidCreditsTotal = "Unpaid Credit",
        creditCustomersSummary = "Credit (Utang) Customers",
        cloudSyncTitle = "Cloud Sync & Online Monitoring",
        usersPinAccess = "Users & PIN Access",
        storeProfile = "Store Profile & Tax",
        themeMode = "Appearance",
        languageLabel = "Language & RTL",
        currencyLabel = "Currency",
        printerSettings = "Thermal Printer (ESC/POS)",
        logoutLock = "Lock Register",
        pressBackAgainToExit = "Press back again to exit SwiftPOS",
        adminOnlyFeature = "Admin PIN required to view financial reports",
        scanBarcode = "Scan Barcode",
        tapEmptyToReturn = "Tap outside or drag bar to return & add items",
        syncLocalOnly = "Local Only",
        syncLive = "Cloud Live",
        syncOfflineQueued = "Offline Queued",
        syncSyncing = "Syncing..."
    )

    private val arabic = AppStrings(
        appTitle = "سويفت بوس",
        pinTitle = "دخول الموظفين برمز PIN",
        pinSubtitle = "أدخل رمز المرور لفتح نقطة البيع",
        invalidPin = "رمز PIN غير صحيح. حاول مرة أخرى.",
        clear = "مسح",
        signInGoogleOwner = "مزامنة المالك السحابية (Google)",
        registerTab = "الكاشير",
        inventoryTab = "المخزون",
        historyTab = "السجل",
        reportsTab = "التقارير",
        settingsTab = "الإعدادات",
        searchProductsHint = "ابحث بالاسم أو الباركود...",
        allCategories = "الكل",
        cartTitle = "سلة المبيعات",
        emptyCartTitle = "السلة فارغة",
        emptyCartHint = "اضغط على المنتجات أو امسح الباركود للبدء",
        addMoreItems = "إضافة المزيد من الأصناف",
        holdOrder = "تعليق",
        heldOrders = "معلقة",
        checkout = "إتمام الدفع",
        subtotal = "المجموع الفرعي",
        discount = "الخصم",
        vat = "ضريبة القيمة المضافة",
        total = "الإجمالي",
        cash = "نقدي",
        card = "بطاقة",
        split = "مقسم",
        creditUtang = "آجل (دين)",
        customerName = "اسم العميل",
        mobileNumber = "رقم الجوال",
        smsPreview = "معاينة رسالة SMS",
        completeSale = "تأكيد البيع",
        addProduct = "إضافة منتج",
        editProduct = "تعديل منتج",
        lowStock = "مخزون منخفض",
        expiringSoon = "تنتهي خلال 30 يوم",
        expired = "منتهي الصلاحية",
        stockLogs = "سجل المخزون",
        importCsv = "استيراد CSV",
        exportCsv = "CSV",
        exportExcel = "إكسل (.xlsx)",
        exportPdf = "PDF",
        unpaidCredit = "آجل غير مدفوع",
        paidCredit = "آجل مدفوع",
        markPaid = "تحديد كمدفوع",
        resendSms = "إعادة إرسال SMS",
        refund = "استرجاع",
        taxInvoice = "فاتورة ضريبية",
        thermalPrint = "طباعة حرارية بلوتوث",
        systemPrint = "طباعة",
        shareImage = "مشاركة صورة",
        today = "اليوم",
        days7 = "7 أيام",
        days30 = "30 يوم",
        allTime = "الكل",
        grossSales = "إجمالي المبيعات",
        netRevenue = "صافي الإيرادات",
        ordersCount = "الطلبات",
        unpaidCreditsTotal = "الديون غير المدفوعة",
        creditCustomersSummary = "ملخص عملاء الآجل",
        cloudSyncTitle = "المزامنة السحابية ومراقبة المالك",
        usersPinAccess = "المستخدمون ورموز PIN",
        storeProfile = "بيانات المتجر والضريبة",
        themeMode = "المظهر",
        languageLabel = "اللغة والاتجاه",
        currencyLabel = "العملة",
        printerSettings = "الطابعة الحرارية (ESC/POS)",
        logoutLock = "قفل الكاشير",
        pressBackAgainToExit = "اضغط رجوع مرة أخرى للخروج",
        adminOnlyFeature = "يتطلب صلاحية المدير لعرض التقارير",
        scanBarcode = "مسح الباركود",
        tapEmptyToReturn = "اضغط بالخارج للعودة وإضافة منتجات",
        syncLocalOnly = "محلي فقط",
        syncLive = "متصل بالسحابة",
        syncOfflineQueued = "بانتظار الاتصال",
        syncSyncing = "جارٍ المزامنة..."
    )

    private val filipino = english.copy(
        pinTitle = "Staff PIN Login",
        pinSubtitle = "Ilagay ang PIN para magbukas",
        invalidPin = "Maling PIN. Subukan muli.",
        registerTab = "Kaha",
        inventoryTab = "Imbentaryo",
        historyTab = "Kasaysayan",
        reportsTab = "Ulat",
        settingsTab = "Settings",
        addMoreItems = "Magdagdag Pa ng Item",
        creditUtang = "Utang (Credit)",
        customerName = "Pangalan ng Customer",
        mobileNumber = "Numero ng Mobile",
        unpaidCredit = "Hindi Pa Bayad na Utang",
        paidCredit = "Bayad na Utang",
        markPaid = "Markahan Bayad",
        resendSms = "Ipadala Muli SMS",
        creditCustomersSummary = "Mga Customer na May Utang",
        pressBackAgainToExit = "Pindutin muli ang Back upang lumabas"
    )

    private val hindi = english.copy(
        pinTitle = "स्टाफ पिन लॉगिन",
        pinSubtitle = "रजिस्टर खोलने के लिए पिन दर्ज करें",
        invalidPin = "गलत पिन। पुनः प्रयास करें।",
        registerTab = "रजिस्टर",
        inventoryTab = "इन्वेंटरी",
        historyTab = "इतिहास",
        reportsTab = "रिपोर्ट्स",
        settingsTab = "सेटिंग्स",
        addMoreItems = "और आइटम जोड़ें",
        creditUtang = "उधार (Credit)",
        markPaid = "भुगतान चिह्नित करें",
        pressBackAgainToExit = "बाहर निकलने के लिए फिर से बैक दबाएं"
    )

    private val urdu = arabic.copy(
        appTitle = "سوئفٹ پی او ایس",
        pinTitle = "اسٹاف پن لاگ ان",
        pinSubtitle = "رجسٹر کھولنے کے لیے پن درج کریں",
        invalidPin = "غلط پن۔ دوبارہ کوشش کریں۔",
        registerTab = "رجسٹر",
        inventoryTab = "اسٹاک",
        historyTab = "تاریخ",
        reportsTab = "رپورٹس",
        settingsTab = "سیٹنگز",
        addMoreItems = "مزید اشیاء شامل کریں",
        creditUtang = "ادھار (Credit)",
        markPaid = "ادا شدہ نشان لگائیں",
        pressBackAgainToExit = "باہر نکلنے کے لیے دوبارہ بیک دبائیں"
    )
}
