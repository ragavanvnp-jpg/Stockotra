package com.example.ui.screens

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.logic.VehicleTransferDirection
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Date

@Composable
fun VehiclesScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveVehicle: (VehicleDoc) -> Unit,
    onAssignDriver: (
        vehicle: VehicleDoc,
        staff: CompanyMemberDoc,
        role: String,
        shift: ShiftConfigDoc?,
        notes: String?,
        replaceExistingPrimary: Boolean
    ) -> Unit,
    onTransferStock: (
        direction: VehicleTransferDirection,
        product: ProductDoc,
        qty: Long,
        sourceVehicle: VehicleDoc?,
        targetVehicle: VehicleDoc?,
        warehouseId: String?,
        notes: String?
    ) -> Unit,
    onRecordMaintenance: (
        vehicle: VehicleDoc,
        maintenance: VehicleMaintenanceDoc,
        alsoCreateExpense: Boolean,
        account: FinanceAccountDoc?
    ) -> Unit,
    onOpenSmartTransfer: (() -> Unit)? = null
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val canManage = snapshot.canManageVehicles
    val canOperateStock = snapshot.hasPermission(Permission.CREATE) || snapshot.hasPermission(Permission.MANAGE_INVENTORY) || canManage

    var subTab by remember { mutableIntStateOf(0) } // 0=Fleet, 1=Assignments, 2=Vehicle Stock, 3=Maintenance
    var search by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<VehicleStatus?>(null) }

    var editingVehicle by remember { mutableStateOf<VehicleDoc?>(null) }
    var assigningVehicle by remember { mutableStateOf<VehicleDoc?>(null) }
    var showTransferDialog by remember { mutableStateOf(false) }
    var maintenanceTarget by remember { mutableStateOf<VehicleDoc?>(null) }

    val nowMs = System.currentTimeMillis()
    val expiryThreshold = nowMs + 30L * 24L * 60L * 60L * 1000L

    val filteredVehicles = remember(snapshot.vehicles, search, statusFilter) {
        snapshot.vehicles.filter { v ->
            val matchesQuery = search.isBlank() ||
                v.registrationNumber.contains(search, ignoreCase = true) ||
                v.name.contains(search, ignoreCase = true) ||
                v.vehicleCode.contains(search, ignoreCase = true) ||
                (v.primaryDriverName?.contains(search, ignoreCase = true) == true)
            val matchesStatus = statusFilter == null || VehicleStatus.fromRaw(v.status) == statusFilter
            matchesQuery && matchesStatus
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Fleet & Vehicle Stock", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("vehicles_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (canOperateStock && snapshot.vehicles.isNotEmpty() && snapshot.products.isNotEmpty()) {
                        IconButton(
                            onClick = { onOpenSmartTransfer?.invoke() ?: run { showTransferDialog = true } },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("vehicle_transfer_button")
                        ) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = "Transfer vehicle stock")
                        }
                    }
                    if (canManage) {
                        IconButton(
                            onClick = { editingVehicle = VehicleDoc(companyId = company.id) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_vehicle_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add vehicle")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = subTab) {
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Fleet (${snapshot.vehicles.size})") })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Drivers (${snapshot.vehicleAssignments.count { it.active }})") })
                Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Stock (${snapshot.vehicleStock.size})") })
                Tab(selected = subTab == 3, onClick = { subTab = 3 }, text = { Text("Service (${snapshot.vehicleMaintenance.size})") })
            }

            when (subTab) {
                0 -> {
                    val expiringCount = snapshot.countExpiringVehicles(nowMs)
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (snapshot.isViewOnlyOwner) {
                            item {
                                Surface(shape = MaterialTheme.shapes.small, color = stockoraInfoBg(), border = BorderStroke(1.dp, StatusInfo.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "Owner Monitoring Mode: View fleet availability, expiry alerts, driver assignments & vehicle stock.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = stockoraInfoColor(),
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }

                        if (expiringCount > 0) {
                            item {
                                Surface(shape = MaterialTheme.shapes.medium, color = stockoraWarningBg(), border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f))) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Warning, contentDescription = null, tint = stockoraWarningColor())
                                        Text(
                                            "$expiringCount vehicle(s) have insurance or registration expiring within 30 days.",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = stockoraWarningColor()
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                KpiMetricCard(
                                    title = "Active Fleet",
                                    value = "${snapshot.vehicles.count { it.active }}",
                                    subtitle = "${snapshot.vehicles.size} total registered",
                                    icon = Icons.Default.LocalShipping,
                                    accentColor = IndigoBlue,
                                    modifier = Modifier.weight(1f)
                                )
                                KpiMetricCard(
                                    title = "Loaded Units",
                                    value = "${snapshot.vehicleStock.sumOf { it.loadedQty }}",
                                    subtitle = "Empty returns: ${snapshot.vehicleStock.sumOf { it.emptyReturnQty }}",
                                    icon = Icons.Default.Inventory,
                                    accentColor = SkyCyan,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        item {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                label = { Text("Search plate #, vehicle name, driver") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("vehicle_search_input")
                            )
                        }

                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text("All") })
                                }
                                items(VehicleStatus.entries) { st ->
                                    FilterChip(selected = statusFilter == st, onClick = { statusFilter = st }, label = { Text(st.label) })
                                }
                            }
                        }

                        if (filteredVehicles.isEmpty()) {
                            item {
                                EmptyStateView(
                                    title = "No vehicles yet",
                                    hint = "Add delivery vans, trucks, pickups, or tankers with unique registration numbers.",
                                    actionLabel = if (canManage) "Add Vehicle" else null,
                                    onAction = if (canManage) { { editingVehicle = VehicleDoc(companyId = company.id) } } else null
                                )
                            }
                        } else {
                            items(filteredVehicles, key = { it.id }) { v ->
                                val st = VehicleStatus.fromRaw(v.status)
                                val insExpiring = v.insuranceExpiryEpochMs != null && v.insuranceExpiryEpochMs <= expiryThreshold
                                val regExpiring = v.registrationExpiryEpochMs != null && v.registrationExpiryEpochMs <= expiryThreshold
                                val vehUnits = snapshot.vehicleStock.filter { it.vehicleId == v.id }.sumOf { it.loadedQty }

                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                                    shadowElevation = 3.dp
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("${v.registrationNumber} • ${v.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                Text(
                                                    "${VehicleType.fromRaw(v.vehicleType).label} • ${v.brandModel ?: v.vehicleCode} • Odometer: ${v.odometerKm} km",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            StatusPill(
                                                text = if (!v.active) "Inactive" else st.label,
                                                containerColor = when {
                                                    !v.active || st == VehicleStatus.INACTIVE -> stockoraDangerBg()
                                                    st == VehicleStatus.UNDER_MAINTENANCE -> stockoraWarningBg()
                                                    else -> stockoraSuccessBg()
                                                },
                                                contentColor = when {
                                                    !v.active || st == VehicleStatus.INACTIVE -> stockoraDangerColor()
                                                    st == VehicleStatus.UNDER_MAINTENANCE -> stockoraWarningColor()
                                                    else -> stockoraSuccessColor()
                                                }
                                            )
                                        }

                                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            v.primaryDriverName?.let { AssistChip(onClick = {}, label = { Text("Driver: $it") }) }
                                            AssistChip(onClick = {}, label = { Text("Loaded Qty: $vehUnits") })
                                            if (insExpiring) StatusPill("Insurance Due <=30d", stockoraDangerBg(), stockoraDangerColor())
                                            if (regExpiring) StatusPill("Registration Due <=30d", stockoraDangerBg(), stockoraDangerColor())
                                        }

                                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (canManage) {
                                                OutlinedButton(onClick = { editingVehicle = v }) { Text("Edit") }
                                                OutlinedButton(onClick = { assigningVehicle = v }) { Text("Assign Driver") }
                                                if (v.active) {
                                                    TextButton(onClick = {
                                                        onSaveVehicle(v.copy(active = false, status = VehicleStatus.INACTIVE.name))
                                                    }) { Text("Deactivate", color = stockoraDangerColor()) }
                                                }
                                            }
                                            if (canManage || canOperateStock) {
                                                FilledTonalButton(onClick = { maintenanceTarget = v }) { Text("Log Service") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (canManage && snapshot.vehicles.isNotEmpty() && snapshot.members.isNotEmpty()) {
                            item {
                                Button(
                                    onClick = { assigningVehicle = snapshot.vehicles.first() },
                                    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                                ) {
                                    Text("New Driver / Helper Assignment")
                                }
                            }
                        }
                        if (snapshot.vehicleAssignments.isEmpty()) {
                            item {
                                EmptyStateView(
                                    title = "No assignment history",
                                    hint = "Assign primary drivers and helpers to vehicles with full shift history."
                                )
                            }
                        } else {
                            items(snapshot.vehicleAssignments, key = { it.id }) { a ->
                                val start = DateFormat.format("yyyy-MM-dd HH:mm", Date(a.startEpochMs)).toString()
                                val end = a.endEpochMs?.let { DateFormat.format("yyyy-MM-dd HH:mm", Date(it)).toString() }
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("${a.registrationNumber} -> ${a.staffName}", fontWeight = FontWeight.Bold)
                                            Text(
                                                "${a.assignmentRole}${a.shiftName?.let { " • Shift: $it" } ?: ""}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text(
                                                "Started $start${end?.let { " • Ended $it" } ?: ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        StatusPill(
                                            text = if (a.active) "Active" else "History",
                                            containerColor = if (a.active) stockoraSuccessBg() else MaterialTheme.colorScheme.surfaceVariant,
                                            contentColor = if (a.active) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (canOperateStock && snapshot.vehicles.isNotEmpty() && snapshot.products.isNotEmpty()) {
                            item {
                                Button(
                                    onClick = { onOpenSmartTransfer?.invoke() ?: run { showTransferDialog = true } },
                                    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.SwapHoriz, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Smart Transfer (Store / Warehouse / Van)")
                                }
                            }
                        }
                        if (snapshot.vehicleStock.isEmpty()) {
                            item {
                                EmptyStateView(
                                    title = "No vehicle stock loaded",
                                    hint = "Load products from store/warehouse to a vehicle to track van inventory and empty returns."
                                )
                            }
                        } else {
                            items(snapshot.vehicleStock, key = { it.id }) { bal ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${bal.registrationNumber} • ${bal.productName}", fontWeight = FontWeight.Bold)
                                            Text("SKU: ${bal.productSku}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            StatusPill("Loaded: ${bal.loadedQty}", stockoraSuccessBg(), stockoraSuccessColor())
                                            if (bal.emptyReturnQty > 0) {
                                                Spacer(Modifier.height(4.dp))
                                                StatusPill("Empty Return: ${bal.emptyReturnQty}", stockoraInfoBg(), stockoraInfoColor())
                                            }
                                            if (bal.damagedQty > 0) {
                                                Spacer(Modifier.height(4.dp))
                                                StatusPill("Damaged: ${bal.damagedQty}", stockoraDangerBg(), stockoraDangerColor())
                                            }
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
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (snapshot.vehicleMaintenance.isEmpty()) {
                            item {
                                EmptyStateView(
                                    title = "No vehicle maintenance records",
                                    hint = "Log routine services, repairs, tire replacements, and optional vehicle expense vouchers."
                                )
                            }
                        } else {
                            items(snapshot.vehicleMaintenance, key = { it.id }) { m ->
                                val dt = DateFormat.format("yyyy-MM-dd", Date(m.serviceDateEpochMs)).toString()
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("${m.registrationNumber} • ${m.maintenanceType}", fontWeight = FontWeight.Bold)
                                            Text(
                                                "Date: $dt • Odo: ${m.odometerKm} km${m.vendorName?.let { " • $it" } ?: ""}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            m.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                        }
                                        Text(
                                            formatMoney(m.costAmount, company.currencyCode),
                                            fontWeight = FontWeight.Bold,
                                            color = stockoraHighlightTextColor()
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

    editingVehicle?.let { init ->
        VehicleEditDialog(
            companyId = company.id,
            initial = init,
            locations = snapshot.locations,
            onDismiss = { editingVehicle = null },
            onSave = { v -> onSaveVehicle(v); editingVehicle = null }
        )
    }

    assigningVehicle?.let { veh ->
        AssignDriverDialog(
            vehicles = snapshot.vehicles.filter { it.active },
            initialVehicle = veh,
            members = snapshot.members.filter { it.isCurrentlyActive() },
            shifts = snapshot.shiftConfigs,
            existingAssignments = snapshot.vehicleAssignments,
            onDismiss = { assigningVehicle = null },
            onAssign = { v, staff, role, shift, notes, replace ->
                onAssignDriver(v, staff, role, shift, notes, replace)
                assigningVehicle = null
            }
        )
    }

    if (showTransferDialog) {
        VehicleTransferDialog(
            vehicles = snapshot.vehicles.filter { it.active },
            products = snapshot.products.filter { it.active },
            locations = snapshot.locations,
            onDismiss = { showTransferDialog = false },
            onSubmit = { dir, prod, qty, srcV, dstV, locId, notes ->
                onTransferStock(dir, prod, qty, srcV, dstV, locId, notes)
                showTransferDialog = false
            }
        )
    }

    maintenanceTarget?.let { veh ->
        MaintenanceLogDialog(
            companyId = company.id,
            vehicle = veh,
            accounts = snapshot.financeAccounts.filter { it.active },
            onDismiss = { maintenanceTarget = null },
            onSave = { maint, createExp, acc ->
                onRecordMaintenance(veh, maint, createExp, acc)
                maintenanceTarget = null
            }
        )
    }
}

@Composable
private fun VehicleEditDialog(
    companyId: String,
    initial: VehicleDoc,
    locations: List<LocationDoc>,
    onDismiss: () -> Unit,
    onSave: (VehicleDoc) -> Unit
) {
    var regNo by remember { mutableStateOf(initial.registrationNumber) }
    var vehicleCode by remember { mutableStateOf(initial.vehicleCode) }
    var name by remember { mutableStateOf(initial.name) }
    var brandModel by remember { mutableStateOf(initial.brandModel.orEmpty()) }
    var loadCap by remember { mutableStateOf(initial.loadCapacity.orEmpty()) }
    var fuelType by remember { mutableStateOf(initial.fuelType ?: "Diesel") }
    var odoText by remember { mutableStateOf(initial.odometerKm.toString()) }
    var selectedType by remember { mutableStateOf(VehicleType.fromRaw(initial.vehicleType)) }
    var selectedStatus by remember { mutableStateOf(VehicleStatus.fromRaw(initial.status)) }
    var selectedLocId by remember { mutableStateOf(initial.assignedLocationId) }
    var insDaysText by remember {
        mutableStateOf(
            initial.insuranceExpiryEpochMs?.let { ((it - System.currentTimeMillis()) / 86400000L).toString() }.orEmpty()
        )
    }
    var regDaysText by remember {
        mutableStateOf(
            initial.registrationExpiryEpochMs?.let { ((it - System.currentTimeMillis()) / 86400000L).toString() }.orEmpty()
        )
    }
    var notes by remember { mutableStateOf(initial.notes.orEmpty()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Add Vehicle" else "Edit ${initial.registrationNumber}") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = regNo,
                        onValueChange = { regNo = it.uppercase(); errorMsg = null },
                        label = { Text("Registration # *") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("vehicle_reg_input")
                    )
                    OutlinedTextField(
                        value = vehicleCode,
                        onValueChange = { vehicleCode = it.uppercase() },
                        label = { Text("Fleet Code") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMsg = null },
                    label = { Text("Vehicle Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("vehicle_name_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = brandModel, onValueChange = { brandModel = it }, label = { Text("Brand / Model") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = loadCap, onValueChange = { loadCap = it }, label = { Text("Capacity") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = fuelType, onValueChange = { fuelType = it }, label = { Text("Fuel Type") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        value = odoText,
                        onValueChange = { odoText = it.filter(Char::isDigit) },
                        label = { Text("Odometer (km)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = insDaysText,
                        onValueChange = { insDaysText = it.filter { c -> c.isDigit() || c == '-' } },
                        label = { Text("Ins. Expiry (days)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = regDaysText,
                        onValueChange = { regDaysText = it.filter { c -> c.isDigit() || c == '-' } },
                        label = { Text("Reg. Expiry (days)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text("Vehicle Type", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleType.entries.forEach { t ->
                        FilterChip(selected = selectedType == t, onClick = { selectedType = t }, label = { Text(t.label) })
                    }
                }
                Text("Status", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleStatus.entries.forEach { st ->
                        FilterChip(selected = selectedStatus == st, onClick = { selectedStatus = st }, label = { Text(st.label) })
                    }
                }
                if (locations.isNotEmpty()) {
                    Text("Home Branch / Warehouse", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        locations.forEach { loc ->
                            FilterChip(selected = selectedLocId == loc.id, onClick = { selectedLocId = loc.id }, label = { Text(loc.name) })
                        }
                    }
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("vehicle_save_submit"),
                onClick = {
                    if (regNo.isBlank() || name.isBlank()) {
                        errorMsg = "Registration number and vehicle name are required."
                        return@Button
                    }
                    val now = System.currentTimeMillis()
                    val insEpoch = insDaysText.toLongOrNull()?.let { now + it * 86400000L } ?: initial.insuranceExpiryEpochMs
                    val regEpoch = regDaysText.toLongOrNull()?.let { now + it * 86400000L } ?: initial.registrationExpiryEpochMs
                    val locName = locations.firstOrNull { it.id == selectedLocId }?.name
                    onSave(
                        initial.copy(
                            companyId = companyId,
                            registrationNumber = regNo.trim().uppercase(),
                            vehicleCode = vehicleCode.ifBlank { "VEH-${regNo.take(4)}" },
                            name = name.trim(),
                            vehicleType = selectedType.name,
                            brandModel = brandModel.trim().ifBlank { null },
                            loadCapacity = loadCap.trim().ifBlank { null },
                            fuelType = fuelType.trim().ifBlank { null },
                            odometerKm = odoText.toLongOrNull() ?: 0L,
                            assignedLocationId = selectedLocId,
                            assignedLocationName = locName,
                            insuranceExpiryEpochMs = insEpoch,
                            registrationExpiryEpochMs = regEpoch,
                            status = selectedStatus.name,
                            active = selectedStatus != VehicleStatus.INACTIVE,
                            notes = notes.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Save Vehicle") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AssignDriverDialog(
    vehicles: List<VehicleDoc>,
    initialVehicle: VehicleDoc,
    members: List<CompanyMemberDoc>,
    shifts: List<ShiftConfigDoc>,
    existingAssignments: List<VehicleAssignmentDoc>,
    onDismiss: () -> Unit,
    onAssign: (VehicleDoc, CompanyMemberDoc, String, ShiftConfigDoc?, String?, Boolean) -> Unit
) {
    var selectedVehicle by remember { mutableStateOf(initialVehicle) }
    var selectedMember by remember { mutableStateOf(members.firstOrNull()) }
    var role by remember { mutableStateOf("PRIMARY_DRIVER") }
    var selectedShift by remember { mutableStateOf<ShiftConfigDoc?>(null) }
    var replaceExistingPrimary by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }

    val activeConflicts = remember(selectedVehicle, selectedMember, role, existingAssignments) {
        existingAssignments.filter {
            it.active && role == "PRIMARY_DRIVER" &&
                ((it.vehicleId == selectedVehicle.id && it.staffUid != selectedMember?.userId && it.assignmentRole == "PRIMARY_DRIVER") ||
                    (it.staffUid == selectedMember?.userId && it.vehicleId != selectedVehicle.id && it.assignmentRole == "PRIMARY_DRIVER"))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assign Staff to Vehicle") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Vehicle", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    vehicles.forEach { v ->
                        FilterChip(selected = selectedVehicle.id == v.id, onClick = { selectedVehicle = v }, label = { Text(v.registrationNumber) })
                    }
                }
                Text("Staff Member", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    members.forEach { m ->
                        FilterChip(selected = selectedMember?.userId == m.userId, onClick = { selectedMember = m }, label = { Text("${m.employeeId ?: m.userId.take(5)} • ${m.displayName}") })
                    }
                }
                Text("Assignment Role", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("PRIMARY_DRIVER" to "Primary Driver", "HELPER" to "Helper", "SECONDARY" to "Secondary").forEach { (r, label) ->
                        FilterChip(selected = role == r, onClick = { role = r }, label = { Text(label) })
                    }
                }
                if (shifts.isNotEmpty()) {
                    Text("Shift", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = selectedShift == null, onClick = { selectedShift = null }, label = { Text("Any") })
                        shifts.forEach { s ->
                            FilterChip(selected = selectedShift?.id == s.id, onClick = { selectedShift = s }, label = { Text(s.name) })
                        }
                    }
                }
                if (activeConflicts.isNotEmpty()) {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraWarningBg()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Primary Driver Conflict Detected (${activeConflicts.joinToString { "${it.staffName} on ${it.registrationNumber}" }}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = stockoraWarningColor()
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = replaceExistingPrimary, onCheckedChange = { replaceExistingPrimary = it })
                                Text("End conflicting primary assignment(s) & reassign", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                enabled = selectedMember != null && (activeConflicts.isEmpty() || replaceExistingPrimary),
                onClick = {
                    val m = selectedMember ?: return@Button
                    onAssign(selectedVehicle, m, role, selectedShift, notes.ifBlank { null }, replaceExistingPrimary)
                }
            ) { Text("Assign") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun VehicleTransferDialog(
    vehicles: List<VehicleDoc>,
    products: List<ProductDoc>,
    locations: List<LocationDoc>,
    onDismiss: () -> Unit,
    onSubmit: (VehicleTransferDirection, ProductDoc, Long, VehicleDoc?, VehicleDoc?, String?, String?) -> Unit
) {
    var direction by remember { mutableStateOf(VehicleTransferDirection.STORE_TO_VEHICLE) }
    var selectedProduct by remember { mutableStateOf(products.firstOrNull()) }
    var sourceVehicle by remember { mutableStateOf(vehicles.firstOrNull()) }
    var targetVehicle by remember { mutableStateOf(vehicles.getOrNull(1) ?: vehicles.firstOrNull()) }
    var selectedLoc by remember { mutableStateOf(locations.firstOrNull()) }
    var qtyText by remember { mutableStateOf("1") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vehicle Stock Transfer") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Direction", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleTransferDirection.entries.forEach { d ->
                        FilterChip(selected = direction == d, onClick = { direction = d }, label = { Text(d.label) })
                    }
                }
                Text("Product", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    products.forEach { p ->
                        FilterChip(selected = selectedProduct?.id == p.id, onClick = { selectedProduct = p }, label = { Text("${p.name} (${p.stockQuantity})") })
                    }
                }
                if (direction == VehicleTransferDirection.VEHICLE_TO_STORE || direction == VehicleTransferDirection.VEHICLE_TO_VEHICLE) {
                    Text("Source Vehicle", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        vehicles.forEach { v ->
                            FilterChip(selected = sourceVehicle?.id == v.id, onClick = { sourceVehicle = v }, label = { Text(v.registrationNumber) })
                        }
                    }
                }
                if (direction == VehicleTransferDirection.STORE_TO_VEHICLE || direction == VehicleTransferDirection.VEHICLE_TO_VEHICLE) {
                    Text("Target Vehicle", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        vehicles.forEach { v ->
                            FilterChip(selected = targetVehicle?.id == v.id, onClick = { targetVehicle = v }, label = { Text(v.registrationNumber) })
                        }
                    }
                }
                if (direction != VehicleTransferDirection.VEHICLE_TO_VEHICLE && locations.isNotEmpty()) {
                    Text("Store / Warehouse", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        locations.forEach { l ->
                            FilterChip(selected = selectedLoc?.id == l.id, onClick = { selectedLoc = l }, label = { Text(l.name) })
                        }
                    }
                }
                OutlinedTextField(
                    value = qtyText,
                    onValueChange = { qtyText = it.filter(Char::isDigit) },
                    label = { Text("Quantity *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("vehicle_transfer_qty")
                )
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Transfer Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                enabled = selectedProduct != null && (qtyText.toLongOrNull() ?: 0L) > 0L,
                onClick = {
                    val p = selectedProduct ?: return@Button
                    val q = qtyText.toLongOrNull() ?: 0L
                    onSubmit(direction, p, q, sourceVehicle, targetVehicle, selectedLoc?.id, notes.ifBlank { null })
                }
            ) { Text("Transfer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MaintenanceLogDialog(
    companyId: String,
    vehicle: VehicleDoc,
    accounts: List<FinanceAccountDoc>,
    onDismiss: () -> Unit,
    onSave: (VehicleMaintenanceDoc, Boolean, FinanceAccountDoc?) -> Unit
) {
    var maintType by remember { mutableStateOf("ROUTINE_SERVICE") }
    var odoText by remember { mutableStateOf(vehicle.odometerKm.toString()) }
    var costText by remember { mutableStateOf("0") }
    var vendor by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var alsoCreateExpense by remember { mutableStateOf(false) }
    var selectedAccount by remember { mutableStateOf(accounts.firstOrNull()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Service Log: ${vehicle.registrationNumber}") },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ROUTINE_SERVICE", "REPAIR", "TIRE_CHANGE", "INSURANCE", "REGISTRATION").forEach { t ->
                        FilterChip(selected = maintType == t, onClick = { maintType = t }, label = { Text(t.replace("_", " ")) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = odoText,
                        onValueChange = { odoText = it.filter(Char::isDigit) },
                        label = { Text("Odometer (km)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = costText,
                        onValueChange = { costText = it },
                        label = { Text("Cost Amount") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(value = vendor, onValueChange = { vendor = it }, label = { Text("Service Center / Vendor") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Work Done / Notes") }, modifier = Modifier.fillMaxWidth())

                if (accounts.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = alsoCreateExpense, onCheckedChange = { alsoCreateExpense = it })
                        Text("Also post Vehicle Maintenance Expense", style = MaterialTheme.typography.bodySmall)
                    }
                    if (alsoCreateExpense) {
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            accounts.forEach { acc ->
                                FilterChip(selected = selectedAccount?.id == acc.id, onClick = { selectedAccount = acc }, label = { Text(acc.accountName) })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val now = System.currentTimeMillis()
                onSave(
                    VehicleMaintenanceDoc(
                        companyId = companyId,
                        vehicleId = vehicle.id,
                        registrationNumber = vehicle.registrationNumber,
                        maintenanceType = maintType,
                        serviceDateEpochMs = now,
                        odometerKm = odoText.toLongOrNull() ?: vehicle.odometerKm,
                        costAmount = costText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                        vendorName = vendor.trim().ifBlank { null },
                        notes = notes.trim().ifBlank { null }
                    ),
                    alsoCreateExpense,
                    if (alsoCreateExpense) selectedAccount else null
                )
            }) { Text("Save Service") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
