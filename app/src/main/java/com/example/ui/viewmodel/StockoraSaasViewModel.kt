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
    val checkoutSessions: List<CheckoutSessionDoc> = emptyList(),
    val subscriptionInvoices: List<SubscriptionInvoiceDoc> = emptyList(),
    val supportGrants: List<SupportAccessGrantDoc> = emptyList(),
    val backupRecords: List<BackupRecordDoc> = emptyList(),
    val customDomains: List<CustomDomainDoc> = emptyList(),
    val announcements: List<AnnouncementDoc> = emptyList(),
    val paymentHistory: List<PaymentHistoryDoc> = emptyList(),
    val billingCatalog: GlobalBillingCatalogDoc = GlobalBillingCatalogDoc(),
    val taxRules: GlobalTaxRulesDoc = GlobalTaxRulesDoc(),
    val paymentGateways: PaymentGatewayConfigDoc = PaymentGatewayConfigDoc()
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

    private val _activeCheckoutSession = MutableStateFlow<CheckoutSessionDoc?>(null)
    val activeCheckoutSession: StateFlow<CheckoutSessionDoc?> = _activeCheckoutSession.asStateFlow()

    private val _superAdminMetrics = MutableStateFlow<SuperAdminPlatformMetrics?>(null)
    val superAdminMetrics: StateFlow<SuperAdminPlatformMetrics?> = _superAdminMetrics.asStateFlow()

    fun setActiveCompany(company: CompanyDoc?, actorName: String) {
        val cid = company?.id
        if (_activeCompanyId.value != cid) {
            _activeCompanyId.value = cid
            _activeCheckoutSession.value = null
            if (cid != null) {
                refreshLocalBackupList(cid)
                viewModelScope.launch {
                    saasRepo.registerOrHeartbeatCurrentDevice(company, actorName)
                }
            }
        }
    }

    private val platformCatalogFlow = saasRepo.observeGlobalBillingCatalog()
    private val platformTaxRulesFlow = saasRepo.observeGlobalTaxRules()
    private val platformGatewaysFlow = saasRepo.observePaymentGatewayConfig()

    val saasSnapshot: StateFlow<SaasAdminSnapshot> = _activeCompanyId.flatMapLatest { cid ->
        if (cid.isNullOrBlank()) {
            combine(platformCatalogFlow, platformTaxRulesFlow, platformGatewaysFlow) { cat, tax, gw ->
                SaasAdminSnapshot(
                    billingCatalog = cat,
                    taxRules = tax,
                    paymentGateways = gw
                )
            }
        } else {
            val fCursors = coreRepo.observeSyncCursors(cid).catch { emit(emptyList()) }
            val fDevices = saasRepo.observeDevices(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fSubs = saasRepo.observeSubscriptions(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fCheckouts = saasRepo.observeCheckoutSessions(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fInvoices = saasRepo.observeSubscriptionInvoices(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fGrants = saasRepo.observeSupportGrants(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fBackups = saasRepo.observeBackupRecords(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fDomains = saasRepo.observeCustomDomains(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fAnn = saasRepo.observeAnnouncements(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }
            val fPayHist = saasRepo.observePaymentHistory(cid, currentUserId).catch { if (it is CancellationException) throw it; emit(emptyList()) }

            combine(
                combine(fCursors, fDevices, fSubs, fGrants) { c, d, s, g -> QuadA(c, d, s, g) },
                combine(fBackups, fDomains, fAnn) { b, dm, a -> TripleB(b, dm, a) },
                combine(fCheckouts, fInvoices, fPayHist) { chk, inv, ph -> TripleC(chk, inv, ph) },
                combine(platformCatalogFlow, platformTaxRulesFlow, platformGatewaysFlow) { cat, tax, gw -> PlatformCfg(cat, tax, gw) }
            ) { a, b, c, cfg ->
                SaasAdminSnapshot(
                    syncCursors = a.cursors,
                    devices = a.devices,
                    subscriptions = a.subs,
                    checkoutSessions = c.checkouts,
                    subscriptionInvoices = c.invoices,
                    supportGrants = a.grants,
                    backupRecords = b.backups,
                    customDomains = b.domains,
                    announcements = b.announcements,
                    paymentHistory = c.payHistory,
                    billingCatalog = cfg.catalog,
                    taxRules = cfg.taxRules,
                    paymentGateways = cfg.gateways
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

    private data class TripleC(
        val checkouts: List<CheckoutSessionDoc>,
        val invoices: List<SubscriptionInvoiceDoc>,
        val payHistory: List<PaymentHistoryDoc>
    )

    private data class PlatformCfg(
        val catalog: GlobalBillingCatalogDoc,
        val taxRules: GlobalTaxRulesDoc,
        val gateways: PaymentGatewayConfigDoc
    )

    fun clearBanner() { _saasBanner.value = null }
    fun clearRestorePreview() { _pendingRestorePreview.value = null }
    fun clearActiveCheckoutSession() { _activeCheckoutSession.value = null }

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

    fun activateFreeTrial(company: CompanyDoc, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val snap = saasSnapshot.value
            val res = saasRepo.activateEligibleFreeTrial(
                company = company,
                actorName = actorName,
                billingCatalog = snap.billingCatalog,
                taxRules = snap.taxRules
            )
            _isBusy.value = false
            res.onSuccess { sub ->
                val exp = com.example.domain.logic.SubscriptionPricingCalculator.formatSubscriptionExpiry(
                    plan = UaeSubscriptionPlan.FREE_TRIAL,
                    expiryEpochMs = sub.expiryEpochMs,
                    dateFormat = company.dateFormat,
                    language = AppLanguage.fromCode(company.languageCode),
                    timeZoneId = company.timeZoneId
                )
                _saasBanner.value = "Free trial activated (expires $exp)."
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Unable to activate free trial."
            }
        }
    }

    fun startSecureCheckout(
        company: CompanyDoc,
        plan: UaeSubscriptionPlan,
        actorName: String,
        paymentProvider: String = "STRIPE",
        promoCode: String? = null,
        billingName: String? = null,
        billingAddress: String? = null,
        customerTaxId: String? = null,
        onCheckoutUrlReady: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val snap = saasSnapshot.value
            val res = saasRepo.startSecureCheckout(
                company = company,
                plan = plan,
                actorName = actorName,
                paymentProvider = paymentProvider,
                promoCode = promoCode,
                billingName = billingName,
                billingAddress = billingAddress,
                customerTaxId = customerTaxId,
                billingCatalog = snap.billingCatalog,
                taxRules = snap.taxRules
            )
            _isBusy.value = false
            res.onSuccess { session ->
                _activeCheckoutSession.value = session
                val amtStr = formatMoney(session.effectiveAmount(), session.currencyCode)
                _saasBanner.value = "Checkout created for ${plan.displayName} ($amtStr via ${session.paymentProvider}). Complete payment in browser, then verify."
                session.checkoutUrl?.let(onCheckoutUrlReady)
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Unable to initialize secure payment checkout."
            }
        }
    }

    fun checkRenewalReminders(company: CompanyDoc) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.checkSubscriptionRenewals(company)
            _isBusy.value = false
            res.onSuccess { msg -> _saasBanner.value = msg }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Unable to check renewal reminders." }
        }
    }

    fun verifyCheckoutPayment(company: CompanyDoc, sessionId: String, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.verifyCheckoutPayment(company, sessionId, actorName)
            _isBusy.value = false
            res.onSuccess { invNo ->
                _activeCheckoutSession.value = null
                _saasBanner.value = "Payment verified securely ($invNo). Subscription activated."
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Payment not yet verified."
            }
        }
    }

    fun cancelPendingCheckoutSession(company: CompanyDoc, sessionId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.cancelPendingCheckoutSession(company, sessionId)
            _isBusy.value = false
            res.onSuccess {
                if (_activeCheckoutSession.value?.id == sessionId) {
                    _activeCheckoutSession.value = null
                }
                _saasBanner.value = "Pending checkout session cancelled."
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Failed to cancel checkout session."
            }
        }
    }

    fun cancelRecurringAutoRenew(company: CompanyDoc, currentSub: SubscriptionDoc, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.cancelRecurringAutoRenew(company, currentSub, actorName)
            _isBusy.value = false
            res.onSuccess {
                _saasBanner.value = "Auto-renewal disabled. Access remains active until expiry."
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Unable to update auto-renewal."
            }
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
                _saasBanner.value = "Saved ${dom.hostname}. Add CNAME + TXT DNS records, then tap Verify DNS."
            }.onFailure {
                _saasBanner.value = it.localizedMessage ?: "Invalid domain hostname."
            }
        }
    }

    fun verifyCustomDomain(company: CompanyDoc, domainId: String, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.verifyCustomDomain(company, domainId, actorName)
            _isBusy.value = false
            res.onSuccess { msg -> _saasBanner.value = msg }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "DNS verification check failed." }
        }
    }

    fun removeCustomDomain(company: CompanyDoc, domain: CustomDomainDoc, actorName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = saasRepo.removeCustomDomain(company, domain, actorName)
            _isBusy.value = false
            res.onSuccess { _saasBanner.value = "Removed domain ${domain.hostname}." }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Failed to remove custom domain." }
        }
    }

    fun refreshSuperAdminMetrics(fallbackCompanies: List<CompanyDoc>) {
        viewModelScope.launch {
            _isBusy.value = true
            saasRepo.fetchSuperAdminMetrics(fallbackCompanies)
                .onSuccess { _superAdminMetrics.value = it }
                .onFailure { _saasBanner.value = it.localizedMessage ?: "Unable to load Super Admin telemetry." }
            _isBusy.value = false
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
