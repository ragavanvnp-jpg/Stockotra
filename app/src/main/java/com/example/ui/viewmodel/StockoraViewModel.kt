package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.CachedProductEntity
import com.example.data.local.OfflineQueueEntity
import com.example.data.remote.StockoraRepository
import com.example.domain.model.*
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class WorkspaceSnapshot(
    val userProfile: UserProfileDoc? = null,
    val companies: List<CompanyDoc> = emptyList(),
    val activeCompany: CompanyDoc? = null,
    val members: List<CompanyMemberDoc> = emptyList(),
    val categories: List<CategoryDoc> = emptyList(),
    val products: List<ProductDoc> = emptyList(),
    val cachedOfflineProducts: List<CachedProductEntity> = emptyList(),
    val locations: List<LocationDoc> = emptyList(),
    val parties: List<PartyDoc> = emptyList(),
    val transactions: List<TransactionDoc> = emptyList(),
    val auditLogs: List<AuditLogDoc> = emptyList(),
    val notifications: List<NotificationDoc> = emptyList(),
    val offlineQueue: List<OfflineQueueEntity> = emptyList(),
    val superAdminCompanies: List<CompanyDoc> = emptyList()
) {
    val activeMember: CompanyMemberDoc?
        get() = members.firstOrNull { it.userId == userProfile?.userId }

    val activeRole: CompanyRole
        get() = when {
            activeCompany?.ownerId == userProfile?.userId -> CompanyRole.COMPANY_OWNER
            activeMember != null -> CompanyRole.fromRaw(activeMember?.role)
            else -> CompanyRole.STAFF
        }

    val effectivePermissions: Set<Permission>
        get() {
            val comp = activeCompany ?: return emptySet()
            if (comp.ownerId == userProfile?.userId) return Permission.entries.toSet()
            val member = activeMember ?: return emptySet()
            if (!member.active) return emptySet()
            val role = CompanyRole.fromRaw(member.role)
            if (role == CompanyRole.COMPANY_OWNER || role == CompanyRole.COMPANY_ADMIN) {
                return Permission.entries.toSet()
            }
            return member.permissions.mapNotNull { raw ->
                Permission.entries.firstOrNull { it.name == raw }
            }.toSet()
        }

    fun hasPermission(permission: Permission): Boolean = permission in effectivePermissions

    fun isModuleEnabled(module: SaasModule): Boolean {
        val comp = activeCompany ?: return true
        return module.name in comp.enabledModules
    }

    val unreadNotificationsCount: Int
        get() = notifications.count { !it.markedRead }

    val pendingOfflineCount: Int
        get() = offlineQueue.count { it.syncState == "PENDING" || it.syncState == "FAILED" || it.syncState == "CONFLICT" }
}

@OptIn(ExperimentalCoroutinesApi::class)
class StockoraViewModel(
    private val repository: StockoraRepository,
    val currentUserId: String,
    val currentUserEmail: String?,
    val currentUserDisplayName: String
) : ViewModel() {

    private val _isSuperAdmin = MutableStateFlow(false)
    val isSuperAdmin: StateFlow<Boolean> = _isSuperAdmin.asStateFlow()

    private val _selectedCompanyIdOverride = MutableStateFlow<String?>(null)
    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    init {
        viewModelScope.launch {
            com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                com.example.ui.auth.AuthStage.G_BACKEND_AUTH_STARTED,
                "Ensuring user profile and checking backend admin role"
            )
            _isSuperAdmin.value = repository.verifyBackendSessionAndCheckAdmin(currentUserId)
            repository.ensureUserProfile(
                displayName = currentUserDisplayName,
                email = currentUserEmail
            )
        }
    }

    private fun <T> Flow<T>.unwrapFirestoreErrors(label: String): Flow<Result<T>> =
        map { Result.success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing $label", root)
                emit(Result.failure(root))
            }

    private val userProfileFlow: Flow<Result<UserProfileDoc?>> =
        repository.observeUserProfile(currentUserId).unwrapFirestoreErrors("userProfile")

    private val companiesFlow: Flow<Result<List<CompanyDoc>>> =
        repository.observeCompaniesForUser(currentUserId).unwrapFirestoreErrors("companies")

    private val superAdminCompaniesFlow: Flow<List<CompanyDoc>> =
        _isSuperAdmin.flatMapLatest { admin ->
            if (admin) {
                repository.observeAllCompaniesForSuperAdmin()
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(emptyList())
                    }
            } else {
                flowOf(emptyList())
            }
        }

    private val activeCompanySelectionFlow: Flow<Pair<Result<UserProfileDoc?>, Result<List<CompanyDoc>>>> =
        combine(userProfileFlow, companiesFlow) { p, c -> p to c }

    val uiState: StateFlow<UiState<WorkspaceSnapshot>> =
        combine(
            activeCompanySelectionFlow,
            _selectedCompanyIdOverride,
            superAdminCompaniesFlow
        ) { (profileRes, companiesRes), overrideId, adminCompanies ->
            Triple(profileRes, companiesRes, overrideId to adminCompanies)
        }.flatMapLatest { (profileRes, companiesRes, extra) ->
            val (overrideId, adminCompanies) = extra
            val err = profileRes.exceptionOrNull() ?: companiesRes.exceptionOrNull()
            if (err != null) {
                com.example.ui.auth.AuthDiagnosticLogger.recordFailure(
                    com.example.ui.auth.AuthStage.H_TENANT_CHECKED,
                    "WORKSPACE_LOAD_ERROR",
                    err.localizedMessage ?: "Failed to load workspace",
                    err
                )
                flowOf(UiState.Error(err.localizedMessage ?: "Failed to load workspace"))
            } else {
                val profile = profileRes.getOrNull()
                val companies = companiesRes.getOrNull().orEmpty()
                val preferredId = overrideId ?: profile?.activeCompanyId
                val activeCompany = companies.firstOrNull { it.id == preferredId }
                    ?: companies.firstOrNull()

                com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                    com.example.ui.auth.AuthStage.H_TENANT_CHECKED,
                    "Companies=${companies.size}"
                )

                if (activeCompany == null) {
                    com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                        com.example.ui.auth.AuthStage.I_DASHBOARD_READY,
                        "Onboarding / no company membership"
                    )
                    flowOf(
                        UiState.Success(
                            WorkspaceSnapshot(
                                userProfile = profile,
                                companies = companies,
                                activeCompany = null,
                                superAdminCompanies = adminCompanies
                            )
                        )
                    )
                } else {
                    com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                        com.example.ui.auth.AuthStage.I_DASHBOARD_READY,
                        "Entered tenant workspace"
                    )
                    observeCompanyWorkspace(profile, companies, activeCompany, adminCompanies)
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    private fun observeCompanyWorkspace(
        profile: UserProfileDoc?,
        companies: List<CompanyDoc>,
        company: CompanyDoc,
        adminCompanies: List<CompanyDoc>
    ): Flow<UiState<WorkspaceSnapshot>> {
        val cid = company.id
        val safeMembers = repository.observeMembers(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeCategories = repository.observeCategories(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeProducts = repository.observeProducts(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeLocations = repository.observeLocations(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeParties = repository.observeParties(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeTransactions = repository.observeTransactions(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeAuditLogs = repository.observeAuditLogs(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeNotifications = repository.observeNotifications(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeQueue = repository.observeOfflineQueue(cid)
        val safeCachedProducts = repository.observeCachedProductsOffline(cid)

        val coreA = combine(safeMembers, safeCategories, safeProducts, safeLocations, safeParties) { m, c, p, l, pt ->
            CoreTenantDataA(m, c, p, l, pt)
        }
        val coreB = combine(safeTransactions, safeAuditLogs, safeNotifications, safeQueue, safeCachedProducts) { t, a, n, q, cp ->
            CoreTenantDataB(t, a, n, q, cp)
        }

        return combine(coreA, coreB) { a, b ->
            UiState.Success(
                WorkspaceSnapshot(
                    userProfile = profile,
                    companies = companies,
                    activeCompany = company,
                    members = a.members,
                    categories = a.categories,
                    products = a.products,
                    cachedOfflineProducts = b.cachedProducts,
                    locations = a.locations,
                    parties = a.parties,
                    transactions = b.transactions,
                    auditLogs = b.auditLogs,
                    notifications = b.notifications,
                    offlineQueue = b.offlineQueue,
                    superAdminCompanies = adminCompanies
                )
            )
        }
    }

    private data class CoreTenantDataA(
        val members: List<CompanyMemberDoc>,
        val categories: List<CategoryDoc>,
        val products: List<ProductDoc>,
        val locations: List<LocationDoc>,
        val parties: List<PartyDoc>
    )

    private data class CoreTenantDataB(
        val transactions: List<TransactionDoc>,
        val auditLogs: List<AuditLogDoc>,
        val notifications: List<NotificationDoc>,
        val offlineQueue: List<OfflineQueueEntity>,
        val cachedProducts: List<CachedProductEntity>
    )

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun showBanner(msg: String) {
        _bannerMessage.value = msg
    }

    fun isNetworkOnline(): Boolean = repository.isNetworkConnected()

    fun switchCompany(companyId: String) {
        _selectedCompanyIdOverride.value = companyId
        viewModelScope.launch {
            repository.updateUserPreferences(activeCompanyId = companyId)
        }
    }

    fun createCompany(
        name: String,
        industry: IndustryType,
        currencyCode: String,
        taxRatePercent: Double,
        languageCode: String,
        tagline: String?,
        vatNumber: String?,
        primaryColorHex: String,
        enabledModules: List<String>
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createCompanyWorkspace(
                name = name,
                industry = industry,
                currencyCode = currencyCode,
                taxRatePercent = taxRatePercent,
                languageCode = languageCode,
                tagline = tagline,
                vatNumber = vatNumber,
                primaryColorHex = primaryColorHex,
                enabledModules = enabledModules,
                ownerDisplayName = currentUserDisplayName,
                ownerEmail = currentUserEmail
            )
            _isBusy.value = false
            res.onSuccess { cid ->
                _selectedCompanyIdOverride.value = cid
                _bannerMessage.value = "Workspace '$name' created with isolated multi-tenant security."
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to create company workspace."
            }
        }
    }

    fun updateCompanyCustomization(updated: CompanyDoc) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.updateCompanyCustomization(updated, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess {
                _bannerMessage.value = "Company customization saved and audited."
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to update customization."
            }
        }
    }

    fun updatePersonalPreferences(
        languageCode: String? = null,
        themeMode: ThemeMode? = null,
        dashboardWidgets: List<String>? = null
    ) {
        viewModelScope.launch {
            val res = repository.updateUserPreferences(
                languageCode = languageCode,
                themeMode = themeMode,
                dashboardWidgets = dashboardWidgets
            )
            res.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to update preferences."
            }
        }
    }

    fun saveCategory(company: CompanyDoc, category: CategoryDoc) {
        viewModelScope.launch {
            val res = repository.saveCategory(company, category, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Category '${category.name}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save category." }
        }
    }

    fun saveProduct(company: CompanyDoc, product: ProductDoc) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.saveProduct(company, product, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Product '${product.name}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save product." }
        }
    }

    fun deleteProduct(company: CompanyDoc, productId: String) {
        viewModelScope.launch {
            val res = repository.deleteProduct(company, productId, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Product deleted." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Permission denied or error deleting product." }
        }
    }

    fun saveLocation(company: CompanyDoc, location: LocationDoc) {
        viewModelScope.launch {
            val res = repository.saveLocation(company, location, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "${LocationType.fromRaw(location.locationType).label} '${location.name}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save location." }
        }
    }

    fun saveParty(company: CompanyDoc, party: PartyDoc) {
        viewModelScope.launch {
            val res = repository.saveParty(company, party, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "${PartyType.fromRaw(party.partyType).label} '${party.name}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save contact." }
        }
    }

    fun submitTransaction(company: CompanyDoc, tx: TransactionDoc) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.submitTransactionWithOfflineFallback(company, tx, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { code ->
                _bannerMessage.value = if (code.startsWith("QUEUED_OFFLINE:")) {
                    "Saved to offline transaction queue. Will sync when online."
                } else {
                    "${TransactionType.fromRaw(tx.txType).label} ${tx.referenceNo} posted."
                }
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Transaction failed."
            }
        }
    }

    fun approveTransaction(company: CompanyDoc, tx: TransactionDoc, newStatus: TransactionStatus) {
        viewModelScope.launch {
            val res = repository.updateTransactionStatus(company, tx, newStatus, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Transaction ${tx.referenceNo} marked ${newStatus.label}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Approval update failed." }
        }
    }

    fun syncOfflineQueue(company: CompanyDoc) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.syncPendingOfflineQueue(company, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { count ->
                _bannerMessage.value = if (count > 0) "Synced $count queued transaction(s) to cloud." else "No pending offline transactions."
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Sync failed."
            }
        }
    }

    fun dismissOfflineQueueItem(clientOfflineId: String) {
        viewModelScope.launch {
            repository.dismissQueueItem(clientOfflineId)
        }
    }

    fun saveMember(company: CompanyDoc, member: CompanyMemberDoc) {
        viewModelScope.launch {
            val res = repository.saveMember(company, member, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Member '${member.displayName}' role & permissions updated." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update member." }
        }
    }

    fun markNotificationRead(companyId: String, notificationId: String) {
        viewModelScope.launch {
            repository.markNotificationRead(companyId, notificationId)
        }
    }

    fun updateTenantAdminStatus(companyId: String, status: TenantStatus, plan: SubscriptionPlan) {
        viewModelScope.launch {
            val res = repository.updateTenantAdminStatus(companyId, status, plan)
            res.onSuccess { _bannerMessage.value = "Tenant status updated to ${status.label} (${plan.label})." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Super Admin update failed." }
        }
    }

    private companion object {
        const val TAG = "StockoraVM"
    }
}
