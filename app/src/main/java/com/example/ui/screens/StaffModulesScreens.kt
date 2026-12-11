package com.example.ui.screens

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.media.PodMediaManager
import com.example.domain.logic.PasswordStatus
import com.example.domain.logic.PinAttemptEvaluation
import com.example.domain.logic.PinSecurity
import com.example.domain.logic.PinStatus
import com.example.domain.model.*
import com.example.ui.auth.PinSessionStore
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Date

/**
 * In-workspace Staff Operator PIN Verifier / Switcher for shared warehouse/van tablets.
 */
@Composable
fun StaffPinSwitcherDialog(
    snapshot: WorkspaceSnapshot,
    currentVerifiedMember: CompanyMemberDoc?,
    onDismiss: () -> Unit,
    onVerifyPin: (CompanyMemberDoc, String, (PinAttemptEvaluation) -> Unit) -> Unit,
    onClearVerified: () -> Unit
) {
    var employeeIdInput by remember { mutableStateOf(currentVerifiedMember?.employeeId ?: "") }
    var rawPin by remember { mutableStateOf("") }
    var evalFeedback by remember { mutableStateOf<PinAttemptEvaluation?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Staff PIN Verifier & Switcher", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (currentVerifiedMember != null) {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraSuccessBg()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Active PIN Operator", style = MaterialTheme.typography.labelSmall, color = stockoraSuccessColor())
                                Text(
                                    "${currentVerifiedMember.displayName} (${currentVerifiedMember.employeeId ?: currentVerifiedMember.userId})",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            TextButton(onClick = { onClearVerified(); onDismiss() }) { Text("Clear") }
                        }
                    }
                }

                Text("Quick Select Employee", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    snapshot.nonDeletedMembers.filter { !it.employeeId.isNullOrBlank() && it.isCurrentlyActive() }.forEach { m ->
                        val emp = m.employeeId.orEmpty()
                        FilterChip(
                            selected = employeeIdInput.equals(emp, ignoreCase = true),
                            onClick = { employeeIdInput = emp; evalFeedback = null },
                            label = { Text("$emp • ${m.displayName}") }
                        )
                    }
                }

                OutlinedTextField(
                    value = employeeIdInput,
                    onValueChange = { employeeIdInput = it.uppercase(); evalFeedback = null },
                    label = { Text("Employee ID *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("switcher_employee_id_input")
                )
                OutlinedTextField(
                    value = rawPin,
                    onValueChange = { s ->
                        if (s.length <= 8 && s.all { it.isDigit() }) {
                            rawPin = s
                            evalFeedback = null
                        }
                    },
                    label = { Text("Individual PIN *") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("switcher_pin_input")
                )

                evalFeedback?.let { eval ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (eval.allowed) stockoraSuccessBg() else stockoraDangerBg()
                    ) {
                        Text(
                            text = eval.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (eval.allowed) stockoraSuccessColor() else stockoraDangerColor(),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("switcher_verify_button"),
                onClick = {
                    val target = snapshot.members.firstOrNull {
                        it.employeeId.equals(employeeIdInput.trim(), ignoreCase = true)
                    }
                    if (target == null) {
                        evalFeedback = PinAttemptEvaluation(false, false, 0, null, "Employee ID not found in this company.")
                        return@Button
                    }
                    onVerifyPin(target, rawPin) { res ->
                        evalFeedback = res
                        rawPin = ""
                        if (res.allowed) onDismiss()
                    }
                }
            ) {
                Text("Verify PIN")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/**
 * Mandatory / Voluntary PIN change dialog shown automatically when `forcePinChange == true`.
 */
@Composable
fun ForcePinChangeDialog(
    member: CompanyMemberDoc,
    isForced: Boolean,
    onDismiss: () -> Unit,
    onChangePin: (currentPin: String?, newPin: String) -> Unit
) {
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var showPins by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isForced) onDismiss() },
        title = {
            Text(
                if (isForced) "PIN Change Required" else "Change My PIN",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    if (isForced) {
                        "Your Company Admin requires you to set a new personal 4–8 digit PIN before continuing."
                    } else {
                        "Update your personal login & duty punch PIN."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!member.pinHash.isNullOrBlank()) {
                    OutlinedTextField(
                        value = currentPin,
                        onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) currentPin = it; errorMsg = null },
                        label = { Text("Current PIN *") },
                        singleLine = true,
                        visualTransformation = if (showPins) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPins = !showPins }) {
                                Icon(
                                    if (showPins) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPins) "Hide PIN" else "Show PIN"
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth().testTag("force_pin_current_input")
                    )
                }
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) newPin = it; errorMsg = null },
                    label = { Text("New PIN (4–8 digits) *") },
                    singleLine = true,
                    visualTransformation = if (showPins) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("force_pin_new_input")
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmPin = it; errorMsg = null },
                    label = { Text("Confirm New PIN *") },
                    singleLine = true,
                    visualTransformation = if (showPins) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("force_pin_confirm_input")
                )
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("force_pin_save_button"),
                onClick = {
                    if (!member.pinHash.isNullOrBlank() && currentPin.isBlank()) {
                        errorMsg = "Current PIN is required."
                        return@Button
                    }
                    val pinErr = PinSecurity.validateNewPinWithConfirmation(newPin, confirmPin)
                    if (pinErr != null) {
                        errorMsg = pinErr
                        return@Button
                    }
                    onChangePin(currentPin.ifBlank { null }, newPin)
                    if (!isForced) onDismiss()
                }
            ) {
                Text("Update PIN")
            }
        },
        dismissButton = if (!isForced) {
            { TextButton(onClick = onDismiss) { Text("Cancel") } }
        } else null
    )
}

@Composable
fun AdminPinSetResetDialog(
    member: CompanyMemberDoc,
    onDismiss: () -> Unit,
    onSavePin: (newPin: String, forceChangeOnNext: Boolean) -> Unit
) {
    val pinStatus = PinSecurity.getPinStatus(member)
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var pinVisible by remember { mutableStateOf(false) }
    var forceChange by remember { mutableStateOf(pinStatus != PinStatus.NO_PIN) }
    var confirmChecked by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (pinStatus == PinStatus.NO_PIN) "Create Employee PIN" else "Reset Employee PIN",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(member.displayName, fontWeight = FontWeight.Bold)
                        Text(
                            "${member.employeeId ?: "No Employee ID"} • ${CompanyRole.fromRaw(member.role).label} • ${pinStatus.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) newPin = it; errorMsg = null },
                    label = { Text("Individual PIN (4–8 digits) *") },
                    singleLine = true,
                    visualTransformation = if (pinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { pinVisible = !pinVisible }) {
                            Icon(
                                if (pinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (pinVisible) "Hide PIN" else "Show PIN"
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("admin_pin_new_input")
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmPin = it; errorMsg = null },
                    label = { Text("Confirm PIN *") },
                    singleLine = true,
                    visualTransformation = if (pinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("admin_pin_confirm_input")
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = forceChange, onCheckedChange = { forceChange = it })
                    Text("Require PIN change on next login", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = confirmChecked,
                        onCheckedChange = { confirmChecked = it; errorMsg = null },
                        modifier = Modifier.testTag("admin_pin_confirm_checkbox")
                    )
                    Text("Confirm saving new salted PIN hash", style = MaterialTheme.typography.bodySmall)
                }
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("admin_pin_save_button"),
                onClick = {
                    val err = PinSecurity.validateNewPinWithConfirmation(newPin, confirmPin)
                    if (err != null) {
                        errorMsg = err
                        return@Button
                    }
                    if (!confirmChecked) {
                        errorMsg = "Please confirm saving the PIN before proceeding."
                        return@Button
                    }
                    onSavePin(newPin.trim(), forceChange)
                }
            ) {
                Text(if (pinStatus == PinStatus.NO_PIN) "Create PIN" else "Reset PIN")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun StaffMasterScreen(
    snapshot: WorkspaceSnapshot,
    verifiedOperatorMember: CompanyMemberDoc?,
    onBack: () -> Unit,
    onSaveStaff: (CompanyMemberDoc, newRawPin: String?, forcePinChange: Boolean, newRawPassword: String?, forcePasswordChange: Boolean) -> Unit,
    onUnlockOrRevokeSession: (CompanyMemberDoc, unlockPin: Boolean, revokeSession: Boolean) -> Unit,
    onToggleMemberStatus: (CompanyMemberDoc, makeActive: Boolean) -> Unit = { _, _ -> },
    onMigrateLegacyIds: () -> Unit = {},
    onVerifyPinSession: (CompanyMemberDoc, String, (PinAttemptEvaluation) -> Unit) -> Unit,
    onClearVerifiedOperator: () -> Unit,
    onChangeOwnPin: (CompanyMemberDoc, currentPin: String?, newPin: String) -> Unit,
    onSetOrResetPassword: (CompanyMemberDoc, newPassword: String, forceChange: Boolean) -> Unit = { _, _, _ -> },
    onChangeOwnPassword: (CompanyMemberDoc, currentPassword: String?, newPassword: String) -> Unit = { _, _, _ -> },
    onDeleteMember: (CompanyMemberDoc) -> Unit = {},
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current

    var subTab by remember { mutableIntStateOf(0) } // 0: Users & Roles, 1: Login & Security History
    var search by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<StaffAccountStatus?>(null) }
    var editingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var pinDialogMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var passwordDialogMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var viewingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var deletingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var showPinSwitcher by remember { mutableStateOf(false) }
    var changingOwnPinFor by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var changingOwnPasswordFor by remember { mutableStateOf<CompanyMemberDoc?>(null) }

    val canManage = snapshot.canManageStaffMaster
    val canViewAllUsers = snapshot.isCompanyAdmin || snapshot.isViewOnlyOwner || snapshot.isViewOnlySupervisor
    val currentUid = snapshot.userProfile?.userId
    val nowMs = System.currentTimeMillis()
    val visibleBaseMembers = remember(snapshot.members, canViewAllUsers, currentUid, statusFilter) {
        val pool = if (statusFilter == StaffAccountStatus.DELETED) snapshot.members else snapshot.nonDeletedMembers
        if (canViewAllUsers) pool else pool.filter { it.userId == currentUid }
    }
    val filteredMembers = remember(visibleBaseMembers, search, statusFilter) {
        visibleBaseMembers.filter { m ->
            val matchesQuery = search.isBlank() ||
                m.displayName.contains(search, ignoreCase = true) ||
                (m.employeeId?.contains(search, ignoreCase = true) == true) ||
                (m.username?.contains(search, ignoreCase = true) == true) ||
                CompanyRole.fromRaw(m.role).label.contains(search, ignoreCase = true) ||
                (m.designation?.contains(search, ignoreCase = true) == true) ||
                (m.department?.contains(search, ignoreCase = true) == true) ||
                (m.mobile?.contains(search, ignoreCase = true) == true)
            val matchesStatus = statusFilter == null || StaffAccountStatus.fromRaw(m.accountStatus) == statusFilter
            matchesQuery && matchesStatus
        }
    }

    val nonDeletedVisible = remember(snapshot.nonDeletedMembers, canViewAllUsers, currentUid) {
        if (canViewAllUsers) snapshot.nonDeletedMembers else snapshot.nonDeletedMembers.filter { it.userId == currentUid }
    }
    val activeStaffCount = remember(nonDeletedVisible) { nonDeletedVisible.count { it.isCurrentlyActive() } }
    val lockedCount = remember(nonDeletedVisible, nowMs) {
        nonDeletedVisible.count { PinSecurity.getPinStatus(it, nowMs) == PinStatus.LOCKED }
    }
    val legacyMissingIdCount = remember(snapshot.nonDeletedMembers) {
        val seen = HashSet<String>()
        snapshot.nonDeletedMembers.count { m ->
            val norm = PinSecurity.normalizeEmployeeId(m.employeeId)
            norm.isBlank() || !seen.add(norm)
        }
    }
    val pinSessionExpiry = remember(context, currentUid) {
        PinSessionStore.getPinSessionExpiryEpochMs(context, currentUid)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Users & Role Security", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("staff_master_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (canManage) {
                        IconButton(
                            onClick = { showPinSwitcher = true },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("staff_pin_switcher_action")
                        ) {
                            Icon(Icons.Default.Pin, contentDescription = "Verify or switch operator PIN")
                        }
                        IconButton(
                            onClick = {
                                editingMember = CompanyMemberDoc(
                                    companyId = company.id,
                                    role = CompanyRole.STAFF.name,
                                    permissions = Permission.defaultsFor(CompanyRole.STAFF)
                                )
                            },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_staff_button")
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = "Add new user")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = subTab) {
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Users (${visibleBaseMembers.size})") })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Login History (${snapshot.staffSecurityEvents.size})") })
            }

            if (subTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("staff_master_list"),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (snapshot.isViewOnlyOwner || snapshot.isViewOnlySupervisor) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = stockoraInfoBg(),
                                border = BorderStroke(1.dp, StatusInfo.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth().testTag("view_only_users_banner")
                            ) {
                                Text(
                                    text = if (snapshot.isViewOnlyOwner) {
                                        "Company Owner Monitoring Mode: View users, roles, PIN statuses, and login history. Only Company Admin can create users or change PINs."
                                    } else {
                                        "Supervisor View-Only Mode: View directory and security status only. Creating users or resetting others' PINs is disabled."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = stockoraInfoColor(),
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    snapshot.activeMember?.let { me ->
                        val myPinStatus = PinSecurity.getPinStatus(me, nowMs)
                        val myPwdStatus = PinSecurity.getPasswordStatus(me, nowMs)
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "My Account • ${me.displayName}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Employee ID: ${me.employeeId ?: "Pending"} • ${CompanyRole.fromRaw(me.role).label} • ${myPinStatus.label} • ${myPwdStatus.label}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = stockoraHighlightTextColor()
                                    )
                                    pinSessionExpiry?.let { exp ->
                                        Text(
                                            text = "Session valid until ${DateFormat.format("yyyy-MM-dd HH:mm", Date(exp))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(
                                            onClick = { changingOwnPinFor = me },
                                            modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("change_my_pin_button")
                                        ) {
                                            Text("Change My PIN")
                                        }
                                        OutlinedButton(
                                            onClick = { changingOwnPasswordFor = me },
                                            modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("change_my_password_button")
                                        ) {
                                            Text("Change My Password")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (canManage) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Quick Create Account by Role", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val roleButtons = listOf(
                                        Triple(CompanyRole.COMPANY_ADMIN, "Create Admin", "create_admin_button"),
                                        Triple(CompanyRole.COMPANY_OWNER, "Create Owner", "create_owner_button"),
                                        Triple(CompanyRole.SUPERVISOR, "Create Supervisor", "create_supervisor_button"),
                                        Triple(CompanyRole.STAFF, "Create Staff", "create_staff_button")
                                    )
                                    roleButtons.forEach { (role, label, tag) ->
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
                                            Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(label)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (canManage && legacyMissingIdCount > 0) {
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = stockoraWarningBg(),
                                border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("legacy_employee_id_migration_card")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "$legacyMissingIdCount account(s) need a globally unique Employee ID",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = stockoraWarningColor()
                                        )
                                        Text(
                                            "Assign unique STK IDs so all users can sign in without Tenant ID.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(
                                        onClick = onMigrateLegacyIds,
                                        modifier = Modifier.testTag("migrate_employee_ids_button")
                                    ) {
                                        Text("Upgrade IDs")
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            KpiMetricCard(
                                title = "Active Users",
                                value = "$activeStaffCount",
                                subtitle = "${visibleBaseMembers.size} visible",
                                icon = Icons.Default.People,
                                accentColor = IndigoBlue,
                                modifier = Modifier.weight(1f)
                            )
                            KpiMetricCard(
                                title = "PIN Locked",
                                value = "$lockedCount",
                                subtitle = "5-attempt protection",
                                icon = Icons.Default.LockClock,
                                accentColor = if (lockedCount > 0) stockoraDangerColor() else SkyCyan,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (canViewAllUsers) {
                        item {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                label = { Text("Search name, Employee ID, role, department") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("staff_search_input")
                            )
                        }

                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    FilterChip(
                                        selected = statusFilter == null,
                                        onClick = { statusFilter = null },
                                        label = { Text("All") }
                                    )
                                }
                                items(StaffAccountStatus.entries) { st ->
                                    FilterChip(
                                        selected = statusFilter == st,
                                        onClick = { statusFilter = st },
                                        label = { Text(st.label) }
                                    )
                                }
                            }
                        }
                    }

                    if (filteredMembers.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = "No matching user accounts",
                                hint = "Add Company Owner, Admin, Supervisor, or Staff accounts with globally unique Employee IDs and salted PINs.",
                                actionLabel = if (canManage) "Add New User" else null,
                                onAction = if (canManage) {
                                    {
                                        editingMember = CompanyMemberDoc(
                                            companyId = company.id,
                                            role = CompanyRole.STAFF.name,
                                            permissions = Permission.defaultsFor(CompanyRole.STAFF)
                                        )
                                    }
                                } else null
                            )
                        }
                    } else {
                        items(filteredMembers, key = { it.userId }) { member ->
                            val st = StaffAccountStatus.fromRaw(member.accountStatus)
                            val role = CompanyRole.fromRaw(member.role)
                            val pinStatus = PinSecurity.getPinStatus(member, nowMs)
                            val pwdStatus = PinSecurity.getPasswordStatus(member, nowMs)
                            val isActive = member.isCurrentlyActive()
                            val isDeleted = member.softDeleted || st == StaffAccountStatus.DELETED
                            val shiftName = snapshot.shiftConfigs.firstOrNull { it.id == member.assignedShiftId }?.name
                            val primaryVeh = snapshot.vehicles.firstOrNull { it.id == member.primaryVehicleId }
                            val photoFile = remember(member.photoRef) { PodMediaManager.resolvePrivateMediaFile(context, member.photoRef) }
                            val deactivateCheck = remember(company, snapshot.members, member, currentUid) {
                                PinSecurity.canDeactivateOrDeleteMember(company, snapshot.members, member, currentUid.orEmpty(), isDeletion = false)
                            }
                            val deleteCheck = remember(company, snapshot.members, member, currentUid) {
                                PinSecurity.canDeactivateOrDeleteMember(company, snapshot.members, member, currentUid.orEmpty(), isDeletion = true)
                            }

                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 3.dp,
                                modifier = Modifier.testTag("user_security_card_${member.userId}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        if (photoFile != null) {
                                            AsyncImage(
                                                model = photoFile,
                                                contentDescription = "Photo of ${member.displayName}",
                                                modifier = Modifier.size(48.dp).clip(CircleShape),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Surface(
                                                modifier = Modifier.size(48.dp),
                                                shape = CircleShape,
                                                color = stockoraIndigoBannerBg(),
                                                border = BorderStroke(1.dp, IndigoBlue.copy(alpha = 0.45f))
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        member.displayName.take(2).uppercase(),
                                                        fontWeight = FontWeight.Bold,
                                                        color = stockoraHighlightTextColor()
                                                    )
                                                }
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(member.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = listOfNotNull(
                                                    member.employeeId?.takeIf { it.isNotBlank() } ?: "NO EMPLOYEE ID",
                                                    member.username?.takeIf { it.isNotBlank() }?.let { "@$it" },
                                                    role.label,
                                                    member.department?.takeIf { it.isNotBlank() } ?: member.designation
                                                ).joinToString(" | "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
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
                                        StatusPill(
                                            text = if (isDeleted) "DELETED" else if (isActive) "ACTIVE" else st.label,
                                            containerColor = if (isActive) stockoraSuccessBg() else stockoraDangerBg(),
                                            contentColor = if (isActive) stockoraSuccessColor() else stockoraDangerColor()
                                        )
                                        if (member.forcePinChange) {
                                            StatusPill("PIN Change Required", stockoraWarningBg(), stockoraWarningColor())
                                        }
                                        if (member.forcePasswordChange) {
                                            StatusPill("Password Change Required", stockoraWarningBg(), stockoraWarningColor())
                                        }
                                        shiftName?.let { AssistChip(onClick = {}, label = { Text("Shift: $it") }) }
                                        primaryVeh?.let { AssistChip(onClick = {}, label = { Text("Vehicle: ${it.registrationNumber}") }) }
                                    }

                                    member.lastLoginEpochMs?.let { lastLogin ->
                                        Text(
                                            "Last login: ${DateFormat.format("yyyy-MM-dd HH:mm", Date(lastLogin))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { viewingMember = member },
                                            modifier = Modifier.minimumInteractiveComponentSize().testTag("view_user_${member.userId}")
                                        ) {
                                            Text("View")
                                        }
                                        if (canManage && !isDeleted) {
                                            OutlinedButton(
                                                onClick = { editingMember = member },
                                                modifier = Modifier.minimumInteractiveComponentSize().testTag("edit_user_${member.userId}")
                                            ) {
                                                Text("Edit")
                                            }
                                            FilledTonalButton(
                                                onClick = { pinDialogMember = member },
                                                modifier = Modifier.minimumInteractiveComponentSize().testTag("pin_user_${member.userId}")
                                            ) {
                                                Text(if (pinStatus == PinStatus.NO_PIN) "Set PIN" else "Reset PIN")
                                            }
                                            FilledTonalButton(
                                                onClick = { passwordDialogMember = member },
                                                modifier = Modifier.minimumInteractiveComponentSize().testTag("password_user_${member.userId}")
                                            ) {
                                                Text(if (pwdStatus == PasswordStatus.NO_PASSWORD) "Set Password" else "Reset Password")
                                            }
                                            if (pinStatus == PinStatus.LOCKED || member.failedPinAttempts > 0) {
                                                Button(
                                                    onClick = { onUnlockOrRevokeSession(member, true, false) },
                                                    colors = ButtonDefaults.buttonColors(containerColor = IndigoBlue, contentColor = Color.White),
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) {
                                                    Text("Unlock Account")
                                                }
                                            }
                                            if (!isActive || deactivateCheck.allowed) {
                                                OutlinedButton(
                                                    onClick = { onToggleMemberStatus(member, !isActive) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) {
                                                    Text(
                                                        if (isActive) "Deactivate" else "Activate",
                                                        color = if (isActive) stockoraDangerColor() else stockoraSuccessColor()
                                                    )
                                                }
                                            }
                                            if (deleteCheck.allowed) {
                                                OutlinedButton(
                                                    onClick = { deletingMember = member },
                                                    border = BorderStroke(1.dp, stockoraDangerColor().copy(alpha = 0.55f)),
                                                    modifier = Modifier.minimumInteractiveComponentSize().testTag("delete_user_${member.userId}")
                                                ) {
                                                    Text("Delete", color = stockoraDangerColor())
                                                }
                                            }
                                            if (!member.activeSessionId.isNullOrBlank() && !member.activeSessionId.startsWith("revoked_")) {
                                                TextButton(
                                                    onClick = { onUnlockOrRevokeSession(member, false, true) }
                                                ) {
                                                    Text("Revoke Session", color = stockoraDangerColor())
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (snapshot.staffSecurityEvents.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = "No login or PIN security events yet",
                                hint = "User creations, PIN creations/resets, logins, failed attempts, lockouts, unlocks, and role changes appear here."
                            )
                        }
                    } else {
                        items(snapshot.staffSecurityEvents, key = { it.id }) { ev ->
                            val ts = ev.createdAt?.toDate()?.let { DateFormat.format("yyyy-MM-dd HH:mm", it).toString() } ?: "Pending"
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("${ev.memberName} (${ev.employeeId.ifBlank { ev.memberUid.take(6) }})", fontWeight = FontWeight.Bold)
                                        Text(ev.detail, style = MaterialTheme.typography.bodySmall)
                                        Text(ts, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    StatusPill(
                                        text = ev.eventType,
                                        containerColor = when {
                                            ev.eventType.contains("LOCK") || ev.eventType.contains("FAIL") || ev.eventType.contains("REVOKE") || ev.eventType.contains("DEACTIVAT") -> stockoraDangerBg()
                                            ev.eventType.contains("SUCCESS") || ev.eventType.contains("UNLOCK") || ev.eventType.contains("ACTIVAT") -> stockoraSuccessBg()
                                            else -> stockoraInfoBg()
                                        },
                                        contentColor = when {
                                            ev.eventType.contains("LOCK") || ev.eventType.contains("FAIL") || ev.eventType.contains("REVOKE") || ev.eventType.contains("DEACTIVAT") -> stockoraDangerColor()
                                            ev.eventType.contains("SUCCESS") || ev.eventType.contains("UNLOCK") || ev.eventType.contains("ACTIVAT") -> stockoraSuccessColor()
                                            else -> stockoraInfoColor()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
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
                onSaveStaff(updated, rawPin, forcePin, rawPwd, forcePwd)
                editingMember = null
            },
            onShowMessage = onShowMessage
        )
    }

    pinDialogMember?.let { target ->
        AdminPinSetResetDialog(
            member = target,
            onDismiss = { pinDialogMember = null },
            onSavePin = { newPin, forceChange ->
                onSaveStaff(target, newPin, forceChange, null, false)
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

    if (showPinSwitcher) {
        StaffPinSwitcherDialog(
            snapshot = snapshot,
            currentVerifiedMember = verifiedOperatorMember,
            onDismiss = { showPinSwitcher = false },
            onVerifyPin = onVerifyPinSession,
            onClearVerified = onClearVerifiedOperator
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
}
