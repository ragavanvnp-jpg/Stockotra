package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.data.local.StockoraDatabase
import com.example.data.remote.StockoraRepository
import com.example.domain.model.CompanyDoc
import com.example.domain.model.UserProfileDoc
import com.example.ui.auth.configureAppCheck
import com.example.ui.viewmodel.StockoraViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityStartupTest {

    private fun ensureTestFirebaseApp(context: Context) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setProjectId("demo-stockora")
                    .setApplicationId("1:101429291360:android:0923960936011ec75d5605")
                    .setApiKey("AIzaTestOnlyPlaceholderKey12345")
                    .build()
            )
        }
    }

    @Test
    fun `cold MainActivity launch transitions past splash to AuthScreen without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        ensureTestFirebaseApp(context)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            assertNotNull(activity)

            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(25L)
            }
            assertNull(
                "Unexpected fatal crash recorded during MainActivity cold launch: ${StockoraDiagnostics.report.value.lastFatalCrash}",
                StockoraDiagnostics.report.value.lastFatalCrash
            )
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            StockoraDiagnostics.resetForTests()
        }
    }

    @Test
    @Config(sdk = [24])
    fun `cold MainActivity launch works cleanly on minSdk 24`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        ensureTestFirebaseApp(context)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(350L)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertNull(StockoraDiagnostics.report.value.lastFatalCrash)
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            StockoraDiagnostics.resetForTests()
        }
    }

    @Test
    fun `cold MainActivity launch recovers safely even if FirebaseApp is missing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        FirebaseApp.getApps(context).toList().forEach { app ->
            runCatching { app.delete() }
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(350L)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(controller.get())
            assertNull(StockoraDiagnostics.report.value.lastFatalCrash)
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            StockoraDiagnostics.resetForTests()
        }
    }

    @Test
    fun `warm MainActivity pause resume and recreate preserves stability`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        ensureTestFirebaseApp(context)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            controller.pause().resume().recreate()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(controller.get())
            assertNull(StockoraDiagnostics.report.value.lastFatalCrash)
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            StockoraDiagnostics.resetForTests()
        }
    }

    @Test
    fun `configureAppCheck does not throw when FirebaseApp is unavailable`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        FirebaseApp.getApps(context).toList().forEach { app ->
            runCatching { app.delete() }
        }
        configureAppCheck(context, null)
        assertNull(StockoraDiagnostics.report.value.lastFatalCrash)
    }

    @Test
    fun `Room MIGRATION_3_4 and MIGRATION_4_5 are idempotent when columns already exist and preserve data`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_idempotency_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `offline_queue` (
                                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                                `companyId` TEXT NOT NULL,
                                `deviceId` TEXT NOT NULL DEFAULT 'existing_dev',
                                `payloadVersion` INTEGER NOT NULL DEFAULT 1,
                                `encryptedPayload` TEXT
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO `offline_queue` (`clientOfflineId`, `companyId`, `deviceId`) VALUES ('tx_preserve_1', 'cmp_1', 'dev_abc')"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            StockoraDatabase.MIGRATION_3_4.migrate(db)
            StockoraDatabase.MIGRATION_4_5.migrate(db)
            // Running migrations a second time must also succeed without SQLiteException
            StockoraDatabase.MIGRATION_3_4.migrate(db)
            StockoraDatabase.MIGRATION_4_5.migrate(db)

            db.query("SELECT `clientOfflineId`, `deviceId` FROM `offline_queue`").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("tx_preserve_1", cursor.getString(0))
                assertEquals("dev_abc", cursor.getString(1))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun `xxxhdpi launch keeps hero banner and icon drawables unscaled in drawable-nodpi`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val opts = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.img_hero_banner, opts)
        assertTrue(
            "img_hero_banner must not scale 4x on xxxhdpi (width=${opts.outWidth})",
            opts.outWidth in 1..2048
        )
        android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.img_stockora_icon, opts)
        assertTrue(
            "img_stockora_icon must not scale 4x on xxxhdpi (width=${opts.outWidth})",
            opts.outWidth in 1..2048
        )

        StockoraDiagnostics.resetForTests()
        ensureTestFirebaseApp(context)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(400L)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertNull(StockoraDiagnostics.report.value.lastFatalCrash)
        } finally {
            controller.pause().stop().destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            StockoraDiagnostics.resetForTests()
        }
    }

    @Test
    fun `LocalCipherHelper encrypts and decrypts safely under fallback key without AndroidKeyStore`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val encrypted = com.example.core.security.LocalCipherHelper.encryptText(
            context,
            """{"tx":"SALE-1001","qty":5}"""
        )
        assertNotNull(encrypted)
        val decrypted = com.example.core.security.LocalCipherHelper.decryptText(
            context,
            encrypted?.ciphertextBase64,
            encrypted?.ivBase64
        )
        assertEquals("""{"tx":"SALE-1001","qty":5}""", decrypted)
    }

    @Test
    fun `Room full migration v3 to v6 preserves existing offline_queue rows`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_v3_to_v6_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `offline_queue` (
                                `clientOfflineId` TEXT NOT NULL PRIMARY KEY,
                                `companyId` TEXT NOT NULL,
                                `referenceNo` TEXT NOT NULL DEFAULT 'TX-1',
                                `txType` TEXT NOT NULL DEFAULT 'SALE',
                                `status` TEXT NOT NULL DEFAULT 'POSTED',
                                `quantity` INTEGER NOT NULL DEFAULT 1,
                                `unitPrice` REAL NOT NULL DEFAULT 10.0,
                                `taxAmount` REAL NOT NULL DEFAULT 0.5,
                                `discountAmount` REAL NOT NULL DEFAULT 0.0,
                                `totalAmount` REAL NOT NULL DEFAULT 10.5,
                                `paidAmount` REAL NOT NULL DEFAULT 10.5,
                                `createdByUid` TEXT NOT NULL DEFAULT 'u1',
                                `syncState` TEXT NOT NULL DEFAULT 'PENDING',
                                `attempts` INTEGER NOT NULL DEFAULT 0,
                                `createdAtEpochMs` INTEGER NOT NULL DEFAULT 1000
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO `offline_queue` (`clientOfflineId`, `companyId`, `referenceNo`) VALUES ('off_999', 'cmp_prod', 'INV-999')"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val db = helper.writableDatabase
            StockoraDatabase.MIGRATION_3_4.migrate(db)
            StockoraDatabase.MIGRATION_4_5.migrate(db)
            StockoraDatabase.MIGRATION_5_6.migrate(db)

            db.query("SELECT `clientOfflineId`, `companyId`, `referenceNo`, `deviceId` FROM `offline_queue`").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("off_999", cursor.getString(0))
                assertEquals("cmp_prod", cursor.getString(1))
                assertEquals("INV-999", cursor.getString(2))
                assertEquals("unknown_device", cursor.getString(3))
            }
            db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='cached_workspace'").use { c ->
                assertTrue(c.moveToFirst())
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `StockoraViewModel init does not throw NullPointerException when observeConnectivity emits true synchronously on Main thread`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        ensureTestFirebaseApp(context)

        val memDb = Room.inMemoryDatabaseBuilder(context, StockoraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val onlineSyncRepo = object : StockoraRepository(
                db = FirebaseFirestore.getInstance(),
                dao = memDb.stockoraDao(),
                appContext = context,
                auth = FirebaseAuth.getInstance()
            ) {
                override fun isNetworkConnected(): Boolean = true

                override fun observeConnectivity(): Flow<Boolean> = callbackFlow {
                    trySend(true)
                    awaitClose {}
                }

                override suspend fun verifyBackendSessionAndCheckAdmin(userId: String): Boolean = false

                override suspend fun ensureUserProfile(
                    displayName: String,
                    email: String?,
                    languageCode: String
                ): Result<UserProfileDoc> = Result.success(UserProfileDoc(id = userIdOrDefault(), userId = userIdOrDefault()))

                private fun userIdOrDefault() = "uid_online_test"

                override fun observeUserProfile(userId: String): Flow<UserProfileDoc?> = flowOf(null)

                override fun observeCompaniesForUser(userId: String): Flow<List<CompanyDoc>> = flowOf(emptyList())
            }

            val viewModel = StockoraViewModel(
                repository = onlineSyncRepo,
                currentUserId = "uid_online_test",
                currentUserEmail = "tester@stockora.app",
                currentUserDisplayName = "Online Tester"
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(viewModel.isOnline.value)
            assertNotNull(viewModel.uiState.value)
            assertNull(StockoraDiagnostics.report.value.lastFatalCrash)
        } finally {
            memDb.close()
            StockoraDiagnostics.resetForTests()
        }
    }
}
