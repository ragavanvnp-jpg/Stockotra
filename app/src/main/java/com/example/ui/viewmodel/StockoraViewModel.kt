package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.CachedCustomerEntity
import com.example.data.local.CachedProductEntity
import com.example.data.local.CachedWarehouseStockEntity
import com.example.data.local.OfflineAttendancePunchEntity
import com.example.data.local.OfflineDeliveryUpdateEntity
import com.example.data.local.OfflineQueueEntity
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
    val cachedOfflineWarehouseStock: List<CachedWarehouseStockEntity> = emptyList()
) {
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

    val isCompanyAdmin: Boolean
        get() = activeRole == CompanyRole.COMPANY_ADMIN ||
            (activeMember == null && activeCompany?.ownerId == userProfile?.userId)

    val canManagePurchasesAndSuppliers: Boolean
        get() = !isViewOnlyOwner && (isCompanyAdmin || hasPermission(Permission.CREATE) || hasPermission(Permission.EDIT))

    val canManageAttendanceAndShifts: Boolean
        get() = isCompanyAdmin

    val canReplaceItemQr: Boolean
        get() = isCompanyAdmin

    val canManageCycleCounts: Boolean
        get() = isCompanyAdmin

    val canManageStaffMaster: Boolean
        get() = isCompanyAdmin || (!isViewOnlyOwner && hasPermission(Permission.MANAGE_USERS))

    val canManageVehicles: Boolean
        get() = isCompanyAdmin

    val canManageSalesAndCustomers: Boolean
        get() = !isViewOnlyOwner && (isCompanyAdmin || hasPermission(Permission.CREATE) || hasPermission(Permission.EDIT))

    val canOperateDeliveries: Boolean
        get() = !isViewOnlyOwner && (isCompanyAdmin || hasPermission(Permission.CREATE) || hasPermission(Permission.EDIT))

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
            if (role == CompanyRole.COMPANY_ADMIN) return Permission.entries.toSet()
            return member.permissions.mapNotNull { raw ->
                Permission.entries.firstOrNull { it.name == raw }
            }.toSet()
        }

    fun hasPermission(permission: Permission): Boolean = permission in effectivePermissions

    fun isModuleEnabled(module: SaasModule): Boolean {
        val comp = activeCompany ?: return true
        val companyEnabled = module.name in comp.enabledModules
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
        get() = offlineQueue.count { it.syncState == "PENDING" || it.syncState == "FAILED" || it.syncState == "CONFLICT" } +
            offlineAttendancePunches.count { it.syncState == "PENDING_VERIFICATION" || it.syncState == "FAILED" } +
            offlineDeliveryUpdates.count { it.syncState == "PENDING" || it.syncState == "FAILED" }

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

@OptIn(ExperimentalCoroutinesApi::class)
class StockoraViewModel(
    private val repository: StockoraRepository,
    val currentUserId: String,
    val currentUserEmail: String?,
    val currentUserDisplayName: String,
    private val opsRepository: StockoraOperationsRepository? = null,
    private val enterpriseRepository: StockoraEnterpriseRepository? = null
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
        val safeWarehouseStock = repository.observeWarehouseStock(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeCachedWhStock = repository.observeCachedWarehouseStockOffline(cid)

        val coreA = combine(safeMembers, safeCategories, safeProducts, safeLocations, safeParties) { m, c, p, l, pt ->
            CoreTenantDataA(m, c, p, l, pt)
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
                        superAdminCompanies = adminCompanies,
                        warehouseStock = b.warehouseStock,
                        cachedOfflineWarehouseStock = b.cachedWarehouseStock
                    )
                )
            }
        }

        val safeSuppliers = ops.observeSuppliers(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safePurchases = ops.observePurchaseOrders(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeTrackedItems = ops.observeTrackedItems(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeMovements = ops.observeStockMovements(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeVerifications = ops.observeStockVerifications(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safeShifts = ops.observeShiftConfigs(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(emptyList())
        }
        val safePolicy = ops.observeAttendancePolicy(cid, currentUserId).catch {
            if (it is CancellationException) throw it
            emit(null)
        }
        val safeOfflineAttendance = ops.observeOfflineAttendance(cid)

        val safePunches = safeMembers.flatMapLatest { memList ->
            val mem = memList.firstOrNull { it.userId == currentUserId }
            val role = mem?.let { CompanyRole.fromRaw(it.role) }
            val canViewAll = role in setOf(
                CompanyRole.COMPANY_OWNER,
                CompanyRole.COMPANY_ADMIN,
                CompanyRole.MANAGER,
                CompanyRole.SUPERVISOR
            ) || (mem == null && company.ownerId == currentUserId) || _isSuperAdmin.value
            ops.observeAttendancePunches(cid, currentUserId, canViewAll).catch {
                if (it is CancellationException) throw it
                emit(emptyList())
            }
        }

        val opsA = combine(safeSuppliers, safePurchases, safeTrackedItems, safeMovements, safeVerifications) { s, po, ti, mv, sv ->
            OpsTenantDataA(s, po, ti, mv, sv)
        }
        val opsB = combine(safeShifts, safePolicy, safePunches, safeOfflineAttendance) { sh, pol, pu, offP ->
            OpsTenantDataB(sh, pol, pu, offP)
        }

        val ent = enterpriseRepository
        if (ent == null) {
            return combine(coreA, coreB, opsA, opsB) { a, b, oa, ob ->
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
                        warehouseStock = b.warehouseStock,
                        cachedOfflineWarehouseStock = b.cachedWarehouseStock
                    )
                )
            }
        }

        val safeSecurityEvents = safeMembers.flatMapLatest { memList ->
            val mem = memList.firstOrNull { it.userId == currentUserId }
            val role = mem?.let { CompanyRole.fromRaw(it.role) }
            val canViewAll = role in setOf(CompanyRole.COMPANY_OWNER, CompanyRole.COMPANY_ADMIN) ||
                (mem == null && company.ownerId == currentUserId) || _isSuperAdmin.value
            ent.observeStaffSecurityEvents(cid, currentUserId, canViewAll)
        }
        val safeVehicles = ent.observeVehicles(cid, currentUserId)
        val safeAssignments = ent.observeVehicleAssignments(cid, currentUserId)
        val safeMaint = ent.observeVehicleMaintenance(cid, currentUserId)
        val safeVehStock = ent.observeVehicleStock(cid, currentUserId)
        val safeCustomers = ent.observeCustomers(cid, currentUserId)
        val safeCachedCustomers = ent.observeCachedCustomersOffline(cid)
        val safeSalesOrders = ent.observeSalesOrders(cid, currentUserId)
        val safePayments = ent.observePayments(cid, currentUserId)
        val safeDeliveries = ent.observeDeliveries(cid, currentUserId)
        val safeOfflineDeliveries = ent.observeOfflineDeliveryUpdates(cid)
        val safeAccounts = ent.observeFinanceAccounts(cid, currentUserId)
        val safeFinEntries = ent.observeFinancialEntries(cid, currentUserId)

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
                    customers = entData.sales.customers,
                    cachedOfflineCustomers = entData.sales.cachedCustomers,
                    salesOrders = entData.sales.salesOrders,
                    payments = entData.sales.payments,
                    deliveries = entData.finDel.deliveries,
                    offlineDeliveryUpdates = entData.finDel.offlineDeliveries,
                    financeAccounts = entData.finDel.accounts,
                    financialEntries = entData.finDel.entries,
                    warehouseStock = b.warehouseStock,
                    cachedOfflineWarehouseStock = b.cachedWarehouseStock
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
        forcePinChange: Boolean
    ) {
        val ent = enterpriseRepository ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = ent.saveStaffMember(company, member, existingMembers, newRawPin, forcePinChange, currentUserDisplayName)
            _isBusy.value = false
            res.onSuccess { _bannerMessage.value = "Staff '${member.displayName}' saved." }
                .onFailure { _bannerMessage.value = it.localizedMessage ?: "Failed to save staff member." }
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
