package com.example.domain.logic

import com.example.domain.model.AppLanguage
import com.example.domain.model.CompanyDoc
import com.example.domain.model.CountryBillingCatalogConfig
import com.example.domain.model.CountryTaxRuleConfig
import com.example.domain.model.GlobalBillingCatalogDoc
import com.example.domain.model.GlobalTaxRulesDoc
import com.example.domain.model.SaasModule
import com.example.domain.model.SubscriptionDoc
import com.example.domain.model.SubscriptionPlan
import com.example.domain.model.TaxComponentItem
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

data class InternationalTaxBreakdown(
    val subtotalAmount: Double,
    val taxRatePercent: Double,
    val taxAmount: Double,
    val totalAmount: Double,
    val currencyCode: String,
    val taxRuleCode: String,
    val taxLabel: String,
    val taxInclusive: Boolean,
    val components: List<TaxComponentItem>
)

data class ResolvedCountryPlanOffer(
    val plan: UaeSubscriptionPlan,
    val countryCode: String,
    val currencyCode: String,
    val listPrice: Double,
    val discountAmount: Double,
    val promoCode: String?,
    val taxBreakdown: InternationalTaxBreakdown,
    val recurringAllowed: Boolean,
    val trialDays: Int,
    val gracePeriodDays: Int,
    val reminderDaysBefore: Int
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
        language: AppLanguage = AppLanguage.EN,
        timeZoneId: String? = null,
        neverExpiresLabel: String = "Never Expires (Lifetime Access)"
    ): String {
        if (lifetimeAccess || plan.isLifetime) {
            return neverExpiresLabel
        }
        if (expiryEpochMs == null || expiryEpochMs <= 0L) {
            return "No active expiry date"
        }
        return formatCompanyDate(expiryEpochMs, dateFormat, language, timeZoneId)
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

    fun calculateExpiryInTimeZone(
        plan: UaeSubscriptionPlan,
        startEpochMs: Long,
        timeZoneId: String? = "UTC",
        customTrialDays: Int = 30
    ): Long {
        if (plan.isLifetime) return 0L
        val tz = try {
            if (timeZoneId.isNullOrBlank()) TimeZone.getTimeZone("UTC") else TimeZone.getTimeZone(timeZoneId)
        } catch (_: Exception) {
            TimeZone.getTimeZone("UTC")
        }
        val cal = Calendar.getInstance(tz, Locale.US).apply {
            timeInMillis = startEpochMs
        }
        when (plan) {
            UaeSubscriptionPlan.FREE_TRIAL -> cal.add(Calendar.DAY_OF_YEAR, customTrialDays.coerceIn(1, 90))
            UaeSubscriptionPlan.MONTHLY -> cal.add(Calendar.DAY_OF_YEAR, 30)
            UaeSubscriptionPlan.YEARLY -> cal.add(Calendar.YEAR, 1)
            UaeSubscriptionPlan.FIVE_YEAR -> cal.add(Calendar.YEAR, 5)
            UaeSubscriptionPlan.SEVEN_YEAR -> cal.add(Calendar.YEAR, 7)
            UaeSubscriptionPlan.LIFETIME -> return 0L
        }
        return cal.timeInMillis
    }

    fun resolveCountryTaxRule(
        company: CompanyDoc?,
        taxRulesDoc: GlobalTaxRulesDoc?
    ): CountryTaxRuleConfig {
        val cc = company?.countryCode?.trim()?.uppercase(Locale.US)?.ifBlank { "AE" } ?: "AE"
        val configured = taxRulesDoc?.countries?.get(cc)
            ?: GlobalTaxRulesDoc().countries[cc]
        if (configured != null) return configured
        val rate = (company?.taxRatePercent ?: 0.0).coerceIn(0.0, 100.0)
        val ruleCode = company?.taxRuleCode?.ifBlank { "${cc}_TAX" } ?: "${cc}_TAX"
        val label = "$ruleCode (${String.format(Locale.US, "%.2f", rate).trimEnd('0').trimEnd('.')}%)"
        return CountryTaxRuleConfig(
            taxRuleCode = ruleCode,
            taxLabel = label,
            ratePercent = rate,
            taxInclusive = true,
            components = listOf(TaxComponentItem(name = ruleCode, ratePercent = rate, amount = 0.0))
        )
    }

    fun calculateInternationalTaxBreakdown(
        netAmount: Double,
        taxRule: CountryTaxRuleConfig,
        currencyCode: String
    ): InternationalTaxBreakdown {
        val safeAmt = netAmount.coerceAtLeast(0.0)
        val rate = taxRule.ratePercent.coerceIn(0.0, 100.0)
        val cur = currencyCode.ifBlank { "USD" }.take(6).uppercase(Locale.US)
        if (safeAmt == 0.0 || rate == 0.0) {
            return InternationalTaxBreakdown(
                subtotalAmount = round2(safeAmt),
                taxRatePercent = rate,
                taxAmount = 0.0,
                totalAmount = round2(safeAmt),
                currencyCode = cur,
                taxRuleCode = taxRule.taxRuleCode,
                taxLabel = taxRule.taxLabel,
                taxInclusive = taxRule.taxInclusive,
                components = taxRule.components.map { it.copy(amount = 0.0) }
            )
        }
        val subtotal: Double
        val taxAmount: Double
        val total: Double
        if (taxRule.taxInclusive) {
            subtotal = round2(safeAmt / (1.0 + rate / 100.0))
            taxAmount = round2(safeAmt - subtotal)
            total = round2(safeAmt)
        } else {
            subtotal = round2(safeAmt)
            taxAmount = round2(subtotal * (rate / 100.0))
            total = round2(subtotal + taxAmount)
        }
        val rawComps = taxRule.components.ifEmpty {
            listOf(TaxComponentItem(name = taxRule.taxLabel, ratePercent = rate, amount = 0.0))
        }
        val weightSum = rawComps.sumOf { it.ratePercent }.takeIf { it > 0.0 } ?: rate
        var allocated = 0.0
        val computedComps = rawComps.mapIndexed { idx, comp ->
            val compAmt = if (idx == rawComps.lastIndex) {
                round2((taxAmount - allocated).coerceAtLeast(0.0))
            } else {
                round2(taxAmount * (comp.ratePercent / weightSum))
            }
            allocated += compAmt
            comp.copy(amount = compAmt)
        }
        return InternationalTaxBreakdown(
            subtotalAmount = subtotal,
            taxRatePercent = rate,
            taxAmount = taxAmount,
            totalAmount = total,
            currencyCode = cur,
            taxRuleCode = taxRule.taxRuleCode,
            taxLabel = taxRule.taxLabel,
            taxInclusive = taxRule.taxInclusive,
            components = computedComps
        )
    }

    /**
     * Resolves country pricing dynamically from [billingCatalog].
     * Returns null when a non-AE country has not been configured by Super Admin —
     * never uses hardcoded FX exchange rates.
     */
    fun resolveCountryPlanOffer(
        plan: UaeSubscriptionPlan,
        countryCode: String,
        billingCatalog: GlobalBillingCatalogDoc?,
        taxRule: CountryTaxRuleConfig,
        promoCode: String? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ResolvedCountryPlanOffer? {
        if (plan.isTrial) return null
        val cc = countryCode.trim().uppercase(Locale.US).ifBlank { "AE" }
        val countryCfg: CountryBillingCatalogConfig? = billingCatalog?.countries?.get(cc)
            ?: if (cc == "AE") GlobalBillingCatalogDoc().countries["AE"] else null
        if (countryCfg == null) return null

        val listPrice = countryCfg.plans[plan.billingCycleCode]
            ?: if (cc == "AE") plan.priceAed else null
        listPrice ?: return null

        val cleanPromo = promoCode?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
        val matchedPromo = if (cleanPromo != null) {
            countryCfg.promos.firstOrNull { promo ->
                promo.active &&
                    promo.code.trim().equals(cleanPromo, ignoreCase = true) &&
                    (promo.expiresEpochMs <= 0L || nowEpochMs <= promo.expiresEpochMs)
            }
        } else null

        val overriddenPrice = matchedPromo?.planPrices?.get(plan.billingCycleCode) ?: listPrice
        val discountPct = (matchedPromo?.discountPercent ?: 0.0).coerceIn(0.0, 90.0)
        val discountAmt = round2(overriddenPrice * (discountPct / 100.0))
        val netPrice = round2((overriddenPrice - discountAmt).coerceAtLeast(0.0))
        val breakdown = calculateInternationalTaxBreakdown(netPrice, taxRule, countryCfg.currencyCode)
        val recurringAllowed = plan.isRecurring && countryCfg.recurringEnabled && !plan.isOneTimePayment

        return ResolvedCountryPlanOffer(
            plan = plan,
            countryCode = cc,
            currencyCode = breakdown.currencyCode,
            listPrice = round2(overriddenPrice),
            discountAmount = discountAmt,
            promoCode = matchedPromo?.code?.uppercase(Locale.US),
            taxBreakdown = breakdown,
            recurringAllowed = recurringAllowed,
            trialDays = countryCfg.trialDays.coerceIn(1, 90),
            gracePeriodDays = countryCfg.gracePeriodDays.coerceIn(0, 60),
            reminderDaysBefore = countryCfg.reminderDaysBefore.coerceIn(1, 30)
        )
    }

    private fun round2(value: Double): Double = (value * 100.0).roundToLong() / 100.0
}
