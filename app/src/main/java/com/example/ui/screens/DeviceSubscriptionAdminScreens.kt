package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.i18n.LocalStockoraStrings
import com.example.core.sync.DeviceIdentityHelper
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.SaasAdminSnapshot
import com.example.ui.viewmodel.WorkspaceSnapshot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceSubscriptionAdminScreen(
    snapshot: WorkspaceSnapshot,
    saasSnapshot: SaasAdminSnapshot,
    appReleaseMetadata: AppReleaseMetadata?,
    isBusy: Boolean,
    onBack: () -> Unit,
    onUpdateDeviceStatus: (CompanyDeviceDoc, DeviceApprovalStatus) -> Unit,
    onUpdateSubscription: (SubscriptionPlan, String, TenantStatus) -> Unit,
    onGrantSupportAccess: (String, String?, String, Int) -> Unit,
    onRevokeSupportAccess: (SupportAccessGrantDoc) -> Unit,
    onSaveCustomDomain: (String) -> Unit,
    onPostAnnouncement: (String, String, String, String) -> Unit,
    onCheckAppUpdates: () -> Unit
) {
    val strings = LocalStockoraStrings.current
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val currentDevice = remember { DeviceIdentityHelper.getDeviceMetadata(context) }
    val activeLang = AppLanguage.fromCode(snapshot.userProfile?.languageCode ?: company.languageCode)
    val isAdmin = snapshot.isCompanyAdmin && !snapshot.isViewOnlyOwner

    var subTab by remember { mutableStateOf(0) } // 0: Devices, 1: Plan & Billing, 2: Support & Domain & Updates
    var showGrantDialog by remember { mutableStateOf(false) }
    var showAnnouncementDialog by remember { mutableStateOf(false) }
    var domainInput by remember(company.customDomainHost) { mutableStateOf(company.customDomainHost.orEmpty()) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("${strings.deviceManagement} & Plan", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("saas_admin_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = subTab) {
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Devices (${saasSnapshot.devices.size})") })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Subscription") })
                Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Support & Web") })
            }

            when (subTab) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            SectionHeader(
                                title = "Registered Company Devices",
                                subtitle = "This device: ${currentDevice.deviceName} (${currentDevice.osVersion})"
                            )
                        }
                        if (saasSnapshot.devices.isEmpty()) {
                            item {
                                Text(
                                    "Current device heartbeat will appear once cloud sync runs.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(saasSnapshot.devices, key = { it.deviceId.ifBlank { it.id } }) { dev ->
                                val status = DeviceApprovalStatus.fromRaw(dev.approvalStatus)
                                val isThis = dev.deviceId == currentDevice.deviceId
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, if (isThis) LemonYellow else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                    shadowElevation = 2.dp
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    "${dev.deviceName}${if (isThis) " (This Device)" else ""}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    "${dev.assignedUserName} • ${dev.osVersion} • v${dev.appVersion}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            StatusPill(
                                                text = status.label,
                                                containerColor = if (status == DeviceApprovalStatus.ACTIVE) EmeraldSoft else CrimsonSoft,
                                                contentColor = if (status == DeviceApprovalStatus.ACTIVE) EmeraldOnSoft else CrimsonOnSoft
                                            )
                                        }
                                        Text(
                                            "Last Sync: ${if (dev.lastSyncEpochMs > 0) formatCompanyDate(dev.lastSyncEpochMs, "yyyy-MM-dd HH:mm", activeLang) else "Never"} • Pending: ${dev.pendingQueueCount} • Failed: ${dev.failedQueueCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (isAdmin) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                DeviceApprovalStatus.entries.filter { it != DeviceApprovalStatus.PENDING_APPROVAL }.forEach { target ->
                                                    FilterChip(
                                                        selected = status == target,
                                                        onClick = { onUpdateDeviceStatus(dev, target) },
                                                        label = { Text(target.label) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    val plan = SubscriptionPlan.fromRaw(company.subscriptionPlan)
                    val tenantStatus = TenantStatus.fromRaw(company.status)
                    val currentSub = saasSnapshot.subscriptions.firstOrNull()
                    var selectedPlan by remember(plan) { mutableStateOf(plan) }
                    var selectedCycle by remember(company.billingCycle) { mutableStateOf(company.billingCycle ?: "MONTHLY") }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (tenantStatus.isWriteRestricted()) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = AmberSoft,
                                    border = BorderStroke(1.dp, AmberWarning)
                                ) {
                                    Text(
                                        strings.readOnlySubscriptionBanner,
                                        modifier = Modifier.padding(14.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = AmberOnSoft
                                    )
                                }
                            }
                        }

                        item {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.45f)),
                                shadowElevation = 2.dp
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("${plan.label} Plan", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = LemonYellow)
                                        StatusPill(
                                            text = tenantStatus.label,
                                            containerColor = if (tenantStatus.isWriteRestricted()) CrimsonSoft else EmeraldSoft,
                                            contentColor = if (tenantStatus.isWriteRestricted()) CrimsonOnSoft else EmeraldOnSoft
                                        )
                                    }
                                    Text(
                                        "Billing: $selectedCycle • Days remaining: ${currentSub?.daysRemaining() ?: 365}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    HorizontalDivider()
                                    Text("Quota Usage vs Plan Limits", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text("• Users: ${snapshot.members.size} / ${plan.maxUsers}")
                                    Text("• Branches & Warehouses: ${snapshot.locations.size} / ${plan.maxBranches}")
                                    Text("• Registered Devices: ${saasSnapshot.devices.size} / ${plan.maxDevices}")
                                    Text("• Cloud Backup Allowance: ${plan.maxStorageMb} MB")
                                }
                            }
                        }

                        if (isAdmin) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                    shadowElevation = 2.dp
                                ) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        SectionHeader(title = "Change Subscription Tier", subtitle = "No business data is ever deleted on downgrade or expiry")
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("MONTHLY", "YEARLY").forEach { cycle ->
                                                FilterChip(
                                                    selected = selectedCycle == cycle,
                                                    onClick = { selectedCycle = cycle },
                                                    label = { Text(cycle) }
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SubscriptionPlan.entries.forEach { tier ->
                                                val price = if (selectedCycle == "YEARLY") tier.yearlyUsd else tier.monthlyUsd
                                                FilterChip(
                                                    selected = selectedPlan == tier,
                                                    onClick = { selectedPlan = tier },
                                                    label = { Text("${tier.label} ($$price)") }
                                                )
                                            }
                                        }
                                        Button(
                                            onClick = { onUpdateSubscription(selectedPlan, selectedCycle, TenantStatus.ACTIVE) },
                                            enabled = !isBusy,
                                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("update_subscription_button")
                                        ) {
                                            Text("Activate ${selectedPlan.label} ($selectedCycle)")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Privacy-Respecting Support Access Grants
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 2.dp
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = strings.supportAccessGrants,
                                        subtitle = "Super Admin cannot view private business ledgers unless explicitly granted temporary access",
                                        actionLabel = if (isAdmin) "+ Grant" else null,
                                        onAction = if (isAdmin) { { showGrantDialog = true } } else null
                                    )
                                    if (saasSnapshot.supportGrants.isEmpty()) {
                                        Text("No support access grants issued. Tenant records remain 100% private.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        saasSnapshot.supportGrants.forEach { grant ->
                                            val active = grant.isCurrentlyActive()
                                            Surface(
                                                shape = MaterialTheme.shapes.small,
                                                color = CharcoalElevated,
                                                border = BorderStroke(1.dp, if (active) AmberWarning else CharcoalBorder)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text("Agent: ${grant.supportAgentEmail ?: grant.supportAgentUid}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                                        Text("Reason: ${grant.reason}", style = MaterialTheme.typography.bodySmall)
                                                        Text(
                                                            "Expires: ${formatCompanyDate(grant.expiresAtEpochMs, "yyyy-MM-dd HH:mm", activeLang)}",
                                                            style = MaterialTheme.typography.labelSmall
                                                        )
                                                    }
                                                    if (active && isAdmin) {
                                                        TextButton(onClick = { onRevokeSupportAccess(grant) }) {
                                                            Text("Revoke", color = CrimsonDanger)
                                                        }
                                                    } else {
                                                        StatusPill(
                                                            text = if (active) "ACTIVE" else grant.status,
                                                            containerColor = if (active) AmberSoft else MaterialTheme.colorScheme.surfaceVariant,
                                                            contentColor = if (active) AmberOnSoft else MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Custom Web Domain Setup
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 2.dp
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Web Portal & Custom Domain",
                                        subtitle = "Configure a custom domain (CNAME web.stockora.app + DNS TXT)"
                                    )
                                    OutlinedTextField(
                                        value = domainInput,
                                        onValueChange = { domainInput = it },
                                        enabled = isAdmin,
                                        label = { Text("Domain Hostname (e.g. erp.mycompany.com)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    if (isAdmin) {
                                        Button(
                                            onClick = { onSaveCustomDomain(domainInput) },
                                            enabled = !isBusy && domainInput.contains('.'),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Save Custom Domain & Generate TXT Token")
                                        }
                                    }
                                    saasSnapshot.customDomains.forEach { dom ->
                                        Text(
                                            "${dom.hostname} • ${dom.verificationStatus} • TXT: ${dom.verificationToken}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricLavenderLight
                                        )
                                    }
                                }
                            }
                        }

                        // Announcements & App Update Check
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 2.dp
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Announcements & ${strings.appUpdates}",
                                        subtitle = "Workspace notices and APK version verification",
                                        actionLabel = if (isAdmin) "+ Post Notice" else null,
                                        onAction = if (isAdmin) { { showAnnouncementDialog = true } } else null
                                    )
                                    saasSnapshot.announcements.take(4).forEach { ann ->
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = ElectricLavenderSoft,
                                            border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.35f))
                                        ) {
                                            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                                Text("${ann.title} (${ann.priority})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                                Text(ann.body, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = onCheckAppUpdates,
                                        enabled = !isBusy,
                                        modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.appUpdates)
                                    }
                                    appReleaseMetadata?.let { rel ->
                                        Text(
                                            "Installed: v${rel.currentVersionName} (${rel.currentVersionCode}) • Latest: v${rel.latestVersionName} (${rel.latestVersionCode})\n${rel.releaseNotes}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (rel.latestVersionCode > rel.currentVersionCode) AmberWarning else EmeraldSuccess
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGrantDialog) {
        var agentUid by remember { mutableStateOf("") }
        var agentEmail by remember { mutableStateOf("") }
        var reason by remember { mutableStateOf("") }
        var hours by remember { mutableStateOf(24) }
        AlertDialog(
            onDismissRequest = { showGrantDialog = false },
            title = { Text("Authorize Time-Bounded Support Access", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = agentUid, onValueChange = { agentUid = it }, label = { Text("Support Agent Firebase UID *") }, singleLine = true)
                    OutlinedTextField(value = agentEmail, onValueChange = { agentEmail = it }, label = { Text("Agent Email (optional)") }, singleLine = true)
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Audit Reason *") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(4, 24, 72).forEach { h ->
                            FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text("${h}h") })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = agentUid.trim().isNotBlank() && reason.trim().length >= 5,
                    onClick = {
                        showGrantDialog = false
                        onGrantSupportAccess(agentUid, agentEmail.ifBlank { null }, reason, hours)
                    }
                ) { Text("Grant Access") }
            },
            dismissButton = { TextButton(onClick = { showGrantDialog = false }) { Text("Cancel") } }
        )
    }

    if (showAnnouncementDialog) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAnnouncementDialog = false },
            title = { Text("Post Workspace Announcement", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title *") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Message *") })
                }
            },
            confirmButton = {
                Button(
                    enabled = title.trim().length >= 2 && body.trim().length >= 3,
                    onClick = {
                        showAnnouncementDialog = false
                        onPostAnnouncement(title, body, "OPERATIONS", "NORMAL")
                    }
                ) { Text("Publish") }
            },
            dismissButton = { TextButton(onClick = { showAnnouncementDialog = false }) { Text("Cancel") } }
        )
    }
}
