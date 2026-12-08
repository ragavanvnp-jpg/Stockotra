package com.example.domain.logic

import com.example.domain.model.AppLanguage
import com.example.domain.model.CompanyDoc
import com.example.domain.model.SaasModule
import com.example.domain.model.SubscriptionDoc
import com.example.domain.model.SubscriptionPlan
import com.example.domain.model.TenantStatus
import com.example.domain.model.UaeSubscriptionPlan
import com.example.domain.model.UserProfileDoc
import com.example.domain.model.formatCompanyDate
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToLong

data class UaeVatBreakdown(
    val subtotalAed: Double,
    val vatRatePercent: Double,
    val vatAmountAed: Double,
    val totalAed: Double
)

object SubscriptionPricingCalculator {
    private val dubaiTimeZone: TimeZone = TimeZone.getTimeZone("Asia/Dubai")

    fun calculateExpiryEpochMs(
        plan: UaeSubscriptionPlan,
        startEpochMs: Long
    ): Long {
        if (plan.isLifetime) return 0L
        val cal = Calendar.getInstance(dubaiTimeZone, Locale.US).apply {
            timeInMillis = startEpochMs
        }
        when (plan) {
            UaeSubscriptionPlan.FREE_TRIAL, UaeSubscriptionPlan.MONTHLY -> cal.add(Calendar.DAY_OF_YEAR, 30)
            UaeSubscriptionPlan.YEARLY -> cal.add(Calendar.YEAR, 1)
            UaeSubscriptionPlan.FIVE_YEAR -> cal.add(Calendar.YEAR, 5)
            UaeSubscriptionPlan.SEVEN_YEAR -> cal.add(Calendar.YEAR, 7)
            UaeSubscriptionPlan.LIFETIME -> return 0L
        }
        return cal.timeInMillis
    }

    fun isSubscriptionExpired(
        plan: UaeSubscriptionPlan,
        status: TenantStatus,
        expiryEpochMs: Long?,
        lifetimeAccess: Boolean = plan.isLifetime,
        gracePeriodDays: Int = 7,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if ((lifetimeAccess || plan.isLifetime) && status == TenantStatus.ACTIVE) {
            return false
        }
        if (status.isWriteRestricted()) {
            return true
        }
        if (expiryEpochMs == null || expiryEpochMs <= 0L) {
            return false
        }
        val graceMs = gracePeriodDays.coerceAtLeast(0).toLong() * 86_400_000L
        return nowEpochMs > expiryEpochMs + graceMs
    }

    fun daysRemaining(
        plan: UaeSubscriptionPlan,
        expiryEpochMs: Long?,
        lifetimeAccess: Boolean = plan.isLifetime,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Int {
        if (lifetimeAccess || plan.isLifetime || expiryEpochMs == null || expiryEpochMs <= 0L) {
            return Int.MAX_VALUE
        }
        val diff = expiryEpochMs - nowEpochMs
        if (diff <= 0L) return 0
        return ((diff + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(0)
    }

    fun formatSubscriptionExpiry(
        plan: UaeSubscriptionPlan,
        expiryEpochMs: Long?,
        lifetimeAccess: Boolean = plan.isLifetime,
        dateFormat: String? = "yyyy-MM-dd",
        language: AppLanguage = AppLanguage.EN
    ): String {
        if (lifetimeAccess || plan.isLifetime) {
            return "Never Expires (Lifetime Access)"
        }
        if (expiryEpochMs == null || expiryEpochMs <= 0L) {
            return "No active expiry date"
        }
        return formatCompanyDate(expiryEpochMs, dateFormat, language)
    }

    fun isEligibleForFreeTrial(
        userProfile: UserProfileDoc?,
        existingOwnedCompanies: List<CompanyDoc>,
        existingSubscriptions: List<SubscriptionDoc> = emptyList()
    ): Boolean {
        if (userProfile?.freeTrialUsed == true) return false
        if (!userProfile?.freeTrialCompanyId.isNullOrBlank()) return false
        val hasPriorTrialSub = existingSubscriptions.any {
            it.planCode == SubscriptionPlan.FREE_TRIAL.name ||
                it.billingCycle == UaeSubscriptionPlan.FREE_TRIAL.billingCycleCode
        }
        if (hasPriorTrialSub) return false
        val currentUid = userProfile?.userId
        val ownedCompanies = if (currentUid.isNullOrBlank()) {
            existingOwnedCompanies
        } else {
            existingOwnedCompanies.filter { it.ownerId == currentUid }
        }
        return ownedCompanies.isEmpty()
    }

    fun computeUaeVatBreakdown(totalInclusiveAed: Double): UaeVatBreakdown {
        val safeTotal = totalInclusiveAed.coerceAtLeast(0.0)
        if (safeTotal == 0.0) {
            return UaeVatBreakdown(subtotalAed = 0.0, vatRatePercent = 5.0, vatAmountAed = 0.0, totalAed = 0.0)
        }
        val subtotal = round2(safeTotal / 1.05)
        val vat = round2(safeTotal - subtotal)
        return UaeVatBreakdown(
            subtotalAed = subtotal,
            vatRatePercent = 5.0,
            vatAmountAed = vat,
            totalAed = round2(safeTotal)
        )
    }

    fun hasAllCoreFeatures(enabledModules: List<String>): Boolean {
        return SaasModule.coreLaunchModuleNames.all { it in enabledModules }
    }

    fun ensureCoreModulesEnabled(existingModules: List<String>): List<String> {
        return (existingModules + SaasModule.coreLaunchModuleNames).distinct()
    }

    fun billingRenewalDescription(plan: UaeSubscriptionPlan, autoRenew: Boolean): String = when {
        plan.isLifetime -> "One-time payment (AED 499) • No recurring renewal • Never expires"
        plan.isOneTimePayment && !plan.isTrial ->
            "One-time payment (${plan.formattedPriceAed()}) • No recurring renewal"
        plan.isTrial -> "30-day free trial for eligible new customers • No automatic charge"
        autoRenew -> "Recurring ${plan.displayName.lowercase(Locale.US)} renewal • Cancel anytime"
        else -> "Recurring renewal paused (will not auto-renew at expiry)"
    }

    private fun round2(value: Double): Double = (value * 100.0).roundToLong() / 100.0
}
