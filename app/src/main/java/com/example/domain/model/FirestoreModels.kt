package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfileDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    val activeCompanyId: String? = null,
    val languageCode: String = "en",
    val themeMode: String = ThemeMode.LIGHT.name,
    val dashboardWidgets: List<String> = DashboardWidgetType.defaultOrder(),
    val freeTrialUsed: Boolean = false,
    val freeTrialCompanyId: String? = null,
    val freeTrialUsedAtEpochMs: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "userId" to userId,
            "displayName" to displayName.take(80).ifBlank { "User" },
            "email" to email?.take(120),
            "activeCompanyId" to activeCompanyId?.take(128),
            "languageCode" to AppLanguage.fromCode(languageCode).code,
            "themeMode" to ThemeMode.fromRaw(themeMode).name,
            "dashboardWidgets" to dashboardWidgets.take(20),
            "freeTrialUsed" to freeTrialUsed,
            "freeTrialCompanyId" to freeTrialCompanyId?.takeIf { it.isNotBlank() }?.take(128),
            "freeTrialUsedAtEpochMs" to freeTrialUsedAtEpochMs?.takeIf { it > 0L },
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class CompanyDoc(
    @DocumentId val id: String = "",
    val name: String = "",
    val industryType: String = IndustryType.GENERAL_TRADING.name,
    val ownerId: String = "",
    val memberUids: List<String> = emptyList(),
    val status: String = TenantStatus.ACTIVE.name,
    val subscriptionPlan: String = SubscriptionPlan.ENTERPRISE.name,
    val countryCode: String? = null,
    val regionCode: String? = null,
    val timeZoneId: String? = null,
    val taxRuleCode: String? = null,
    val currencyCode: String = "AED",
    val taxRatePercent: Double = 5.0,
    val vatNumber: String? = null,
    val dateFormat: String? = "yyyy-MM-dd",
    val languageCode: String = "en",
    val primaryColorHex: String? = "#2563EB",
    val tagline: String? = null,
    val enabledModules: List<String> = SaasModule.defaultFor(IndustryType.GENERAL_TRADING),
    val subscriptionExpiresAtEpochMs: Long? = null,
    val billingCycle: String? = null,
    val lifetimeAccess: Boolean = false,
    val lastVerifiedPaymentId: String? = null,
    val customDomainHost: String? = null,
    val driveBackupSchedule: String? = null,
    val lastSyncEpochMs: Long? = null,
    val activeSupportGrantId: String? = null,
    val companyAddress: String? = null,
    val companyPhone: String? = null,
    val invoiceHeaderNote: String? = null,
    val invoiceFooterNote: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "name" to name.take(100),
            "industryType" to IndustryType.fromRaw(industryType).name,
            "ownerId" to ownerId,
            "memberUids" to memberUids.distinct().take(50),
            "status" to TenantStatus.fromRaw(status).name,
            "subscriptionPlan" to SubscriptionPlan.fromRaw(subscriptionPlan).name,
            "countryCode" to countryCode?.takeIf { it.isNotBlank() }?.trim()?.uppercase()?.take(4),
            "regionCode" to regionCode?.takeIf { it.isNotBlank() }?.trim()?.take(64),
            "timeZoneId" to timeZoneId?.takeIf { it.isNotBlank() }?.trim()?.take(64),
            "taxRuleCode" to taxRuleCode?.takeIf { it.isNotBlank() }?.trim()?.uppercase()?.take(40),
            "currencyCode" to currencyCode.take(6).uppercase(),
            "taxRatePercent" to taxRatePercent.coerceIn(0.0, 100.0),
            "vatNumber" to vatNumber?.takeIf { it.isNotBlank() }?.take(40),
            "dateFormat" to dateFormat?.takeIf { it.isNotBlank() }?.take(24),
            "languageCode" to AppLanguage.fromCode(languageCode).code,
            "primaryColorHex" to primaryColorHex?.takeIf { it.isNotBlank() }?.take(16),
            "tagline" to tagline?.takeIf { it.isNotBlank() }?.take(140),
            "enabledModules" to enabledModules.take(30),
            "subscriptionExpiresAtEpochMs" to subscriptionExpiresAtEpochMs?.takeIf { it > 0L },
            "billingCycle" to billingCycle?.takeIf { it.isNotBlank() }?.take(20),
            "lifetimeAccess" to lifetimeAccess,
            "lastVerifiedPaymentId" to lastVerifiedPaymentId?.takeIf { it.isNotBlank() }?.take(128),
            "customDomainHost" to customDomainHost?.takeIf { it.isNotBlank() }?.take(120),
            "driveBackupSchedule" to driveBackupSchedule?.takeIf { it.isNotBlank() }?.take(16),
            "lastSyncEpochMs" to lastSyncEpochMs?.takeIf { it > 0L },
            "activeSupportGrantId" to activeSupportGrantId?.takeIf { it.isNotBlank() }?.take(128),
            "companyAddress" to companyAddress?.takeIf { it.isNotBlank() }?.take(240),
            "companyPhone" to companyPhone?.takeIf { it.isNotBlank() }?.take(40),
            "invoiceHeaderNote" to invoiceHeaderNote?.takeIf { it.isNotBlank() }?.take(200),
            "invoiceFooterNote" to invoiceFooterNote?.takeIf { it.isNotBlank() }?.take(200),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class CompanyMemberDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val userId: String = "",
    val email: String? = null,
    val username: String? = null,
    val displayName: String = "",
    val role: String = CompanyRole.STAFF.name,
    val permissions: List<String> = emptyList(),
    val branchId: String? = null,
    val active: Boolean = true,
    val pinHash: String? = null,
    val pinSalt: String? = null,
    val passwordHash: String? = null,
    val passwordSalt: String? = null,
    val assignedShiftId: String? = null,
    val assignedModules: List<String> = emptyList(),
    val employeeId: String? = null,
    val mobile: String? = null,
    val photoRef: String? = null,
    val designation: String? = null,
    val department: String? = null,
    val joiningDateEpochMs: Long? = null,
    val primaryVehicleId: String? = null,
    val secondaryVehicleId: String? = null,
    val accountStatus: String = StaffAccountStatus.ACTIVE.name,
    val failedPinAttempts: Int = 0,
    val lockedUntilEpochMs: Long? = null,
    val forcePinChange: Boolean = false,
    val forcePasswordChange: Boolean = false,
    val softDeleted: Boolean = false,
    val deletedAtEpochMs: Long? = null,
    val deletedByUid: String? = null,
    val lastLoginEpochMs: Long? = null,
    val activeSessionId: String? = null,
    val sessionExpiresAtEpochMs: Long? = null,
    val notes: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isCurrentlyActive(): Boolean =
        !softDeleted && active && StaffAccountStatus.fromRaw(accountStatus) == StaffAccountStatus.ACTIVE

    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "userId" to userId,
            "email" to email?.takeIf { it.isNotBlank() }?.take(120),
            "username" to username?.takeIf { it.isNotBlank() }?.trim()?.lowercase()?.take(40),
            "displayName" to displayName.take(80).ifBlank { "Member" },
            "role" to CompanyRole.fromRaw(role).name,
            "permissions" to permissions.distinct().take(20),
            "branchId" to branchId?.takeIf { it.isNotBlank() }?.take(128),
            "active" to (active && !softDeleted && StaffAccountStatus.fromRaw(accountStatus) != StaffAccountStatus.DELETED),
            "pinHash" to pinHash?.takeIf { it.isNotBlank() }?.take(128),
            "pinSalt" to pinSalt?.takeIf { it.isNotBlank() }?.take(64),
            "passwordHash" to passwordHash?.takeIf { it.isNotBlank() }?.take(128),
            "passwordSalt" to passwordSalt?.takeIf { it.isNotBlank() }?.take(64),
            "assignedShiftId" to assignedShiftId?.takeIf { it.isNotBlank() }?.take(128),
            "assignedModules" to assignedModules.takeIf { it.isNotEmpty() }?.distinct()?.take(30),
            "employeeId" to employeeId?.takeIf { it.isNotBlank() }?.trim()?.uppercase()?.take(32),
            "mobile" to mobile?.takeIf { it.isNotBlank() }?.take(32),
            "photoRef" to photoRef?.takeIf { it.isNotBlank() }?.take(240),
            "designation" to designation?.takeIf { it.isNotBlank() }?.take(80),
            "department" to department?.takeIf { it.isNotBlank() }?.take(80),
            "joiningDateEpochMs" to joiningDateEpochMs?.takeIf { it > 0L },
            "primaryVehicleId" to primaryVehicleId?.takeIf { it.isNotBlank() }?.take(128),
            "secondaryVehicleId" to secondaryVehicleId?.takeIf { it.isNotBlank() }?.take(128),
            "accountStatus" to StaffAccountStatus.fromRaw(accountStatus).name,
            "failedPinAttempts" to failedPinAttempts.coerceAtLeast(0),
            "lockedUntilEpochMs" to lockedUntilEpochMs?.takeIf { it > 0L },
            "forcePinChange" to forcePinChange,
            "forcePasswordChange" to forcePasswordChange,
            "softDeleted" to softDeleted,
            "deletedAtEpochMs" to deletedAtEpochMs?.takeIf { it > 0L },
            "deletedByUid" to deletedByUid?.takeIf { it.isNotBlank() }?.take(128),
            "lastLoginEpochMs" to lastLoginEpochMs?.takeIf { it > 0L },
            "activeSessionId" to activeSessionId?.takeIf { it.isNotBlank() }?.take(64),
            "sessionExpiresAtEpochMs" to sessionExpiresAtEpochMs?.takeIf { it > 0L },
            "notes" to notes?.takeIf { it.isNotBlank() }?.take(400),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class CategoryDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val name: String = "",
    val parentCategoryId: String? = null,
    val description: String? = null,
    val colorHex: String? = null,
    val sortOrder: Int = 0,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "name" to name.take(80),
            "parentCategoryId" to parentCategoryId?.takeIf { it.isNotBlank() }?.take(128),
            "description" to description?.takeIf { it.isNotBlank() }?.take(240),
            "colorHex" to colorHex?.takeIf { it.isNotBlank() }?.take(16),
            "sortOrder" to sortOrder.takeIf { it != 0 },
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class ProductDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val sku: String = "",
    val barcode: String? = null,
    val name: String = "",
    val categoryId: String? = null,
    val categoryName: String? = null,
    val unitOfMeasure: String = "PCS",
    val costPrice: Double = 0.0,
    val sellingPrice: Double = 0.0,
    val taxRatePercent: Double = 5.0,
    val stockQuantity: Long = 0L,
    val reorderLevel: Long = 5L,
    val minStock: Long? = null,
    val maxStock: Long? = null,
    val reservedStock: Long = 0L,
    val damagedStock: Long = 0L,
    val warehouseId: String? = null,
    val trackBatch: Boolean = false,
    val trackSerial: Boolean = false,
    val cylinderCapacity: String? = null,
    val batchNumber: String? = null,
    val serialNumber: String? = null,
    val brand: String? = null,
    val imageRef: String? = null,
    val costingMethod: String? = null,
    val mfgDateEpochMs: Long? = null,
    val expiryDateEpochMs: Long? = null,
    val active: Boolean = true,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "sku" to sku.take(64),
            "barcode" to barcode?.takeIf { it.isNotBlank() }?.take(128),
            "name" to name.take(120),
            "categoryId" to categoryId?.takeIf { it.isNotBlank() }?.take(128),
            "categoryName" to categoryName?.takeIf { it.isNotBlank() }?.take(80),
            "unitOfMeasure" to unitOfMeasure.take(24).ifBlank { "PCS" },
            "costPrice" to costPrice.coerceAtLeast(0.0),
            "sellingPrice" to sellingPrice.coerceAtLeast(0.0),
            "taxRatePercent" to taxRatePercent.coerceIn(0.0, 100.0),
            "stockQuantity" to stockQuantity.coerceAtLeast(0L),
            "reorderLevel" to reorderLevel.coerceAtLeast(0L),
            "minStock" to minStock?.coerceAtLeast(0L),
            "maxStock" to maxStock?.coerceAtLeast(0L),
            "reservedStock" to reservedStock.takeIf { it > 0L },
            "damagedStock" to damagedStock.takeIf { it > 0L },
            "warehouseId" to warehouseId?.takeIf { it.isNotBlank() }?.take(128),
            "trackBatch" to trackBatch,
            "trackSerial" to trackSerial,
            "cylinderCapacity" to cylinderCapacity?.takeIf { it.isNotBlank() }?.take(32),
            "batchNumber" to batchNumber?.takeIf { it.isNotBlank() }?.take(64),
            "serialNumber" to serialNumber?.takeIf { it.isNotBlank() }?.take(64),
            "brand" to brand?.takeIf { it.isNotBlank() }?.take(80),
            "imageRef" to imageRef?.takeIf { it.isNotBlank() }?.take(240),
            "costingMethod" to costingMethod?.takeIf { it.isNotBlank() }?.take(24),
            "mfgDateEpochMs" to mfgDateEpochMs?.takeIf { it > 0L },
            "expiryDateEpochMs" to expiryDateEpochMs?.takeIf { it > 0L },
            "active" to active,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class LocationDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val code: String = "",
    val name: String = "",
    val locationType: String = LocationType.WAREHOUSE.name,
    val address: String? = null,
    val phone: String? = null,
    val managerName: String? = null,
    val active: Boolean = true,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "code" to code.take(24),
            "name" to name.take(80),
            "locationType" to LocationType.fromRaw(locationType).name,
            "address" to address?.takeIf { it.isNotBlank() }?.take(200),
            "phone" to phone?.takeIf { it.isNotBlank() }?.take(32),
            "managerName" to managerName?.takeIf { it.isNotBlank() }?.take(80),
            "active" to active,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class PartyDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val name: String = "",
    val partyType: String = PartyType.CUSTOMER.name,
    val email: String? = null,
    val phone: String? = null,
    val taxId: String? = null,
    val address: String? = null,
    val balance: Double = 0.0,
    val creditLimit: Double = 0.0,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "name" to name.take(100),
            "partyType" to PartyType.fromRaw(partyType).name,
            "email" to email?.takeIf { it.isNotBlank() }?.take(120),
            "phone" to phone?.takeIf { it.isNotBlank() }?.take(32),
            "taxId" to taxId?.takeIf { it.isNotBlank() }?.take(40),
            "address" to address?.takeIf { it.isNotBlank() }?.take(200),
            "balance" to balance,
            "creditLimit" to creditLimit.coerceAtLeast(0.0),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class TransactionDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val referenceNo: String = "",
    val txType: String = TransactionType.SALE.name,
    val status: String = TransactionStatus.COMPLETED.name,
    val productId: String? = null,
    val productName: String? = null,
    val quantity: Long = 0L,
    val unitPrice: Double = 0.0,
    val taxAmount: Double = 0.0,
    val discountAmount: Double = 0.0,
    val totalAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val partyId: String? = null,
    val partyName: String? = null,
    val sourceLocationId: String? = null,
    val targetLocationId: String? = null,
    val notes: String? = null,
    val createdByUid: String = "",
    val createdByName: String? = null,
    val clientOfflineId: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "referenceNo" to referenceNo.take(48),
            "txType" to TransactionType.fromRaw(txType).name,
            "status" to TransactionStatus.fromRaw(status).name,
            "productId" to productId?.takeIf { it.isNotBlank() }?.take(128),
            "productName" to productName?.takeIf { it.isNotBlank() }?.take(120),
            "quantity" to quantity.coerceAtLeast(0L),
            "unitPrice" to unitPrice.coerceAtLeast(0.0),
            "taxAmount" to taxAmount.coerceAtLeast(0.0),
            "discountAmount" to discountAmount.coerceAtLeast(0.0),
            "totalAmount" to totalAmount.coerceAtLeast(0.0),
            "paidAmount" to paidAmount.coerceAtLeast(0.0),
            "partyId" to partyId?.takeIf { it.isNotBlank() }?.take(128),
            "partyName" to partyName?.takeIf { it.isNotBlank() }?.take(100),
            "sourceLocationId" to sourceLocationId?.takeIf { it.isNotBlank() }?.take(128),
            "targetLocationId" to targetLocationId?.takeIf { it.isNotBlank() }?.take(128),
            "notes" to notes?.takeIf { it.isNotBlank() }?.take(500),
            "createdByUid" to createdByUid,
            "createdByName" to createdByName?.takeIf { it.isNotBlank() }?.take(80),
            "clientOfflineId" to clientOfflineId?.takeIf { it.isNotBlank() }?.take(128),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class AuditLogDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val actorUid: String = "",
    val actorName: String? = null,
    val action: String = "",
    val entityType: String = "",
    val entityId: String = "",
    val summary: String = "",
    val previousValue: String? = null,
    val newValue: String? = null,
    val deviceId: String? = null,
    val deviceModel: String? = null,
    val transactionRef: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "actorUid" to actorUid,
            "actorName" to actorName?.takeIf { it.isNotBlank() }?.take(80),
            "action" to action.take(64),
            "entityType" to entityType.take(64),
            "entityId" to entityId.take(128),
            "summary" to summary.take(240),
            "previousValue" to previousValue?.takeIf { it.isNotBlank() }?.take(200),
            "newValue" to newValue?.takeIf { it.isNotBlank() }?.take(200),
            "deviceId" to deviceId?.takeIf { it.isNotBlank() }?.take(128),
            "deviceModel" to deviceModel?.takeIf { it.isNotBlank() }?.take(100),
            "transactionRef" to transactionRef?.takeIf { it.isNotBlank() }?.take(64),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class NotificationDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val title: String = "",
    val message: String = "",
    val severity: String = "INFO",
    val markedRead: Boolean = false,
    val targetRoles: List<String> = emptyList(),
    val category: String = "SYSTEM",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "title" to title.take(120),
            "message" to message.take(300),
            "severity" to severity.take(20),
            "markedRead" to markedRead,
            "targetRoles" to targetRoles.takeIf { it.isNotEmpty() }?.distinct()?.take(10),
            "category" to category.takeIf { it.isNotBlank() }?.take(32),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}
