package com.example.core.sync

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import java.security.MessageDigest
import java.util.UUID

data class LocalDeviceMetadata(
    val deviceId: String,
    val deviceName: String,
    val osVersion: String,
    val appVersion: String,
    val appVersionCode: Int
)

object DeviceIdentityHelper {
    private const val PREFS_NAME = "stockora_device_identity"
    private const val KEY_DEVICE_ID = "device_id"

    fun getDeviceMetadata(context: Context): LocalDeviceMetadata {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var deviceId = prefs.getString(KEY_DEVICE_ID, null)
        if (deviceId.isNullOrBlank()) {
            deviceId = "dev_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            prefs.edit().putString(KEY_DEVICE_ID, deviceId).apply()
        }
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL?.trim().orEmpty()
        val deviceName = listOf(manufacturer, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android Device" }
        val osVersion = "Android ${Build.VERSION.RELEASE ?: "14"} (API ${Build.VERSION.SDK_INT})"
        return LocalDeviceMetadata(
            deviceId = deviceId,
            deviceName = deviceName.take(100),
            osVersion = osVersion.take(64),
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE
        )
    }

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
