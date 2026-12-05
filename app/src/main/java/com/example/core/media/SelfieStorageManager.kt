package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

data class SavedSelfieResult(
    val relativeRef: String,
    val sha256Hex: String,
    val sizeBytes: Long
)

/**
 * Stores staff verification selfies exclusively inside app-private internal storage
 * (`filesDir/attendance_selfies/<companyId>/<punchId>.jpg`), never public gallery/MediaStore,
 * with SHA-256 integrity digest and admin-configurable retention pruning.
 */
object SelfieStorageManager {
    private const val ROOT_DIR = "attendance_selfies"

    fun savePrivateSelfieJpeg(
        context: Context,
        companyId: String,
        punchId: String,
        jpegBytes: ByteArray
    ): Result<SavedSelfieResult> {
        return try {
            val safeCompany = companyId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val safePunch = punchId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            val dir = File(context.filesDir, "$ROOT_DIR/$safeCompany").apply { mkdirs() }
            val target = File(dir, "$safePunch.jpg")

            val compressedBytes = compressBitmapBytesIfPossible(jpegBytes)
            target.writeBytes(compressedBytes)

            val digest = MessageDigest.getInstance("SHA-256")
                .digest(compressedBytes)
                .joinToString("") { "%02x".format(it) }

            Result.success(
                SavedSelfieResult(
                    relativeRef = "$ROOT_DIR/$safeCompany/$safePunch.jpg",
                    sha256Hex = digest,
                    sizeBytes = target.length()
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun resolvePrivateSelfieFile(context: Context, relativeRef: String?): File? {
        if (relativeRef.isNullOrBlank()) return null
        val normalized = relativeRef.removePrefix("/")
        if (!normalized.startsWith("$ROOT_DIR/") || normalized.contains("..")) return null
        val file = File(context.filesDir, normalized)
        return if (file.exists() && file.isFile) file else null
    }

    fun pruneExpiredSelfies(context: Context, retentionDays: Int): Int {
        val root = File(context.filesDir, ROOT_DIR)
        if (!root.exists()) return 0
        val cutoff = System.currentTimeMillis() - retentionDays.coerceIn(7, 365) * 24L * 60L * 60L * 1000L
        var removed = 0
        root.walkBottomUp().forEach { f ->
            if (f.isFile && f.lastModified() in 1L until cutoff) {
                if (f.delete()) removed++
            }
        }
        return removed
    }

    private fun compressBitmapBytesIfPossible(rawBytes: ByteArray): ByteArray {
        val decoded = runCatching { BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) }.getOrNull()
            ?: return rawBytes
        return try {
            val maxDim = 720
            val scale = minOf(1f, maxDim.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else decoded
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            decoded.recycle()
            rawBytes
        }
    }
}
