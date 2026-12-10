package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.logic.ExpiryAlertState
import com.example.domain.logic.StockInventoryLogic
import com.example.domain.model.*
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot

@Composable
fun DashboardScreen(
    snapshot: WorkspaceSnapshot,
    isNetworkOnline: Boolean,
    onSwitchCompany: (String) -> Unit,
    onOpenCreateCompany: () -> Unit,
    onNavigateToInventory: () -> Unit,
    onNavigateToOperations: (TransactionType?) -> Unit,
    onNavigateToReports: () -> Unit,
    onSyncNow: () -> Unit,
    onRetrySync: () -> Unit = onSyncNow,
    onDismissQueueItem: (String) -> Unit,
    onMarkNotificationRead: (String) -> Unit,
    onSaveDashboardWidgets: (List<String>) -> Unit,
    onOpenAiAdvisor: () -> Unit = {},
    onOpenPurchaseCompanies: () -> Unit = {},
    onOpenSmartPurchase: () -> Unit = {},
    onOpenSmartScan: () -> Unit = {},
    onOpenDutyPunch: () -> Unit = {},
    onOpenAttendanceDashboard: () -> Unit = {},
    onOpenStaffMaster: () -> Unit = {},
    onOpenVehicles: () -> Unit = {},
    onOpenCustomers: () -> Unit = {},
    onOpenSalesBilling: () -> Unit = {},
    onOpenDeliveries: () -> Unit = {},
    onOpenAccountsExpenses: () -> Unit = {},
    onOpenStaffPinSwitcher: () -> Unit = {},
    onOpenSyncMonitor: () -> Unit = {},
    onOpenDevicesSubscriptions: () -> Unit = {},
    onOpenSubscriptionPlans: () -> Unit = onOpenDevicesSubscriptions,
    onOpenDriveBackup: () -> Unit = {},
    onOpenSmartTransfer: () -> Unit = {},
    verifiedOperatorMember: CompanyMemberDoc? = null
) {
    val strings = LocalStockoraStrings.current
    val company = snapshot.activeCompany ?: return
    val currency = company.currencyCode
    val activeLang = AppLanguage.fromCode(snapshot.userProfile?.languageCode ?: company.languageCode)
    val currentUaePlan = UaeSubscriptionPlan.fromBillingCycle(company.billingCycle, company.subscriptionPlan)
    val tenantStatus = TenantStatus.fromRaw(company.status)
    val effectiveLifetime = company.lifetimeAccess || currentUaePlan.isLifetime
    val planExpiryLabel = com.example.domain.logic.SubscriptionPricingCalculator.formatSubscriptionExpiry(
        plan = currentUaePlan,
        expiryEpochMs = company.subscriptionExpiresAtEpochMs,
        lifetimeAccess = effectiveLifetime,
        dateFormat = company.dateFormat,
        language = activeLang,
        timeZoneId = company.timeZoneId,
        neverExpiresLabel = strings.accessNeverExpires
    )
    val planDaysLeft = com.example.domain.logic.SubscriptionPricingCalculator.daysRemaining(
        plan = currentUaePlan,
        expiryEpochMs = company.subscriptionExpiresAtEpochMs,
        lifetimeAccess = effectiveLifetime
    )
    val isSubscriptionRestricted = com.example.domain.logic.SubscriptionPricingCalculator.isSubscriptionExpired(
        plan = currentUaePlan,
        status = tenantStatus,
        expiryEpochMs = company.subscriptionExpiresAtEpochMs,
        lifetimeAccess = effectiveLifetime
    )

    var showCompanyPicker by remember { mutableStateOf(false) }
    var showCustomizeDialog by remember { mutableStateOf(false) }
    var showNotificationsDialog by remember { mutableStateOf(false) }
    var showQueueDialog by remember { mutableStateOf(false) }

    val totalRevenue = remember(snapshot.transactions, snapshot.salesOrders) {
        val txRev = snapshot.transactions
            .filter { it.txType == TransactionType.SALE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val v3Rev = snapshot.salesOrders
            .filter { SalesDocType.fromRaw(it.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER) }
            .sumOf { it.grandTotal }
        txRev + v3Rev
    }
    val totalPurchases = remember(snapshot.transactions, snapshot.purchaseOrders) {
        val txP = snapshot.transactions
            .filter { it.txType == TransactionType.PURCHASE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val poP = snapshot.purchaseOrders
            .filter { it.status == PurchaseStatus.RECEIVED.name || it.status == PurchaseStatus.PARTIALLY_RECEIVED.name }
            .sumOf { it.grandTotal }
        txP + poP
    }
    val totalExpenses = remember(snapshot.transactions, snapshot.financialEntries) {
        val txExp = snapshot.transactions
            .filter { it.txType == TransactionType.EXPENSE.name && it.status != TransactionStatus.CANCELLED.name }
            .sumOf { it.totalAmount }
        val finExp = snapshot.financialEntries
            .filter {
                it.entryType == FinanceEntryType.EXPENSE.name &&
                    it.approvalStatus != FinanceApprovalStatus.REJECTED.name &&
                    it.approvalStatus != FinanceApprovalStatus.REVERSED.name
            }.sumOf { it.amount }
        txExp + finExp
    }
    val stockValuation = remember(snapshot.products, snapshot.stockMovements) {
        snapshot.products.sumOf { p ->
            StockInventoryLogic.calculateProductValuation(
                p,
                snapshot.stockMovements,
                CostingMethod.fromRaw(p.costingMethod)
            )
        }
    }
    val lowStockProducts = remember(snapshot.products) {
        snapshot.products.filter { it.active && it.stockQuantity <= it.reorderLevel }
    }
    val expiringCount = remember(snapshot.products) {
        snapshot.products.count {
            val st = StockInventoryLogic.classifyExpiry(it.expiryDateEpochMs)
            st == ExpiryAlertState.EXPIRED || st == ExpiryAlertState.EXPIRING_SOON
        }
    }
    val supplierPayable = remember(snapshot.suppliers) {
        snapshot.suppliers.sumOf { it.currentBalance }
    }
    val customerReceivable = remember(snapshot.customers) {
        snapshot.customers.sumOf { it.currentBalance.coerceAtLeast(0.0) }
    }
    val expiringVehiclesCount = remember(snapshot.vehicles) { snapshot.countExpiringVehicles() }
    val overdueInvoicesCount = remember(snapshot.salesOrders) { snapshot.countOverdueInvoices() }
    val todayCompanyYmd = remember(company.timeZoneId) {
        AttendanceCalculator.formatDateYmd(System.currentTimeMillis(), company.timeZoneId)
    }
    val presentStaffCount = remember(snapshot.attendancePunches, todayCompanyYmd) {
        snapshot.attendancePunches
            .filter { it.localDateYmd == todayCompanyYmd && it.punchType == PunchType.DUTY_IN.name }
            .map { it.staffUid }
            .distinct()
            .size
    }

    val activeWidgets = remember(snapshot.userProfile?.dashboardWidgets) {
        val saved = snapshot.userProfile?.dashboardWidgets
        if (saved.isNullOrEmpty()) DashboardWidgetType.defaultOrder() else saved.distinct()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Premium Royal Navy Multi-tenant Workspace Header
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = RoyalNavy,
                border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.48f)),
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { showCompanyPicker = true }
                                    .padding(vertical = 4.dp, horizontal = 4.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("company_switcher_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Apartment, contentDescription = strings.switchWorkspace, tint = SkyCyan)
                                Column(modifier = Modifier.weight(1f, fill = false)) {
                                    Text(
                                        text = company.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${IndustryType.fromRaw(company.industryType).label} • ${snapshot.activeRole.label}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = RoyalDarkTextSecondary,
                                        maxLines = 1
                                    )
                                }
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = SkyCyan)
                            }
                            DropdownMenu(
                                expanded = showCompanyPicker,
                                onDismissRequest = { showCompanyPicker = false }
                            ) {
                                snapshot.companies.forEach { c ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(c.name, fontWeight = FontWeight.SemiBold)
                                                Text("${c.currencyCode} • ${IndustryType.fromRaw(c.industryType).label}", style = MaterialTheme.typography.bodySmall)
                                            }
                                        },
                                        onClick = {
                                            showCompanyPicker = false
                                            onSwitchCompany(c.id)
                                        },
                                        trailingIcon = {
                                            if (c.id == company.id) Icon(Icons.Default.Check, contentDescription = null, tint = stockoraHighlightTextColor())
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(strings.createWorkspace, color = stockoraHighlightTextColor(), fontWeight = FontWeight.Bold) },
                                    leadingIcon = { Icon(Icons.Default.AddBusiness, contentDescription = null, tint = stockoraHighlightTextColor()) },
                                    onClick = {
                                        showCompanyPicker = false
                                        onOpenCreateCompany()
                                    }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = onOpenAiAdvisor,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("ai_advisor_open_button")
                            ) {
                                Icon(
                                    Icons.Default.AutoAwesome,
                                    contentDescription = "STOCKORA AI Advisor",
                                    tint = SkyCyan
                                )
                            }
                            IconButton(
                                onClick = { showNotificationsDialog = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("notifications_button")
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (snapshot.unreadNotificationsCount > 0) {
                                            Badge(
                                                containerColor = StatusError,
                                                contentColor = Color.White
                                            ) { Text("${snapshot.unreadNotificationsCount}") }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Notifications, contentDescription = strings.notifications, tint = Color.White.copy(alpha = 0.9f))
                                }
                            }
                            IconButton(
                                onClick = { showCustomizeDialog = true },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("customize_dashboard_button")
                            ) {
                                Icon(Icons.Default.Tune, contentDescription = strings.customizeDashboard, tint = Color.White.copy(alpha = 0.9f))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            text = when {
                                !isNetworkOnline -> "Offline Mode (${snapshot.pendingOfflineCount} queued)"
                                snapshot.pendingOfflineCount > 0 -> "${strings.offlineQueued}: ${snapshot.pendingOfflineCount}"
                                snapshot.isUsingLocalCacheFallback -> "Local Cache • Syncing"
                                else -> strings.onlineSynced
                            },
                            containerColor = if (!isNetworkOnline || snapshot.pendingOfflineCount > 0) StatusWarningDarkBg else StatusSuccessDarkBg,
                            contentColor = if (!isNetworkOnline || snapshot.pendingOfflineCount > 0) StatusWarningDarkText else StatusSuccessDarkText,
                            modifier = Modifier.clickable { showQueueDialog = true }
                        )
                        val planPillLabel = when {
                            effectiveLifetime && tenantStatus == TenantStatus.ACTIVE -> "${currentUaePlan.displayName} • Lifetime"
                            currentUaePlan.isTrial && company.subscriptionExpiresAtEpochMs != null -> "30-Day Trial • ${planDaysLeft}d left"
                            company.subscriptionExpiresAtEpochMs != null -> "${currentUaePlan.displayName} • Exp $planExpiryLabel"
                            else -> "${currentUaePlan.displayName} • ${tenantStatus.label}"
                        }
                        StatusPill(
                            text = planPillLabel,
                            containerColor = RoyalDarkCard,
                            contentColor = SkyCyan,
                            modifier = Modifier
                                .clickable { onOpenSubscriptionPlans() }
                                .testTag("dashboard_plan_status_pill")
                        )
                        if (snapshot.pendingOfflineCount > 0 || !isNetworkOnline || snapshot.cloudSyncError != null) {
                            TextButton(
                                onClick = if (snapshot.cloudSyncError != null) onRetrySync else onSyncNow,
                                colors = ButtonDefaults.textButtonColors(contentColor = SkyCyan),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (snapshot.cloudSyncError != null) "Retry" else strings.syncNow, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (isSubscriptionRestricted || (!effectiveLifetime && currentUaePlan.isTrial && planDaysLeft <= 7)) {
            item {
                val danger = isSubscriptionRestricted
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = if (danger) stockoraDangerBg() else stockoraWarningBg(),
                    border = BorderStroke(
                        1.dp,
                        (if (danger) StatusError else StatusWarning).copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dashboard_subscription_notice_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (danger) Icons.Default.Lock else Icons.Default.Schedule,
                            contentDescription = null,
                            tint = if (danger) stockoraDangerColor() else stockoraWarningColor()
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (danger) {
                                    "Subscription Inactive (${tenantStatus.label}) — Read-Only Mode"
                                } else {
                                    "30-Day Free Trial Ends $planExpiryLabel ($planDaysLeft day(s) left)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (danger) stockoraDangerColor() else stockoraWarningColor()
                            )
                            Text(
                                text = if (danger) {
                                    "All existing records remain safe (${company.countryCode.orEmpty().ifBlank { "AE" }} • ${company.currencyCode}). Upgrade to Monthly, Yearly, 5Y, 7Y, or Lifetime."
                                } else {
                                    "Upgrade anytime with Monthly, Yearly, or one-time 5-Year, 7-Year, or Lifetime plans."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = onOpenSubscriptionPlans,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(
                                "Plans",
                                fontWeight = FontWeight.Bold,
                                color = if (danger) stockoraDangerColor() else stockoraWarningColor()
                            )
                        }
                    }
                }
            }
        }

        if (!isNetworkOnline || snapshot.isUsingLocalCacheFallback || snapshot.cloudSyncError != null) {
            item {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = stockoraWarningBg(),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_recovery_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (isNetworkOnline) Icons.Default.SyncProblem else Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = stockoraWarningColor()
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (!isNetworkOnline) {
                                    "Offline Mode — Local Room Data Active"
                                } else if (snapshot.cloudSyncError != null) {
                                    "Cloud Sync Delayed — Local Data Loaded"
                                } else {
                                    "Loaded from Local Room Cache"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = stockoraWarningColor()
                            )
                            Text(
                                text = snapshot.cloudSyncError ?: "All queued changes will automatically sync to Firestore when online.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = onRetrySync,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Retry", fontWeight = FontWeight.Bold, color = stockoraWarningColor())
                        }
                    }
                }
            }
        }

        if (snapshot.isViewOnlyOwner || snapshot.isViewOnlySupervisor) {
            item {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = stockoraInfoBg(),
                    border = BorderStroke(1.dp, StatusInfo.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("owner_view_only_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Visibility, contentDescription = null, tint = stockoraInfoColor())
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (snapshot.isViewOnlyOwner) strings.ownerViewOnlyBadge else "Supervisor • View-Only Access",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = stockoraInfoColor()
                            )
                            Text(
                                text = if (snapshot.isViewOnlyOwner) {
                                    "Read-only access enabled for business performance, balances, reports, and audit logs."
                                } else {
                                    "View-only operational access enabled. User creation, PIN resets, and Admin mutations are restricted."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        val currentStaff = verifiedOperatorMember ?: snapshot.activeMember
        if (!snapshot.isCompanyAdmin && !snapshot.isViewOnlyUser && currentStaff != null) {
            val staffVehicle = snapshot.vehicles.firstOrNull { it.id == currentStaff.primaryVehicleId }
            val staffShift = snapshot.shiftConfigs.firstOrNull { it.id == currentStaff.assignedShiftId }
            val assignedDeliveryCount = snapshot.deliveries.count {
                it.assignedStaffUid == currentStaff.userId &&
                    DeliveryStatus.fromRaw(it.status) !in setOf(DeliveryStatus.DELIVERED, DeliveryStatus.RETURNED, DeliveryStatus.CANCELLED, DeliveryStatus.FAILED)
            }
            item {
                Card(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("staff_scoped_card")
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${currentStaff.displayName} (${currentStaff.employeeId ?: currentStaff.userId.takeLast(6)})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    listOfNotNull(
                                        currentStaff.designation,
                                        staffShift?.let { "Shift: ${it.name}" },
                                        staffVehicle?.let { "Vehicle: ${it.registrationNumber}" }
                                    ).joinToString(" • ").ifBlank { "Field Operations Staff" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(
                                text = "$assignedDeliveryCount Stops",
                                containerColor = if (assignedDeliveryCount > 0) stockoraInfoBg() else stockoraSuccessBg(),
                                contentColor = if (assignedDeliveryCount > 0) stockoraInfoColor() else stockoraSuccessColor()
                            )
                        }

                        // Large Accessible Staff Primary Actions
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (snapshot.isModuleEnabled(SaasModule.QR_BARCODE)) {
                                Button(
                                    onClick = onOpenSmartScan,
                                    colors = ButtonDefaults.buttonColors(containerColor = IndigoBlue, contentColor = Color.White),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                ) {
                                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Quick Scan", maxLines = 1, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.DELIVERIES)) {
                                FilledTonalButton(
                                    onClick = onOpenDeliveries,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = stockoraSecondaryChipBg(),
                                        contentColor = stockoraSecondaryAccentColor()
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                ) {
                                    Icon(Icons.Default.LocalShipping, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Deliveries", maxLines = 1, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (snapshot.isModuleEnabled(SaasModule.STAFF_ATTENDANCE)) {
                                OutlinedButton(
                                    onClick = onOpenDutyPunch,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Duty Punch", maxLines = 1)
                                }
                            }
                            FilledTonalButton(
                                onClick = onOpenStaffPinSwitcher,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = stockoraIndigoBannerBg(),
                                    contentColor = stockoraAccentSubtextColor()
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("dashboard_pin_switch_button")
                            ) {
                                Icon(Icons.Default.Pin, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("PIN Switch", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        if (expiringVehiclesCount > 0 || overdueInvoicesCount > 0 || snapshot.pendingExpenseApprovalsCount > 0) {
            item {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = stockoraWarningBg(),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Operational Alerts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = stockoraWarningColor())
                        if (overdueInvoicesCount > 0) {
                            Text("• $overdueInvoicesCount overdue customer invoice(s) awaiting collection", style = MaterialTheme.typography.bodySmall, color = stockoraWarningColor(), modifier = Modifier.clickable { onOpenSalesBilling() })
                        }
                        if (expiringVehiclesCount > 0) {
                            Text("• $expiringVehiclesCount fleet vehicle(s) with expiring registration or insurance", style = MaterialTheme.typography.bodySmall, color = stockoraWarningColor(), modifier = Modifier.clickable { onOpenVehicles() })
                        }
                        if (snapshot.pendingExpenseApprovalsCount > 0) {
                            Text("• ${snapshot.pendingExpenseApprovalsCount} pending expense approval(s)", style = MaterialTheme.typography.bodySmall, color = stockoraWarningColor(), modifier = Modifier.clickable { onOpenAccountsExpenses() })
                        }
                    }
                }
            }
        }

        // Render Customizable Dashboard Widgets in Personal Order
        items(activeWidgets, key = { it }) { widgetKey ->
            when (DashboardWidgetType.entries.firstOrNull { it.name == widgetKey }) {
                DashboardWidgetType.KPI_OVERVIEW -> {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            KpiMetricCard(
                                title = strings.totalRevenue,
                                value = formatMoney(totalRevenue, currency),
                                subtitle = "${snapshot.transactions.count { it.txType == TransactionType.SALE.name }} sales",
                                icon = Icons.AutoMirrored.Filled.TrendingUp,
                                accentColor = IndigoBlue,
                                modifier = Modifier.weight(1f),
                                testTag = "kpi_revenue_card"
                            )
                            KpiMetricCard(
                                title = strings.stockValue,
                                value = formatMoney(stockValuation, currency),
                                subtitle = "${snapshot.products.size} ${strings.activeSkus}",
                                icon = Icons.Default.Inventory2,
                                accentColor = SkyCyan,
                                modifier = Modifier.weight(1f),
                                testTag = "kpi_stock_card"
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            KpiMetricCard(
                                title = strings.totalExpenses,
                                value = formatMoney(totalExpenses, currency),
                                subtitle = "${snapshot.locations.size} ${strings.branchesWarehouses}",
                                icon = Icons.Default.AccountBalanceWallet,
                                accentColor = RoyalNavy,
                                modifier = Modifier.weight(1f)
                            )
                            KpiMetricCard(
                                title = strings.lowStock,
                                value = "${lowStockProducts.size}",
                                subtitle = "$expiringCount expiring • ${snapshot.parties.size} parties",
                                icon = Icons.Default.WarningAmber,
                                accentColor = if (lowStockProducts.isNotEmpty() || expiringCount > 0) StatusError else StatusSuccess,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            KpiMetricCard(
                                title = "Supplier Payables",
                                value = formatMoney(supplierPayable, currency),
                                subtitle = "${snapshot.suppliers.size} suppliers • ${snapshot.purchaseOrders.size} POs",
                                icon = Icons.Default.LocalShipping,
                                accentColor = if (supplierPayable > 0) StatusWarning else StatusSuccess,
                                modifier = Modifier.weight(1f).clickable { onOpenPurchaseCompanies() },
                                testTag = "kpi_suppliers_card"
                            )
                            KpiMetricCard(
                                title = "Staff Present",
                                value = "$presentStaffCount / ${snapshot.members.count { it.active }}",
                                subtitle = "${company.timeZoneId.orEmpty().ifBlank { "Asia/Dubai" }}: $todayCompanyYmd",
                                icon = Icons.Default.Badge,
                                accentColor = IndigoBlue,
                                modifier = Modifier.weight(1f).clickable {
                                    if (snapshot.canViewAllStaffSelfies) onOpenAttendanceDashboard() else onOpenDutyPunch()
                                },
                                testTag = "kpi_attendance_card"
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            KpiMetricCard(
                                title = "Customer AR",
                                value = formatMoney(customerReceivable, currency),
                                subtitle = "$overdueInvoicesCount overdue • ${snapshot.customers.size} accts",
                                icon = Icons.AutoMirrored.Filled.ReceiptLong,
                                accentColor = if (customerReceivable > 0.0) StatusInfo else StatusSuccess,
                                modifier = Modifier.weight(1f).clickable { onOpenCustomers() },
                                testTag = "kpi_customers_card"
                            )
                            KpiMetricCard(
                                title = "Active Deliveries",
                                value = "${snapshot.activeDeliveriesCount}",
                                subtitle = "${snapshot.vehicles.count { it.active }} active vehicles",
                                icon = Icons.Default.DirectionsCar,
                                accentColor = SkyCyan,
                                modifier = Modifier.weight(1f).clickable { onOpenDeliveries() },
                                testTag = "kpi_deliveries_card"
                            )
                        }
                    }
                }

                DashboardWidgetType.QUICK_ACTIONS -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(title = "Quick Actions")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (snapshot.isModuleEnabled(SaasModule.SALES)) {
                                QuickActionChip(strings.salesBilling, Icons.Default.PointOfSale) {
                                    onOpenSalesBilling()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.CUSTOMERS) || snapshot.isModuleEnabled(SaasModule.CUSTOMER_ACCOUNTS)) {
                                QuickActionChip(strings.customersBilling, Icons.Default.PeopleAlt) {
                                    onOpenCustomers()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.DELIVERIES)) {
                                QuickActionChip(strings.deliveriesDispatch, Icons.Default.LocalShipping) {
                                    onOpenDeliveries()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.VEHICLES)) {
                                QuickActionChip(strings.vehiclesFleet, Icons.Default.DirectionsCar) {
                                    onOpenVehicles()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.ACCOUNTS_EXPENSES) || snapshot.isModuleEnabled(SaasModule.EXPENSES)) {
                                QuickActionChip(strings.accountsExpenses, Icons.Default.AccountBalance) {
                                    onOpenAccountsExpenses()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.STAFF_MASTER)) {
                                QuickActionChip(strings.staffMaster, Icons.Default.Badge) {
                                    onOpenStaffMaster()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.QR_BARCODE)) {
                                QuickActionChip("Smart Scan", Icons.Default.QrCodeScanner) {
                                    onOpenSmartScan()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.PURCHASES)) {
                                QuickActionChip("Smart PO", Icons.Default.AddShoppingCart) {
                                    onOpenSmartPurchase()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.PURCHASE_COMPANIES) || snapshot.isModuleEnabled(SaasModule.SUPPLIERS)) {
                                QuickActionChip("Suppliers", Icons.Default.Business) {
                                    onOpenPurchaseCompanies()
                                }
                            }
                            if (snapshot.isModuleEnabled(SaasModule.STAFF_ATTENDANCE)) {
                                QuickActionChip("Duty Punch", Icons.Default.Fingerprint) {
                                    onOpenDutyPunch()
                                }
                                if (snapshot.canViewAllStaffSelfies) {
                                    QuickActionChip("Attendance", Icons.Default.Groups) {
                                        onOpenAttendanceDashboard()
                                    }
                                }
                            }
                            if (!snapshot.isViewOnlyOwner && snapshot.hasPermission(Permission.MANAGE_INVENTORY)) {
                                QuickActionChip(strings.addProduct, Icons.Default.AddBox) {
                                    onNavigateToInventory()
                                }
                            }
                            if (!snapshot.isViewOnlyOwner && snapshot.hasPermission(Permission.CREATE) && snapshot.isModuleEnabled(SaasModule.TRANSFERS)) {
                                QuickActionChip(strings.stockTransfer, Icons.Default.SwapHoriz) {
                                    onOpenSmartTransfer()
                                }
                            }
                            if (snapshot.hasPermission(Permission.EXPORT)) {
                                QuickActionChip(strings.navReports, Icons.Default.Assessment) {
                                    onNavigateToReports()
                                }
                            }
                            QuickActionChip(strings.syncMonitor, Icons.Default.Sync) {
                                onOpenSyncMonitor()
                            }
                            QuickActionChip(strings.driveBackup, Icons.Default.CloudUpload) {
                                onOpenDriveBackup()
                            }
                            QuickActionChip("Plans & Invoices", Icons.Default.Payments) {
                                onOpenSubscriptionPlans()
                            }
                            QuickActionChip(strings.deviceManagement, Icons.Default.Devices) {
                                onOpenDevicesSubscriptions()
                            }
                            QuickActionChip("AI Advisor", Icons.Default.AutoAwesome) {
                                onOpenAiAdvisor()
                            }
                        }
                    }
                }

                DashboardWidgetType.REVENUE_CHART -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shadowElevation = 2.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SectionHeader(
                                title = "Financial Pulse",
                                subtitle = "Sales, Purchases & Expenses ($currency)",
                                actionLabel = strings.navReports,
                                onAction = onNavigateToReports
                            )
                            RevenueExpenseBarChart(
                                salesTotal = totalRevenue,
                                purchaseTotal = totalPurchases,
                                expenseTotal = totalExpenses
                            )
                        }
                    }
                }

                DashboardWidgetType.LOW_STOCK_ALERTS -> {
                    if (lowStockProducts.isNotEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                            shadowElevation = 2.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SectionHeader(
                                    title = "${strings.lowStock} (${lowStockProducts.size})",
                                    actionLabel = strings.navInventory,
                                    onAction = onNavigateToInventory
                                )
                                lowStockProducts.take(4).forEach { prod ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(prod.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                            Text("SKU: ${prod.sku}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        StatusPill(
                                            text = "${prod.stockQuantity} / ${prod.reorderLevel} ${prod.unitOfMeasure}",
                                            containerColor = stockoraDangerBg(),
                                            contentColor = stockoraDangerColor()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                DashboardWidgetType.RECENT_TRANSACTIONS -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shadowElevation = 2.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SectionHeader(
                                title = "Recent Ledger",
                                actionLabel = strings.navOperations,
                                onAction = { onNavigateToOperations(null) }
                            )
                            if (snapshot.transactions.isEmpty()) {
                                Text(
                                    text = "No transactions recorded yet in ${company.name}.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                snapshot.transactions.take(5).forEach { tx ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.ReceiptLong,
                                                contentDescription = null,
                                                tint = stockoraAccentSubtextColor(),
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Column {
                                                Text(tx.referenceNo, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${TransactionType.fromRaw(tx.txType).label}${tx.productName?.let { " • $it" } ?: ""}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                formatMoney(tx.totalAmount, currency),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                TransactionStatus.fromRaw(tx.status).label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                DashboardWidgetType.SYNC_HEALTH -> {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.clickable { onOpenSyncMonitor() }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.CloudDone, contentDescription = null, tint = stockoraSuccessColor())
                                Column {
                                    Text("Offline Queue & Sync Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${snapshot.offlineQueue.size} tx + ${snapshot.offlineAttendancePunches.size} punch queue(s) • Tap to inspect",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null)
                        }
                    }
                }

                null -> Unit
            }
        }
    }

    if (showCustomizeDialog) {
        DashboardCustomizeDialog(
            currentWidgets = activeWidgets,
            onDismiss = { showCustomizeDialog = false },
            onSave = { updated ->
                showCustomizeDialog = false
                onSaveDashboardWidgets(updated)
            }
        )
    }

    if (showNotificationsDialog) {
        AlertDialog(
            onDismissRequest = { showNotificationsDialog = false },
            title = { Text(strings.notifications, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (snapshot.visibleNotifications.isEmpty()) {
                        Text("All caught up! No workspace alerts.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        snapshot.visibleNotifications.forEach { n ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (n.markedRead) MaterialTheme.colorScheme.surfaceVariant else stockoraIndigoBannerBg(),
                                border = if (n.markedRead) null else BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onMarkNotificationRead(n.id) }
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(n.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(n.message, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNotificationsDialog = false }) { Text("Close") }
            }
        )
    }

    if (showQueueDialog) {
        AlertDialog(
            onDismissRequest = { showQueueDialog = false },
            title = { Text("Offline Transaction Queue", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (snapshot.offlineQueue.isEmpty() && snapshot.offlineAttendancePunches.isEmpty()) {
                        Text("No queued offline operations. All records are synchronized.")
                    } else {
                        snapshot.offlineAttendancePunches.forEach { ap ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text("DUTY PUNCH • ${ap.punchType}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                    Text("${ap.localDateYmd} • Status: ${ap.syncState}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        snapshot.offlineQueue.forEach { q ->
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${q.txType} • ${q.referenceNo}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                        Text("State: ${q.syncState} (attempts: ${q.attempts})", style = MaterialTheme.typography.bodySmall)
                                        q.lastError?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.labelSmall) }
                                    }
                                    IconButton(onClick = { onDismissQueueItem(q.clientOfflineId) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Dismiss queue item")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (snapshot.pendingOfflineCount > 0) {
                    Button(onClick = {
                        showQueueDialog = false
                        onSyncNow()
                    }) { Text(strings.syncNow) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showQueueDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun QuickActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    ElevatedButton(
        onClick = onClick,
        modifier = Modifier.minimumInteractiveComponentSize(),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.elevatedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = ButtonDefaults.elevatedButtonElevation(defaultElevation = 2.dp)
    ) {
        Icon(icon, contentDescription = null, tint = stockoraHighlightTextColor(), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DashboardCustomizeDialog(
    currentWidgets: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit
) {
    val selected = remember { mutableStateListOf<String>().apply { addAll(currentWidgets) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Customize Your Dashboard", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Show, hide, or reorder widgets for your personal role view.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                DashboardWidgetType.entries.forEach { w ->
                    val enabled = w.name in selected
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = enabled,
                                onCheckedChange = { checked ->
                                    if (checked && !enabled) selected.add(w.name)
                                    else if (!checked && selected.size > 1) selected.remove(w.name)
                                }
                            )
                            Text(w.defaultTitle, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (enabled) {
                            val idx = selected.indexOf(w.name)
                            Row {
                                IconButton(
                                    enabled = idx > 0,
                                    onClick = {
                                        val item = selected.removeAt(idx)
                                        selected.add(idx - 1, item)
                                    }
                                ) {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = "Move up")
                                }
                                IconButton(
                                    enabled = idx < selected.lastIndex,
                                    onClick = {
                                        val item = selected.removeAt(idx)
                                        selected.add(idx + 1, item)
                                    }
                                ) {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = "Move down")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(selected.toList()) }) { Text("Save Layout") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
