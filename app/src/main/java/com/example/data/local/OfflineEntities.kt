package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "offline_queue")
data class OfflineQueueEntity(
    @PrimaryKey val clientOfflineId: String,
    val companyId: String,
    val referenceNo: String,
    val txType: String,
    val status: String,
    val productId: String?,
    val productName: String?,
    val quantity: Long,
    val unitPrice: Double,
    val taxAmount: Double,
    val discountAmount: Double,
    val totalAmount: Double,
    val paidAmount: Double,
    val partyId: String?,
    val partyName: String?,
    val sourceLocationId: String?,
    val targetLocationId: String?,
    val notes: String?,
    val createdByUid: String,
    val createdByName: String?,
    val syncState: String = "PENDING", // PENDING, SYNCING, REQUIRES_REVIEW, CONFLICT, FAILED, SYNCED
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    // v4 sync metadata
    val deviceId: String = "unknown_device",
    val payloadVersion: Int = 1,
    val dependencyId: String? = null,
    val checksumSha256: String? = null,
    val serverAckEpochMs: Long? = null,
    // v5 encrypted payload + multi-line transfer support
    val encryptedPayload: String? = null,
    val payloadIv: String? = null,
    val linesJson: String? = null
)

@Entity(tableName = "cached_products")
data class CachedProductEntity(
    @PrimaryKey val productId: String,
    val companyId: String,
    val sku: String,
    val barcode: String?,
    val name: String,
    val categoryName: String?,
    val unitOfMeasure: String,
    val sellingPrice: Double,
    val stockQuantity: Long,
    val reorderLevel: Long,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "offline_attendance_punches")
data class OfflineAttendancePunchEntity(
    @PrimaryKey val clientOfflineId: String,
    val companyId: String,
    val staffUid: String,
    val staffName: String,
    val staffRole: String,
    val shiftId: String?,
    val shiftName: String?,
    val punchType: String,
    val localDateYmd: String,
    val deviceCapturedEpochMs: Long,
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float?,
    val gpsStatus: String,
    val gpsDistanceMeters: Double?,
    val geofenceOverrideReason: String?,
    val selfieLocalRef: String?,
    val selfieSha256: String?,
    val syncState: String = "PENDING_VERIFICATION",
    val attempts: Int = 0,
    val lastError: String? = null
)

@Entity(tableName = "cached_customers")
data class CachedCustomerEntity(
    @PrimaryKey val customerId: String,
    val companyId: String,
    val customerCode: String,
    val name: String,
    val mobile: String,
    val whatsapp: String?,
    val taxTrn: String?,
    val creditLimit: Double,
    val currentBalance: Double,
    val active: Boolean,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "offline_delivery_updates")
data class OfflineDeliveryUpdateEntity(
    @PrimaryKey val clientOfflineId: String,
    val companyId: String,
    val deliveryId: String,
    val targetStatus: String,
    val deliveredQty: Long,
    val failedReason: String?,
    val podSignatureRef: String?,
    val podSignatureSha256: String?,
    val podPhotoRef: String?,
    val podPhotoSha256: String?,
    val podLatitude: Double?,
    val podLongitude: Double?,
    val podConsentCaptured: Boolean,
    val podNotes: String?,
    val capturedEpochMs: Long,
    val updatedByUid: String,
    val syncState: String = "PENDING",
    val attempts: Int = 0,
    val lastError: String? = null
)

@Entity(tableName = "sync_cursors")
data class SyncCursorEntity(
    @PrimaryKey val cursorKey: String, // e.g., "$companyId:products"
    val companyId: String,
    val collectionName: String,
    val lastSyncedEpochMs: Long = 0L,
    val lastPullCount: Int = 0,
    val lastPushCount: Int = 0,
    val lastHealthStatus: String = "IDLE",
    val lastHealthMessage: String? = null
)

@Entity(tableName = "cached_warehouse_stock")
data class CachedWarehouseStockEntity(
    @PrimaryKey val balanceId: String,
    val companyId: String,
    val locationId: String,
    val locationCode: String,
    val productId: String,
    val productSku: String,
    val productName: String,
    val quantity: Long,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "cached_workspace")
data class CachedWorkspaceEntity(
    @PrimaryKey val userId: String,
    val activeCompanyId: String?,
    val userProfileJson: String,
    val companiesJson: String,
    val membersJson: String,
    val categoriesJson: String,
    val locationsJson: String,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)
