package com.example.data.remote

import android.content.Context
import com.example.BuildConfig
import com.example.core.sync.DeviceIdentityHelper
import com.example.domain.model.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Modular repository for STOCKORA v4 SaaS capabilities:
 * - Multi-device registry, session revocation, & queue visibility
 * - Subscription lifecycle & non-destructive expiry enforcement
 * - Time-bounded Admin-authorized Super Admin support access grants
 * - Encrypted backup records, custom web domains, and tenant announcements
 */
class StockoraSaasAdminRepository(
    private val db: FirebaseFirestore,
    private val appContext: Context,
    private val auth: FirebaseAuth
) {
    private fun requireUid(): String =
        auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Authenticated Google session required.")

    private inline fun <reified T> observeSubcollection(
        companyId: String,
        subcollection: String,
        userId: String
    ): Flow<List<T>> = flow {
        val uid = requireUid()
        check(uid == userId) { "Session user mismatch." }
        emitAll(
            db.collection("companies").document(companyId).collection(subcollection)
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap -> snap.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { err ->
                    if (err is CancellationException) throw err
                    emit(emptyList())
                }
        )
    }

    fun observeDevices(companyId: String, userId: String): Flow<List<CompanyDeviceDoc>> =
        observeSubcollection<CompanyDeviceDoc>(companyId, "devices", userId).map { list ->
            list.sortedByDescending { it.lastSyncEpochMs }
        }

    fun observeSubscriptions(companyId: String, userId: String): Flow<List<SubscriptionDoc>> =
        observeSubcollection<SubscriptionDoc>(companyId, "subscriptions", userId).map { list ->
            list.sortedByDescending { it.expiryEpochMs }
        }

    fun observeCheckoutSessions(companyId: String, userId: String): Flow<List<CheckoutSessionDoc>> =
        observeSubcollection<CheckoutSessionDoc>(companyId, "checkoutSessions", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeSubscriptionInvoices(companyId: String, userId: String): Flow<List<SubscriptionInvoiceDoc>> =
        observeSubcollection<SubscriptionInvoiceDoc>(companyId, "subscriptionInvoices", userId).map { list ->
            list.sortedByDescending { it.issuedAtEpochMs }
        }

    fun observeSupportGrants(companyId: String, userId: String): Flow<List<SupportAccessGrantDoc>> =
        observeSubcollection<SupportAccessGrantDoc>(companyId, "supportGrants", userId).map { list ->
            list.sortedByDescending { it.grantedAtEpochMs }
        }

    fun observeBackupRecords(companyId: String, userId: String): Flow<List<BackupRecordDoc>> =
        observeSubcollection<BackupRecordDoc>(companyId, "backups", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observeCustomDomains(companyId: String, userId: String): Flow<List<CustomDomainDoc>> =
        observeSubcollection<CustomDomainDoc>(companyId, "customDomains", userId).map { list ->
            list.sortedBy { it.hostname }
        }

    fun observeAnnouncements(companyId: String, userId: String): Flow<List<AnnouncementDoc>> =
        observeSubcollection<AnnouncementDoc>(companyId, "announcements", userId).map { list ->
            list.sortedByDescending { it.createdAt?.seconds ?: 0L }
        }

    fun observePaymentHistory(companyId: String, userId: String): Flow<List<PaymentHistoryDoc>> =
        observeSubcollection<PaymentHistoryDoc>(companyId, "paymentHistory", userId).map { list ->
            list.sortedByDescending { it.recordedAtEpochMs }
        }

    fun observeGlobalBillingCatalog(): Flow<GlobalBillingCatalogDoc> =
        db.collection("platformConfig").document("billingCatalog")
            .snapshots()
            .map { snap ->
                snap.toObject(GlobalBillingCatalogDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: GlobalBillingCatalogDoc()
            }
            .catch { err ->
                if (err is CancellationException) throw err
                emit(GlobalBillingCatalogDoc())
            }

    fun observeGlobalTaxRules(): Flow<GlobalTaxRulesDoc> =
        db.collection("platformConfig").document("taxRules")
            .snapshots()
            .map { snap ->
                snap.toObject(GlobalTaxRulesDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: GlobalTaxRulesDoc()
            }
            .catch { err ->
                if (err is CancellationException) throw err
                emit(GlobalTaxRulesDoc())
            }

    fun observePaymentGatewayConfig(): Flow<PaymentGatewayConfigDoc> =
        db.collection("platformConfig").document("paymentGateways")
            .snapshots()
            .map { snap ->
                snap.toObject(PaymentGatewayConfigDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: PaymentGatewayConfigDoc()
            }
            .catch { err ->
                if (err is CancellationException) throw err
                emit(PaymentGatewayConfigDoc())
            }

    suspend fun registerOrHeartbeatCurrentDevice(
        company: CompanyDoc,
        actorName: String,
        pendingQueueCount: Int = 0,
        failedQueueCount: Int = 0
    ): Result<CompanyDeviceDoc> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val meta = DeviceIdentityHelper.getDeviceMetadata(appContext)
        val memberUids = company.memberUids.ifEmpty { listOf(uid) }
        return try {
            val ref = db.collection("companies").document(company.id)
                .collection("devices").document(meta.deviceId)
            val snap = ref.get().await()
            val existing = snap.toObject(CompanyDeviceDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            if (existing != null) {
                ref.update(
                    mapOf(
                        "deviceName" to meta.deviceName,
                        "osVersion" to meta.osVersion,
                        "appVersion" to meta.appVersion,
                        "assignedUserUid" to uid,
                        "assignedUserName" to actorName.take(80),
                        "lastSyncEpochMs" to System.currentTimeMillis(),
                        "pendingQueueCount" to pendingQueueCount.coerceAtLeast(0),
                        "failedQueueCount" to failedQueueCount.coerceAtLeast(0),
                        "memberUids" to memberUids.distinct().take(50),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(existing.copy(lastSyncEpochMs = System.currentTimeMillis()))
            } else {
                val created = CompanyDeviceDoc(
                    id = meta.deviceId,
                    companyId = company.id,
                    deviceId = meta.deviceId,
                    deviceName = meta.deviceName,
                    osVersion = meta.osVersion,
                    appVersion = meta.appVersion,
                    assignedUserUid = uid,
                    assignedUserName = actorName,
                    approvalStatus = DeviceApprovalStatus.ACTIVE.name,
                    lastSyncEpochMs = System.currentTimeMillis(),
                    pendingQueueCount = pendingQueueCount,
                    failedQueueCount = failedQueueCount,
                    memberUids = memberUids
                )
                ref.set(created.toCreateMap()).await()
                Result.success(created)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateDeviceApprovalStatus(
        company: CompanyDoc,
        device: CompanyDeviceDoc,
        newStatus: DeviceApprovalStatus,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            db.collection("companies").document(company.id)
                .collection("devices").document(device.deviceId.ifBlank { device.id })
                .update(
                    mapOf(
                        "approvalStatus" to newStatus.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "DEVICE_${newStatus.name}", "Device", device.deviceId,
                "Set device '${device.deviceName}' status to ${newStatus.label}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun resolveBillingApiBaseUrl(): String {
        val remoteUrl = runCatching {
            db.collection("platformConfig").document("paymentGateways").get().await()
                .getString("billingApiBaseUrl")
        }.getOrNull()?.trim()?.trimEnd('/')
        if (!remoteUrl.isNullOrBlank()) return remoteUrl
        return BuildConfig.BILLING_API_BASE_URL.trim().trimEnd('/')
    }

    suspend fun activateEligibleFreeTrial(
        company: CompanyDoc,
        actorName: String,
        billingCatalog: GlobalBillingCatalogDoc? = null,
        taxRules: GlobalTaxRulesDoc? = null
    ): Result<SubscriptionDoc> {
        val currentUser = auth.currentUser ?: return Result.failure(IllegalStateException("Not authenticated"))
        val uid = currentUser.uid
        return try {
            val baseUrl = resolveBillingApiBaseUrl()
            if (baseUrl.isNotBlank()) {
                val idToken = currentUser.getIdToken(false).await().token
                    ?: return Result.failure(IllegalStateException("Unable to verify Google/Firebase ID token."))
                val res = postJsonWithBearer(
                    endpoint = "$baseUrl/activateFreeTrial",
                    bearerToken = idToken,
                    payload = JSONObject().put("companyId", company.id)
                )
                val expiryMs = res.optLong("expiryEpochMs", 0L)
                val now = System.currentTimeMillis()
                return Result.success(
                    SubscriptionDoc(
                        id = "current",
                        companyId = company.id,
                        planCode = SubscriptionPlan.FREE_TRIAL.name,
                        billingCycle = UaeSubscriptionPlan.FREE_TRIAL.billingCycleCode,
                        status = TenantStatus.TRIAL.name,
                        startEpochMs = now,
                        expiryEpochMs = expiryMs,
                        autoRenew = false,
                        lifetimeAccess = false,
                        oneTimePayment = true,
                        priceAmount = 0.0,
                        currencyCode = res.optString("currencyCode", company.currencyCode.ifBlank { "AED" }),
                        verificationStatus = "TRIAL",
                        invoiceNumber = res.optString("invoiceNumber")
                    )
                )
            }

            // Direct Firestore fallback strictly enforced by firestore.rules (single-use per uid & profile)
            val userRef = db.collection("userProfiles").document(uid)
            val profileSnap = userRef.get().await()
            val profile = profileSnap.toObject(UserProfileDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            if (profile?.freeTrialUsed == true || !profile?.freeTrialCompanyId.isNullOrBlank()) {
                return Result.failure(IllegalStateException("Free trial is only available to eligible new customers."))
            }
            val ownedSnap = db.collection("companies").whereEqualTo("ownerId", uid).get().await()
            val priorHistory = ownedSnap.documents.any { doc ->
                doc.id != company.id && (
                    doc.getString("billingCycle") != null ||
                        doc.getString("status") == TenantStatus.TRIAL.name ||
                        doc.getString("status") == TenantStatus.ACTIVE.name
                    )
            }
            if (priorHistory) {
                return Result.failure(IllegalStateException("Free trial is only available to eligible new customers."))
            }

            val now = System.currentTimeMillis()
            val cc = company.countryCode.orEmpty().ifBlank { "AE" }.uppercase()
            val countryCfg = billingCatalog?.countries?.get(cc)
            val trialDays = (countryCfg?.trialDays ?: 30).coerceIn(1, 90)
            val currencyCode = (countryCfg?.currencyCode ?: company.currencyCode).ifBlank { "AED" }.take(6).uppercase()
            val taxRule = com.example.domain.logic.SubscriptionPricingCalculator.resolveCountryTaxRule(company, taxRules)
            val trialPlan = UaeSubscriptionPlan.FREE_TRIAL
            val trialExpiry = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryInTimeZone(
                plan = trialPlan,
                startEpochMs = now,
                timeZoneId = company.timeZoneId,
                customTrialDays = trialDays
            )
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val mergedModules = com.example.domain.logic.SubscriptionPricingCalculator.ensureCoreModulesEnabled(company.enabledModules)
            val invoiceNumber = "INV-TRIAL-${company.id.takeLast(6).uppercase()}"

            val subDoc = SubscriptionDoc(
                id = "current",
                companyId = company.id,
                planCode = SubscriptionPlan.FREE_TRIAL.name,
                billingCycle = trialPlan.billingCycleCode,
                status = TenantStatus.TRIAL.name,
                startEpochMs = now,
                expiryEpochMs = trialExpiry,
                gracePeriodDays = (countryCfg?.gracePeriodDays ?: 7),
                autoRenew = false,
                lifetimeAccess = false,
                oneTimePayment = true,
                priceAmount = 0.0,
                currencyCode = currencyCode,
                paymentProvider = "STOCKORA_TRIAL",
                verificationStatus = "TRIAL",
                paymentReference = invoiceNumber,
                invoiceNumber = invoiceNumber,
                includedFeatures = UaeSubscriptionPlan.coreIncludedFeatures,
                maxUsers = SubscriptionPlan.FREE_TRIAL.maxUsers,
                maxBranches = SubscriptionPlan.FREE_TRIAL.maxBranches,
                maxDevices = SubscriptionPlan.FREE_TRIAL.maxDevices,
                maxStorageMb = SubscriptionPlan.FREE_TRIAL.maxStorageMb,
                memberUids = memberUids
            )
            val trialInvoice = SubscriptionInvoiceDoc(
                id = "inv_trial_30d",
                companyId = company.id,
                companyName = company.name,
                countryCode = cc,
                invoiceNumber = invoiceNumber,
                planCode = SubscriptionPlan.FREE_TRIAL.name,
                billingCycle = trialPlan.billingCycleCode,
                planTitle = "STOCKORA $trialDays-Day Free Trial",
                taxRuleCode = taxRule.taxRuleCode,
                taxLabel = taxRule.taxLabel,
                taxInclusive = taxRule.taxInclusive,
                taxComponents = taxRule.components.map { it.copy(amount = 0.0) },
                subtotalAed = 0.0,
                vatRatePercent = taxRule.ratePercent,
                vatAmountAed = 0.0,
                totalAed = 0.0,
                subtotalAmount = 0.0,
                taxAmount = 0.0,
                totalAmount = 0.0,
                currencyCode = currencyCode,
                paymentType = "TRIAL_30D",
                verificationStatus = "TRIAL",
                paymentProvider = "STOCKORA_TRIAL",
                paymentReference = invoiceNumber,
                issuedAtEpochMs = now,
                periodStartEpochMs = now,
                periodExpiryEpochMs = trialExpiry,
                lifetimeAccess = false,
                includedFeatures = UaeSubscriptionPlan.coreIncludedFeatures,
                memberUids = memberUids
            )

            db.collection("companies").document(company.id)
                .collection("subscriptions").document("current")
                .set(subDoc.toCreateMap()).await()
            db.collection("companies").document(company.id)
                .collection("subscriptionInvoices").document("inv_trial_30d")
                .set(trialInvoice.toCreateMap()).await()
            db.collection("companies").document(company.id).update(
                mapOf(
                    "subscriptionPlan" to SubscriptionPlan.FREE_TRIAL.name,
                    "status" to TenantStatus.TRIAL.name,
                    "billingCycle" to trialPlan.billingCycleCode,
                    "subscriptionExpiresAtEpochMs" to trialExpiry,
                    "lifetimeAccess" to false,
                    "enabledModules" to mergedModules,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            userRef.update(
                mapOf(
                    "freeTrialUsed" to true,
                    "freeTrialCompanyId" to company.id,
                    "freeTrialUsedAtEpochMs" to now,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            appendAudit(
                company.id, memberUids, actorName,
                "FREE_TRIAL_ACTIVATED", "Subscription", company.id,
                "Activated $trialDays-day free trial for $cc ($currencyCode • $invoiceNumber)"
            )
            Result.success(subDoc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun startSecureCheckout(
        company: CompanyDoc,
        plan: UaeSubscriptionPlan,
        actorName: String,
        paymentProvider: String = "STRIPE",
        promoCode: String? = null,
        billingName: String? = null,
        billingAddress: String? = null,
        customerTaxId: String? = null,
        billingCatalog: GlobalBillingCatalogDoc? = null,
        taxRules: GlobalTaxRulesDoc? = null
    ): Result<CheckoutSessionDoc> {
        val currentUser = auth.currentUser ?: return Result.failure(IllegalStateException("Not authenticated"))
        val uid = currentUser.uid
        if (plan.isTrial) {
            return Result.failure(IllegalArgumentException("Use activateEligibleFreeTrial for the free trial."))
        }
        return try {
            val taxRule = com.example.domain.logic.SubscriptionPricingCalculator.resolveCountryTaxRule(company, taxRules)
            val offer = com.example.domain.logic.SubscriptionPricingCalculator.resolveCountryPlanOffer(
                plan = plan,
                countryCode = company.countryCode.orEmpty().ifBlank { "AE" },
                billingCatalog = billingCatalog,
                taxRule = taxRule,
                promoCode = promoCode
            ) ?: return Result.failure(
                IllegalStateException("Pricing is not configured for country ${company.countryCode} yet. Configure dynamic pricing without hardcoded exchange rates.")
            )

            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val sessionId = "chk_${UUID.randomUUID().toString().replace("-", "").take(14)}"
            val now = System.currentTimeMillis()
            val cleanProvider = paymentProvider.ifBlank { "STRIPE" }.uppercase()
            val proposedExpiry = com.example.domain.logic.SubscriptionPricingCalculator.calculateExpiryInTimeZone(
                plan = plan,
                startEpochMs = now,
                timeZoneId = company.timeZoneId
            )

            val pendingSession = CheckoutSessionDoc(
                id = sessionId,
                companyId = company.id,
                requestedByUid = uid,
                requestedByName = actorName,
                countryCode = offer.countryCode,
                billingCycle = plan.billingCycleCode,
                planCode = plan.firestorePlanCode.name,
                amountAed = offer.taxBreakdown.totalAmount,
                vatAmountAed = offer.taxBreakdown.taxAmount,
                amount = offer.taxBreakdown.totalAmount,
                taxAmount = offer.taxBreakdown.taxAmount,
                currencyCode = offer.currencyCode,
                taxRuleCode = offer.taxBreakdown.taxRuleCode,
                taxLabel = offer.taxBreakdown.taxLabel,
                taxRatePercent = offer.taxBreakdown.taxRatePercent,
                discountAmount = offer.discountAmount,
                promoCode = offer.promoCode,
                billingName = billingName ?: company.name,
                billingAddress = billingAddress ?: company.companyAddress,
                customerTaxId = customerTaxId ?: company.vatNumber,
                isRecurring = offer.recurringAllowed,
                verificationStatus = "PENDING_VERIFICATION",
                paymentProvider = cleanProvider,
                proposedExpiryEpochMs = proposedExpiry,
                lifetimeAccess = plan.isLifetime,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("checkoutSessions").document(sessionId)
                .set(pendingSession.toCreateMap()).await()

            val baseUrl = resolveBillingApiBaseUrl()
            if (baseUrl.isBlank()) {
                val msg = "Payment gateway URL (BILLING_API_BASE_URL) is not configured. Order $sessionId saved as Pending Verification; server verification with $cleanProvider is required before activating ${plan.displayName}."
                db.collection("companies").document(company.id)
                    .collection("checkoutSessions").document(sessionId)
                    .update(
                        mapOf(
                            "failureReason" to msg.take(240),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                return Result.failure(IllegalStateException(msg))
            }

            val idToken = currentUser.getIdToken(false).await().token
                ?: return Result.failure(IllegalStateException("Unable to fetch verified user token."))
            val json = postJsonWithBearer(
                endpoint = "$baseUrl/createCheckoutSession",
                bearerToken = idToken,
                payload = JSONObject()
                    .put("companyId", company.id)
                    .put("billingCycle", plan.billingCycleCode)
                    .put("sessionId", sessionId)
                    .put("paymentProvider", cleanProvider)
                    .put("promoCode", offer.promoCode ?: "")
                    .put("billingName", billingName ?: company.name)
                    .put("billingAddress", billingAddress ?: company.companyAddress ?: "")
                    .put("customerTaxId", customerTaxId ?: company.vatNumber ?: "")
            )
            val checkoutUrl = json.optString("checkoutUrl").takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("Gateway did not return a checkout URL."))
            val gatewaySessionId = json.optString("gatewaySessionId").takeIf { it.isNotBlank() }

            Result.success(
                pendingSession.copy(
                    checkoutUrl = checkoutUrl,
                    gatewaySessionId = gatewaySessionId,
                    verificationStatus = "PENDING_VERIFICATION"
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun verifyCheckoutPayment(
        company: CompanyDoc,
        sessionId: String,
        actorName: String
    ): Result<String> {
        val currentUser = auth.currentUser ?: return Result.failure(IllegalStateException("Not authenticated"))
        val baseUrl = resolveBillingApiBaseUrl()
        if (baseUrl.isBlank()) {
            return Result.failure(
                IllegalStateException(
                    "Billing verification endpoint (BILLING_API_BASE_URL) is not configured. Payment cannot be verified on device."
                )
            )
        }
        return try {
            val idToken = currentUser.getIdToken(false).await().token
                ?: return Result.failure(IllegalStateException("Unable to authenticate payment verification request."))
            val res = postJsonWithBearer(
                endpoint = "$baseUrl/verifyCheckoutPayment",
                bearerToken = idToken,
                payload = JSONObject()
                    .put("companyId", company.id)
                    .put("sessionId", sessionId)
            )
            val verified = res.optBoolean("verified", false)
            if (!verified) {
                return Result.failure(
                    IllegalStateException(res.optString("error", "Payment has not been verified by gateway."))
                )
            }
            val invoiceNumber = res.optString("invoiceNumber", "VERIFIED")
            appendAudit(
                company.id, company.memberUids.ifEmpty { listOf(currentUser.uid) }, actorName,
                "SUBSCRIPTION_PAYMENT_VERIFIED", "Subscription", company.id,
                "Verified UAE subscription payment ($invoiceNumber • ${res.optString("billingCycle")})"
            )
            Result.success(invoiceNumber)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun cancelPendingCheckoutSession(
        company: CompanyDoc,
        sessionId: String
    ): Result<Unit> {
        auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            db.collection("companies").document(company.id)
                .collection("checkoutSessions").document(sessionId)
                .update(
                    mapOf(
                        "verificationStatus" to "CANCELLED",
                        "failureReason" to "Cancelled by Company Admin before verification",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun cancelRecurringAutoRenew(
        company: CompanyDoc,
        currentSub: SubscriptionDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        val uaePlan = currentSub.uaePlan()
        if (!uaePlan.isRecurring) {
            return Result.failure(IllegalStateException("${uaePlan.displayName} is already a one-time payment with no recurring renewal."))
        }
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            db.collection("companies").document(company.id)
                .collection("subscriptions").document(currentSub.id.ifBlank { "current" })
                .update(
                    mapOf(
                        "autoRenew" to false,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "SUBSCRIPTION_AUTORENEW_CANCELLED", "Subscription", company.id,
                "Disabled recurring renewal for ${uaePlan.displayName}; access continues until expiry"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkSubscriptionRenewals(company: CompanyDoc): Result<String> {
        val currentUser = auth.currentUser ?: return Result.failure(IllegalStateException("Not authenticated"))
        val baseUrl = resolveBillingApiBaseUrl()
        if (baseUrl.isBlank()) {
            return Result.failure(IllegalStateException("Billing API URL not configured for renewal notifications."))
        }
        return try {
            val idToken = currentUser.getIdToken(false).await().token
                ?: return Result.failure(IllegalStateException("Unable to verify user token."))
            val res = postJsonWithBearer(
                endpoint = "$baseUrl/checkSubscriptionRenewals",
                bearerToken = idToken,
                payload = JSONObject().put("companyId", company.id)
            )
            val msg = if (res.optBoolean("reminded", false)) {
                "Renewal reminder generated (${res.optInt("daysRemaining", 0)} day(s) remaining)."
            } else {
                res.optString("reason", "No renewal reminder needed yet.")
            }
            Result.success(msg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveCountryBillingCatalog(
        countryCode: String,
        config: CountryBillingCatalogConfig
    ): Result<Unit> {
        auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val cc = countryCode.trim().uppercase()
            val ref = db.collection("platformConfig").document("billingCatalog")
            val existing = ref.get().await().toObject(GlobalBillingCatalogDoc::class.java) ?: GlobalBillingCatalogDoc()
            val merged = existing.countries.toMutableMap().apply { put(cc, config) }
            ref.set(
                mapOf(
                    "defaultCountryCode" to existing.defaultCountryCode,
                    "countries" to merged,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveCountryTaxRule(
        countryCode: String,
        rule: CountryTaxRuleConfig
    ): Result<Unit> {
        auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val cc = countryCode.trim().uppercase()
            val ref = db.collection("platformConfig").document("taxRules")
            val existing = ref.get().await().toObject(GlobalTaxRulesDoc::class.java) ?: GlobalTaxRulesDoc()
            val merged = existing.countries.toMutableMap().apply { put(cc, rule) }
            ref.set(
                mapOf(
                    "countries" to merged,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun postJsonWithBearer(
        endpoint: String,
        bearerToken: String,
        payload: JSONObject
    ): JSONObject = withContext(Dispatchers.IO) {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $bearerToken")
        }
        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val bodyText = stream.bufferedReader().use { it.readText() }
            val json = runCatching { JSONObject(bodyText) }.getOrDefault(JSONObject())
            if (code !in 200..299) {
                val msg = json.optString("error").ifBlank { "Server returned HTTP $code" }
                throw IllegalStateException(msg)
            }
            json
        } finally {
            conn.disconnect()
        }
    }

    suspend fun grantSupportAccess(
        company: CompanyDoc,
        supportAgentUid: String,
        supportAgentEmail: String?,
        reason: String,
        durationHours: Int,
        actorName: String
    ): Result<String> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val cleanAgentUid = supportAgentUid.trim()
            require(cleanAgentUid.matches(Regex("^[a-zA-Z0-9_\\-]+$"))) {
                "Support Agent Firebase UID must be alphanumeric/dash/underscore."
            }
            require(reason.trim().length >= 5) { "Provide a clear support reason (min 5 chars)." }
            val safeHours = durationHours.coerceIn(1, 72)
            val now = System.currentTimeMillis()
            val expires = now + safeHours * 3_600_000L
            val grantId = "supg_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            // Grant reads strictly require agent UID inside grant.memberUids AND company grant doc active
            val memberUids = (company.memberUids + uid).distinct().take(50)
            val grant = SupportAccessGrantDoc(
                id = grantId,
                companyId = company.id,
                supportAgentUid = cleanAgentUid,
                supportAgentEmail = supportAgentEmail?.trim()?.ifBlank { null },
                authorizedByUid = uid,
                authorizedByName = actorName,
                reason = reason.trim(),
                status = SupportAccessStatus.ACTIVE.name,
                grantedAtEpochMs = now,
                expiresAtEpochMs = expires,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("supportGrants").document(grantId)
                .set(grant.toCreateMap()).await()
            db.collection("companies").document(company.id)
                .update(
                    mapOf(
                        "activeSupportGrantId" to grantId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "SUPPORT_ACCESS_GRANTED", "SupportGrant", grantId,
                "Granted ${safeHours}h support access to $cleanAgentUid: ${reason.trim()}"
            )
            Result.success(grantId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun revokeSupportAccess(
        company: CompanyDoc,
        grant: SupportAccessGrantDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            db.collection("companies").document(company.id)
                .collection("supportGrants").document(grant.id)
                .update(
                    mapOf(
                        "status" to SupportAccessStatus.REVOKED.name,
                        "revokedAtEpochMs" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            db.collection("companies").document(company.id)
                .update(
                    mapOf(
                        "activeSupportGrantId" to FieldValue.delete(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "SUPPORT_ACCESS_REVOKED", "SupportGrant", grant.id,
                "Revoked support grant for ${grant.supportAgentUid}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveCustomDomain(
        company: CompanyDoc,
        hostname: String,
        actorName: String
    ): Result<CustomDomainDoc> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val cleanHost = hostname.trim().lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')
            require(cleanHost.contains('.') && cleanHost.length in 4..120 && !cleanHost.contains(' ')) {
                "Enter a valid domain hostname (e.g. erp.yourcompany.com)."
            }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val domId = "dom_${DeviceIdentityHelper.sha256Hex(cleanHost).take(12)}"
            val token = "stockora-verify=${DeviceIdentityHelper.sha256Hex("${company.id}:$cleanHost").take(24)}"
            val doc = CustomDomainDoc(
                id = domId,
                companyId = company.id,
                hostname = cleanHost,
                verificationToken = token,
                verificationStatus = "PENDING_DNS",
                tlsStatus = "PENDING_PROVISION",
                cnameVerified = false,
                txtVerified = false,
                primaryDomain = true,
                redirectToPrimary = true,
                configuredByUid = uid,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("customDomains").document(domId)
                .set(doc.toCreateMap()).await()
            appendAudit(
                company.id, memberUids, actorName,
                "CUSTOM_DOMAIN_SAVED", "CustomDomain", domId,
                "Added domain $cleanHost (locked pending DNS TXT & CNAME verification)"
            )
            Result.success(doc)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun verifyCustomDomain(
        company: CompanyDoc,
        domainId: String,
        actorName: String
    ): Result<String> {
        val currentUser = auth.currentUser ?: return Result.failure(IllegalStateException("Not authenticated"))
        val baseUrl = resolveBillingApiBaseUrl()
        if (baseUrl.isBlank()) {
            return Result.failure(
                IllegalStateException("Cloud verification URL (BILLING_API_BASE_URL) is not configured yet. Configure CNAME + TXT DNS records before server verification.")
            )
        }
        return try {
            val idToken = currentUser.getIdToken(false).await().token
                ?: return Result.failure(IllegalStateException("Unable to verify user ID token."))
            val json = postJsonWithBearer(
                endpoint = "$baseUrl/verifyCustomDomainTxt",
                bearerToken = idToken,
                payload = JSONObject()
                    .put("companyId", company.id)
                    .put("domainId", domainId)
            )
            val verified = json.optBoolean("verified", false)
            val host = json.optString("hostname", domainId)
            val msg = json.optString("message").takeIf { it.isNotBlank() }
                ?: if (verified) "Domain $host verified (TXT + CNAME) & SSL active." else "DNS TXT or CNAME still pending for $host."
            if (verified) {
                appendAudit(
                    company.id, company.memberUids.ifEmpty { listOf(currentUser.uid) }, actorName,
                    "CUSTOM_DOMAIN_VERIFIED", "CustomDomain", domainId,
                    "Verified DNS TXT & CNAME + TLS for $host"
                )
            }
            Result.success(msg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun removeCustomDomain(
        company: CompanyDoc,
        domain: CustomDomainDoc,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val domId = domain.id.ifBlank { "dom_${DeviceIdentityHelper.sha256Hex(domain.hostname).take(12)}" }
            db.collection("companies").document(company.id)
                .collection("customDomains").document(domId)
                .delete().await()
            if (company.customDomainHost == domain.hostname) {
                db.collection("companies").document(company.id)
                    .update(mapOf("customDomainHost" to "", "updatedAt" to FieldValue.serverTimestamp()))
                    .await()
            }
            appendAudit(
                company.id, company.memberUids.ifEmpty { listOf(uid) }, actorName,
                "CUSTOM_DOMAIN_REMOVED", "CustomDomain", domId,
                "Removed custom domain ${domain.hostname}"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchSuperAdminMetrics(
        fallbackCompanies: List<CompanyDoc>
    ): Result<SuperAdminPlatformMetrics> {
        val currentUser = auth.currentUser ?: return Result.failure(IllegalStateException("Not authenticated"))
        val baseUrl = resolveBillingApiBaseUrl()
        if (baseUrl.isNotBlank()) {
            val serverResult = runCatching {
                val idToken = currentUser.getIdToken(false).await().token
                    ?: throw IllegalStateException("Missing auth token")
                val json = postJsonWithBearer(
                    endpoint = "$baseUrl/getSuperAdminDashboardMetrics",
                    bearerToken = idToken,
                    payload = JSONObject()
                )
                val subs = json.optJSONObject("subscriptionsSummary") ?: JSONObject()
                val pay = json.optJSONObject("paymentStatus") ?: JSONObject()
                val portal = json.optJSONObject("portalHealth") ?: JSONObject()
                val grantsObj = json.optJSONObject("supportGrants") ?: JSONObject()

                val countriesArr = json.optJSONArray("companiesByCountry")
                val countries = buildList {
                    if (countriesArr != null) {
                        for (i in 0 until countriesArr.length()) {
                            val item = countriesArr.getJSONObject(i)
                            add(
                                CountryCompanyStats(
                                    countryCode = item.optString("countryCode", "AE"),
                                    total = item.optInt("total", 0),
                                    active = item.optInt("active", 0),
                                    trial = item.optInt("trial", 0),
                                    expired = item.optInt("expired", 0)
                                )
                            )
                        }
                    }
                }
                val revArr = json.optJSONArray("revenueByCurrency")
                val revList = buildList {
                    if (revArr != null) {
                        for (i in 0 until revArr.length()) {
                            val item = revArr.getJSONObject(i)
                            add(
                                CurrencyRevenueStats(
                                    currencyCode = item.optString("currencyCode", "AED"),
                                    grossRevenue = item.optDouble("grossRevenue", 0.0),
                                    taxCollected = item.optDouble("taxCollected", 0.0),
                                    paidInvoices = item.optInt("paidInvoices", 0),
                                    refundedCount = item.optInt("refundedCount", 0)
                                )
                            )
                        }
                    }
                }
                val verArr = json.optJSONArray("appVersions")
                val verList = buildList {
                    if (verArr != null) {
                        for (i in 0 until verArr.length()) {
                            val item = verArr.getJSONObject(i)
                            add(
                                AppVersionStats(
                                    appVersion = item.optString("appVersion", BuildConfig.VERSION_NAME),
                                    deviceCount = item.optInt("deviceCount", 0),
                                    activeDevices = item.optInt("activeDevices", 0)
                                )
                            )
                        }
                    }
                }
                val grantsArr = grantsObj.optJSONArray("recent")
                val grantsList = buildList {
                    if (grantsArr != null) {
                        for (i in 0 until grantsArr.length()) {
                            val item = grantsArr.getJSONObject(i)
                            add(
                                SupportGrantSummaryItem(
                                    id = item.optString("id"),
                                    companyId = item.optString("companyId"),
                                    reason = item.optString("reason"),
                                    status = item.optString("status"),
                                    expiresAtEpochMs = item.optLong("expiresAtEpochMs", 0L)
                                )
                            )
                        }
                    }
                }
                SuperAdminPlatformMetrics(
                    generatedAtEpochMs = json.optLong("generatedAtEpochMs", System.currentTimeMillis()),
                    zeroLedgerAccessEnforced = json.optBoolean("zeroLedgerAccessEnforced", true),
                    totalCompanies = json.optInt("totalCompanies", fallbackCompanies.size),
                    activeSubscriptions = subs.optInt("activeSubscriptions", 0),
                    trialAccounts = subs.optInt("trialAccounts", 0),
                    expiredAccounts = subs.optInt("expiredAccounts", 0),
                    lifetimeSubscriptions = subs.optInt("lifetimeSubscriptions", 0),
                    verifiedPayments = pay.optInt("VERIFIED", 0),
                    pendingPayments = pay.optInt("PENDING_VERIFICATION", 0),
                    failedPayments = pay.optInt("FAILED", 0),
                    refundedPayments = pay.optInt("REFUNDED", 0),
                    portalStatus = portal.optString("status", "ONLINE"),
                    portalVersion = portal.optString("version", "6.0.0-global-saas"),
                    queryLatencyMs = portal.optLong("queryLatencyMs", 0L),
                    verifiedCustomDomains = portal.optInt("verifiedDomains", 0),
                    pendingCustomDomains = portal.optInt("pendingDomains", 0),
                    totalRegisteredDevices = json.optInt("totalRegisteredDevices", 0),
                    activeSupportGrants = grantsObj.optInt("activeCount", 0),
                    countries = countries,
                    revenueByCurrency = revList,
                    appVersions = verList,
                    recentGrants = grantsList,
                    fromServerEndpoint = true
                )
            }
            if (serverResult.isSuccess) return serverResult
        }
        return Result.success(
            SuperAdminPlatformMetrics.buildMetadataFallback(
                companies = fallbackCompanies,
                appVersionName = BuildConfig.VERSION_NAME
            )
        )
    }

    suspend fun recordBackupMetadata(
        company: CompanyDoc,
        backup: BackupRecordDoc,
        scheduleMode: BackupScheduleMode,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val id = backup.id.ifBlank { "bkp_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
            val clean = backup.copy(
                id = id,
                companyId = company.id,
                scheduleMode = scheduleMode.name,
                createdByUid = uid,
                createdByName = actorName,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("backups").document(id)
                .set(clean.toCreateMap()).await()
            db.collection("companies").document(company.id).update(
                mapOf(
                    "driveBackupSchedule" to scheduleMode.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            appendAudit(
                company.id, memberUids, actorName,
                "BACKUP_CREATED", "Backup", id,
                "Created ${clean.encryptionAlg} backup (${clean.totalRecords} records, ${clean.destination})"
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun postAnnouncement(
        company: CompanyDoc,
        title: String,
        body: String,
        category: String,
        priority: String,
        actorName: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not authenticated"))
        return try {
            require(title.trim().length >= 2 && body.trim().length >= 3) { "Title and message required." }
            val memberUids = company.memberUids.ifEmpty { listOf(uid) }
            val annId = "ann_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val ann = AnnouncementDoc(
                id = annId,
                companyId = company.id,
                title = title.trim(),
                body = body.trim(),
                category = category,
                priority = priority,
                createdByUid = uid,
                createdByName = actorName,
                memberUids = memberUids
            )
            db.collection("companies").document(company.id)
                .collection("announcements").document(annId)
                .set(ann.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkAppUpdateMetadata(): AppReleaseMetadata {
        val currentCode = BuildConfig.VERSION_CODE
        val currentName = BuildConfig.VERSION_NAME
        return try {
            val snap = db.collection("platformConfig").document("androidRelease").get().await()
            if (snap.exists()) {
                val latestCode = (snap.getLong("latestVersionCode") ?: currentCode.toLong()).toInt()
                val latestName = snap.getString("latestVersionName") ?: currentName
                val mandatory = snap.getBoolean("isMandatory") ?: false
                val notes = snap.getString("releaseNotes") ?: "You are running the latest STOCKORA build."
                val url = snap.getString("releasePageUrl") ?: "https://github.com"
                AppReleaseMetadata(currentCode, currentName, latestCode, latestName, mandatory, notes, url)
            } else {
                AppReleaseMetadata(
                    currentVersionCode = currentCode,
                    currentVersionName = currentName,
                    latestVersionCode = currentCode,
                    latestVersionName = currentName,
                    isMandatory = false,
                    releaseNotes = "STOCKORA v$currentName (Build $currentCode) is up to date.",
                    releasePageUrl = "https://github.com"
                )
            }
        } catch (_: Exception) {
            AppReleaseMetadata(
                currentVersionCode = currentCode,
                currentVersionName = currentName,
                latestVersionCode = currentCode,
                latestVersionName = currentName,
                isMandatory = false,
                releaseNotes = "Installed version: v$currentName (Build $currentCode). Connect online to check for updates.",
                releasePageUrl = "https://github.com"
            )
        }
    }

    private suspend fun appendAudit(
        companyId: String,
        memberUids: List<String>,
        actorName: String,
        action: String,
        entityType: String,
        entityId: String,
        summary: String
    ) {
        val uid = auth.currentUser?.uid ?: return
        val logId = "aud_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val log = AuditLogDoc(
            companyId = companyId,
            actorUid = uid,
            actorName = actorName,
            action = action,
            entityType = entityType,
            entityId = entityId,
            summary = summary,
            memberUids = memberUids
        )
        runCatching {
            db.collection("companies").document(companyId)
                .collection("auditLogs").document(logId)
                .set(log.toCreateMap()).await()
        }
    }
}
