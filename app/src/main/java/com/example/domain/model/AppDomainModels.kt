package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class SupplierDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val supplierCode: String = "",
    val companyName: String = "",
    val contactPerson: String? = null,
    val mobile: String? = null,
    val email: String? = null,
    val address: String? = null,
    val country: String? = null,
    val vatTrnNumber: String? = null,
    val paymentTermsDays: Int = 30,
    val creditLimit: Double = 0.0,
    val openingBalance: Double = 0.0,
    val currentBalance: Double = 0.0,
    val totalPurchased: Double = 0.0,
    val totalPaid: Double = 0.0,
    val lastPurchaseEpochMs: Long? = null,
    val logoRef: String? = null,
    val notes: String? = null,
    val active: Boolean = true,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "supplierCode" to supplierCode.take(32).ifBlank { "SUP" },
            "companyName" to companyName.take(120),
            "contactPerson" to contactPerson?.takeIf { it.isNotBlank() }?.take(80),
            "mobile" to mobile?.takeIf { it.isNotBlank() }?.take(32),
            "email" to email?.takeIf { it.isNotBlank() }?.take(120),
            "address" to address?.takeIf { it.isNotBlank() }?.take(220),
            "country" to country?.takeIf { it.isNotBlank() }?.take(64),
            "vatTrnNumber" to vatTrnNumber?.takeIf { it.isNotBlank() }?.take(48),
            "paymentTermsDays" to paymentTermsDays.coerceIn(0, 365),
            "creditLimit" to creditLimit.coerceAtLeast(0.0),
            "openingBalance" to openingBalance,
            "currentBalance" to currentBalance,
            "totalPurchased" to totalPurchased.coerceAtLeast(0.0),
            "totalPaid" to totalPaid.coerceAtLeast(0.0),
            "lastPurchaseEpochMs" to lastPurchaseEpochMs?.takeIf { it > 0L },
            "logoRef" to logoRef?.takeIf { it.isNotBlank() }?.take(240),
            "notes" to notes?.takeIf { it.isNotBlank() }?.take(500),
            "active" to active,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class PurchaseLineItem(
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val orderedQty: Long = 0L,
    val receivedQty: Long = 0L,
    val unitCost: Double = 0.0,
    val discountAmount: Double = 0.0,
    val taxPercent: Double = 5.0,
    val taxAmount: Double = 0.0,
    val lineTotal: Double = 0.0,
    val batchNumber: String? = null,
    val expiryDateEpochMs: Long? = null
)

@Keep
@IgnoreExtraProperties
data class PurchaseOrderDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val poNumber: String = "",
    val supplierInvoiceNo: String? = null,
    val status: String = PurchaseStatus.DRAFT.name,
    val supplierId: String = "",
    val supplierName: String = "",
    val warehouseId: String? = null,
    val warehouseName: String? = null,
    val invoiceAttachmentRef: String? = null,
    val subtotal: Double = 0.0,
    val discountTotal: Double = 0.0,
    val vatPercent: Double = 5.0,
    val vatAmount: Double = 0.0,
    val grandTotal: Double = 0.0,
    val paidAmount: Double = 0.0,
    val paymentStatus: String = "UNPAID",
    val duplicateInvoiceOverrideReason: String? = null,
    val overrideByUid: String? = null,
    val items: List<PurchaseLineItem> = emptyList(),
    val notes: String? = null,
    val createdByUid: String = "",
    val createdByName: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val itemMaps = items.take(50).map { line ->
            mapOf(
                "productId" to line.productId,
                "productSku" to line.productSku.take(64),
                "productName" to line.productName.take(120),
                "orderedQty" to line.orderedQty.coerceAtLeast(0L),
                "receivedQty" to line.receivedQty.coerceAtLeast(0L),
                "unitCost" to line.unitCost.coerceAtLeast(0.0),
                "discountAmount" to line.discountAmount.coerceAtLeast(0.0),
                "taxPercent" to line.taxPercent.coerceIn(0.0, 100.0),
                "taxAmount" to line.taxAmount.coerceAtLeast(0.0),
                "lineTotal" to line.lineTotal.coerceAtLeast(0.0),
                "batchNumber" to line.batchNumber?.takeIf { it.isNotBlank() }?.take(64),
                "expiryDateEpochMs" to line.expiryDateEpochMs?.takeIf { it > 0L }
            ).filterValues { it != null }
        }
        return mapOf(
            "companyId" to companyId,
            "poNumber" to poNumber.take(48),
            "supplierInvoiceNo" to supplierInvoiceNo?.takeIf { it.isNotBlank() }?.take(64),
            "status" to PurchaseStatus.fromRaw(status).name,
            "supplierId" to supplierId,
            "supplierName" to supplierName.take(120),
            "warehouseId" to warehouseId?.takeIf { it.isNotBlank() }?.take(128),
            "warehouseName" to warehouseName?.takeIf { it.isNotBlank() }?.take(80),
            "invoiceAttachmentRef" to invoiceAttachmentRef?.takeIf { it.isNotBlank() }?.take(240),
            "subtotal" to subtotal.coerceAtLeast(0.0),
            "discountTotal" to discountTotal.coerceAtLeast(0.0),
            "vatPercent" to vatPercent.coerceIn(0.0, 100.0),
            "vatAmount" to vatAmount.coerceAtLeast(0.0),
            "grandTotal" to grandTotal.coerceAtLeast(0.0),
            "paidAmount" to paidAmount.coerceAtLeast(0.0),
            "paymentStatus" to paymentStatus.take(24),
            "duplicateInvoiceOverrideReason" to duplicateInvoiceOverrideReason?.takeIf { it.isNotBlank() }?.take(240),
            "overrideByUid" to overrideByUid?.takeIf { it.isNotBlank() }?.take(128),
            "items" to itemMaps,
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
data class QrReplacementEntry(
    val oldQrCode: String = "",
    val newQrCode: String = "",
    val reason: String = "",
    val replacedByUid: String = "",
    val replacedByName: String = "",
    val replacedAtEpochMs: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class TrackedItemDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val itemId: String = "",
    val activeQrCode: String = "",
    val qrHistory: List<QrReplacementEntry> = emptyList(),
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val serialNumber: String? = null,
    val batchNumber: String? = null,
    val expiryDateEpochMs: Long? = null,
    val currentLocationId: String? = null,
    val currentLocationName: String? = null,
    val vehicleId: String? = null,
    val status: String = TrackedItemStatus.AVAILABLE.name,
    val lastMovementId: String? = null,
    val createdByUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        val histMaps = qrHistory.take(50).map { h ->
            mapOf(
                "oldQrCode" to h.oldQrCode.take(128),
                "newQrCode" to h.newQrCode.take(128),
                "reason" to h.reason.take(200),
                "replacedByUid" to h.replacedByUid,
                "replacedByName" to h.replacedByName.take(80),
                "replacedAtEpochMs" to h.replacedAtEpochMs
            )
        }
        return mapOf(
            "companyId" to companyId,
            "itemId" to itemId.take(64),
            "activeQrCode" to activeQrCode.take(128),
            "qrHistory" to histMaps,
            "productId" to productId,
            "productSku" to productSku.take(64),
            "productName" to productName.take(120),
            "serialNumber" to serialNumber?.takeIf { it.isNotBlank() }?.take(64),
            "batchNumber" to batchNumber?.takeIf { it.isNotBlank() }?.take(64),
            "expiryDateEpochMs" to expiryDateEpochMs?.takeIf { it > 0L },
            "currentLocationId" to currentLocationId?.takeIf { it.isNotBlank() }?.take(128),
            "currentLocationName" to currentLocationName?.takeIf { it.isNotBlank() }?.take(80),
            "vehicleId" to vehicleId?.takeIf { it.isNotBlank() }?.take(64),
            "status" to TrackedItemStatus.fromRaw(status).name,
            "lastMovementId" to lastMovementId?.takeIf { it.isNotBlank() }?.take(128),
            "createdByUid" to createdByUid,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class StockMovementDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val movementType: String = StockMovementType.MANUAL_ADJUSTMENT.name,
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val itemId: String? = null,
    val qtyIn: Long = 0L,
    val qtyOut: Long = 0L,
    val previousStock: Long = 0L,
    val newStock: Long = 0L,
    val unitCost: Double = 0.0,
    val fromLocationId: String? = null,
    val toLocationId: String? = null,
    val referenceType: String = "",
    val referenceId: String = "",
    val referenceNo: String = "",
    val idempotencyKey: String = "",
    val overrideNegativeReason: String? = null,
    val notes: String? = null,
    val createdByUid: String = "",
    val createdByName: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "movementType" to StockMovementType.fromRaw(movementType).name,
            "productId" to productId,
            "productSku" to productSku.take(64),
            "productName" to productName.take(120),
            "itemId" to itemId?.takeIf { it.isNotBlank() }?.take(64),
            "qtyIn" to qtyIn.coerceAtLeast(0L),
            "qtyOut" to qtyOut.coerceAtLeast(0L),
            "previousStock" to previousStock,
            "newStock" to newStock,
            "unitCost" to unitCost.coerceAtLeast(0.0),
            "fromLocationId" to fromLocationId?.takeIf { it.isNotBlank() }?.take(128),
            "toLocationId" to toLocationId?.takeIf { it.isNotBlank() }?.take(128),
            "referenceType" to referenceType.take(48),
            "referenceId" to referenceId.take(128),
            "referenceNo" to referenceNo.take(48),
            "idempotencyKey" to idempotencyKey.take(128),
            "overrideNegativeReason" to overrideNegativeReason?.takeIf { it.isNotBlank() }?.take(240),
            "notes" to notes?.takeIf { it.isNotBlank() }?.take(300),
            "createdByUid" to createdByUid,
            "createdByName" to createdByName?.takeIf { it.isNotBlank() }?.take(80),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class ShiftConfigDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val name: String = "",
    val shiftType: String = ShiftType.MORNING.name,
    val startMinuteOfDay: Int = 540, // 09:00
    val endMinuteOfDay: Int = 1080,  // 18:00
    val crossesMidnight: Boolean = false,
    val graceMinutes: Int = 15,
    val breakDurationMinutes: Int = 60,
    val overtimeThresholdMinutes: Int = 480,
    val weeklyOffDays: List<Int> = listOf(7), // Calendar.SUNDAY = 1, SATURDAY = 7
    val active: Boolean = true,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "name" to name.take(80),
            "shiftType" to ShiftType.fromRaw(shiftType).name,
            "startMinuteOfDay" to startMinuteOfDay.coerceIn(0, 1439),
            "endMinuteOfDay" to endMinuteOfDay.coerceIn(0, 1439),
            "crossesMidnight" to crossesMidnight,
            "graceMinutes" to graceMinutes.coerceIn(0, 180),
            "breakDurationMinutes" to breakDurationMinutes.coerceIn(0, 240),
            "overtimeThresholdMinutes" to overtimeThresholdMinutes.coerceIn(60, 960),
            "weeklyOffDays" to weeklyOffDays.distinct().take(7),
            "active" to active,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@Keep
@IgnoreExtraProperties
data class AttendancePolicyDoc(
    @DocumentId val id: String = "default",
    val companyId: String = "",
    val geofenceEnabled: Boolean = false,
    val siteName: String = "Main Workplace",
    val latitude: Double = 25.2048,
    val longitude: Double = 55.2708,
    val radiusMeters: Double = 250.0,
    val allowGpsExceptionWithReason: Boolean = true,
    val selfieRetentionDays: Int = 30,
    val holidayDatesYmd: List<String> = emptyList(),
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "geofenceEnabled" to geofenceEnabled,
            "siteName" to siteName.take(80),
            "latitude" to latitude,
            "longitude" to longitude,
            "radiusMeters" to radiusMeters.coerceIn(25.0, 25000.0),
            "allowGpsExceptionWithReason" to allowGpsExceptionWithReason,
            "selfieRetentionDays" to selfieRetentionDays.coerceIn(7, 365),
            "holidayDatesYmd" to holidayDatesYmd.distinct().take(60),
            "memberUids" to memberUids.distinct().take(50),
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@Keep
@IgnoreExtraProperties
data class AttendancePunchDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val staffUid: String = "",
    val staffName: String = "",
    val staffRole: String = CompanyRole.STAFF.name,
    val shiftId: String? = null,
    val shiftName: String? = null,
    val punchType: String = PunchType.DUTY_IN.name,
    val localDateYmd: String = "",
    val deviceCapturedEpochMs: Long = 0L,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Float? = null,
    val gpsStatus: String = GpsVerificationStatus.UNAVAILABLE_EXCEPTION.name,
    val gpsDistanceMeters: Double? = null,
    val geofenceOverrideReason: String? = null,
    val selfieLocalRef: String? = null,
    val selfieSha256: String? = null,
    val verificationStatus: String = PunchVerificationStatus.SERVER_VERIFIED.name,
    val offlineCaptured: Boolean = false,
    val correctionReason: String? = null,
    val correctedByUid: String? = null,
    val correctedByName: String? = null,
    val originalPunchEpochMs: Long? = null,
    val lateMinutes: Int = 0,
    val earlyLeaveMinutes: Int = 0,
    val breakMinutes: Int = 0,
    val dutyMinutes: Int = 0,
    val overtimeMinutes: Int = 0,
    val clientOfflineId: String? = null,
    val deviceId: String? = null,
    val deviceModel: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "staffUid" to staffUid,
            "staffName" to staffName.take(80),
            "staffRole" to CompanyRole.fromRaw(staffRole).name,
            "shiftId" to shiftId?.takeIf { it.isNotBlank() }?.take(128),
            "shiftName" to shiftName?.takeIf { it.isNotBlank() }?.take(80),
            "punchType" to PunchType.fromRaw(punchType).name,
            "localDateYmd" to localDateYmd.take(16),
            "deviceCapturedEpochMs" to deviceCapturedEpochMs,
            "latitude" to latitude,
            "longitude" to longitude,
            "accuracyMeters" to accuracyMeters,
            "gpsStatus" to GpsVerificationStatus.fromRaw(gpsStatus).name,
            "gpsDistanceMeters" to gpsDistanceMeters,
            "geofenceOverrideReason" to geofenceOverrideReason?.takeIf { it.isNotBlank() }?.take(240),
            "selfieLocalRef" to selfieLocalRef?.takeIf { it.isNotBlank() }?.take(240),
            "selfieSha256" to selfieSha256?.takeIf { it.isNotBlank() }?.take(80),
            "verificationStatus" to PunchVerificationStatus.fromRaw(verificationStatus).name,
            "offlineCaptured" to offlineCaptured,
            "correctionReason" to correctionReason?.takeIf { it.isNotBlank() }?.take(240),
            "correctedByUid" to correctedByUid?.takeIf { it.isNotBlank() }?.take(128),
            "correctedByName" to correctedByName?.takeIf { it.isNotBlank() }?.take(80),
            "originalPunchEpochMs" to originalPunchEpochMs,
            "lateMinutes" to lateMinutes.coerceAtLeast(0),
            "earlyLeaveMinutes" to earlyLeaveMinutes.coerceAtLeast(0),
            "breakMinutes" to breakMinutes.coerceAtLeast(0),
            "dutyMinutes" to dutyMinutes.coerceAtLeast(0),
            "overtimeMinutes" to overtimeMinutes.coerceAtLeast(0),
            "clientOfflineId" to clientOfflineId?.takeIf { it.isNotBlank() }?.take(128),
            "deviceId" to deviceId?.takeIf { it.isNotBlank() }?.take(128),
            "deviceModel" to deviceModel?.takeIf { it.isNotBlank() }?.take(100),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class StockVerificationDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val referenceNo: String = "",
    val locationId: String? = null,
    val locationName: String? = null,
    val productId: String = "",
    val productSku: String = "",
    val productName: String = "",
    val systemStock: Long = 0L,
    val countedStock: Long = 0L,
    val variance: Long = 0L,
    val status: String = TransactionStatus.PENDING_APPROVAL.name,
    val reason: String? = null,
    val countedByUid: String = "",
    val countedByName: String? = null,
    val approvedByUid: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> {
        return mapOf(
            "companyId" to companyId,
            "referenceNo" to referenceNo.take(48),
            "locationId" to locationId?.takeIf { it.isNotBlank() }?.take(128),
            "locationName" to locationName?.takeIf { it.isNotBlank() }?.take(80),
            "productId" to productId,
            "productSku" to productSku.take(64),
            "productName" to productName.take(120),
            "systemStock" to systemStock,
            "countedStock" to countedStock.coerceAtLeast(0L),
            "variance" to (countedStock - systemStock),
            "status" to TransactionStatus.fromRaw(status).name,
            "reason" to reason?.takeIf { it.isNotBlank() }?.take(240),
            "countedByUid" to countedByUid,
            "countedByName" to countedByName?.takeIf { it.isNotBlank() }?.take(80),
            "approvedByUid" to approvedByUid?.takeIf { it.isNotBlank() }?.take(128),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}
