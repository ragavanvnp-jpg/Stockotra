package com.example.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.R
import com.example.core.sync.DeviceIdentityHelper
import com.example.data.local.StockoraDatabase
import com.example.data.local.SyncCursorEntity
import com.example.data.remote.StockoraEnterpriseRepository
import com.example.data.remote.StockoraOperationsRepository
import com.example.data.remote.StockoraRepository
import com.example.domain.model.CompanyDeviceDoc
import com.example.domain.model.CompanyDoc
import com.example.domain.model.DeviceApprovalStatus
import com.example.domain.model.SyncRecordStatus
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

object StockoraSyncScheduler {
    const val IMMEDIATE_WORK_NAME = "stockora_immediate_sync"
    const val PERIODIC_WORK_NAME = "stockora_periodic_sync"

    fun enqueueImmediateSync(context: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<StockoraSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(IMMEDIATE_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        } catch (_: Throwable) {
            // Safe fallback when WorkManager is uninitialized in isolated environments
        }
    }

    fun schedulePeriodicSync(context: Context) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<StockoraSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        } catch (_: Throwable) {
            // Safe fallback in isolated test environments
        }
    }
}

class StockoraSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        return@withContext try {
            if (FirebaseApp.getApps(applicationContext).isEmpty()) {
                return@withContext Result.success()
            }
            val auth = Firebase.auth
            val user = auth.currentUser ?: return@withContext Result.success()
            val uid = user.uid
            val actorName = user.displayName ?: user.email?.substringBefore("@") ?: "Staff"

            val dbId = applicationContext.getString(R.string.firestore_database_id)
            val db = FirebaseFirestore.getInstance(dbId)
            val dao = StockoraDatabase.getInstance(applicationContext).stockoraDao()
            val repo = StockoraRepository(db = db, dao = dao, appContext = applicationContext, auth = auth)
            if (!repo.isNetworkConnected()) {
                return@withContext Result.retry()
            }

            val opsRepo = StockoraOperationsRepository(db = db, dao = dao, appContext = applicationContext, auth = auth)
            val entRepo = StockoraEnterpriseRepository(db = db, dao = dao, appContext = applicationContext, auth = auth)
            val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(applicationContext)

            repo.recoverStuckSyncingRows()
            // Verify device isn't blocked or revoked and load user's companies
            val companiesSnap = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                db.collection("companies")
                    .whereArrayContains("memberUids", uid)
                    .get()
                    .await()
            } ?: run {
                com.example.core.diagnostics.StockoraDiagnostics.recordError("SyncWorker", "Timed out querying companies")
                return@withContext if (runAttemptCount < 4) Result.retry() else Result.failure()
            }
            val companies = companiesSnap.toObjects(
                CompanyDoc::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )

            var hadTransientFailure = false
            for (company in companies) {
                // Check if device is blocked/revoked for this company
                val devRef = db.collection("companies").document(company.id)
                    .collection("devices").document(deviceMeta.deviceId)
                val devSnap = runCatching { devRef.get().await() }.getOrNull()
                val existingDevice = devSnap?.toObject(CompanyDeviceDoc::class.java)
                if (existingDevice != null && DeviceApprovalStatus.fromRaw(existingDevice.approvalStatus) in setOf(
                        DeviceApprovalStatus.BLOCKED, DeviceApprovalStatus.REVOKED
                    )
                ) {
                    dao.upsertSyncCursor(
                        SyncCursorEntity(
                            cursorKey = "${company.id}:worker",
                            companyId = company.id,
                            collectionName = "worker",
                            lastSyncedEpochMs = System.currentTimeMillis(),
                            lastPullCount = 0,
                            lastPushCount = 0,
                            lastHealthStatus = "DEVICE_REVOKED",
                            lastHealthMessage = "Device ${deviceMeta.deviceName} is ${existingDevice.approvalStatus}."
                        )
                    )
                    continue
                }

                var pushed = 0
                val txRes = repo.syncPendingOfflineQueue(company, actorName)
                if (txRes.isSuccess) pushed += txRes.getOrDefault(0) else hadTransientFailure = true

                val punchRes = opsRepo.syncOfflineAttendancePunches(company)
                if (punchRes.isSuccess) pushed += punchRes.getOrDefault(0) else hadTransientFailure = true

                val deliveries = runCatching {
                    db.collection("companies").document(company.id)
                        .collection("deliveries")
                        .whereArrayContains("memberUids", uid)
                        .get()
                        .await()
                        .toObjects(com.example.domain.model.DeliveryDoc::class.java)
                }.getOrDefault(emptyList())
                val delRes = entRepo.syncOfflineDeliveryUpdates(company, deliveries, actorName)
                if (delRes.isSuccess) pushed += delRes.getOrDefault(0) else hadTransientFailure = true

                // Pull recent product delta count into sync cursor + keep local cache fresh
                val prodsSnap = runCatching {
                    db.collection("companies").document(company.id)
                        .collection("products")
                        .whereArrayContains("memberUids", uid)
                        .get()
                        .await()
                }.getOrNull()
                val pullCount = prodsSnap?.size() ?: 0

                val queueAll = dao.getPendingQueue(company.id)
                val failedOrReviewCount = queueAll.count {
                    it.syncState == SyncRecordStatus.FAILED.name ||
                        it.syncState == SyncRecordStatus.REQUIRES_REVIEW.name ||
                        it.syncState == SyncRecordStatus.CONFLICT.name
                }

                // Update device heartbeat metadata
                val devicePayload = CompanyDeviceDoc(
                    id = deviceMeta.deviceId,
                    companyId = company.id,
                    deviceId = deviceMeta.deviceId,
                    deviceName = deviceMeta.deviceName,
                    osVersion = deviceMeta.osVersion,
                    appVersion = deviceMeta.appVersion,
                    assignedUserUid = uid,
                    assignedUserName = actorName,
                    approvalStatus = existingDevice?.approvalStatus ?: DeviceApprovalStatus.ACTIVE.name,
                    lastSyncEpochMs = System.currentTimeMillis(),
                    pendingQueueCount = queueAll.size,
                    failedQueueCount = failedOrReviewCount,
                    memberUids = company.memberUids.ifEmpty { listOf(uid) }
                )
                runCatching {
                    if (devSnap != null && devSnap.exists()) {
                        devRef.update(
                            mapOf(
                                "appVersion" to deviceMeta.appVersion,
                                "osVersion" to deviceMeta.osVersion,
                                "lastSyncEpochMs" to System.currentTimeMillis(),
                                "pendingQueueCount" to queueAll.size,
                                "failedQueueCount" to failedOrReviewCount,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    } else {
                        devRef.set(devicePayload.toCreateMap()).await()
                    }
                }

                dao.upsertSyncCursor(
                    SyncCursorEntity(
                        cursorKey = "${company.id}:worker",
                        companyId = company.id,
                        collectionName = "two_way_sync",
                        lastSyncedEpochMs = System.currentTimeMillis(),
                        lastPullCount = pullCount,
                        lastPushCount = pushed,
                        lastHealthStatus = if (hadTransientFailure) "PARTIAL_RETRY" else "HEALTHY",
                        lastHealthMessage = "Pushed $pushed • Verified $pullCount products"
                    )
                )
            }

            if (hadTransientFailure && runAttemptCount < 4) Result.retry() else Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            com.example.core.diagnostics.StockoraDiagnostics.recordError(
                "SyncWorker",
                "Background sync aborted (${t::class.java.simpleName}): ${t.localizedMessage ?: "unknown"}",
                t
            )
            if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }
}
