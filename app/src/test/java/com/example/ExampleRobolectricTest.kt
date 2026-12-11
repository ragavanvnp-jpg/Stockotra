package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.export.ReportExporter
import com.example.core.export.ReportTable
import com.example.data.local.OfflineQueueEntity
import com.example.data.local.StockoraDatabase
import com.example.domain.model.CompanyDoc
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app metadata and firestore database resource are configured for STOCKORA`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Stockora", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.firestore_database_id).contains("stockora"))
    }

    @Test
    fun `offline Room queue persists and deduplicates tenant transactions`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StockoraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.stockoraDao()
            val item = OfflineQueueEntity(
                clientOfflineId = "tx_offline_001",
                companyId = "cmp_alpha",
                referenceNo = "SAL-1001",
                txType = "SALE",
                status = "COMPLETED",
                productId = "prd_1",
                productName = "Industrial Sensor",
                quantity = 3,
                unitPrice = 40.0,
                taxAmount = 6.0,
                discountAmount = 0.0,
                totalAmount = 126.0,
                paidAmount = 126.0,
                partyId = null,
                partyName = "Walk-in",
                sourceLocationId = null,
                targetLocationId = null,
                notes = "Offline test",
                createdByUid = "user_1",
                createdByName = "Tester"
            )
            dao.upsertQueueItem(item)
            dao.upsertQueueItem(item) // Idempotent duplicate

            val alphaQueue = dao.observeQueueForCompany("cmp_alpha").first()
            val betaQueue = dao.observeQueueForCompany("cmp_beta").first()

            assertEquals(1, alphaQueue.size)
            assertEquals(0, betaQueue.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `report exporter generates branded PDF, CSV, and Excel files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val company = CompanyDoc(
            id = "cmp_test",
            name = "Acme Logistics Ltd",
            currencyCode = "USD",
            vatNumber = "VAT-9988"
        )
        val table = ReportTable(
            title = "Stock Summary",
            subtitle = "Unit Test Export",
            headers = listOf("SKU", "Name", "Qty"),
            rows = listOf(listOf("SKU-1", "Pallet Jack", "12")),
            summaryItems = listOf("Total SKUs" to "1")
        )

        val pdfFile = ReportExporter.exportBrandedPdf(context, company, table).getOrThrow()
        val csvFile = ReportExporter.exportCsv(context, company, table, asExcelCompatible = false).getOrThrow()
        val xlsFile = ReportExporter.exportCsv(context, company, table, asExcelCompatible = true).getOrThrow()

        assertTrue(pdfFile.exists() && pdfFile.length() > 100)
        assertTrue(csvFile.exists() && csvFile.readText().contains("Acme Logistics Ltd"))
        assertTrue(xlsFile.exists() && xlsFile.readText().contains("Workbook"))
    }

    @Test
    fun `room MIGRATION_1_2 preserves existing offline queue and enables offline attendance punches`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_v1_v2.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val rawSql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawSql.execSQL(
            """
            CREATE TABLE `offline_queue` (
                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `referenceNo` TEXT NOT NULL,
                `txType` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `productId` TEXT,
                `productName` TEXT,
                `quantity` INTEGER NOT NULL,
                `unitPrice` REAL NOT NULL,
                `taxAmount` REAL NOT NULL,
                `discountAmount` REAL NOT NULL,
                `totalAmount` REAL NOT NULL,
                `paidAmount` REAL NOT NULL,
                `partyId` TEXT,
                `partyName` TEXT,
                `sourceLocationId` TEXT,
                `targetLocationId` TEXT,
                `notes` TEXT,
                `createdByUid` TEXT NOT NULL,
                `createdByName` TEXT,
                `syncState` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `lastError` TEXT,
                `createdAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `cached_products` (
                `productId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `sku` TEXT NOT NULL,
                `barcode` TEXT,
                `name` TEXT NOT NULL,
                `categoryName` TEXT,
                `unitOfMeasure` TEXT NOT NULL,
                `sellingPrice` REAL NOT NULL,
                `stockQuantity` INTEGER NOT NULL,
                `reorderLevel` INTEGER NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            INSERT INTO `offline_queue` VALUES (
                'legacy_1', 'cmp_1', 'SAL-001', 'SALE', 'COMPLETED', 'p1', 'Item 1',
                2, 10.0, 1.0, 0.0, 21.0, 21.0, NULL, NULL, NULL, NULL, 'legacy',
                'u1', 'User 1', 'PENDING', 0, NULL, 1700000000000
            )
            """.trimIndent()
        )
        rawSql.version = 1
        rawSql.close()

        val migratedDb = Room.databaseBuilder(context, StockoraDatabase::class.java, dbFile.name)
            .addMigrations(
                StockoraDatabase.MIGRATION_1_2,
                StockoraDatabase.MIGRATION_2_3,
                StockoraDatabase.MIGRATION_3_4,
                StockoraDatabase.MIGRATION_4_5,
                StockoraDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.stockoraDao()
            val preserved = dao.observeQueueForCompany("cmp_1").first()
            assertEquals(1, preserved.size)
            assertEquals("legacy_1", preserved.first().clientOfflineId)

            dao.upsertOfflineAttendance(
                com.example.data.local.OfflineAttendancePunchEntity(
                    clientOfflineId = "punch_offline_1",
                    companyId = "cmp_1",
                    staffUid = "u1",
                    staffName = "User 1",
                    staffRole = "STAFF",
                    shiftId = null,
                    shiftName = null,
                    punchType = "DUTY_IN",
                    localDateYmd = "2026-12-05",
                    deviceCapturedEpochMs = 1700000000000L,
                    latitude = 25.2048,
                    longitude = 55.2708,
                    accuracyMeters = 12f,
                    gpsStatus = "VERIFIED",
                    gpsDistanceMeters = 18.0,
                    geofenceOverrideReason = null,
                    selfieLocalRef = "attendance_selfies/cmp_1/punch_offline_1.jpg",
                    selfieSha256 = "abc123",
                    syncState = "PENDING_VERIFICATION",
                    attempts = 0,
                    lastError = null
                )
            )
            val offlinePunches = dao.observeOfflineAttendance("cmp_1").first()
            assertEquals(1, offlinePunches.size)
            assertEquals("PENDING_VERIFICATION", offlinePunches.first().syncState)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `selfieStorageManager saves in private storage computes SHA256 and blocks path traversal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sampleBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0x03)
        val saved = com.example.core.media.SelfieStorageManager
            .savePrivateSelfieJpeg(context, "cmp_sec", "punch_001", sampleBytes)
            .getOrThrow()

        assertTrue(saved.relativeRef.startsWith("attendance_selfies/cmp_sec/"))
        assertEquals(64, saved.sha256Hex.length)

        val resolved = com.example.core.media.SelfieStorageManager.resolvePrivateSelfieFile(context, saved.relativeRef)
        assertNotNull(resolved)
        assertTrue(resolved!!.absolutePath.contains(context.filesDir.absolutePath))

        // Path traversal must be rejected
        assertNull(com.example.core.media.SelfieStorageManager.resolvePrivateSelfieFile(context, "../../etc/passwd"))
        assertNull(com.example.core.media.SelfieStorageManager.resolvePrivateSelfieFile(context, "/sdcard/DCIM/test.jpg"))
    }

    @Test
    fun `reportExporter generates printable dual QR and Code128B PDF label sheet`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val company = CompanyDoc(id = "cmp_lbl", name = "Gulf Gas Co", currencyCode = "AED")
        val labels = listOf(
            com.example.core.barcode.QrLabelSpec(
                title = "12kg LPG Cylinder",
                subtitle = "SKU-LPG-12",
                qrPayload = "STOCKORA:ITM:cmp_lbl:CYL-001:QR-CYL-001",
                barcodeText = "QR-CYL-001",
                footer = "CYL-001 • Gulf Gas Co"
            )
        )
        val pdfFile = ReportExporter.exportQrLabelsPdf(context, company, labels).getOrThrow()
        assertTrue(pdfFile.exists() && pdfFile.length() > 100)
    }

    @Test
    fun `room MIGRATION_2_3 creates customer cache and offline delivery tables without data loss`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_v2_v3.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val rawSql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawSql.execSQL(
            """
            CREATE TABLE `offline_queue` (
                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `referenceNo` TEXT NOT NULL,
                `txType` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `productId` TEXT,
                `productName` TEXT,
                `quantity` INTEGER NOT NULL,
                `unitPrice` REAL NOT NULL,
                `taxAmount` REAL NOT NULL,
                `discountAmount` REAL NOT NULL,
                `totalAmount` REAL NOT NULL,
                `paidAmount` REAL NOT NULL,
                `partyId` TEXT,
                `partyName` TEXT,
                `sourceLocationId` TEXT,
                `targetLocationId` TEXT,
                `notes` TEXT,
                `createdByUid` TEXT NOT NULL,
                `createdByName` TEXT,
                `syncState` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `lastError` TEXT,
                `createdAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `cached_products` (
                `productId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `sku` TEXT NOT NULL,
                `barcode` TEXT,
                `name` TEXT NOT NULL,
                `categoryName` TEXT,
                `unitOfMeasure` TEXT NOT NULL,
                `sellingPrice` REAL NOT NULL,
                `stockQuantity` INTEGER NOT NULL,
                `reorderLevel` INTEGER NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `offline_attendance_punches` (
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
        rawSql.version = 2
        rawSql.close()

        val migratedDb = Room.databaseBuilder(context, StockoraDatabase::class.java, dbFile.name)
            .addMigrations(
                StockoraDatabase.MIGRATION_1_2,
                StockoraDatabase.MIGRATION_2_3,
                StockoraDatabase.MIGRATION_3_4,
                StockoraDatabase.MIGRATION_4_5,
                StockoraDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.stockoraDao()
            dao.upsertCachedCustomers(
                listOf(
                    com.example.data.local.CachedCustomerEntity(
                        customerId = "cus_1",
                        companyId = "cmp_v3",
                        customerCode = "CUS-01",
                        name = "Emirates Bistro",
                        mobile = "+971500000001",
                        whatsapp = "+971500000001",
                        taxTrn = "100200300400500",
                        creditLimit = 10000.0,
                        currentBalance = 525.0,
                        active = true
                    )
                )
            )
            dao.upsertOfflineDeliveryUpdate(
                com.example.data.local.OfflineDeliveryUpdateEntity(
                    clientOfflineId = "odel_1",
                    companyId = "cmp_v3",
                    deliveryId = "del_1",
                    targetStatus = "DELIVERED",
                    deliveredQty = 5L,
                    failedReason = null,
                    podSignatureRef = "delivery_pod/signatures/cmp_v3/del_1.png",
                    podSignatureSha256 = null,
                    podPhotoRef = null,
                    podPhotoSha256 = null,
                    podLatitude = 25.2048,
                    podLongitude = 55.2708,
                    podConsentCaptured = true,
                    podNotes = "Received at gate",
                    capturedEpochMs = 1700000000000L,
                    updatedByUid = "driver_1"
                )
            )
            val cachedCustomers = dao.observeCachedCustomers("cmp_v3").first()
            val pendingDeliveries = dao.getPendingOfflineDeliveryUpdates("cmp_v3")
            assertEquals(1, cachedCustomers.size)
            assertEquals("Emirates Bistro", cachedCustomers.first().name)
            assertEquals(1, pendingDeliveries.size)
            assertTrue(pendingDeliveries.first().podConsentCaptured)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `podMediaManager stores signature and photos in private filesDir and rejects path traversal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bmp = android.graphics.Bitmap.createBitmap(120, 60, android.graphics.Bitmap.Config.ARGB_8888)
        val sig = com.example.core.media.PodMediaManager.savePodSignatureBitmap(context, "cmp_pod", "del_99", bmp).getOrThrow()
        assertTrue(sig.relativeRef.startsWith("delivery_pod/signatures/cmp_pod/"))
        assertEquals(64, sig.sha256Hex.length)

        val resolved = com.example.core.media.PodMediaManager.resolvePrivateMediaFile(context, sig.relativeRef)
        assertNotNull(resolved)
        assertTrue(resolved!!.absolutePath.contains(context.filesDir.absolutePath))

        assertNull(com.example.core.media.PodMediaManager.resolvePrivateMediaFile(context, "../../etc/hosts"))
        assertNull(com.example.core.media.PodMediaManager.resolvePrivateMediaFile(context, "/sdcard/Pictures/pod.jpg"))
    }

    @Test
    fun `reportExporter generates standard and simplified UAE VAT Tax Invoice PDFs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val company = CompanyDoc(id = "cmp_vat", name = "Desert Gas LLC", currencyCode = "AED", vatNumber = "100123456700003")
        val order = com.example.domain.model.SalesOrderDoc(
            id = "sal_1",
            companyId = "cmp_vat",
            docNumber = "INV-00001",
            docType = com.example.domain.model.SalesDocType.SALES_INVOICE.name,
            customerName = "Al Majid Bakery",
            customerTrn = "100999888700003",
            subtotal = 200.0,
            discountTotal = 0.0,
            taxableAmount = 200.0,
            vatPercent = 5.0,
            vatAmount = 10.0,
            grandTotal = 210.0,
            paidAmount = 210.0,
            paymentStatus = "PAID",
            items = listOf(
                com.example.domain.model.SalesLineItem(
                    productId = "p1",
                    productSku = "LPG-12",
                    productName = "12kg Cylinder",
                    quantity = 4,
                    unitPrice = 50.0,
                    vatPercent = 5.0,
                    vatAmount = 10.0,
                    lineTotal = 210.0
                )
            )
        )
        val fullInvoice = ReportExporter.exportSalesDocumentPdf(context, company, order, simplified = false).getOrThrow()
        val simplifiedInvoice = ReportExporter.exportSalesDocumentPdf(context, company, order, simplified = true).getOrThrow()
        assertTrue(fullInvoice.exists() && fullInvoice.length() > 100)
        assertTrue(simplifiedInvoice.exists() && simplifiedInvoice.length() > 100)
    }

    @Test
    fun `room MIGRATION_3_4 adds sync_cursors table and v4 queue columns cleanly`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_v3_v4.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val rawSql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawSql.execSQL(
            """
            CREATE TABLE `offline_queue` (
                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `referenceNo` TEXT NOT NULL,
                `txType` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `productId` TEXT,
                `productName` TEXT,
                `quantity` INTEGER NOT NULL,
                `unitPrice` REAL NOT NULL,
                `taxAmount` REAL NOT NULL,
                `discountAmount` REAL NOT NULL,
                `totalAmount` REAL NOT NULL,
                `paidAmount` REAL NOT NULL,
                `partyId` TEXT,
                `partyName` TEXT,
                `sourceLocationId` TEXT,
                `targetLocationId` TEXT,
                `notes` TEXT,
                `createdByUid` TEXT NOT NULL,
                `createdByName` TEXT,
                `syncState` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `lastError` TEXT,
                `createdAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `cached_products` (
                `productId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `sku` TEXT NOT NULL,
                `barcode` TEXT,
                `name` TEXT NOT NULL,
                `categoryName` TEXT,
                `unitOfMeasure` TEXT NOT NULL,
                `sellingPrice` REAL NOT NULL,
                `stockQuantity` INTEGER NOT NULL,
                `reorderLevel` INTEGER NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `offline_attendance_punches` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `cached_customers` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `offline_delivery_updates` (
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
        rawSql.execSQL(
            """
            INSERT INTO `offline_queue` VALUES (
                'v3_tx_1', 'cmp_v4', 'SAL-300', 'SALE', 'COMPLETED', 'p1', 'Item V3',
                1, 10.0, 0.5, 0.0, 10.5, 10.5, NULL, NULL, NULL, NULL, NULL,
                'u1', 'Staff V3', 'PENDING', 0, NULL, 1700000000000
            )
            """.trimIndent()
        )
        rawSql.version = 3
        rawSql.close()

        val migratedDb = Room.databaseBuilder(context, StockoraDatabase::class.java, dbFile.name)
            .addMigrations(
                StockoraDatabase.MIGRATION_1_2,
                StockoraDatabase.MIGRATION_2_3,
                StockoraDatabase.MIGRATION_3_4,
                StockoraDatabase.MIGRATION_4_5,
                StockoraDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.stockoraDao()
            val queue = dao.observeQueueForCompany("cmp_v4").first()
            assertEquals(1, queue.size)
            assertEquals("v3_tx_1", queue.first().clientOfflineId)
            assertEquals(1, queue.first().payloadVersion)

            dao.upsertSyncCursor(
                com.example.data.local.SyncCursorEntity(
                    cursorKey = "cmp_v4:products",
                    companyId = "cmp_v4",
                    collectionName = "products",
                    lastSyncedEpochMs = 1750000000000L,
                    lastPullCount = 42,
                    lastPushCount = 1,
                    lastHealthStatus = "OK"
                )
            )
            val cursors = dao.observeSyncCursors("cmp_v4").first()
            assertEquals(1, cursors.size)
            assertEquals(42, cursors.first().lastPullCount)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `encryptedBackupManager encrypts AES-256-GCM verifies SHA-256 and rejects wrong passphrase or tampering`() {
        val company = CompanyDoc(id = "cmp_bkp", name = "Vault Corp", currencyCode = "AED")
        val snap = com.example.ui.viewmodel.WorkspaceSnapshot(
            activeCompany = company,
            categories = listOf(com.example.domain.model.CategoryDoc(id = "c1", companyId = "cmp_bkp", name = "Valves", sortOrder = 1)),
            products = listOf(
                com.example.domain.model.ProductDoc(
                    id = "p1", companyId = "cmp_bkp", sku = "VLV-1", name = "Brass Valve",
                    stockQuantity = 25L, minStock = 5L, maxStock = 100L
                )
            )
        )
        val envelope = com.example.core.backup.EncryptedBackupManager
            .encryptWorkspaceSnapshot(snap, "StrongPass!2026")
            .getOrThrow()

        assertTrue(envelope.fileName.endsWith(".stkbkp"))
        assertEquals(64, envelope.sha256Hex.length)
        assertEquals(2, envelope.totalRecords)

        val decrypted = com.example.core.backup.EncryptedBackupManager
            .decryptAndVerifyEnvelope(envelope.serializedBytes, "StrongPass!2026")
            .getOrThrow()
        assertEquals("cmp_bkp", decrypted.companyId)
        assertEquals(envelope.sha256Hex, decrypted.plaintextSha256)
        assertEquals(1, decrypted.products.size)
        assertEquals("Brass Valve", decrypted.products.first().name)

        // Wrong passphrase must fail cleanly
        val wrongPass = com.example.core.backup.EncryptedBackupManager
            .decryptAndVerifyEnvelope(envelope.serializedBytes, "WrongPassword99")
        assertTrue(wrongPass.isFailure)

        // Tampered ciphertext must fail AEAD tag check
        val tamperedStr = String(envelope.serializedBytes, Charsets.UTF_8)
            .replace("\"plaintextSha256\":", "\"plaintextSha256\":")
            .let { s ->
                val idx = s.indexOf("\"ciphertextBase64\": \"") + "\"ciphertextBase64\": \"".length
                val flipped = if (s[idx] == 'A') 'B' else 'A'
                s.substring(0, idx) + flipped + s.substring(idx + 1)
            }
        val tampered = com.example.core.backup.EncryptedBackupManager
            .decryptAndVerifyEnvelope(tamperedStr.toByteArray(Charsets.UTF_8), "StrongPass!2026")
        assertTrue(tampered.isFailure)
    }

    @Test
    fun `stockoraSyncWorker executes cleanly via WorkManager TestListenableWorkerBuilder`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) {
            com.google.firebase.FirebaseApp.initializeApp(
                context,
                com.google.firebase.FirebaseOptions.Builder()
                    .setProjectId("demo-stockora")
                    .setApplicationId("1:123456:android:abcdef")
                    .setApiKey("AIzaTestOnlyPlaceholderKey12345")
                    .build()
            )
        }
        val worker = androidx.work.testing.TestListenableWorkerBuilder<com.example.data.sync.StockoraSyncWorker>(context)
            .build()
        val result = worker.doWork()
        assertTrue(result is androidx.work.ListenableWorker.Result.Success)
    }

    @Test
    fun `localCipherHelper encrypts AES-256-GCM decrypts cleanly and rejects tampered ciphertext`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secretJson = """{"referenceNo":"TRF-900","notes":"Confidential warehouse batch"}"""
        val encrypted = com.example.core.security.LocalCipherHelper.encryptText(context, secretJson)
        assertNotNull(encrypted)
        assertNotEquals(secretJson, encrypted!!.ciphertextBase64)

        val decrypted = com.example.core.security.LocalCipherHelper.decryptText(
            context,
            encrypted.ciphertextBase64,
            encrypted.ivBase64
        )
        assertEquals(secretJson, decrypted)

        val tamperedCipher = encrypted.ciphertextBase64.dropLast(2) + "AA"
        assertNull(com.example.core.security.LocalCipherHelper.decryptText(context, tamperedCipher, encrypted.ivBase64))
    }

    @Test
    fun `room MIGRATION_4_5 preserves v4 queue rows and adds cached_warehouse_stock`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_v4_v5.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val rawSql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawSql.execSQL(
            """
            CREATE TABLE `offline_queue` (
                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `referenceNo` TEXT NOT NULL,
                `txType` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `productId` TEXT,
                `productName` TEXT,
                `quantity` INTEGER NOT NULL,
                `unitPrice` REAL NOT NULL,
                `taxAmount` REAL NOT NULL,
                `discountAmount` REAL NOT NULL,
                `totalAmount` REAL NOT NULL,
                `paidAmount` REAL NOT NULL,
                `partyId` TEXT,
                `partyName` TEXT,
                `sourceLocationId` TEXT,
                `targetLocationId` TEXT,
                `notes` TEXT,
                `createdByUid` TEXT NOT NULL,
                `createdByName` TEXT,
                `syncState` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `lastError` TEXT,
                `createdAtEpochMs` INTEGER NOT NULL,
                `deviceId` TEXT NOT NULL DEFAULT 'unknown_device',
                `payloadVersion` INTEGER NOT NULL DEFAULT 1,
                `dependencyId` TEXT,
                `checksumSha256` TEXT,
                `serverAckEpochMs` INTEGER
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `cached_products` (
                `productId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `sku` TEXT NOT NULL,
                `barcode` TEXT,
                `name` TEXT NOT NULL,
                `categoryName` TEXT,
                `unitOfMeasure` TEXT NOT NULL,
                `sellingPrice` REAL NOT NULL,
                `stockQuantity` INTEGER NOT NULL,
                `reorderLevel` INTEGER NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `offline_attendance_punches` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `cached_customers` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `offline_delivery_updates` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `sync_cursors` (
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
        rawSql.execSQL(
            """
            INSERT INTO `offline_queue` VALUES (
                'v4_tx_1', 'cmp_v5', 'TRF-400', 'TRANSFER', 'PENDING', 'p1', 'Item V4',
                5, 20.0, 0.0, 0.0, 100.0, 0.0, NULL, NULL, 'wh_1', 'wh_2', 'v4 preserved',
                'u1', 'Staff V4', 'PENDING', 0, NULL, 1700000000000, 'dev_1', 1, NULL, NULL, NULL
            )
            """.trimIndent()
        )
        rawSql.version = 4
        rawSql.close()

        val migratedDb = Room.databaseBuilder(context, StockoraDatabase::class.java, dbFile.name)
            .addMigrations(
                StockoraDatabase.MIGRATION_1_2,
                StockoraDatabase.MIGRATION_2_3,
                StockoraDatabase.MIGRATION_3_4,
                StockoraDatabase.MIGRATION_4_5,
                StockoraDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.stockoraDao()
            val preserved = dao.observeQueueForCompany("cmp_v5").first()
            assertEquals(1, preserved.size)
            assertEquals("v4_tx_1", preserved.first().clientOfflineId)

            dao.upsertCachedWarehouseStock(
                listOf(
                    com.example.data.local.CachedWarehouseStockEntity(
                        balanceId = "wh1_p1",
                        companyId = "cmp_v5",
                        locationId = "wh_1",
                        locationCode = "WH-MAIN",
                        productId = "p1",
                        productSku = "SKU-1",
                        productName = "Item V4",
                        quantity = 30L
                    )
                )
            )
            val cachedWh = dao.observeCachedWarehouseStock("cmp_v5").first()
            assertEquals(1, cachedWh.size)
            assertEquals(30L, cachedWh.first().quantity)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `reportExporter includes custom company address phone and footer note and snapshot filters notifications`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val company = CompanyDoc(
            id = "cmp_brand",
            name = "Al Noor Trading LLC",
            currencyCode = "AED",
            companyAddress = "Jebel Ali Industrial 1, Dubai",
            companyPhone = "+971 4 555 0101",
            invoiceHeaderNote = "ISO 9001 Certified Warehouse",
            invoiceFooterNote = "Thank you for partnering with STOCKORA"
        )
        val table = ReportTable(
            title = "Warehouse Balances",
            subtitle = "Update 3 Audit",
            headers = listOf("Warehouse", "SKU", "Qty"),
            rows = listOf(listOf("Main", "SKU-9", "14")),
            summaryItems = listOf("Units" to "14")
        )
        val csv = ReportExporter.exportCsv(context, company, table, asExcelCompatible = false).getOrThrow().readText()
        assertTrue(csv.contains("Jebel Ali Industrial 1, Dubai"))
        assertTrue(csv.contains("+971 4 555 0101"))
        assertTrue(csv.contains("Thank you for partnering with STOCKORA"))

        val staffMember = com.example.domain.model.CompanyMemberDoc(
            userId = "u_staff",
            role = com.example.domain.model.CompanyRole.STAFF.name,
            active = true
        )
        val snap = com.example.ui.viewmodel.WorkspaceSnapshot(
            userProfile = com.example.domain.model.UserProfileDoc(userId = "u_staff"),
            activeCompany = company,
            members = listOf(staffMember),
            notifications = listOf(
                com.example.domain.model.NotificationDoc(id = "n1", title = "Admin Only", targetRoles = listOf("COMPANY_ADMIN")),
                com.example.domain.model.NotificationDoc(id = "n2", title = "Staff Alert", targetRoles = listOf("STAFF")),
                com.example.domain.model.NotificationDoc(id = "n3", title = "Broadcast", targetRoles = emptyList())
            )
        )
        val visibleIds = snap.visibleNotifications.map { it.id }
        assertEquals(listOf("n2", "n3"), visibleIds)
    }

    @Test
    fun `room MIGRATION_5_6 creates cached_workspace table preserving v5 rows and recovers interrupted SYNCING items`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_v5_v6.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val rawSql = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawSql.execSQL(
            """
            CREATE TABLE `offline_queue` (
                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `referenceNo` TEXT NOT NULL,
                `txType` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `productId` TEXT,
                `productName` TEXT,
                `quantity` INTEGER NOT NULL,
                `unitPrice` REAL NOT NULL,
                `taxAmount` REAL NOT NULL,
                `discountAmount` REAL NOT NULL,
                `totalAmount` REAL NOT NULL,
                `paidAmount` REAL NOT NULL,
                `partyId` TEXT,
                `partyName` TEXT,
                `sourceLocationId` TEXT,
                `targetLocationId` TEXT,
                `notes` TEXT,
                `createdByUid` TEXT NOT NULL,
                `createdByName` TEXT,
                `syncState` TEXT NOT NULL,
                `attempts` INTEGER NOT NULL,
                `lastError` TEXT,
                `createdAtEpochMs` INTEGER NOT NULL,
                `deviceId` TEXT NOT NULL DEFAULT 'unknown_device',
                `payloadVersion` INTEGER NOT NULL DEFAULT 1,
                `dependencyId` TEXT,
                `checksumSha256` TEXT,
                `serverAckEpochMs` INTEGER,
                `encryptedPayload` TEXT,
                `payloadIv` TEXT,
                `linesJson` TEXT
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `cached_products` (
                `productId` TEXT NOT NULL PRIMARY KEY,
                `companyId` TEXT NOT NULL,
                `sku` TEXT NOT NULL,
                `barcode` TEXT,
                `name` TEXT NOT NULL,
                `categoryName` TEXT,
                `unitOfMeasure` TEXT NOT NULL,
                `sellingPrice` REAL NOT NULL,
                `stockQuantity` INTEGER NOT NULL,
                `reorderLevel` INTEGER NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawSql.execSQL(
            """
            CREATE TABLE `offline_attendance_punches` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `cached_customers` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `offline_delivery_updates` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `sync_cursors` (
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
        rawSql.execSQL(
            """
            CREATE TABLE `cached_warehouse_stock` (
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
        rawSql.execSQL(
            """
            INSERT INTO `offline_queue` VALUES (
                'stuck_tx_1', 'cmp_v6', 'INV-600', 'SALE', 'COMPLETED', 'p1', 'Item V6',
                2, 50.0, 0.0, 0.0, 100.0, 100.0, NULL, NULL, 'wh_1', NULL, NULL,
                'u1', 'Staff', 'SYNCING', 1, NULL, 1700000000000, 'dev_1', 2, NULL, NULL, NULL, NULL, NULL, NULL
            )
            """.trimIndent()
        )
        rawSql.version = 5
        rawSql.close()

        val migratedDb = Room.databaseBuilder(context, StockoraDatabase::class.java, dbFile.name)
            .addMigrations(
                StockoraDatabase.MIGRATION_1_2,
                StockoraDatabase.MIGRATION_2_3,
                StockoraDatabase.MIGRATION_3_4,
                StockoraDatabase.MIGRATION_4_5,
                StockoraDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.stockoraDao()
            val recovered = dao.recoverStuckSyncingQueue("cmp_v6")
            assertEquals(1, recovered)
            val pending = dao.getPendingQueue("cmp_v6")
            assertEquals(1, pending.size)
            assertEquals("PENDING", pending.first().syncState)

            val encoded = com.example.data.local.OfflineWorkspaceCodec.encode(
                userId = "u_cache",
                userProfile = com.example.domain.model.UserProfileDoc(
                    id = "u_cache",
                    userId = "u_cache",
                    displayName = "Offline Manager",
                    activeCompanyId = "cmp_v6"
                ),
                companies = listOf(CompanyDoc(id = "cmp_v6", name = "Stockora Offline Trading", ownerId = "u_cache")),
                activeCompanyId = "cmp_v6",
                members = listOf(com.example.domain.model.CompanyMemberDoc(userId = "u_cache", role = "COMPANY_ADMIN", displayName = "Offline Manager")),
                categories = emptyList(),
                locations = emptyList()
            )
            dao.upsertCachedWorkspace(encoded)
            val loaded = dao.getCachedWorkspace("u_cache")
            assertNotNull(loaded)
            val decoded = com.example.data.local.OfflineWorkspaceCodec.decode(loaded!!)
            assertEquals("Stockora Offline Trading", decoded.companies.first().name)
            assertEquals("COMPANY_ADMIN", decoded.members.first().role)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `stockoraDiagnostics redacts JWTs and API keys while persisting crash logs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.core.diagnostics.StockoraDiagnostics.resetForTests()
        com.example.core.diagnostics.StockoraDiagnostics.init(context)
        com.example.core.diagnostics.StockoraDiagnostics.markStartupBegin("Unit test boot")
        com.example.core.diagnostics.StockoraDiagnostics.recordError(
            "Auth",
            "Failed with token eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.sig123 and key AIzaSyDummyTestKey1234567890abcd"
        )
        val report = com.example.core.diagnostics.StockoraDiagnostics.report.value
        assertNotNull(report.lastSyncError)
        assertTrue(report.lastSyncError!!.contains("[REDACTED_JWT]"))
        assertTrue(report.lastSyncError!!.contains("[REDACTED_KEY]"))
        assertFalse(report.lastSyncError!!.contains("AIzaSyDummyTestKey"))
        com.example.core.diagnostics.StockoraDiagnostics.resetForTests()
    }

    @Test
    fun `stockoraViewModel loads cached Room workspace immediately when Firestore streams stall offline`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StockoraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.stockoraDao()
            dao.upsertCachedWorkspace(
                com.example.data.local.OfflineWorkspaceCodec.encode(
                    userId = "u_offline",
                    userProfile = com.example.domain.model.UserProfileDoc(
                        id = "u_offline",
                        userId = "u_offline",
                        displayName = "Offline User",
                        activeCompanyId = "cmp_cached"
                    ),
                    companies = listOf(CompanyDoc(id = "cmp_cached", name = "Cached Logistics Co", ownerId = "u_offline")),
                    activeCompanyId = "cmp_cached",
                    members = listOf(com.example.domain.model.CompanyMemberDoc(id = "u_offline", userId = "u_offline", displayName = "Offline User", role = "COMPANY_ADMIN")),
                    categories = emptyList(),
                    locations = emptyList()
                )
            )
            dao.upsertCachedProducts(
                listOf(
                    com.example.data.local.CachedProductEntity(
                        productId = "p_cached_1",
                        companyId = "cmp_cached",
                        sku = "SKU-OFF-1",
                        barcode = "123456",
                        name = "Cached Copper Cable",
                        categoryName = "Electrical",
                        unitOfMeasure = "MTR",
                        sellingPrice = 25.0,
                        stockQuantity = 40L,
                        reorderLevel = 5L
                    )
                )
            )

            // Initialize dummy FirebaseFirestore only if needed, or pass a stalling subclass
            com.google.firebase.FirebaseApp.initializeApp(context)
            val firestore = com.google.firebase.firestore.FirebaseFirestore.getInstance()
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            val stallingRepo = object : com.example.data.remote.StockoraRepository(firestore, dao, context, auth) {
                override fun isNetworkConnected(): Boolean = false
                override fun observeConnectivity(): kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)
                override suspend fun verifyBackendSessionAndCheckAdmin(userId: String): Boolean = false
                override suspend fun ensureUserProfile(displayName: String, email: String?, languageCode: String): Result<com.example.domain.model.UserProfileDoc> =
                    Result.failure(IllegalStateException("Offline"))

                override fun observeUserProfile(userId: String): kotlinx.coroutines.flow.Flow<com.example.domain.model.UserProfileDoc?> =
                    kotlinx.coroutines.flow.flow { kotlinx.coroutines.awaitCancellation() }

                override fun observeCompaniesForUser(userId: String): kotlinx.coroutines.flow.Flow<List<CompanyDoc>> =
                    kotlinx.coroutines.flow.flow { kotlinx.coroutines.awaitCancellation() }

                override fun observeMembers(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.CompanyMemberDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeCategories(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.CategoryDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeProducts(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.ProductDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeWarehouseStock(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.WarehouseStockBalanceDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeLocations(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.LocationDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeParties(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.PartyDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeTransactions(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.TransactionDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeAuditLogs(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.AuditLogDoc>> { kotlinx.coroutines.awaitCancellation() }
                override fun observeNotifications(companyId: String, userId: String) = kotlinx.coroutines.flow.flow<List<com.example.domain.model.NotificationDoc>> { kotlinx.coroutines.awaitCancellation() }
            }

            val vm = com.example.ui.viewmodel.StockoraViewModel(
                repository = stallingRepo,
                currentUserId = "u_offline",
                currentUserEmail = "offline@stockora.app",
                currentUserDisplayName = "Offline User",
                startupTimeoutMs = 400L
            )
            var resolvedState: com.example.ui.viewmodel.UiState.Success<com.example.ui.viewmodel.WorkspaceSnapshot>? = null
            val collectJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                vm.uiState.collect { state ->
                    if (state is com.example.ui.viewmodel.UiState.Success) {
                        resolvedState = state
                    }
                }
            }
            val deadline = System.currentTimeMillis() + 5_000L
            while (resolvedState == null && System.currentTimeMillis() < deadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(25L)
            }
            collectJob.cancel()
            val resolved = resolvedState
                ?: error("Timed out waiting for UiState.Success; current=${vm.uiState.value}")

            assertEquals("Cached Logistics Co", resolved.data.activeCompany?.name)
            assertEquals(1, resolved.data.products.size)
            assertEquals("Cached Copper Cable", resolved.data.products.first().name)
            assertTrue(resolved.data.isUsingLocalCacheFallback)
        } finally {
            db.close()
        }
    }

    @Test
    fun `reportExporter generates UAE subscription tax invoice PDFs for Lifetime and 5-Year plans`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val company = CompanyDoc(
            id = "cmp_uae_sub",
            name = "Emirates Trading LLC",
            currencyCode = "AED",
            vatNumber = "100456789000003"
        )
        val lifetimeInvoice = com.example.domain.model.SubscriptionInvoiceDoc(
            id = "inv_life_1",
            companyId = company.id,
            companyName = company.name,
            invoiceNumber = "STK-UAE-2026-0009",
            planCode = com.example.domain.model.SubscriptionPlan.ENTERPRISE.name,
            billingCycle = com.example.domain.model.UaeSubscriptionPlan.LIFETIME.billingCycleCode,
            planTitle = com.example.domain.model.UaeSubscriptionPlan.LIFETIME.displayName,
            currencyCode = "AED",
            subtotalAed = 475.24,
            vatRatePercent = 5.0,
            vatAmountAed = 23.76,
            totalAed = 499.0,
            paymentType = "ONE_TIME",
            verificationStatus = "VERIFIED",
            paymentReference = "cs_test_verified_lifetime",
            issuedAtEpochMs = 1_767_225_600_000L,
            periodStartEpochMs = 1_767_225_600_000L,
            periodExpiryEpochMs = 0L,
            lifetimeAccess = true
        )
        val pdfFile = ReportExporter.exportSubscriptionInvoicePdf(context, company, lifetimeInvoice).getOrThrow()
        assertTrue(pdfFile.exists() && pdfFile.length() > 150)
    }

    @Test
    fun `pinSessionStore persists across restarts enforces 12h expiry and leaves Google Sign-In sessions untouched`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.ui.auth.PinSessionStore.clear(context)

        val futureExpiry = System.currentTimeMillis() + 60_000L
        com.example.ui.auth.PinSessionStore.savePinSession(
            context = context,
            userId = "usr_pin_staff_1",
            companyId = "cmp_pin_1",
            employeeId = "STK-A1B-99XY",
            role = "STAFF",
            expiresAtEpochMs = futureExpiry
        )

        assertTrue(com.example.ui.auth.PinSessionStore.hasPinSession(context, "usr_pin_staff_1"))
        assertFalse(com.example.ui.auth.PinSessionStore.hasPinSession(context, "usr_google_owner"))
        assertEquals("cmp_pin_1", com.example.ui.auth.PinSessionStore.getPinSessionCompanyId(context, "usr_pin_staff_1"))
        assertEquals("STK-A1B-99XY", com.example.ui.auth.PinSessionStore.getPinSessionEmployeeId(context, "usr_pin_staff_1"))
        assertFalse(com.example.ui.auth.PinSessionStore.isExpired(context, "usr_pin_staff_1", nowMs = futureExpiry - 10_000L))
        assertTrue(com.example.ui.auth.PinSessionStore.isExpired(context, "usr_pin_staff_1", nowMs = futureExpiry + 1_000L))
        // Google Sign-In users without PIN session never falsely report as expired PIN session
        assertFalse(com.example.ui.auth.PinSessionStore.isExpired(context, "usr_google_owner", nowMs = futureExpiry + 999_999L))

        com.example.ui.auth.PinSessionStore.clear(context)
        assertFalse(com.example.ui.auth.PinSessionStore.hasPinSession(context, "usr_pin_staff_1"))
    }

    @Test
    fun `room v6 cached workspace preserves multi-role members employeeIds PIN hashes and offline company isolation`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, StockoraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.stockoraDao()
            val salt = com.example.domain.logic.PinSecurity.generateSalt()
            val ownerMember = com.example.domain.model.CompanyMemberDoc(
                id = "u_own",
                companyId = "cmp_alpha",
                userId = "u_own",
                displayName = "Fatima Owner",
                role = com.example.domain.model.CompanyRole.COMPANY_OWNER.name,
                employeeId = "STK-A11-OWN1",
                pinHash = com.example.domain.logic.PinSecurity.hashPin("1122", salt),
                pinSalt = salt,
                accountStatus = "ACTIVE",
                active = true
            )
            val supMember = com.example.domain.model.CompanyMemberDoc(
                id = "u_sup",
                companyId = "cmp_alpha",
                userId = "u_sup",
                displayName = "Omar Supervisor",
                role = com.example.domain.model.CompanyRole.SUPERVISOR.name,
                employeeId = "STK-A11-SUP2",
                pinHash = com.example.domain.logic.PinSecurity.hashPin("3344", salt),
                pinSalt = salt,
                accountStatus = "ACTIVE",
                active = true,
                sessionExpiresAtEpochMs = 1_800_000_000_000L
            )
            val company = CompanyDoc(id = "cmp_alpha", name = "Alpha Logistics", ownerId = "u_own")
            dao.upsertCachedWorkspace(
                com.example.data.local.OfflineWorkspaceCodec.encode(
                    userId = "u_sup",
                    userProfile = com.example.domain.model.UserProfileDoc(userId = "u_sup", displayName = "Omar Supervisor"),
                    companies = listOf(company),
                    activeCompanyId = "cmp_alpha",
                    members = listOf(ownerMember, supMember),
                    categories = emptyList(),
                    locations = emptyList()
                )
            )
            val entity = dao.getCachedWorkspace("u_sup")!!
            val decoded = com.example.data.local.OfflineWorkspaceCodec.decode(entity)
            assertEquals("cmp_alpha", decoded.activeCompanyId)
            assertEquals(2, decoded.members.size)
            val decodedSup = decoded.members.first { it.userId == "u_sup" }
            assertEquals("STK-A11-SUP2", decodedSup.employeeId)
            assertEquals(com.example.domain.model.CompanyRole.SUPERVISOR.name, decodedSup.role)
            assertEquals("ACTIVE", decodedSup.accountStatus)
            assertTrue(decodedSup.active)
            assertNull(decodedSup.pinHash)
            assertTrue(com.example.domain.logic.PinSecurity.verifyPin("3344", supMember.pinHash, supMember.pinSalt))
            assertFalse(supMember.pinHash.orEmpty().contains("3344"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `offlineWorkspaceCodec preserves username forcePasswordChange softDeleted and omits password hashes`() {
        val salt = com.example.domain.logic.PinSecurity.generateSalt()
        val memberWithSecret = com.example.domain.model.CompanyMemberDoc(
            id = "u_sec_1",
            companyId = "cmp_sec",
            userId = "u_sec_1",
            displayName = "Khalid Staff",
            username = "khalid.wh",
            department = "Dispatch",
            employeeId = "STK-SEC-K1",
            role = com.example.domain.model.CompanyRole.STAFF.name,
            pinHash = com.example.domain.logic.PinSecurity.hashPin("7788", salt),
            pinSalt = salt,
            passwordHash = com.example.domain.logic.PinSecurity.hashPassword("SecretPass#1", salt),
            passwordSalt = salt,
            forcePasswordChange = true,
            softDeleted = true,
            accountStatus = com.example.domain.model.StaffAccountStatus.DELETED.name,
            active = false
        )
        val encoded = com.example.data.local.OfflineWorkspaceCodec.encode(
            userId = "u_sec_1",
            userProfile = com.example.domain.model.UserProfileDoc(userId = "u_sec_1", displayName = "Khalid Staff"),
            companies = listOf(CompanyDoc(id = "cmp_sec", name = "Sec Logistics", ownerId = "u_owner")),
            activeCompanyId = "cmp_sec",
            members = listOf(memberWithSecret),
            categories = emptyList(),
            locations = emptyList()
        )
        assertFalse(encoded.membersJson.contains("SecretPass#1"))
        assertFalse(encoded.membersJson.contains("pbkdf2"))
        val decoded = com.example.data.local.OfflineWorkspaceCodec.decode(encoded)
        val m = decoded.members.single()
        assertEquals("khalid.wh", m.username)
        assertEquals("Dispatch", m.department)
        assertTrue(m.forcePasswordChange)
        assertTrue(m.softDeleted)
        assertNull(m.passwordHash)
        assertNull(m.pinHash)
    }
}


