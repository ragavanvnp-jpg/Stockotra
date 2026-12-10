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
import com.example.data.remote.StockoraEnterpriseRepository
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
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Unified pre-authentication STOCKORA Secure PIN Login Dialog launched from AuthScreen.
 * Supports Company Owner, Admin, Supervisor, and Staff via globally unique Employee ID + PIN.
 * Resolves Company / Tenant ID automatically in the backend — never prompts for Tenant ID.
 */
@Composable
fun StaffPinLoginDialog(
    onDismiss: () -> Unit,
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var employeeId by remember { mutableStateOf("") }
    var rawPin by remember { mutableStateOf("") }
    var pinVisible by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showForgotPinHelp by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Security, contentDescription = null, tint = stockoraHighlightTextColor())
                Text("STOCKORA Secure PIN Login", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Sign in with your unique Employee ID and 4–8 digit individual PIN (Company Owner, Admin, Supervisor, or Staff).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = employeeId,
                    onValueChange = { employeeId = it.uppercase(); errorMsg = null },
                    label = { Text("Employee ID *") },
                    placeholder = { Text("e.g. STK-4A1-8K2P") },
                    leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("pin_login_employee_input")
                )
                OutlinedTextField(
                    value = rawPin,
                    onValueChange = { input ->
                        if (input.length <= 8 && input.all { it.isDigit() }) {
                            rawPin = input
                            errorMsg = null
                        }
                    },
                    label = { Text("Individual PIN (4–8 digits) *") },
                    leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
                    trailingIcon = {
                        IconButton(
                            onClick = { pinVisible = !pinVisible },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("pin_login_toggle_visibility")
                        ) {
                            Icon(
                                imageVector = if (pinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (pinVisible) "Hide PIN" else "Show PIN"
                            )
                        }
                    },
                    singleLine = true,
                    visualTransformation = if (pinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("pin_login_pin_input")
                )

                TextButton(
                    onClick = { showForgotPinHelp = !showForgotPinHelp },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.testTag("pin_login_forgot_link")
                ) {
                    Text("Forgot PIN?", color = stockoraAccentSubtextColor())
                }
                if (showForgotPinHelp) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraInfoBg(),
                        border = BorderStroke(1.dp, StatusInfo.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().testTag("pin_login_forgot_banner")
                    ) {
                        Text(
                            "Forgot your PIN? Contact your Company Admin to securely reset your PIN.",
                            style = MaterialTheme.typography.bodySmall,
                            color = stockoraInfoColor(),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                errorMsg?.let { msg ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraDangerBg(),
                        modifier = Modifier.fillMaxWidth().testTag("pin_login_error_banner")
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = stockoraDangerColor(),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting,
                modifier = Modifier.testTag("pin_login_submit_button"),
                onClick = {
                    val firebaseReady = FirebaseApp.getApps(context).isNotEmpty()
                    if (!firebaseReady) {
                        errorMsg = "Firebase is not initialized on this device."
                        return@Button
                    }
                    val normEmp = PinSecurity.normalizeEmployeeId(employeeId)
                    if (normEmp.isBlank()) {
                        errorMsg = "Please enter your Employee ID."
                        return@Button
                    }
                    if (!PinSecurity.isValidPinFormat(rawPin)) {
                        errorMsg = "Individual PIN must be 4 to 8 numeric digits."
                        return@Button
                    }
                    isSubmitting = true
                    errorMsg = null
                    scope.launch {
                        val res = StockoraEnterpriseRepository.performStaffPinRemoteLogin(
                            auth = Firebase.auth,
                            employeeId = normEmp,
                            rawPin = rawPin
                        )
                        isSubmitting = false
                        res.onSuccess { loginResult ->
                            PinSessionStore.savePinSession(
                                context = context,
                                userId = loginResult.memberUid,
                                companyId = loginResult.companyId,
                                employeeId = loginResult.employeeId.ifBlank { normEmp },
                                role = loginResult.role,
                                expiresAtEpochMs = loginResult.sessionExpiresAtEpochMs
                            )
                            rawPin = ""
                            onAuthSuccess()
                        }.onFailure { err ->
                            errorMsg = err.localizedMessage ?: "PIN login failed."
                        }
                    }
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Signing In...")
                } else {
                    Text("Sign In with PIN")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) { Text("Cancel") }
        }
    )
}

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
                    snapshot.members.filter { !it.employeeId.isNullOrBlank() }.forEach { m ->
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
    onSaveStaff: (CompanyMemberDoc, newRawPin: String?, forcePinChange: Boolean) -> Unit,
    onUnlockOrRevokeSession: (CompanyMemberDoc, unlockPin: Boolean, revokeSession: Boolean) -> Unit,
    onToggleMemberStatus: (CompanyMemberDoc, makeActive: Boolean) -> Unit = { _, _ -> },
    onMigrateLegacyIds: () -> Unit = {},
    onVerifyPinSession: (CompanyMemberDoc, String, (PinAttemptEvaluation) -> Unit) -> Unit,
    onClearVerifiedOperator: () -> Unit,
    onChangeOwnPin: (CompanyMemberDoc, currentPin: String?, newPin: String) -> Unit,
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
    var showPinSwitcher by remember { mutableStateOf(false) }
    var changingOwnPinFor by remember { mutableStateOf<CompanyMemberDoc?>(null) }

    val canManage = snapshot.canManageStaffMaster
    val canViewAllUsers = snapshot.isCompanyAdmin || snapshot.isViewOnlyOwner || snapshot.isViewOnlySupervisor
    val currentUid = snapshot.userProfile?.userId
    val nowMs = System.currentTimeMillis()
    val visibleBaseMembers = remember(snapshot.members, canViewAllUsers, currentUid) {
        if (canViewAllUsers) snapshot.members
        else snapshot.members.filter { it.userId == currentUid }
    }
    val filteredMembers = remember(visibleBaseMembers, search, statusFilter) {
        visibleBaseMembers.filter { m ->
            val matchesQuery = search.isBlank() ||
                m.displayName.contains(search, ignoreCase = true) ||
                (m.employeeId?.contains(search, ignoreCase = true) == true) ||
                CompanyRole.fromRaw(m.role).label.contains(search, ignoreCase = true) ||
                (m.designation?.contains(search, ignoreCase = true) == true) ||
                (m.department?.contains(search, ignoreCase = true) == true) ||
                (m.mobile?.contains(search, ignoreCase = true) == true)
            val matchesStatus = statusFilter == null || StaffAccountStatus.fromRaw(m.accountStatus) == statusFilter
            matchesQuery && matchesStatus
        }
    }

    val activeStaffCount = remember(visibleBaseMembers) { visibleBaseMembers.count { it.isCurrentlyActive() } }
    val lockedCount = remember(visibleBaseMembers, nowMs) {
        visibleBaseMembers.count { PinSecurity.getPinStatus(it, nowMs) == PinStatus.LOCKED }
    }
    val legacyMissingIdCount = remember(snapshot.members) {
        val seen = HashSet<String>()
        snapshot.members.count { m ->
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
                    modifier = Modifier.fillMaxSize(),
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
                        item {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "My Account • ${me.displayName}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Employee ID: ${me.employeeId ?: "Pending"} • ${CompanyRole.fromRaw(me.role).label} • ${myPinStatus.label}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = stockoraHighlightTextColor()
                                        )
                                        pinSessionExpiry?.let { exp ->
                                            Text(
                                                text = "PIN session valid until ${DateFormat.format("yyyy-MM-dd HH:mm", Date(exp))}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    FilledTonalButton(
                                        onClick = { changingOwnPinFor = me },
                                        modifier = Modifier.minimumInteractiveComponentSize().testTag("change_my_pin_button")
                                    ) {
                                        Text("Change My PIN")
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
                            val isActive = member.isCurrentlyActive()
                            val shiftName = snapshot.shiftConfigs.firstOrNull { it.id == member.assignedShiftId }?.name
                            val primaryVeh = snapshot.vehicles.firstOrNull { it.id == member.primaryVehicleId }
                            val photoFile = remember(member.photoRef) { PodMediaManager.resolvePrivateMediaFile(context, member.photoRef) }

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
                                                    role.label,
                                                    member.designation
                                                ).joinToString(" | "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    // Name | Employee ID | Role | PIN Status | Status badges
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
                                            text = if (isActive) "ACTIVE" else st.label,
                                            containerColor = if (isActive) stockoraSuccessBg() else stockoraDangerBg(),
                                            contentColor = if (isActive) stockoraSuccessColor() else stockoraDangerColor()
                                        )
                                        if (member.forcePinChange) {
                                            StatusPill("PIN Change Required", stockoraWarningBg(), stockoraWarningColor())
                                        }
                                        shiftName?.let { AssistChip(onClick = {}, label = { Text("Shift: $it") }) }
                                        primaryVeh?.let { AssistChip(onClick = {}, label = { Text("Vehicle: ${it.registrationNumber}") }) }
                                    }

                                    member.lastLoginEpochMs?.let { lastLogin ->
                                        Text(
                                            "Last PIN login: ${DateFormat.format("yyyy-MM-dd HH:mm", Date(lastLogin))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (canManage) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            FilledTonalButton(
                                                onClick = { pinDialogMember = member },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Text(if (pinStatus == PinStatus.NO_PIN) "Create PIN" else "Reset PIN")
                                            }
                                            OutlinedButton(
                                                onClick = { editingMember = member },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Text("Edit / Role")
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
                                            if (member.userId != currentUid) {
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
                                            if (!member.activeSessionId.isNullOrBlank()) {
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
            onSave = { updated, rawPin, forceChange ->
                onSaveStaff(updated, rawPin, forceChange)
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
                onSaveStaff(target, newPin, forceChange)
                pinDialogMember = null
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
}

@Composable
fun UserSecurityEditorDialog(
    companyId: String,
    initial: CompanyMemberDoc,
    existingMembers: List<CompanyMemberDoc>,
    shifts: List<ShiftConfigDoc>,
    vehicles: List<VehicleDoc>,
    onDismiss: () -> Unit,
    onSave: (CompanyMemberDoc, newRawPin: String?, forcePinChange: Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val isNewUser = initial.userId.isBlank()
    val generatedUid = remember(initial.userId) { initial.userId.ifBlank { PinSecurity.generateMemberUid() } }
    val generatedEmployeeId = remember(companyId, initial.employeeId) {
        initial.employeeId?.takeIf { it.isNotBlank() }
            ?: PinSecurity.generateGlobalEmployeeId(companyId, existingMembers)
    }

    var userId by remember { mutableStateOf(generatedUid) }
    var displayName by remember { mutableStateOf(initial.displayName) }
    var employeeId by remember { mutableStateOf(generatedEmployeeId) }
    var email by remember { mutableStateOf(initial.email.orEmpty()) }
    var mobile by remember { mutableStateOf(initial.mobile.orEmpty()) }
    var designation by remember { mutableStateOf(initial.designation.orEmpty()) }
    var department by remember { mutableStateOf(initial.department.orEmpty()) }
    var notes by remember { mutableStateOf(initial.notes.orEmpty()) }
    var photoRef by remember { mutableStateOf(initial.photoRef) }
    var selectedRole by remember { mutableStateOf(CompanyRole.fromRaw(initial.role)) }
    var selectedStatus by remember { mutableStateOf(StaffAccountStatus.fromRaw(initial.accountStatus)) }
    var selectedShiftId by remember { mutableStateOf(initial.assignedShiftId) }
    var primaryVehicleId by remember { mutableStateOf(initial.primaryVehicleId) }
    var secondaryVehicleId by remember { mutableStateOf(initial.secondaryVehicleId) }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var pinVisible by remember { mutableStateOf(false) }
    var forcePinChange by remember { mutableStateOf(initial.forcePinChange) }
    var showAdvanced by remember { mutableStateOf(!isNewUser) }
    val selectedModules = remember {
        mutableStateListOf<String>().apply {
            if (initial.assignedModules.isNotEmpty()) addAll(initial.assignedModules)
        }
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val staffKey = userId.trim().ifBlank { employeeId.trim().ifBlank { "staff_${System.currentTimeMillis()}" } }
            PodMediaManager.saveStaffPhotoFromUri(context, companyId, staffKey, uri)
                .onSuccess { res ->
                    photoRef = res.relativeRef
                    onShowMessage("Profile photo saved privately inside app storage.")
                }
                .onFailure { err ->
                    onShowMessage(err.localizedMessage ?: "Failed to store photo.")
                }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNewUser) "Add New User" else "Edit User: ${initial.displayName}", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. Employee Full Name
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it; validationError = null },
                    label = { Text("1. Full Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_name_input")
                )

                // 2. Auto-generated Globally Unique Employee ID
                OutlinedTextField(
                    value = employeeId,
                    onValueChange = { employeeId = it.uppercase(); validationError = null },
                    label = { Text("2. Unique Employee ID *") },
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                employeeId = PinSecurity.generateGlobalEmployeeId(companyId, existingMembers)
                                validationError = null
                            }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Regenerate unique Employee ID")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_employee_id_input")
                )

                // 3. Assigned Role
                Text("3. Select Role *", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        CompanyRole.COMPANY_OWNER,
                        CompanyRole.COMPANY_ADMIN,
                        CompanyRole.SUPERVISOR,
                        CompanyRole.STAFF,
                        CompanyRole.MANAGER
                    ).forEach { role ->
                        FilterChip(
                            selected = selectedRole == role,
                            onClick = { selectedRole = role },
                            label = { Text(role.label) }
                        )
                    }
                }
                Text(
                    text = when (selectedRole) {
                        CompanyRole.COMPANY_OWNER -> "View-only company dashboards, reports, users & audit logs."
                        CompanyRole.COMPANY_ADMIN -> "Full access: manage users, PINs, settings & audit history."
                        CompanyRole.SUPERVISOR -> "View-only operational access; cannot manage users or other PINs."
                        CompanyRole.STAFF -> "Assigned operational modules only; cannot access Admin settings."
                        else -> "Operational role permissions."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 4. Set Individual PIN
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) newPin = it; validationError = null },
                    label = {
                        Text(
                            if (initial.pinHash.isNullOrBlank()) "4. Set Individual PIN (4–8 digits) *"
                            else "4. Reset PIN (leave blank to keep existing)"
                        )
                    },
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
                    modifier = Modifier.fillMaxWidth().testTag("staff_pin_set_input")
                )

                // 5. Confirm PIN
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmPin = it; validationError = null },
                    label = { Text("5. Confirm Individual PIN") },
                    singleLine = true,
                    visualTransformation = if (pinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("staff_pin_confirm_input")
                )

                Text("Account Status", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(StaffAccountStatus.ACTIVE, StaffAccountStatus.INACTIVE).forEach { st ->
                        FilterChip(
                            selected = selectedStatus == st,
                            onClick = { selectedStatus = st },
                            label = { Text(st.label) }
                        )
                    }
                }

                TextButton(
                    onClick = { showAdvanced = !showAdvanced },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(if (showAdvanced) "Hide Details, Linked UID & Modules" else "Show Details, Linked UID & Modules")
                }

                if (showAdvanced) {
                    OutlinedTextField(
                        value = userId,
                        onValueChange = { userId = it.trim(); validationError = null },
                        enabled = isNewUser,
                        label = { Text("Account UID (Auto-generated or Firebase UID)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("staff_uid_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("Work Email") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = mobile,
                            onValueChange = { mobile = it },
                            label = { Text("Mobile") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = designation,
                            onValueChange = { designation = it },
                            label = { Text("Designation") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = department,
                            onValueChange = { department = it },
                            label = { Text("Department") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (photoRef.isNullOrBlank()) "No profile photo" else "Private photo attached",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pick Photo")
                        }
                    }

                    if (shifts.isNotEmpty()) {
                        Text("Assigned Shift", style = MaterialTheme.typography.labelLarge)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = selectedShiftId == null, onClick = { selectedShiftId = null }, label = { Text("None") })
                            shifts.forEach { sh ->
                                FilterChip(selected = selectedShiftId == sh.id, onClick = { selectedShiftId = sh.id }, label = { Text(sh.name) })
                            }
                        }
                    }

                    if (vehicles.isNotEmpty()) {
                        Text("Primary Assigned Vehicle", style = MaterialTheme.typography.labelLarge)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = primaryVehicleId == null, onClick = { primaryVehicleId = null }, label = { Text("Unassigned") })
                            vehicles.filter { it.active }.forEach { v ->
                                FilterChip(selected = primaryVehicleId == v.id, onClick = { primaryVehicleId = v.id }, label = { Text(v.registrationNumber) })
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = forcePinChange, onCheckedChange = { forcePinChange = it })
                        Text("Require PIN change on next login", style = MaterialTheme.typography.bodySmall)
                    }

                    Text("Permitted Modules (empty = role/company defaults)", style = MaterialTheme.typography.labelLarge)
                    val quickModules = listOf(
                        SaasModule.SALES, SaasModule.CUSTOMERS, SaasModule.DELIVERIES,
                        SaasModule.VEHICLES, SaasModule.INVENTORY, SaasModule.QR_BARCODE,
                        SaasModule.PURCHASES, SaasModule.STAFF_ATTENDANCE, SaasModule.ACCOUNTS_EXPENSES, SaasModule.REPORTS
                    )
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        quickModules.forEach { mod ->
                            val enabled = mod.name in selectedModules
                            FilterChip(
                                selected = enabled,
                                onClick = {
                                    if (enabled) selectedModules.remove(mod.name) else selectedModules.add(mod.name)
                                },
                                label = { Text(mod.title) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes / License Info") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                validationError?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("staff_save_submit_button"),
                onClick = {
                    val normEmp = PinSecurity.normalizeEmployeeId(employeeId)
                    if (displayName.trim().length < 2) {
                        validationError = "Full Name is required (min 2 characters)."
                        return@Button
                    }
                    if (normEmp.isBlank()) {
                        validationError = "Unique Employee ID is required."
                        return@Button
                    }
                    val duplicateEmp = existingMembers.any {
                        it.userId != userId.trim() && it.employeeId?.trim()?.equals(normEmp, ignoreCase = true) == true
                    }
                    if (duplicateEmp) {
                        validationError = "Employee ID '$normEmp' is already used. Tap refresh to generate a unique ID."
                        return@Button
                    }
                    if (isNewUser && newPin.isBlank()) {
                        validationError = "Set an individual 4–8 digit PIN for the new user."
                        return@Button
                    }
                    if (newPin.isNotBlank() || confirmPin.isNotBlank()) {
                        val pinErr = PinSecurity.validateNewPinWithConfirmation(newPin, confirmPin)
                        if (pinErr != null) {
                            validationError = pinErr
                            return@Button
                        }
                    }
                    val perms = if (!isNewUser && initial.permissions.isNotEmpty() && initial.role == selectedRole.name) {
                        initial.permissions
                    } else {
                        Permission.defaultsFor(selectedRole)
                    }
                    onSave(
                        initial.copy(
                            companyId = companyId,
                            userId = userId.trim().ifBlank { PinSecurity.generateMemberUid() },
                            employeeId = normEmp,
                            displayName = displayName.trim(),
                            email = email.trim().ifBlank { null },
                            mobile = mobile.trim().ifBlank { null },
                            photoRef = photoRef,
                            designation = designation.trim().ifBlank { null },
                            department = department.trim().ifBlank { null },
                            joiningDateEpochMs = initial.joiningDateEpochMs ?: System.currentTimeMillis(),
                            role = selectedRole.name,
                            permissions = perms,
                            accountStatus = selectedStatus.name,
                            active = selectedStatus == StaffAccountStatus.ACTIVE,
                            assignedShiftId = selectedShiftId,
                            primaryVehicleId = primaryVehicleId,
                            secondaryVehicleId = secondaryVehicleId,
                            assignedModules = selectedModules.toList(),
                            notes = notes.trim().ifBlank { null }
                        ),
                        newPin.ifBlank { null },
                        forcePinChange
                    )
                }
            ) { Text("6. Save Employee") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
