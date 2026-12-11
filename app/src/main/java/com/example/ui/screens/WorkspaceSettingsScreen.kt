package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.i18n.LocalStockoraStrings
import com.example.domain.logic.PasswordStatus
import com.example.domain.logic.PinSecurity
import com.example.domain.logic.PinStatus
import com.example.domain.model.*
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot

@Composable
fun WorkspaceSettingsScreen(
    snapshot: WorkspaceSnapshot,
    isSuperAdmin: Boolean,
    superAdminMetrics: SuperAdminPlatformMetrics? = null,
    selectedLanguage: AppLanguage,
    selectedTheme: ThemeMode,
    onLanguageChange: (AppLanguage) -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onSaveCompanyCustomization: (CompanyDoc) -> Unit,
    onSaveMember: (CompanyMemberDoc) -> Unit,
    onSaveStaffSecurity: (CompanyMemberDoc, newRawPin: String?, forcePinChange: Boolean, newRawPassword: String?, forcePasswordChange: Boolean) -> Unit = { m, _, _, _, _ -> onSaveMember(m) },
    onUnlockOrRevokeSession: (CompanyMemberDoc, unlockPin: Boolean, revokeSession: Boolean) -> Unit = { _, _, _ -> },
    onToggleMemberStatus: (CompanyMemberDoc, makeActive: Boolean) -> Unit = { _, _ -> },
    onMigrateLegacyIds: () -> Unit = {},
    onChangeOwnPin: (CompanyMemberDoc, currentPin: String?, newPin: String) -> Unit = { _, _, _ -> },
    onSetOrResetPassword: (CompanyMemberDoc, String, Boolean) -> Unit = { _, _, _ -> },
    onChangeOwnPassword: (CompanyMemberDoc, String?, String) -> Unit = { _, _, _ -> },
    onDeleteMember: (CompanyMemberDoc) -> Unit = {},
    onSetMemberPin: (CompanyMemberDoc, String, String?, List<String>) -> Unit = { _, _, _, _ -> },
    onShowMessage: (String) -> Unit = {},
    onOpenAttendanceDashboard: () -> Unit = {},
    onOpenStaffMaster: () -> Unit = {},
    onOpenSyncMonitor: () -> Unit = {},
    onOpenDevicesSubscriptions: () -> Unit = {},
    onOpenSubscriptionPlans: () -> Unit = onOpenDevicesSubscriptions,
    onOpenDriveBackup: () -> Unit = {},
    onRefreshSuperAdminMetrics: () -> Unit = {},
    onUpdateTenantAdmin: (String, TenantStatus, SubscriptionPlan) -> Unit,
    onOpenCreateWorkspace: () -> Unit,
    onSignOut: () -> Unit
) {
    val strings = LocalStockoraStrings.current
    val company = snapshot.activeCompany ?: return
    val activeLang = AppLanguage.fromCode(selectedLanguage.code)
    val currentUaePlan = UaeSubscriptionPlan.fromBillingCycle(company.billingCycle, company.subscriptionPlan)
    val tenantStatus = TenantStatus.fromRaw(company.status)
    val planExpiryText = com.example.domain.logic.SubscriptionPricingCalculator.formatSubscriptionExpiry(
        plan = currentUaePlan,
        expiryEpochMs = company.subscriptionExpiresAtEpochMs,
        lifetimeAccess = company.lifetimeAccess,
        dateFormat = company.dateFormat,
        language = activeLang,
        timeZoneId = company.timeZoneId,
        neverExpiresLabel = strings.accessNeverExpires
    )

    val isAdmin = snapshot.isCompanyAdmin
    val isOwnerOrSupervisor = snapshot.isViewOnlyOwner || snapshot.isViewOnlySupervisor
    val canViewAuditHistory = isAdmin || snapshot.isViewOnlyOwner
    val currentUid = snapshot.userProfile?.userId
    val nowMs = System.currentTimeMillis()
    val visibleMembers = snapshot.nonDeletedMembers
    val legacyMissingIdCount = remember(visibleMembers) {
        val seen = HashSet<String>()
        visibleMembers.count { m ->
            val norm = PinSecurity.normalizeEmployeeId(m.employeeId)
            norm.isBlank() || !seen.add(norm)
        }
    }

    var showCustomizeCenter by remember { mutableStateOf(false) }
    var editingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var pinDialogMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var passwordDialogMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var viewingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var deletingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var changingOwnPinFor by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var changingOwnPasswordFor by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var showAuditModal by remember { mutableStateOf(false) }
    var showSuperAdminModal by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = strings.navWorkspace,
                subtitle = "${company.name} • ${IndustryType.fromRaw(company.industryType).label} • ${snapshot.activeRole.label}"
            )
        }

        // Enterprise Cloud, Sync, Devices, Plan & Encrypted Drive Backup (Admin & Owner View-Only)
        if (isAdmin || snapshot.isViewOnlyOwner) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.45f)),
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val cCode = company.countryCode.orEmpty().ifBlank { "AE" }
                        SectionHeader(
                            title = "${strings.subscriptionBilling} ($cCode • ${company.currencyCode})",
                            subtitle = "${currentUaePlan.displayName} • ${tenantStatus.label} • Expiry: $planExpiryText"
                        )
                        if (isAdmin) {
                            Button(
                                onClick = onOpenSubscriptionPlans,
                                colors = ButtonDefaults.buttonColors(containerColor = IndigoBlue, contentColor = Color.White),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("workspace_uae_plans_button")
                            ) {
                                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("${strings.pricingPlansLabel}, Checkout & Invoices", fontWeight = FontWeight.Bold)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onOpenSyncMonitor,
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("workspace_sync_monitor_button")
                                ) {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(strings.syncMonitor, maxLines = 1)
                                }
                                FilledTonalButton(
                                    onClick = onOpenDevicesSubscriptions,
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("workspace_devices_plan_button")
                                ) {
                                    Icon(Icons.Default.Devices, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Devices & Web", maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = onOpenDriveBackup,
                                modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("workspace_drive_backup_button")
                            ) {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.driveBackup)
                            }
                        } else {
                            Text(
                                text = "Company Owner View-Only Access: Subscription, tax & company configuration details are visible in read-only mode.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Personal Multilingual & Theme Preferences (All roles)
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                shadowElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Global Language & Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = selectedLanguage == lang,
                                onClick = { onLanguageChange(lang) },
                                label = { Text("${lang.nativeName}${if (lang.isRtl) " (RTL)" else ""}") },
                                modifier = Modifier.testTag("lang_chip_${lang.code}")
                            )
                        }
                    }

                    Text("Theme Mode", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val themeOptions = listOf(
                            Triple(ThemeMode.LIGHT, "Light", Icons.Default.LightMode),
                            Triple(ThemeMode.DARK, "Dark", Icons.Default.DarkMode),
                            Triple(ThemeMode.SYSTEM, "System", Icons.Default.BrightnessAuto)
                        )
                        themeOptions.forEach { (mode, label, icon) ->
                            val isSelected = selectedTheme == mode
                            FilterChip(
                                selected = isSelected,
                                onClick = { onThemeChange(mode) },
                                leadingIcon = {
                                    Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(label, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = IndigoBlue,
                                    selectedLabelColor = Color.White,
                                    selectedLeadingIconColor = Color.White
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("theme_chip_${mode.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        }

        // Company Customization Center (Admin only + Owner view-only summary)
        if (isAdmin || snapshot.isViewOnlyOwner) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SectionHeader(
                            title = strings.companyCustomization,
                            subtitle = "Branding, currency (${company.currencyCode}), VAT (${company.taxRatePercent}%), and ${company.enabledModules.size} active modules"
                        )
                        if (isAdmin) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { showCustomizeCenter = true },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("open_company_customization_button")
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Configure")
                                }
                                OutlinedButton(
                                    onClick = onOpenCreateWorkspace,
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.AddBusiness, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(strings.createWorkspace)
                                }
                            }
                        } else {
                            company.companyAddress?.takeIf { it.isNotBlank() }?.let { addr ->
                                Text("Address: $addr", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            company.vatNumber?.takeIf { it.isNotBlank() }?.let { trn ->
                                Text("VAT / Tax ID: $trn", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Settings -> Users & Role Security
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                shadowElevation = 2.dp,
                modifier = Modifier.testTag("settings_users_role_security_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isAdmin || isOwnerOrSupervisor) {
                        SectionHeader(
                            title = "Users & Role Security",
                            subtitle = "${visibleMembers.size} user(s) • ${visibleMembers.count { PinSecurity.getPinStatus(it, nowMs) == PinStatus.PIN_SET }} PIN • ${visibleMembers.count { PinSecurity.getPasswordStatus(it, nowMs) == PasswordStatus.PASSWORD_SET }} Password",
                            actionLabel = if (isAdmin) "+ Add User" else null,
                            onAction = if (isAdmin) {
                                {
                                    editingMember = CompanyMemberDoc(
                                        companyId = company.id,
                                        role = CompanyRole.STAFF.name,
                                        permissions = Permission.defaultsFor(CompanyRole.STAFF)
                                    )
                                }
                            } else null
                        )

                        if (isAdmin) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    Triple(CompanyRole.COMPANY_ADMIN, "Create Admin", "settings_create_admin_button"),
                                    Triple(CompanyRole.COMPANY_OWNER, "Create Owner", "settings_create_owner_button"),
                                    Triple(CompanyRole.SUPERVISOR, "Create Supervisor", "settings_create_supervisor_button"),
                                    Triple(CompanyRole.STAFF, "Create Staff", "settings_create_staff_button")
                                ).forEach { (role, label, tag) ->
                                    FilledTonalButton(
                                        onClick = {
                                            editingMember = CompanyMemberDoc(
                                                companyId = company.id,
                                                role = role.name,
                                                permissions = Permission.defaultsFor(role)
                                            )
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize().testTag(tag)
                                    ) {
                                        Text(label)
                                    }
                                }
                            }
                        }

                        if (isAdmin && legacyMissingIdCount > 0) {
                            OutlinedButton(
                                onClick = onMigrateLegacyIds,
                                modifier = Modifier.fillMaxWidth().testTag("settings_migrate_ids_button")
                            ) {
                                Icon(Icons.Default.Upgrade, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Assign Unique Employee IDs ($legacyMissingIdCount legacy)")
                            }
                        }

                        visibleMembers.forEach { member ->
                            val pinStatus = PinSecurity.getPinStatus(member, nowMs)
                            val pwdStatus = PinSecurity.getPasswordStatus(member, nowMs)
                            val isActive = member.isCurrentlyActive()
                            val roleLabel = CompanyRole.fromRaw(member.role).label
                            val deactivateCheck = PinSecurity.canDeactivateOrDeleteMember(company, snapshot.members, member, currentUid.orEmpty(), isDeletion = false)
                            val deleteCheck = PinSecurity.canDeactivateOrDeleteMember(company, snapshot.members, member, currentUid.orEmpty(), isDeletion = true)
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = "${member.displayName} | ${member.employeeId?.takeIf { it.isNotBlank() } ?: "NO ID"}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = listOfNotNull(
                                                    roleLabel,
                                                    member.username?.takeIf { it.isNotBlank() }?.let { "@$it" },
                                                    pinStatus.label,
                                                    pwdStatus.label,
                                                    if (isActive) "ACTIVE" else StaffAccountStatus.fromRaw(member.accountStatus).label
                                                ).joinToString(" | "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            StatusPill(
                                                text = pinStatus.label,
                                                containerColor = when (pinStatus) {
                                                    PinStatus.LOCKED -> stockoraDangerBg()
                                                    PinStatus.NO_PIN -> stockoraWarningBg()
                                                    PinStatus.PIN_SET -> stockoraSuccessBg()
                                                },
                                                contentColor = when (pinStatus) {
                                                    PinStatus.LOCKED -> stockoraDangerColor()
                                                    PinStatus.NO_PIN -> stockoraWarningColor()
                                                    PinStatus.PIN_SET -> stockoraSuccessColor()
                                                }
                                            )
                                            StatusPill(
                                                text = pwdStatus.label,
                                                containerColor = when (pwdStatus) {
                                                    PasswordStatus.LOCKED -> stockoraDangerBg()
                                                    PasswordStatus.NO_PASSWORD -> stockoraWarningBg()
                                                    PasswordStatus.PASSWORD_SET -> stockoraSuccessBg()
                                                },
                                                contentColor = when (pwdStatus) {
                                                    PasswordStatus.LOCKED -> stockoraDangerColor()
                                                    PasswordStatus.NO_PASSWORD -> stockoraWarningColor()
                                                    PasswordStatus.PASSWORD_SET -> stockoraSuccessColor()
                                                }
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        TextButton(onClick = { viewingMember = member }) {
                                            Text("View")
                                        }
                                        if (isAdmin) {
                                            TextButton(onClick = { editingMember = member }) {
                                                Text("Edit")
                                            }
                                            TextButton(onClick = { pinDialogMember = member }) {
                                                Text(if (pinStatus == PinStatus.NO_PIN) "Set PIN" else "Reset PIN")
                                            }
                                            TextButton(onClick = { passwordDialogMember = member }) {
                                                Text(if (pwdStatus == PasswordStatus.NO_PASSWORD) "Set Password" else "Reset Password")
                                            }
                                            if (pinStatus == PinStatus.LOCKED || member.failedPinAttempts > 0) {
                                                TextButton(onClick = { onUnlockOrRevokeSession(member, true, false) }) {
                                                    Text("Unlock", color = stockoraHighlightTextColor())
                                                }
                                            }
                                            if (!isActive || deactivateCheck.allowed) {
                                                TextButton(onClick = { onToggleMemberStatus(member, !isActive) }) {
                                                    Text(
                                                        if (isActive) "Deactivate" else "Activate",
                                                        color = if (isActive) stockoraDangerColor() else stockoraSuccessColor()
                                                    )
                                                }
                                            }
                                            if (deleteCheck.allowed) {
                                                TextButton(onClick = { deletingMember = member }) {
                                                    Text("Delete", color = stockoraDangerColor())
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        snapshot.activeMember?.let { me ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { changingOwnPinFor = me },
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("settings_change_own_pin_button")
                                ) {
                                    Icon(Icons.Default.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Change My PIN")
                                }
                                OutlinedButton(
                                    onClick = { changingOwnPasswordFor = me },
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("settings_change_own_password_button")
                                ) {
                                    Icon(Icons.Default.Password, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Change My Password")
                                }
                            }
                        }
                        if (snapshot.canViewAllStaffSelfies && snapshot.isModuleEnabled(SaasModule.STAFF_ATTENDANCE)) {
                            OutlinedButton(onClick = onOpenAttendanceDashboard, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Groups, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Open Attendance & Shift Configurator")
                            }
                        }
                        FilledTonalButton(
                            onClick = onOpenStaffMaster,
                            modifier = Modifier.fillMaxWidth().testTag("open_users_role_security_button")
                        ) {
                            Icon(Icons.Default.Security, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Manage Users, Roles & Login History")
                        }
                    } else {
                        SectionHeader(
                            title = "My Account & Security",
                            subtitle = "Operational Role: ${snapshot.activeRole.label}"
                        )
                        snapshot.activeMember?.let { me ->
                            val myPinStatus = PinSecurity.getPinStatus(me, nowMs)
                            val myPwdStatus = PinSecurity.getPasswordStatus(me, nowMs)
                            Text(
                                text = "${me.displayName} | ${me.employeeId ?: "No Employee ID"} | ${myPinStatus.label} | ${myPwdStatus.label}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { changingOwnPinFor = me },
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("staff_change_own_pin_button")
                                ) {
                                    Text("Change My PIN")
                                }
                                OutlinedButton(
                                    onClick = { changingOwnPasswordFor = me },
                                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("staff_change_own_password_button")
                                ) {
                                    Text("Change My Password")
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenStaffMaster,
                            modifier = Modifier.fillMaxWidth().testTag("staff_login_history_button")
                        ) {
                            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("View My Security & Login History")
                        }
                    }
                }
            }
        }

        // Audit Trail (Admin & Owner) & Super Admin Portal
        if (canViewAuditHistory || isSuperAdmin) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (canViewAuditHistory) {
                        OutlinedButton(
                            onClick = { showAuditModal = true },
                            modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("settings_audit_history_button")
                        ) {
                            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("${strings.auditHistory} (${snapshot.auditLogs.size})")
                        }
                    }
                    if (isSuperAdmin) {
                        Button(
                            onClick = { showSuperAdminModal = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isStockoraLightTheme()) RoyalNavy else IndigoBlue,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("super_admin_portal_button")
                        ) {
                            Icon(Icons.Default.AdminPanelSettings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Super Admin")
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("sign_out_button"),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = stockoraDangerColor()),
                border = BorderStroke(1.dp, stockoraDangerColor().copy(alpha = 0.55f))
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(strings.signOut)
            }
        }
    }

    if (showCustomizeCenter) {
        CompanyCustomizationDialog(
            company = company,
            onDismiss = { showCustomizeCenter = false },
            onSave = { updated ->
                showCustomizeCenter = false
                onSaveCompanyCustomization(updated)
            }
        )
    }

    editingMember?.let { initial ->
        UserSecurityEditorDialog(
            companyId = company.id,
            initial = initial,
            existingMembers = snapshot.members,
            shifts = snapshot.shiftConfigs,
            vehicles = snapshot.vehicles,
            onDismiss = { editingMember = null },
            onSave = { updated, rawPin, forcePin, rawPwd, forcePwd ->
                editingMember = null
                onSaveStaffSecurity(updated, rawPin, forcePin, rawPwd, forcePwd)
            },
            onShowMessage = onShowMessage
        )
    }

    pinDialogMember?.let { target ->
        AdminPinSetResetDialog(
            member = target,
            onDismiss = { pinDialogMember = null },
            onSavePin = { newPin, forceChange ->
                onSaveStaffSecurity(target, newPin, forceChange, null, false)
                pinDialogMember = null
            }
        )
    }

    passwordDialogMember?.let { target ->
        AdminPasswordSetResetDialog(
            member = target,
            onDismiss = { passwordDialogMember = null },
            onSavePassword = { newPwd, forceChange ->
                onSetOrResetPassword(target, newPwd, forceChange)
                passwordDialogMember = null
            }
        )
    }

    viewingMember?.let { target ->
        UserDetailViewDialog(
            member = target,
            onDismiss = { viewingMember = null }
        )
    }

    deletingMember?.let { target ->
        DeleteUserConfirmDialog(
            member = target,
            onDismiss = { deletingMember = null },
            onConfirmDelete = {
                onDeleteMember(target)
                deletingMember = null
            }
        )
    }

    changingOwnPinFor?.let { me ->
        ForcePinChangeDialog(
            member = me,
            isForced = false,
            onDismiss = { changingOwnPinFor = null },
            onChangePin = { cur, next -> onChangeOwnPin(me, cur, next) }
        )
    }

    changingOwnPasswordFor?.let { me ->
        ForcePasswordChangeDialog(
            member = me,
            isForced = false,
            onDismiss = { changingOwnPasswordFor = null },
            onChangePassword = { cur, next -> onChangeOwnPassword(me, cur, next) }
        )
    }

    if (showAuditModal) {
        AlertDialog(
            onDismissRequest = { showAuditModal = false },
            title = { Text(strings.auditHistory, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    snapshot.auditLogs.forEach { log ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text("${log.action} • ${log.actorName ?: log.actorUid}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                Text(log.summary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAuditModal = false }) { Text("Close") } }
        )
    }

    if (showSuperAdminModal) {
        LaunchedEffect(Unit) {
            onRefreshSuperAdminMetrics()
        }
        val metrics = superAdminMetrics ?: SuperAdminPlatformMetrics.buildMetadataFallback(
            companies = snapshot.superAdminCompanies,
            appVersionName = com.example.BuildConfig.VERSION_NAME
        )
        AlertDialog(
            onDismissRequest = { showSuperAdminModal = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.superAdminPortal, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRefreshSuperAdminMetrics) { Text("Refresh") }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraIndigoBannerBg(),
                        border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.4f))
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Zero-Ledger Privacy Enforced", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Text(
                                "Private customer ledgers stay locked unless an explicit customer-approved Support Access Grant is active.",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Global SaaS Telemetry", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                            Text("Total Companies: ${metrics.totalCompanies} • Active: ${metrics.activeSubscriptions} • Trial: ${metrics.trialAccounts} • Expired: ${metrics.expiredAccounts}", style = MaterialTheme.typography.bodySmall)
                            Text("Lifetime Plans: ${metrics.lifetimeSubscriptions} • Active Support Grants: ${metrics.activeSupportGrants}", style = MaterialTheme.typography.bodySmall)
                            Text("Payments: ${metrics.verifiedPayments} Verified • ${metrics.pendingPayments} Pending • ${metrics.failedPayments} Failed • ${metrics.refundedPayments} Refunded", style = MaterialTheme.typography.bodySmall)
                            Text("Portal Health: ${metrics.portalStatus} (${metrics.portalVersion}, ${metrics.queryLatencyMs}ms) • Verified Domains: ${metrics.verifiedCustomDomains}/${metrics.verifiedCustomDomains + metrics.pendingCustomDomains}", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    if (metrics.countries.isNotEmpty()) {
                        Text("Companies by Country", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        metrics.countries.forEach { cs ->
                            Text(
                                "${cs.countryCode}: ${cs.total} total (${cs.active} active, ${cs.trial} trial, ${cs.expired} expired/susp.)",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    if (metrics.revenueByCurrency.isNotEmpty()) {
                        Text("SaaS Revenue by Currency", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        metrics.revenueByCurrency.forEach { rv ->
                            Text(
                                "${rv.currencyCode}: ${formatMoney(rv.grossRevenue, rv.currencyCode)} (Tax: ${formatMoney(rv.taxCollected, rv.currencyCode)} • ${rv.paidInvoices} paid, ${rv.refundedCount} refunded)",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }

                    if (metrics.appVersions.isNotEmpty()) {
                        Text("Application Versions (${metrics.totalRegisteredDevices} devices)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        metrics.appVersions.forEach { av ->
                            Text("v${av.appVersion}: ${av.deviceCount} device(s) (${av.activeDevices} active)", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    if (metrics.recentGrants.isNotEmpty()) {
                        Text("Support Access Grants (${metrics.activeSupportGrants} active)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        metrics.recentGrants.take(4).forEach { gr ->
                            Text("${gr.companyId}: ${gr.status} — ${gr.reason}", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Text(
                        "Platform Tenants (${snapshot.superAdminCompanies.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    snapshot.superAdminCompanies.forEach { tenant ->
                        val st = TenantStatus.fromRaw(tenant.status)
                        val pl = SubscriptionPlan.fromRaw(tenant.subscriptionPlan)
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val uaePl = UaeSubscriptionPlan.fromBillingCycle(tenant.billingCycle, tenant.subscriptionPlan)
                                val expLabel = com.example.domain.logic.SubscriptionPricingCalculator.formatSubscriptionExpiry(
                                    plan = uaePl,
                                    expiryEpochMs = tenant.subscriptionExpiresAtEpochMs,
                                    lifetimeAccess = tenant.lifetimeAccess,
                                    dateFormat = tenant.dateFormat,
                                    language = activeLang,
                                    timeZoneId = tenant.timeZoneId,
                                    neverExpiresLabel = strings.accessNeverExpires
                                )
                                Text(tenant.name, fontWeight = FontWeight.Bold)
                                Text("${IndustryType.fromRaw(tenant.industryType).label} • ${tenant.memberUids.size} members • ${uaePl.displayName} (${tenant.countryCode.orEmpty().ifBlank { "AE" }}/${tenant.currencyCode}) • $expLabel")
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TenantStatus.entries.forEach { targetStatus ->
                                        FilterChip(
                                            selected = st == targetStatus,
                                            onClick = { onUpdateTenantAdmin(tenant.id, targetStatus, pl) },
                                            label = { Text(targetStatus.label) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSuperAdminModal = false }) { Text("Done") } }
        )
    }
}

@Composable
private fun CompanyCustomizationDialog(
    company: CompanyDoc,
    onDismiss: () -> Unit,
    onSave: (CompanyDoc) -> Unit
) {
    var name by remember { mutableStateOf(company.name) }
    var tagline by remember { mutableStateOf(company.tagline.orEmpty()) }
    var address by remember { mutableStateOf(company.companyAddress.orEmpty()) }
    var phone by remember { mutableStateOf(company.companyPhone.orEmpty()) }
    var invoiceHeaderNote by remember { mutableStateOf(company.invoiceHeaderNote.orEmpty()) }
    var invoiceFooterNote by remember { mutableStateOf(company.invoiceFooterNote.orEmpty()) }
    var currency by remember { mutableStateOf(company.currencyCode) }
    var taxText by remember { mutableStateOf(company.taxRatePercent.toString()) }
    var vatNumber by remember { mutableStateOf(company.vatNumber.orEmpty()) }
    var dateFormat by remember { mutableStateOf(company.dateFormat ?: "yyyy-MM-dd") }
    var timeZoneId by remember { mutableStateOf(company.timeZoneId.orEmpty().ifBlank { "Asia/Dubai" }) }
    var industry by remember { mutableStateOf(IndustryType.fromRaw(company.industryType)) }
    var accentHex by remember { mutableStateOf(company.primaryColorHex ?: "#5367D9") }
    val enabledModules = remember { mutableStateListOf<String>().apply { addAll(company.enabledModules) } }

    val colorChoices = listOf("#5367D9", "#20264D", "#63C5DA", "#229B72", "#3988D8")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Company Customization Center", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Company Name *") }, singleLine = true)
                OutlinedTextField(value = tagline, onValueChange = { tagline = it }, label = { Text("Business Tagline") }, singleLine = true)
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Business Phone") }, singleLine = true)
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Company Address") })
                OutlinedTextField(value = invoiceHeaderNote, onValueChange = { invoiceHeaderNote = it }, label = { Text("Invoice Header Note") }, singleLine = true)
                OutlinedTextField(value = invoiceFooterNote, onValueChange = { invoiceFooterNote = it }, label = { Text("Invoice Footer Note") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = currency, onValueChange = { currency = it.uppercase() }, label = { Text("Currency") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = taxText, onValueChange = { taxText = it }, label = { Text("VAT %") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = vatNumber, onValueChange = { vatNumber = it }, label = { Text("Tax / VAT ID") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = dateFormat, onValueChange = { dateFormat = it }, label = { Text("Date Format") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    value = timeZoneId,
                    onValueChange = { timeZoneId = it },
                    label = { Text("Time Zone (e.g. Asia/Dubai, Asia/Kolkata, Europe/London)") },
                    singleLine = true
                )

                Text("Industry Template", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IndustryType.entries.forEach { ind ->
                        FilterChip(selected = industry == ind, onClick = { industry = ind }, label = { Text(ind.label) })
                    }
                }

                Text("Workspace Brand Color", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    colorChoices.forEach { hex ->
                        val swatchColor = parseBrandAccentOrDefault(hex)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .clickable { accentHex = hex },
                            contentAlignment = Alignment.Center
                        ) {
                            if (accentHex == hex) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = if (swatchColor.luminance() > 0.55f) RoyalNavy else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Text("Enabled SaaS Modules (${enabledModules.size})", style = MaterialTheme.typography.labelLarge)
                SaasModule.entries.forEach { mod ->
                    val isCore = mod.name in SaasModule.coreLaunchModuleNames
                    val checked = isCore || mod.name in enabledModules
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            enabled = !isCore,
                            onCheckedChange = { on ->
                                if (!isCore) {
                                    if (on && !checked) enabledModules.add(mod.name)
                                    else if (!on) enabledModules.remove(mod.name)
                                }
                            }
                        )
                        Column {
                            Text(mod.title, style = MaterialTheme.typography.bodySmall)
                            if (isCore) {
                                Text(
                                    "Included on all UAE plans & trial",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().length >= 2,
                onClick = {
                    onSave(
                        company.copy(
                            name = name.trim(),
                            tagline = tagline.trim().ifBlank { null },
                            companyAddress = address.trim().ifBlank { null },
                            companyPhone = phone.trim().ifBlank { null },
                            invoiceHeaderNote = invoiceHeaderNote.trim().ifBlank { null },
                            invoiceFooterNote = invoiceFooterNote.trim().ifBlank { null },
                            currencyCode = currency.trim().take(6).ifBlank { "AED" },
                            taxRatePercent = (taxText.toDoubleOrNull() ?: 5.0).coerceIn(0.0, 100.0),
                            vatNumber = vatNumber.trim().ifBlank { null },
                            dateFormat = dateFormat.trim().ifBlank { "yyyy-MM-dd" },
                            timeZoneId = timeZoneId.trim().ifBlank { "Asia/Dubai" },
                            industryType = industry.name,
                            primaryColorHex = accentHex,
                            enabledModules = com.example.domain.logic.SubscriptionPricingCalculator.ensureCoreModulesEnabled(
                                enabledModules.toList()
                            )
                        )
                    )
                }
            ) { Text("Save Settings") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

