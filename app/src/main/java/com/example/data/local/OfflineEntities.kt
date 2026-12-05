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
    val syncState: String = "PENDING", // PENDING, SYNCING, CONFLICT, FAILED, SYNCED
    val attempts: Int = 0,
    val lastError: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis()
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
