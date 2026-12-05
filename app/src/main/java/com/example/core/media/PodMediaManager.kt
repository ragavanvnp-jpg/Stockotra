package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

data class SavedMediaResult(
    val relativeRef: String,
    val sha256Hex: String,
    val sizeBytes: Long
)

/**
 * App-private storage for Proof of Delivery (signatures & delivery photos),
 * staff avatars, vehicle photos, and expense receipts. Never writes to public MediaStore.
 */
object PodMediaManager {
    private const val POD_SIG_DIR = "delivery_pod/signatures"
    private const val POD_PHOTO_DIR = "delivery_pod/photos"
    private const val STAFF_PHOTO_DIR = "staff_photos"
    private const val RECEIPT_PHOTO_DIR = "expense_receipts"

    fun savePodSignatureBitmap(
        context: Context,
        companyId: String,
        deliveryId: String,
        bitmap: Bitmap
    ): Result<SavedMediaResult> = runCatching {
        val safeCompany = sanitize(companyId)
        val safeId = sanitize(deliveryId)
        val dir = File(context.filesDir, "$POD_SIG_DIR/$safeCompany").apply { mkdirs() }
        val target = File(dir, "$safeId.png")
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        val bytes = out.toByteArray()
        target.writeBytes(bytes)
        SavedMediaResult(
            relativeRef = "$POD_SIG_DIR/$safeCompany/$safeId.png",
            sha256Hex = sha256(bytes),
            sizeBytes = target.length()
        )
    }

    fun savePodPhotoBytes(
        context: Context,
        companyId: String,
        deliveryId: String,
        rawBytes: ByteArray
    ): Result<SavedMediaResult> = saveCompressedJpeg(
        context = context,
        rootDir = POD_PHOTO_DIR,
        companyId = companyId,
        itemId = deliveryId,
        rawBytes = rawBytes
    )

    fun saveStaffPhotoFromUri(
        context: Context,
        companyId: String,
        staffId: String,
        uri: Uri
    ): Result<SavedMediaResult> = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read selected photo")
        saveCompressedJpeg(context, STAFF_PHOTO_DIR, companyId, staffId, bytes).getOrThrow()
    }

    fun saveExpenseReceiptFromUri(
        context: Context,
        companyId: String,
        entryId: String,
        uri: Uri
    ): Result<SavedMediaResult> = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read selected receipt image")
        saveCompressedJpeg(context, RECEIPT_PHOTO_DIR, companyId, entryId, bytes).getOrThrow()
    }

    fun resolvePrivateMediaFile(context: Context, relativeRef: String?): File? {
        if (relativeRef.isNullOrBlank()) return null
        val normalized = relativeRef.removePrefix("/")
        val allowedRoots = listOf(POD_SIG_DIR, POD_PHOTO_DIR, STAFF_PHOTO_DIR, RECEIPT_PHOTO_DIR)
        if (allowedRoots.none { normalized.startsWith("$it/") } || normalized.contains("..")) return null
        val file = File(context.filesDir, normalized)
        return if (file.exists() && file.isFile) file else null
    }

    private fun saveCompressedJpeg(
        context: Context,
        rootDir: String,
        companyId: String,
        itemId: String,
        rawBytes: ByteArray
    ): Result<SavedMediaResult> = runCatching {
        val safeCompany = sanitize(companyId)
        val safeId = sanitize(itemId)
        val dir = File(context.filesDir, "$rootDir/$safeCompany").apply { mkdirs() }
        val target = File(dir, "$safeId.jpg")
        val compressed = compressJpeg(rawBytes)
        target.writeBytes(compressed)
        SavedMediaResult(
            relativeRef = "$rootDir/$safeCompany/$safeId.jpg",
            sha256Hex = sha256(compressed),
            sizeBytes = target.length()
        )
    }

    private fun compressJpeg(rawBytes: ByteArray): ByteArray {
        val decoded = runCatching { BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) }.getOrNull()
            ?: return rawBytes
        return try {
            val maxDim = 960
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
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            decoded.recycle()
            rawBytes
        }
    }

    private fun sanitize(input: String): String =
        input.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "default" }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
