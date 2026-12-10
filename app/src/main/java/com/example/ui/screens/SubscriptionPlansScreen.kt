package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.export.ReportExporter
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.logic.SubscriptionPricingCalculator
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.SaasAdminSnapshot
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Locale

data class CheckoutRequestPayload(
    val plan: UaeSubscriptionPlan,
    val paymentProvider: String,
    val promoCode: String?,
    val billingName: String?,
    val billingAddress: String?,
    val customerTaxId: String?
)

@Composable
fun SubscriptionPlansTabContent(
    snapshot: WorkspaceSnapshot,
    saasSnapshot: SaasAdminSnapshot,
    activeCheckoutSession: CheckoutSessionDoc?,
    isBusy: Boolean,
    isAdmin: Boolean,
    onActivateFreeTrial: () -> Unit,
    onStartCheckout: (CheckoutRequestPayload) -> Unit,
    onVerifyPayment: (String) -> Unit,
    onCancelCheckout: (String) -> Unit,
    onCancelAutoRenew: (SubscriptionDoc) -> Unit,
    onCheckRenewalReminders: () -> Unit = {},
    onShowMessage: (String) -> Unit
) {
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val strings = LocalStockoraStrings.current
    val activeLang = AppLanguage.fromCode(snapshot.userProfile?.languageCode ?: company.languageCode)
    val currentSub = saasSnapshot.subscriptions.firstOrNull()
    val currentUaePlan = currentSub?.uaePlan()
        ?: UaeSubscriptionPlan.fromBillingCycle(company.billingCycle, company.subscriptionPlan)
    val tenantStatus = TenantStatus.fromRaw(company.status)
    val effectiveLifetime = company.lifetimeAccess || (currentSub?.lifetimeAccess == true) || currentUaePlan.isLifetime
    val expiryEpochMs = currentSub?.expiryEpochMs?.takeIf { it > 0L } ?: company.subscriptionExpiresAtEpochMs
    val expiryText = SubscriptionPricingCalculator.formatSubscriptionExpiry(
        plan = currentUaePlan,
        expiryEpochMs = expiryEpochMs,
        lifetimeAccess = effectiveLifetime,
        dateFormat = company.dateFormat,
        language = activeLang,
        timeZoneId = company.timeZoneId,
        neverExpiresLabel = strings.accessNeverExpires
    )
    val countryCode = company.countryCode.orEmpty().ifBlank { "AE" }.uppercase(Locale.US)
    val taxRule = remember(company, saasSnapshot.taxRules) {
        SubscriptionPricingCalculator.resolveCountryTaxRule(company, saasSnapshot.taxRules)
    }
    val countryCatalog = saasSnapshot.billingCatalog.countries[countryCode]
        ?: if (countryCode == "AE") GlobalBillingCatalogDoc().countries["AE"] else null
    val trialDays = countryCatalog?.trialDays ?: 30
    val displayCurrency = currentSub?.currencyCode?.ifBlank { null }
        ?: countryCatalog?.currencyCode?.ifBlank { null }
        ?: company.currencyCode.ifBlank { "AED" }

    val isTrialEligible = SubscriptionPricingCalculator.isEligibleForFreeTrial(
        userProfile = snapshot.userProfile,
        existingOwnedCompanies = snapshot.companies.filter { it.id != company.id || it.status != TenantStatus.EXPIRED.name },
        existingSubscriptions = saasSnapshot.subscriptions
    )
    val pendingSessions = (listOfNotNull(activeCheckoutSession) + saasSnapshot.checkoutSessions)
        .distinctBy { it.id }
        .filter { it.verificationStatus == "PENDING_VERIFICATION" }

    var promoCodeInput by remember { mutableStateOf("") }
    var selectedGateway by remember(saasSnapshot.paymentGateways) {
        mutableStateOf(saasSnapshot.paymentGateways.enabledProviders.firstOrNull() ?: "STRIPE")
    }
    var selectedPlanForCheckout by remember { mutableStateOf<UaeSubscriptionPlan?>(null) }

    fun openUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            onShowMessage("Unable to open payment browser: ${it.localizedMessage}")
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("uae_subscription_plans_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Current Subscription Status & Clear Expiry Card
        item {
            val statusColor = when {
                effectiveLifetime && tenantStatus == TenantStatus.ACTIVE -> stockoraSuccessColor()
                tenantStatus == TenantStatus.ACTIVE -> stockoraSuccessColor()
                tenantStatus == TenantStatus.TRIAL -> stockoraWarningColor()
                else -> stockoraDangerColor()
            }
            val statusBg = when {
                effectiveLifetime && tenantStatus == TenantStatus.ACTIVE -> stockoraSuccessBg()
                tenantStatus == TenantStatus.ACTIVE -> stockoraSuccessBg()
                tenantStatus == TenantStatus.TRIAL -> stockoraWarningBg()
                else -> stockoraDangerBg()
            }
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.45f)),
                shadowElevation = 2.dp
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${company.name} • $countryCode ($displayCurrency)",
                                style = MaterialTheme.typography.labelLarge,
                                color = stockoraAccentSubtextColor()
                            )
                            Text(
                                "${currentUaePlan.displayName} • ${taxRule.taxLabel}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        StatusPill(
                            text = if (effectiveLifetime && tenantStatus == TenantStatus.ACTIVE) "LIFETIME ACTIVE" else tenantStatus.label,
                            containerColor = statusBg,
                            contentColor = statusColor
                        )
                    }
                    Text(
                        SubscriptionPricingCalculator.billingRenewalDescription(
                            plan = currentUaePlan,
                            autoRenew = currentSub?.autoRenew ?: currentUaePlan.isRecurring
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (effectiveLifetime) strings.accessExpiryLabel else strings.planExpiryDateLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            expiryText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (effectiveLifetime) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (!effectiveLifetime && expiryEpochMs != null && expiryEpochMs > 0L && !tenantStatus.isWriteRestricted()) {
                        val daysLeft = SubscriptionPricingCalculator.daysRemaining(currentUaePlan, expiryEpochMs)
                        if (daysLeft != Int.MAX_VALUE) {
                            Text(
                                "$daysLeft day(s) remaining • Grace period: ${currentSub?.gracePeriodDays ?: 7} days",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isAdmin && currentSub != null && currentUaePlan.isRecurring && currentSub.autoRenew && tenantStatus == TenantStatus.ACTIVE) {
                            OutlinedButton(
                                onClick = { onCancelAutoRenew(currentSub) },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                            ) {
                                Text("Pause Auto-Renew")
                            }
                        }
                        if (isAdmin && !effectiveLifetime) {
                            OutlinedButton(
                                onClick = onCheckRenewalReminders,
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                            ) {
                                Text("Check Renewal")
                            }
                        }
                    }
                }
            }
        }

        // 2. Promo Code & Gateway Selection Bar
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Payment Gateway & Promo Offer",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        saasSnapshot.paymentGateways.enabledProviders.forEach { gw ->
                            FilterChip(
                                selected = selectedGateway == gw,
                                onClick = { selectedGateway = gw },
                                label = { Text(gw) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = promoCodeInput,
                        onValueChange = { promoCodeInput = it.uppercase(Locale.US) },
                        label = { Text("Promo Code (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 3. All 6 Required Features Included in Every Plan
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = stockoraIndigoBannerBg(),
                border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.35f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Included in Every STOCKORA Plan & Free Trial",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    UaeSubscriptionPlan.coreIncludedFeatures.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { feat ->
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = stockoraSuccessColor(),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(feat, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Pending Gateway Verification Card (Zero Fake Confirmation)
        if (pendingSessions.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Pending Payment Verifications",
                    subtitle = "Plans activate only after server verification with payment gateway"
                )
            }
            items(pendingSessions, key = { it.id }) { session ->
                val plan = UaeSubscriptionPlan.fromBillingCycle(session.billingCycle, session.planCode)
                val sCur = session.currencyCode.ifBlank { displayCurrency }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = stockoraWarningBg(),
                    border = BorderStroke(1.dp, StatusWarning)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${plan.displayName} • ${formatMoney(session.effectiveAmount(), sCur, activeLang)}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            StatusPill(
                                text = "PENDING (${session.paymentProvider})",
                                containerColor = MaterialTheme.colorScheme.surface,
                                contentColor = stockoraWarningColor()
                            )
                        }
                        Text(
                            "Session: ${session.id} • ${session.taxLabel}: ${formatMoney(session.effectiveTaxAmount(), sCur, activeLang)}",
                            style = MaterialTheme.typography.labelSmall
                        )
                        session.failureReason?.let { reason ->
                            Text(reason, style = MaterialTheme.typography.bodySmall, color = stockoraDangerColor())
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            session.checkoutUrl?.let { url ->
                                OutlinedButton(
                                    onClick = { openUrl(url) },
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                ) {
                                    Text("Pay Page")
                                }
                            }
                            Button(
                                onClick = { onVerifyPayment(session.id) },
                                enabled = !isBusy && isAdmin,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("verify_payment_${session.id}")
                            ) {
                                Text("Verify Payment")
                            }
                            TextButton(
                                onClick = { onCancelCheckout(session.id) },
                                enabled = !isBusy && isAdmin
                            ) {
                                Text("Cancel", color = stockoraDangerColor())
                            }
                        }
                    }
                }
            }
        }

        // 5. Free Trial & Dynamic Country Pricing Plans
        item {
            SectionHeader(
                title = "$countryCode ${strings.pricingPlansLabel} ($displayCurrency)",
                subtitle = "${company.timeZoneId} • ${taxRule.taxLabel}"
            )
        }
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (isTrialEligible) StatusSuccess else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                )
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("$trialDays-Day Free Trial", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("${formatMoney(0.0, displayCurrency, activeLang)} • Full 6-feature access", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusPill(
                            text = if (isTrialEligible) "ELIGIBLE" else "NEW CUSTOMERS ONLY",
                            containerColor = if (isTrialEligible) stockoraSuccessBg() else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (isTrialEligible) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isTrialEligible && isAdmin && tenantStatus != TenantStatus.TRIAL && tenantStatus != TenantStatus.ACTIVE) {
                        Button(
                            onClick = onActivateFreeTrial,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("activate_free_trial_button")
                        ) {
                            Text("Start $trialDays-Day Free Trial")
                        }
                    } else {
                        Text(
                            when {
                                tenantStatus == TenantStatus.TRIAL -> "Your workspace is currently using the $trialDays-day free trial."
                                isTrialEligible -> "Available for eligible new customer accounts."
                                else -> "Free trial has already been used on this account."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (countryCatalog == null || countryCatalog.plans.isEmpty() && countryCode != "AE") {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = stockoraWarningBg(),
                    border = BorderStroke(1.dp, StatusWarning)
                ) {
                    Text(
                        "Super Admin has not configured dynamic subscription pricing for $countryCode yet. Switch to Web Portal Super Admin to configure exact $displayCurrency pricing without hardcoded exchange rates.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            val paidPlans = UaeSubscriptionPlan.entries.filter { !it.isTrial }
            items(paidPlans, key = { it.billingCycleCode }) { plan ->
                val offer = SubscriptionPricingCalculator.resolveCountryPlanOffer(
                    plan = plan,
                    countryCode = countryCode,
                    billingCatalog = saasSnapshot.billingCatalog,
                    taxRule = taxRule,
                    promoCode = promoCodeInput.ifBlank { null }
                ) ?: return@items
                val nowMs = System.currentTimeMillis()
                val projectedExpiryMs = SubscriptionPricingCalculator.calculateExpiryInTimeZone(
                    plan = plan,
                    startEpochMs = nowMs,
                    timeZoneId = company.timeZoneId
                )
                val projectedExpiryLabel = SubscriptionPricingCalculator.formatSubscriptionExpiry(
                    plan = plan,
                    expiryEpochMs = projectedExpiryMs,
                    lifetimeAccess = plan.isLifetime,
                    dateFormat = company.dateFormat,
                    language = activeLang,
                    timeZoneId = company.timeZoneId,
                    neverExpiresLabel = strings.accessNeverExpires
                )
                val isCurrent = currentUaePlan == plan && tenantStatus == TenantStatus.ACTIVE
                val priceFormatted = formatMoney(offer.taxBreakdown.totalAmount, offer.currencyCode, activeLang)

                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        width = if (isCurrent || plan.isLifetime) 1.5.dp else 1.dp,
                        color = when {
                            isCurrent -> StatusSuccess
                            plan.isLifetime -> IndigoBlue
                            else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
                        }
                    ),
                    shadowElevation = 2.dp
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(plan.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    plan.badgeText?.let { badge ->
                                        StatusPill(
                                            text = badge,
                                            containerColor = if (plan.isLifetime) stockoraSuccessBg() else stockoraIndigoBannerBg(),
                                            contentColor = if (plan.isLifetime) stockoraSuccessColor() else stockoraAccentSubtextColor()
                                        )
                                    }
                                }
                                Text(
                                    SubscriptionPricingCalculator.billingRenewalDescription(plan, offer.recurringAllowed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                priceFormatted,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            "Subtotal: ${formatMoney(offer.taxBreakdown.subtotalAmount, offer.currencyCode, activeLang)} • ${offer.taxBreakdown.taxLabel}: ${formatMoney(offer.taxBreakdown.taxAmount, offer.currencyCode, activeLang)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (offer.discountAmount > 0.0 && offer.promoCode != null) {
                            Text(
                                "Promo ${offer.promoCode} applied: -${formatMoney(offer.discountAmount, offer.currencyCode, activeLang)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = stockoraSuccessColor(),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            if (plan.isLifetime) "Access Duration: Never Expires (Lifetime)" else "If activated today, expires: $projectedExpiryLabel",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (plan.isLifetime) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurface
                        )
                        Button(
                            onClick = { selectedPlanForCheckout = plan },
                            enabled = !isBusy && isAdmin && !isCurrent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("select_plan_${plan.billingCycleCode.lowercase(Locale.US)}")
                        ) {
                            Text(
                                when {
                                    isCurrent -> "Active Plan"
                                    !isAdmin -> "Admin Only"
                                    else -> "Checkout ${plan.displayName} • $priceFormatted"
                                }
                            )
                        }
                    }
                }
            }
        }

        // 6. Subscription Invoices & Credit Notes
        item {
            SectionHeader(
                title = strings.taxInvoicesTitle,
                subtitle = "Country-specific tax breakdown & multi-currency PDF invoices"
            )
        }
        if (saasSnapshot.subscriptionInvoices.isEmpty()) {
            item {
                Text(
                    "Invoices will appear here after activating the free trial or verifying a paid subscription.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(saasSnapshot.subscriptionInvoices, key = { it.id }) { inv ->
                val invPlan = UaeSubscriptionPlan.fromBillingCycle(inv.billingCycle, inv.planCode)
                val iCur = inv.currencyCode.ifBlank { displayCurrency }
                val invExpiry = SubscriptionPricingCalculator.formatSubscriptionExpiry(
                    plan = invPlan,
                    expiryEpochMs = inv.periodExpiryEpochMs.takeIf { it > 0L },
                    lifetimeAccess = inv.lifetimeAccess,
                    dateFormat = company.dateFormat,
                    language = activeLang,
                    timeZoneId = company.timeZoneId,
                    neverExpiresLabel = strings.accessNeverExpires
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${inv.invoiceNumber} • ${inv.planTitle}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "${formatCompanyDate(inv.issuedAtEpochMs, company.dateFormat, activeLang, company.timeZoneId)} • ${inv.countryCode}/$iCur • ${inv.paymentProvider}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(
                                text = inv.verificationStatus,
                                containerColor = when (inv.verificationStatus) {
                                    "VERIFIED" -> stockoraSuccessBg()
                                    "REFUNDED" -> stockoraDangerBg()
                                    else -> stockoraIndigoBannerBg()
                                },
                                contentColor = when (inv.verificationStatus) {
                                    "VERIFIED" -> stockoraSuccessColor()
                                    "REFUNDED" -> stockoraDangerColor()
                                    else -> stockoraAccentSubtextColor()
                                }
                            )
                        }
                        Text(
                            "Subtotal: ${formatMoney(inv.effectiveSubtotal(), iCur, activeLang)} • ${inv.taxLabel}: ${formatMoney(inv.effectiveTaxAmount(), iCur, activeLang)} • Total: ${formatMoney(inv.effectiveTotal(), iCur, activeLang)}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            "Expiry: $invExpiry${inv.paymentReference?.let { " • Ref: $it" }.orEmpty()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                ReportExporter.exportSubscriptionInvoicePdf(context, company, inv)
                                    .onSuccess { file ->
                                        ReportExporter.shareFile(
                                            context,
                                            file,
                                            "application/pdf",
                                            "STOCKORA Invoice ${inv.invoiceNumber}"
                                        )
                                    }
                                    .onFailure { err ->
                                        onShowMessage(err.localizedMessage ?: "Failed to export PDF invoice.")
                                    }
                            },
                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export $iCur Tax Invoice PDF")
                        }
                    }
                }
            }
        }

        // 7. Payment Gateway History Ledger
        item {
            SectionHeader(
                title = strings.paymentHistoryTitle,
                subtitle = "Verified charges, webhook events, failed attempts & refunds"
            )
        }
        if (saasSnapshot.paymentHistory.isEmpty()) {
            item {
                Text(
                    "No payment gateway ledger events recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(saasSnapshot.paymentHistory, key = { it.id }) { hist ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${hist.eventType} • ${hist.paymentProvider}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Text(
                                "${formatMoney(hist.amount, hist.currencyCode.ifBlank { displayCurrency }, activeLang)} • ${hist.billingCycle}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            hist.reason?.takeIf { it.isNotBlank() }?.let { reasonText ->
                                Text(reasonText, style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor())
                            }
                        }
                        StatusPill(
                            text = hist.status,
                            containerColor = if (hist.status in listOf("FAILED", "REFUNDED")) stockoraDangerBg() else stockoraSuccessBg(),
                            contentColor = if (hist.status in listOf("FAILED", "REFUNDED")) stockoraDangerColor() else stockoraSuccessColor()
                        )
                    }
                }
            }
        }
    }

    // Checkout Confirmation Dialog with Multi-Country Tax Breakdown & Legal Billing Details
    selectedPlanForCheckout?.let { plan ->
        val offer = SubscriptionPricingCalculator.resolveCountryPlanOffer(
            plan = plan,
            countryCode = countryCode,
            billingCatalog = saasSnapshot.billingCatalog,
            taxRule = taxRule,
            promoCode = promoCodeInput.ifBlank { null }
        )
        if (offer == null) {
            selectedPlanForCheckout = null
            onShowMessage("Pricing is not configured for $countryCode yet.")
            return@let
        }
        val nowMs = System.currentTimeMillis()
        val expiryMs = SubscriptionPricingCalculator.calculateExpiryInTimeZone(
            plan = plan,
            startEpochMs = nowMs,
            timeZoneId = company.timeZoneId
        )
        val expiryLabel = SubscriptionPricingCalculator.formatSubscriptionExpiry(
            plan = plan,
            expiryEpochMs = expiryMs,
            lifetimeAccess = plan.isLifetime,
            dateFormat = company.dateFormat,
            language = activeLang,
            timeZoneId = company.timeZoneId,
            neverExpiresLabel = strings.accessNeverExpires
        )
        var billingNameInput by remember(company.id) { mutableStateOf(company.name) }
        var billingTaxIdInput by remember(company.id) { mutableStateOf(company.vatNumber.orEmpty()) }
        var billingAddressInput by remember(company.id) { mutableStateOf(company.companyAddress.orEmpty()) }

        AlertDialog(
            onDismissRequest = { selectedPlanForCheckout = null },
            title = { Text("Checkout • ${plan.displayName} ($selectedGateway)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        SubscriptionPricingCalculator.billingRenewalDescription(plan, offer.recurringAllowed),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings.subtotalLabel, style = MaterialTheme.typography.bodySmall)
                        Text(formatMoney(offer.taxBreakdown.subtotalAmount, offer.currencyCode, activeLang), style = MaterialTheme.typography.bodySmall)
                    }
                    offer.taxBreakdown.components.forEach { comp ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${comp.name} (${String.format(Locale.US, "%.1f", comp.ratePercent)}%)", style = MaterialTheme.typography.bodySmall)
                            Text(formatMoney(comp.amount, offer.currencyCode, activeLang), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (offer.discountAmount > 0.0) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Discount (${offer.promoCode})", style = MaterialTheme.typography.bodySmall, color = stockoraSuccessColor())
                            Text("-${formatMoney(offer.discountAmount, offer.currencyCode, activeLang)}", style = MaterialTheme.typography.bodySmall, color = stockoraSuccessColor())
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings.totalPayableLabel, fontWeight = FontWeight.Bold)
                        Text(formatMoney(offer.taxBreakdown.totalAmount, offer.currencyCode, activeLang), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(strings.accessExpiryLabel, style = MaterialTheme.typography.bodySmall)
                        Text(expiryLabel, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider()
                    OutlinedTextField(
                        value = billingNameInput,
                        onValueChange = { billingNameInput = it },
                        label = { Text(strings.legalBillingName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = billingTaxIdInput,
                        onValueChange = { billingTaxIdInput = it },
                        label = { Text(strings.taxIdLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = billingAddressInput,
                        onValueChange = { billingAddressInput = it },
                        label = { Text(strings.billingAddressLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        strings.securityNoticeNoRawCards,
                        style = MaterialTheme.typography.labelSmall,
                        color = stockoraAccentSubtextColor()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedPlanForCheckout = null
                        onStartCheckout(
                            CheckoutRequestPayload(
                                plan = plan,
                                paymentProvider = selectedGateway,
                                promoCode = offer.promoCode,
                                billingName = billingNameInput.ifBlank { null },
                                billingAddress = billingAddressInput.ifBlank { null },
                                customerTaxId = billingTaxIdInput.ifBlank { null }
                            )
                        )
                    },
                    enabled = !isBusy,
                    modifier = Modifier.testTag("confirm_secure_checkout")
                ) {
                    Text("Proceed to $selectedGateway")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedPlanForCheckout = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
