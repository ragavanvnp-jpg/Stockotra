package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings

@Database(
    entities = [
        OfflineQueueEntity::class,
        CachedProductEntity::class,
        OfflineAttendancePunchEntity::class,
        CachedCustomerEntity::class,
        OfflineDeliveryUpdateEntity::class,
        SyncCursorEntity::class,
        CachedWarehouseStockEntity::class,
        CachedWorkspaceEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class StockoraDatabase : RoomDatabase() {
    abstract fun stockoraDao(): StockoraDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `offline_attendance_punches` (
                        `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                        `companyId` TEXT NOT NULL,
                        `staffUid` TEXT NOT NULL,
                        `staffName` TEXT NOT NULL,
                        `staffRole` TEXT NOT NULL,
                        `shiftId` TEXT,
                        `shiftName` TEXT,
                        `punchType` TEXT NOT NULL,
                        `localDateYmd` TEXT NOT NULL,
                        `deviceCapturedEpochMs` INTEGER NOT NULL,
                        `latitude` REAL,
                        `longitude` REAL,
                        `accuracyMeters` REAL,
                        `gpsStatus` TEXT NOT NULL,
                        `gpsDistanceMeters` REAL,
                        `geofenceOverrideReason` TEXT,
                        `selfieLocalRef` TEXT,
                        `selfieSha256` TEXT,
                        `syncState` TEXT NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        `lastError` TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_customers` (
                        `customerId` TEXT NOT NULL PRIMARY KEY,
                        `companyId` TEXT NOT NULL,
                        `customerCode` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `mobile` TEXT NOT NULL,
                        `whatsapp` TEXT,
                        `taxTrn` TEXT,
                        `creditLimit` REAL NOT NULL,
                        `currentBalance` REAL NOT NULL,
                        `active` INTEGER NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `offline_delivery_updates` (
                        `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                        `companyId` TEXT NOT NULL,
                        `deliveryId` TEXT NOT NULL,
                        `targetStatus` TEXT NOT NULL,
                        `deliveredQty` INTEGER NOT NULL,
                        `failedReason` TEXT,
                        `podSignatureRef` TEXT,
                        `podSignatureSha256` TEXT,
                        `podPhotoRef` TEXT,
                        `podPhotoSha256` TEXT,
                        `podLatitude` REAL,
                        `podLongitude` REAL,
                        `podConsentCaptured` INTEGER NOT NULL,
                        `podNotes` TEXT,
                        `capturedEpochMs` INTEGER NOT NULL,
                        `updatedByUid` TEXT NOT NULL,
                        `syncState` TEXT NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        `lastError` TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        private fun addColumnIfMissing(
            db: SupportSQLiteDatabase,
            tableName: String,
            columnName: String,
            columnDefinition: String
        ) {
            val existingColumns = mutableSetOf<String>()
            db.query("PRAGMA table_info(`$tableName`)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                if (nameIndex >= 0) {
                    while (cursor.moveToNext()) {
                        cursor.getString(nameIndex)?.let { existingColumns.add(it) }
                    }
                }
            }
            if (columnName !in existingColumns) {
                db.execSQL("ALTER TABLE `$tableName` ADD COLUMN `$columnName` $columnDefinition")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "offline_queue", "deviceId", "TEXT NOT NULL DEFAULT 'unknown_device'")
                addColumnIfMissing(db, "offline_queue", "payloadVersion", "INTEGER NOT NULL DEFAULT 1")
                addColumnIfMissing(db, "offline_queue", "dependencyId", "TEXT")
                addColumnIfMissing(db, "offline_queue", "checksumSha256", "TEXT")
                addColumnIfMissing(db, "offline_queue", "serverAckEpochMs", "INTEGER")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_cursors` (
                        `cursorKey` TEXT NOT NULL PRIMARY KEY,
                        `companyId` TEXT NOT NULL,
                        `collectionName` TEXT NOT NULL,
                        `lastSyncedEpochMs` INTEGER NOT NULL,
                        `lastPullCount` INTEGER NOT NULL,
                        `lastPushCount` INTEGER NOT NULL,
                        `lastHealthStatus` TEXT NOT NULL,
                        `lastHealthMessage` TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "offline_queue", "encryptedPayload", "TEXT")
                addColumnIfMissing(db, "offline_queue", "payloadIv", "TEXT")
                addColumnIfMissing(db, "offline_queue", "linesJson", "TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_warehouse_stock` (
                        `balanceId` TEXT NOT NULL PRIMARY KEY,
                        `companyId` TEXT NOT NULL,
                        `locationId` TEXT NOT NULL,
                        `locationCode` TEXT NOT NULL,
                        `productId` TEXT NOT NULL,
                        `productSku` TEXT NOT NULL,
                        `productName` TEXT NOT NULL,
                        `quantity` INTEGER NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_workspace` (
                        `userId` TEXT NOT NULL PRIMARY KEY,
                        `activeCompanyId` TEXT,
                        `userProfileJson` TEXT NOT NULL,
                        `companiesJson` TEXT NOT NULL,
                        `membersJson` TEXT NOT NULL,
                        `categoriesJson` TEXT NOT NULL,
                        `locationsJson` TEXT NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: StockoraDatabase? = null

        fun getInstance(context: Context): StockoraDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StockoraDatabase::class.java,
                    "stockora_offline.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration(dropAllTables = false)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        fun configureFirestorePersistence(db: FirebaseFirestore) {
            runCatching {
                val settings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(
                        PersistentCacheSettings.newBuilder()
                            .setSizeBytes(100L * 1024L * 1024L)
                            .build()
                    )
                    .build()
                db.firestoreSettings = settings
            }
        }
    }
}
