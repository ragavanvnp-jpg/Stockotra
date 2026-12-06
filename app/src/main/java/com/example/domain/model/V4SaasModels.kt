package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CompanyDeviceDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val osVersion: String = "",
    val appVersion: String = "",
    val assignedUserUid: String = "",
    val assignedUserName: String = "",
    val approvalStatus: String = DeviceApprovalStatus.ACTIVE.name,
    val lastSyncEpochMs: Long = 0L,
    val pendingQueueCount: Int = 0,
    val failedQueueCount: Int = 0,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "deviceId" to deviceId.take(128),
        "deviceName" to deviceName.take(100),
        "osVersion" to osVersion.take(64),
        "appVersion" to appVersion.take(32),
        "assignedUserUid" to assignedUserUid.take(128),
        "assignedUserName" to assignedUserName.take(80),
        "approvalStatus" to DeviceApprovalStatus.fromRaw(approvalStatus).name,
        "lastSyncEpochMs" to lastSyncEpochMs.coerceAtLeast(0L),
        "pendingQueueCount" to pendingQueueCount.coerceAtLeast(0),
        "failedQueueCount" to failedQueueCount.coerceAtLeast(0),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class SubscriptionDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val planCode: String = SubscriptionPlan.FREE_TRIAL.name,
    val billingCycle: String = "MONTHLY",
    val status: String = TenantStatus.ACTIVE.name,
    val startEpochMs: Long = 0L,
    val expiryEpochMs: Long = 0L,
    val gracePeriodDays: Int = 7,
    val autoRenew: Boolean = true,
    val priceAmount: Double = 0.0,
    val currencyCode: String = "USD",
    val paymentProvider: String? = null,
    val externalSubscriptionRef: String? = null,
    val maxUsers: Int = 50,
    val maxBranches: Int = 15,
    val maxDevices: Int = 25,
    val maxStorageMb: Int = 10240,
    val renewalReminderSent: Boolean = false,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isExpiredNow(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiryEpochMs > 0L && nowMs > expiryEpochMs + gracePeriodDays.toLong() * 86_400_000L

    fun daysRemaining(nowMs: Long = System.currentTimeMillis()): Int {
        if (expiryEpochMs <= 0L) return 365
        return (((expiryEpochMs - nowMs) / 86_400_000L).toInt()).coerceAtLeast(0)
    }

    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "planCode" to SubscriptionPlan.fromRaw(planCode).name,
        "billingCycle" to (billingCycle.takeIf { it in listOf("MONTHLY", "YEARLY") } ?: "MONTHLY"),
        "status" to TenantStatus.fromRaw(status).name,
        "startEpochMs" to startEpochMs.coerceAtLeast(0L),
        "expiryEpochMs" to expiryEpochMs.coerceAtLeast(0L),
        "gracePeriodDays" to gracePeriodDays.coerceIn(0, 60),
        "autoRenew" to autoRenew,
        "priceAmount" to priceAmount.coerceAtLeast(0.0),
        "currencyCode" to currencyCode.take(6).uppercase(),
        "paymentProvider" to paymentProvider?.takeIf { it.isNotBlank() }?.take(40),
        "externalSubscriptionRef" to externalSubscriptionRef?.takeIf { it.isNotBlank() }?.take(128),
        "maxUsers" to maxUsers.coerceAtLeast(1),
        "maxBranches" to maxBranches.coerceAtLeast(1),
        "maxDevices" to maxDevices.coerceAtLeast(1),
        "maxStorageMb" to maxStorageMb.coerceAtLeast(50),
        "renewalReminderSent" to renewalReminderSent,
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class SupportAccessGrantDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val supportAgentUid: String = "",
    val supportAgentEmail: String? = null,
    val authorizedByUid: String = "",
    val authorizedByName: String = "",
    val reason: String = "",
    val status: String = SupportAccessStatus.ACTIVE.name,
    val grantedAtEpochMs: Long = 0L,
    val expiresAtEpochMs: Long = 0L,
    val revokedAtEpochMs: Long? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isCurrentlyActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        SupportAccessStatus.fromRaw(status) == SupportAccessStatus.ACTIVE &&
            expiresAtEpochMs > nowMs &&
            revokedAtEpochMs == null

    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "supportAgentUid" to supportAgentUid.take(128),
        "supportAgentEmail" to supportAgentEmail?.takeIf { it.isNotBlank() }?.take(120),
        "authorizedByUid" to authorizedByUid.take(128),
        "authorizedByName" to authorizedByName.take(80),
        "reason" to reason.take(240),
        "status" to SupportAccessStatus.fromRaw(status).name,
        "grantedAtEpochMs" to grantedAtEpochMs.coerceAtLeast(0L),
        "expiresAtEpochMs" to expiresAtEpochMs.coerceAtLeast(0L),
        "revokedAtEpochMs" to revokedAtEpochMs?.takeIf { it > 0L },
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class BackupRecordDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val backupLabel: String = "",
    val destination: String = "LOCAL_ENCRYPTED_FILE",
    val scheduleMode: String = BackupScheduleMode.MANUAL.name,
    val driveFileId: String? = null,
    val sha256Checksum: String = "",
    val encryptionAlg: String = "AES-256-GCM",
    val sizeBytes: Long = 0L,
    val totalRecords: Int = 0,
    val status: String = "VERIFIED",
    val createdByUid: String = "",
    val createdByName: String = "",
    val lastRestoredAtEpochMs: Long? = null,
    val lastRestoredByUid: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "backupLabel" to backupLabel.take(120),
        "destination" to destination.take(40),
        "scheduleMode" to BackupScheduleMode.fromRaw(scheduleMode).name,
        "driveFileId" to driveFileId?.takeIf { it.isNotBlank() }?.take(160),
        "sha256Checksum" to sha256Checksum.take(128),
        "encryptionAlg" to encryptionAlg.take(32),
        "sizeBytes" to sizeBytes.coerceAtLeast(0L),
        "totalRecords" to totalRecords.coerceAtLeast(0),
        "status" to status.take(32),
        "createdByUid" to createdByUid.take(128),
        "createdByName" to createdByName.take(80),
        "lastRestoredAtEpochMs" to lastRestoredAtEpochMs?.takeIf { it > 0L },
        "lastRestoredByUid" to lastRestoredByUid?.takeIf { it.isNotBlank() }?.take(128),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class CustomDomainDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val hostname: String = "",
    val verificationToken: String = "",
    val verificationStatus: String = "PENDING_DNS",
    val tlsStatus: String = "PENDING_PROVISION",
    val primaryDomain: Boolean = true,
    val redirectToPrimary: Boolean = true,
    val configuredByUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "hostname" to hostname.lowercase().trim().take(120),
        "verificationToken" to verificationToken.take(96),
        "verificationStatus" to verificationStatus.take(32),
        "tlsStatus" to tlsStatus.take(32),
        "primaryDomain" to primaryDomain,
        "redirectToPrimary" to redirectToPrimary,
        "configuredByUid" to configuredByUid.take(128),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class AnnouncementDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val title: String = "",
    val body: String = "",
    val category: String = "SYSTEM",
    val priority: String = "NORMAL",
    val createdByUid: String = "",
    val createdByName: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "title" to title.take(120),
        "body" to body.take(500),
        "category" to category.take(32),
        "priority" to priority.take(24),
        "createdByUid" to createdByUid.take(128),
        "createdByName" to createdByName.take(80),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

data class AppReleaseMetadata(
    val currentVersionCode: Int,
    val currentVersionName: String,
    val latestVersionCode: Int,
    val latestVersionName: String,
    val isMandatory: Boolean,
    val releaseNotes: String,
    val releasePageUrl: String
)
