package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.backup.DecryptedBackupSummary
import com.example.core.backup.DriveBackupFileInfo
import com.example.core.backup.EncryptedBackupManager
import com.example.core.backup.GoogleDriveBackupClient
import com.example.data.local.SyncCursorEntity
import com.example.data.remote.StockoraEnterpriseRepository
import com.example.data.remote.StockoraOperationsRepository
import com.example.data.remote.StockoraRepository
import com.example.data.remote.StockoraSaasAdminRepository
import com.example.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

data class SaasAdminSnapshot(
    val syncCursors: List<SyncCursorEntity> = emptyList(),
    val devices: List<CompanyDeviceDoc> = emptyList(),
    val subscriptions: List<SubscriptionDoc> = emptyList(),
    val supportGrants: List<SupportAccessGrantDoc> = emptyList(),
    val backupRecords: List<BackupRecordDoc> = emptyList(),
    val customDomains: List<CustomDomainDoc> = emptyList(),
    val announcements: List<AnnouncementDoc> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class StockoraSaasViewModel(
    private val appContext: Context,
    private val coreRepo: StockoraRepository,
    private val opsRepo: StockoraOperationsRepository?,
    private val entRepo: StockoraEnterpriseRepository?,
    private val saasRepo: StockoraSaasAdminRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _activeCompanyId = MutableStateFlow<String?>(null)
    private val _saasBanner = MutableStateFlow<String?>(null)
    val saasBanner: StateFlow<String?> = _saasBanner.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _appReleaseMetadata = MutableStateFlow<AppReleaseMetadata?>(null)
    val appReleaseMetadata: StateFlow<AppReleaseMetadata?> = _appReleaseMetadata.asStateFlow()

    private val _localBackupFiles = MutableStateFlow<List<File>>(emptyList())
    val localBackupFiles: StateFlow<List<File>> = _localBackupFiles.asStateFlow()

    private val _driveBackupFiles = MutableStateFlow<List<DriveBackupFileInfo>>(emptyList())
    val driveBackupFiles: StateFlow<List<DriveBackupFileInfo>> = _driveBackupFiles.asStateFlow()

    private val _pendingRestorePreview = MutableStateFlow<DecryptedBackupSummary?>(null)
    val pendingRestorePreview: StateFlow<DecryptedBackupSummary?> = _pendingRestorePreview.asStateFlow()

    fun setActiveCompany(company: CompanyDoc?, actorName: String) {
        val cid = company?.id
        if (_activeCompanyId.value != cid) {
            _activeCompanyId.value = cid
            if (cid != null) {
                refreshLocalBackupList(cid)
                viewModelScope.launch {
                    saasRepo.registerOrHeartbeatCurrentDevice(company, actorName)
                }
            }
        }
    }

    val saasSnapshot: StateFlow<SaasAdminSnapshot> = _activeCompanyId.flatMapLatest { cid ->
        if (cid.isNullOrBlank()) {
            flowOf(SaasAdminSnapshot())
        } else {
            val fCursors = coreRepo.observeSyncCursors(cid).catch { emit(emptyList()) }
            val fDevices = saasRepo.observeDevices(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fSubs = saasRepo.observeSubscriptions(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fGrants = saasRepo.observeSupportGrants(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fBackups = saasRepo.observeBackupRecords(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fDomains = saasRepo.observeCustomDomains(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fAnn = saasRepo.observeAnnouncements(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }

            combine(
                combine(fCursors, fDevices, fSubs, fGrants) { c, d, s, g -> QuadA(c, d, s, g) },
                combine(fBackups, fDomains, fAnn) { b, dm, a -> TripleB(b, dm, a) }
            ) { a, b ->
                SaasAdminSnapshot(
                    syncCursors = a.cursors,
                    devices = a.devices,
                    subscriptions = a.subs,
                    supportGrants = a.grants,
                    backupRecords = b.backups,
                    customDomains = b.domains,
                    announcements = b.announcements
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), SaasAdminSnapshot())

    private data class QuadA(
        val cursors: List<SyncCursorEntity>,
        val devices: List<CompanyDeviceDoc>,
        val subs: List<SubscriptionDoc>,
        val grants: List<SupportAccessGrantDoc>
    )

    private data class TripleB(
        val backups: List<BackupRecordDoc>,
        val domains: List<CustomDomainDoc>,
        val announcements: List<AnnouncementDoc>
    )

    fun clearBanner() { _saasBanner.value = null }
    fun clearRestorePreview() { _pendingRestorePreview.value = null }

    fun refreshLocalBackupList(companyId: String) {
        _localBackupFiles.value = EncryptedBackupManager.listPrivateBackupFiles(appContext, companyId)
    }

    fun retryFailedSync(company: CompanyDoc, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            coreRepo.retryFailedAndReviewSync(company.id)
            saasRepo.registerOrHeartbeatCurrentDevice(company, actorName)
            _isBusy.value = false
            _saasBanner.value = "Retry queued for failed and review items."
        }
    }

    fun updateDeviceStatus(company: CompanyDoc, device: CompanyDeviceDoc, status: DeviceApprovalStatus, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.updateDeviceApprovalStatus(company, device, status, actorName)
            _isBusy.value = false
            res.onSuccess { _saasBanner.value = "Device ${device.deviceName} set to ${status.label}." }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Failed to update device status." }
        }
    }

    fun updateSubscription(
        company: CompanyDoc,
        plan: SubscriptionPlan,
        billingCycle: String,
        targetStatus: TenantStatus,
        actorName: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.updateCompanySubscription(company, plan, billingCycle, targetStatus, actorName)
            _isBusy.value = false
            res.onSuccess { _saasBanner.value = "Subscription updated: ${plan.label} (${targetStatus.label})." }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Subscription update failed." }
        }
    }

    fun grantSupportAccess(
        company: CompanyDoc,
        agentUid: String,
        agentEmail: String?,
        reason: String,
        hours: Int,
        actorName: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.grantSupportAccess(company, agentUid, agentEmail, reason, hours, actorName)
            _isBusy.value = false
            res.onSuccess { _saasBanner.value = "Time-bounded support grant active ($hours h)." }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Failed to grant support access." }
        }
    }

    fun revokeSupportAccess(company: CompanyDoc, grant: SupportAccessGrantDoc, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.revokeSupportAccess(company, grant, actorName)
            _isBusy.value = false
            res.onSuccess { _saasBanner.value = "Support access revoked immediately." }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Revoke failed." }
        }
    }

    fun saveCustomDomain(company: CompanyDoc, hostname: String, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.saveCustomDomain(company, hostname, actorName)
            _isBusy.value = false
            res.onSuccess { dom ->
                _saasBanner.value = "Saved ${dom.hostname}. Add TXT record to verify DNS."
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Invalid domain hostname."
            }
        }
    }

    fun postAnnouncement(company: CompanyDoc, title: String, body: String, category: String, priority: String, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.postAnnouncement(company, title, body, category, priority, actorName)
            _isBusy.value = false
            res.onSuccess { _saasBanner.value = "Announcement posted to workspace." }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Announcement failed." }
        }
    }

    fun checkAppUpdates() {
        viewModelScope.launch {
            _isBusy.value = true
            _appReleaseMetadata.value = saasRepo.checkAppUpdateMetadata()
            _isBusy.value = false
        }
    }

    fun createEncryptedLocalBackup(
        snapshot: WorkspaceSnapshot,
        passphrase: String,
        scheduleMode: BackupScheduleMode,
        actorName: String
    ) {
        val company = snapshot.activeCompany ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val envRes = EncryptedBackupManager.encryptWorkspaceSnapshot(snapshot, passphrase)
            if (envRes.isFailure) {
                _isBusy.value = false
                _saasBanner.value = envRes.exceptionOrNull()?.localizedMessage ?: "Encryption failed."
                return@launch
            }
            val env = envRes.getOrThrow()
            val saveRes = EncryptedBackupManager.savePrivateBackupFile(appContext, company.id, env)
            if (saveRes.isFailure) {
                _isBusy.value = false
                _saasBanner.value = saveRes.exceptionOrNull()?.localizedMessage ?: "Local save failed."
                return@launch
            }
            val file = saveRes.getOrThrow()
            refreshLocalBackupList(company.id)
            saasRepo.recordBackupMetadata(
                company = company,
                backup = BackupRecordDoc(
                    companyId = company.id,
                    backupLabel = env.fileName,
                    destination = "LOCAL_ENCRYPTED_FILE",
                    scheduleMode = scheduleMode.name,
                    sha256Checksum = env.sha256Hex,
                    encryptionAlg = "AES-256-GCM",
                    sizeBytes = file.length(),
                    totalRecords = env.totalRecords,
                    status = "VERIFIED"
                ),
                scheduleMode = scheduleMode,
                actorName = actorName
            )
            _isBusy.value = false
            _saasBanner.value = "Encrypted backup saved (${env.totalRecords} records, SHA-256 verified)."
        }
    }

    fun uploadEncryptedBackupToDrive(
        snapshot: WorkspaceSnapshot,
        passphrase: String,
        accessToken: String,
        scheduleMode: BackupScheduleMode,
        actorName: String
    ) {
        val company = snapshot.activeCompany ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val envRes = EncryptedBackupManager.encryptWorkspaceSnapshot(snapshot, passphrase)
            if (envRes.isFailure) {
                _isBusy.value = false
                _saasBanner.value = envRes.exceptionOrNull()?.localizedMessage ?: "Encryption failed."
                return@launch
            }
            val env = envRes.getOrThrow()
            EncryptedBackupManager.savePrivateBackupFile(appContext, company.id, env)
            refreshLocalBackupList(company.id)

            val uploadRes = GoogleDriveBackupClient.uploadEncryptedBackupToAppData(
                accessToken = accessToken,
                fileName = env.fileName,
                encryptedBytes = env.serializedBytes
            )
            if (uploadRes.isFailure) {
                _isBusy.value = false
                _saasBanner.value = uploadRes.exceptionOrNull()?.localizedMessage ?: "Drive upload failed."
                return@launch
            }
            val driveFileId = uploadRes.getOrThrow()
            saasRepo.recordBackupMetadata(
                company = company,
                backup = BackupRecordDoc(
                    companyId = company.id,
                    backupLabel = env.fileName,
                    destination = "GOOGLE_DRIVE_APPDATA",
                    scheduleMode = scheduleMode.name,
                    driveFileId = driveFileId,
                    sha256Checksum = env.sha256Hex,
                    encryptionAlg = "AES-256-GCM",
                    sizeBytes = env.serializedBytes.size.toLong(),
                    totalRecords = env.totalRecords,
                    status = "VERIFIED"
                ),
                scheduleMode = scheduleMode,
                actorName = actorName
            )
            GoogleDriveBackupClient.listAppDataBackups(accessToken).onSuccess {
                _driveBackupFiles.value = it
            }
            _isBusy.value = false
            _saasBanner.value = "Encrypted backup uploaded to Google Drive AppData (${env.totalRecords} records)."
        }
    }

    fun refreshDriveBackups(accessToken: String) {
        viewModelScope.launch {
            _isBusy.value = true
            GoogleDriveBackupClient.listAppDataBackups(accessToken)
                .onSuccess { _driveBackupFiles.value = it }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Failed to list Drive backups." }
            _isBusy.value = false
        }
    }

    fun inspectDriveBackup(accessToken: String, fileId: String, passphrase: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val dl = GoogleDriveBackupClient.downloadAppDataBackup(accessToken, fileId)
            _isBusy.value = false
            dl.onSuccess { bytes -> inspectBackupBytes(bytes, passphrase) }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Drive download failed." }
        }
    }

    fun inspectBackupBytes(rawBytes: ByteArray, passphrase: String) {
        EncryptedBackupManager.decryptAndVerifyEnvelope(rawBytes, passphrase)
            .onSuccess { summary ->
                _pendingRestorePreview.value = summary
                _saasBanner.value = "Backup verified (SHA-256 OK • ${summary.totalRecords} records)."
            }
            .onFailure { err ->
                _saasBanner.value = err.localizedMessage ?: "Backup decryption failed."
            }
    }

    fun executeNonDestructiveRestore(
        company: CompanyDoc,
        summary: DecryptedBackupSummary,
        existingSuppliers: List<SupplierDoc>,
        existingCustomers: List<CustomerDoc>,
        existingVehicles: List<VehicleDoc>,
        actorName: String
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            var restored = 0
            summary.categories.forEach { cat ->
                if (coreRepo.saveCategory(company, cat.copy(companyId = company.id), actorName).isSuccess) restored++
            }
            summary.locations.forEach { loc ->
                if (coreRepo.saveLocation(company, loc.copy(companyId = company.id), actorName).isSuccess) restored++
            }
            summary.products.forEach { prod ->
                if (coreRepo.saveProduct(company, prod.copy(companyId = company.id), actorName).isSuccess) restored++
            }
            opsRepo?.let { ops ->
                summary.suppliers.forEach { sup ->
                    if (ops.saveSupplier(company, sup.copy(companyId = company.id), existingSuppliers, actorName).isSuccess) restored++
                }
            }
            entRepo?.let { ent ->
                summary.customers.forEach { cus ->
                    if (ent.saveCustomer(company, cus.copy(companyId = company.id), existingCustomers, actorName).isSuccess) restored++
                }
                summary.vehicles.forEach { veh ->
                    if (ent.saveVehicle(company, veh.copy(companyId = company.id), existingVehicles, actorName).isSuccess) restored++
                }
                summary.financeAccounts.forEach { acc ->
                    if (ent.saveFinanceAccount(company, acc.copy(companyId = company.id), actorName).isSuccess) restored++
                }
            }
            _pendingRestorePreview.value = null
            _isBusy.value = false
            _saasBanner.value = "Non-destructive restore completed ($restored record(s) merged safely)."
        }
    }
}
