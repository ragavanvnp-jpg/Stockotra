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
    STOCK_VERIFICATION("Stock Verification");

    companion object {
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
                SUPPLIERS.name,
                WAREHOUSES.name,
                BRANCHES.name,
                TRANSFERS.name,
                RETURNS.name,
                QR_BARCODE.name,
                STOCK_VERIFICATION.name,
                STAFF_ATTENDANCE.name,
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
    MANAGE_USERS("Manage Users"),
    MANAGE_SETTINGS("Manage Settings"),
    MANAGE_INVENTORY("Manage Inventory");

    companion object {
        fun defaultsFor(role: CompanyRole): List<String> = when (role) {
            CompanyRole.COMPANY_OWNER, CompanyRole.COMPANY_ADMIN -> entries.map { it.name }
            CompanyRole.MANAGER -> listOf(
                VIEW, CREATE, EDIT, APPROVE, EXPORT, MANAGE_INVENTORY
            ).map { it.name }
            CompanyRole.SUPERVISOR -> listOf(
                VIEW, CREATE, EDIT, APPROVE, MANAGE_INVENTORY
            ).map { it.name }
            CompanyRole.STAFF -> listOf(VIEW, CREATE).map { it.name }
            CompanyRole.CUSTOM -> listOf(VIEW.name)
        }
    }
}

enum class SubscriptionPlan(val label: String) {
    STARTER("Starter"),
    GROWTH("Growth"),
    ENTERPRISE("Enterprise");

    companion object {
        fun fromRaw(raw: String?): SubscriptionPlan =
            entries.firstOrNull { it.name == raw } ?: ENTERPRISE
    }
}

enum class TenantStatus(val label: String) {
    ACTIVE("Active"),
    TRIAL("Trial"),
    SUSPENDED("Suspended");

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
    TRANSFER_OUT("Transfer Out"),
    TRANSFER_IN("Transfer In"),
    CYCLE_ADJUSTMENT("Cycle Count Adjustment"),
    QR_SCAN_OP("QR Scan Operation"),
    MANUAL_ADJUSTMENT("Manual Adjustment");

    companion object {
        fun fromRaw(raw: String?): StockMovementType =
            entries.firstOrNull { it.name == raw } ?: MANUAL_ADJUSTMENT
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
    PS("ps", "پښتو", true);

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: EN
    }
}

fun formatMoney(amount: Double, currencyCode: String = "USD"): String {
    return try {
        val formatter = NumberFormat.getCurrencyInstance(Locale.US)
        formatter.currency = Currency.getInstance(currencyCode)
        formatter.format(amount)
    } catch (_: Exception) {
        "$currencyCode ${String.format(Locale.US, "%.2f", amount)}"
    }
}
