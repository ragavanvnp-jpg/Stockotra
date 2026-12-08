package com.example.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.VisibleForTesting
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ThemePreferenceStore {
    private const val PREFS_NAME = "stockora_theme_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_EXPLICIT_OVERRIDE = "has_explicit_override"

    private val themeModeFlow = MutableStateFlow(ThemeMode.SYSTEM)
    @Volatile
    private var hydrated = false

    fun getThemeMode(context: Context): ThemeMode {
        if (!hydrated) {
            synchronized(this) {
                if (!hydrated) {
                    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val raw = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
                    themeModeFlow.value = ThemeMode.fromRaw(raw)
                    hydrated = true
                }
            }
        }
        return themeModeFlow.value
    }

    fun observeThemeMode(context: Context): StateFlow<ThemeMode> {
        getThemeMode(context)
        return themeModeFlow.asStateFlow()
    }

    fun setThemeMode(context: Context, mode: ThemeMode, explicit: Boolean = true) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.name)
            .putBoolean(KEY_EXPLICIT_OVERRIDE, explicit)
            .apply()
        themeModeFlow.value = mode
        hydrated = true
    }

    fun hasExplicitPreference(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_EXPLICIT_OVERRIDE, false)
    }

    fun syncFromRemoteProfileIfUnset(context: Context, remoteRaw: String?) {
        if (remoteRaw.isNullOrBlank()) return
        if (hasExplicitPreference(context)) return
        val remote = ThemeMode.fromRaw(remoteRaw)
        setThemeMode(context, remote, explicit = false)
    }

    fun resolveDarkTheme(context: Context, mode: ThemeMode = getThemeMode(context)): Boolean {
        return when (mode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> {
                val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                uiMode == Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    @VisibleForTesting
    internal fun resetForTesting(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        themeModeFlow.value = ThemeMode.SYSTEM
        hydrated = false
    }
}
