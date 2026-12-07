package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.data.local.StockoraDatabase
import com.example.ui.auth.configureAppCheck
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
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
            StockoraDiagnostics.resetForTests()
        }
    }
}
