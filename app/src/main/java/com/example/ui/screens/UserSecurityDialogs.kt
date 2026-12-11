package com.example.ui.screens

import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.media.PodMediaManager
import com.example.data.remote.StockoraEnterpriseRepository
import com.example.domain.logic.PasswordStatus
import com.example.domain.logic.PinSecurity
import com.example.domain.logic.PinStatus
import com.example.domain.model.*
import com.example.ui.auth.PinSessionStore
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Unified pre-authentication STOCKORA Secure Login Dialog launched from AuthScreen.
 * Supports Company Owner, Admin, Supervisor, and Staff via:
 * - Employee ID + Individual PIN (4–8 digits)
 * - Employee ID / Username / Email + Individual Password
 * Resolves Company / Tenant ID automatically in the backend — never prompts for Tenant ID.
 */
@Composable
fun StaffPinLoginDialog(
    onDismiss: () -> Unit,
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var usePasswordMode by remember { mutableStateOf(false) }
    var identifier by remember { mutableStateOf("") }
    var rawSecret by remember { mutableStateOf("") }
    var secretVisible by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showForgotHelp by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Security, contentDescription = null, tint = stockoraHighlightTextColor())
                Text("STOCKORA Secure Login", fontWeight = FontWeight.Bold)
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
                    "Sign in with your Employee ID, Username, or Work Email using your Individual PIN or Password. Your company workspace is resolved automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !usePasswordMode,
                        onClick = {
                            if (usePasswordMode) {
                                usePasswordMode = false
                                rawSecret = ""
                                errorMsg = null
                            }
                        },
                        leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Individual PIN") },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("login_mode_pin_chip")
                    )
                    FilterChip(
                        selected = usePasswordMode,
                        onClick = {
                            if (!usePasswordMode) {
                                usePasswordMode = true
                                rawSecret = ""
                                errorMsg = null
                            }
                        },
                        leadingIcon = { Icon(Icons.Default.Password, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Password") },
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("login_mode_password_chip")
                    )
                }

                OutlinedTextField(
                    value = identifier,
                    onValueChange = { input ->
                        identifier = if (!usePasswordMode) input.uppercase() else input
                        errorMsg = null
                    },
                    label = {
                        Text(if (usePasswordMode) "Employee ID, Username, or Email *" else "Employee ID *")
                    },
                    placeholder = {
                        Text(if (usePasswordMode) "STK-... / username / email" else "e.g. STK-4A1-8K2P")
                    },
                    leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("pin_login_employee_input")
                )

                OutlinedTextField(
                    value = rawSecret,
                    onValueChange = { input ->
                        if (!usePasswordMode) {
                            if (input.length <= 8 && input.all { it.isDigit() }) {
                                rawSecret = input
                                errorMsg = null
                            }
                        } else if (input.length <= PinSecurity.MAX_PASSWORD_LENGTH) {
                            rawSecret = input
                            errorMsg = null
                        }
                    },
                    label = {
                        Text(if (usePasswordMode) "Individual Password *" else "Individual PIN (4–8 digits) *")
                    },
                    leadingIcon = {
                        Icon(
                            if (usePasswordMode) Icons.Default.Lock else Icons.Default.Pin,
                            contentDescription = null
                        )
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { secretVisible = !secretVisible },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("pin_login_toggle_visibility")
                        ) {
                            Icon(
                                imageVector = if (secretVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (secretVisible) "Hide credential" else "Show credential"
                            )
                        }
                    },
                    singleLine = true,
                    visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (usePasswordMode) KeyboardType.Password else KeyboardType.NumberPassword
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(if (usePasswordMode) "password_login_secret_input" else "pin_login_pin_input")
                )

                TextButton(
                    onClick = { showForgotHelp = !showForgotHelp },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.testTag("pin_login_forgot_link")
                ) {
                    Text("Forgot PIN or Password?", color = stockoraAccentSubtextColor())
                }
                if (showForgotHelp) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraInfoBg(),
                        border = BorderStroke(1.dp, StatusInfo.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().testTag("pin_login_forgot_banner")
                    ) {
                        Text(
                            "Forgot your PIN or Password? Contact your Company Admin to securely reset your credentials.",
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
                    if (FirebaseApp.getApps(context).isEmpty()) {
                        errorMsg = "Firebase is not initialized on this device."
                        return@Button
                    }
                    val cleanId = if (usePasswordMode) identifier.trim() else PinSecurity.normalizeEmployeeId(identifier)
                    if (cleanId.isBlank()) {
                        errorMsg = if (usePasswordMode) "Please enter your Employee ID, Username, or Email." else "Please enter your Employee ID."
                        return@Button
                    }
                    if (!usePasswordMode && !PinSecurity.isValidPinFormat(rawSecret)) {
                        errorMsg = "Individual PIN must be 4 to 8 numeric digits."
                        return@Button
                    }
                    if (usePasswordMode && !PinSecurity.isValidPasswordFormat(rawSecret)) {
                        errorMsg = "Password must be ${PinSecurity.MIN_PASSWORD_LENGTH} to ${PinSecurity.MAX_PASSWORD_LENGTH} characters."
                        return@Button
                    }
                    isSubmitting = true
                    errorMsg = null
                    scope.launch {
                        val res = StockoraEnterpriseRepository.performStaffCredentialRemoteLogin(
                            auth = Firebase.auth,
                            identifier = cleanId,
                            secret = rawSecret,
                            usePassword = usePasswordMode
                        )
                        isSubmitting = false
                        res.onSuccess { loginResult ->
                            PinSessionStore.savePinSession(
                                context = context,
                                userId = loginResult.memberUid,
                                companyId = loginResult.companyId,
                                employeeId = loginResult.employeeId.ifBlank { cleanId },
                                role = loginResult.role,
                                expiresAtEpochMs = loginResult.sessionExpiresAtEpochMs
                            )
                            rawSecret = ""
                            onAuthSuccess()
                        }.onFailure { err ->
                            errorMsg = err.localizedMessage ?: "Login failed."
                        }
                    }
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Signing In...")
                } else {
                    Text(if (usePasswordMode) "Sign In with Password" else "Sign In with PIN")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) { Text("Cancel") }
        }
    )
}

/**
 * Full Create / Edit User dialog supporting Role, Employee ID, Username, Department, Account Status,
 * Editable Permissions, Individual PIN, and Individual Password with explicit confirmation before save.
 */
@Composable
fun UserSecurityEditorDialog(
    companyId: String,
    initial: CompanyMemberDoc,
    existingMembers: List<CompanyMemberDoc>,
    shifts: List<ShiftConfigDoc>,
    vehicles: List<VehicleDoc>,
    onDismiss: () -> Unit,
    onSave: (
        member: CompanyMemberDoc,
        newRawPin: String?,
        forcePinChange: Boolean,
        newRawPassword: String?,
        forcePasswordChange: Boolean
    ) -> Unit,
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
    var username by remember { mutableStateOf(initial.username.orEmpty()) }
    var email by remember { mutableStateOf(initial.email.orEmpty()) }
    var mobile by remember { mutableStateOf(initial.mobile.orEmpty()) }
    var designation by remember { mutableStateOf(initial.designation.orEmpty()) }
    var department by remember { mutableStateOf(initial.department.orEmpty()) }
    var notes by remember { mutableStateOf(initial.notes.orEmpty()) }
    var photoRef by remember { mutableStateOf(initial.photoRef) }
    var selectedRole by remember { mutableStateOf(CompanyRole.fromRaw(initial.role)) }
    var selectedStatus by remember {
        mutableStateOf(
            StaffAccountStatus.fromRaw(initial.accountStatus).let {
                if (it == StaffAccountStatus.DELETED) StaffAccountStatus.INACTIVE else it
            }
        )
    }
    var selectedShiftId by remember { mutableStateOf(initial.assignedShiftId) }
    var primaryVehicleId by remember { mutableStateOf(initial.primaryVehicleId) }
    val secondaryVehicleId by remember { mutableStateOf(initial.secondaryVehicleId) }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var secretVisible by remember { mutableStateOf(false) }
    var forcePinChange by remember { mutableStateOf(initial.forcePinChange) }
    var forcePasswordChange by remember { mutableStateOf(initial.forcePasswordChange) }
    var showAdvanced by remember { mutableStateOf(!isNewUser) }
    var showConfirmSavePrompt by remember { mutableStateOf(false) }
    val selectedPermissions = remember {
        mutableStateListOf<String>().apply {
            val base = initial.permissions.ifEmpty { Permission.defaultsFor(selectedRole) }
            addAll(base.distinct())
        }
    }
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

    fun buildValidatedMember(): CompanyMemberDoc? {
        val normEmp = PinSecurity.normalizeEmployeeId(employeeId)
        if (displayName.trim().length < 2) {
            validationError = "Full Name is required (min 2 characters)."
            return null
        }
        if (normEmp.isBlank()) {
            validationError = "Unique Employee ID is required."
            return null
        }
        val duplicateEmp = existingMembers.any {
            it.userId != userId.trim() && it.employeeId?.trim()?.equals(normEmp, ignoreCase = true) == true
        }
        if (duplicateEmp) {
            validationError = "Employee ID '$normEmp' is already used. Tap refresh to generate a unique ID."
            return null
        }
        val cleanUser = PinSecurity.normalizeUsername(username)
        if (cleanUser.isNotEmpty()) {
            if (!PinSecurity.isValidUsernameFormat(cleanUser)) {
                validationError = "Username must be 3 to 40 characters (letters, digits, dot, underscore, dash)."
                return null
            }
            val dupUser = existingMembers.any {
                it.userId != userId.trim() && !it.softDeleted &&
                    it.username?.trim()?.equals(cleanUser, ignoreCase = true) == true
            }
            if (dupUser) {
                validationError = "Username '$cleanUser' is already in use in this company."
                return null
            }
        }
        if (!isNewUser) {
            val roleGuard = PinSecurity.canChangeMemberRole(existingMembers, initial, selectedRole)
            if (!roleGuard.allowed) {
                validationError = roleGuard.reason
                return null
            }
        }
        if (isNewUser && newPin.isBlank() && newPassword.isBlank()) {
            validationError = "Set an Individual PIN (4–8 digits) or Password (6+ chars) for the new user."
            return null
        }
        if (newPin.isNotBlank() || confirmPin.isNotBlank()) {
            val pinErr = PinSecurity.validateNewPinWithConfirmation(newPin, confirmPin)
            if (pinErr != null) {
                validationError = pinErr
                return null
            }
        }
        if (newPassword.isNotBlank() || confirmPassword.isNotBlank()) {
            val pwdErr = PinSecurity.validateNewPasswordWithConfirmation(newPassword, confirmPassword)
            if (pwdErr != null) {
                validationError = pwdErr
                return null
            }
        }
        val finalPerms = selectedPermissions.distinct().ifEmpty { Permission.defaultsFor(selectedRole) }
        return initial.copy(
            companyId = companyId,
            userId = userId.trim().ifBlank { PinSecurity.generateMemberUid() },
            employeeId = normEmp,
            username = cleanUser.ifBlank { null },
            displayName = displayName.trim(),
            email = email.trim().ifBlank { null },
            mobile = mobile.trim().ifBlank { null },
            photoRef = photoRef,
            designation = designation.trim().ifBlank { null },
            department = department.trim().ifBlank { null },
            joiningDateEpochMs = initial.joiningDateEpochMs ?: System.currentTimeMillis(),
            role = selectedRole.name,
            permissions = finalPerms,
            accountStatus = selectedStatus.name,
            active = selectedStatus == StaffAccountStatus.ACTIVE,
            assignedShiftId = selectedShiftId,
            primaryVehicleId = primaryVehicleId,
            secondaryVehicleId = secondaryVehicleId,
            assignedModules = selectedModules.toList(),
            notes = notes.trim().ifBlank { null }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isNewUser) "Create ${selectedRole.label} User" else "Edit User: ${initial.displayName}",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it; validationError = null },
                    label = { Text("1. Full Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_name_input")
                )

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
                            Icon(Icons.Default.Refresh, contentDescription = "Generate unique Employee ID")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_employee_id_input")
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; validationError = null },
                    label = { Text("Username (optional, for password login)") },
                    placeholder = { Text("e.g. ahmed.sales") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_username_input")
                )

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
                            onClick = {
                                selectedRole = role
                                selectedPermissions.clear()
                                selectedPermissions.addAll(Permission.defaultsFor(role))
                                validationError = null
                            },
                            label = { Text(role.label) },
                            modifier = Modifier.testTag("editor_role_chip_${role.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = when (selectedRole) {
                        CompanyRole.COMPANY_OWNER -> "View-only company dashboards, reports, users & audit logs."
                        CompanyRole.COMPANY_ADMIN -> "Full access: manage users, passwords/PINs, settings & audit history."
                        CompanyRole.SUPERVISOR -> "View-only operational access; cannot manage users or others' credentials."
                        CompanyRole.STAFF -> "Assigned operational modules only; cannot access Admin settings."
                        else -> "Operational role permissions."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = department,
                    onValueChange = { department = it; validationError = null },
                    label = { Text("Department (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("staff_department_input")
                )

                Text("Account Status", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        StaffAccountStatus.ACTIVE,
                        StaffAccountStatus.INACTIVE,
                        StaffAccountStatus.SUSPENDED
                    ).forEach { st ->
                        FilterChip(
                            selected = selectedStatus == st,
                            onClick = { selectedStatus = st; validationError = null },
                            label = { Text(st.label) }
                        )
                    }
                }

                // Individual PIN
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) newPin = it; validationError = null },
                    label = {
                        Text(
                            if (initial.pinHash.isNullOrBlank()) "4. Individual PIN (4–8 digits)"
                            else "4. Reset PIN (leave blank to keep existing)"
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { secretVisible = !secretVisible }) {
                            Icon(
                                if (secretVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (secretVisible) "Hide credentials" else "Show credentials"
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("staff_pin_set_input")
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) confirmPin = it; validationError = null },
                    label = { Text("Confirm Individual PIN") },
                    singleLine = true,
                    visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().testTag("staff_pin_confirm_input")
                )

                // Individual Password
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { if (it.length <= PinSecurity.MAX_PASSWORD_LENGTH) newPassword = it; validationError = null },
                    label = {
                        Text(
                            if (initial.passwordHash.isNullOrBlank()) "5. Individual Password (6+ chars)"
                            else "5. Reset Password (leave blank to keep existing)"
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("staff_password_set_input")
                )
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { if (it.length <= PinSecurity.MAX_PASSWORD_LENGTH) confirmPassword = it; validationError = null },
                    label = { Text("Confirm Individual Password") },
                    singleLine = true,
                    visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("staff_password_confirm_input")
                )

                Text("Assigned Permissions", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Permission.entries.forEach { perm ->
                        val enabled = perm.name in selectedPermissions
                        FilterChip(
                            selected = enabled,
                            onClick = {
                                if (enabled) selectedPermissions.remove(perm.name) else selectedPermissions.add(perm.name)
                            },
                            label = { Text(perm.label) }
                        )
                    }
                }

                TextButton(
                    onClick = { showAdvanced = !showAdvanced },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(if (showAdvanced) "Hide Contact, Security Flags & Modules" else "Show Contact, Security Flags & Modules")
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
                    OutlinedTextField(
                        value = designation,
                        onValueChange = { designation = it },
                        label = { Text("Designation") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = forcePasswordChange, onCheckedChange = { forcePasswordChange = it })
                        Text("Require Password change on next login", style = MaterialTheme.typography.bodySmall)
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
                    if (buildValidatedMember() != null) {
                        showConfirmSavePrompt = true
                    }
                }
            ) { Text(if (isNewUser) "Save New User" else "Save Changes") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showConfirmSavePrompt) {
        val validated = buildValidatedMember()
        if (validated != null) {
            AlertDialog(
                onDismissRequest = { showConfirmSavePrompt = false },
                title = { Text(if (isNewUser) "Confirm New User" else "Confirm User Update", fontWeight = FontWeight.Bold) },
                text = {
                    val credChanges = listOfNotNull(
                        if (newPin.isNotBlank()) "Individual PIN" else null,
                        if (newPassword.isNotBlank()) "Individual Password" else null
                    ).joinToString(" & ")
                    Text(
                        "${if (isNewUser) "Create" else "Update"} ${validated.displayName} (${validated.employeeId}, ${selectedRole.label}, ${selectedStatus.label})" +
                            if (credChanges.isNotBlank()) " with hashed $credChanges?" else "?"
                    )
                },
                confirmButton = {
                    Button(
                        modifier = Modifier.testTag("staff_confirm_save_button"),
                        onClick = {
                            showConfirmSavePrompt = false
                            onSave(
                                validated,
                                newPin.ifBlank { null },
                                forcePinChange,
                                newPassword.ifBlank { null },
                                forcePasswordChange
                            )
                        }
                    ) { Text("Confirm & Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showConfirmSavePrompt = false }) { Text("Back") }
                }
            )
        }
    }
}

@Composable
fun AdminPasswordSetResetDialog(
    member: CompanyMemberDoc,
    onDismiss: () -> Unit,
    onSavePassword: (newPassword: String, forceChangeOnNext: Boolean) -> Unit
) {
    val pwdStatus = PinSecurity.getPasswordStatus(member)
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var forceChange by remember { mutableStateOf(pwdStatus != PasswordStatus.NO_PASSWORD) }
    var confirmChecked by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (pwdStatus == PasswordStatus.NO_PASSWORD) "Set Employee Password" else "Reset Employee Password",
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
                            "${member.employeeId ?: "No Employee ID"} • ${CompanyRole.fromRaw(member.role).label} • ${pwdStatus.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { if (it.length <= PinSecurity.MAX_PASSWORD_LENGTH) newPassword = it; errorMsg = null },
                    label = { Text("New Password (6–64 chars) *") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "Hide password" else "Show password"
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("admin_password_new_input")
                )
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { if (it.length <= PinSecurity.MAX_PASSWORD_LENGTH) confirmPassword = it; errorMsg = null },
                    label = { Text("Confirm Password *") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("admin_password_confirm_input")
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = forceChange, onCheckedChange = { forceChange = it })
                    Text("Require password change on next login", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = confirmChecked,
                        onCheckedChange = { confirmChecked = it; errorMsg = null },
                        modifier = Modifier.testTag("admin_password_confirm_checkbox")
                    )
                    Text("Confirm replacing credential (existing password cannot be recovered)", style = MaterialTheme.typography.bodySmall)
                }
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("admin_password_save_button"),
                onClick = {
                    val err = PinSecurity.validateNewPasswordWithConfirmation(newPassword, confirmPassword)
                    if (err != null) {
                        errorMsg = err
                        return@Button
                    }
                    if (!confirmChecked) {
                        errorMsg = "Please confirm replacing the employee's password before saving."
                        return@Button
                    }
                    onSavePassword(newPassword, forceChange)
                }
            ) {
                Text(if (pwdStatus == PasswordStatus.NO_PASSWORD) "Set Password" else "Reset Password")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ForcePasswordChangeDialog(
    member: CompanyMemberDoc,
    isForced: Boolean,
    onDismiss: () -> Unit,
    onChangePassword: (currentPassword: String?, newPassword: String) -> Unit
) {
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPasswords by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isForced) onDismiss() },
        title = {
            Text(
                if (isForced) "Password Change Required" else "Change My Password",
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
                        "Your Company Admin requires you to set a new personal password before continuing."
                    } else {
                        "Update your personal login password. Passwords are stored using one-way PBKDF2 hashing."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!member.passwordHash.isNullOrBlank()) {
                    OutlinedTextField(
                        value = currentPassword,
                        onValueChange = { currentPassword = it; errorMsg = null },
                        label = { Text("Current Password *") },
                        singleLine = true,
                        visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPasswords = !showPasswords }) {
                                Icon(
                                    if (showPasswords) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPasswords) "Hide password" else "Show password"
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().testTag("force_password_current_input")
                    )
                }
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { if (it.length <= PinSecurity.MAX_PASSWORD_LENGTH) newPassword = it; errorMsg = null },
                    label = { Text("New Password (6–64 chars) *") },
                    singleLine = true,
                    visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("force_password_new_input")
                )
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { if (it.length <= PinSecurity.MAX_PASSWORD_LENGTH) confirmPassword = it; errorMsg = null },
                    label = { Text("Confirm New Password *") },
                    singleLine = true,
                    visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("force_password_confirm_input")
                )
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("force_password_save_button"),
                onClick = {
                    if (!member.passwordHash.isNullOrBlank() && currentPassword.isEmpty()) {
                        errorMsg = "Current password is required."
                        return@Button
                    }
                    val pwdErr = PinSecurity.validateNewPasswordWithConfirmation(newPassword, confirmPassword)
                    if (pwdErr != null) {
                        errorMsg = pwdErr
                        return@Button
                    }
                    onChangePassword(currentPassword.ifEmpty { null }, newPassword)
                    if (!isForced) onDismiss()
                }
            ) {
                Text("Update Password")
            }
        },
        dismissButton = if (!isForced) {
            { TextButton(onClick = onDismiss) { Text("Cancel") } }
        } else null
    )
}

@Composable
fun UserDetailViewDialog(
    member: CompanyMemberDoc,
    onDismiss: () -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val pinStatus = PinSecurity.getPinStatus(member, nowMs)
    val pwdStatus = PinSecurity.getPasswordStatus(member, nowMs)
    val accountStatus = StaffAccountStatus.fromRaw(member.accountStatus)
    val role = CompanyRole.fromRaw(member.role)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("User Profile & Security", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("user_detail_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(member.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Employee ID: ${member.employeeId ?: "Unassigned"}", style = MaterialTheme.typography.bodySmall)
                member.username?.takeIf { it.isNotBlank() }?.let {
                    Text("Username: $it", style = MaterialTheme.typography.bodySmall)
                }
                Text("Role: ${role.label}", style = MaterialTheme.typography.bodySmall)
                member.department?.takeIf { it.isNotBlank() }?.let {
                    Text("Department: $it", style = MaterialTheme.typography.bodySmall)
                }
                member.email?.takeIf { it.isNotBlank() }?.let {
                    Text("Work Email: $it", style = MaterialTheme.typography.bodySmall)
                }
                member.mobile?.takeIf { it.isNotBlank() }?.let {
                    Text("Mobile: $it", style = MaterialTheme.typography.bodySmall)
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(pinStatus.label, if (pinStatus == PinStatus.PIN_SET) stockoraSuccessBg() else stockoraWarningBg(), if (pinStatus == PinStatus.PIN_SET) stockoraSuccessColor() else stockoraWarningColor())
                    StatusPill(pwdStatus.label, if (pwdStatus == PasswordStatus.PASSWORD_SET) stockoraSuccessBg() else stockoraWarningBg(), if (pwdStatus == PasswordStatus.PASSWORD_SET) stockoraSuccessColor() else stockoraWarningColor())
                    StatusPill(accountStatus.label, if (member.isCurrentlyActive()) stockoraSuccessBg() else stockoraDangerBg(), if (member.isCurrentlyActive()) stockoraSuccessColor() else stockoraDangerColor())
                }
                val perms = member.permissions.ifEmpty { Permission.defaultsFor(role) }
                Text("Permissions: ${perms.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                if (member.assignedModules.isNotEmpty()) {
                    Text("Assigned Modules: ${member.assignedModules.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                }
                member.lastLoginEpochMs?.let { ts ->
                    Text(
                        "Last Sign-In: ${DateFormat.format("yyyy-MM-dd HH:mm", Date(ts))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Note: Passwords and PINs are stored exclusively as salted PBKDF2 hashes and are never displayed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun DeleteUserConfirmDialog(
    member: CompanyMemberDoc,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val roleLabel = CompanyRole.fromRaw(member.role).label
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = stockoraDangerColor())
                Text("Delete User Account?", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("delete_user_confirm_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Employee: ${member.displayName} (${member.employeeId ?: member.userId})",
                    fontWeight = FontWeight.Bold
                )
                Text("Assigned Role: $roleLabel", style = MaterialTheme.typography.bodyMedium)
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = stockoraDangerBg(),
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.4f))
                ) {
                    Text(
                        "Warning: Account access will be immediately revoked and all active sessions terminated. Historical stock movements, sales, customer records, and audit logs will remain safely preserved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = stockoraDangerColor(),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.buttonColors(containerColor = stockoraDangerColor(), contentColor = Color.White),
                modifier = Modifier.testTag("confirm_delete_user_button")
            ) {
                Text("Revoke & Delete User")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
