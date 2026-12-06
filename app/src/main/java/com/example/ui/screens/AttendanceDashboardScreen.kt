package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.export.ReportExporter
import com.example.core.export.ReportTable
import com.example.core.hardware.LocationHelper
import com.example.core.media.SelfieStorageManager
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.model.*
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import kotlinx.coroutines.launch

@Composable
fun AttendanceDashboardScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveShift: (ShiftConfigDoc) -> Unit,
    onSavePolicy: (AttendancePolicyDoc) -> Unit,
    onCorrectPunch: (AttendancePunchDoc, Long, PunchType, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) } // 0=Overview, 1=Logs&Selfies, 2=Shifts, 3=Policy
    var selectedDateYmd by remember { mutableStateOf(AttendanceCalculator.formatDubaiDateYmd(System.currentTimeMillis())) }
    var selfiePreviewPunch by remember { mutableStateOf<AttendancePunchDoc?>(null) }
    var correctingPunch by remember { mutableStateOf<AttendancePunchDoc?>(null) }
    var editingShift by remember { mutableStateOf<ShiftConfigDoc?>(null) }

    val todayPunches = remember(snapshot.attendancePunches, selectedDateYmd) {
        snapshot.attendancePunches.filter { it.localDateYmd == selectedDateYmd }
    }
    val activeMembers = remember(snapshot.members) { snapshot.members.filter { it.active } }
    val presentStaffUids = remember(todayPunches) { todayPunches.filter { it.punchType == PunchType.DUTY_IN.name }.map { it.staffUid }.toSet() }
    val lateCount = remember(todayPunches) { todayPunches.count { it.lateMinutes > 0 } }
    val overtimeTotalMin = remember(todayPunches) { todayPunches.sumOf { it.overtimeMinutes } }
    val workingCount = remember(todayPunches) {
        todayPunches.groupBy { it.staffUid }.count { (_, list) ->
            list.count { it.punchType == PunchType.DUTY_IN.name } > list.count { it.punchType == PunchType.DUTY_OUT.name }
        }
    }
    val onBreakCount = remember(todayPunches) {
        todayPunches.groupBy { it.staffUid }.count { (_, list) ->
            list.count { it.punchType == PunchType.BREAK_START.name } > list.count { it.punchType == PunchType.BREAK_END.name }
        }
    }
    val completedCount = remember(todayPunches) { todayPunches.count { it.punchType == PunchType.DUTY_OUT.name } }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Attendance Command Center", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val table = ReportTable(
                                title = "Attendance Report ($selectedDateYmd)",
                                subtitle = "${company.name} • Asia/Dubai",
                                headers = listOf("Staff", "Punch", "Time", "GPS", "Late(m)", "OT(m)"),
                                rows = todayPunches.map { p ->
                                    listOf(
                                        p.staffName,
                                        p.punchType,
                                        AttendanceCalculator.formatDubaiTimeHm(p.deviceCapturedEpochMs),
                                        p.gpsStatus,
                                        p.lateMinutes.toString(),
                                        p.overtimeMinutes.toString()
                                    )
                                },
                                summaryItems = listOf("Present" to "${presentStaffUids.size}", "Late" to "$lateCount", "OT Min" to "$overtimeTotalMin")
                            )
                            ReportExporter.exportBrandedPdf(context, company, table)
                                .onSuccess { ReportExporter.shareFile(context, it, "application/pdf", "Attendance Report") }
                                .onFailure { onShowMessage(it.localizedMessage ?: "Export failed") }
                        }
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = "Export attendance PDF")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("KPIs") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Logs (${todayPunches.size})") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Shifts") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Policy") })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                when (tab) {
                    0 -> {
                        item {
                            OutlinedTextField(
                                value = selectedDateYmd,
                                onValueChange = { selectedDateYmd = it },
                                label = { Text("Filter Date (YYYY-MM-DD, Asia/Dubai)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiMetricCard("Present", "${presentStaffUids.size}", "Out of ${activeMembers.size} active", Icons.Default.HowToReg, LemonYellow, Modifier.weight(1f))
                                KpiMetricCard("Absent", "${(activeMembers.size - presentStaffUids.size).coerceAtLeast(0)}", "Date: $selectedDateYmd", Icons.Default.PersonOff, stockoraDangerColor(), Modifier.weight(1f))
                            }
                        }
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiMetricCard("Working / Break", "$workingCount / $onBreakCount", "Completed: $completedCount", Icons.Default.WorkHistory, ElectricLavender, Modifier.weight(1f))
                                KpiMetricCard("Late / Overtime", "$lateCount / ${overtimeTotalMin}m", "Dubai shift rules", Icons.Default.Schedule, stockoraWarningColor(), Modifier.weight(1f))
                            }
                        }
                        item {
                            Text("Monthly Attendance Summary (Current Month)", fontWeight = FontWeight.Bold)
                        }
                        val monthPrefix = selectedDateYmd.take(7)
                        val monthByStaff = snapshot.attendancePunches.filter { it.localDateYmd.startsWith(monthPrefix) }.groupBy { it.staffName }
                        items(monthByStaff.entries.toList(), key = { it.key }) { (staff, punches) ->
                            val daysPresent = punches.filter { it.punchType == PunchType.DUTY_IN.name }.map { it.localDateYmd }.distinct().size
                            val totalOt = punches.sumOf { it.overtimeMinutes }
                            ListItem(
                                headlineContent = { Text(staff, fontWeight = FontWeight.SemiBold) },
                                supportingContent = { Text("Days Present ($monthPrefix): $daysPresent • Punches: ${punches.size} • OT: ${totalOt}m") }
                            )
                        }
                    }

                    1 -> {
                        items(todayPunches, key = { it.id }) { punch ->
                            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${punch.staffName} • ${PunchType.fromRaw(punch.punchType).label}", fontWeight = FontWeight.Bold)
                                        StatusPill(
                                            punch.gpsStatus,
                                            if (punch.gpsStatus == GpsVerificationStatus.VERIFIED.name) stockoraSuccessBg() else stockoraWarningBg(),
                                            if (punch.gpsStatus == GpsVerificationStatus.VERIFIED.name) stockoraSuccessColor() else stockoraWarningColor()
                                        )
                                    }
                                    Text(
                                        "${punch.localDateYmd} ${AttendanceCalculator.formatDubaiTimeHm(punch.deviceCapturedEpochMs)} • Shift: ${punch.shiftName ?: "-"}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    punch.geofenceOverrideReason?.let { Text("GPS Exception: $it", style = MaterialTheme.typography.bodySmall, color = stockoraWarningColor()) }
                                    punch.correctionReason?.let { Text("Admin Correction (${punch.correctedByName}): $it", style = MaterialTheme.typography.bodySmall, color = stockoraLavenderTextColor()) }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (!punch.selfieLocalRef.isNullOrBlank() && snapshot.canViewAllStaffSelfies) {
                                            OutlinedButton(onClick = { selfiePreviewPunch = punch }, modifier = Modifier.weight(1f)) {
                                                Text("View Selfie")
                                            }
                                        }
                                        if (snapshot.canManageAttendanceAndShifts) {
                                            OutlinedButton(onClick = { correctingPunch = punch }, modifier = Modifier.weight(1f)) {
                                                Text("Correct Punch")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        if (snapshot.canManageAttendanceAndShifts) {
                            item {
                                Button(
                                    onClick = { editingShift = ShiftConfigDoc(companyId = company.id, name = "Custom Shift") },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add Shift Configuration")
                                }
                            }
                        }
                        items(snapshot.shiftConfigs, key = { it.id }) { shift ->
                            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${shift.name} (${shift.shiftType})", fontWeight = FontWeight.Bold)
                                        Text(
                                            "Start ${shift.startMinuteOfDay / 60}:${"%02d".format(shift.startMinuteOfDay % 60)} - End ${shift.endMinuteOfDay / 60}:${"%02d".format(shift.endMinuteOfDay % 60)}${if (shift.crossesMidnight) " (Overnight)" else ""}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text("Grace ${shift.graceMinutes}m • Break ${shift.breakDurationMinutes}m • OT>${shift.overtimeThresholdMinutes}m", style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (snapshot.canManageAttendanceAndShifts) {
                                        IconButton(onClick = { editingShift = shift }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit shift")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    3 -> {
                        item {
                            val currentPolicy = snapshot.attendancePolicy ?: AttendancePolicyDoc(companyId = company.id)
                            var geoEnabled by remember(currentPolicy) { mutableStateOf(currentPolicy.geofenceEnabled) }
                            var siteName by remember(currentPolicy) { mutableStateOf(currentPolicy.siteName) }
                            var latStr by remember(currentPolicy) { mutableStateOf(currentPolicy.latitude.toString()) }
                            var lonStr by remember(currentPolicy) { mutableStateOf(currentPolicy.longitude.toString()) }
                            var radStr by remember(currentPolicy) { mutableStateOf(currentPolicy.radiusMeters.toString()) }
                            var retentionStr by remember(currentPolicy) { mutableStateOf(currentPolicy.selfieRetentionDays.toString()) }
                            var holidaysStr by remember(currentPolicy) { mutableStateOf(currentPolicy.holidayDatesYmd.joinToString(", ")) }

                            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Geofence & Privacy Retention Policy", fontWeight = FontWeight.Bold)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Switch(checked = geoEnabled, onCheckedChange = { if (snapshot.canManageAttendanceAndShifts) geoEnabled = it })
                                        Spacer(Modifier.width(8.dp))
                                        Text("Enforce Workplace Geofence")
                                    }
                                    OutlinedTextField(value = siteName, onValueChange = { siteName = it }, label = { Text("Site Name") }, enabled = snapshot.canManageAttendanceAndShifts)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(value = latStr, onValueChange = { latStr = it }, label = { Text("Latitude") }, modifier = Modifier.weight(1f), enabled = snapshot.canManageAttendanceAndShifts)
                                        OutlinedTextField(value = lonStr, onValueChange = { lonStr = it }, label = { Text("Longitude") }, modifier = Modifier.weight(1f), enabled = snapshot.canManageAttendanceAndShifts)
                                    }
                                    if (snapshot.canManageAttendanceAndShifts) {
                                        OutlinedButton(onClick = {
                                            scope.launch {
                                                val gps = LocationHelper.captureCurrentLocation(context)
                                                if (gps.latitude != null && gps.longitude != null) {
                                                    latStr = gps.latitude.toString()
                                                    lonStr = gps.longitude.toString()
                                                } else {
                                                    onShowMessage(gps.statusNote)
                                                }
                                            }
                                        }) { Text("Use Current Device Coordinates") }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(value = radStr, onValueChange = { radStr = it }, label = { Text("Radius (m)") }, modifier = Modifier.weight(1f), enabled = snapshot.canManageAttendanceAndShifts)
                                        OutlinedTextField(value = retentionStr, onValueChange = { retentionStr = it }, label = { Text("Selfie Retention (days)") }, modifier = Modifier.weight(1f), enabled = snapshot.canManageAttendanceAndShifts)
                                    }
                                    OutlinedTextField(value = holidaysStr, onValueChange = { holidaysStr = it }, label = { Text("Holidays (YYYY-MM-DD, comma separated)") }, enabled = snapshot.canManageAttendanceAndShifts)
                                    if (snapshot.canManageAttendanceAndShifts) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = {
                                                    val hols = holidaysStr.split(",").map { it.trim() }.filter { it.length == 10 }
                                                    onSavePolicy(
                                                        currentPolicy.copy(
                                                            geofenceEnabled = geoEnabled,
                                                            siteName = siteName.ifBlank { "Main Workplace" },
                                                            latitude = latStr.toDoubleOrNull() ?: currentPolicy.latitude,
                                                            longitude = lonStr.toDoubleOrNull() ?: currentPolicy.longitude,
                                                            radiusMeters = (radStr.toDoubleOrNull() ?: 250.0).coerceIn(25.0, 25000.0),
                                                            selfieRetentionDays = (retentionStr.toIntOrNull() ?: 30).coerceIn(7, 365),
                                                            holidayDatesYmd = hols
                                                        )
                                                    )
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) { Text("Save Policy") }
                                            OutlinedButton(
                                                onClick = {
                                                    val deleted = SelfieStorageManager.pruneExpiredSelfies(context, retentionStr.toIntOrNull() ?: 30)
                                                    onShowMessage("Pruned $deleted expired selfie file(s) from private storage.")
                                                }
                                            ) { Text("Prune Selfies") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selfiePreviewPunch?.let { punch ->
        val file = SelfieStorageManager.resolvePrivateSelfieFile(context, punch.selfieLocalRef)
        val bmp = remember(file) { file?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() } }
        AlertDialog(
            onDismissRequest = { selfiePreviewPunch = null },
            title = { Text("Duty Selfie: ${punch.staffName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (bmp != null) {
                        Image(bitmap = bmp, contentDescription = "Staff attendance verification selfie", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(260.dp))
                    } else {
                        Text("Selfie stored on staff capture device (${punch.selfieLocalRef ?: "none"}). SHA-256: ${punch.selfieSha256?.take(12) ?: "-"}")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selfiePreviewPunch = null }) { Text("Close") } }
        )
    }

    correctingPunch?.let { punch ->
        var reason by remember { mutableStateOf("") }
        var nextType by remember { mutableStateOf(PunchType.fromRaw(punch.punchType)) }
        var offsetMinutesStr by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { correctingPunch = null },
            title = { Text("Admin Correction: ${punch.staffName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Original timestamp preserved in audit log (${AttendanceCalculator.formatDubaiTimeHm(punch.originalPunchEpochMs ?: punch.deviceCapturedEpochMs)}).", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = offsetMinutesStr, onValueChange = { offsetMinutesStr = it }, label = { Text("Minute Adjustment (+/- min)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Audit Correction Reason *") })
                }
            },
            confirmButton = {
                Button(
                    enabled = reason.trim().length >= 3,
                    onClick = {
                        val deltaMs = (offsetMinutesStr.toLongOrNull() ?: 0L) * 60_000L
                        correctingPunch = null
                        onCorrectPunch(punch, punch.deviceCapturedEpochMs + deltaMs, nextType, reason.trim())
                    }
                ) { Text("Apply Correction") }
            },
            dismissButton = { TextButton(onClick = { correctingPunch = null }) { Text("Cancel") } }
        )
    }

    editingShift?.let { shift ->
        var name by remember { mutableStateOf(shift.name) }
        var shiftType by remember { mutableStateOf(ShiftType.fromRaw(shift.shiftType)) }
        var startHr by remember { mutableStateOf((shift.startMinuteOfDay / 60).toString()) }
        var endHr by remember { mutableStateOf((shift.endMinuteOfDay / 60).toString()) }
        var crossesMidnight by remember { mutableStateOf(shift.crossesMidnight) }
        var grace by remember { mutableStateOf(shift.graceMinutes.toString()) }
        var breakMin by remember { mutableStateOf(shift.breakDurationMinutes.toString()) }
        var otMin by remember { mutableStateOf(shift.overtimeThresholdMinutes.toString()) }
        AlertDialog(
            onDismissRequest = { editingShift = null },
            title = { Text("Shift Configuration") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Shift Name") })
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShiftType.entries.forEach { st ->
                            FilterChip(selected = shiftType == st, onClick = { shiftType = st }, label = { Text(st.name.take(4)) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = startHr, onValueChange = { startHr = it }, label = { Text("Start Hour (0-23)") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = endHr, onValueChange = { endHr = it }, label = { Text("End Hour (0-23)") }, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = crossesMidnight, onCheckedChange = { crossesMidnight = it })
                        Text("Overnight Shift (Crosses Midnight)")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = grace, onValueChange = { grace = it }, label = { Text("Grace (m)") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = breakMin, onValueChange = { breakMin = it }, label = { Text("Break (m)") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = otMin, onValueChange = { otMin = it }, label = { Text("OT > (m)") }, modifier = Modifier.weight(1f))
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val sH = (startHr.toIntOrNull() ?: 9).coerceIn(0, 23)
                        val eH = (endHr.toIntOrNull() ?: 18).coerceIn(0, 23)
                        editingShift = null
                        onSaveShift(
                            shift.copy(
                                name = name.trim(),
                                shiftType = shiftType.name,
                                startMinuteOfDay = sH * 60,
                                endMinuteOfDay = eH * 60,
                                crossesMidnight = crossesMidnight,
                                graceMinutes = (grace.toIntOrNull() ?: 15).coerceIn(0, 180),
                                breakDurationMinutes = (breakMin.toIntOrNull() ?: 60).coerceIn(0, 240),
                                overtimeThresholdMinutes = (otMin.toIntOrNull() ?: 480).coerceIn(60, 960)
                            )
                        )
                    }
                ) { Text("Save Shift") }
            },
            dismissButton = { TextButton(onClick = { editingShift = null }) { Text("Cancel") } }
        )
    }
}
