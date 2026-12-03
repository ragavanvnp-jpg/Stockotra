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
    CYLINDER_EXCHANGE("Cylinder Exchange");

    companion object {
        fun defaultFor(industry: IndustryType): List<String> {
            val base = mutableListOf(
                DASHBOARD.name,
                PRODUCT_MASTER.name,
                CATEGORIES.name,
                INVENTORY.name,
                PURCHASES.name,
                SALES.name,
                CUSTOMERS.name,
                SUPPLIERS.name,
                WAREHOUSES.name,
                BRANCHES.name,
                TRANSFERS.name,
                RETURNS.name,
                QR_BARCODE.name,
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
