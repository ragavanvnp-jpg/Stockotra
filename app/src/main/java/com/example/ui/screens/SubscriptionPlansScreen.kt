package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.example.domain.logic.SubscriptionPricingCalculator
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.SaasAdminSnapshot
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Locale

@Composable
fun SubscriptionPlansTabContent(
    snapshot: WorkspaceSnapshot,
    saasSnapshot: SaasAdminSnapshot,
    activeCheckoutSession: CheckoutSessionDoc?,
    isBusy: Boolean,
    isAdmin: Boolean,
    onActivateFreeTrial: () -> Unit,
    onStartCheckout: (UaeSubscriptionPlan) -> Unit,
    onVerifyPayment: (String) -> Unit,
    onCancelCheckout: (String) -> Unit,
    onCancelAutoRenew: (SubscriptionDoc) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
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
        language = activeLang
    )
    val isTrialEligible = SubscriptionPricingCalculator.isEligibleForFreeTrial(
        userProfile = snapshot.userProfile,
        existingOwnedCompanies = snapshot.companies.filter { it.id != company.id || it.status != TenantStatus.EXPIRED.name },
        existingSubscriptions = saasSnapshot.subscriptions
    )
    val pendingSessions = (listOfNotNull(activeCheckoutSession) + saasSnapshot.checkoutSessions)
        .distinctBy { it.id }
        .filter { it.verificationStatus == "PENDING_VERIFICATION" }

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
                                "Current Subscription • ${company.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = stockoraAccentSubtextColor()
                            )
                            Text(
                                "${currentUaePlan.displayName} (${currentUaePlan.formattedPriceAed()})",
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
                            if (effectiveLifetime) "Access Expiry" else "Plan Expiry Date",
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
                                "$daysLeft day(s) remaining • Grace period: ${currentSub?.gracePeriodDays ?: 7} days (records always remain read-accessible)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (isAdmin && currentSub != null && currentUaePlan.isRecurring && currentSub.autoRenew && tenantStatus == TenantStatus.ACTIVE) {
                        OutlinedButton(
                            onClick = { onCancelAutoRenew(currentSub) },
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.PauseCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pause Recurring Auto-Renewal")
                        }
                    }
                }
            }
        }

        // 2. All 6 Required Features Included in Every Plan
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = stockoraIndigoBannerBg(),
                border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.35f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Included in Every UAE Launch Plan & Free Trial",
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

        // 3. Pending Gateway Verification Card (Zero Fake Confirmation)
        if (pendingSessions.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Pending Payment Verifications",
                    subtitle = "Plans activate only after server verification with Stripe"
                )
            }
            items(pendingSessions, key = { it.id }) { session ->
                val plan = UaeSubscriptionPlan.fromBillingCycle(session.billingCycle, session.planCode)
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
                                "${plan.displayName} • ${formatMoney(session.amountAed, "AED")}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            StatusPill(
                                text = "PENDING VERIFICATION",
                                containerColor = MaterialTheme.colorScheme.surface,
                                contentColor = stockoraWarningColor()
                            )
                        }
                        Text(
                            "Session: ${session.id} • VAT Included: ${formatMoney(session.vatAmountAed, "AED")}",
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

        // 4. 30-Day Free Trial (Eligible New Customers Only)
        item {
            SectionHeader(
                title = "UAE Launch Pricing (AED)",
                subtitle = "Transparent AED pricing • No hidden per-module add-ons"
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
                            Text("30-Day Free Trial", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text("AED 0 • Full 6-feature access for 30 days", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            Text("Start 30-Day Free Trial (AED 0)")
                        }
                    } else {
                        Text(
                            when {
                                tenantStatus == TenantStatus.TRIAL -> "Your workspace is currently using the 30-day free trial."
                                isTrialEligible -> "Available for eligible new customer accounts."
                                else -> "30-day free trial has already been used on this account."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 5. All Paid UAE Plans: Monthly (9), Yearly (79), 5 Years (249), 7 Years (349), Lifetime (499)
        items(UaeSubscriptionPlan.entries.filter { !it.isTrial }, key = { it.billingCycleCode }) { plan ->
            val nowMs = System.currentTimeMillis()
            val projectedExpiryMs = SubscriptionPricingCalculator.calculateExpiryEpochMs(plan, nowMs)
            val projectedExpiryLabel = SubscriptionPricingCalculator.formatSubscriptionExpiry(
                plan = plan,
                expiryEpochMs = projectedExpiryMs,
                lifetimeAccess = plan.isLifetime,
                dateFormat = company.dateFormat,
                language = activeLang
            )
            val isCurrent = currentUaePlan == plan && tenantStatus == TenantStatus.ACTIVE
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
                            Text(plan.renewalLabel(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            plan.formattedPriceAed(),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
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
                                else -> "Checkout ${plan.displayName} • ${plan.formattedPriceAed()}"
                            }
                        )
                    }
                }
            }
        }

        // 6. Subscription Invoices & VAT History
        item {
            SectionHeader(
                title = "Subscription Invoices",
                subtitle = "UAE AED invoices with clear expiry dates & 5% VAT breakdown"
            )
        }
        if (saasSnapshot.subscriptionInvoices.isEmpty()) {
            item {
                Text(
                    "Invoices will appear here after activating the 30-day trial or verifying a paid subscription.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(saasSnapshot.subscriptionInvoices, key = { it.id }) { inv ->
                val invPlan = UaeSubscriptionPlan.fromBillingCycle(inv.billingCycle, inv.planCode)
                val invExpiry = SubscriptionPricingCalculator.formatSubscriptionExpiry(
                    plan = invPlan,
                    expiryEpochMs = inv.periodExpiryEpochMs.takeIf { it > 0L },
                    lifetimeAccess = inv.lifetimeAccess,
                    dateFormat = company.dateFormat,
                    language = activeLang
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
                                    "Issued ${formatCompanyDate(inv.issuedAtEpochMs, company.dateFormat, activeLang)} • ${inv.paymentType.replace('_', ' ')}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(
                                text = inv.verificationStatus,
                                containerColor = if (inv.verificationStatus == "VERIFIED") stockoraSuccessBg() else stockoraIndigoBannerBg(),
                                contentColor = if (inv.verificationStatus == "VERIFIED") stockoraSuccessColor() else stockoraAccentSubtextColor()
                            )
                        }
                        Text(
                            "Subtotal: ${formatMoney(inv.subtotalAed, "AED")} • 5% VAT: ${formatMoney(inv.vatAmountAed, "AED")} • Total: ${formatMoney(inv.totalAed, "AED")}",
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
                            Text("Export UAE Tax Invoice PDF")
                        }
                    }
                }
            }
        }
    }

    // Checkout Confirmation Dialog with UAE VAT Breakdown & Verified Payment Notice
    selectedPlanForCheckout?.let { plan ->
        val nowMs = System.currentTimeMillis()
        val vat = SubscriptionPricingCalculator.computeUaeVatBreakdown(plan.priceAed)
        val expiryMs = SubscriptionPricingCalculator.calculateExpiryEpochMs(plan, nowMs)
        val expiryLabel = SubscriptionPricingCalculator.formatSubscriptionExpiry(
            plan = plan,
            expiryEpochMs = expiryMs,
            lifetimeAccess = plan.isLifetime,
            dateFormat = company.dateFormat,
            language = activeLang
        )
        AlertDialog(
            onDismissRequest = { selectedPlanForCheckout = null },
            title = {
                Text("Checkout • ${plan.displayName}", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        plan.renewalLabel(),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Subtotal (Excl. VAT)", style = MaterialTheme.typography.bodySmall)
                        Text(formatMoney(vat.subtotalAed, "AED"), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("UAE VAT (5%)", style = MaterialTheme.typography.bodySmall)
                        Text(formatMoney(vat.vatAmountAed, "AED"), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total Payable", fontWeight = FontWeight.Bold)
                        Text(plan.formattedPriceAed(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Access Expiry", style = MaterialTheme.typography.bodySmall)
                        Text(
                            expiryLabel,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = if (plan.isLifetime) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    HorizontalDivider()
                    Text(
                        "Includes all 6 core modules: Manual Stock Entry, QR Code Scanning, Inventory Management, Sales & Purchase Management, Customer Management, Business Reports.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Security Notice: You will be redirected to Stripe Checkout. Your subscription activates only after server payment verification.",
                        style = MaterialTheme.typography.labelSmall,
                        color = stockoraAccentSubtextColor()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedPlanForCheckout = null
                        onStartCheckout(plan)
                    },
                    enabled = !isBusy,
                    modifier = Modifier.testTag("confirm_secure_checkout")
                ) {
                    Text("Proceed to Payment")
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
