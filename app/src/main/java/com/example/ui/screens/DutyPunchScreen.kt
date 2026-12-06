package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.hardware.GpsCaptureResult
import com.example.core.hardware.LocationHelper
import com.example.core.media.SavedSelfieResult
import com.example.core.media.SelfieStorageManager
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.logic.PinSecurity
import com.example.domain.model.*
import com.example.ui.components.SelfieCaptureOverlay
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import kotlinx.coroutines.launch

@Composable
fun DutyPunchScreen(
    snapshot: WorkspaceSnapshot,
    currentUserId: String,
    currentUserDisplayName: String,
    onBack: () -> Unit,
    onSubmitPunch: (AttendancePunchDoc) -> Unit,
    onOpenAttendanceDashboard: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val myMember = snapshot.activeMember
    val myShift = snapshot.shiftConfigs.firstOrNull { it.id == myMember?.assignedShiftId }
        ?: snapshot.shiftConfigs.firstOrNull()
    val policy = snapshot.attendancePolicy

    var pinInput by remember { mutableStateOf("") }
    var pinVerified by remember { mutableStateOf(false) }
    var capturedGps by remember { mutableStateOf<GpsCaptureResult?>(null) }
    var gpsError by remember { mutableStateOf<String?>(null) }
    var isLocating by remember { mutableStateOf(false) }
    var overrideReason by remember { mutableStateOf("") }
    var savedSelfie by remember { mutableStateOf<SavedSelfieResult?>(null) }
    var showSelfieOverlay by remember { mutableStateOf(false) }

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }

    fun triggerGpsCapture() {
        scope.launch {
            isLocating = true
            gpsError = null
            val res = LocationHelper.captureCurrentLocation(context)
            capturedGps = res
            if (res.latitude == null || res.longitude == null) {
                gpsError = res.statusNote
            }
            isLocating = false
        }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        if (granted) triggerGpsCapture()
    }

    if (showSelfieOverlay) {
        SelfieCaptureOverlay(
            onSelfieConfirmed = { bytes ->
                val tempPunchId = "punch_${currentUserId}_${System.currentTimeMillis()}"
                SelfieStorageManager.savePrivateSelfieJpeg(context, company.id, tempPunchId, bytes)
                    .onSuccess {
                        savedSelfie = it
                        showSelfieOverlay = false
                    }
                    .onFailure { onShowMessage(it.localizedMessage ?: "Failed to save selfie.") }
            },
            onCancel = { showSelfieOverlay = false }
        )
        return
    }

    val nowMs = remember { System.currentTimeMillis() }
    val todayYmd = AttendanceCalculator.formatDubaiDateYmd(nowMs)
    val ownPunches = remember(snapshot.attendancePunches, currentUserId) {
        snapshot.attendancePunches.filter { it.staffUid == currentUserId }
    }
    val todayPunches = remember(ownPunches, todayYmd) {
        ownPunches.filter { it.localDateYmd == todayYmd }
    }
    val geofenceEval = remember(capturedGps, policy) {
        AttendanceCalculator.evaluateGeofence(capturedGps?.latitude, capturedGps?.longitude, policy)
    }
    val isHolidayOrOff = remember(nowMs, myShift, policy) {
        AttendanceCalculator.isWeeklyOffOrHoliday(nowMs, myShift, policy)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Staff Duty Punch", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (snapshot.canViewAllStaffSelfies) {
                        TextButton(onClick = onOpenAttendanceDashboard) {
                            Text("Dashboard")
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Dubai Date: $todayYmd • ${AttendanceCalculator.formatDubaiTimeHm(nowMs)}", fontWeight = FontWeight.Bold)
                            if (isHolidayOrOff) {
                                StatusPill("Weekly Off / Holiday", stockoraWarningBg(), stockoraWarningColor())
                            }
                        }
                        Text(
                            "Staff: $currentUserDisplayName (${snapshot.activeRole.label}) • Shift: ${myShift?.name ?: "Standard"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (snapshot.isViewOnlyOwner) {
                item {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraLavenderChipBg(), border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "Company Owner accounts operate in Monitoring Mode and do not submit staff duty punches.",
                            color = stockoraLavenderTextColor(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            } else {
                // Step 1: PIN Verification
                item {
                    Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("1. Attendance PIN Verification", fontWeight = FontWeight.Bold)
                            if (myMember?.pinHash.isNullOrBlank()) {
                                Text(
                                    "Your Attendance PIN has not been set yet. Ask your Company Admin to configure your PIN in Workspace Security.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = stockoraDangerColor()
                                )
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = pinInput,
                                        onValueChange = { pinInput = it.filter { ch -> ch.isDigit() }.take(8) },
                                        label = { Text("Enter 4–8 Digit PIN") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f).testTag("duty_pin_input")
                                    )
                                    Button(
                                        onClick = {
                                            val ok = PinSecurity.verifyPin(pinInput, myMember.pinHash, myMember.pinSalt)
                                            pinVerified = ok
                                            if (!ok) onShowMessage("Incorrect Attendance PIN.")
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize().testTag("verify_pin_button")
                                    ) {
                                        Text(if (pinVerified) "Verified ✓" else "Verify")
                                    }
                                }
                            }
                        }
                    }
                }

                // Step 2: Live GPS Capture & Geofence Evaluation
                item {
                    Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("2. Live GPS & Geofence Verification", fontWeight = FontWeight.Bold)
                            Button(
                                enabled = !isLocating,
                                onClick = {
                                    if (!hasLocationPermission) {
                                        locationLauncher.launch(
                                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                                        )
                                    } else {
                                        triggerGpsCapture()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("capture_gps_button")
                            ) {
                                Icon(Icons.Default.MyLocation, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (isLocating) "Acquiring GPS..." else if (capturedGps == null) "Capture Live GPS" else "Refresh GPS")
                            }
                            capturedGps?.let { gps ->
                                if (gps.latitude != null && gps.longitude != null) {
                                    Text(
                                        "Lat: ${"%.5f".format(gps.latitude)}, Lon: ${"%.5f".format(gps.longitude)} (±${gps.accuracyMeters?.toInt() ?: 0}m)",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            gpsError?.let {
                                Text("GPS Note: $it", style = MaterialTheme.typography.bodySmall, color = stockoraDangerColor())
                            }
                            StatusPill(
                                text = "${geofenceEval.status.label}${geofenceEval.distanceMeters?.let { " (${it.toInt()}m)" } ?: ""}",
                                containerColor = if (geofenceEval.status == GpsVerificationStatus.VERIFIED) stockoraSuccessBg() else stockoraWarningBg(),
                                contentColor = if (geofenceEval.status == GpsVerificationStatus.VERIFIED) stockoraSuccessColor() else stockoraWarningColor()
                            )
                            if (geofenceEval.status != GpsVerificationStatus.VERIFIED) {
                                OutlinedTextField(
                                    value = overrideReason,
                                    onValueChange = { overrideReason = it },
                                    label = { Text("Mandatory Exception Reason (Field visit / GPS lost) *") },
                                    modifier = Modifier.fillMaxWidth().testTag("gps_exception_reason_input")
                                )
                            }
                        }
                    }
                }

                // Step 3: Live Front-Camera Selfie
                item {
                    Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("3. Live Duty Selfie Capture", fontWeight = FontWeight.Bold)
                            Button(
                                onClick = { showSelfieOverlay = true },
                                modifier = Modifier.fillMaxWidth().testTag("open_selfie_capture_button")
                            ) {
                                Icon(Icons.Default.CameraFront, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (savedSelfie == null) "Take Live Selfie" else "Retake Selfie ✓")
                            }
                            savedSelfie?.let { selfie ->
                                Text(
                                    "Private Selfie Stored ✓ (${selfie.relativeRef}, SHA-256 ${selfie.sha256Hex.take(10)}...)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = stockoraSuccessColor()
                                )
                            }
                        }
                    }
                }

                // Step 4: Duty Punch Buttons
                item {
                    Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("4. Submit Attendance Punch", fontWeight = FontWeight.Bold)
                            val gpsReasonOk = geofenceEval.status == GpsVerificationStatus.VERIFIED ||
                                ((policy?.allowGpsExceptionWithReason != false) && overrideReason.trim().length >= 3)
                            val ready = pinVerified && savedSelfie != null && gpsReasonOk

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PunchType.entries.forEach { pType ->
                                    val seqCheck = AttendanceCalculator.validatePunchTransition(todayPunches, pType)
                                    Button(
                                        enabled = ready && seqCheck.isSuccess,
                                        onClick = {
                                            val captureTs = System.currentTimeMillis()
                                            val openIn = todayPunches.lastOrNull { it.punchType == PunchType.DUTY_IN.name }
                                            val metrics = if (pType == PunchType.DUTY_OUT && openIn != null) {
                                                AttendanceCalculator.calculateShiftMetrics(
                                                    dutyInEpochMs = openIn.deviceCapturedEpochMs,
                                                    dutyOutEpochMs = captureTs,
                                                    breakMinutes = myShift?.breakDurationMinutes ?: 0,
                                                    shift = myShift
                                                )
                                            } else null
                                            onSubmitPunch(
                                                AttendancePunchDoc(
                                                    companyId = company.id,
                                                    staffUid = currentUserId,
                                                    staffName = currentUserDisplayName,
                                                    staffRole = snapshot.activeRole.name,
                                                    shiftId = myShift?.id,
                                                    shiftName = myShift?.name,
                                                    punchType = pType.name,
                                                    localDateYmd = AttendanceCalculator.formatDubaiDateYmd(captureTs),
                                                    deviceCapturedEpochMs = captureTs,
                                                    latitude = capturedGps?.latitude,
                                                    longitude = capturedGps?.longitude,
                                                    accuracyMeters = capturedGps?.accuracyMeters,
                                                    gpsStatus = geofenceEval.status.name,
                                                    gpsDistanceMeters = geofenceEval.distanceMeters,
                                                    geofenceOverrideReason = overrideReason.trim().takeIf { geofenceEval.status != GpsVerificationStatus.VERIFIED },
                                                    selfieLocalRef = savedSelfie?.relativeRef,
                                                    selfieSha256 = savedSelfie?.sha256Hex,
                                                    lateMinutes = metrics?.lateMinutes ?: 0,
                                                    earlyLeaveMinutes = metrics?.earlyLeaveMinutes ?: 0,
                                                    breakMinutes = metrics?.breakMinutes ?: 0,
                                                    dutyMinutes = metrics?.dutyMinutes ?: 0,
                                                    overtimeMinutes = metrics?.overtimeMinutes ?: 0
                                                )
                                            )
                                            savedSelfie = null
                                            overrideReason = ""
                                        },
                                        modifier = Modifier.weight(1f).testTag("punch_btn_${pType.name.lowercase()}"),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                                    ) {
                                        Text(pType.label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                            if (!ready) {
                                Text(
                                    "Complete PIN verification, Live GPS (or exception reason), and Live Selfie to unlock valid Duty buttons.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (snapshot.offlineAttendancePunches.isNotEmpty()) {
                item {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraWarningBg(), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "${snapshot.offlineAttendancePunches.size} offline punch(es) queued as PENDING_VERIFICATION.",
                            color = stockoraWarningColor(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            item {
                Text("My Attendance History (${ownPunches.size})", fontWeight = FontWeight.Bold)
            }
            items(ownPunches.take(20), key = { it.id }) { p ->
                ListItem(
                    headlineContent = { Text("${PunchType.fromRaw(p.punchType).label} • ${p.localDateYmd} ${AttendanceCalculator.formatDubaiTimeHm(p.deviceCapturedEpochMs)}") },
                    supportingContent = { Text("GPS: ${p.gpsStatus} • Status: ${p.verificationStatus}${p.overtimeMinutes.takeIf { it > 0 }?.let { " • OT ${it}m" } ?: ""}") },
                    leadingContent = { Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = stockoraLavenderTextColor()) }
                )
            }
        }
    }
}
