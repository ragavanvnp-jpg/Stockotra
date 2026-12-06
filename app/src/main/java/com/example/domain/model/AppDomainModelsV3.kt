package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class StaffSecurityEventDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val memberUid: String = "",
    val employeeId: String = "",
    val memberName: String = "",
    val eventType: String = "", // LOGIN_SUCCESS, LOGIN_FAILED, LOCKOUT, UNLOCKED, PIN_RESET, SESSION_REVOKED, STATUS_CHANGED
    val detail: String = "",
    val actorUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "memberUid" to memberUid.take(128),
        "employeeId" to employeeId.take(40),
        "memberName" to memberName.take(80),
        "eventType" to eventType.take(48),
        "detail" to detail.take(240),
        "actorUid" to actorUid,
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class VehicleDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val vehicleCode: String = "",
    val registrationNumber: String = "",
    val name: String = "",
    val vehicleType: String = VehicleType.VAN.name,
    val brandModel: String? = null,
    val loadCapacity: String? = null,
    val assignedLocationId: String? = null,
    val assignedLocationName: String? = null,
    val primaryDriverUid: String? = null,
    val primaryDriverName: String? = null,
    val secondaryStaffUid: String? = null,
    val secondaryStaffName: String? = null,
    val fuelType: String? = null,
    val odometerKm: Long = 0L,
    val insuranceExpiryEpochMs: Long? = null,
    val registrationExpiryEpochMs: Long? = null,
    val lastServiceEpochMs: Long? = null,
    val nextServiceDueEpochMs: Long? = null,
    val photoRef: String? = null,
    val status: String = VehicleStatus.AVAILABLE.name,
    val active: Boolean = true,
    val notes: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "vehicleCode" to vehicleCode.take(32),
        "registrationNumber" to registrationNumber.trim().uppercase().take(32),
        "name" to name.take(100),
        "vehicleType" to VehicleType.fromRaw(vehicleType).name,
        "brandModel" to brandModel?.takeIf { it.isNotBlank() }?.take(80),
        "loadCapacity" to loadCapacity?.takeIf { it.isNotBlank() }?.take(40),
        "assignedLocationId" to assignedLocationId?.takeIf { it.isNotBlank() }?.take(128),
        "assignedLocationName" to assignedLocationName?.takeIf { it.isNotBlank() }?.take(80),
        "primaryDriverUid" to primaryDriverUid?.takeIf { it.isNotBlank() }?.take(128),
        "primaryDriverName" to primaryDriverName?.takeIf { it.isNotBlank() }?.take(80),
        "secondaryStaffUid" to secondaryStaffUid?.takeIf { it.isNotBlank() }?.take(128),
        "secondaryStaffName" to secondaryStaffName?.takeIf { it.isNotBlank() }?.take(80),
        "fuelType" to fuelType?.takeIf { it.isNotBlank() }?.take(32),
        "odometerKm" to odometerKm.coerceAtLeast(0L),
        "insuranceExpiryEpochMs" to insuranceExpiryEpochMs?.takeIf { it > 0L },
        "registrationExpiryEpochMs" to registrationExpiryEpochMs?.takeIf { it > 0L },
        "lastServiceEpochMs" to lastServiceEpochMs?.takeIf { it > 0L },
        "nextServiceDueEpochMs" to nextServiceDueEpochMs?.takeIf { it > 0L },
        "photoRef" to photoRef?.takeIf { it.isNotBlank() }?.take(240),
        "status" to VehicleStatus.fromRaw(status).name,
        "active" to active,
        "notes" to notes?.takeIf { it.isNotBlank() }?.take(500),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class VehicleAssignmentDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val vehicleId: String = "",
    val registrationNumber: String = "",
    val staffUid: String = "",
    val staffName: String = "",
    val assignmentRole: String = "PRIMARY_DRIVER", // PRIMARY_DRIVER, HELPER, SECONDARY
    val shiftId: String? = null,
    val shiftName: String? = null,
    val startEpochMs: Long = 0L,
    val endEpochMs: Long? = null,
    val active: Boolean = true,
    val notes: String? = null,
    val assignedByUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "vehicleId" to vehicleId,
        "registrationNumber" to registrationNumber.take(32),
        "staffUid" to staffUid,
        "staffName" to staffName.take(80),
        "assignmentRole" to assignmentRole.take(32),
        "shiftId" to shiftId?.takeIf { it.isNotBlank() }?.take(128),
        "shiftName" to shiftName?.takeIf { it.isNotBlank() }?.take(80),
        "startEpochMs" to startEpochMs.coerceAtLeast(1L),
        "endEpochMs" to endEpochMs?.takeIf { it > 0L },
        "active" to active,
        "notes" to notes?.takeIf { it.isNotBlank() }?.take(300),
        "assignedByUid" to assignedByUid,
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class VehicleMaintenanceDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val vehicleId: String = "",
    val registrationNumber: String = "",
    val maintenanceType: String = "ROUTINE_SERVICE",
    val serviceDateEpochMs: Long = 0L,
    val odometerKm: Long = 0L,
    val costAmount: Double = 0.0,
    val vendorName: String? = null,
    val nextServiceDueEpochMs: Long? = null,
    val receiptRef: String? = null,
    val notes: String? = null,
    val recordedByUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "vehicleId" to vehicleId,
        "registrationNumber" to registrationNumber.take(32),
        "maintenanceType" to maintenanceType.take(48),
        "serviceDateEpochMs" to serviceDateEpochMs.coerceAtLeast(1L),
        "odometerKm" to odometerKm.coerceAtLeast(0L),
        "costAmount" to costAmount.coerceAtLeast(0.0),
        "vendorName" to vendorName?.takeIf { it.isNotBlank() }?.take(100),
        "nextServiceDueEpochMs" to nextServiceDueEpochMs?.takeIf { it > 0L },
        "receiptRef" to receiptRef?.takeIf { it.isNotBlank() }?.take(240),
        "notes" to notes?.takeIf { it.isNotBlank() }?.take(400),
        "recordedByUid" to recordedByUid,
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class VehicleStockBalanceDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val vehicleId: String = "",
    val registrationNumber: String = "",
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val loadedQty: Long = 0L,
    val emptyReturnQty: Long = 0L,
    val damagedQty: Long = 0L,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "vehicleId" to vehicleId,
        "registrationNumber" to registrationNumber.take(32),
        "productId" to productId,
        "productSku" to productSku.take(64),
        "productName" to productName.take(120),
        "loadedQty" to loadedQty.coerceAtLeast(0L),
        "emptyReturnQty" to emptyReturnQty.coerceAtLeast(0L),
        "damagedQty" to damagedQty.coerceAtLeast(0L),
        "memberUids" to memberUids.distinct().take(50),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class WarehouseStockBalanceDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val locationId: String = "",
    val locationCode: String = "",
    val locationName: String = "",
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val quantity: Long = 0L,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "locationId" to locationId,
        "locationCode" to locationCode.take(24),
        "locationName" to locationName.take(80),
        "productId" to productId,
        "productSku" to productSku.take(64),
        "productName" to productName.take(120),
        "quantity" to quantity.coerceAtLeast(0L),
        "memberUids" to memberUids.distinct().take(50),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class CustomerDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val customerCode: String = "",
    val name: String = "",
    val contactPerson: String? = null,
    val mobile: String? = null,
    val whatsapp: String? = null,
    val email: String? = null,
    val billingAddress: String? = null,
    val deliveryAddress: String? = null,
    val vatTrnNumber: String? = null,
    val customerType: String = "RETAIL", // RETAIL, WHOLESALE, CORPORATE, VIP
    val paymentTermsDays: Int = 30,
    val creditLimit: Double = 0.0,
    val openingBalance: Double = 0.0,
    val currentBalance: Double = 0.0,
    val totalInvoiced: Double = 0.0,
    val totalPaid: Double = 0.0,
    val priceTier: String = "STANDARD",
    val notes: String? = null,
    val active: Boolean = true,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "customerCode" to customerCode.take(32).ifBlank { "CUS" },
        "name" to name.take(120),
        "contactPerson" to contactPerson?.takeIf { it.isNotBlank() }?.take(80),
        "mobile" to mobile?.takeIf { it.isNotBlank() }?.take(32),
        "whatsapp" to whatsapp?.takeIf { it.isNotBlank() }?.take(32),
        "email" to email?.takeIf { it.isNotBlank() }?.take(120),
        "billingAddress" to billingAddress?.takeIf { it.isNotBlank() }?.take(220),
        "deliveryAddress" to deliveryAddress?.takeIf { it.isNotBlank() }?.take(220),
        "vatTrnNumber" to vatTrnNumber?.takeIf { it.isNotBlank() }?.take(48),
        "customerType" to customerType.take(24),
        "paymentTermsDays" to paymentTermsDays.coerceIn(0, 365),
        "creditLimit" to creditLimit.coerceAtLeast(0.0),
        "openingBalance" to openingBalance,
        "currentBalance" to currentBalance,
        "totalInvoiced" to totalInvoiced.coerceAtLeast(0.0),
        "totalPaid" to totalPaid.coerceAtLeast(0.0),
        "priceTier" to priceTier.take(24),
        "notes" to notes?.takeIf { it.isNotBlank() }?.take(500),
        "active" to active,
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class SalesLineItem(
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val quantity: Long = 0L,
    val unitPrice: Double = 0.0,
    val discountAmount: Double = 0.0,
    val vatPercent: Double = 5.0,
    val vatAmount: Double = 0.0,
    val lineTotal: Double = 0.0,
    val trackedItemId: String? = null
)

@Keep
@IgnoreExtraProperties
data class SalesOrderDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val docNumber: String = "",
    val docType: String = SalesDocType.SALES_INVOICE.name,
    val customerId: String? = null,
    val customerName: String = "Walk-In Customer",
    val customerTrn: String? = null,
    val customerAddress: String? = null,
    val warehouseId: String? = null,
    val vehicleId: String? = null,
    val vehicleRegNo: String? = null,
    val paymentMethod: String = PaymentMethodType.CASH.name,
    val paymentTermsDays: Int = 0,
    val issueEpochMs: Long = 0L,
    val dueEpochMs: Long = 0L,
    val subtotal: Double = 0.0,
    val discountTotal: Double = 0.0,
    val taxableAmount: Double = 0.0,
    val vatPercent: Double = 5.0,
    val vatAmount: Double = 0.0,
    val grandTotal: Double = 0.0,
    val paidAmount: Double = 0.0,
    val paymentStatus: String = "UNPAID",
    val stockDeducted: Boolean = false,
    val linkedSourceDocId: String? = null,
    val cancellationReason: String? = null,
    val items: List<SalesLineItem> = emptyList(),
    val notes: String? = null,
    val createdByUid: String = "",
    val createdByName: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val lineMaps = items.take(60).map { l ->
            mapOf(
                "productId" to l.productId,
                "productSku" to l.productSku.take(64),
                "productName" to l.productName.take(120),
                "quantity" to l.quantity.coerceAtLeast(0L),
                "unitPrice" to l.unitPrice.coerceAtLeast(0.0),
                "discountAmount" to l.discountAmount.coerceAtLeast(0.0),
                "vatPercent" to l.vatPercent.coerceIn(0.0, 100.0),
                "vatAmount" to l.vatAmount.coerceAtLeast(0.0),
                "lineTotal" to l.lineTotal.coerceAtLeast(0.0),
                "trackedItemId" to l.trackedItemId?.takeIf { it.isNotBlank() }?.take(64)
            ).filterValues { it != null }
        }
        return mapOf(
            "companyId" to companyId,
            "docNumber" to docNumber.take(48),
            "docType" to SalesDocType.fromRaw(docType).name,
            "customerId" to customerId?.takeIf { it.isNotBlank() }?.take(128),
            "customerName" to customerName.take(120),
            "customerTrn" to customerTrn?.takeIf { it.isNotBlank() }?.take(48),
            "customerAddress" to customerAddress?.takeIf { it.isNotBlank() }?.take(220),
            "warehouseId" to warehouseId?.takeIf { it.isNotBlank() }?.take(128),
            "vehicleId" to vehicleId?.takeIf { it.isNotBlank() }?.take(128),
            "vehicleRegNo" to vehicleRegNo?.takeIf { it.isNotBlank() }?.take(32),
            "paymentMethod" to PaymentMethodType.fromRaw(paymentMethod).name,
            "paymentTermsDays" to paymentTermsDays.coerceIn(0, 365),
            "issueEpochMs" to issueEpochMs.coerceAtLeast(1L),
            "dueEpochMs" to dueEpochMs.coerceAtLeast(1L),
            "subtotal" to subtotal.coerceAtLeast(0.0),
            "discountTotal" to discountTotal.coerceAtLeast(0.0),
            "taxableAmount" to taxableAmount.coerceAtLeast(0.0),
            "vatPercent" to vatPercent.coerceIn(0.0, 100.0),
            "vatAmount" to vatAmount.coerceAtLeast(0.0),
            "grandTotal" to grandTotal.coerceAtLeast(0.0),
            "paidAmount" to paidAmount.coerceAtLeast(0.0),
            "paymentStatus" to paymentStatus.take(24),
            "stockDeducted" to stockDeducted,
            "linkedSourceDocId" to linkedSourceDocId?.takeIf { it.isNotBlank() }?.take(128),
            "cancellationReason" to cancellationReason?.takeIf { it.isNotBlank() }?.take(240),
            "items" to lineMaps,
            "notes" to notes?.takeIf { it.isNotBlank() }?.take(500),
            "createdByUid" to createdByUid,
            "createdByName" to createdByName?.takeIf { it.isNotBlank() }?.take(80),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class PaymentDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val receiptNumber: String = "",
    val entryKind: String = PaymentEntryKind.RECEIPT.name,
    val method: String = PaymentMethodType.CASH.name,
    val customerId: String? = null,
    val customerName: String? = null,
    val salesOrderId: String? = null,
    val salesDocNumber: String? = null,
    val financeAccountId: String? = null,
    val amount: Double = 0.0,
    val externalRef: String? = null, // Bank transfer ref, cheque #, terminal auth code (NO CVV/PAN)
    val paymentEpochMs: Long = 0L,
    val notes: String? = null,
    val reversedByEntryId: String? = null,
    val createdByUid: String = "",
    val createdByName: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "receiptNumber" to receiptNumber.take(48),
        "entryKind" to PaymentEntryKind.fromRaw(entryKind).name,
        "method" to PaymentMethodType.fromRaw(method).name,
        "customerId" to customerId?.takeIf { it.isNotBlank() }?.take(128),
        "customerName" to customerName?.takeIf { it.isNotBlank() }?.take(120),
        "salesOrderId" to salesOrderId?.takeIf { it.isNotBlank() }?.take(128),
        "salesDocNumber" to salesDocNumber?.takeIf { it.isNotBlank() }?.take(48),
        "financeAccountId" to financeAccountId?.takeIf { it.isNotBlank() }?.take(128),
        "amount" to amount.coerceAtLeast(0.0),
        "externalRef" to externalRef?.takeIf { it.isNotBlank() }?.take(64),
        "paymentEpochMs" to paymentEpochMs.coerceAtLeast(1L),
        "notes" to notes?.takeIf { it.isNotBlank() }?.take(400),
        "reversedByEntryId" to reversedByEntryId?.takeIf { it.isNotBlank() }?.take(128),
        "createdByUid" to createdByUid,
        "createdByName" to createdByName?.takeIf { it.isNotBlank() }?.take(80),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class DeliveryLineItem(
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val scheduledQty: Long = 0L,
    val deliveredQty: Long = 0L,
    val emptyReturnedQty: Long = 0L,
    val trackedItemId: String? = null
)

@Keep
@IgnoreExtraProperties
data class DeliveryDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val deliveryNumber: String = "",
    val status: String = DeliveryStatus.PENDING.name,
    val salesOrderId: String? = null,
    val salesDocNumber: String? = null,
    val customerId: String? = null,
    val customerName: String = "",
    val customerMobile: String? = null,
    val deliveryAddress: String = "",
    val destinationLat: Double? = null,
    val destinationLng: Double? = null,
    val assignedStaffUid: String? = null,
    val assignedStaffName: String? = null,
    val vehicleId: String? = null,
    val vehicleRegNo: String? = null,
    val scheduledEpochMs: Long = 0L,
    val qrValidated: Boolean = false,
    val items: List<DeliveryLineItem> = emptyList(),
    val failedReason: String? = null,
    val podSignatureRef: String? = null,
    val podPhotoRef: String? = null,
    val podLatitude: Double? = null,
    val podLongitude: Double? = null,
    val podTimestampMs: Long? = null,
    val podNotes: String? = null,
    val podConsentRecorded: Boolean = false,
    val emptyReturnRecorded: Boolean = false,
    val createdByUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val lineMaps = items.take(50).map { l ->
            mapOf(
                "productId" to l.productId,
                "productSku" to l.productSku.take(64),
                "productName" to l.productName.take(120),
                "scheduledQty" to l.scheduledQty.coerceAtLeast(0L),
                "deliveredQty" to l.deliveredQty.coerceAtLeast(0L),
                "emptyReturnedQty" to l.emptyReturnedQty.coerceAtLeast(0L),
                "trackedItemId" to l.trackedItemId?.takeIf { it.isNotBlank() }?.take(64)
            ).filterValues { it != null }
        }
        return mapOf(
            "companyId" to companyId,
            "deliveryNumber" to deliveryNumber.take(48),
            "status" to DeliveryStatus.fromRaw(status).name,
            "salesOrderId" to salesOrderId?.takeIf { it.isNotBlank() }?.take(128),
            "salesDocNumber" to salesDocNumber?.takeIf { it.isNotBlank() }?.take(48),
            "customerId" to customerId?.takeIf { it.isNotBlank() }?.take(128),
            "customerName" to customerName.take(120),
            "customerMobile" to customerMobile?.takeIf { it.isNotBlank() }?.take(32),
            "deliveryAddress" to deliveryAddress.take(240),
            "destinationLat" to destinationLat,
            "destinationLng" to destinationLng,
            "assignedStaffUid" to assignedStaffUid?.takeIf { it.isNotBlank() }?.take(128),
            "assignedStaffName" to assignedStaffName?.takeIf { it.isNotBlank() }?.take(80),
            "vehicleId" to vehicleId?.takeIf { it.isNotBlank() }?.take(128),
            "vehicleRegNo" to vehicleRegNo?.takeIf { it.isNotBlank() }?.take(32),
            "scheduledEpochMs" to scheduledEpochMs.coerceAtLeast(1L),
            "qrValidated" to qrValidated,
            "items" to lineMaps,
            "failedReason" to failedReason?.takeIf { it.isNotBlank() }?.take(240),
            "podSignatureRef" to podSignatureRef?.takeIf { it.isNotBlank() }?.take(240),
            "podPhotoRef" to podPhotoRef?.takeIf { it.isNotBlank() }?.take(240),
            "podLatitude" to podLatitude,
            "podLongitude" to podLongitude,
            "podTimestampMs" to podTimestampMs?.takeIf { it > 0L },
            "podNotes" to podNotes?.takeIf { it.isNotBlank() }?.take(400),
            "podConsentRecorded" to podConsentRecorded,
            "emptyReturnRecorded" to emptyReturnRecorded,
            "createdByUid" to createdByUid,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class FinanceAccountDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val accountName: String = "",
    val accountType: String = FinanceAccountType.CASH.name,
    val bankName: String? = null,
    val accountNumberMasked: String? = null,
    val openingBalance: Double = 0.0,
    val currentBalance: Double = 0.0,
    val active: Boolean = true,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "accountName" to accountName.take(80),
        "accountType" to FinanceAccountType.fromRaw(accountType).name,
        "bankName" to bankName?.takeIf { it.isNotBlank() }?.take(80),
        "accountNumberMasked" to accountNumberMasked?.takeIf { it.isNotBlank() }?.take(32),
        "openingBalance" to openingBalance,
        "currentBalance" to currentBalance,
        "active" to active,
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class FinancialEntryDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val voucherNo: String = "",
    val entryType: String = FinanceEntryType.EXPENSE.name,
    val accountId: String = "",
    val accountName: String = "",
    val expenseCategory: String? = null,
    val amount: Double = 0.0,
    val signedDelta: Double = 0.0,
    val paymentMethod: String = PaymentMethodType.CASH.name,
    val linkedVehicleId: String? = null,
    val linkedVehicleReg: String? = null,
    val linkedStaffUid: String? = null,
    val linkedStaffName: String? = null,
    val linkedPartyId: String? = null,
    val linkedPartyName: String? = null,
    val receiptAttachmentRef: String? = null,
    val approvalStatus: String = FinanceApprovalStatus.POSTED.name,
    val reversedEntryId: String? = null,
    val reversalReason: String? = null,
    val entryEpochMs: Long = 0L,
    val notes: String? = null,
    val createdByUid: String = "",
    val createdByName: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "voucherNo" to voucherNo.take(48),
        "entryType" to FinanceEntryType.fromRaw(entryType).name,
        "accountId" to accountId.take(128),
        "accountName" to accountName.take(80),
        "expenseCategory" to expenseCategory?.takeIf { it.isNotBlank() }?.take(32),
        "amount" to amount.coerceAtLeast(0.0),
        "signedDelta" to signedDelta,
        "paymentMethod" to PaymentMethodType.fromRaw(paymentMethod).name,
        "linkedVehicleId" to linkedVehicleId?.takeIf { it.isNotBlank() }?.take(128),
        "linkedVehicleReg" to linkedVehicleReg?.takeIf { it.isNotBlank() }?.take(32),
        "linkedStaffUid" to linkedStaffUid?.takeIf { it.isNotBlank() }?.take(128),
        "linkedStaffName" to linkedStaffName?.takeIf { it.isNotBlank() }?.take(80),
        "linkedPartyId" to linkedPartyId?.takeIf { it.isNotBlank() }?.take(128),
        "linkedPartyName" to linkedPartyName?.takeIf { it.isNotBlank() }?.take(120),
        "receiptAttachmentRef" to receiptAttachmentRef?.takeIf { it.isNotBlank() }?.take(240),
        "approvalStatus" to FinanceApprovalStatus.fromRaw(approvalStatus).name,
        "reversedEntryId" to reversedEntryId?.takeIf { it.isNotBlank() }?.take(128),
        "reversalReason" to reversalReason?.takeIf { it.isNotBlank() }?.take(240),
        "entryEpochMs" to entryEpochMs.coerceAtLeast(1L),
        "notes" to notes?.takeIf { it.isNotBlank() }?.take(400),
        "createdByUid" to createdByUid,
        "createdByName" to createdByName?.takeIf { it.isNotBlank() }?.take(80),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}
