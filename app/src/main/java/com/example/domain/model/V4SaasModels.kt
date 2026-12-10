package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CompanyDeviceDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val osVersion: String = "",
    val appVersion: String = "",
    val assignedUserUid: String = "",
    val assignedUserName: String = "",
    val approvalStatus: String = DeviceApprovalStatus.ACTIVE.name,
    val lastSyncEpochMs: Long = 0L,
    val pendingQueueCount: Int = 0,
    val failedQueueCount: Int = 0,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "deviceId" to deviceId.take(128),
        "deviceName" to deviceName.take(100),
        "osVersion" to osVersion.take(64),
        "appVersion" to appVersion.take(32),
        "assignedUserUid" to assignedUserUid.take(128),
        "assignedUserName" to assignedUserName.take(80),
        "approvalStatus" to DeviceApprovalStatus.fromRaw(approvalStatus).name,
        "lastSyncEpochMs" to lastSyncEpochMs.coerceAtLeast(0L),
        "pendingQueueCount" to pendingQueueCount.coerceAtLeast(0),
        "failedQueueCount" to failedQueueCount.coerceAtLeast(0),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class SubscriptionDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val planCode: String = SubscriptionPlan.FREE_TRIAL.name,
    val billingCycle: String = "MONTHLY",
    val status: String = TenantStatus.ACTIVE.name,
    val startEpochMs: Long = 0L,
    val expiryEpochMs: Long = 0L,
    val gracePeriodDays: Int = 7,
    val autoRenew: Boolean = true,
    val lifetimeAccess: Boolean = false,
    val oneTimePayment: Boolean = false,
    val priceAmount: Double = 0.0,
    val currencyCode: String = "AED",
    val paymentProvider: String? = null,
    val externalSubscriptionRef: String? = null,
    val verificationStatus: String = "VERIFIED",
    val paymentReference: String? = null,
    val invoiceNumber: String? = null,
    val includedFeatures: List<String> = UaeSubscriptionPlan.coreIncludedFeatures,
    val maxUsers: Int = 50,
    val maxBranches: Int = 15,
    val maxDevices: Int = 25,
    val maxStorageMb: Int = 10240,
    val renewalReminderSent: Boolean = false,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun uaePlan(): UaeSubscriptionPlan = UaeSubscriptionPlan.fromBillingCycle(billingCycle, planCode)

    fun isExpiredNow(nowMs: Long = System.currentTimeMillis()): Boolean {
        val uae = uaePlan()
        if ((lifetimeAccess || uae.isLifetime) && status == TenantStatus.ACTIVE.name) return false
        if (TenantStatus.fromRaw(status).isWriteRestricted()) return true
        return expiryEpochMs > 0L && nowMs > expiryEpochMs + gracePeriodDays.toLong() * 86_400_000L
    }

    fun daysRemaining(nowMs: Long = System.currentTimeMillis()): Int {
        val uae = uaePlan()
        if (lifetimeAccess || uae.isLifetime || expiryEpochMs <= 0L) return Int.MAX_VALUE
        val diff = expiryEpochMs - nowMs
        if (diff <= 0L) return 0
        return ((diff + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(0)
    }

    fun toCreateMap(): Map<String, Any> {
        val allowedCycles = listOf("TRIAL_30D", "MONTHLY", "YEARLY", "FIVE_YEAR", "SEVEN_YEAR", "LIFETIME")
        val cleanCycle = billingCycle.takeIf { it in allowedCycles } ?: "MONTHLY"
        val isLifetimePlan = lifetimeAccess || cleanCycle == "LIFETIME"
        val isOneTime = oneTimePayment || cleanCycle in listOf("TRIAL_30D", "FIVE_YEAR", "SEVEN_YEAR", "LIFETIME")
        return mapOf(
            "companyId" to companyId,
            "planCode" to SubscriptionPlan.fromRaw(planCode).name,
            "billingCycle" to cleanCycle,
            "status" to TenantStatus.fromRaw(status).name,
            "startEpochMs" to startEpochMs.coerceAtLeast(0L),
            "expiryEpochMs" to if (isLifetimePlan) 0L else expiryEpochMs.coerceAtLeast(0L),
            "gracePeriodDays" to gracePeriodDays.coerceIn(0, 60),
            "autoRenew" to (if (isOneTime) false else autoRenew),
            "lifetimeAccess" to isLifetimePlan,
            "oneTimePayment" to isOneTime,
            "priceAmount" to priceAmount.coerceAtLeast(0.0),
            "currencyCode" to currencyCode.take(6).uppercase(),
            "paymentProvider" to paymentProvider?.takeIf { it.isNotBlank() }?.take(40),
            "externalSubscriptionRef" to externalSubscriptionRef?.takeIf { it.isNotBlank() }?.take(128),
            "verificationStatus" to verificationStatus.take(32),
            "paymentReference" to paymentReference?.takeIf { it.isNotBlank() }?.take(128),
            "invoiceNumber" to invoiceNumber?.takeIf { it.isNotBlank() }?.take(48),
            "includedFeatures" to includedFeatures.distinct().take(12),
            "maxUsers" to maxUsers.coerceAtLeast(1),
            "maxBranches" to maxBranches.coerceAtLeast(1),
            "maxDevices" to maxDevices.coerceAtLeast(1),
            "maxStorageMb" to maxStorageMb.coerceAtLeast(50),
            "renewalReminderSent" to renewalReminderSent,
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class TaxComponentItem(
    val name: String = "",
    val ratePercent: Double = 0.0,
    val amount: Double = 0.0
)

@Keep
@IgnoreExtraProperties
data class CheckoutSessionDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val requestedByUid: String = "",
    val requestedByName: String = "",
    val countryCode: String = "AE",
    val billingCycle: String = "MONTHLY",
    val planCode: String = SubscriptionPlan.ENTERPRISE.name,
    val amountAed: Double = 0.0,
    val vatAmountAed: Double = 0.0,
    val amount: Double = 0.0,
    val taxAmount: Double = 0.0,
    val currencyCode: String = "AED",
    val taxRuleCode: String = "UAE_VAT_5",
    val taxLabel: String = "UAE VAT (5%)",
    val taxRatePercent: Double = 5.0,
    val discountAmount: Double = 0.0,
    val promoCode: String? = null,
    val billingName: String? = null,
    val billingAddress: String? = null,
    val customerTaxId: String? = null,
    val isRecurring: Boolean = false,
    val verificationStatus: String = "PENDING_VERIFICATION",
    val paymentProvider: String = "STRIPE",
    val checkoutUrl: String? = null,
    val gatewaySessionId: String? = null,
    val gatewayOrderId: String? = null,
    val paymentReference: String? = null,
    val proposedExpiryEpochMs: Long = 0L,
    val lifetimeAccess: Boolean = false,
    val failureReason: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun effectiveAmount(): Double = if (amount > 0.0) amount else amountAed
    fun effectiveTaxAmount(): Double = if (taxAmount > 0.0) taxAmount else vatAmountAed

    fun toCreateMap(): Map<String, Any> {
        val cleanCur = currencyCode.ifBlank { "AED" }.take(6).uppercase()
        val effAmt = effectiveAmount().coerceAtLeast(0.0)
        val effTax = effectiveTaxAmount().coerceAtLeast(0.0)
        return mapOf(
            "companyId" to companyId,
            "requestedByUid" to requestedByUid.take(128),
            "requestedByName" to requestedByName.take(80),
            "countryCode" to countryCode.ifBlank { "AE" }.take(8).uppercase(),
            "billingCycle" to billingCycle.take(20),
            "planCode" to SubscriptionPlan.fromRaw(planCode).name,
            "amountAed" to (if (amountAed > 0.0) amountAed else effAmt).coerceAtLeast(0.0),
            "vatAmountAed" to (if (vatAmountAed > 0.0) vatAmountAed else effTax).coerceAtLeast(0.0),
            "amount" to effAmt,
            "taxAmount" to effTax,
            "currencyCode" to cleanCur,
            "taxRuleCode" to taxRuleCode.take(40),
            "taxLabel" to taxLabel.take(64),
            "taxRatePercent" to taxRatePercent.coerceIn(0.0, 100.0),
            "discountAmount" to discountAmount.coerceAtLeast(0.0),
            "promoCode" to promoCode?.takeIf { it.isNotBlank() }?.take(40),
            "billingName" to billingName?.takeIf { it.isNotBlank() }?.take(100),
            "billingAddress" to billingAddress?.takeIf { it.isNotBlank() }?.take(240),
            "customerTaxId" to customerTaxId?.takeIf { it.isNotBlank() }?.take(48),
            "isRecurring" to isRecurring,
            "verificationStatus" to verificationStatus.take(32),
            "paymentProvider" to paymentProvider.take(40),
            "checkoutUrl" to checkoutUrl?.takeIf { it.isNotBlank() }?.take(512),
            "gatewaySessionId" to gatewaySessionId?.takeIf { it.isNotBlank() }?.take(128),
            "gatewayOrderId" to gatewayOrderId?.takeIf { it.isNotBlank() }?.take(128),
            "paymentReference" to paymentReference?.takeIf { it.isNotBlank() }?.take(128),
            "proposedExpiryEpochMs" to if (lifetimeAccess) 0L else proposedExpiryEpochMs.coerceAtLeast(0L),
            "lifetimeAccess" to lifetimeAccess,
            "failureReason" to failureReason?.takeIf { it.isNotBlank() }?.take(240),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class SubscriptionInvoiceDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val companyName: String = "",
    val countryCode: String = "AE",
    val invoiceNumber: String = "",
    val planCode: String = SubscriptionPlan.ENTERPRISE.name,
    val billingCycle: String = "MONTHLY",
    val planTitle: String = "",
    val taxRuleCode: String = "UAE_VAT_5",
    val taxLabel: String = "UAE VAT (5%)",
    val taxInclusive: Boolean = true,
    val taxComponents: List<TaxComponentItem> = emptyList(),
    val subtotalAed: Double = 0.0,
    val vatRatePercent: Double = 5.0,
    val vatAmountAed: Double = 0.0,
    val totalAed: Double = 0.0,
    val subtotalAmount: Double = 0.0,
    val taxAmount: Double = 0.0,
    val totalAmount: Double = 0.0,
    val discountAmount: Double = 0.0,
    val promoCode: String? = null,
    val billingName: String? = null,
    val billingAddress: String? = null,
    val customerTaxId: String? = null,
    val relatedInvoiceId: String? = null,
    val currencyCode: String = "AED",
    val paymentType: String = "ONE_TIME",
    val verificationStatus: String = "VERIFIED",
    val paymentProvider: String = "STRIPE",
    val paymentReference: String? = null,
    val issuedAtEpochMs: Long = 0L,
    val periodStartEpochMs: Long = 0L,
    val periodExpiryEpochMs: Long = 0L,
    val lifetimeAccess: Boolean = false,
    val includedFeatures: List<String> = UaeSubscriptionPlan.coreIncludedFeatures,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun effectiveSubtotal(): Double = if (subtotalAmount > 0.0) subtotalAmount else subtotalAed
    fun effectiveTaxAmount(): Double = if (taxAmount > 0.0) taxAmount else vatAmountAed
    fun effectiveTotal(): Double = if (totalAmount > 0.0) totalAmount else totalAed

    fun toCreateMap(): Map<String, Any> {
        val cleanCur = currencyCode.ifBlank { "AED" }.take(6).uppercase()
        val effSub = effectiveSubtotal().coerceAtLeast(0.0)
        val effTax = effectiveTaxAmount().coerceAtLeast(0.0)
        val effTot = effectiveTotal().coerceAtLeast(0.0)
        return mapOf(
            "companyId" to companyId,
            "companyName" to companyName.take(100),
            "countryCode" to countryCode.ifBlank { "AE" }.take(8).uppercase(),
            "invoiceNumber" to invoiceNumber.take(48),
            "planCode" to SubscriptionPlan.fromRaw(planCode).name,
            "billingCycle" to billingCycle.take(20),
            "planTitle" to planTitle.take(80),
            "taxRuleCode" to taxRuleCode.take(40),
            "taxLabel" to taxLabel.take(64),
            "taxInclusive" to taxInclusive,
            "taxComponents" to taxComponents.map {
                mapOf("name" to it.name, "ratePercent" to it.ratePercent, "amount" to it.amount)
            },
            "subtotalAed" to (if (subtotalAed > 0.0) subtotalAed else effSub).coerceAtLeast(0.0),
            "vatRatePercent" to vatRatePercent.coerceIn(0.0, 100.0),
            "vatAmountAed" to (if (vatAmountAed > 0.0) vatAmountAed else effTax).coerceAtLeast(0.0),
            "totalAed" to (if (totalAed > 0.0) totalAed else effTot).coerceAtLeast(0.0),
            "subtotalAmount" to effSub,
            "taxAmount" to effTax,
            "totalAmount" to effTot,
            "discountAmount" to discountAmount.coerceAtLeast(0.0),
            "promoCode" to promoCode?.takeIf { it.isNotBlank() }?.take(40),
            "billingName" to billingName?.takeIf { it.isNotBlank() }?.take(100),
            "billingAddress" to billingAddress?.takeIf { it.isNotBlank() }?.take(240),
            "customerTaxId" to customerTaxId?.takeIf { it.isNotBlank() }?.take(48),
            "relatedInvoiceId" to relatedInvoiceId?.takeIf { it.isNotBlank() }?.take(64),
            "currencyCode" to cleanCur,
            "paymentType" to paymentType.take(24),
            "verificationStatus" to verificationStatus.take(32),
            "paymentProvider" to paymentProvider.take(40),
            "paymentReference" to paymentReference?.takeIf { it.isNotBlank() }?.take(128),
            "issuedAtEpochMs" to issuedAtEpochMs.coerceAtLeast(0L),
            "periodStartEpochMs" to periodStartEpochMs.coerceAtLeast(0L),
            "periodExpiryEpochMs" to if (lifetimeAccess) 0L else periodExpiryEpochMs.coerceAtLeast(0L),
            "lifetimeAccess" to lifetimeAccess,
            "includedFeatures" to includedFeatures.distinct().take(12),
            "memberUids" to memberUids.distinct().take(50),
            "createdAt" to FieldValue.serverTimestamp()
        ).filterValues { it != null } as Map<String, Any>
    }
}

@Keep
@IgnoreExtraProperties
data class SupportAccessGrantDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val supportAgentUid: String = "",
    val supportAgentEmail: String? = null,
    val authorizedByUid: String = "",
    val authorizedByName: String = "",
    val reason: String = "",
    val status: String = SupportAccessStatus.ACTIVE.name,
    val grantedAtEpochMs: Long = 0L,
    val expiresAtEpochMs: Long = 0L,
    val revokedAtEpochMs: Long? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isCurrentlyActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        SupportAccessStatus.fromRaw(status) == SupportAccessStatus.ACTIVE &&
            expiresAtEpochMs > nowMs &&
            revokedAtEpochMs == null

    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "supportAgentUid" to supportAgentUid.take(128),
        "supportAgentEmail" to supportAgentEmail?.takeIf { it.isNotBlank() }?.take(120),
        "authorizedByUid" to authorizedByUid.take(128),
        "authorizedByName" to authorizedByName.take(80),
        "reason" to reason.take(240),
        "status" to SupportAccessStatus.fromRaw(status).name,
        "grantedAtEpochMs" to grantedAtEpochMs.coerceAtLeast(0L),
        "expiresAtEpochMs" to expiresAtEpochMs.coerceAtLeast(0L),
        "revokedAtEpochMs" to revokedAtEpochMs?.takeIf { it > 0L },
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class BackupRecordDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val backupLabel: String = "",
    val destination: String = "LOCAL_ENCRYPTED_FILE",
    val scheduleMode: String = BackupScheduleMode.MANUAL.name,
    val driveFileId: String? = null,
    val sha256Checksum: String = "",
    val encryptionAlg: String = "AES-256-GCM",
    val sizeBytes: Long = 0L,
    val totalRecords: Int = 0,
    val status: String = "VERIFIED",
    val createdByUid: String = "",
    val createdByName: String = "",
    val lastRestoredAtEpochMs: Long? = null,
    val lastRestoredByUid: String? = null,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "backupLabel" to backupLabel.take(120),
        "destination" to destination.take(40),
        "scheduleMode" to BackupScheduleMode.fromRaw(scheduleMode).name,
        "driveFileId" to driveFileId?.takeIf { it.isNotBlank() }?.take(160),
        "sha256Checksum" to sha256Checksum.take(128),
        "encryptionAlg" to encryptionAlg.take(32),
        "sizeBytes" to sizeBytes.coerceAtLeast(0L),
        "totalRecords" to totalRecords.coerceAtLeast(0),
        "status" to status.take(32),
        "createdByUid" to createdByUid.take(128),
        "createdByName" to createdByName.take(80),
        "lastRestoredAtEpochMs" to lastRestoredAtEpochMs?.takeIf { it > 0L },
        "lastRestoredByUid" to lastRestoredByUid?.takeIf { it.isNotBlank() }?.take(128),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class CustomDomainDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val hostname: String = "",
    val verificationToken: String = "",
    val verificationStatus: String = "PENDING_DNS",
    val tlsStatus: String = "PENDING_PROVISION",
    val cnameVerified: Boolean = false,
    val txtVerified: Boolean = false,
    val lastCheckedEpochMs: Long = 0L,
    val sslProvider: String? = null,
    val primaryDomain: Boolean = true,
    val redirectToPrimary: Boolean = true,
    val configuredByUid: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isFullyActive(): Boolean =
        verificationStatus == "VERIFIED" && tlsStatus == "ACTIVE" && cnameVerified && txtVerified

    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "hostname" to hostname.lowercase().trim().take(120),
        "verificationToken" to verificationToken.take(96),
        "verificationStatus" to verificationStatus.take(32),
        "tlsStatus" to tlsStatus.take(32),
        "cnameVerified" to cnameVerified,
        "txtVerified" to txtVerified,
        "lastCheckedEpochMs" to lastCheckedEpochMs.coerceAtLeast(0L),
        "sslProvider" to sslProvider?.takeIf { it.isNotBlank() }?.take(48),
        "primaryDomain" to primaryDomain,
        "redirectToPrimary" to redirectToPrimary,
        "configuredByUid" to configuredByUid.take(128),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
data class CountryCompanyStats(
    val countryCode: String,
    val total: Int,
    val active: Int,
    val trial: Int,
    val expired: Int
)

@Keep
data class CurrencyRevenueStats(
    val currencyCode: String,
    val grossRevenue: Double,
    val taxCollected: Double,
    val paidInvoices: Int,
    val refundedCount: Int
)

@Keep
data class AppVersionStats(
    val appVersion: String,
    val deviceCount: Int,
    val activeDevices: Int
)

@Keep
data class SupportGrantSummaryItem(
    val id: String,
    val companyId: String,
    val reason: String,
    val status: String,
    val expiresAtEpochMs: Long
)

@Keep
data class SuperAdminPlatformMetrics(
    val generatedAtEpochMs: Long = System.currentTimeMillis(),
    val zeroLedgerAccessEnforced: Boolean = true,
    val totalCompanies: Int = 0,
    val activeSubscriptions: Int = 0,
    val trialAccounts: Int = 0,
    val expiredAccounts: Int = 0,
    val lifetimeSubscriptions: Int = 0,
    val verifiedPayments: Int = 0,
    val pendingPayments: Int = 0,
    val failedPayments: Int = 0,
    val refundedPayments: Int = 0,
    val portalStatus: String = "ONLINE",
    val portalVersion: String = "6.0.0-global-saas",
    val queryLatencyMs: Long = 0L,
    val verifiedCustomDomains: Int = 0,
    val pendingCustomDomains: Int = 0,
    val totalRegisteredDevices: Int = 0,
    val activeSupportGrants: Int = 0,
    val countries: List<CountryCompanyStats> = emptyList(),
    val revenueByCurrency: List<CurrencyRevenueStats> = emptyList(),
    val appVersions: List<AppVersionStats> = emptyList(),
    val recentGrants: List<SupportGrantSummaryItem> = emptyList(),
    val fromServerEndpoint: Boolean = false
) {
    companion object {
        fun buildMetadataFallback(
            companies: List<CompanyDoc>,
            appVersionName: String,
            portalStatus: String = "STANDBY",
            latencyMs: Long = 0L
        ): SuperAdminPlatformMetrics {
            val byCountry = companies.groupBy {
                it.countryCode.orEmpty().ifBlank { "AE" }.uppercase()
            }.map { (cc, list) ->
                CountryCompanyStats(
                    countryCode = cc,
                    total = list.size,
                    active = list.count { it.status == TenantStatus.ACTIVE.name },
                    trial = list.count { it.status == TenantStatus.TRIAL.name },
                    expired = list.count {
                        it.status in listOf(
                            TenantStatus.EXPIRED.name,
                            TenantStatus.SUSPENDED.name,
                            TenantStatus.CANCELLED.name
                        )
                    }
                )
            }.sortedByDescending { it.total }
            return SuperAdminPlatformMetrics(
                zeroLedgerAccessEnforced = true,
                totalCompanies = companies.size,
                activeSubscriptions = companies.count { it.status == TenantStatus.ACTIVE.name },
                trialAccounts = companies.count { it.status == TenantStatus.TRIAL.name },
                expiredAccounts = companies.count {
                    it.status in listOf(
                        TenantStatus.EXPIRED.name,
                        TenantStatus.SUSPENDED.name,
                        TenantStatus.CANCELLED.name
                    )
                },
                lifetimeSubscriptions = companies.count { it.lifetimeAccess || it.billingCycle == "LIFETIME" },
                portalStatus = portalStatus,
                portalVersion = "6.0.0-metadata-fallback",
                queryLatencyMs = latencyMs,
                verifiedCustomDomains = companies.count { !it.customDomainHost.isNullOrBlank() },
                appVersions = listOf(AppVersionStats(appVersion = appVersionName, deviceCount = 1, activeDevices = 1)),
                countries = byCountry,
                fromServerEndpoint = false
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class AnnouncementDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val title: String = "",
    val body: String = "",
    val category: String = "SYSTEM",
    val priority: String = "NORMAL",
    val createdByUid: String = "",
    val createdByName: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "companyId" to companyId,
        "title" to title.take(120),
        "body" to body.take(500),
        "category" to category.take(32),
        "priority" to priority.take(24),
        "createdByUid" to createdByUid.take(128),
        "createdByName" to createdByName.take(80),
        "memberUids" to memberUids.distinct().take(50),
        "createdAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

data class AppReleaseMetadata(
    val currentVersionCode: Int,
    val currentVersionName: String,
    val latestVersionCode: Int,
    val latestVersionName: String,
    val isMandatory: Boolean,
    val releaseNotes: String,
    val releasePageUrl: String
)

@Keep
@IgnoreExtraProperties
data class PaymentHistoryDoc(
    @DocumentId val id: String = "",
    val companyId: String = "",
    val eventType: String = "",
    val billingCycle: String = "MONTHLY",
    val paymentProvider: String = "",
    val status: String = "",
    val currencyCode: String = "AED",
    val amount: Double = 0.0,
    val sessionId: String? = null,
    val invoiceNumber: String? = null,
    val paymentReference: String? = null,
    val reason: String? = null,
    val recordedAtEpochMs: Long = 0L,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CountryTaxRuleConfig(
    val taxRuleCode: String = "UAE_VAT_5",
    val taxLabel: String = "UAE VAT (5%)",
    val ratePercent: Double = 5.0,
    val taxInclusive: Boolean = true,
    val components: List<TaxComponentItem> = emptyList()
)

@Keep
@IgnoreExtraProperties
data class GlobalTaxRulesDoc(
    val countries: Map<String, CountryTaxRuleConfig> = mapOf(
        "AE" to CountryTaxRuleConfig(
            taxRuleCode = "UAE_VAT_5",
            taxLabel = "UAE VAT (5%)",
            ratePercent = 5.0,
            taxInclusive = true,
            components = listOf(TaxComponentItem(name = "UAE VAT", ratePercent = 5.0))
        ),
        "IN" to CountryTaxRuleConfig(
            taxRuleCode = "INDIA_GST_18",
            taxLabel = "India GST (18% • CGST + SGST)",
            ratePercent = 18.0,
            taxInclusive = true,
            components = listOf(
                TaxComponentItem(name = "CGST", ratePercent = 9.0),
                TaxComponentItem(name = "SGST", ratePercent = 9.0)
            )
        ),
        "GB" to CountryTaxRuleConfig(
            taxRuleCode = "UK_VAT_20",
            taxLabel = "UK VAT (20%)",
            ratePercent = 20.0,
            taxInclusive = true,
            components = listOf(TaxComponentItem(name = "UK VAT", ratePercent = 20.0))
        ),
        "DE" to CountryTaxRuleConfig(
            taxRuleCode = "EU_VAT_DE_19",
            taxLabel = "Germany MwSt / EU VAT (19%)",
            ratePercent = 19.0,
            taxInclusive = true,
            components = listOf(TaxComponentItem(name = "EU VAT (DE)", ratePercent = 19.0))
        ),
        "US" to CountryTaxRuleConfig(
            taxRuleCode = "US_SALES_TAX",
            taxLabel = "US Sales Tax",
            ratePercent = 8.25,
            taxInclusive = false,
            components = listOf(TaxComponentItem(name = "Sales Tax", ratePercent = 8.25))
        )
    )
)

@Keep
@IgnoreExtraProperties
data class PromoOfferConfig(
    val code: String = "",
    val discountPercent: Double = 0.0,
    val active: Boolean = true,
    val planPrices: Map<String, Double> = emptyMap(),
    val expiresEpochMs: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class CountryBillingCatalogConfig(
    val currencyCode: String = "AED",
    val trialDays: Int = 30,
    val gracePeriodDays: Int = 7,
    val recurringEnabled: Boolean = true,
    val reminderDaysBefore: Int = 7,
    val plans: Map<String, Double> = emptyMap(),
    val promos: List<PromoOfferConfig> = emptyList()
)

@Keep
@IgnoreExtraProperties
data class GlobalBillingCatalogDoc(
    val defaultCountryCode: String = "AE",
    val countries: Map<String, CountryBillingCatalogConfig> = mapOf(
        "AE" to CountryBillingCatalogConfig(
            currencyCode = "AED",
            trialDays = 30,
            gracePeriodDays = 7,
            recurringEnabled = true,
            reminderDaysBefore = 7,
            plans = mapOf(
                "MONTHLY" to 9.0,
                "YEARLY" to 79.0,
                "FIVE_YEAR" to 249.0,
                "SEVEN_YEAR" to 349.0,
                "LIFETIME" to 499.0
            )
        )
    )
)

@Keep
@IgnoreExtraProperties
data class PaymentGatewayConfigDoc(
    val enabledProviders: List<String> = listOf("STRIPE", "RAZORPAY", "PAYPAL"),
    val billingApiBaseUrl: String = ""
)
