package com.example.core.backup

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

sealed interface DriveAuthOutcome {
    data class Authorized(val accessToken: String) : DriveAuthOutcome
    data class NeedsResolution(val pendingIntent: PendingIntent) : DriveAuthOutcome
    data class Failed(val message: String) : DriveAuthOutcome
}

data class DriveBackupFileInfo(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedTime: String
)

/**
 * Google Drive AppData Backup Client using Play Services Identity AuthorizationClient.
 * Tokens remain strictly in memory (zero refresh tokens saved to client storage).
 * Only encrypted `.stkbkp` envelopes (AES-256-GCM) are ever transmitted.
 */
object GoogleDriveBackupClient {
    private const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

    suspend fun requestDriveAuthorization(context: Context): DriveAuthOutcome {
        return try {
            val req = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
                .build()
            val result = Identity.getAuthorizationClient(context).authorize(req).await()
            when {
                result.hasResolution() && result.pendingIntent != null -> {
                    DriveAuthOutcome.NeedsResolution(result.pendingIntent!!)
                }
                !result.accessToken.isNullOrBlank() -> {
                    DriveAuthOutcome.Authorized(result.accessToken!!)
                }
                else -> {
                    DriveAuthOutcome.Failed("Google Drive authorization returned no access token.")
                }
            }
        } catch (e: Exception) {
            DriveAuthOutcome.Failed(
                e.localizedMessage ?: "Google Drive OAuth consent is not configured for this project yet."
            )
        }
    }

    fun extractTokenFromResolutionIntent(context: Context, data: Intent?): Result<String> {
        return try {
            val res = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            val token = res.accessToken?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("Google Drive authorization declined or missing token."))
            Result.success(token)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadEncryptedBackupToAppData(
        accessToken: String,
        fileName: String,
        encryptedBytes: ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        val boundary = "stockora_bkp_${System.currentTimeMillis()}"
        try {
            val url = URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            }
            val metadataJson = JSONObject().apply {
                put("name", fileName)
                put("parents", org.json.JSONArray(listOf("appDataFolder")))
                put("mimeType", "application/octet-stream")
            }.toString()

            conn.outputStream.use { out ->
                val writer = OutputStreamWriter(out, StandardCharsets.UTF_8)
                writer.append("--$boundary\r\n")
                writer.append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                writer.append(metadataJson).append("\r\n")
                writer.append("--$boundary\r\n")
                writer.append("Content-Type: application/octet-stream\r\n\r\n")
                writer.flush()
                out.write(encryptedBytes)
                out.flush()
                writer.append("\r\n--$boundary--\r\n")
                writer.flush()
            }

            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Drive upload failed ($code): $body"))
            }
            val fileId = JSONObject(body).optString("id")
            Result.success(fileId)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listAppDataBackups(accessToken: String): Result<List<DriveBackupFileInfo>> = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&fields=files(id,name,size,modifiedTime)&orderBy=modifiedTime%20desc")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Drive list failed ($code): $body"))
            }
            val files = JSONObject(body).optJSONArray("files") ?: return@withContext Result.success(emptyList())
            val out = (0 until files.length()).map { idx ->
                val f = files.getJSONObject(idx)
                DriveBackupFileInfo(
                    id = f.optString("id"),
                    name = f.optString("name"),
                    sizeBytes = f.optString("size", "0").toLongOrNull() ?: 0L,
                    modifiedTime = f.optString("modifiedTime", "")
                )
            }
            Result.success(out)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadAppDataBackup(accessToken: String, fileId: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val url = URL("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                return@withContext Result.failure(IllegalStateException("Drive download failed ($code): $err"))
            }
            Result.success(conn.inputStream.readBytes())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
