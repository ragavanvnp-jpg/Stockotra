package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.StartupSyncStage
import com.example.core.diagnostics.StockoraDiagnostics
import com.example.data.local.CachedCustomerEntity
import com.example.data.local.CachedProductEntity
import com.example.data.local.CachedWarehouseStockEntity
import com.example.data.local.DecodedCachedWorkspace
import com.example.data.local.OfflineAttendancePunchEntity
import com.example.data.local.OfflineDeliveryUpdateEntity
import com.example.data.local.OfflineQueueEntity
import com.example.data.local.OfflineWorkspaceCodec
import com.example.data.local.OfflineWorkspaceCodec.toDomainCustomer
import com.example.data.local.OfflineWorkspaceCodec.toDomainProduct
import com.example.data.local.OfflineWorkspaceCodec.toDomainWarehouseStock
import com.example.data.remote.StockoraEnterpriseRepository
import com.example.data.remote.StockoraOperationsRepository
import com.example.data.remote.StockoraRepository
import com.example.domain.logic.LocationTransferDirection
import com.example.domain.logic.MultiProductTransferLine
import com.example.domain.logic.PinAttemptEvaluation
import com.example.domain.logic.VehicleTransferDirection
import com.example.domain.model.*
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    val superAdminCompanies: List<CompanyDoc> = emptyList(),
    val suppliers: List<SupplierDoc> = emptyList(),
    val purchaseOrders: List<PurchaseOrderDoc> = emptyList(),
    val trackedItems: List<TrackedItemDoc> = emptyList(),
    val stockMovements: List<StockMovementDoc> = emptyList(),
    val shiftConfigs: List<ShiftConfigDoc> = emptyList(),
    val attendancePolicy: AttendancePolicyDoc? = null,
    val attendancePunches: List<AttendancePunchDoc> = emptyList(),
    val offlineAttendancePunches: List<OfflineAttendancePunchEntity> = emptyList(),
    val stockVerifications: List<StockVerificationDoc> = emptyList(),
    // v3 enterprise state
    val staffSecurityEvents: List<StaffSecurityEventDoc> = emptyList(),
    val vehicles: List<VehicleDoc> = emptyList(),
    val vehicleAssignments: List<VehicleAssignmentDoc> = emptyList(),
    val vehicleMaintenance: List<VehicleMaintenanceDoc> = emptyList(),
    val vehicleStock: List<VehicleStockBalanceDoc> = emptyList(),
    val customers: List<CustomerDoc> = emptyList(),
    val cachedOfflineCustomers: List<CachedCustomerEntity> = emptyList(),
    val salesOrders: List<SalesOrderDoc> = emptyList(),
    val payments: List<PaymentDoc> = emptyList(),
    val deliveries: List<DeliveryDoc> = emptyList(),
    val offlineDeliveryUpdates: List<OfflineDeliveryUpdateEntity> = emptyList(),
    val financeAccounts: List<FinanceAccountDoc> = emptyList(),
    val financialEntries: List<FinancialEntryDoc> = emptyList(),
    // v5 warehouse-wise stock balances
    val warehouseStock: List<WarehouseStockBalanceDoc> = emptyList(),
    val cachedOfflineWarehouseStock: List<CachedWarehouseStockEntity> = emptyList(),
    // v6 offline-first cache indicators
    val isUsingLocalCacheFallback: Boolean = false,
    val cloudSyncError: String? = null
) {
    val nonDeletedMembers: List<CompanyMemberDoc>
        get() = members.filter {
            !it.softDeleted && StaffAccountStatus.fromRaw(it.accountStatus) != StaffAccountStatus.DELETED
        }

    val activeMember: CompanyMemberDoc?
        get() = members.firstOrNull { it.userId == userProfile?.userId }

    val activeRole: CompanyRole
        get() = when {
            activeMember != null -> CompanyRole.fromRaw(activeMember?.role)
            activeCompany?.ownerId == userProfile?.userId -> CompanyRole.COMPANY_ADMIN
            else -> CompanyRole.STAFF
        }

    val isViewOnlyOwner: Boolean
        get() = activeMember != null && activeRole == CompanyRole.COMPANY_OWNER

    val isViewOnlySupervisor: Boolean
        get() = activeMember != null && activeRole == CompanyRole.SUPERVISOR

    val isViewOnlyUser: Boolean
        get() = isViewOnlyOwner || isViewOnlySupervisor

    val isCompanyAdmin: Boolean
        get() = (activeRole == CompanyRole.COMPANY_ADMIN && activeMember?.isCurrentlyActive() != false) ||
            (activeMember == null && activeCompany?.ownerId == userProfile?.userId)

    val canAccessAdminSettings: Boolean
        get() = isCompanyAdmin

    val canManagePurchasesAndSuppliers: Boolean
        get() = !isViewOnlyUser && (isCompanyAdmin || hasPermission(Permission.CREATE) || hasPermission(Permission.EDIT))

    val canManageAttendanceAndShifts: Boolean
        get() = isCompanyAdmin

    val canReplaceItemQr: Boolean
        get() = isCompanyAdmin

    val canManageCycleCounts: Boolean
        get() = isCompanyAdmin

    val canManageStaffMaster: Boolean
        get() = isCompanyAdmin

    val canManageVehicles: Boolean
        get() = isCompanyAdmin

    val canManageSalesAndCustomers: Boolean
        get() = !isViewOnlyUser && (isCompanyAdmin || hasPermission(Permission.CREATE) || hasPermission(Permission.EDIT))

    val canOperateDeliveries: Boolean
        get() = !isViewOnlyUser && (isCompanyAdmin || hasPermission(Permission.CREATE) || hasPermission(Permission.EDIT))

    val canViewAllStaffSelfies: Boolean
        get() = activeRole in setOf(
            CompanyRole.COMPANY_OWNER,
            CompanyRole.COMPANY_ADMIN,
            CompanyRole.MANAGER,
            CompanyRole.SUPERVISOR
        ) || (activeMember == null && activeCompany?.ownerId == userProfile?.userId)

    val effectivePermissions: Set<Permission>
        get() {
            val comp = activeCompany ?: return emptySet()
            val member = activeMember
            if (member == null) {
                return if (comp.ownerId == userProfile?.userId) Permission.entries.toSet() else emptySet()
            }
            if (!member.isCurrentlyActive()) return emptySet()
            val role = CompanyRole.fromRaw(member.role)
            if (role == CompanyRole.COMPANY_OWNER) return setOf(Permission.VIEW, Permission.EXPORT)
            if (role == CompanyRole.SUPERVISOR) return setOf(Permission.VIEW, Permission.EXPORT, Permission.PRINT)
            if (role == CompanyRole.COMPANY_ADMIN) return Permission.entries.toSet()
            return member.permissions.mapNotNull { raw ->
                Permission.entries.firstOrNull { it.name == raw }
            }.toSet()
        }

    fun hasPermission(permission: Permission): Boolean = permission in effectivePermissions

    fun isModuleEnabled(module: SaasModule): Boolean {
        val comp = activeCompany ?: return true
        val companyEnabled = module.name in comp.enabledModules || module.name in SaasModule.coreLaunchModuleNames
        if (!companyEnabled) return false
        val memberModules = activeMember?.assignedModules.orEmpty()
        return if (memberModules.isEmpty() || isCompanyAdmin || isViewOnlyOwner) true else module.name in memberModules
    }

    val visibleNotifications: List<NotificationDoc>
        get() = notifications.filter { n ->
            n.targetRoles.isEmpty() || isCompanyAdmin || isViewOnlyOwner || activeRole.name in n.targetRoles
        }

    val unreadNotificationsCount: Int
        get() = visibleNotifications.count { !it.markedRead }

    val pendingOfflineCount: Int
        get() = offlineQueue.count {
            it.syncState == "PENDING" || it.syncState == "SYNCING" || it.syncState == "FAILED" || it.syncState == "CONFLICT"
        } +
            offlineAttendancePunches.count {
                it.syncState == "PENDING_VERIFICATION" || it.syncState == "SYNCING" || it.syncState == "FAILED"
            } +
            offlineDeliveryUpdates.count {
                it.syncState == "PENDING" || it.syncState == "SYNCING" || it.syncState == "FAILED"
            }

    fun countExpiringVehicles(nowMs: Long = System.currentTimeMillis()): Int {
        val threshold = nowMs + 30L * 24L * 60L * 60L * 1000L
        return vehicles.count { v ->
            v.active && (
                (v.insuranceExpiryEpochMs != null && v.insuranceExpiryEpochMs <= threshold) ||
                    (v.registrationExpiryEpochMs != null && v.registrationExpiryEpochMs <= threshold)
                )
        }
    }

    fun countOverdueInvoices(nowMs: Long = System.currentTimeMillis()): Int =
        salesOrders.count { o ->
            SalesDocType.fromRaw(o.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER) &&
                (o.grandTotal - o.paidAmount) > 0.01 &&
                o.dueEpochMs < nowMs
        }

    val pendingExpenseApprovalsCount: Int
        get() = financialEntries.count {
            FinanceApprovalStatus.fromRaw(it.approvalStatus) == FinanceApprovalStatus.PENDING
        }

    val activeDeliveriesCount: Int
        get() = deliveries.count {
            DeliveryStatus.fromRaw(it.status) !in setOf(
                DeliveryStatus.DELIVERED, DeliveryStatus.RETURNED, DeliveryStatus.CANCELLED, DeliveryStatus.FAILED
            )
        }
}

private sealed interface CloudLoadPart<out T> {
    data object Pending : CloudLoadPart<Nothing>
    data class Value<T>(val data: T) : CloudLoadPart<T>
    data class Error(val error: Throwable) : CloudLoadPart<Nothing>
}

private sealed interface TenantSelectionResult {
    data object Loading : TenantSelectionResult
    data class Error(val message: String) : TenantSelectionResult
    data class Resolved(
        val profile: UserProfileDoc?,
        val companies: List<CompanyDoc>,
        val activeCompany: CompanyDoc?,
        val cachedWorkspace: DecodedCachedWorkspace?,
        val adminCompanies: List<CompanyDoc>,
        val isLocalCacheOnly: Boolean,
        val cloudSyncError: String?
    ) : TenantSelectionResult
}

@OptIn(ExperimentalCoroutinesApi::class)
class StockoraViewModel(
    private val repository: StockoraRepository,
    val currentUserId: String,
    val currentUserEmail: String?,
    val currentUserDisplayName: String,
    private val opsRepository: StockoraOperationsRepository? = null,
    private val enterpriseRepository: StockoraEnterpriseRepository? = null,
    private val startupTimeoutMs: Long = 6_000L
) : ViewModel() {

    private val _isSuperAdmin = MutableStateFlow(false)
    val isSuperAdmin: StateFlow<Boolean> = _isSuperAdmin.asStateFlow()

    private val _selectedCompanyIdOverride = MutableStateFlow<String?>(null)
    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isOnline = MutableStateFlow(repository.isNetworkConnected())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _retryTrigger = MutableStateFlow(0)
    private val _forceOfflineFallback = MutableStateFlow(false)

    @Volatile
    private var lastPersistedWorkspaceKey: String = ""

    private suspend fun runBackendVerificationAsync() {
        com.example.ui.auth.AuthDiagnosticLogger.recordStage(
            com.example.ui.auth.AuthStage.G_BACKEND_AUTH_STARTED,
            "Ensuring user profile and checking backend admin role"
        )
        val isAdmin = withTimeoutOrNull(8_000L) {
            repository.verifyBackendSessionAndCheckAdmin(currentUserId)
        } ?: false
        _isSuperAdmin.value = isAdmin
        val ensureRes = withTimeoutOrNull(8_000L) {
            repository.ensureUserProfile(
                displayName = currentUserDisplayName,
                email = currentUserEmail
            )
        }
        if (ensureRes == null) {
            StockoraDiagnostics.recordError("BackendVerify", "Profile sync timed out after 8s; continuing with local cache")
        }
    }

    private fun <T> Flow<T>.toCloudPartFlow(label: String): Flow<CloudLoadPart<T>> =
        map<T, CloudLoadPart<T>> { CloudLoadPart.Value(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException && error !is TimeoutCancellationException) {
                    throw error
                }
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing $label", root)
                StockoraDiagnostics.recordError("Firestore:$label", root.localizedMessage ?: "Connection failed", root)
                emit(CloudLoadPart.Error(root))
            }
            .onStart { emit(CloudLoadPart.Pending) }

    private val cachedWorkspaceFlow: Flow<DecodedCachedWorkspace?> =
        repository.observeCachedWorkspaceOffline(currentUserId)
            .map { entity -> entity?.let(OfflineWorkspaceCodec::decode) }
            .catch { error ->
                if (error is CancellationException) throw error
                StockoraDiagnostics.recordError("RoomCache", error.localizedMessage ?: "Failed to read cached workspace", error)
                emit(null)
            }
            .distinctUntilChanged()

    private val userProfileFlow: Flow<CloudLoadPart<UserProfileDoc?>> =
        _retryTrigger.flatMapLatest {
            repository.observeUserProfile(currentUserId).toCloudPartFlow("userProfile")
        }

    private val companiesFlow: Flow<CloudLoadPart<List<CompanyDoc>>> =
        _retryTrigger.flatMapLatest {
            repository.observeCompaniesForUser(currentUserId).toCloudPartFlow("companies")
        }

    private val superAdminCompaniesFlow: Flow<List<CompanyDoc>> =
        _isSuperAdmin.flatMapLatest { admin ->
            if (admin) {
                repository.observeAllCompaniesForSuperAdmin()
                    .catch { error ->
                        if (error is CancellationException) throw error
                        emit(emptyList())
                    }
                    .onStart { emit(emptyList()) }
            } else {
                flowOf(emptyList())
            }
        }

    private val startupTimeoutFlow: Flow<Boolean> =
        _retryTrigger.flatMapLatest {
            flow {
                emit(false)
                val waitMs = if (repository.isNetworkConnected()) startupTimeoutMs else minOf(startupTimeoutMs, 1_500L)
                delay(waitMs)
                emit(true)
            }
        }

    private val tenantSelectionFlow: Flow<TenantSelectionResult> =
        combine(
            cachedWorkspaceFlow,
            userProfileFlow,
            companiesFlow,
            combine(_selectedCompanyIdOverride, superAdminCompaniesFlow, startupTimeoutFlow, _forceOfflineFallback) { overrideId, adminCompanies, timedOut, forceOffline ->
                SelectionFlags(overrideId, adminCompanies, timedOut, forceOffline)
            }
        ) { cached, profilePart, companiesPart, flags ->
            val cloudErr = (profilePart as? CloudLoadPart.Error)?.error
                ?: (companiesPart as? CloudLoadPart.Error)?.error

            val cachedCompanies = cached?.companies.orEmpty()
            val hasLocalWorkspace = cachedCompanies.isNotEmpty()
            val cloudCompaniesReady = companiesPart is CloudLoadPart.Value
            val cloudProfile = (profilePart as? CloudLoadPart.Value)?.data
            val cloudCompanies = (companiesPart as? CloudLoadPart.Value)?.data.orEmpty()

            when {
                // Case 1: Cloud has successfully emitted companies (either fresh server or Firestore disk cache)
                cloudCompaniesReady -> {
                    val effectiveProfile = cloudProfile ?: cached?.userProfile ?: fallbackUserProfile()
                    val effectiveCompanies = if (cloudCompanies.isNotEmpty() || _isOnline.value) cloudCompanies else cachedCompanies
                    val preferredId = flags.overrideId ?: effectiveProfile.activeCompanyId ?: cached?.activeCompanyId
                    val activeCompany = effectiveCompanies.firstOrNull { it.id == preferredId }
                        ?: effectiveCompanies.firstOrNull()
                    if (cloudErr == null) {
                        StockoraDiagnostics.recordStage(StartupSyncStage.CLOUD_SYNCED, "Companies=${effectiveCompanies.size}")
                    }
                    TenantSelectionResult.Resolved(
                        profile = effectiveProfile,
                        companies = effectiveCompanies,
                        activeCompany = activeCompany,
                        cachedWorkspace = cached,
                        adminCompanies = flags.adminCompanies,
                        isLocalCacheOnly = cloudCompanies.isEmpty() && effectiveCompanies.isNotEmpty(),
                        cloudSyncError = cloudErr?.localizedMessage
                    )
                }

                // Case 2: Room cache already has the user's company workspace — open IMMEDIATELY offline-first!
                hasLocalWorkspace -> {
                    val effectiveProfile = cloudProfile ?: cached?.userProfile ?: fallbackUserProfile()
                    val preferredId = flags.overrideId ?: effectiveProfile.activeCompanyId ?: cached?.activeCompanyId
                    val activeCompany = cachedCompanies.firstOrNull { it.id == preferredId }
                        ?: cachedCompanies.firstOrNull()
                    val stage = when {
                        cloudErr != null -> StartupSyncStage.OFFLINE_MODE
                        flags.timedOut -> StartupSyncStage.TIMEOUT_RECOVERED
                        else -> StartupSyncStage.LOCAL_CACHE_READY
                    }
                    StockoraDiagnostics.recordStage(stage, "Loaded ${cachedCompanies.size} company(s) from Room cache")
                    TenantSelectionResult.Resolved(
                        profile = effectiveProfile,
                        companies = cachedCompanies,
                        activeCompany = activeCompany,
                        cachedWorkspace = cached,
                        adminCompanies = flags.adminCompanies,
                        isLocalCacheOnly = true,
                        cloudSyncError = cloudErr?.localizedMessage ?: if (flags.timedOut && _isOnline.value) {
                            "Cloud sync timed out. Showing offline local database."
                        } else null
                    )
                }

                // Case 3: User manually requested Offline fallback on cold empty cache
                flags.forceOffline -> {
                    StockoraDiagnostics.recordStage(StartupSyncStage.OFFLINE_MODE, "Opened local workspace shell offline")
                    TenantSelectionResult.Resolved(
                        profile = cached?.userProfile ?: fallbackUserProfile(),
                        companies = emptyList(),
                        activeCompany = null,
                        cachedWorkspace = cached,
                        adminCompanies = flags.adminCompanies,
                        isLocalCacheOnly = true,
                        cloudSyncError = cloudErr?.localizedMessage
                    )
                }

                // Case 4: Cloud returned an error with no local cache yet
                cloudErr != null -> {
                    StockoraDiagnostics.recordStage(StartupSyncStage.ERROR, cloudErr.localizedMessage ?: "Cloud error")
                    TenantSelectionResult.Error(
                        cloudErr.localizedMessage ?: "Unable to connect to STOCKORA cloud workspace."
                    )
                }

                // Case 5: Startup watchdog elapsed with zero cloud response and empty local cache
                flags.timedOut -> {
                    val msg = if (_isOnline.value) {
                        "Cloud sync timed out after ${startupTimeoutMs / 1000}s while loading your workspace. Check network or retry."
                    } else {
                        "Offline mode: No local workspace cached on this device yet. Connect to internet to sync, or continue offline."
                    }
                    StockoraDiagnostics.recordStage(StartupSyncStage.ERROR, msg)
                    TenantSelectionResult.Error(msg)
                }

                else -> TenantSelectionResult.Loading
            }
        }

    val uiState: StateFlow<UiState<WorkspaceSnapshot>> =
        tenantSelectionFlow.flatMapLatest { selection ->
            when (selection) {
                is TenantSelectionResult.Loading -> flowOf(UiState.Loading)
                is TenantSelectionResult.Error -> {
                    com.example.ui.auth.AuthDiagnosticLogger.recordFailure(
                        com.example.ui.auth.AuthStage.H_TENANT_CHECKED,
                        "WORKSPACE_LOAD_ERROR",
                        selection.message
                    )
                    flowOf(UiState.Error(selection.message))
                }
                is TenantSelectionResult.Resolved -> {
                    com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                        com.example.ui.auth.AuthStage.H_TENANT_CHECKED,
                        "Companies=${selection.companies.size}, cached=${selection.isLocalCacheOnly}"
                    )
                    val activeCompany = selection.activeCompany
                    if (activeCompany == null) {
                        com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                            com.example.ui.auth.AuthStage.I_DASHBOARD_READY,
                            "Onboarding / no company membership"
                        )
                        persistWorkspaceCacheAsync(
                            profile = selection.profile,
                            companies = selection.companies,
                            activeCompanyId = null,
                            members = emptyList(),
                            categories = emptyList(),
                            locations = emptyList()
                        )
                        flowOf(
                            UiState.Success(
                                WorkspaceSnapshot(
                                    userProfile = selection.profile,
                                    companies = selection.companies,
                                    activeCompany = null,
                                    superAdminCompanies = selection.adminCompanies,
                                    isUsingLocalCacheFallback = selection.isLocalCacheOnly,
                                    cloudSyncError = selection.cloudSyncError
                                )
                            )
                        )
                    } else {
                        com.example.ui.auth.AuthDiagnosticLogger.recordStage(
                            com.example.ui.auth.AuthStage.I_DASHBOARD_READY,
                            "Entered tenant workspace ${activeCompany.name}"
                        )
                        observeCompanyWorkspace(
                            profile = selection.profile,
                            companies = selection.companies,
                            company = activeCompany,
                            cachedWorkspace = selection.cachedWorkspace,
                            adminCompanies = selection.adminCompanies,
                            isLocalCacheOnly = selection.isLocalCacheOnly,
                            cloudSyncError = selection.cloudSyncError
                        )
                    }
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    init {
        StockoraDiagnostics.markStartupBegin("Opening workspace")
        StockoraDiagnostics.recordStage(StartupSyncStage.LOCAL_CACHE_LOADING, "Reading cached workspace and offline queue")

        viewModelScope.launch {
            runCatching { repository.recoverStuckSyncingRows() }
        }

        viewModelScope.launch {
            runBackendVerificationAsync()
        }

        startConnectivityMonitor()
    }

    private fun startConnectivityMonitor() {
        // Real-time connectivity monitor & automatic background sync when internet returns
        viewModelScope.launch {
            var previouslyOnline = _isOnline.value
            repository.observeConnectivity().collect { online ->
                _isOnline.value = online
                if (online) {
                    StockoraDiagnostics.recordStage(StartupSyncStage.CLOUD_SYNCING, "Network available; checking pending sync items")
                    if (!previouslyOnline) {
                        _retryTrigger.value += 1
                    }
                    val currentSnapshot = (uiState.value as? UiState.Success)?.data
                    val comp = currentSnapshot?.activeCompany
                    if (comp != null && currentSnapshot.pendingOfflineCount > 0) {
                        syncOfflineQueue(comp, currentSnapshot.deliveries)
                    }
                } else {
                    StockoraDiagnostics.recordStage(StartupSyncStage.OFFLINE_MODE, "Internet unavailable; operating on local database")
                }
                previouslyOnline = online
            }
        }
    }

    private fun fallbackUserProfile(): UserProfileDoc = UserProfileDoc(
        id = currentUserId,
        userId = currentUserId,
        displayName = currentUserDisplayName.ifBlank { "Business User" },
        email = currentUserEmail,
        languageCode = "en",
        themeMode = ThemeMode.LIGHT.name,
        dashboardWidgets = DashboardWidgetType.defaultOrder()
    )

    private fun <T> Flow<List<T>>.safeListWithStart(initial: List<T> = emptyList()): Flow<List<T>> =
        catch { error ->
            if (error is CancellationException) throw error
            emit(initial)
        }.onStart { emit(initial) }

    private fun <T> Flow<List<T>>.safeLocalList(initial: List<T> = emptyList()): Flow<List<T>> =
        catch { error ->
            if (error is CancellationException) throw error
            emit(initial)
        }

    private fun persistWorkspaceCacheAsync(
        profile: UserProfileDoc?,
        companies: List<CompanyDoc>,
        activeCompanyId: String?,
        members: List<CompanyMemberDoc>,
        categories: List<CategoryDoc>,
        locations: List<LocationDoc>
    ) {
        val signature = buildString {
            append(activeCompanyId.orEmpty()).append('|')
            append(profile?.activeCompanyId.orEmpty()).append('|')
            append(profile?.languageCode.orEmpty()).append('|')
            append(profile?.themeMode.orEmpty()).append('|')
            append(companies.joinToString(",") { "${it.id}:${it.name}:${it.status}" }).append('|')
            append(members.size).append('|')
            append(categories.size).append('|')
            append(locations.size)
        }
        if (signature == lastPersistedWorkspaceKey) return
        lastPersistedWorkspaceKey = signature
        viewModelScope.launch {
            runCatching {
                val entity = OfflineWorkspaceCodec.encode(
                    userId = currentUserId,
                    userProfile = profile,
                    companies = companies,
                    activeCompanyId = activeCompanyId,
                    members = members,
                    categories = categories,
                    locations = locations
                )
                repository.persistCachedWorkspace(entity)
            }
        }
    }

    private fun observeCompanyWorkspace(
        profile: UserProfileDoc?,
        companies: List<CompanyDoc>,
        company: CompanyDoc,
        cachedWorkspace: DecodedCachedWorkspace?,
        adminCompanies: List<CompanyDoc>,
        isLocalCacheOnly: Boolean,
        cloudSyncError: String?
    ): Flow<UiState<WorkspaceSnapshot>> {
        val cid = company.id
        val cachedSameCompany = cachedWorkspace?.takeIf {
            it.activeCompanyId == cid || it.companies.any { c -> c.id == cid }
        }
        val seedMembers = cachedSameCompany?.members.orEmpty()
        val seedCategories = cachedSameCompany?.categories.orEmpty()
        val seedLocations = cachedSameCompany?.locations.orEmpty()

        val safeMembers = repository.observeMembers(cid, currentUserId)
            .safeListWithStart(seedMembers)
            .map { list -> if (list.isEmpty() && seedMembers.isNotEmpty() && !_isOnline.value) seedMembers else list }
        val safeCategories = repository.observeCategories(cid, currentUserId)
            .safeListWithStart(seedCategories)
            .map { list -> if (list.isEmpty() && seedCategories.isNotEmpty() && !_isOnline.value) seedCategories else list }
        val safeProducts = repository.observeProducts(cid, currentUserId)
            .safeListWithStart(emptyList())
        val safeLocations = repository.observeLocations(cid, currentUserId)
            .safeListWithStart(seedLocations)
            .map { list -> if (list.isEmpty() && seedLocations.isNotEmpty() && !_isOnline.value) seedLocations else list }
        val safeParties = repository.observeParties(cid, currentUserId).safeListWithStart(emptyList())
        val safeTransactions = repository.observeTransactions(cid, currentUserId).safeListWithStart(emptyList())
        val safeAuditLogs = repository.observeAuditLogs(cid, currentUserId).safeListWithStart(emptyList())
        val safeNotifications = repository.observeNotifications(cid, currentUserId).safeListWithStart(emptyList())
        val safeQueue = repository.observeOfflineQueue(cid).safeLocalList(emptyList())
        val safeCachedProducts = repository.observeCachedProductsOffline(cid).safeLocalList(emptyList())
        val safeWarehouseStock = repository.observeWarehouseStock(cid, currentUserId).safeListWithStart(emptyList())
        val safeCachedWhStock = repository.observeCachedWarehouseStockOffline(cid).safeLocalList(emptyList())

        val coreA = combine(safeMembers, safeCategories, safeProducts, safeLocations, safeParties) { m, c, p, l, pt ->
            CoreTenantDataA(m, c, p, l, pt)
        }.onEach { core ->
            persistWorkspaceCacheAsync(
                profile = profile,
                companies = companies,
                activeCompanyId = cid,
                members = core.members,
                categories = core.categories,
                locations = core.locations
            )
        }
        val coreB = combine(
            safeTransactions,
            safeAuditLogs,
            safeNotifications,
            safeQueue,
            combine(safeCachedProducts, safeWarehouseStock, safeCachedWhStock) { cp, ws, cws ->
                Triple(cp, ws, cws)
            }
        ) { t, a, n, q, whTriple ->
            CoreTenantDataB(
                transactions = t,
                auditLogs = a,
                notifications = n,
                offlineQueue = q,
                cachedProducts = whTriple.first,
                warehouseStock = whTriple.second,
                cachedWarehouseStock = whTriple.third
            )
        }

        val ops = opsRepository
        if (ops == null) {
            return combine(coreA, coreB) { a, b ->
                val resolvedProducts = a.products.ifEmpty { b.cachedProducts.map { it.toDomainProduct() } }
                val resolvedWhStock = b.warehouseStock.ifEmpty { b.cachedWarehouseStock.map { it.toDomainWarehouseStock() } }
                val usingLocalFallback = isLocalCacheOnly || (a.products.isEmpty() && b.cachedProducts.isNotEmpty())
                UiState.Success(
                    WorkspaceSnapshot(
                        userProfile = profile,
                        companies = companies,
                        activeCompany = company,
                        members = a.members,
                        categories = a.categories,
                        products = resolvedProducts,
                        cachedOfflineProducts = b.cachedProducts,
                        locations = a.locations,
                        parties = a.parties,
                        transactions = b.transactions,
                        auditLogs = b.auditLogs,
                        notifications = b.notifications,
                        offlineQueue = b.offlineQueue,
                        superAdminCompanies = adminCompanies,
                        warehouseStock = resolvedWhStock,
                        cachedOfflineWarehouseStock = b.cachedWarehouseStock,
                        isUsingLocalCacheFallback = usingLocalFallback,
                        cloudSyncError = cloudSyncError
                    )
                )
            }
        }

        val safeSuppliers = ops.observeSuppliers(cid, currentUserId).safeListWithStart(emptyList())
        val safePurchases = ops.observePurchaseOrders(cid, currentUserId).safeListWithStart(emptyList())
        val safeTrackedItems = ops.observeTrackedItems(cid, currentUserId).safeListWithStart(emptyList())
        val safeMovements = ops.observeStockMovements(cid, currentUserId).safeListWithStart(emptyList())
        val safeVerifications = ops.observeStockVerifications(cid, currentUserId).safeListWithStart(emptyList())
        val safeShifts = ops.observeShiftConfigs(cid, currentUserId).safeListWithStart(emptyList())
        val safePolicy = ops.observeAttendancePolicy(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(null)
        }.onStart { emit(null) }
        val safeOfflineAttendance = ops.observeOfflineAttendance(cid).safeLocalList(emptyList())

        val safePunches = safeMembers.flatMapLatest { memList ->
            val mem = memList.firstOrNull { it.userId == currentUserId }
            val role = mem?.let { CompanyRole.fromRaw(it.role) }
            val canViewAll = role in setOf(
                CompanyRole.COMPANY_OWNER,
                CompanyRole.COMPANY_ADMIN,
                CompanyRole.MANAGER,
                CompanyRole.SUPERVISOR
            ) || (mem == null && company.ownerId == currentUserId) || _isSuperAdmin.value
            ops.observeAttendancePunches(cid, currentUserId, canViewAll).safeListWithStart(emptyList())
        }.onStart { emit(emptyList()) }

        val opsA = combine(safeSuppliers, safePurchases, safeTrackedItems, safeMovements, safeVerifications) { s, po, ti, mv, sv ->
            OpsTenantDataA(s, po, ti, mv, sv)
        }
        val opsB = combine(safeShifts, safePolicy, safePunches, safeOfflineAttendance) { sh, pol, pu, offP ->
            OpsTenantDataB(sh, pol, pu, offP)
        }

        val ent = enterpriseRepository
        if (ent == null) {
            return combine(coreA, coreB, opsA, opsB) { a, b, oa, ob ->
                val resolvedProducts = a.products.ifEmpty { b.cachedProducts.map { it.toDomainProduct() } }
                val resolvedWhStock = b.warehouseStock.ifEmpty { b.cachedWarehouseStock.map { it.toDomainWarehouseStock() } }
                val usingLocalFallback = isLocalCacheOnly || (a.products.isEmpty() && b.cachedProducts.isNotEmpty())
                UiState.Success(
                    WorkspaceSnapshot(
                        userProfile = profile,
                        companies = companies,
                        activeCompany = company,
                        members = a.members,
                        categories = a.categories,
                        products = resolvedProducts,
                        cachedOfflineProducts = b.cachedProducts,
                        locations = a.locations,
                        parties = a.parties,
                        transactions = b.transactions,
                        auditLogs = b.auditLogs,
                        notifications = b.notifications,
                        offlineQueue = b.offlineQueue,
                        superAdminCompanies = adminCompanies,
                        suppliers = oa.suppliers,
                        purchaseOrders = oa.purchaseOrders,
                        trackedItems = oa.trackedItems,
                        stockMovements = oa.stockMovements,
                        stockVerifications = oa.stockVerifications,
                        shiftConfigs = ob.shifts,
                        attendancePolicy = ob.policy,
                        attendancePunches = ob.punches,
                        offlineAttendancePunches = ob.offlinePunches,
                        warehouseStock = resolvedWhStock,
                        cachedOfflineWarehouseStock = b.cachedWarehouseStock,
                        isUsingLocalCacheFallback = usingLocalFallback,
                        cloudSyncError = cloudSyncError
                    )
                )
            }
        }

        val safeSecurityEvents = safeMembers.flatMapLatest { memList ->
            val mem = memList.firstOrNull { it.userId == currentUserId }
            val role = mem?.let { CompanyRole.fromRaw(it.role) }
            val canViewAll = role in setOf(CompanyRole.COMPANY_OWNER, CompanyRole.COMPANY_ADMIN) ||
                (mem == null && company.ownerId == currentUserId) || _isSuperAdmin.value
            ent.observeStaffSecurityEvents(cid, currentUserId, canViewAll).safeListWithStart(emptyList())
        }.onStart { emit(emptyList()) }
        val safeVehicles = ent.observeVehicles(cid, currentUserId).safeListWithStart(emptyList())
        val safeAssignments = ent.observeVehicleAssignments(cid, currentUserId).safeListWithStart(emptyList())
        val safeMaint = ent.observeVehicleMaintenance(cid, currentUserId).safeListWithStart(emptyList())
        val safeVehStock = ent.observeVehicleStock(cid, currentUserId).safeListWithStart(emptyList())
        val safeCustomers = ent.observeCustomers(cid, currentUserId).safeListWithStart(emptyList())
        val safeCachedCustomers = ent.observeCachedCustomersOffline(cid).safeLocalList(emptyList())
        val safeSalesOrders = ent.observeSalesOrders(cid, currentUserId).safeListWithStart(emptyList())
        val safePayments = ent.observePayments(cid, currentUserId).safeListWithStart(emptyList())
        val safeDeliveries = ent.observeDeliveries(cid, currentUserId).safeListWithStart(emptyList())
        val safeOfflineDeliveries = ent.observeOfflineDeliveryUpdates(cid).safeLocalList(emptyList())
        val safeAccounts = ent.observeFinanceAccounts(cid, currentUserId).safeListWithStart(emptyList())
        val safeFinEntries = ent.observeFinancialEntries(cid, currentUserId).safeListWithStart(emptyList())

        val entFleet = combine(safeSecurityEvents, safeVehicles, safeAssignments, safeMaint, safeVehStock) { sec, v, va, vm, vs ->
            EnterpriseFleetData(sec, v, va, vm, vs)
        }
        val entSales = combine(safeCustomers, safeCachedCustomers, safeSalesOrders, safePayments) { c, cc, so, py ->
            EnterpriseSalesData(c, cc, so, py)
        }
        val entFinDel = combine(safeDeliveries, safeOfflineDeliveries, safeAccounts, safeFinEntries) { d, od, fa, fe ->
            EnterpriseFinDelData(d, od, fa, fe)
        }

        return combine(
            combine(coreA, coreB, opsA, opsB) { a, b, oa, ob -> QuadCore(a, b, oa, ob) },
            combine(entFleet, entSales, entFinDel) { f, s, fd -> TripleEnt(f, s, fd) }
        ) { core, entData ->
            val a = core.a
            val b = core.b
            val oa = core.oa
            val ob = core.ob
            val resolvedProducts = a.products.ifEmpty { b.cachedProducts.map { it.toDomainProduct() } }
            val resolvedCustomers = entData.sales.customers.ifEmpty { entData.sales.cachedCustomers.map { it.toDomainCustomer() } }
            val resolvedWhStock = b.warehouseStock.ifEmpty { b.cachedWarehouseStock.map { it.toDomainWarehouseStock() } }
            val usingLocalFallback = isLocalCacheOnly ||
                (a.products.isEmpty() && b.cachedProducts.isNotEmpty()) ||
                (entData.sales.customers.isEmpty() && entData.sales.cachedCustomers.isNotEmpty())
            UiState.Success(
                WorkspaceSnapshot(
                    userProfile = profile,
                    companies = companies,
                    activeCompany = company,
                    members = a.members,
                    categories = a.categories,
                    products = resolvedProducts,
                    cachedOfflineProducts = b.cachedProducts,
                    locations = a.locations,
                    parties = a.parties,
                    transactions = b.transactions,
                    auditLogs = b.auditLogs,
                    notifications = b.notifications,
                    offlineQueue = b.offlineQueue,
                    superAdminCompanies = adminCompanies,
                    suppliers = oa.suppliers,
                    purchaseOrders = oa.purchaseOrders,
                    trackedItems = oa.trackedItems,
                    stockMovements = oa.stockMovements,
                    stockVerifications = oa.stockVerifications,
                    shiftConfigs = ob.shifts,
                    attendancePolicy = ob.policy,
                    attendancePunches = ob.punches,
                    offlineAttendancePunches = ob.offlinePunches,
                    staffSecurityEvents = entData.fleet.securityEvents,
                    vehicles = entData.fleet.vehicles,
                    vehicleAssignments = entData.fleet.assignments,
                    vehicleMaintenance = entData.fleet.maintenance,
                    vehicleStock = entData.fleet.stock,
                    customers = resolvedCustomers,
                    cachedOfflineCustomers = entData.sales.cachedCustomers,
                    salesOrders = entData.sales.salesOrders,
                    payments = entData.sales.payments,
                    deliveries = entData.finDel.deliveries,
                    offlineDeliveryUpdates = entData.finDel.offlineDeliveries,
                    financeAccounts = entData.finDel.accounts,
                    financialEntries = entData.finDel.entries,
                    warehouseStock = resolvedWhStock,
                    cachedOfflineWarehouseStock = b.cachedWarehouseStock,
                    isUsingLocalCacheFallback = usingLocalFallback,
                    cloudSyncError = cloudSyncError
                )
            )
        }
    }

    fun retryWorkspaceSync() {
        StockoraDiagnostics.markStartupBegin("Retrying workspace connection")
        _forceOfflineFallback.value = false
        _retryTrigger.value += 1
        viewModelScope.launch {
            runBackendVerificationAsync()
            val snap = (uiState.value as? UiState.Success)?.data
            val comp = snap?.activeCompany
            if (comp != null && repository.isNetworkConnected()) {
                syncOfflineQueue(comp, snap.deliveries)
            }
        }
    }

    fun continueOffline() {
        StockoraDiagnostics.recordStage(StartupSyncStage.OFFLINE_MODE, "User switched to offline mode")
        _forceOfflineFallback.value = true
    }

    private data class SelectionFlags(
        val overrideId: String?,
        val adminCompanies: List<CompanyDoc>,
        val timedOut: Boolean,
        val forceOffline: Boolean
    )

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
        val cachedProducts: List<CachedProductEntity>,
        val warehouseStock: List<WarehouseStockBalanceDoc>,
        val cachedWarehouseStock: List<CachedWarehouseStockEntity>
    )

    private data class OpsTenantDataA(
        val suppliers: List<SupplierDoc>,
        val purchaseOrders: List<PurchaseOrderDoc>,
        val trackedItems: List<TrackedItemDoc>,
        val stockMovements: List<StockMovementDoc>,
        val stockVerifications: List<StockVerificationDoc>
    )

    private data class OpsTenantDataB(
        val shifts: List<ShiftConfigDoc>,
        val policy: AttendancePolicyDoc?,
        val punches: List<AttendancePunchDoc>,
        val offlinePunches: List<OfflineAttendancePunchEntity>
    )

    private data class EnterpriseFleetData(
        val securityEvents: List<StaffSecurityEventDoc>,
        val vehicles: List<VehicleDoc>,
        val assignments: List<VehicleAssignmentDoc>,
        val maintenance: List<VehicleMaintenanceDoc>,
        val stock: List<VehicleStockBalanceDoc>
    )

    private data class EnterpriseSalesData(
        val customers: List<CustomerDoc>,
        val cachedCustomers: List<CachedCustomerEntity>,
        val salesOrders: List<SalesOrderDoc>,
        val payments: List<PaymentDoc>
    )

    private data class EnterpriseFinDelData(
        val deliveries: List<DeliveryDoc>,
        val offlineDeliveries: List<OfflineDeliveryUpdateEntity>,
        val accounts: List<FinanceAccountDoc>,
        val entries: List<FinancialEntryDoc>
    )

    private data class QuadCore(
        val a: CoreTenantDataA,
        val b: CoreTenantDataB,
        val oa: OpsTenantDataA,
        val ob: OpsTenantDataB
    )

    private data class TripleEnt(
        val fleet: EnterpriseFleetData,
        val sales: EnterpriseSalesData,
        val finDel: EnterpriseFinDelData
    )

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun showBanner(msg: String) {
        _bannerMessage.value = msg
    }

    fun isNetworkOnline(): Boolean = _isOnline.value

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

    fun syncOfflineQueue(company: CompanyDoc, deliveries: List<DeliveryDoc> = emptyList()) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.syncPendingOfflineQueue(company, currentUserDisplayName)
            val attRes = opsRepository?.syncOfflineAttendancePunches(company)?.getOrDefault(0) ?: 0
            val delRes = enterpriseRepository?.syncOfflineDeliveryUpdates(company, deliveries, currentUserDisplayName)?.getOrDefault(0) ?: 0
            _isBusy.value = false
            res.onSuccess { count ->
                val total = count + attRes + delRes
                _bannerMessage.value = if (total > 0) {
                    "Synced $count transaction(s), $attRes punch(es), $delRes delivery update(s)."
                } else {
                    "No pending offline items."
                }
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Sync failed."
            }
        }
    }

    // --- V3 ENTERPRISE ACTIONS ---

    private val _verifiedOperatorMember = MutableStateFlow<CompanyMemberDoc?>(null)
    val verifiedOperatorMember: StateFlow<CompanyMemberDoc?> = _verifiedOperatorMember.asStateFlow()

    fun clearVerifiedOperator() {
        _verifiedOperatorMember.value = null
    }

    fun saveStaffMember(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        existingMembers: List<CompanyMemberDoc>,
        newRawPin: String?,
        forcePinChange: Boolean,
        newRawPassword: String? = null,
        forcePasswordChange: Boolean = false
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveStaffMember(
                company = company,
                member = member,
                existingMembers = existingMembers,
                newRawPin = newRawPin,
                forcePinChangeOnNext = forcePinChange,
                actorName = currentUserDisplayName,
                newRawPassword = newRawPassword,
                forcePasswordChangeOnNext = forcePasswordChange
            )
            _isBusy.value = false
            res.onSuccess { empId -> _bannerMessage.value = "User '${member.displayName}' ($empId) saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save user." }
        }
    }

    fun migrateLegacyEmployeeIds(company: CompanyDoc, existingMembers: List<CompanyMemberDoc>) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.migrateLegacyEmployeeIds(company, existingMembers, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { count ->
                _bannerMessage.value = if (count > 0) "Assigned globally unique Employee IDs to $count user(s)." else "All accounts already have unique Employee IDs."
            }.onFailure { _bannerMessage.value = it.localizedMessage ?: "Migration failed." }
        }
    }

    fun toggleMemberActiveStatus(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        makeActive: Boolean,
        existingMembers: List<CompanyMemberDoc> = emptyList()
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            val res = ent.toggleMemberActiveStatus(
                company = company,
                member = member,
                makeActive = makeActive,
                actorName = currentUserDisplayName,
                existingMembers = existingMembers
            )
            res.onSuccess {
                _bannerMessage.value = "${member.displayName} is now ${if (makeActive) "ACTIVE" else "INACTIVE"}."
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to update account status."
            }
        }
    }

    fun setOrResetMemberPassword(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        newRawPassword: String,
        forcePasswordChange: Boolean
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.setOrResetMemberPassword(
                company = company,
                member = member,
                newRawPassword = newRawPassword,
                forcePasswordChangeOnNext = forcePasswordChange,
                actorName = currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Password updated securely for ${member.displayName}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update password." }
        }
    }

    fun changeOwnPassword(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        currentPassword: String?,
        newPassword: String
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.changeOwnPassword(
                company = company,
                member = member,
                currentPassword = currentPassword,
                newPassword = newPassword,
                actorName = currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Password updated securely." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update password." }
        }
    }

    fun softDeleteMember(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        existingMembers: List<CompanyMemberDoc>
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.softDeleteMember(
                company = company,
                member = member,
                existingMembers = existingMembers,
                actorName = currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess {
                _bannerMessage.value = "User '${member.displayName}' removed. Historical records preserved."
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Failed to delete user."
            }
        }
    }

    fun verifyStaffPinSession(
        company: CompanyDoc,
        targetMember: CompanyMemberDoc,
        rawPin: String,
        onResult: (PinAttemptEvaluation) -> Unit
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.verifyStaffPinInSession(company, targetMember, rawPin, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { eval ->
                if (eval.allowed && eval.pinMatched) {
                    _verifiedOperatorMember.value = targetMember
                }
                _bannerMessage.value = eval.message
                onResult(eval)
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "PIN verification error."
            }
        }
    }

    fun changeOwnPin(company: CompanyDoc, member: CompanyMemberDoc, currentPin: String?, newPin: String) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.changeOwnPin(company, member, currentPin, newPin, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "PIN updated securely." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update PIN." }
        }
    }

    fun unlockOrRevokeStaffSession(company: CompanyDoc, member: CompanyMemberDoc, unlockPin: Boolean, revokeSession: Boolean) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            val res = ent.unlockOrRevokeStaffSession(company, member, unlockPin, revokeSession, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = if (revokeSession) "Session revoked for ${member.displayName}." else "Unlocked ${member.displayName}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Security update failed." }
        }
    }

    fun saveVehicle(company: CompanyDoc, vehicle: VehicleDoc, existingVehicles: List<VehicleDoc>) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveVehicle(company, vehicle, existingVehicles, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Vehicle '${vehicle.registrationNumber}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save vehicle." }
        }
    }

    fun assignStaffToVehicle(
        company: CompanyDoc,
        vehicle: VehicleDoc,
        staff: CompanyMemberDoc,
        assignmentRole: String,
        shift: ShiftConfigDoc?,
        notes: String?,
        existingAssignments: List<VehicleAssignmentDoc>,
        replaceExistingPrimary: Boolean
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.assignStaffToVehicle(
                company, vehicle, staff, assignmentRole, shift, notes,
                existingAssignments, replaceExistingPrimary, currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Assigned ${staff.displayName} to ${vehicle.registrationNumber}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Assignment blocked." }
        }
    }

    fun recordVehicleMaintenance(
        company: CompanyDoc,
        vehicle: VehicleDoc,
        maintenance: VehicleMaintenanceDoc,
        alsoCreateExpense: Boolean,
        account: FinanceAccountDoc?
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.recordVehicleMaintenance(company, vehicle, maintenance, alsoCreateExpense, account, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Maintenance recorded for ${vehicle.registrationNumber}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Maintenance logging failed." }
        }
    }

    fun transferVehicleStock(
        company: CompanyDoc,
        direction: VehicleTransferDirection,
        product: ProductDoc,
        quantity: Long,
        sourceVehicle: VehicleDoc?,
        targetVehicle: VehicleDoc?,
        warehouseId: String?,
        notes: String?
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.transferVehicleStock(company, direction, product, quantity, sourceVehicle, targetVehicle, warehouseId, notes, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Transferred $quantity ${product.sku} successfully." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Stock transfer blocked." }
        }
    }

    fun executeSmartLocationTransfer(
        company: CompanyDoc,
        direction: LocationTransferDirection,
        sourceId: String,
        sourceName: String,
        destinationId: String,
        destinationName: String,
        lines: List<MultiProductTransferLine>,
        productsById: Map<String, ProductDoc>,
        warehouseStock: List<WarehouseStockBalanceDoc>,
        vehicleStock: List<VehicleStockBalanceDoc>,
        notes: String?,
        onDone: () -> Unit = {}
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.executeSmartLocationTransfer(
                company = company,
                direction = direction,
                sourceId = sourceId,
                sourceName = sourceName,
                destinationId = destinationId,
                destinationName = destinationName,
                lines = lines,
                productsById = productsById,
                warehouseStock = warehouseStock,
                vehicleStock = vehicleStock,
                notes = notes,
                actorName = currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess { id ->
                _bannerMessage.value = if (id.startsWith("QUEUED_OFFLINE:")) {
                    "Transfer queued offline & encrypted. Will sync automatically when online."
                } else {
                    "Smart transfer completed ($sourceName -> $destinationName)."
                }
                onDone()
            }.onFailure {
                _bannerMessage.value = it.localizedMessage ?: "Smart transfer failed."
            }
        }
    }

    fun saveCustomer(company: CompanyDoc, customer: CustomerDoc, existingCustomers: List<CustomerDoc>) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveCustomer(company, customer, existingCustomers, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Customer '${customer.name}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save customer." }
        }
    }

    fun saveOrFinalizeSalesOrder(company: CompanyDoc, order: SalesOrderDoc, existingOrders: List<SalesOrderDoc>) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveOrFinalizeSalesOrder(company, order, existingOrders, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "${SalesDocType.fromRaw(order.docType).label} '${order.docNumber.ifBlank { "saved" }}' completed." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Sales operation failed." }
        }
    }

    fun recordCustomerPayment(company: CompanyDoc, payment: PaymentDoc) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.recordCustomerPayment(company, payment, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "${PaymentEntryKind.fromRaw(payment.entryKind).label} recorded." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Payment failed." }
        }
    }

    fun saveDelivery(company: CompanyDoc, delivery: DeliveryDoc, existingDeliveries: List<DeliveryDoc>) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveDelivery(company, delivery, existingDeliveries, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Delivery '${delivery.deliveryNumber.ifBlank { "dispatch" }}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save delivery." }
        }
    }

    fun updateDeliveryProgressAndPod(
        company: CompanyDoc,
        delivery: DeliveryDoc,
        targetStatus: DeliveryStatus,
        updatedItems: List<DeliveryLineItem>,
        qrValidated: Boolean = false,
        failedReason: String? = null,
        podSignatureRef: String? = null,
        podPhotoRef: String? = null,
        podLat: Double? = null,
        podLng: Double? = null,
        podConsentRecorded: Boolean = false,
        podNotes: String? = null
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.updateDeliveryProgressAndPod(
                company, delivery, targetStatus, updatedItems, qrValidated, failedReason,
                podSignatureRef, podPhotoRef, podLat, podLng, podConsentRecorded, podNotes, currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess { code ->
                _bannerMessage.value = if (code.startsWith("QUEUED_OFFLINE:")) {
                    "Offline delivery update queued. Will sync when online."
                } else {
                    "Delivery ${delivery.deliveryNumber} -> ${targetStatus.label}."
                }
            }.onFailure { _bannerMessage.value = it.localizedMessage ?: "Delivery update failed." }
        }
    }

    fun recordDeliveryEmptyReturn(company: CompanyDoc, delivery: DeliveryDoc, emptyQuantitiesByProductId: Map<String, Long>) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.recordDeliveryEmptyReturn(company, delivery, emptyQuantitiesByProductId, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Empty returns posted separately to vehicle stock ledger." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Empty return recording failed." }
        }
    }

    fun saveFinanceAccount(company: CompanyDoc, account: FinanceAccountDoc) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveFinanceAccount(company, account, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Account '${account.accountName}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Account save failed." }
        }
    }

    fun recordFinancialEntry(company: CompanyDoc, entry: FinancialEntryDoc) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.recordFinancialEntry(company, entry, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "${FinanceEntryType.fromRaw(entry.entryType).label} posted." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Entry failed." }
        }
    }

    fun approveOrRejectFinancialEntry(company: CompanyDoc, entry: FinancialEntryDoc, approve: Boolean) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.approveOrRejectFinancialEntry(company, entry, approve, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = if (approve) "Entry approved." else "Entry rejected." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Approval action failed." }
        }
    }

    fun reverseFinancialEntry(company: CompanyDoc, original: FinancialEntryDoc, reason: String) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.reverseFinancialEntry(company, original, reason, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Reversal entry posted cleanly." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Reversal failed." }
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

    // --- V2 OPERATIONS ACTIONS ---

    fun saveSupplier(company: CompanyDoc, supplier: SupplierDoc, existing: List<SupplierDoc>) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.saveSupplier(company, supplier, existing, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Supplier '${supplier.companyName}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save supplier." }
        }
    }

    fun recordSupplierPayment(company: CompanyDoc, supplierId: String, purchaseOrderId: String?, amount: Double, notes: String?) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.recordSupplierPayment(company, supplierId, purchaseOrderId, amount, notes, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Supplier payment recorded." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Payment failed." }
        }
    }

    fun saveOrReceivePurchaseOrder(
        company: CompanyDoc,
        po: PurchaseOrderDoc,
        existing: List<PurchaseOrderDoc>,
        allowNegativeOverride: Boolean = false,
        negativeOverrideReason: String? = null
    ) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.saveOrReceivePurchaseOrder(company, po, existing, allowNegativeOverride, negativeOverrideReason, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Purchase ${po.poNumber} saved (${PurchaseStatus.fromRaw(po.status).label})." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Purchase operation failed." }
        }
    }

    fun registerTrackedItem(company: CompanyDoc, item: TrackedItemDoc, existing: List<TrackedItemDoc>) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.registerTrackedItem(company, item, existing, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Tracked item QR '${item.activeQrCode}' registered." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to register QR item." }
        }
    }

    fun transitionTrackedItemStatus(
        company: CompanyDoc,
        item: TrackedItemDoc,
        newStatus: TrackedItemStatus,
        targetLocationId: String? = null,
        targetLocationName: String? = null,
        vehicleId: String? = null,
        notes: String? = null
    ) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            val res = ops.transitionTrackedItemStatus(company, item, newStatus, targetLocationId, targetLocationName, vehicleId, notes, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "${item.itemId} updated to ${newStatus.label}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Status update failed." }
        }
    }

    fun replaceTrackedItemQr(company: CompanyDoc, item: TrackedItemDoc, newQr: String, reason: String, existing: List<TrackedItemDoc>) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.replaceTrackedItemQr(company, item, newQr, reason, existing, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "QR replaced safely. Old QR retired." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "QR replacement failed." }
        }
    }

    fun recordSmartScanStockMovement(
        company: CompanyDoc,
        product: ProductDoc,
        movementType: StockMovementType,
        qtyDelta: Long,
        fromLocationId: String? = null,
        toLocationId: String? = null,
        trackedItem: TrackedItemDoc? = null,
        allowNegativeOverride: Boolean = false,
        negativeOverrideReason: String? = null,
        notes: String? = null
    ) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val key = "scan_${product.id}_${System.currentTimeMillis()}"
            val res = ops.recordSmartStockScanMovement(
                company, product, movementType, qtyDelta, fromLocationId, toLocationId,
                trackedItem, allowNegativeOverride, negativeOverrideReason, key, notes, currentUserDisplayName
            )
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Stock ledger updated for ${product.sku}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Stock update blocked." }
        }
    }

    fun submitStockVerification(company: CompanyDoc, product: ProductDoc, countedStock: Long, locationId: String?, locationName: String?, reason: String?) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.submitStockVerification(company, product, countedStock, locationId, locationName, reason, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Cycle count submitted for Admin approval." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Cycle count failed." }
        }
    }

    fun approveOrRejectStockVerification(company: CompanyDoc, verification: StockVerificationDoc, approve: Boolean) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.approveOrRejectStockVerification(company, verification, approve, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = if (approve) "Cycle count approved & stock adjusted." else "Cycle count rejected." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Approval action failed." }
        }
    }

    fun setMemberPin(company: CompanyDoc, member: CompanyMemberDoc, rawPin: String, shiftId: String?, assignedModules: List<String>) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            val res = ops.setMemberPin(company, member, rawPin, shiftId, assignedModules, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Secured Attendance PIN & shift saved for ${member.displayName}." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to update member PIN." }
        }
    }

    fun saveShiftConfig(company: CompanyDoc, shift: ShiftConfigDoc) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            val res = ops.saveShiftConfig(company, shift, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Shift '${shift.name}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save shift." }
        }
    }

    fun saveAttendancePolicy(company: CompanyDoc, policy: AttendancePolicyDoc) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            val res = ops.saveAttendancePolicy(company, policy, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Attendance geofence & retention policy updated." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save policy." }
        }
    }

    fun submitDutyPunch(company: CompanyDoc, punch: AttendancePunchDoc) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ops.submitDutyPunch(company, punch, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { code ->
                _bannerMessage.value = if (code.startsWith("QUEUED_OFFLINE:")) {
                    "Offline Duty Punch saved (PENDING_VERIFICATION). Will sync when online."
                } else {
                    "${PunchType.fromRaw(punch.punchType).label} verified and recorded."
                }
            }.onFailure { _bannerMessage.value = it.localizedMessage ?: "Duty punch failed." }
        }
    }

    fun correctAttendancePunch(company: CompanyDoc, punch: AttendancePunchDoc, newEpochMs: Long, newPunchType: PunchType, reason: String) {
        val ops = opsRepository ?: return
        viewModelScope.launch {
            val res = ops.correctAttendancePunch(company, punch, newEpochMs, newPunchType, reason, currentUserDisplayName)
            res.onSuccess { _bannerMessage.value = "Attendance punch corrected & audited." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Correction failed." }
        }
    }

    private companion object {
        const val TAG = "StockoraVM"
    }
}
