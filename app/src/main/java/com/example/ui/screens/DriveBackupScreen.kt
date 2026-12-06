package com.example.ui.screens

import android.app.Activity
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.backup.DecryptedBackupSummary
import com.example.core.backup.DriveAuthOutcome
import com.example.core.backup.DriveBackupFileInfo
import com.example.core.backup.GoogleDriveBackupClient
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.model.AppLanguage
import com.example.domain.model.BackupScheduleMode
import com.example.domain.model.formatCompanyDate
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.SaasAdminSnapshot
import com.example.ui.viewmodel.WorkspaceSnapshot
import kotlinx.coroutines.launch
import java.io.File

private enum class PendingDriveOp { NONE, UPLOAD, LIST, DOWNLOAD }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveBackupScreen(
    snapshot: WorkspaceSnapshot,
    saasSnapshot: SaasAdminSnapshot,
    localBackupFiles: List<File>,
    driveBackupFiles: List<DriveBackupFileInfo>,
    pendingRestorePreview: DecryptedBackupSummary?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onCreateLocalBackup: (String, BackupScheduleMode) -> Unit,
    onUploadDriveBackup: (String, String, BackupScheduleMode) -> Unit,
    onRefreshDriveList: (String) -> Unit,
    onInspectDriveBackup: (String, String, String) -> Unit,
    onInspectBytesForRestore: (ByteArray, String) -> Unit,
    onConfirmRestore: (DecryptedBackupSummary) -> Unit,
    onDismissRestorePreview: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val strings = LocalStockoraStrings.current
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeLang = AppLanguage.fromCode(snapshot.userProfile?.languageCode ?: company.languageCode)
    val canAdmin = snapshot.isCompanyAdmin && !snapshot.isViewOnlyOwner

    var passphrase by remember { mutableStateOf("") }
    var scheduleMode by remember(company.driveBackupSchedule) {
        mutableStateOf(BackupScheduleMode.fromRaw(company.driveBackupSchedule))
    }
    var pendingDriveOp by remember { mutableStateOf(PendingDriveOp.NONE) }
    var pendingDownloadFileId by remember { mutableStateOf<String?>(null) }

    val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.onSuccess { bytes ->
                if (bytes != null) onInspectBytesForRestore(bytes, passphrase)
            }.onFailure {
                onShowMessage(it.localizedMessage ?: "Failed to read backup file.")
            }
        }
    }

    val driveResolutionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            GoogleDriveBackupClient.extractTokenFromResolutionIntent(context, result.data)
                .onSuccess { token ->
                    when (pendingDriveOp) {
                        PendingDriveOp.UPLOAD -> onUploadDriveBackup(passphrase, token, scheduleMode)
                        PendingDriveOp.LIST -> onRefreshDriveList(token)
                        PendingDriveOp.DOWNLOAD -> pendingDownloadFileId?.let { id ->
                            onInspectDriveBackup(token, id, passphrase)
                        }
                        PendingDriveOp.NONE -> Unit
                    }
                }
                .onFailure { onShowMessage(it.localizedMessage ?: "Drive consent cancelled.") }
        } else {
            onShowMessage("Google Drive authorization was cancelled.")
        }
        pendingDriveOp = PendingDriveOp.NONE
    }

    fun launchDriveAction(op: PendingDriveOp, downloadFileId: String? = null) {
        pendingDriveOp = op
        pendingDownloadFileId = downloadFileId
        scope.launch {
            when (val authOutcome = GoogleDriveBackupClient.requestDriveAuthorization(context)) {
                is DriveAuthOutcome.Authorized -> {
                    when (op) {
                        PendingDriveOp.UPLOAD -> onUploadDriveBackup(passphrase, authOutcome.accessToken, scheduleMode)
                        PendingDriveOp.LIST -> onRefreshDriveList(authOutcome.accessToken)
                        PendingDriveOp.DOWNLOAD -> downloadFileId?.let { id ->
                            onInspectDriveBackup(authOutcome.accessToken, id, passphrase)
                        }
                        PendingDriveOp.NONE -> Unit
                    }
                    pendingDriveOp = PendingDriveOp.NONE
                }
                is DriveAuthOutcome.NeedsResolution -> {
                    try {
                        val req = IntentSenderRequest.Builder(authOutcome.pendingIntent.intentSender).build()
                        driveResolutionLauncher.launch(req)
                    } catch (e: IntentSender.SendIntentException) {
                        pendingDriveOp = PendingDriveOp.NONE
                        onShowMessage("Unable to open Drive consent screen: ${e.localizedMessage}")
                    }
                }
                is DriveAuthOutcome.Failed -> {
                    pendingDriveOp = PendingDriveOp.NONE
                    onShowMessage(authOutcome.message)
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(strings.driveBackup, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("drive_backup_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = stockoraLavenderChipBg(),
                    border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.45f)),
                    shadowElevation = 2.dp
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(
                            title = "AES-256-GCM Zero-Plaintext Vault",
                            subtitle = "Passphrase stays in memory only. SHA-256 checksums verify integrity before restore."
                        )
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("Encryption / Decryption Passphrase (min 6 chars) *") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("backup_passphrase_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BackupScheduleMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = scheduleMode == mode,
                                    onClick = { scheduleMode = mode },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onCreateLocalBackup(passphrase, scheduleMode) },
                                enabled = canAdmin && !isBusy && passphrase.trim().length >= 6,
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("create_local_backup_button")
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Local .stkbkp")
                            }
                            FilledTonalButton(
                                onClick = { launchDriveAction(PendingDriveOp.UPLOAD) },
                                enabled = canAdmin && !isBusy && passphrase.trim().length >= 6,
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("upload_drive_backup_button")
                            ) {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Drive AppData")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { openDocLauncher.launch(arrayOf("*/*")) },
                                enabled = canAdmin && !isBusy && passphrase.isNotBlank(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open .stkbkp")
                            }
                            OutlinedButton(
                                onClick = { launchDriveAction(PendingDriveOp.LIST) },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Fetch Drive List")
                            }
                        }
                    }
                }
            }

            if (driveBackupFiles.isNotEmpty()) {
                item { SectionHeader(title = "Google Drive AppData Snapshots", subtitle = "Private hidden app folder") }
                items(driveBackupFiles, key = { it.id }) { file ->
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
                            Column(Modifier.weight(1f)) {
                                Text(file.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text("${file.sizeBytes} bytes • ${file.modifiedTime}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (canAdmin) {
                                TextButton(
                                    enabled = passphrase.isNotBlank() && !isBusy,
                                    onClick = { launchDriveAction(PendingDriveOp.DOWNLOAD, file.id) }
                                ) { Text("Inspect") }
                            }
                        }
                    }
                }
            }

            if (localBackupFiles.isNotEmpty()) {
                item { SectionHeader(title = "Local Encrypted Vault Files", subtitle = "Stored in private app sandbox") }
                items(localBackupFiles, key = { it.name }) { file ->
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
                            Column(Modifier.weight(1f)) {
                                Text(file.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text("${file.length()} bytes • ${formatCompanyDate(file.lastModified(), "yyyy-MM-dd HH:mm", activeLang)}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (canAdmin) {
                                TextButton(
                                    enabled = passphrase.isNotBlank() && !isBusy,
                                    onClick = { onInspectBytesForRestore(file.readBytes(), passphrase) }
                                ) { Text("Verify & Restore") }
                            }
                        }
                    }
                }
            }

            if (saasSnapshot.backupRecords.isNotEmpty()) {
                item { SectionHeader(title = "Cloud Backup Ledger", subtitle = "Immutable SHA-256 verification history") }
                items(saasSnapshot.backupRecords, key = { it.id }) { rec ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(rec.backupLabel, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                StatusPill(text = rec.status, containerColor = stockoraSuccessBg(), contentColor = stockoraSuccessColor())
                            }
                            Text(
                                "${rec.destination} • ${rec.totalRecords} records • ${rec.encryptionAlg} • SHA256: ${rec.sha256Checksum.take(16)}...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    pendingRestorePreview?.let { summary ->
        AlertDialog(
            onDismissRequest = onDismissRestorePreview,
            title = { Text("Verified Backup Restore Preview", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Workspace: ${summary.companyName}")
                    Text("SHA-256 Checksum Verified: ${summary.plaintextSha256.take(20)}...")
                    Text("Records to merge safely (existing data preserved):")
                    Text("• Categories: ${summary.categories.size}")
                    Text("• Locations: ${summary.locations.size}")
                    Text("• Products: ${summary.products.size}")
                    Text("• Suppliers: ${summary.suppliers.size}")
                    Text("• Customers: ${summary.customers.size}")
                    Text("• Vehicles: ${summary.vehicles.size}")
                    Text("• Finance Accounts: ${summary.financeAccounts.size}")
                }
            },
            confirmButton = {
                Button(onClick = { onConfirmRestore(summary) }) {
                    Text("Restore (${summary.totalRecords} records)")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRestorePreview) { Text("Cancel") }
            }
        )
    }
}
