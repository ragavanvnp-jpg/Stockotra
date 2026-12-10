package com.example.domain.model

import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

enum class IndustryType(val label: String) {
    RETAIL("Retail"),
    WHOLESALE("Wholesale"),
    DISTRIBUTION("Distribution"),
    GAS_DELIVERY("Gas Delivery"),
    MANUFACTURING("Manufacturing"),
    CONSTRUCTION("Construction"),
    AUTOMOTIVE("Automotive"),
    GENERAL_TRADING("General Trading"),
    WAREHOUSING("Warehousing");

    companion object {
        fun fromRaw(raw: String?): IndustryType =
            entries.firstOrNull { it.name == raw } ?: GENERAL_TRADING
    }
}

enum class SaasModule(val title: String) {
    DASHBOARD("Dashboard & Analytics"),
    PRODUCT_MASTER("Product Master"),
    CATEGORIES("Categories & Folders"),
    INVENTORY("Inventory & Stock Ledger"),
    PURCHASES("Purchase Management"),
    SALES("Sales & Invoicing"),
    CUSTOMERS("Customer Management"),
    SUPPLIERS("Supplier Management"),
    WAREHOUSES("Warehouse Management"),
    BRANCHES("Branch Management"),
    TRANSFERS("Stock Transfers"),
    RETURNS("Returns & Exchanges"),
    QR_BARCODE("QR & Barcode Tracking"),
    EXPENSES("Expense Management"),
    PAYMENTS("Payment Tracking"),
    TAX_VAT("Tax & VAT Management"),
    REPORTS("Reports & Export"),
    DOCUMENTS("Document & Invoice Hub"),
    NOTIFICATIONS("Smart Notifications"),
    USERS_ROLES("User & Role Security"),
    BATCH_TRACKING("Batch Tracking"),
    SERIAL_TRACKING("Serial Numbers"),
    CYLINDER_EXCHANGE("Cylinder Exchange"),
    PURCHASE_COMPANIES("Purchase Companies"),
    STAFF_ATTENDANCE("Staff Duty & Attendance"),
    STOCK_VERIFICATION("Stock Verification"),
    STAFF_MASTER("Staff Master & PIN Login"),
    VEHICLES("Vehicle Management"),
    DELIVERIES("Delivery & Dispatch"),
    ACCOUNTS_EXPENSES("Business Accounts & Expenses"),
    CUSTOMER_ACCOUNTS("Customer Receivables");

    companion object {
        val coreLaunchModuleNames: List<String> = listOf(
            PRODUCT_MASTER.name,
            INVENTORY.name,
            WAREHOUSES.name,
            TRANSFERS.name,
            STOCK_VERIFICATION.name,
            QR_BARCODE.name,
            SALES.name,
            PURCHASES.name,
            PURCHASE_COMPANIES.name,
            SUPPLIERS.name,
            CUSTOMERS.name,
            CUSTOMER_ACCOUNTS.name,
            REPORTS.name,
            DOCUMENTS.name
        )

        fun defaultFor(industry: IndustryType): List<String> {
            val base = mutableListOf(
                DASHBOARD.name,
                PRODUCT_MASTER.name,
                CATEGORIES.name,
                INVENTORY.name,
                PURCHASES.name,
                PURCHASE_COMPANIES.name,
                SALES.name,
                CUSTOMERS.name,
                CUSTOMER_ACCOUNTS.name,
                SUPPLIERS.name,
                WAREHOUSES.name,
                BRANCHES.name,
                TRANSFERS.name,
                RETURNS.name,
                QR_BARCODE.name,
                STOCK_VERIFICATION.name,
                STAFF_ATTENDANCE.name,
                STAFF_MASTER.name,
                VEHICLES.name,
                DELIVERIES.name,
                ACCOUNTS_EXPENSES.name,
                EXPENSES.name,
                PAYMENTS.name,
                TAX_VAT.name,
                REPORTS.name,
                DOCUMENTS.name,
                NOTIFICATIONS.name,
                USERS_ROLES.name
            )
            when (industry) {
                IndustryType.GAS_DELIVERY -> base.add(CYLINDER_EXCHANGE.name)
                IndustryType.MANUFACTURING, IndustryType.WHOLESALE -> base.add(BATCH_TRACKING.name)
                IndustryType.AUTOMOTIVE, IndustryType.CONSTRUCTION -> base.add(SERIAL_TRACKING.name)
                else -> {}
            }
            return base
        }
    }
}

enum class CompanyRole(val label: String) {
    COMPANY_OWNER("Company Owner"),
    COMPANY_ADMIN("Company Admin"),
    MANAGER("Manager"),
    SUPERVISOR("Supervisor"),
    STAFF("Staff"),
    CUSTOM("Custom Role");

    companion object {
        fun fromRaw(raw: String?): CompanyRole =
            entries.firstOrNull { it.name == raw } ?: STAFF
    }
}

enum class Permission(val label: String) {
    VIEW("View"),
    CREATE("Create"),
    EDIT("Edit"),
    DELETE("Delete"),
    APPROVE("Approve"),
    EXPORT("Export"),
    PRINT("Print"),
    CONFIGURE("Configure"),
    MANAGE_USERS("Manage Users"),
    MANAGE_SETTINGS("Manage Settings"),
    MANAGE_INVENTORY("Manage Inventory");

    companion object {
        fun defaultsFor(role: CompanyRole): List<String> = when (role) {
            CompanyRole.COMPANY_OWNER, CompanyRole.COMPANY_ADMIN -> entries.map { it.name }
            CompanyRole.MANAGER -> listOf(
                VIEW, CREATE, EDIT, APPROVE, EXPORT, PRINT, MANAGE_INVENTORY
            ).map { it.name }
            CompanyRole.SUPERVISOR -> listOf(
                VIEW, CREATE, EDIT, APPROVE, PRINT, MANAGE_INVENTORY
            ).map { it.name }
            CompanyRole.STAFF -> listOf(VIEW, CREATE, PRINT).map { it.name }
            CompanyRole.CUSTOM -> listOf(VIEW.name)
        }
    }
}

enum class SubscriptionPlan(
    val label: String,
    val maxUsers: Int,
    val maxBranches: Int,
    val maxDevices: Int,
    val maxStorageMb: Int,
    val monthlyUsd: Int,
    val yearlyUsd: Int
) {
    FREE_TRIAL("30-Day Free Trial", 50, 15, 25, 10240, 0, 0),
    STARTER("UAE Launch", 50, 15, 25, 10240, 9, 79),
    GROWTH("UAE Launch", 50, 15, 25, 10240, 9, 79),
    PROFESSIONAL("UAE Launch", 50, 15, 25, 10240, 9, 79),
    BUSINESS("UAE Launch", 150, 40, 60, 25600, 9, 79),
    ENTERPRISE("UAE Launch", 9999, 999, 999, 102400, 9, 79);

    companion object {
        fun fromRaw(raw: String?): SubscriptionPlan =
            entries.firstOrNull { it.name == raw } ?: ENTERPRISE
    }
}

enum class UaeSubscriptionPlan(
    val billingCycleCode: String,
    val displayName: String,
    val badgeText: String?,
    val priceAed: Double,
    val durationDays: Int?,
    val durationYears: Int?,
    val isRecurring: Boolean,
    val isOneTimePayment: Boolean,
    val isLifetime: Boolean,
    val isTrial: Boolean,
    val firestorePlanCode: SubscriptionPlan
) {
    FREE_TRIAL(
        billingCycleCode = "TRIAL_30D",
        displayName = "30-Day Free Trial",
        badgeText = "New Customers",
        priceAed = 0.0,
        durationDays = 30,
        durationYears = null,
        isRecurring = false,
        isOneTimePayment = true,
        isLifetime = false,
        isTrial = true,
        firestorePlanCode = SubscriptionPlan.FREE_TRIAL
    ),
    MONTHLY(
        billingCycleCode = "MONTHLY",
        displayName = "Monthly",
        badgeText = null,
        priceAed = 9.0,
        durationDays = 30,
        durationYears = null,
        isRecurring = true,
        isOneTimePayment = false,
        isLifetime = false,
        isTrial = false,
        firestorePlanCode = SubscriptionPlan.ENTERPRISE
    ),
    YEARLY(
        billingCycleCode = "YEARLY",
        displayName = "Yearly",
        badgeText = "Save 27%",
        priceAed = 79.0,
        durationDays = 365,
        durationYears = 1,
        isRecurring = true,
        isOneTimePayment = false,
        isLifetime = false,
        isTrial = false,
        firestorePlanCode = SubscriptionPlan.ENTERPRISE
    ),
    FIVE_YEAR(
        billingCycleCode = "FIVE_YEAR",
        displayName = "5 Years",
        badgeText = "One-Time",
        priceAed = 249.0,
        durationDays = 1825,
        durationYears = 5,
        isRecurring = false,
        isOneTimePayment = true,
        isLifetime = false,
        isTrial = false,
        firestorePlanCode = SubscriptionPlan.ENTERPRISE
    ),
    SEVEN_YEAR(
        billingCycleCode = "SEVEN_YEAR",
        displayName = "7 Years",
        badgeText = "One-Time",
        priceAed = 349.0,
        durationDays = 2555,
        durationYears = 7,
        isRecurring = false,
        isOneTimePayment = true,
        isLifetime = false,
        isTrial = false,
        firestorePlanCode = SubscriptionPlan.ENTERPRISE
    ),
    LIFETIME(
        billingCycleCode = "LIFETIME",
        displayName = "Lifetime",
        badgeText = "Never Expires",
        priceAed = 499.0,
        durationDays = null,
        durationYears = null,
        isRecurring = false,
        isOneTimePayment = true,
        isLifetime = true,
        isTrial = false,
        firestorePlanCode = SubscriptionPlan.ENTERPRISE
    );

    fun formattedPriceAed(): String =
        if (priceAed == 0.0) "AED 0 (Free)"
        else if (priceAed % 1.0 == 0.0) "AED ${priceAed.toInt()}"
        else "AED ${String.format(Locale.US, "%.2f", priceAed)}"

    fun renewalLabel(): String = when {
        isTrial -> "30-day free trial • No recurring charge"
        isLifetime -> "One-time payment • No recurring renewal • Lifetime access"
        isOneTimePayment -> "One-time payment • No recurring renewal"
        billingCycleCode == "MONTHLY" -> "Recurring monthly • Auto-renews every 30 days"
        else -> "Recurring yearly • Auto-renews every 365 days"
    }

    companion object {
        val coreIncludedFeatures: List<String> = listOf(
            "Manual Stock Entry",
            "QR Code Scanning",
            "Inventory Management",
            "Sales and Purchase Management",
            "Customer Management",
            "Business Reports"
        )

        fun fromBillingCycle(raw: String?, planCode: String? = null): UaeSubscriptionPlan {
            val cleanCycle = raw?.trim()?.uppercase(Locale.US)
            entries.firstOrNull { it.billingCycleCode == cleanCycle }?.let { return it }
            if (planCode?.trim()?.uppercase(Locale.US) == SubscriptionPlan.FREE_TRIAL.name) {
                return FREE_TRIAL
            }
            return when (cleanCycle) {
                "5_YEAR", "5_YEARS", "5Y" -> FIVE_YEAR
                "7_YEAR", "7_YEARS", "7Y" -> SEVEN_YEAR
                else -> MONTHLY
            }
        }
    }
}

enum class TenantStatus(val label: String) {
    ACTIVE("Active"),
    TRIAL("Trial"),
    SUSPENDED("Suspended"),
    EXPIRED("Expired"),
    CANCELLED("Cancelled");

    fun isWriteRestricted(): Boolean = this == SUSPENDED || this == EXPIRED || this == CANCELLED

    companion object {
        fun fromRaw(raw: String?): TenantStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class TransactionType(val label: String, val stockDeltaSign: Int) {
    SALE("Sale", -1),
    PURCHASE("Purchase", 1),
    TRANSFER("Stock Transfer", 0),
    RETURN("Return", 1),
    EXCHANGE("Exchange", 0),
    EXPENSE("Expense", 0),
    PAYMENT_IN("Payment Received", 0),
    PAYMENT_OUT("Payment Sent", 0),
    ADJUSTMENT("Stock Adjustment", 1);

    companion object {
        fun fromRaw(raw: String?): TransactionType =
            entries.firstOrNull { it.name == raw } ?: SALE
    }
}

enum class TransactionStatus(val label: String) {
    DRAFT("Draft"),
    PENDING_APPROVAL("Pending Approval"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled");

    companion object {
        fun fromRaw(raw: String?): TransactionStatus =
            entries.firstOrNull { it.name == raw } ?: COMPLETED
    }
}

enum class LocationType(val label: String) {
    BRANCH("Branch"),
    WAREHOUSE("Warehouse");

    companion object {
        fun fromRaw(raw: String?): LocationType =
            entries.firstOrNull { it.name == raw } ?: WAREHOUSE
    }
}

enum class PartyType(val label: String) {
    CUSTOMER("Customer"),
    SUPPLIER("Supplier");

    companion object {
        fun fromRaw(raw: String?): PartyType =
            entries.firstOrNull { it.name == raw } ?: CUSTOMER
    }
}

enum class PurchaseStatus(val label: String, val increasesStock: Boolean) {
    DRAFT("Draft", false),
    PURCHASE_ORDER("Purchase Order", false),
    PARTIALLY_RECEIVED("Partially Received", true),
    RECEIVED("Received", true),
    RETURNED("Purchase Return", false),
    CANCELLED("Cancelled", false);

    companion object {
        fun fromRaw(raw: String?): PurchaseStatus =
            entries.firstOrNull { it.name == raw } ?: DRAFT
    }
}

enum class TrackedItemStatus(val label: String) {
    AVAILABLE("Available"),
    FULL("Full"),
    EMPTY("Empty"),
    RESERVED("Reserved"),
    IN_TRANSIT("In Transit"),
    DELIVERED("Delivered"),
    DAMAGED("Damaged"),
    RETIRED("Retired");

    companion object {
        fun fromRaw(raw: String?): TrackedItemStatus =
            entries.firstOrNull { it.name == raw } ?: AVAILABLE
    }
}

enum class StockMovementType(val label: String) {
    PURCHASE_IN("Purchase Receiving"),
    PURCHASE_RETURN("Purchase Return"),
    SALE_OUT("Sale Issue"),
    SALES_RETURN("Sales Return"),
    TRANSFER_OUT("Transfer Out"),
    TRANSFER_IN("Transfer In"),
    VEHICLE_LOAD("Vehicle Load (Store -> Vehicle)"),
    VEHICLE_UNLOAD("Vehicle Unload (Vehicle -> Store)"),
    VEHICLE_TRANSFER("Vehicle -> Vehicle Transfer"),
    DELIVERY_DISPATCH("Delivery Issue"),
    EMPTY_RETURN("Empty Return"),
    CYCLE_ADJUSTMENT("Cycle Count Adjustment"),
    QR_SCAN_OP("QR Scan Operation"),
    MANUAL_ADJUSTMENT("Manual Adjustment");

    companion object {
        fun fromRaw(raw: String?): StockMovementType =
            entries.firstOrNull { it.name == raw } ?: MANUAL_ADJUSTMENT
    }
}

enum class StaffAccountStatus(val label: String) {
    ACTIVE("Active"),
    INACTIVE("Inactive"),
    SUSPENDED("Suspended"),
    RESIGNED("Resigned");

    companion object {
        fun fromRaw(raw: String?): StaffAccountStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class VehicleType(val label: String) {
    TRUCK("Truck"),
    VAN("Delivery Van"),
    PICKUP("Pickup"),
    MOTORCYCLE("Motorcycle"),
    TANKER("Tanker"),
    OTHER("Other");

    companion object {
        fun fromRaw(raw: String?): VehicleType =
            entries.firstOrNull { it.name == raw } ?: VAN
    }
}

enum class VehicleStatus(val label: String) {
    AVAILABLE("Available"),
    ASSIGNED("Assigned"),
    ON_DELIVERY("On Delivery"),
    IN_TRANSIT("In Transit"),
    UNDER_MAINTENANCE("Under Maintenance"),
    INACTIVE("Inactive");

    companion object {
        fun fromRaw(raw: String?): VehicleStatus =
            entries.firstOrNull { it.name == raw } ?: AVAILABLE
    }
}

enum class SalesDocType(val label: String, val stockDeltaSign: Int) {
    QUOTATION("Quotation", 0),
    SALES_ORDER("Sales Order", 0),
    SALES_INVOICE("Tax Invoice", -1),
    DELIVERY_ORDER("Delivery Order", -1),
    SALES_RETURN("Sales Return", 1),
    CREDIT_NOTE("Credit Note", 0),
    CANCELLED("Cancelled", 0);

    companion object {
        fun fromRaw(raw: String?): SalesDocType =
            entries.firstOrNull { it.name == raw } ?: SALES_INVOICE
    }
}

enum class PaymentMethodType(val label: String) {
    CASH("Cash"),
    BANK_TRANSFER("Bank Transfer"),
    CARD("Card (POS Ref)"),
    CHEQUE("Cheque"),
    CREDIT("Credit"),
    ADVANCE("Advance");

    companion object {
        fun fromRaw(raw: String?): PaymentMethodType =
            entries.firstOrNull { it.name == raw } ?: CASH
    }
}

enum class PaymentEntryKind(val label: String) {
    RECEIPT("Payment Receipt"),
    ADVANCE("Customer Advance"),
    REFUND("Refund");

    companion object {
        fun fromRaw(raw: String?): PaymentEntryKind =
            entries.firstOrNull { it.name == raw } ?: RECEIPT
    }
}

enum class DeliveryStatus(val label: String) {
    PENDING("Pending"),
    ASSIGNED("Assigned"),
    ACCEPTED("Accepted"),
    PREPARING("Preparing"),
    READY("Ready"),
    IN_TRANSIT("In Transit"),
    ARRIVED("Arrived"),
    DELIVERED("Delivered"),
    PARTIALLY_DELIVERED("Partially Delivered"),
    FAILED("Failed"),
    RETURNED("Returned"),
    CANCELLED("Cancelled");

    companion object {
        fun fromRaw(raw: String?): DeliveryStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class FinanceAccountType(val label: String) {
    CASH("Cash Drawer / Petty Cash"),
    BANK("Bank Account");

    companion object {
        fun fromRaw(raw: String?): FinanceAccountType =
            entries.firstOrNull { it.name == raw } ?: CASH
    }
}

enum class FinanceEntryType(val label: String, val defaultSign: Int) {
    PAYMENT_IN("Customer Receipt", 1),
    PAYMENT_OUT("Vendor Payment Out", -1),
    EXPENSE("Business Expense", -1),
    PURCHASE_PAYMENT("Purchase Payment", -1),
    REFUND("Customer Refund", -1),
    CASH_IN("Cash In", 1),
    CASH_OUT("Cash Out", -1),
    DAILY_CLOSING("Daily Cash Closing", 0),
    REVERSAL("Authorized Reversal", 0);

    companion object {
        fun fromRaw(raw: String?): FinanceEntryType =
            entries.firstOrNull { it.name == raw } ?: EXPENSE
    }
}

enum class ExpenseCategory(val label: String) {
    FUEL("Fuel"),
    VEHICLE_MAINTENANCE("Vehicle Maintenance"),
    STAFF("Staff"),
    RENT("Rent"),
    UTILITIES("Utilities"),
    OFFICE("Office"),
    TRANSPORT("Transport"),
    OTHER("Other");

    companion object {
        fun fromRaw(raw: String?): ExpenseCategory =
            entries.firstOrNull { it.name == raw } ?: OTHER
    }
}

enum class FinanceApprovalStatus(val label: String) {
    POSTED("Posted"),
    PENDING("Pending Approval"),
    APPROVED("Approved"),
    REJECTED("Rejected"),
    REVERSED("Reversed");

    companion object {
        fun fromRaw(raw: String?): FinanceApprovalStatus =
            entries.firstOrNull { it.name == raw } ?: POSTED
    }
}

enum class CostingMethod(val label: String) {
    WEIGHTED_AVG("Weighted Average"),
    FIFO("FIFO"),
    LATEST("Latest Cost");

    companion object {
        fun fromRaw(raw: String?): CostingMethod =
            entries.firstOrNull { it.name == raw } ?: WEIGHTED_AVG
    }
}

enum class PunchType(val label: String) {
    DUTY_IN("Duty IN"),
    DUTY_OUT("Duty OUT"),
    BREAK_START("Break Start"),
    BREAK_END("Break End");

    companion object {
        fun fromRaw(raw: String?): PunchType =
            entries.firstOrNull { it.name == raw } ?: DUTY_IN
    }
}

enum class ShiftType(val label: String) {
    MORNING("Morning Shift"),
    EVENING("Evening Shift"),
    NIGHT("Night Shift"),
    CUSTOM("Custom Shift");

    companion object {
        fun fromRaw(raw: String?): ShiftType =
            entries.firstOrNull { it.name == raw } ?: MORNING
    }
}

enum class GpsVerificationStatus(val label: String) {
    VERIFIED("Verified"),
    OUTSIDE_GEOFENCE("Outside Geofence"),
    UNAVAILABLE_EXCEPTION("GPS Unavailable (Exception)");

    companion object {
        fun fromRaw(raw: String?): GpsVerificationStatus =
            entries.firstOrNull { it.name == raw } ?: UNAVAILABLE_EXCEPTION
    }
}

enum class PunchVerificationStatus(val label: String) {
    SERVER_VERIFIED("Verified"),
    PENDING_VERIFICATION("Pending Verification");

    companion object {
        fun fromRaw(raw: String?): PunchVerificationStatus =
            entries.firstOrNull { it.name == raw } ?: SERVER_VERIFIED
    }
}

enum class ThemeMode {
    LIGHT,
    DARK,
    SYSTEM;

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: LIGHT
    }
}

enum class DashboardWidgetType(val defaultTitle: String) {
    KPI_OVERVIEW("Business KPIs"),
    QUICK_ACTIONS("Quick Actions"),
    REVENUE_CHART("Sales & Expense Analytics"),
    LOW_STOCK_ALERTS("Low Stock Alerts"),
    RECENT_TRANSACTIONS("Recent Ledger"),
    SYNC_HEALTH("Offline & Sync Status");

    companion object {
        fun defaultOrder(): List<String> = entries.map { it.name }
    }
}

enum class AppLanguage(val code: String, val nativeName: String, val isRtl: Boolean) {
    EN("en", "English", false),
    AR("ar", "العربية", true),
    TA("ta", "தமிழ்", false),
    ML("ml", "മലയാളം", false),
    HI("hi", "हिन्दी", false),
    UR("ur", "اردو", true),
    PS("ps", "پښتو", true),
    BN("bn", "বাংলা", false),
    FR("fr", "Français", false),
    ES("es", "Español", false),
    DE("de", "Deutsch", false),
    ZH("zh", "中文", false),
    RU("ru", "Русский", false),
    JA("ja", "日本語", false),
    PT("pt", "Português", false),
    ID("id", "Bahasa Indonesia", false),
    SI("si", "සිංහල", false),
    NE("ne", "नेपाली", false),
    FIL("fil", "Filipino", false),
    TR("tr", "Türkçe", false),
    FA("fa", "فارسی", true);

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: EN
    }
}

enum class SyncRecordStatus(val label: String) {
    PENDING("Pending"),
    SYNCING("Syncing"),
    SYNCED("Synced"),
    FAILED("Failed"),
    REQUIRES_REVIEW("Requires Review"),
    CONFLICT("Conflict");

    companion object {
        fun fromRaw(raw: String?): SyncRecordStatus =
            entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

enum class DeviceApprovalStatus(val label: String) {
    PENDING_APPROVAL("Pending Approval"),
    ACTIVE("Active"),
    BLOCKED("Blocked"),
    REVOKED("Revoked");

    companion object {
        fun fromRaw(raw: String?): DeviceApprovalStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class BackupScheduleMode(val label: String) {
    MANUAL("Manual Only"),
    DAILY("Daily Automated"),
    WEEKLY("Weekly Automated");

    companion object {
        fun fromRaw(raw: String?): BackupScheduleMode =
            entries.firstOrNull { it.name == raw } ?: MANUAL
    }
}

enum class SupportAccessStatus(val label: String) {
    ACTIVE("Active"),
    REVOKED("Revoked"),
    EXPIRED("Expired");

    companion object {
        fun fromRaw(raw: String?): SupportAccessStatus =
            entries.firstOrNull { it.name == raw } ?: EXPIRED
    }
}

fun formatMoney(amount: Double, currencyCode: String = "AED", language: AppLanguage = AppLanguage.EN): String {
    return try {
        val locale = Locale.forLanguageTag(language.code).takeIf { it.language.isNotBlank() } ?: Locale.US
        val formatter = NumberFormat.getCurrencyInstance(locale)
        formatter.currency = Currency.getInstance(currencyCode)
        formatter.format(amount)
    } catch (_: Exception) {
        "$currencyCode ${String.format(Locale.US, "%.2f", amount)}"
    }
}

fun formatCompanyDate(
    epochMs: Long,
    pattern: String? = "yyyy-MM-dd",
    language: AppLanguage = AppLanguage.EN,
    timeZoneId: String? = null
): String {
    return try {
        val safePattern = pattern?.takeIf { it.isNotBlank() } ?: "yyyy-MM-dd"
        val locale = Locale.forLanguageTag(language.code).takeIf { it.language.isNotBlank() } ?: Locale.US
        val sdf = java.text.SimpleDateFormat(safePattern, locale)
        timeZoneId?.trim()?.takeIf { it.isNotBlank() }?.let { tzId ->
            sdf.timeZone = java.util.TimeZone.getTimeZone(tzId)
        }
        sdf.format(java.util.Date(epochMs))
    } catch (_: Exception) {
        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(epochMs))
    }
}

fun formatCompanyDateTime(
    epochMs: Long,
    pattern: String? = "yyyy-MM-dd",
    language: AppLanguage = AppLanguage.EN,
    timeZoneId: String? = null
): String {
    return try {
        val safePattern = pattern?.takeIf { it.isNotBlank() } ?: "yyyy-MM-dd"
        val locale = Locale.forLanguageTag(language.code).takeIf { it.language.isNotBlank() } ?: Locale.US
        val sdf = java.text.SimpleDateFormat("$safePattern HH:mm", locale)
        timeZoneId?.trim()?.takeIf { it.isNotBlank() }?.let { tzId ->
            sdf.timeZone = java.util.TimeZone.getTimeZone(tzId)
        }
        sdf.format(java.util.Date(epochMs))
    } catch (_: Exception) {
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(java.util.Date(epochMs))
    }
}

