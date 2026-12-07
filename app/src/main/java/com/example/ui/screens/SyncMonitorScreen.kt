package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.core.i18n.LocalStockoraStrings
import com.example.core.sync.DeviceIdentityHelper
import com.example.domain.model.AppLanguage
import com.example.domain.model.SyncRecordStatus
import com.example.domain.model.TenantStatus
import com.example.domain.model.formatCompanyDate
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.SaasAdminSnapshot
import com.example.ui.viewmodel.WorkspaceSnapshot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncMonitorScreen(
    snapshot: WorkspaceSnapshot,
    saasSnapshot: SaasAdminSnapshot,
    isNetworkOnline: Boolean,
    isBusy: Boolean,
    onBack: () -> Unit,
    onSyncNow: () -> Unit,
    onRetryFailed: () -> Unit,
    onDismissQueueItem: (String) -> Unit,
    onRetryWorkspaceConnection: () -> Unit = onSyncNow
) {
    val strings = LocalStockoraStrings.current
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val deviceMeta = remember { DeviceIdentityHelper.getDeviceMetadata(context) }
    val activeLang = AppLanguage.fromCode(snapshot.userProfile?.languageCode ?: company.languageCode)
    val diagnostics by StockoraDiagnostics.report.collectAsStateWithLifecycle()

    val pendingTx = snapshot.offlineQueue.count { it.syncState == "PENDING" || it.syncState == "SYNCING" }
    val syncedTx = snapshot.offlineQueue.count { it.syncState == "SYNCED" }
    val failedTx = snapshot.offlineQueue.count { it.syncState == "FAILED" }
    val reviewTx = snapshot.offlineQueue.count { it.syncState == "REQUIRES_REVIEW" || it.syncState == "CONFLICT" }
    val pendingPunches = snapshot.offlineAttendancePunches.count { it.syncState != "SYNCED" }
    val pendingDeliveries = snapshot.offlineDeliveryUpdates.count { it.syncState != "SYNCED" }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(strings.syncMonitor, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("sync_monitor_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = if (isNetworkOnline) stockoraSuccessBg() else stockoraWarningBg(),
                    border = BorderStroke(1.dp, if (isNetworkOnline) stockoraSuccessColor() else stockoraWarningColor())
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    if (isNetworkOnline) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = if (isNetworkOnline) stockoraSuccessColor() else stockoraWarningColor()
                                )
                                Text(
                                    if (isNetworkOnline) "Online • WorkManager Auto-Sync Ready" else "Offline • Local Queue Active",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            StatusPill(
                                text = TenantStatus.fromRaw(company.status).label,
                                containerColor = stockoraLavenderChipBg(),
                                contentColor = stockoraLavenderTextColor()
                            )
                        }
                        Text(
                            "Device: ${deviceMeta.deviceName} (${deviceMeta.osVersion}) • Build v${deviceMeta.appVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onSyncNow,
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("sync_monitor_sync_now")
                            ) {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.syncNow)
                            }
                            OutlinedButton(
                                onClick = onRetryFailed,
                                enabled = !isBusy && (failedTx + reviewTx > 0),
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("sync_monitor_retry")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry Failed")
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QueueStatCard("Pending", pendingTx + pendingPunches + pendingDeliveries, stockoraWarningColor(), Modifier.weight(1f))
                    QueueStatCard("Synced", syncedTx, stockoraSuccessColor(), Modifier.weight(1f))
                    QueueStatCard("Failed", failedTx, stockoraDangerColor(), Modifier.weight(1f))
                    QueueStatCard("Review", reviewTx, stockoraLavenderTextColor(), Modifier.weight(1f))
                }
            }

            if (saasSnapshot.syncCursors.isNotEmpty()) {
                item { SectionHeader(title = "Two-Way Sync Cursors", subtitle = "Background WorkManager checkpoints") }
                items(saasSnapshot.syncCursors, key = { it.cursorKey }) { cursor ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(cursor.collectionName.uppercase(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                StatusPill(
                                    text = cursor.lastHealthStatus,
                                    containerColor = if (cursor.lastHealthStatus == "HEALTHY") stockoraSuccessBg() else stockoraWarningBg(),
                                    contentColor = if (cursor.lastHealthStatus == "HEALTHY") stockoraSuccessColor() else stockoraWarningColor()
                                )
                            }
                            Text(
                                "${cursor.lastHealthMessage ?: ""} • ${formatCompanyDate(cursor.lastSyncedEpochMs, "yyyy-MM-dd HH:mm", activeLang)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Offline Queue Inspector",
                    subtitle = "${snapshot.offlineQueue.size} transaction(s) • $pendingPunches punch(es) • $pendingDeliveries delivery update(s)"
                )
            }

            if (snapshot.offlineQueue.isEmpty() && pendingPunches == 0 && pendingDeliveries == 0) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = stockoraSuccessColor())
                            Text("All local operations are synchronized cleanly.", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            } else {
                items(snapshot.offlineQueue, key = { it.clientOfflineId }) { item ->
                    val status = SyncRecordStatus.fromRaw(item.syncState)
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${item.txType} • ${item.referenceNo}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${item.productName ?: "Ledger"} • Qty ${item.quantity} • Attempts: ${item.attempts}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                item.lastError?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor())
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                StatusPill(
                                    text = status.label,
                                    containerColor = when (status) {
                                        SyncRecordStatus.SYNCED -> stockoraSuccessBg()
                                        SyncRecordStatus.FAILED, SyncRecordStatus.REQUIRES_REVIEW, SyncRecordStatus.CONFLICT -> stockoraDangerBg()
                                        else -> stockoraWarningBg()
                                    },
                                    contentColor = when (status) {
                                        SyncRecordStatus.SYNCED -> stockoraSuccessColor()
                                        SyncRecordStatus.FAILED, SyncRecordStatus.REQUIRES_REVIEW, SyncRecordStatus.CONFLICT -> stockoraDangerColor()
                                        else -> stockoraWarningColor()
                                    }
                                )
                                if (status == SyncRecordStatus.SYNCED || status == SyncRecordStatus.FAILED) {
                                    TextButton(onClick = { onDismissQueueItem(item.clientOfflineId) }) {
                                        Text("Clear")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Startup & Crash Diagnostics",
                    subtitle = "Local cache latency, cloud sync stage, and crash recovery log"
                )
            }
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = diagnostics.stage.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            StatusPill(
                                text = if (isNetworkOnline) "ONLINE" else "OFFLINE",
                                containerColor = if (isNetworkOnline) stockoraSuccessBg() else stockoraWarningBg(),
                                contentColor = if (isNetworkOnline) stockoraSuccessColor() else stockoraWarningColor()
                            )
                        }
                        Text(
                            text = buildString {
                                append(diagnostics.stageDetail)
                                diagnostics.localReadyDurationMs?.let { append(" • Local: ${it}ms") }
                                diagnostics.cloudReadyDurationMs?.let { append(" • Cloud: ${it}ms") }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        diagnostics.lastFatalCrash?.let { crash ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = stockoraDangerBg()
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Recovered Crash Report", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = stockoraDangerColor())
                                    Text(crash, style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor())
                                    TextButton(onClick = { StockoraDiagnostics.clearLastFatalCrash() }) {
                                        Text("Dismiss Crash Alert")
                                    }
                                }
                            }
                        }
                        diagnostics.lastSyncError?.let { err ->
                            Text("Last Error: $err", style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor())
                        }
                        diagnostics.logs.takeLast(8).forEach { logLine ->
                            Text(logLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRetryWorkspaceConnection,
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                            ) {
                                Text("Reconnect Cloud")
                            }
                            TextButton(
                                onClick = { StockoraDiagnostics.clearLogs() },
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                            ) {
                                Text("Clear Logs")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueStatCard(title: String, count: Int, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        shadowElevation = 2.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("$count", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
