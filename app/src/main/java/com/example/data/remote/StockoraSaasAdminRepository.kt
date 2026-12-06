package com.example.data.remote

import android.content.Context
import com.example.BuildConfig
import com.example.core.sync.DeviceIdentityHelper
import com.example.domain.model.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

/**
 * Modular repository for STOCKORA v4 SaaS capabilities:
 * - Multi-device registry, session revocation, & queue visibility
 * - Subscription lifecycle & non-destructive expiry enforcement
 * - Time-bounded Admin-authorized Super Admin support access grants
 * - Encrypted backup records, custom web domains, and tenant announcements
 */
class StockoraSaasAdminRepository(
    private val db: FirebaseFirestore,
    private val appContext: Context,
    private val auth: FirebaseAuth
) {
    private fun requireUid(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Authenticated Google session required.")

    private inline fun <reified T> observeSubcollection(
        companyId: String,
        subcollection: String,
        userId: String
    ): Flow<List<T>> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        emitAll(
            db.collection("companies").document(companyId).collection(subcollection)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap -> snap.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { err ->
                    if (err is CancellationException) throw err
                    emit(emptyList())
                }
        )
    }

    fun observeDevices(companyId: String, userId: String): Flow<List<CompanyDeviceDoc>> =
        observeSubcollection<CompanyDeviceDoc>(companyId, "devices", userId).map { list ->
            list.sortedByDescending { it.lastSyncEpochMs }
        }

    fun observeSubscriptions(companyId: String, userId: String): Flow<List<SubscriptionDoc>> =
        observeSubcollection<SubscriptionDoc>(companyId, "subscriptions", userId).map { list ->
            list.sortedByDescending { it.expiryEpochMs }
        }

    fun observeSupportGrants(companyId: String, userId: String): Flow<List<SupportAccessGrantDoc>> =
        observeSubcollection<SupportAccessGrantDoc>(companyId, "supportGrants", userId).map { list ->
            list.sortedByDescending { it.grantedAtEpochMs }
        }

    fun observeBackupRecords(companyId: String, userId: String): Flow<List<BackupRecordDoc>> =
        observeSubcollection<BackupRecordDoc>(companyId, "backups", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeCustomDomains(companyId: String, userId: String): Flow<List<CustomDomainDoc>> =
        observeSubcollection<CustomDomainDoc>(companyId, "customDomains", userId).map { list ->
            list.sortedBy { it.hostname }
        }

    fun observeAnnouncements(companyId: String, userId: String): Flow<List<AnnouncementDoc>> =
        observeSubcollection<AnnouncementDoc>(companyId, "announcements", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    suspend fun registerOrHeartbeatCurrentDevice(
        company: CompanyDoc,
        actorName: String,
        pendingQueueCount: Int = 0,
        failedQueueCount: Int = 0
    ): Result<CompanyDeviceDoc> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val meta = DeviceIdentityHelper.getDeviceMetadata(appContext)
        val memberUids = company.memberUids.ifEmpty { listOf(uid) }
        return try {
            val ref = db.collection("companies").document(company.id)
                .collection("devices").document(meta.deviceId)
            val snap = ref.get().await()
            val existing = snap.toObject(CompanyDeviceDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            if (existing != null) {
                ref.update(
                    mapOf(
                        "deviceName" to meta.deviceName,
                        "osVersion" to meta.osVersion,
                        "appVersion" to meta.appVersion,
                        "assignedUserUid" to uid,
                        "assignedUserName" to actorName.take(80),
                        "lastSyncEpochMs" to System.currentTimeMillis(),
                        "pendingQueueCount" to pendingQueueCount.coerceAtLeast(0),
                        "failedQueueCount" to failedQueueCount.coerceAtLeast(0),
                        "memberUids" to memberUids.distinct().take(50),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(existing.copy(lastSyncEpochMs = System.currentTimeMillis()))
            } else {
                val created = CompanyDeviceDoc(
                    id = meta.deviceId,
                    companyId = company.id,
                    deviceId = meta.deviceId,
                    deviceName = meta.deviceName,
                    osVersion = meta.osVersion,
                    appVersion = meta.appVersion,
                    assignedUserUid = uid,
                    assignedUserName = actorName,
                    approvalStatus = DeviceApprovalStatus.ACTIVE.name,
                    lastSyncEpochMs = System.currentTimeMillis(),
                    pendingQueueCount = pendingQueueCount,
                    failedQueueCount = failedQueueCount,
                    memberUids = memberUids
                )
                ref.set(created.toCreateMap()).await()
                Result.success(created)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateDeviceApprovalStatus(
        company: CompanyDoc,
        device: CompanyDeviceDoc,
        newStatus: DeviceApprovalStatus,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            db.collection("companies").document(company.id)
                .collection("devices").document(device.deviceId.ifBlank { device.id })
                .update(
                    mapOf(
                        "approvalStatus" to newStatus.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "DEVICE_${newStatus.name}", "Device", device.deviceId,
                "Set device '${device.deviceName}' status to ${newStatus.label}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateCompanySubscription(
        company: CompanyDoc,
        plan: SubscriptionPlan,
        billingCycle: String,
        targetStatus: TenantStatus,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val now = System.currentTimeMillis()
            val durationDays = when {
                plan == SubscriptionPlan.FREE_TRIAL -> 14L
                billingCycle == "YEARLY" -> 365L
                else -> 30L
            }
            val expiry = now + durationDays * 86_400_000L
            val price = if (billingCycle == "YEARLY") plan.yearlyUsd.toDouble() else plan.monthlyUsd.toDouble()

            val subDoc = SubscriptionDoc(
                id = "current",
                companyId = company.id,
                planCode = plan.name,
                billingCycle = billingCycle,
                status = targetStatus.name,
                startEpochMs = now,
                expiryEpochMs = expiry,
                gracePeriodDays = 7,
                autoRenew = targetStatus == TenantStatus.ACTIVE,
                priceAmount = price,
                currencyCode = "USD",
                maxUsers = plan.maxUsers,
                maxBranches = plan.maxBranches,
                maxDevices = plan.maxDevices,
                maxStorageMb = plan.maxStorageMb,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("subscriptions").document("current")
                .set(subDoc.toCreateMap()).await()

            db.collection("companies").document(company.id).update(
                mapOf(
                    "subscriptionPlan" to plan.name,
                    "status" to targetStatus.name,
                    "billingCycle" to billingCycle,
                    "subscriptionExpiresAtEpochMs" to expiry,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            appendAudit(
                company.id, memberUids, actorName,
                "SUBSCRIPTION_UPDATED", "Subscription", company.id,
                "Updated subscription to ${plan.label} ($billingCycle • ${targetStatus.label})"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun grantSupportAccess(
        company: CompanyDoc,
        supportAgentUid: String,
        supportAgentEmail: String?,
        reason: String,
        durationHours: Int,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val cleanAgentUid = supportAgentUid.trim()
            require(cleanAgentUid.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "Support Agent Firebase UID must be alphanumeric/dash/underscore."
            }
            require(reason.trim().length >= 5) { "Provide a clear support reason (min 5 chars)." }
            val safeHours = durationHours.coerceIn(1, 72)
            val now = System.currentTimeMillis()
            val expires = now + safeHours * 3_600_000L
            val grantId = "supg_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            // Grant reads strictly require agent UID inside grant.memberUids AND company grant doc active
            val memberUids = (company.memberUids + uid).distinct().take(50)
            val grant = SupportAccessGrantDoc(
                id = grantId,
                companyId = company.id,
                supportAgentUid = cleanAgentUid,
                supportAgentEmail = supportAgentEmail?.trim()?.ifBlank { null },
                authorizedByUid = uid,
                authorizedByName = actorName,
                reason = reason.trim(),
                status = SupportAccessStatus.ACTIVE.name,
                grantedAtEpochMs = now,
                expiresAtEpochMs = expires,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("supportGrants").document(grantId)
                .set(grant.toCreateMap()).await()
            db.collection("companies").document(company.id)
                .update(
                    mapOf(
                        "activeSupportGrantId" to grantId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "SUPPORT_ACCESS_GRANTED", "SupportGrant", grantId,
                "Granted ${safeHours}h support access to $cleanAgentUid: ${reason.trim()}"
            )
            Result.success(grantId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun revokeSupportAccess(
        company: CompanyDoc,
        grant: SupportAccessGrantDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            db.collection("companies").document(company.id)
                .collection("supportGrants").document(grant.id)
                .update(
                    mapOf(
                        "status" to SupportAccessStatus.REVOKED.name,
                        "revokedAtEpochMs" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            db.collection("companies").document(company.id)
                .update(
                    mapOf(
                        "activeSupportGrantId" to FieldValue.delete(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "SUPPORT_ACCESS_REVOKED", "SupportGrant", grant.id,
                "Revoked support grant for ${grant.supportAgentUid}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveCustomDomain(
        company: CompanyDoc,
        hostname: String,
        actorName: String
    ): Result<CustomDomainDoc> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val cleanHost = hostname.trim().lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')
            require(cleanHost.contains('.') && cleanHost.length in 4..120 && !cleanHost.contains(' ')) {
                "Enter a valid domain hostname (e.g. erp.yourcompany.com)."
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val domId = "dom_${DeviceIdentityHelper.sha256Hex(cleanHost).take(12)}"
            val token = "stockora-verify=${DeviceIdentityHelper.sha256Hex("${company.id}:$cleanHost").take(24)}"
            val doc = CustomDomainDoc(
                id = domId,
                companyId = company.id,
                hostname = cleanHost,
                verificationToken = token,
                verificationStatus = "PENDING_DNS",
                tlsStatus = "PENDING_PROVISION",
                primaryDomain = true,
                redirectToPrimary = true,
                configuredByUid = uid,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("customDomains").document(domId)
                .set(doc.toCreateMap()).await()
            db.collection("companies").document(company.id).update(
                mapOf(
                    "customDomainHost" to cleanHost,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "CUSTOM_DOMAIN_SAVED", "CustomDomain", domId,
                "Configured web domain $cleanHost (pending DNS TXT verification)"
            )
            Result.success(doc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordBackupMetadata(
        company: CompanyDoc,
        backup: BackupRecordDoc,
        scheduleMode: BackupScheduleMode,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val id = backup.id.ifBlank { "bkp_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
            val clean = backup.copy(
                id = id,
                companyId = company.id,
                scheduleMode = scheduleMode.name,
                createdByUid = uid,
                createdByName = actorName,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("backups").document(id)
                .set(clean.toCreateMap()).await()
            db.collection("companies").document(company.id).update(
                mapOf(
                    "driveBackupSchedule" to scheduleMode.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "BACKUP_CREATED", "Backup", id,
                "Created ${clean.encryptionAlg} backup (${clean.totalRecords} records, ${clean.destination})"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun postAnnouncement(
        company: CompanyDoc,
        title: String,
        body: String,
        category: String,
        priority: String,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            require(title.trim().length >= 2 && body.trim().length >= 3) { "Title and message required." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val annId = "ann_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val ann = AnnouncementDoc(
                id = annId,
                companyId = company.id,
                title = title.trim(),
                body = body.trim(),
                category = category,
                priority = priority,
                createdByUid = uid,
                createdByName = actorName,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("announcements").document(annId)
                .set(ann.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkAppUpdateMetadata(): AppReleaseMetadata {
        val currentCode = BuildConfig.VERSION_CODE
        val currentName = BuildConfig.VERSION_NAME
        return try {
            val snap = db.collection("platformConfig").document("androidRelease").get().await()
            if (snap.exists()) {
                val latestCode = (snap.getLong("latestVersionCode") ?: currentCode.toLong()).toInt()
                val latestName = snap.getString("latestVersionName") ?: currentName
                val mandatory = snap.getBoolean("isMandatory") ?: false
                val notes = snap.getString("releaseNotes") ?: "You are running the latest STOCKORA build."
                val url = snap.getString("releasePageUrl") ?: "https://github.com"
                AppReleaseMetadata(currentCode, currentName, latestCode, latestName, mandatory, notes, url)
            } else {
                AppReleaseMetadata(
                    currentVersionCode = currentCode,
                    currentVersionName = currentName,
                    latestVersionCode = currentCode,
                    latestVersionName = currentName,
                    isMandatory = false,
                    releaseNotes = "STOCKORA v$currentName (Build $currentCode) is up to date.",
                    releasePageUrl = "https://github.com"
                )
            }
        } catch (_: Exception) {
            AppReleaseMetadata(
                currentVersionCode = currentCode,
                currentVersionName = currentName,
                latestVersionCode = currentCode,
                latestVersionName = currentName,
                isMandatory = false,
                releaseNotes = "Installed version: v$currentName (Build $currentCode). Connect online to check for updates.",
                releasePageUrl = "https://github.com"
            )
        }
    }

    private suspend fun appendAudit(
        companyId: String,
        memberUids: List<String>,
        actorName: String,
        action: String,
        entityType: String,
        entityId: String,
        summary: String
    ) {
        val uid = auth.currentUser?.uid ?: return
        val logId = "aud_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val log = AuditLogDoc(
            companyId = companyId,
            actorUid = uid,
            actorName = actorName,
            action = action,
            entityType = entityType,
            entityId = entityId,
            summary = summary,
            memberUids = memberUids
        )
        runCatching {
            db.collection("companies").document(companyId)
                .collection("auditLogs").document(logId)
                .set(log.toCreateMap()).await()
        }
    }
}
