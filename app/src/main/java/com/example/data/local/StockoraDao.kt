package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StockoraDao {
    @Query("SELECT * FROM offline_queue WHERE companyId = :companyId ORDER BY createdAtEpochMs DESC")
    fun observeQueueForCompany(companyId: String): Flow<List<OfflineQueueEntity>>

    @Query("SELECT * FROM offline_queue WHERE companyId = :companyId AND syncState IN ('PENDING', 'FAILED') ORDER BY createdAtEpochMs ASC")
    suspend fun getPendingQueue(companyId: String): List<OfflineQueueEntity>

    @Query("SELECT * FROM offline_queue WHERE syncState IN ('PENDING', 'FAILED') ORDER BY createdAtEpochMs ASC")
    suspend fun getAllPendingQueue(): List<OfflineQueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQueueItem(item: OfflineQueueEntity)

    @Query("UPDATE offline_queue SET syncState = :state, attempts = attempts + 1, lastError = :error, serverAckEpochMs = :ackMs WHERE clientOfflineId = :id")
    suspend fun updateQueueState(id: String, state: String, error: String?, ackMs: Long? = null)

    @Query("UPDATE offline_queue SET syncState = 'PENDING', lastError = NULL WHERE companyId = :companyId AND syncState IN ('FAILED', 'REQUIRES_REVIEW', 'CONFLICT')")
    suspend fun resetFailedAndReviewItemsForRetry(companyId: String)

    @Query("DELETE FROM offline_queue WHERE clientOfflineId = :id")
    suspend fun deleteQueueItem(id: String)

    @Query("DELETE FROM offline_queue WHERE companyId = :companyId AND syncState = 'SYNCED'")
    suspend fun clearSyncedItems(companyId: String)

    @Query("SELECT * FROM cached_products WHERE companyId = :companyId ORDER BY name ASC")
    fun observeCachedProducts(companyId: String): Flow<List<CachedProductEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedProducts(items: List<CachedProductEntity>)

    @Query("DELETE FROM cached_products WHERE companyId = :companyId")
    suspend fun clearCachedProducts(companyId: String)

    @Query("SELECT * FROM offline_attendance_punches WHERE companyId = :companyId ORDER BY deviceCapturedEpochMs DESC")
    fun observeOfflineAttendance(companyId: String): Flow<List<OfflineAttendancePunchEntity>>

    @Query("SELECT * FROM offline_attendance_punches WHERE companyId = :companyId AND syncState IN ('PENDING_VERIFICATION', 'FAILED') ORDER BY deviceCapturedEpochMs ASC")
    suspend fun getPendingOfflineAttendance(companyId: String): List<OfflineAttendancePunchEntity>

    @Query("SELECT * FROM offline_attendance_punches WHERE syncState IN ('PENDING_VERIFICATION', 'FAILED') ORDER BY deviceCapturedEpochMs ASC")
    suspend fun getAllPendingOfflineAttendance(): List<OfflineAttendancePunchEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOfflineAttendance(item: OfflineAttendancePunchEntity)

    @Query("UPDATE offline_attendance_punches SET syncState = :state, attempts = attempts + 1, lastError = :error WHERE clientOfflineId = :id")
    suspend fun updateOfflineAttendanceState(id: String, state: String, error: String?)

    @Query("DELETE FROM offline_attendance_punches WHERE clientOfflineId = :id")
    suspend fun deleteOfflineAttendance(id: String)

    @Query("SELECT * FROM cached_customers WHERE companyId = :companyId ORDER BY name ASC")
    fun observeCachedCustomers(companyId: String): Flow<List<CachedCustomerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedCustomers(items: List<CachedCustomerEntity>)

    @Query("DELETE FROM cached_customers WHERE companyId = :companyId")
    suspend fun clearCachedCustomers(companyId: String)

    @Query("SELECT * FROM offline_delivery_updates WHERE companyId = :companyId ORDER BY capturedEpochMs DESC")
    fun observeOfflineDeliveryUpdates(companyId: String): Flow<List<OfflineDeliveryUpdateEntity>>

    @Query("SELECT * FROM offline_delivery_updates WHERE companyId = :companyId AND syncState IN ('PENDING', 'FAILED') ORDER BY capturedEpochMs ASC")
    suspend fun getPendingOfflineDeliveryUpdates(companyId: String): List<OfflineDeliveryUpdateEntity>

    @Query("SELECT * FROM offline_delivery_updates WHERE syncState IN ('PENDING', 'FAILED') ORDER BY capturedEpochMs ASC")
    suspend fun getAllPendingOfflineDeliveryUpdates(): List<OfflineDeliveryUpdateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOfflineDeliveryUpdate(item: OfflineDeliveryUpdateEntity)

    @Query("UPDATE offline_delivery_updates SET syncState = :state, attempts = attempts + 1, lastError = :error WHERE clientOfflineId = :id")
    suspend fun updateOfflineDeliveryState(id: String, state: String, error: String?)

    @Query("DELETE FROM offline_delivery_updates WHERE clientOfflineId = :id")
    suspend fun deleteOfflineDeliveryUpdate(id: String)

    @Query("SELECT * FROM sync_cursors WHERE companyId = :companyId ORDER BY lastSyncedEpochMs DESC")
    fun observeSyncCursors(companyId: String): Flow<List<SyncCursorEntity>>

    @Query("SELECT * FROM sync_cursors WHERE cursorKey = :cursorKey LIMIT 1")
    suspend fun getSyncCursor(cursorKey: String): SyncCursorEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncCursor(cursor: SyncCursorEntity)

    @Query("SELECT * FROM cached_warehouse_stock WHERE companyId = :companyId ORDER BY productName ASC")
    fun observeCachedWarehouseStock(companyId: String): Flow<List<CachedWarehouseStockEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedWarehouseStock(items: List<CachedWarehouseStockEntity>)

    @Query("DELETE FROM cached_warehouse_stock WHERE companyId = :companyId")
    suspend fun clearCachedWarehouseStock(companyId: String)

    @Query("SELECT * FROM cached_workspace WHERE userId = :userId LIMIT 1")
    fun observeCachedWorkspace(userId: String): Flow<CachedWorkspaceEntity?>

    @Query("SELECT * FROM cached_workspace WHERE userId = :userId LIMIT 1")
    suspend fun getCachedWorkspace(userId: String): CachedWorkspaceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedWorkspace(entity: CachedWorkspaceEntity)

    @Query("UPDATE offline_queue SET syncState = 'PENDING', lastError = 'Recovered interrupted sync' WHERE companyId = :companyId AND syncState = 'SYNCING'")
    suspend fun recoverStuckSyncingQueue(companyId: String): Int

    @Query("UPDATE offline_queue SET syncState = 'PENDING', lastError = 'Recovered interrupted sync' WHERE syncState = 'SYNCING'")
    suspend fun recoverAllStuckSyncingQueue(): Int

    @Query("UPDATE offline_attendance_punches SET syncState = 'PENDING_VERIFICATION' WHERE companyId = :companyId AND syncState = 'SYNCING'")
    suspend fun recoverStuckSyncingAttendance(companyId: String): Int

    @Query("UPDATE offline_delivery_updates SET syncState = 'PENDING' WHERE companyId = :companyId AND syncState = 'SYNCING'")
    suspend fun recoverStuckSyncingDeliveries(companyId: String): Int
}
