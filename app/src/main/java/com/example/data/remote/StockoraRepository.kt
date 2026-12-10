package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.R
import com.example.core.security.LocalCipherHelper
import com.example.core.sync.DeviceIdentityHelper
import com.example.data.local.CachedProductEntity
import com.example.data.local.CachedWarehouseStockEntity
import com.example.data.local.OfflineQueueEntity
import com.example.data.local.StockoraDao
import com.example.data.local.StockoraDatabase
import com.example.domain.model.*
import org.json.JSONObject
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.UUID

open class StockoraRepository(
    private val db: FirebaseFirestore,
    private val dao: StockoraDao,
    private val appContext: Context,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        dao = StockoraDatabase.getInstance(context.applicationContext).stockoraDao(),
        appContext = context.applicationContext
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing STOCKORA.")
    }

    open fun isNetworkConnected(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    open fun observeConnectivity(): Flow<Boolean> =
        com.example.core.sync.StockoraSyncCoordinator.observeConnectivity(appContext)

    // --- BACKEND TOKEN & SUPER ADMIN VERIFICATION ---

    open suspend fun verifyBackendSessionAndCheckAdmin(userId: String): Boolean {
        val currentUser = auth.currentUser ?: return false
        if (currentUser.uid != userId) return false
        if (!isNetworkConnected()) return false
        return try {
            kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                val tokenResult = currentUser.getIdToken(false).await()
                if (tokenResult.token.isNullOrBlank()) return@withTimeoutOrNull false
                val hasAdminClaim = tokenResult.claims["superAdmin"] == true
                if (hasAdminClaim) return@withTimeoutOrNull true
                val adminSnap = db.collection("admins").document(userId).get().await()
                adminSnap.exists()
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    // --- USER PROFILE & PREFERENCES ---

    open fun observeUserProfile(userId: String): Flow<UserProfileDoc?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Refusing cross-user profile read." }
        val docRef = db.collection("userProfiles").document(uid)
        emitAll(
            docRef.snapshots()
                .map { it.toObject(UserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error ->
                    logAndRethrowIfNeeded(error, OperationType.GET, docRef.path, uid)
                }
        )
    }

    open suspend fun ensureUserProfile(
        displayName: String,
        email: String?,
        languageCode: String = "en"
    ): Result<UserProfileDoc> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "userProfiles/$uid"
        if (!isNetworkConnected()) {
            return Result.success(
                UserProfileDoc(
                    id = uid,
                    userId = uid,
                    displayName = displayName.ifBlank { "Business User" },
                    email = email,
                    languageCode = languageCode,
                    themeMode = ThemeMode.LIGHT.name,
                    dashboardWidgets = DashboardWidgetType.defaultOrder()
                )
            )
        }
        return try {
            kotlinx.coroutines.withTimeout(8_000L) {
                val docRef = db.collection("userProfiles").document(uid)
                val snap = docRef.get().await()
                if (snap.exists()) {
                    val existing = snap.toObject(UserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    Result.success(existing ?: UserProfileDoc(id = uid, userId = uid, displayName = displayName, email = email))
                } else {
                    val profile = UserProfileDoc(
                        id = uid,
                        userId = uid,
                        displayName = displayName.ifBlank { "Business User" },
                        email = email,
                        languageCode = languageCode,
                        themeMode = ThemeMode.LIGHT.name,
                        dashboardWidgets = DashboardWidgetType.defaultOrder()
                    )
                    docRef.set(profile.toCreateMap()).await()
                    Result.success(profile)
                }
            }
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            com.example.core.diagnostics.StockoraDiagnostics.recordError("ensureUserProfile", "Timed out after 8s", t)
            Result.failure(t)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserPreferences(
        activeCompanyId: String? = null,
        languageCode: String? = null,
        themeMode: ThemeMode? = null,
        dashboardWidgets: List<String>? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "userProfiles/$uid"
        return try {
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            activeCompanyId?.let { updates["activeCompanyId"] = it.take(128) }
            languageCode?.let { updates["languageCode"] = AppLanguage.fromCode(it).code }
            themeMode?.let { updates["themeMode"] = it.name }
            dashboardWidgets?.let { updates["dashboardWidgets"] = it.take(20) }
            db.collection("userProfiles").document(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- MULTI-COMPANY WORKSPACES ---

    open fun observeCompaniesForUser(userId: String): Flow<List<CompanyDoc>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "User ID mismatch." }
        val path = "companies"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(CompanyDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.seconds ?: 0L }
                }
                .catch { error ->
                    logAndRethrowIfNeeded(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeAllCompaniesForSuperAdmin(): Flow<List<CompanyDoc>> = flow {
        val uid = requireUserId()
        val path = "companies"
        emitAll(
            db.collection(path)
                .snapshots()
                .map { snap ->
                    snap.toObjects(CompanyDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    logAndRethrowIfNeeded(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun createCompanyWorkspace(
        name: String,
        industry: IndustryType,
        currencyCode: String,
        taxRatePercent: Double,
        languageCode: String,
        tagline: String?,
        vatNumber: String?,
        primaryColorHex: String = "#2563EB",
        enabledModules: List<String> = SaasModule.defaultFor(industry),
        ownerDisplayName: String,
        ownerEmail: String?
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val companyId = "cmp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val path = "companies/$companyId"
        return try {
            require(name.trim().length >= 2) { "Company name must be at least 2 characters." }

            val userSnap = db.collection("userProfiles").document(uid).get().await()
            val profile = userSnap.toObject(UserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            val ownedCompaniesSnap = db.collection("companies")
                .whereEqualTo("ownerId", uid)
                .limit(1)
                .get()
                .await()
            val ownedDocs = ownedCompaniesSnap.toObjects(CompanyDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            val isTrialEligible = com.example.domain.logic.SubscriptionPricingCalculator.isEligibleForFreeTrial(
                userProfile = profile,
                existingOwnedCompanies = ownedDocs
            )

            val now = System.currentTimeMillis()
            val trialPlan = UaeSubscriptionPlan.FREE_TRIAL
            val trialExpiry = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryEpochMs(trialPlan, now)
            val mergedModules = com.example.domain.logic.SubscriptionPricingCalculator.ensureCoreModulesEnabled(enabledModules)

            val company = CompanyDoc(
                id = companyId,
                name = name.trim(),
                industryType = industry.name,
                ownerId = uid,
                memberUids = listOf(uid),
                status = if (isTrialEligible) TenantStatus.TRIAL.name else TenantStatus.EXPIRED.name,
                subscriptionPlan = if (isTrialEligible) SubscriptionPlan.FREE_TRIAL.name else SubscriptionPlan.ENTERPRISE.name,
                currencyCode = currencyCode.ifBlank { "AED" },
                taxRatePercent = taxRatePercent.coerceIn(0.0, 100.0),
                vatNumber = vatNumber,
                languageCode = languageCode,
                primaryColorHex = primaryColorHex,
                tagline = tagline,
                enabledModules = mergedModules,
                subscriptionExpiresAtEpochMs = if (isTrialEligible) trialExpiry else null,
                billingCycle = if (isTrialEligible) trialPlan.billingCycleCode else UaeSubscriptionPlan.MONTHLY.billingCycleCode,
                lifetimeAccess = false
            )
            // 1. Create tenant company document first
            db.collection("companies").document(companyId).set(company.toCreateMap()).await()

            // 2. Create Company Admin RBAC membership doc for workspace creator (preserves ownerId)
            val ownerMember = CompanyMemberDoc(
                id = uid,
                companyId = companyId,
                userId = uid,
                email = ownerEmail,
                displayName = ownerDisplayName.ifBlank { "Admin" },
                role = CompanyRole.COMPANY_ADMIN.name,
                permissions = Permission.defaultsFor(CompanyRole.COMPANY_ADMIN),
                employeeId = com.example.domain.logic.PinSecurity.generateGlobalEmployeeId(companyId),
                active = true,
                memberUids = listOf(uid)
            )
            db.collection("companies").document(companyId)
                .collection("members").document(uid)
                .set(ownerMember.toCreateMap()).await()

            // 3. Seed default Headquarters Branch and Main Warehouse
            val hqBranch = LocationDoc(
                companyId = companyId,
                code = "HQ-01",
                name = "Headquarters Branch",
                locationType = LocationType.BRANCH.name,
                managerName = ownerDisplayName.ifBlank { "Owner" },
                active = true,
                memberUids = listOf(uid)
            )
            val mainWarehouse = LocationDoc(
                companyId = companyId,
                code = "WH-01",
                name = "Central Warehouse",
                locationType = LocationType.WAREHOUSE.name,
                managerName = ownerDisplayName.ifBlank { "Owner" },
                active = true,
                memberUids = listOf(uid)
            )
            db.collection("companies").document(companyId).collection("locations").document("loc_hq").set(hqBranch.toCreateMap()).await()
            db.collection("companies").document(companyId).collection("locations").document("loc_wh").set(mainWarehouse.toCreateMap()).await()

            // 4. Seed initial category matching industry
            val defaultCat = CategoryDoc(
                companyId = companyId,
                name = if (industry == IndustryType.GAS_DELIVERY) "Cylinders & Refills" else "General Merchandise",
                description = "Primary product group for ${industry.label}",
                colorHex = "#2563EB",
                memberUids = listOf(uid)
            )
            db.collection("companies").document(companyId).collection("categories").document("cat_default").set(defaultCat.toCreateMap()).await()

            // 5. Record 30-Day Free Trial subscription & zero-AED invoice for eligible new customers
            if (isTrialEligible) {
                val invoiceNumber = "INV-TRIAL-${companyId.takeLast(6).uppercase()}"
                val trialSub = SubscriptionDoc(
                    id = "current",
                    companyId = companyId,
                    planCode = SubscriptionPlan.FREE_TRIAL.name,
                    billingCycle = trialPlan.billingCycleCode,
                    status = TenantStatus.TRIAL.name,
                    startEpochMs = now,
                    expiryEpochMs = trialExpiry,
                    gracePeriodDays = 7,
                    autoRenew = false,
                    lifetimeAccess = false,
                    oneTimePayment = true,
                    priceAmount = 0.0,
                    currencyCode = "AED",
                    paymentProvider = "STOCKORA_TRIAL",
                    verificationStatus = "TRIAL",
                    paymentReference = invoiceNumber,
                    invoiceNumber = invoiceNumber,
                    includedFeatures = UaeSubscriptionPlan.coreIncludedFeatures,
                    maxUsers = SubscriptionPlan.FREE_TRIAL.maxUsers,
                    maxBranches = SubscriptionPlan.FREE_TRIAL.maxBranches,
                    maxDevices = SubscriptionPlan.FREE_TRIAL.maxDevices,
                    maxStorageMb = SubscriptionPlan.FREE_TRIAL.maxStorageMb,
                    memberUids = listOf(uid)
                )
                db.collection("companies").document(companyId)
                    .collection("subscriptions").document("current")
                    .set(trialSub.toCreateMap()).await()

                val trialInvoice = SubscriptionInvoiceDoc(
                    id = "inv_trial_30d",
                    companyId = companyId,
                    companyName = company.name,
                    invoiceNumber = invoiceNumber,
                    planCode = SubscriptionPlan.FREE_TRIAL.name,
                    billingCycle = trialPlan.billingCycleCode,
                    planTitle = "STOCKORA UAE 30-Day Free Trial",
                    subtotalAed = 0.0,
                    vatRatePercent = 5.0,
                    vatAmountAed = 0.0,
                    totalAed = 0.0,
                    currencyCode = "AED",
                    paymentType = "TRIAL_30D",
                    verificationStatus = "TRIAL",
                    paymentProvider = "STOCKORA_TRIAL",
                    paymentReference = invoiceNumber,
                    issuedAtEpochMs = now,
                    periodStartEpochMs = now,
                    periodExpiryEpochMs = trialExpiry,
                    lifetimeAccess = false,
                    includedFeatures = UaeSubscriptionPlan.coreIncludedFeatures,
                    memberUids = listOf(uid)
                )
                db.collection("companies").document(companyId)
                    .collection("subscriptionInvoices").document("inv_trial_30d")
                    .set(trialInvoice.toCreateMap()).await()
            }

            // 6. Log creation in immutable audit trail
            appendAuditLog(
                companyId = companyId,
                memberUids = listOf(uid),
                actorName = ownerDisplayName,
                action = "WORKSPACE_CREATED",
                entityType = "Company",
                entityId = companyId,
                summary = if (isTrialEligible) {
                    "Initialized workspace '${company.name}' on 30-Day Free Trial (all 6 core features)"
                } else {
                    "Initialized workspace '${company.name}' (subscription activation required)"
                }
            )

            // 7. Set activeCompanyId & single-use trial flag in user profile
            val profileUpdates = mutableMapOf<String, Any>(
                "activeCompanyId" to companyId,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (isTrialEligible) {
                profileUpdates["freeTrialUsed"] = true
                profileUpdates["freeTrialCompanyId"] = companyId
                profileUpdates["freeTrialUsedAtEpochMs"] = now
            }
            db.collection("userProfiles").document(uid).update(profileUpdates).await()
            Result.success(companyId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateCompanyCustomization(
        company: CompanyDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}"
        return try {
            require(company.name.trim().length >= 2) { "Company name must be at least 2 characters." }
            val updates = mutableMapOf<String, Any>(
                "name" to company.name.trim().take(100),
                "industryType" to IndustryType.fromRaw(company.industryType).name,
                "currencyCode" to company.currencyCode.take(6).uppercase(),
                "taxRatePercent" to company.taxRatePercent.coerceIn(0.0, 100.0),
                "languageCode" to AppLanguage.fromCode(company.languageCode).code,
                "enabledModules" to company.enabledModules.take(30),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            company.vatNumber?.takeIf { it.isNotBlank() }?.let { updates["vatNumber"] = it.take(40) }
            company.dateFormat?.takeIf { it.isNotBlank() }?.let { updates["dateFormat"] = it.take(24) }
            company.primaryColorHex?.takeIf { it.isNotBlank() }?.let { updates["primaryColorHex"] = it.take(16) }
            company.tagline?.takeIf { it.isNotBlank() }?.let { updates["tagline"] = it.take(140) }
            updates["companyAddress"] = company.companyAddress?.takeIf { it.isNotBlank() }?.take(240) ?: FieldValue.delete()
            updates["companyPhone"] = company.companyPhone?.takeIf { it.isNotBlank() }?.take(40) ?: FieldValue.delete()
            updates["invoiceHeaderNote"] = company.invoiceHeaderNote?.takeIf { it.isNotBlank() }?.take(200) ?: FieldValue.delete()
            updates["invoiceFooterNote"] = company.invoiceFooterNote?.takeIf { it.isNotBlank() }?.take(200) ?: FieldValue.delete()

            db.collection("companies").document(company.id).update(updates).await()
            appendAuditLog(
                companyId = company.id,
                memberUids = company.memberUids.ifEmpty { listOf(uid) },
                actorName = actorName,
                action = "CUSTOMIZATION_UPDATED",
                entityType = "Company",
                entityId = company.id,
                summary = "Updated workspace settings (${company.currencyCode}, ${company.taxRatePercent}% tax, ${company.enabledModules.size} modules)"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateTenantAdminStatus(
        companyId: String,
        status: TenantStatus,
        plan: SubscriptionPlan
    ): Result<Unit> {
        val path = "companies/$companyId"
        return try {
            requireUserId()
            db.collection("companies").document(companyId).update(
                mapOf(
                    "status" to status.name,
                    "subscriptionPlan" to plan.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- TENANT-SCOPED REALTIME STREAMS ---

    private inline fun <reified T> observeTenantCollection(
        companyId: String,
        subcollection: String,
        userId: String
    ): Flow<List<T>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Session user mismatch." }
        val path = "companies/$companyId/$subcollection"
        emitAll(
            db.collection("companies").document(companyId).collection(subcollection)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap -> snap.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error ->
                    logAndRethrowIfNeeded(error, OperationType.LIST, path, uid)
                }
        )
    }

    open fun observeMembers(companyId: String, userId: String): Flow<List<CompanyMemberDoc>> =
        observeTenantCollection(companyId, "members", userId)

    open fun observeCategories(companyId: String, userId: String): Flow<List<CategoryDoc>> =
        observeTenantCollection<CategoryDoc>(companyId, "categories", userId).map { list ->
            list.sortedWith(compareBy<CategoryDoc> { it.sortOrder }.thenBy { it.name.lowercase() })
        }

    open fun observeProducts(companyId: String, userId: String): Flow<List<ProductDoc>> =
        observeTenantCollection<ProductDoc>(companyId, "products", userId).map { list ->
            val cached = list.map { p ->
                CachedProductEntity(
                    productId = p.id,
                    companyId = companyId,
                    sku = p.sku,
                    barcode = p.barcode,
                    name = p.name,
                    categoryName = p.categoryName,
                    unitOfMeasure = p.unitOfMeasure,
                    sellingPrice = p.sellingPrice,
                    stockQuantity = p.stockQuantity,
                    reorderLevel = p.reorderLevel
                )
            }
            if (cached.isNotEmpty()) {
                dao.upsertCachedProducts(cached)
            }
            list.sortedBy { it.name }
        }

    open fun observeCachedProductsOffline(companyId: String): Flow<List<CachedProductEntity>> =
        dao.observeCachedProducts(companyId)

    open fun observeWarehouseStock(companyId: String, userId: String): Flow<List<WarehouseStockBalanceDoc>> =
        observeTenantCollection<WarehouseStockBalanceDoc>(companyId, "warehouseStock", userId).map { list ->
            val cached = list.map { w ->
                CachedWarehouseStockEntity(
                    balanceId = w.id.ifBlank { "${w.locationId}_${w.productId}" },
                    companyId = companyId,
                    locationId = w.locationId,
                    locationCode = w.locationCode,
                    productId = w.productId,
                    productSku = w.productSku,
                    productName = w.productName,
                    quantity = w.quantity
                )
            }
            if (cached.isNotEmpty()) {
                dao.upsertCachedWarehouseStock(cached)
            }
            list.sortedBy { "${it.locationCode}-${it.productName}" }
        }

    open fun observeCachedWarehouseStockOffline(companyId: String): Flow<List<CachedWarehouseStockEntity>> =
        dao.observeCachedWarehouseStock(companyId)

    open fun observeLocations(companyId: String, userId: String): Flow<List<LocationDoc>> =
        observeTenantCollection(companyId, "locations", userId)

    open fun observeParties(companyId: String, userId: String): Flow<List<PartyDoc>> =
        observeTenantCollection(companyId, "parties", userId)

    open fun observeTransactions(companyId: String, userId: String): Flow<List<TransactionDoc>> =
        observeTenantCollection<TransactionDoc>(companyId, "transactions", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    open fun observeAuditLogs(companyId: String, userId: String): Flow<List<AuditLogDoc>> =
        observeTenantCollection<AuditLogDoc>(companyId, "auditLogs", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    open fun observeNotifications(companyId: String, userId: String): Flow<List<NotificationDoc>> =
        observeTenantCollection<NotificationDoc>(companyId, "notifications", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    open fun observeOfflineQueue(companyId: String): Flow<List<OfflineQueueEntity>> =
        dao.observeQueueForCompany(companyId)

    fun observeSyncCursors(companyId: String): Flow<List<com.example.data.local.SyncCursorEntity>> =
        dao.observeSyncCursors(companyId)

    // --- TENANT CRUD MUTATIONS ---

    suspend fun saveMember(
        company: CompanyDoc,
        member: CompanyMemberDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val targetMemberId = member.userId.trim()
        val path = "companies/${company.id}/members/$targetMemberId"
        return try {
            require(targetMemberId.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "Member User ID must be alphanumeric/dash/underscore."
            }
            val updatedMemberUids = (company.memberUids + targetMemberId).distinct().take(50)
            // Ensure member UID is added to company memberUids if newly invited
            if (targetMemberId !in company.memberUids) {
                db.collection("companies").document(company.id).update(
                    mapOf("memberUids" to updatedMemberUids, "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }
            val memberDocRef = db.collection("companies").document(company.id)
                .collection("members").document(targetMemberId)
            val snap = memberDocRef.get().await()
            if (snap.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "displayName" to member.displayName.take(80),
                    "email" to (member.email ?: ""),
                    "role" to CompanyRole.fromRaw(member.role).name,
                    "permissions" to member.permissions.distinct().take(20),
                    "active" to member.active,
                    "accountStatus" to StaffAccountStatus.fromRaw(member.accountStatus).name,
                    "forcePinChange" to member.forcePinChange,
                    "failedPinAttempts" to member.failedPinAttempts.coerceAtLeast(0),
                    "memberUids" to updatedMemberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                member.pinHash?.takeIf { it.isNotBlank() }?.let { updates["pinHash"] = it.take(128) }
                member.pinSalt?.takeIf { it.isNotBlank() }?.let { updates["pinSalt"] = it.take(64) }
                member.assignedShiftId?.takeIf { it.isNotBlank() }?.let { updates["assignedShiftId"] = it.take(128) }
                if (member.assignedModules.isNotEmpty()) {
                    updates["assignedModules"] = member.assignedModules.distinct().take(30)
                }
                member.employeeId?.takeIf { it.isNotBlank() }?.let { updates["employeeId"] = it.trim().uppercase().take(32) }
                member.mobile?.takeIf { it.isNotBlank() }?.let { updates["mobile"] = it.take(32) }
                member.photoRef?.takeIf { it.isNotBlank() }?.let { updates["photoRef"] = it.take(240) }
                member.designation?.takeIf { it.isNotBlank() }?.let { updates["designation"] = it.take(80) }
                member.department?.takeIf { it.isNotBlank() }?.let { updates["department"] = it.take(80) }
                member.joiningDateEpochMs?.takeIf { it > 0L }?.let { updates["joiningDateEpochMs"] = it }
                member.primaryVehicleId?.takeIf { it.isNotBlank() }?.let { updates["primaryVehicleId"] = it.take(128) }
                member.secondaryVehicleId?.takeIf { it.isNotBlank() }?.let { updates["secondaryVehicleId"] = it.take(128) }
                member.notes?.takeIf { it.isNotBlank() }?.let { updates["notes"] = it.take(400) }
                memberDocRef.update(updates).await()
            } else {
                val toWrite = member.copy(
                    companyId = company.id,
                    userId = targetMemberId,
                    memberUids = updatedMemberUids
                )
                memberDocRef.set(toWrite.toCreateMap()).await()
            }
            appendAuditLog(
                companyId = company.id,
                memberUids = updatedMemberUids,
                actorName = actorName,
                action = "ROLE_UPDATED",
                entityType = "Member",
                entityId = targetMemberId,
                summary = "Assigned ${member.role} to ${member.displayName}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveCategory(
        company: CompanyDoc,
        category: CategoryDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val catId = category.id.ifBlank { "cat_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/categories/$catId"
        return try {
            require(category.name.isNotBlank()) { "Category name cannot be blank." }
            val parentId = category.parentCategoryId?.takeIf { it.isNotBlank() }?.take(128)
            require(parentId != catId) { "Category cannot be its own parent." }
            if (parentId != null) {
                var cursorId: String? = parentId
                var hop = 0
                while (cursorId != null && hop < 6) {
                    val parentSnap = db.collection("companies").document(company.id)
                        .collection("categories").document(cursorId).get().await()
                    val ancestorParent = parentSnap.getString("parentCategoryId")?.takeIf { it.isNotBlank() }
                    require(ancestorParent != catId) { "Circular category hierarchy detected." }
                    cursorId = ancestorParent
                    hop++
                }
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val payload = category.copy(companyId = company.id, parentCategoryId = parentId, memberUids = memberUids)
            val docRef = db.collection("companies").document(company.id).collection("categories").document(catId)
            if (category.id.isBlank()) {
                docRef.set(payload.toCreateMap()).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "name" to payload.name.take(80),
                    "sortOrder" to payload.sortOrder,
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                updates["parentCategoryId"] = parentId ?: FieldValue.delete()
                payload.description?.let { updates["description"] = it.take(240) }
                payload.colorHex?.let { updates["colorHex"] = it.take(16) }
                docRef.update(updates).await()
            }
            appendAuditLog(company.id, memberUids, actorName, "CATEGORY_SAVED", "Category", catId, "Saved category ${payload.name}")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveProduct(
        company: CompanyDoc,
        product: ProductDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        if (TenantStatus.fromRaw(company.status).isWriteRestricted()) {
            return Result.failure(IllegalStateException("Workspace is in read-only mode (${company.status}). Renew or activate subscription to modify products."))
        }
        val prodId = product.id.ifBlank { "prd_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/products/$prodId"
        return try {
            require(product.name.isNotBlank() && product.sku.isNotBlank()) { "Product name and SKU are required." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val payload = product.copy(companyId = company.id, memberUids = memberUids)
            val docRef = db.collection("companies").document(company.id).collection("products").document(prodId)
            if (product.id.isBlank()) {
                docRef.set(payload.toCreateMap()).await()
                appendAuditLog(company.id, memberUids, actorName, "PRODUCT_CREATED", "Product", prodId, "Added SKU ${payload.sku} (${payload.name})")
            } else {
                val updates = mutableMapOf<String, Any>(
                    "sku" to payload.sku.take(64),
                    "name" to payload.name.take(120),
                    "unitOfMeasure" to payload.unitOfMeasure.take(24),
                    "costPrice" to payload.costPrice.coerceAtLeast(0.0),
                    "sellingPrice" to payload.sellingPrice.coerceAtLeast(0.0),
                    "taxRatePercent" to payload.taxRatePercent.coerceIn(0.0, 100.0),
                    "stockQuantity" to payload.stockQuantity.coerceAtLeast(0L),
                    "reorderLevel" to payload.reorderLevel.coerceAtLeast(0L),
                    "trackBatch" to payload.trackBatch,
                    "trackSerial" to payload.trackSerial,
                    "active" to payload.active,
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                payload.minStock?.let { updates["minStock"] = it.coerceAtLeast(0L) }
                payload.maxStock?.let { updates["maxStock"] = it.coerceAtLeast(0L) }
                if (payload.reservedStock > 0L) updates["reservedStock"] = payload.reservedStock
                if (payload.damagedStock > 0L) updates["damagedStock"] = payload.damagedStock
                payload.barcode?.takeIf { it.isNotBlank() }?.let { updates["barcode"] = it.take(128) }
                payload.categoryId?.takeIf { it.isNotBlank() }?.let { updates["categoryId"] = it.take(128) }
                payload.categoryName?.takeIf { it.isNotBlank() }?.let { updates["categoryName"] = it.take(80) }
                payload.warehouseId?.takeIf { it.isNotBlank() }?.let { updates["warehouseId"] = it.take(128) }
                payload.cylinderCapacity?.takeIf { it.isNotBlank() }?.let { updates["cylinderCapacity"] = it.take(32) }
                payload.batchNumber?.takeIf { it.isNotBlank() }?.let { updates["batchNumber"] = it.take(64) }
                payload.serialNumber?.takeIf { it.isNotBlank() }?.let { updates["serialNumber"] = it.take(64) }
                payload.brand?.takeIf { it.isNotBlank() }?.let { updates["brand"] = it.take(80) }
                payload.imageRef?.takeIf { it.isNotBlank() }?.let { updates["imageRef"] = it.take(240) }
                payload.costingMethod?.takeIf { it.isNotBlank() }?.let { updates["costingMethod"] = it.take(24) }
                payload.mfgDateEpochMs?.takeIf { it > 0L }?.let { updates["mfgDateEpochMs"] = it }
                payload.expiryDateEpochMs?.takeIf { it > 0L }?.let { updates["expiryDateEpochMs"] = it }
                docRef.update(updates).await()
                appendAuditLog(company.id, memberUids, actorName, "PRODUCT_UPDATED", "Product", prodId, "Updated SKU ${payload.sku}")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteProduct(company: CompanyDoc, productId: String, actorName: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/products/$productId"
        return try {
            db.collection("companies").document(company.id).collection("products").document(productId).delete().await()
            appendAuditLog(company.id, company.memberUids.ifEmpty { listOf(uid) }, actorName, "PRODUCT_DELETED", "Product", productId, "Deleted product $productId")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveLocation(company: CompanyDoc, location: LocationDoc, actorName: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val locId = location.id.ifBlank { "loc_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/locations/$locId"
        return try {
            require(location.name.trim().length >= 2 && location.code.isNotBlank()) { "Location code and name are required." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val payload = location.copy(companyId = company.id, memberUids = memberUids)
            val docRef = db.collection("companies").document(company.id).collection("locations").document(locId)
            if (location.id.isBlank()) {
                docRef.set(payload.toCreateMap()).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "code" to payload.code.take(24),
                    "name" to payload.name.take(80),
                    "locationType" to LocationType.fromRaw(payload.locationType).name,
                    "active" to payload.active,
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                payload.address?.takeIf { it.isNotBlank() }?.let { updates["address"] = it.take(200) }
                payload.phone?.takeIf { it.isNotBlank() }?.let { updates["phone"] = it.take(32) }
                payload.managerName?.takeIf { it.isNotBlank() }?.let { updates["managerName"] = it.take(80) }
                docRef.update(updates).await()
            }
            appendAuditLog(company.id, memberUids, actorName, "LOCATION_SAVED", "Location", locId, "Saved ${payload.locationType}: ${payload.name}")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveParty(company: CompanyDoc, party: PartyDoc, actorName: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val partyId = party.id.ifBlank { "pty_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val path = "companies/${company.id}/parties/$partyId"
        return try {
            require(party.name.trim().length >= 2) { "Party name must be at least 2 characters." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val payload = party.copy(companyId = company.id, memberUids = memberUids)
            val docRef = db.collection("companies").document(company.id).collection("parties").document(partyId)
            if (party.id.isBlank()) {
                docRef.set(payload.toCreateMap()).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "name" to payload.name.take(100),
                    "partyType" to PartyType.fromRaw(payload.partyType).name,
                    "balance" to payload.balance,
                    "creditLimit" to payload.creditLimit.coerceAtLeast(0.0),
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                payload.email?.takeIf { it.isNotBlank() }?.let { updates["email"] = it.take(120) }
                payload.phone?.takeIf { it.isNotBlank() }?.let { updates["phone"] = it.take(32) }
                payload.taxId?.takeIf { it.isNotBlank() }?.let { updates["taxId"] = it.take(40) }
                payload.address?.takeIf { it.isNotBlank() }?.let { updates["address"] = it.take(200) }
                docRef.update(updates).await()
            }
            appendAuditLog(company.id, memberUids, actorName, "PARTY_SAVED", "Party", partyId, "Saved ${payload.partyType} ${payload.name}")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- TRANSACTIONS + OFFLINE QUEUE + STOCK LEDGER ---

    suspend fun submitTransactionWithOfflineFallback(
        company: CompanyDoc,
        tx: TransactionDoc,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val offlineId = tx.clientOfflineId?.takeIf { it.isNotBlank() }
            ?: "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"

        if (!isNetworkConnected()) {
            val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
            val checksum = DeviceIdentityHelper.sha256Hex(
                "$offlineId|${company.id}|${tx.referenceNo}|${tx.txType}|${tx.quantity}|${tx.totalAmount}"
            )
            val rawNotes = tx.notes.orEmpty()
            val encrypted = if (rawNotes.isNotBlank()) {
                val envelope = JSONObject().put("notes", rawNotes).toString()
                LocalCipherHelper.encryptText(appContext, envelope)
            } else null
            val queued = OfflineQueueEntity(
                clientOfflineId = offlineId,
                companyId = company.id,
                referenceNo = tx.referenceNo,
                txType = tx.txType,
                status = tx.status,
                productId = tx.productId,
                productName = tx.productName,
                quantity = tx.quantity,
                unitPrice = tx.unitPrice,
                taxAmount = tx.taxAmount,
                discountAmount = tx.discountAmount,
                totalAmount = tx.totalAmount,
                paidAmount = tx.paidAmount,
                partyId = tx.partyId,
                partyName = tx.partyName,
                sourceLocationId = tx.sourceLocationId,
                targetLocationId = tx.targetLocationId,
                notes = if (encrypted != null) "[Encrypted offline notes]" else tx.notes,
                createdByUid = uid,
                createdByName = actorName,
                syncState = "PENDING",
                deviceId = deviceMeta.deviceId,
                payloadVersion = 2,
                checksumSha256 = checksum,
                encryptedPayload = encrypted?.ciphertextBase64,
                payloadIv = encrypted?.ivBase64
            )
            dao.upsertQueueItem(queued)
            com.example.data.sync.StockoraSyncScheduler.enqueueImmediateSync(appContext)
            return Result.success("QUEUED_OFFLINE:$offlineId")
        }

        return syncTransactionToCloud(company, tx.copy(id = offlineId, clientOfflineId = offlineId, createdByUid = uid, createdByName = actorName), actorName)
    }

    suspend fun recoverStuckSyncingRows(companyId: String? = null) {
        if (companyId != null) {
            dao.recoverStuckSyncingQueue(companyId)
            dao.recoverStuckSyncingAttendance(companyId)
            dao.recoverStuckSyncingDeliveries(companyId)
        } else {
            dao.recoverAllStuckSyncingQueue()
        }
    }

    fun observeCachedWorkspaceOffline(userId: String): Flow<com.example.data.local.CachedWorkspaceEntity?> =
        dao.observeCachedWorkspace(userId)

    suspend fun getCachedWorkspaceOnce(userId: String): com.example.data.local.CachedWorkspaceEntity? =
        dao.getCachedWorkspace(userId)

    suspend fun persistCachedWorkspace(entity: com.example.data.local.CachedWorkspaceEntity) {
        dao.upsertCachedWorkspace(entity)
    }

    suspend fun syncPendingOfflineQueue(company: CompanyDoc, actorName: String): Result<Int> {
        if (!isNetworkConnected()) return Result.failure(IllegalStateException("No internet connectivity"))
        if (TenantStatus.fromRaw(company.status).isWriteRestricted()) {
            return Result.failure(IllegalStateException("Workspace is ${company.status}. Writes are paused safely until reactivated."))
        }
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return com.example.core.sync.StockoraSyncCoordinator.syncMutex.withLock {
            dao.recoverStuckSyncingQueue(company.id)
            val pending = dao.getPendingQueue(company.id)
            var syncedCount = 0
            for (item in pending) {
                if (item.syncState == "SYNCED") continue
                dao.updateQueueState(item.clientOfflineId, "SYNCING", null)
                val decryptedJson = LocalCipherHelper.decryptText(appContext, item.encryptedPayload, item.payloadIv)

                val res: Result<String> = if (item.txType == TransactionType.TRANSFER.name) {
                    val transferMeta = SmartTransferExecutor.deserializeTransferMetadata(decryptedJson ?: item.linesJson)
                    if (transferMeta != null) {
                        SmartTransferExecutor.executeOnline(
                            db = db,
                            appContext = appContext,
                            uid = uid,
                            company = company,
                            direction = transferMeta.direction,
                            sourceId = transferMeta.sourceId,
                            sourceName = transferMeta.sourceName,
                            destinationId = transferMeta.destinationId,
                            destinationName = transferMeta.destinationName,
                            lines = transferMeta.lines,
                            notes = transferMeta.notes,
                            actorName = actorName,
                            transferId = item.clientOfflineId,
                            referenceNo = item.referenceNo
                        )
                    } else {
                        syncSingleQueueTx(company, item, decryptedJson, actorName)
                    }
                } else {
                    syncSingleQueueTx(company, item, decryptedJson, actorName)
                }

                if (res.isSuccess) {
                    dao.updateQueueState(item.clientOfflineId, "SYNCED", null, System.currentTimeMillis())
                    syncedCount++
                } else {
                    val errMsg = res.exceptionOrNull()?.localizedMessage ?: "Sync error"
                    com.example.core.diagnostics.StockoraDiagnostics.recordError("QueueSync", errMsg)
                    val conflictState = if (errMsg.contains("insufficient", ignoreCase = true) ||
                        errMsg.contains("stock", ignoreCase = true) ||
                        errMsg.contains("conflict", ignoreCase = true)
                    ) {
                        "REQUIRES_REVIEW"
                    } else {
                        "FAILED"
                    }
                    dao.updateQueueState(item.clientOfflineId, conflictState, errMsg, null)
                }
            }
            Result.success(syncedCount)
        }
    }

    private suspend fun syncSingleQueueTx(
        company: CompanyDoc,
        item: OfflineQueueEntity,
        decryptedJson: String?,
        actorName: String
    ): Result<String> {
        val restoredNotes = decryptedJson?.let { raw ->
            runCatching { JSONObject(raw).optString("notes", "") }.getOrNull()?.takeIf { it.isNotBlank() }
        } ?: item.notes?.takeUnless { it == "[Encrypted offline notes]" }
        val tx = TransactionDoc(
            id = item.clientOfflineId,
            companyId = item.companyId,
            referenceNo = item.referenceNo,
            txType = item.txType,
            status = item.status,
            productId = item.productId,
            productName = item.productName,
            quantity = item.quantity,
            unitPrice = item.unitPrice,
            taxAmount = item.taxAmount,
            discountAmount = item.discountAmount,
            totalAmount = item.totalAmount,
            paidAmount = item.paidAmount,
            partyId = item.partyId,
            partyName = item.partyName,
            sourceLocationId = item.sourceLocationId,
            targetLocationId = item.targetLocationId,
            notes = restoredNotes,
            createdByUid = item.createdByUid,
            createdByName = item.createdByName,
            clientOfflineId = item.clientOfflineId,
            memberUids = company.memberUids
        )
        return syncTransactionToCloud(company, tx, actorName)
    }

    suspend fun retryFailedAndReviewSync(companyId: String) {
        dao.resetFailedAndReviewItemsForRetry(companyId)
        com.example.data.sync.StockoraSyncScheduler.enqueueImmediateSync(appContext)
    }

    suspend fun dismissQueueItem(clientOfflineId: String) {
        dao.deleteQueueItem(clientOfflineId)
    }

    private suspend fun syncTransactionToCloud(
        company: CompanyDoc,
        tx: TransactionDoc,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val txId = tx.clientOfflineId?.takeIf { it.isNotBlank() }
            ?: "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val path = "companies/${company.id}/transactions/$txId"
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val txRef = db.collection("companies").document(company.id).collection("transactions").document(txId)

            // Idempotency guard: prevent duplicate submissions on retry/offline sync
            if (txRef.get().await().exists()) {
                return Result.success(txId)
            }

            val type = TransactionType.fromRaw(tx.txType)
            val prodId = tx.productId?.takeIf { it.isNotBlank() }

            // Validate and update stock if this is a stock-impacting completed transaction
            if (prodId != null && tx.status == TransactionStatus.COMPLETED.name && type.stockDeltaSign != 0) {
                val prodRef = db.collection("companies").document(company.id).collection("products").document(prodId)
                val prodSnap = prodRef.get().await()
                val prod = prodSnap.toObject(ProductDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                if (prod != null) {
                    val delta = tx.quantity * type.stockDeltaSign
                    val newStock = prod.stockQuantity + delta
                    if (newStock < 0L) {
                        return Result.failure(IllegalStateException("Insufficient stock for ${prod.name} (available: ${prod.stockQuantity})"))
                    }
                    prodRef.update(
                        mapOf(
                            "stockQuantity" to newStock,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()

                    val movType = when (type) {
                        TransactionType.PURCHASE -> StockMovementType.PURCHASE_IN
                        TransactionType.SALE -> StockMovementType.SALE_OUT
                        TransactionType.RETURN -> StockMovementType.PURCHASE_RETURN
                        else -> StockMovementType.MANUAL_ADJUSTMENT
                    }
                    val movement = StockMovementDoc(
                        companyId = company.id,
                        movementType = movType.name,
                        productId = prodId,
                        productSku = prod.sku,
                        productName = prod.name,
                        qtyIn = if (delta > 0L) delta else 0L,
                        qtyOut = if (delta < 0L) -delta else 0L,
                        previousStock = prod.stockQuantity,
                        newStock = newStock,
                        unitCost = tx.unitPrice.coerceAtLeast(prod.costPrice),
                        fromLocationId = tx.sourceLocationId,
                        toLocationId = tx.targetLocationId,
                        referenceType = "Transaction",
                        referenceId = txId,
                        referenceNo = tx.referenceNo,
                        idempotencyKey = "tx_$txId",
                        notes = tx.notes,
                        createdByUid = uid,
                        createdByName = actorName,
                        memberUids = memberUids
                    )
                    db.collection("companies").document(company.id)
                        .collection("stockMovements").document("mov_$txId")
                        .set(movement.toCreateMap()).await()

                    if (newStock <= prod.reorderLevel) {
                        createNotification(
                            companyId = company.id,
                            memberUids = memberUids,
                            title = "Low Stock Alert: ${prod.name}",
                            message = "SKU ${prod.sku} dropped to $newStock ${prod.unitOfMeasure} (reorder level: ${prod.reorderLevel}).",
                            severity = if (newStock == 0L) "CRITICAL" else "WARNING",
                            targetRoles = listOf("COMPANY_OWNER", "COMPANY_ADMIN", "SUPERVISOR"),
                            category = "LOW_STOCK"
                        )
                    }
                }
            }

            // Update party balance when applicable
            val partyId = tx.partyId?.takeIf { it.isNotBlank() }
            if (partyId != null && tx.status == TransactionStatus.COMPLETED.name) {
                val unpaid = (tx.totalAmount - tx.paidAmount).coerceAtLeast(0.0)
                val balanceDelta = when (type) {
                    TransactionType.SALE -> unpaid
                    TransactionType.PURCHASE -> unpaid
                    TransactionType.PAYMENT_IN, TransactionType.PAYMENT_OUT -> -tx.paidAmount
                    TransactionType.RETURN -> -tx.totalAmount
                    else -> 0.0
                }
                if (balanceDelta != 0.0) {
                    val partyRef = db.collection("companies").document(company.id).collection("parties").document(partyId)
                    val partySnap = partyRef.get().await()
                    val party = partySnap.toObject(PartyDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    if (party != null) {
                        partyRef.update(
                            mapOf(
                                "balance" to (party.balance + balanceDelta),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }
            }

            val payload = tx.copy(
                companyId = company.id,
                createdByUid = uid,
                createdByName = actorName,
                clientOfflineId = txId,
                memberUids = memberUids
            )
            txRef.set(payload.toCreateMap()).await()

            appendAuditLog(
                companyId = company.id,
                memberUids = memberUids,
                actorName = actorName,
                action = "TX_${type.name}",
                entityType = "Transaction",
                entityId = txId,
                summary = "${type.label} ${payload.referenceNo} (${formatMoney(payload.totalAmount, company.currencyCode)})"
            )
            Result.success(txId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateTransactionStatus(
        company: CompanyDoc,
        tx: TransactionDoc,
        newStatus: TransactionStatus,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val path = "companies/${company.id}/transactions/${tx.id}"
        return try {
            db.collection("companies").document(company.id)
                .collection("transactions").document(tx.id)
                .update(
                    mapOf(
                        "status" to newStatus.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAuditLog(
                companyId = company.id,
                memberUids = company.memberUids.ifEmpty { listOf(uid) },
                actorName = actorName,
                action = "TX_STATUS_${newStatus.name}",
                entityType = "Transaction",
                entityId = tx.id,
                summary = "Updated ${tx.referenceNo} status to ${newStatus.label}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markNotificationRead(companyId: String, notificationId: String): Result<Unit> {
        val path = "companies/$companyId/notifications/$notificationId"
        return try {
            requireUserId()
            db.collection("companies").document(companyId)
                .collection("notifications").document(notificationId)
                .update(
                    mapOf(
                        "markedRead" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private suspend fun createNotification(
        companyId: String,
        memberUids: List<String>,
        title: String,
        message: String,
        severity: String,
        targetRoles: List<String> = emptyList(),
        category: String = "SYSTEM"
    ) {
        val notifId = "ntf_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val notif = NotificationDoc(
            companyId = companyId,
            title = title,
            message = message,
            severity = severity,
            markedRead = false,
            targetRoles = targetRoles,
            category = category,
            memberUids = memberUids
        )
        try {
            db.collection("companies").document(companyId)
                .collection("notifications").document(notifId)
                .set(notif.toCreateMap()).await()
        } catch (_: Exception) {
            // Non-blocking alert creation
        }
    }

    private suspend fun appendAuditLog(
        companyId: String,
        memberUids: List<String>,
        actorName: String,
        action: String,
        entityType: String,
        entityId: String,
        summary: String,
        previousValue: String? = null,
        newValue: String? = null,
        transactionRef: String? = null
    ) {
        val uid = auth.currentUser?.uid ?: return
        val deviceMeta = DeviceIdentityHelper.getDeviceMetadata(appContext)
        val logId = "aud_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val log = AuditLogDoc(
            companyId = companyId,
            actorUid = uid,
            actorName = actorName,
            action = action,
            entityType = entityType,
            entityId = entityId,
            summary = summary,
            previousValue = previousValue,
            newValue = newValue,
            deviceId = deviceMeta.deviceId,
            deviceModel = deviceMeta.deviceName,
            transactionRef = transactionRef,
            memberUids = memberUids
        )
        try {
            db.collection("companies").document(companyId)
                .collection("auditLogs").document(logId)
                .set(log.toCreateMap()).await()
        } catch (_: Exception) {
            // Audit failure should not crash foreground business mutation
        }
    }

    private fun logAndRethrowIfNeeded(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }
}
