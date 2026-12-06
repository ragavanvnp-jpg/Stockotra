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
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.media.PodMediaManager
import com.example.data.remote.StockoraEnterpriseRepository
import com.example.domain.logic.PinAttemptEvaluation
import com.example.domain.logic.PinSecurity
import com.example.domain.model.*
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
 * Pre-authentication Staff Individual PIN Login Dialog launched from AuthScreen.
 * Uses the optional Cloud Function custom-token endpoint (`STAFF_PIN_AUTH_URL`) and NEVER
 * logs plaintext PINs or falls back to anonymous/passwordless login.
 */
@Composable
fun StaffPinLoginDialog(
    onDismiss: () -> Unit,
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var companyId by remember { mutableStateOf("") }
    var employeeId by remember { mutableStateOf("") }
    var rawPin by remember { mutableStateOf("") }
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
                Text("Staff Individual PIN Login", fontWeight = FontWeight.Bold)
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
                    "Enter your Company Tenant ID, unique Employee ID, and your 4–8 digit individual PIN.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = companyId,
                    onValueChange = { companyId = it; errorMsg = null },
                    label = { Text("Company / Tenant ID *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("pin_login_company_input")
                )
                OutlinedTextField(
                    value = employeeId,
                    onValueChange = { employeeId = it.uppercase(); errorMsg = null },
                    label = { Text("Employee ID *") },
                    placeholder = { Text("e.g. EMP-101") },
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
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("pin_login_pin_input")
                )

                TextButton(
                    onClick = { showForgotPinHelp = !showForgotPinHelp },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("Forgot PIN or Locked Out?", color = stockoraLavenderTextColor())
                }
                if (showForgotPinHelp) {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraLavenderChipBg(), border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f))) {
                        Text(
                            "For security, PINs are salted & hashed and cannot be recovered. Ask your Company Admin to reset your PIN or unlock your lockout inside Staff Master -> Security.",
                            style = MaterialTheme.typography.bodySmall,
                            color = stockoraLavenderTextColor(),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                errorMsg?.let { msg ->
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraDangerBg()) {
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
                    isSubmitting = true
                    errorMsg = null
                    scope.launch {
                        val res = StockoraEnterpriseRepository.performStaffPinRemoteLogin(
                            auth = Firebase.auth,
                            companyId = companyId,
                            employeeId = employeeId,
                            rawPin = rawPin
                        )
                        isSubmitting = false
                        res.onSuccess {
                            rawPin = ""
                            onAuthSuccess()
                        }.onFailure { err ->
                            errorMsg = err.localizedMessage ?: "Staff PIN login failed."
                        }
                    }
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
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
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isForced) onDismiss() },
        title = {
            Text(
                if (isForced) "PIN Change Required" else "Update My PIN",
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
                        label = { Text("Current PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) newPin = it; errorMsg = null },
                    label = { Text("New PIN (4–8 digits) *") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("force_pin_new_input")
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmPin = it; errorMsg = null },
                    label = { Text("Confirm New PIN *") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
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
                    if (!PinSecurity.isValidPinFormat(newPin)) {
                        errorMsg = "New PIN must be 4–8 numeric digits."
                        return@Button
                    }
                    if (newPin != confirmPin) {
                        errorMsg = "PIN confirmation does not match."
                        return@Button
                    }
                    onChangePin(currentPin.ifBlank { null }, newPin)
                    onDismiss()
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
fun StaffMasterScreen(
    snapshot: WorkspaceSnapshot,
    verifiedOperatorMember: CompanyMemberDoc?,
    onBack: () -> Unit,
    onSaveStaff: (CompanyMemberDoc, newRawPin: String?, forcePinChange: Boolean) -> Unit,
    onUnlockOrRevokeSession: (CompanyMemberDoc, unlockPin: Boolean, revokeSession: Boolean) -> Unit,
    onVerifyPinSession: (CompanyMemberDoc, String, (PinAttemptEvaluation) -> Unit) -> Unit,
    onClearVerifiedOperator: () -> Unit,
    onChangeOwnPin: (CompanyMemberDoc, currentPin: String?, newPin: String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current

    var subTab by remember { mutableIntStateOf(0) } // 0: Directory, 1: Security & Login History
    var search by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<StaffAccountStatus?>(null) }
    var editingMember by remember { mutableStateOf<CompanyMemberDoc?>(null) }
    var showPinSwitcher by remember { mutableStateOf(false) }
    var changingOwnPinFor by remember { mutableStateOf<CompanyMemberDoc?>(null) }

    val canManage = snapshot.canManageStaffMaster
    val nowMs = System.currentTimeMillis()
    val filteredMembers = remember(snapshot.members, search, statusFilter) {
        snapshot.members.filter { m ->
            val matchesQuery = search.isBlank() ||
                m.displayName.contains(search, ignoreCase = true) ||
                (m.employeeId?.contains(search, ignoreCase = true) == true) ||
                (m.designation?.contains(search, ignoreCase = true) == true) ||
                (m.department?.contains(search, ignoreCase = true) == true) ||
                (m.mobile?.contains(search, ignoreCase = true) == true)
            val matchesStatus = statusFilter == null || StaffAccountStatus.fromRaw(m.accountStatus) == statusFilter
            matchesQuery && matchesStatus
        }
    }

    val activeStaffCount = remember(snapshot.members) { snapshot.members.count { it.isCurrentlyActive() } }
    val lockedCount = remember(snapshot.members, nowMs) {
        snapshot.members.count { (it.lockedUntilEpochMs ?: 0L) > nowMs }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Staff Master & PIN Security", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("staff_master_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showPinSwitcher = true },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("staff_pin_switcher_action")
                    ) {
                        Icon(Icons.Default.Pin, contentDescription = "Verify or switch staff PIN")
                    }
                    if (canManage) {
                        IconButton(
                            onClick = { editingMember = CompanyMemberDoc(companyId = company.id) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_staff_button")
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = "Add staff")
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
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Directory (${snapshot.members.size})") })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Security (${snapshot.staffSecurityEvents.size})") })
            }

            if (subTab == 0) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (snapshot.isViewOnlyOwner) {
                        item {
                            Surface(shape = MaterialTheme.shapes.small, color = stockoraLavenderChipBg(), border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "Owner Monitoring Mode: View staff profiles, vehicles & login security history (Company Admin manages creation/PIN resets).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = stockoraLavenderTextColor(),
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Tenant ID for Staff PIN Login", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(company.id, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
                                }
                                snapshot.activeMember?.let { me ->
                                    TextButton(onClick = { changingOwnPinFor = me }) {
                                        Text("Change My PIN")
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            KpiMetricCard(
                                title = "Active Staff",
                                value = "$activeStaffCount",
                                subtitle = "${snapshot.members.size} total",
                                icon = Icons.Default.People,
                                accentColor = LemonYellow,
                                modifier = Modifier.weight(1f)
                            )
                            KpiMetricCard(
                                title = "PIN Locked",
                                value = "$lockedCount",
                                subtitle = "5-attempt protection",
                                icon = Icons.Default.LockClock,
                                accentColor = if (lockedCount > 0) stockoraDangerColor() else ElectricLavender,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text("Search name, Employee ID, role, department, mobile") },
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

                    if (filteredMembers.isEmpty()) {
                        item {
                            EmptyStateView(
                                title = "No matching staff profiles",
                                hint = "Add employees with unique Employee IDs, roles, shifts, vehicles, and salted PINs.",
                                actionLabel = if (canManage) "Add Staff Member" else null,
                                onAction = if (canManage) { { editingMember = CompanyMemberDoc(companyId = company.id) } } else null
                            )
                        }
                    } else {
                        items(filteredMembers, key = { it.userId }) { member ->
                            val st = StaffAccountStatus.fromRaw(member.accountStatus)
                            val role = CompanyRole.fromRaw(member.role)
                            val isLocked = (member.lockedUntilEpochMs ?: 0L) > nowMs
                            val shiftName = snapshot.shiftConfigs.firstOrNull { it.id == member.assignedShiftId }?.name
                            val primaryVeh = snapshot.vehicles.firstOrNull { it.id == member.primaryVehicleId }
                            val photoFile = remember(member.photoRef) { PodMediaManager.resolvePrivateMediaFile(context, member.photoRef) }

                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                shadowElevation = 3.dp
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
                                                color = stockoraLavenderChipBg(),
                                                border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.45f))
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
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(member.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                val empId = member.employeeId
                                                if (!empId.isNullOrBlank()) {
                                                    StatusPill(empId, stockoraLavenderChipBg(), stockoraLavenderTextColor())
                                                }
                                            }
                                            Text(
                                                listOfNotNull(
                                                    role.label,
                                                    member.designation,
                                                    member.department
                                                ).joinToString(" • "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        StatusPill(
                                            text = if (isLocked) "LOCKED" else st.label,
                                            containerColor = when {
                                                isLocked || st == StaffAccountStatus.SUSPENDED || st == StaffAccountStatus.RESIGNED -> stockoraDangerBg()
                                                st == StaffAccountStatus.INACTIVE -> stockoraWarningBg()
                                                else -> stockoraSuccessBg()
                                            },
                                            contentColor = when {
                                                isLocked || st == StaffAccountStatus.SUSPENDED || st == StaffAccountStatus.RESIGNED -> stockoraDangerColor()
                                                st == StaffAccountStatus.INACTIVE -> stockoraWarningColor()
                                                else -> stockoraSuccessColor()
                                            }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        member.mobile?.takeIf { it.isNotBlank() }?.let {
                                            AssistChip(onClick = {}, label = { Text("Mob: $it") })
                                        }
                                        shiftName?.let {
                                            AssistChip(onClick = {}, label = { Text("Shift: $it") })
                                        }
                                        primaryVeh?.let {
                                            AssistChip(onClick = {}, label = { Text("Vehicle: ${it.registrationNumber}") })
                                        }
                                        AssistChip(
                                            onClick = {},
                                            label = { Text(if (!member.pinHash.isNullOrBlank()) "PIN Configured" else "No PIN") }
                                        )
                                        if (member.forcePinChange) {
                                            StatusPill("Force PIN Reset", stockoraWarningBg(), stockoraWarningColor())
                                        }
                                    }

                                    member.lastLoginEpochMs?.let { lastLogin ->
                                        Text(
                                            "Last PIN verification: ${DateFormat.format("yyyy-MM-dd HH:mm", Date(lastLogin))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (canManage) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { editingMember = member },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Text("Edit / PIN & Modules")
                                            }
                                            if (isLocked || member.failedPinAttempts > 0) {
                                                FilledTonalButton(
                                                    onClick = { onUnlockOrRevokeSession(member, true, false) }
                                                ) {
                                                    Text("Unlock PIN")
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
                                title = "No security events yet",
                                hint = "PIN verifications, lockouts, unlocks, PIN resets, and session revocations appear here."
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
                                            ev.eventType.contains("LOCK") || ev.eventType.contains("FAIL") || ev.eventType.contains("REVOKE") -> stockoraDangerBg()
                                            ev.eventType.contains("SUCCESS") || ev.eventType.contains("UNLOCK") -> stockoraSuccessBg()
                                            else -> stockoraLavenderChipBg()
                                        },
                                        contentColor = when {
                                            ev.eventType.contains("LOCK") || ev.eventType.contains("FAIL") || ev.eventType.contains("REVOKE") -> stockoraDangerColor()
                                            ev.eventType.contains("SUCCESS") || ev.eventType.contains("UNLOCK") -> stockoraSuccessColor()
                                            else -> stockoraLavenderTextColor()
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
        StaffEditDialog(
            companyId = company.id,
            initial = initial,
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
private fun StaffEditDialog(
    companyId: String,
    initial: CompanyMemberDoc,
    shifts: List<ShiftConfigDoc>,
    vehicles: List<VehicleDoc>,
    onDismiss: () -> Unit,
    onSave: (CompanyMemberDoc, newRawPin: String?, forcePinChange: Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var userId by remember { mutableStateOf(initial.userId) }
    var employeeId by remember { mutableStateOf(initial.employeeId.orEmpty()) }
    var displayName by remember { mutableStateOf(initial.displayName) }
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
    var forcePinChange by remember { mutableStateOf(initial.forcePinChange) }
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
                    onShowMessage("Staff photo saved privately inside app storage.")
                }
                .onFailure { err ->
                    onShowMessage(err.localizedMessage ?: "Failed to store staff photo.")
                }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.userId.isBlank()) "Add Staff Member" else "Edit Staff: ${initial.displayName}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = userId,
                    onValueChange = { userId = it.trim(); validationError = null },
                    enabled = initial.userId.isBlank(),
                    label = { Text("Firebase User ID (UID) *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_uid_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = employeeId,
                        onValueChange = { employeeId = it.uppercase(); validationError = null },
                        label = { Text("Employee ID *") },
                        placeholder = { Text("EMP-001") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("staff_employee_id_input")
                    )
                    OutlinedTextField(
                        value = mobile,
                        onValueChange = { mobile = it },
                        label = { Text("Mobile") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it; validationError = null },
                    label = { Text("Full Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_name_input")
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Work Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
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
                        text = if (photoRef.isNullOrBlank()) "No profile photo selected" else "Private photo attached",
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

                Text("Role", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompanyRole.entries.forEach { role ->
                        FilterChip(
                            selected = selectedRole == role,
                            onClick = { selectedRole = role },
                            label = { Text(role.label) }
                        )
                    }
                }

                Text("Account Status", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StaffAccountStatus.entries.forEach { st ->
                        FilterChip(
                            selected = selectedStatus == st,
                            onClick = { selectedStatus = st },
                            label = { Text(st.label) }
                        )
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
                    Text("Secondary Vehicle", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = secondaryVehicleId == null, onClick = { secondaryVehicleId = null }, label = { Text("None") })
                        vehicles.filter { it.active && it.id != primaryVehicleId }.forEach { v ->
                            FilterChip(selected = secondaryVehicleId == v.id, onClick = { secondaryVehicleId = v.id }, label = { Text(v.registrationNumber) })
                        }
                    }
                }

                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) newPin = it; validationError = null },
                    label = {
                        Text(if (initial.pinHash.isNullOrBlank()) "Set Individual PIN (4–8 digits)" else "Reset Individual PIN (leave blank to keep existing)")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("staff_pin_set_input")
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = forcePinChange, onCheckedChange = { forcePinChange = it })
                    Text("Require PIN change on next login", style = MaterialTheme.typography.bodySmall)
                }

                Text("Permitted Modules (empty = company defaults)", style = MaterialTheme.typography.labelLarge)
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

                validationError?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("staff_save_submit_button"),
                onClick = {
                    if (userId.isBlank() || displayName.isBlank()) {
                        validationError = "User ID and Full Name are required."
                        return@Button
                    }
                    if (newPin.isNotBlank() && !PinSecurity.isValidPinFormat(newPin)) {
                        validationError = "New PIN must be 4–8 digits."
                        return@Button
                    }
                    val perms = if (initial.permissions.isNotEmpty() && initial.role == selectedRole.name) {
                        initial.permissions
                    } else {
                        Permission.defaultsFor(selectedRole)
                    }
                    onSave(
                        initial.copy(
                            companyId = companyId,
                            userId = userId.trim(),
                            employeeId = employeeId.trim().uppercase().ifBlank { null },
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
            ) { Text("Save Staff") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
