package com.example

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.domain.model.ThemeMode
import com.example.ui.theme.ThemePreferenceStore
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemePreferenceAndNightStartupTest {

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
    fun `ThemePreferenceStore persists Light Dark and System modes across restarts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemePreferenceStore.resetForTesting(context)

        assertEquals(ThemeMode.SYSTEM, ThemePreferenceStore.getThemeMode(context))
        assertFalse(ThemePreferenceStore.hasExplicitPreference(context))

        ThemePreferenceStore.syncFromRemoteProfileIfUnset(context, ThemeMode.DARK.name)
        assertEquals(ThemeMode.DARK, ThemePreferenceStore.getThemeMode(context))
        assertFalse(ThemePreferenceStore.hasExplicitPreference(context))

        ThemePreferenceStore.setThemeMode(context, ThemeMode.LIGHT, explicit = true)
        assertTrue(ThemePreferenceStore.hasExplicitPreference(context))
        assertEquals(ThemeMode.LIGHT, ThemePreferenceStore.getThemeMode(context))
        assertFalse(ThemePreferenceStore.resolveDarkTheme(context))

        ThemePreferenceStore.syncFromRemoteProfileIfUnset(context, ThemeMode.DARK.name)
        assertEquals(ThemeMode.LIGHT, ThemePreferenceStore.getThemeMode(context))

        ThemePreferenceStore.setThemeMode(context, ThemeMode.DARK, explicit = true)
        assertTrue(ThemePreferenceStore.resolveDarkTheme(context))
        val prefsRaw = context.applicationContext
            .getSharedPreferences("stockora_theme_prefs", Context.MODE_PRIVATE)
            .getString("theme_mode", null)
        assertEquals("DARK", prefsRaw)

        ThemePreferenceStore.resetForTesting(context)
    }

    @Test
    @Config(qualifiers = "night")
    fun `ThemePreferenceStore System mode resolves dark when system night mode is active`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ThemePreferenceStore.resetForTesting(context)
        ThemePreferenceStore.setThemeMode(context, ThemeMode.SYSTEM, explicit = true)
        assertTrue(ThemePreferenceStore.resolveDarkTheme(context))
        ThemePreferenceStore.resetForTesting(context)
    }

    @Test
    @Config(qualifiers = "night")
    fun `MainActivity launches cleanly in Dark mode without transition crashes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StockoraDiagnostics.resetForTests()
        ThemePreferenceStore.resetForTesting(context)
        ThemePreferenceStore.setThemeMode(context, ThemeMode.DARK, explicit = true)
        ensureTestFirebaseApp(context)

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
            ThemePreferenceStore.resetForTesting(context)
            StockoraDiagnostics.resetForTests()
        }
    }
}
