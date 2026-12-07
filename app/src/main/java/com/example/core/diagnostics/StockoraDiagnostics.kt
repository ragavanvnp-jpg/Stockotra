package com.example.core.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StartupSyncStage(val label: String) {
    BOOTING("Booting application"),
    AUTH_CHECK("Verifying session"),
    LOCAL_CACHE_LOADING("Loading local Room database"),
    LOCAL_CACHE_READY("Local workspace ready"),
    CLOUD_SYNCING("Connecting to cloud sync"),
    CLOUD_SYNCED("Cloud synchronized"),
    OFFLINE_MODE("Offline mode (local cache active)"),
    TIMEOUT_RECOVERED("Recovered from connection timeout"),
    ERROR("Startup connection issue")
}

data class DiagnosticsReport(
    val stage: StartupSyncStage = StartupSyncStage.BOOTING,
    val stageDetail: String = "Initializing...",
    val startupStartedAtMs: Long = System.currentTimeMillis(),
    val localReadyDurationMs: Long? = null,
    val cloudReadyDurationMs: Long? = null,
    val lastSyncError: String? = null,
    val lastFatalCrash: String? = null,
    val logs: List<String> = emptyList()
)

object StockoraDiagnostics {
    private const val TAG = "StockoraStartup"
    private const val PREFS_NAME = "stockora_diagnostics_prefs"
    private const val KEY_LOGS_JSON = "logs_json"
    private const val KEY_LAST_CRASH = "last_fatal_crash"
    private const val KEY_LAST_ERROR = "last_sync_error"
    private const val MAX_LOGS = 50

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var crashHandlerInstalled = false

    private val lock = Any()
    private val _report = MutableStateFlow(DiagnosticsReport())
    val report: StateFlow<DiagnosticsReport> = _report.asStateFlow()

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        synchronized(lock) {
            if (prefs == null) {
                prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val persistedLogs = loadPersistedLogsLocked()
                val lastCrash = prefs?.getString(KEY_LAST_CRASH, null)
                val lastErr = prefs?.getString(KEY_LAST_ERROR, null)
                _report.value = _report.value.copy(
                    lastFatalCrash = lastCrash,
                    lastSyncError = lastErr,
                    logs = persistedLogs
                )
            }
        }
        installCrashHandler()
    }

    fun markStartupBegin(detail: String = "Starting workspace") {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            _report.value = _report.value.copy(
                stage = StartupSyncStage.BOOTING,
                stageDetail = sanitize(detail),
                startupStartedAtMs = now,
                localReadyDurationMs = null,
                cloudReadyDurationMs = null
            )
            appendLogLocked("START", detail)
        }
    }

    fun recordStage(stage: StartupSyncStage, detail: String) {
        val clean = sanitize(detail)
        Log.i(TAG, "[${stage.name}] $clean")
        synchronized(lock) {
            val cur = _report.value
            val now = System.currentTimeMillis()
            val elapsed = (now - cur.startupStartedAtMs).coerceAtLeast(0L)
            val localMs = if (stage == StartupSyncStage.LOCAL_CACHE_READY && cur.localReadyDurationMs == null) {
                elapsed
            } else cur.localReadyDurationMs
            val cloudMs = if (stage == StartupSyncStage.CLOUD_SYNCED && cur.cloudReadyDurationMs == null) {
                elapsed
            } else cur.cloudReadyDurationMs

            _report.value = cur.copy(
                stage = stage,
                stageDetail = clean,
                localReadyDurationMs = localMs,
                cloudReadyDurationMs = cloudMs,
                lastSyncError = if (stage == StartupSyncStage.CLOUD_SYNCED) null else cur.lastSyncError
            )
            if (stage == StartupSyncStage.CLOUD_SYNCED) {
                prefs?.edit()?.remove(KEY_LAST_ERROR)?.apply()
            }
            appendLogLocked(stage.name, clean)
        }
    }

    fun recordError(source: String, detail: String, throwable: Throwable? = null) {
        val cleanMsg = sanitize(detail.ifBlank { throwable?.localizedMessage ?: "Unknown error" })
        val entry = "$source: $cleanMsg"
        if (throwable != null) {
            Log.e(TAG, entry, throwable)
        } else {
            Log.e(TAG, entry)
        }
        synchronized(lock) {
            _report.value = _report.value.copy(
                lastSyncError = entry
            )
            prefs?.edit()?.putString(KEY_LAST_ERROR, entry)?.apply()
            appendLogLocked("ERR:$source", cleanMsg)
        }
    }

    fun clearLastFatalCrash() {
        synchronized(lock) {
            prefs?.edit()?.remove(KEY_LAST_CRASH)?.apply()
            _report.value = _report.value.copy(lastFatalCrash = null)
        }
    }

    fun clearLogs() {
        synchronized(lock) {
            prefs?.edit()
                ?.remove(KEY_LOGS_JSON)
                ?.remove(KEY_LAST_ERROR)
                ?.remove(KEY_LAST_CRASH)
                ?.apply()
            _report.value = _report.value.copy(
                lastSyncError = null,
                lastFatalCrash = null,
                logs = emptyList()
            )
        }
    }

    fun resetForTests() {
        synchronized(lock) {
            prefs?.edit()?.clear()?.commit()
            prefs = null
            _report.value = DiagnosticsReport()
        }
    }

    private fun installCrashHandler() {
        synchronized(lock) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    val frames = throwable.stackTrace.take(5).joinToString(" <- ") {
                        "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
                    }
                    val stage = _report.value.stage.name
                    val summary = sanitize(
                        "[$time] Thread=${thread.name} Stage=$stage " +
                            "${throwable::class.java.simpleName}: ${throwable.message ?: ""} | $frames"
                    )
                    prefs?.edit()?.putString(KEY_LAST_CRASH, summary)?.commit()
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun appendLogLocked(tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val formatted = "[$ts] [$tag] ${sanitize(message)}"
        val updated = (_report.value.logs + formatted).takeLast(MAX_LOGS)
        _report.value = _report.value.copy(logs = updated)
        val arr = JSONArray()
        updated.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY_LOGS_JSON, arr.toString())?.apply()
    }

    private fun loadPersistedLogsLocked(): List<String> {
        val raw = prefs?.getString(KEY_LOGS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    add(arr.optString(i))
                }
            }.filter { it.isNotBlank() }.takeLast(MAX_LOGS)
        }.getOrDefault(emptyList())
    }

    internal fun sanitize(input: String): String {
        return input
            .replace(Regex("eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+"), "[REDACTED_JWT]")
            .replace(Regex("AIza[0-9A-Za-z_\\-]{20,}"), "[REDACTED_KEY]")
            .replace(Regex("Bearer\\s+[A-Za-z0-9._\\-]+", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .take(360)
    }
}
