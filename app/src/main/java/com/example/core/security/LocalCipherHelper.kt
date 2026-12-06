package com.example.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
    val ciphertextBase64: String,
    val ivBase64: String
)

/**
 * Hardware/Keystore-backed AES-256-GCM helper for protecting sensitive offline Room queue payloads.
 * Falls back cleanly on headless JVM / Robolectric environments where AndroidKeyStore is absent.
 */
object LocalCipherHelper {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "stockora_offline_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BITS = 128

    @Volatile
    private var jvmFallbackKey: SecretKey? = null

    fun encryptText(context: Context, plaintext: String): EncryptedPayload? {
        if (plaintext.isBlank()) return null
        return try {
            val key = getOrCreateAesKey(context)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            EncryptedPayload(
                ciphertextBase64 = Base64.encodeToString(encrypted, Base64.NO_WRAP),
                ivBase64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun decryptText(context: Context, ciphertextBase64: String?, ivBase64: String?): String? {
        if (ciphertextBase64.isNullOrBlank() || ivBase64.isNullOrBlank()) return null
        return try {
            val key = getOrCreateAesKey(context)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val spec = GCMParameterSpec(TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, key, spec)
            val decrypted = cipher.doFinal(Base64.decode(ciphertextBase64, Base64.NO_WRAP))
            String(decrypted, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun getOrCreateAesKey(context: Context): SecretKey {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            keyGen.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            keyGen.generateKey()
        } catch (_: Exception) {
            // Headless JVM / Robolectric fallback when AndroidKeyStore provider is not registered
            getOrCreateJvmFallbackKey(context)
        }
    }

    private fun getOrCreateJvmFallbackKey(context: Context): SecretKey {
        jvmFallbackKey?.let { return it }
        synchronized(this) {
            jvmFallbackKey?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences("stockora_cipher_fallback", Context.MODE_PRIVATE)
            val saved = prefs.getString("k", null)
            val key = if (!saved.isNullOrBlank()) {
                SecretKeySpec(Base64.decode(saved, Base64.NO_WRAP), "AES")
            } else {
                val gen = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
                prefs.edit().putString("k", Base64.encodeToString(gen.encoded, Base64.NO_WRAP)).apply()
                gen
            }
            jvmFallbackKey = key
            return key
        }
    }
}
