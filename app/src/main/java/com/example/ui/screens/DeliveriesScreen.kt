package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.hardware.LocationHelper
import com.example.core.media.PodMediaManager
import com.example.domain.logic.VehicleDeliveryLogic
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.ScanResolution
import com.example.ui.components.ScannerCaptureMode
import com.example.ui.components.SmartScannerOverlay
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import kotlinx.coroutines.launch
import java.util.Date

@Composable
fun DeliveriesScreen(
    snapshot: WorkspaceSnapshot,
    currentUserId: String,
    onBack: () -> Unit,
    onSaveDelivery: (DeliveryDoc) -> Unit,
    onUpdateProgressAndPod: (
        delivery: DeliveryDoc,
        targetStatus: DeliveryStatus,
        updatedItems: List<DeliveryLineItem>,
        qrValidated: Boolean,
        failedReason: String?,
        podSignatureRef: String?,
        podPhotoRef: String?,
        podLat: Double?,
        podLng: Double?,
        podConsentRecorded: Boolean,
        podNotes: String?
    ) -> Unit,
    onRecordEmptyReturn: (DeliveryDoc, Map<String, Long>) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val isAdminDispatch = snapshot.isCompanyAdmin || snapshot.isViewOnlyOwner ||
        snapshot.activeRole in setOf(CompanyRole.MANAGER, CompanyRole.SUPERVISOR)
    val canCreate = !snapshot.isViewOnlyOwner && (snapshot.isCompanyAdmin || snapshot.hasPermission(Permission.CREATE))

    var myDeliveriesOnly by remember { mutableStateOf(!isAdminDispatch) }
    var statusFilter by remember { mutableStateOf<DeliveryStatus?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var qrScanDelivery by remember { mutableStateOf<DeliveryDoc?>(null) }
    var podTarget by remember { mutableStateOf<Pair<DeliveryDoc, DeliveryStatus>?>(null) }
    var failedTarget by remember { mutableStateOf<DeliveryDoc?>(null) }
    var emptyReturnTarget by remember { mutableStateOf<DeliveryDoc?>(null) }

    val baseList = remember(snapshot.deliveries, myDeliveriesOnly, currentUserId) {
        if (myDeliveriesOnly) {
            snapshot.deliveries.filter { it.assignedStaffUid == currentUserId }
        } else {
            snapshot.deliveries
        }
    }
    val filtered = remember(baseList, statusFilter) {
        baseList.filter { d -> statusFilter == null || DeliveryStatus.fromRaw(d.status) == statusFilter }
    }

    if (qrScanDelivery != null) {
        val target = qrScanDelivery!!
        SmartScannerOverlay(
            companyId = company.id,
            products = snapshot.products,
            trackedItems = snapshot.trackedItems,
            initialMode = ScannerCaptureMode.SINGLE,
            onSingleResult = { res ->
                val matched = when (res) {
                    is ScanResolution.MatchedProduct -> target.items.any { it.productId == res.product.id }
                    is ScanResolution.MatchedTrackedItem -> target.items.any { it.productId == res.item.productId || it.trackedItemId == res.item.itemId }
                    is ScanResolution.UnknownCode -> false
                }
                if (matched) {
                    onUpdateProgressAndPod(
                        target,
                        DeliveryStatus.fromRaw(target.status),
                        target.items,
                        true,
                        null, null, null, null, null, false,
                        "QR validated on delivery"
                    )
                } else {
                    onShowMessage("Scanned code does not match items scheduled on ${target.deliveryNumber}.")
                }
                qrScanDelivery = null
            },
            onBatchConfirm = { qrScanDelivery = null },
            onClose = { qrScanDelivery = null }
        )
        return
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Deliveries & Proof of Delivery", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("deliveries_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (canCreate) {
                        IconButton(
                            onClick = { showCreateDialog = true },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_delivery_button")
                        ) {
                            Icon(Icons.Default.LocalShipping, contentDescription = "Create dispatch")
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KpiMetricCard(
                        title = "Active Dispatch",
                        value = "${snapshot.activeDeliveriesCount}",
                        subtitle = "${snapshot.deliveries.size} total deliveries",
                        icon = Icons.Default.DirectionsCar,
                        accentColor = ElectricLavender,
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                    KpiMetricCard(
                        title = "Offline Queue",
                        value = "${snapshot.offlineDeliveryUpdates.count { it.syncState == "PENDING" }}",
                        subtitle = "Delivered: ${snapshot.deliveries.count { it.status == DeliveryStatus.DELIVERED.name }}",
                        icon = Icons.Default.CloudSync,
                        accentColor = EmeraldSuccess,
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (isAdminDispatch) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !myDeliveriesOnly, onClick = { myDeliveriesOnly = false }, label = { Text("All Dispatch (${snapshot.deliveries.size})") })
                        FilterChip(selected = myDeliveriesOnly, onClick = { myDeliveriesOnly = true }, label = { Text("My Deliveries") })
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text("All Statuses") }) }
                    items(DeliveryStatus.entries) { st ->
                        FilterChip(selected = statusFilter == st, onClick = { statusFilter = st }, label = { Text(st.label) })
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateView(
                        title = "No deliveries in queue",
                        hint = "Dispatch orders to drivers & vehicles with external Maps navigation, QR checks, consent-gated PoD, and empty returns.",
                        actionLabel = if (canCreate) "Create Delivery Dispatch" else null,
                        onAction = if (canCreate) { { showCreateDialog = true } } else null
                    )
                }
            } else {
                items(filtered, key = { it.id }) { del ->
                    val st = DeliveryStatus.fromRaw(del.status)
                    val canOperateThis = !snapshot.isViewOnlyOwner && (snapshot.isCompanyAdmin || del.assignedStaffUid == currentUserId || snapshot.hasPermission(Permission.EDIT))
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${del.deliveryNumber} • ${del.customerName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${del.deliveryAddress} • Driver: ${del.assignedStaffName ?: "Unassigned"} ${del.vehicleRegNo?.let { "($it)" } ?: ""}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = st.label,
                                    containerColor = when (st) {
                                        DeliveryStatus.DELIVERED -> stockoraSuccessBg()
                                        DeliveryStatus.PARTIALLY_DELIVERED -> stockoraWarningBg()
                                        DeliveryStatus.FAILED, DeliveryStatus.CANCELLED, DeliveryStatus.RETURNED -> stockoraDangerBg()
                                        else -> stockoraLavenderChipBg()
                                    },
                                    contentColor = when (st) {
                                        DeliveryStatus.DELIVERED -> stockoraSuccessColor()
                                        DeliveryStatus.PARTIALLY_DELIVERED -> stockoraWarningColor()
                                        DeliveryStatus.FAILED, DeliveryStatus.CANCELLED, DeliveryStatus.RETURNED -> stockoraDangerColor()
                                        else -> stockoraLavenderTextColor()
                                    }
                                )
                            }

                            del.items.forEach { line ->
                                Text(
                                    "• ${line.productName} (${line.productSku}): Sched ${line.scheduledQty} | Deliv ${line.deliveredQty} | EmptyRet ${line.emptyReturnedQty}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (del.qrValidated) StatusPill("QR Verified", stockoraSuccessBg(), stockoraSuccessColor())
                                if (del.podConsentRecorded) StatusPill("PoD Recorded", stockoraSuccessBg(), stockoraSuccessColor())
                                if (del.emptyReturnRecorded) StatusPill("Empty Return Logged", stockoraLavenderChipBg(), stockoraLavenderTextColor())
                                Text(DateFormat.format("yyyy-MM-dd HH:mm", Date(del.scheduledEpochMs)).toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            del.failedReason?.let { Text("Failure Reason: $it", style = MaterialTheme.typography.bodySmall, color = stockoraDangerColor()) }

                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val geoUri = if (del.destinationLat != null && del.destinationLng != null) {
                                        Uri.parse("geo:${del.destinationLat},${del.destinationLng}?q=${del.destinationLat},${del.destinationLng}(${Uri.encode(del.customerName)})")
                                    } else {
                                        Uri.parse("geo:0,0?q=${Uri.encode(del.deliveryAddress.ifBlank { del.customerName })}")
                                    }
                                    val intent = Intent(Intent.ACTION_VIEW, geoUri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                    runCatching { context.startActivity(intent) }
                                        .onFailure { onShowMessage("No maps navigation app installed on this device.") }
                                }) {
                                    Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Maps")
                                }

                                if (canOperateThis && st !in setOf(DeliveryStatus.DELIVERED, DeliveryStatus.CANCELLED, DeliveryStatus.RETURNED)) {
                                    OutlinedButton(onClick = { qrScanDelivery = del }) { Text("Scan QR") }

                                    val nextStep = when (st) {
                                        DeliveryStatus.PENDING, DeliveryStatus.ASSIGNED -> DeliveryStatus.ACCEPTED
                                        DeliveryStatus.ACCEPTED -> DeliveryStatus.PREPARING
                                        DeliveryStatus.PREPARING -> DeliveryStatus.READY
                                        DeliveryStatus.READY -> DeliveryStatus.IN_TRANSIT
                                        DeliveryStatus.IN_TRANSIT -> DeliveryStatus.ARRIVED
                                        else -> null
                                    }
                                    if (nextStep != null) {
                                        FilledTonalButton(onClick = {
                                            onUpdateProgressAndPod(del, nextStep, del.items, del.qrValidated, null, null, null, null, null, false, null)
                                        }) { Text("Mark ${nextStep.label}") }
                                    }
                                    Button(onClick = { podTarget = del to DeliveryStatus.DELIVERED }) { Text("Deliver (PoD)") }
                                    OutlinedButton(onClick = { podTarget = del to DeliveryStatus.PARTIALLY_DELIVERED }) { Text("Partial") }
                                    TextButton(onClick = { failedTarget = del }) { Text("Failed", color = stockoraDangerColor()) }
                                    if (snapshot.isCompanyAdmin) {
                                        TextButton(onClick = {
                                            onUpdateProgressAndPod(del, DeliveryStatus.CANCELLED, del.items, del.qrValidated, null, null, null, null, null, false, null)
                                        }) { Text("Cancel", color = stockoraDangerColor()) }
                                    }
                                }

                                if (canOperateThis && del.vehicleId != null && !del.emptyReturnRecorded &&
                                    st in setOf(DeliveryStatus.DELIVERED, DeliveryStatus.PARTIALLY_DELIVERED, DeliveryStatus.ARRIVED)
                                ) {
                                    FilledTonalButton(onClick = { emptyReturnTarget = del }) { Text("Empty Return") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateDeliveryDialog(
            companyId = company.id,
            salesOrders = snapshot.salesOrders,
            customers = snapshot.customers,
            members = snapshot.members.filter { it.isCurrentlyActive() },
            vehicles = snapshot.vehicles.filter { it.active },
            products = snapshot.products.filter { it.active },
            onDismiss = { showCreateDialog = false },
            onCreate = { d -> onSaveDelivery(d); showCreateDialog = false }
        )
    }

    podTarget?.let { (del, targetStatus) ->
        ProofOfDeliveryDialog(
            companyId = company.id,
            delivery = del,
            targetStatus = targetStatus,
            onDismiss = { podTarget = null },
            onConfirm = { updatedItems, sigRef, photoRef, lat, lng, consent, notes ->
                onUpdateProgressAndPod(del, targetStatus, updatedItems, del.qrValidated, null, sigRef, photoRef, lat, lng, consent, notes)
                podTarget = null
            },
            onShowMessage = onShowMessage
        )
    }

    failedTarget?.let { del ->
        var reason by remember { mutableStateOf("") }
        var markReturned by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { failedTarget = null },
            title = { Text("Delivery Issue: ${del.deliveryNumber}", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Mandatory Reason *") }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = markReturned, onCheckedChange = { markReturned = it })
                        Text("Mark as Returned instead of Failed")
                    }
                }
            },
            confirmButton = {
                Button(enabled = reason.trim().length >= 3, onClick = {
                    val target = if (markReturned) DeliveryStatus.RETURNED else DeliveryStatus.FAILED
                    onUpdateProgressAndPod(del, target, del.items, del.qrValidated, reason.trim(), null, null, null, null, false, null)
                    failedTarget = null
                }) { Text("Submit") }
            },
            dismissButton = { TextButton(onClick = { failedTarget = null }) { Text("Cancel") } }
        )
    }

    emptyReturnTarget?.let { del ->
        val emptyCounts = remember(del) {
            mutableStateMapOf<String, String>().apply {
                del.items.forEach { put(it.productId, "0") }
            }
        }
        AlertDialog(
            onDismissRequest = { emptyReturnTarget = null },
            title = { Text("Record Empty Returns (${del.deliveryNumber})", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Empty returns post a separate EMPTY_RETURN stock transaction to vehicle ${del.vehicleRegNo ?: del.vehicleId}.", style = MaterialTheme.typography.bodySmall)
                    del.items.forEach { item ->
                        OutlinedTextField(
                            value = emptyCounts[item.productId] ?: "0",
                            onValueChange = { emptyCounts[item.productId] = it.filter(Char::isDigit) },
                            label = { Text("${item.productName} Empty Qty") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val map = emptyCounts.mapValues { (_, v) -> v.toLongOrNull() ?: 0L }.filterValues { it > 0L }
                    onRecordEmptyReturn(del, map)
                    emptyReturnTarget = null
                }) { Text("Post Empty Returns") }
            },
            dismissButton = { TextButton(onClick = { emptyReturnTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun CreateDeliveryDialog(
    companyId: String,
    salesOrders: List<SalesOrderDoc>,
    customers: List<CustomerDoc>,
    members: List<CompanyMemberDoc>,
    vehicles: List<VehicleDoc>,
    products: List<ProductDoc>,
    onDismiss: () -> Unit,
    onCreate: (DeliveryDoc) -> Unit
) {
    var linkedOrder by remember { mutableStateOf<SalesOrderDoc?>(null) }
    var selectedCustomer by remember { mutableStateOf(customers.firstOrNull()) }
    var selectedDriver by remember { mutableStateOf(members.firstOrNull()) }
    var selectedVehicle by remember { mutableStateOf(vehicles.firstOrNull()) }
    var address by remember { mutableStateOf(customers.firstOrNull()?.deliveryAddress.orEmpty()) }
    var qtyText by remember { mutableStateOf("1") }
    var selectedProduct by remember { mutableStateOf(products.firstOrNull()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dispatch Delivery", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (salesOrders.isNotEmpty()) {
                    Text("From Sales Order / Invoice (Optional)", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = linkedOrder == null, onClick = { linkedOrder = null }, label = { Text("Manual") })
                        salesOrders.take(12).forEach { o ->
                            FilterChip(
                                selected = linkedOrder?.id == o.id,
                                onClick = {
                                    linkedOrder = o
                                    selectedCustomer = customers.firstOrNull { it.id == o.customerId }
                                    address = o.customerAddress ?: selectedCustomer?.deliveryAddress.orEmpty()
                                },
                                label = { Text("${o.docNumber} (${o.customerName})") }
                            )
                        }
                    }
                }
                if (linkedOrder == null) {
                    Text("Customer", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        customers.forEach { c ->
                            FilterChip(
                                selected = selectedCustomer?.id == c.id,
                                onClick = {
                                    selectedCustomer = c
                                    address = c.deliveryAddress ?: c.billingAddress.orEmpty()
                                },
                                label = { Text(c.name) }
                            )
                        }
                    }
                    if (products.isNotEmpty()) {
                        Text("Item to Deliver", style = MaterialTheme.typography.labelLarge)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            products.forEach { p ->
                                FilterChip(selected = selectedProduct?.id == p.id, onClick = { selectedProduct = p }, label = { Text(p.name) })
                            }
                        }
                        OutlinedTextField(
                            value = qtyText,
                            onValueChange = { qtyText = it.filter(Char::isDigit) },
                            label = { Text("Scheduled Qty") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Text("Driver", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    members.forEach { m ->
                        FilterChip(selected = selectedDriver?.userId == m.userId, onClick = { selectedDriver = m }, label = { Text(m.displayName) })
                    }
                }
                Text("Vehicle", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedVehicle == null, onClick = { selectedVehicle = null }, label = { Text("None") })
                    vehicles.forEach { v ->
                        FilterChip(selected = selectedVehicle?.id == v.id, onClick = { selectedVehicle = v }, label = { Text(v.registrationNumber) })
                    }
                }
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it; errorMsg = null },
                    label = { Text("Delivery Address *") },
                    modifier = Modifier.fillMaxWidth().testTag("delivery_address_input")
                )
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (address.isBlank()) {
                    errorMsg = "Delivery address is required."
                    return@Button
                }
                val items = linkedOrder?.items?.map {
                    DeliveryLineItem(it.productId, it.productSku, it.productName, it.quantity, 0L, 0L, it.trackedItemId)
                } ?: listOfNotNull(selectedProduct?.let { p ->
                    DeliveryLineItem(p.id, p.sku, p.name, (qtyText.toLongOrNull() ?: 1L).coerceAtLeast(1L))
                })
                if (items.isEmpty()) {
                    errorMsg = "Add at least one delivery item."
                    return@Button
                }
                onCreate(
                    DeliveryDoc(
                        companyId = companyId,
                        status = if (selectedDriver != null) DeliveryStatus.ASSIGNED.name else DeliveryStatus.PENDING.name,
                        salesOrderId = linkedOrder?.id,
                        salesDocNumber = linkedOrder?.docNumber,
                        customerId = linkedOrder?.customerId ?: selectedCustomer?.id,
                        customerName = linkedOrder?.customerName ?: selectedCustomer?.name ?: "Customer",
                        customerMobile = selectedCustomer?.mobile,
                        deliveryAddress = address.trim(),
                        assignedStaffUid = selectedDriver?.userId,
                        assignedStaffName = selectedDriver?.displayName,
                        vehicleId = selectedVehicle?.id,
                        vehicleRegNo = selectedVehicle?.registrationNumber,
                        scheduledEpochMs = System.currentTimeMillis(),
                        items = items
                    )
                )
            }) { Text("Dispatch") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ProofOfDeliveryDialog(
    companyId: String,
    delivery: DeliveryDoc,
    targetStatus: DeliveryStatus,
    onDismiss: () -> Unit,
    onConfirm: (List<DeliveryLineItem>, String?, String?, Double?, Double?, Boolean, String?) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val deliveredQtyMap = remember(delivery) {
        mutableStateMapOf<String, String>().apply {
            delivery.items.forEach { put(it.productId, it.scheduledQty.toString()) }
        }
    }
    var consentChecked by remember { mutableStateOf(false) }
    var podNotes by remember { mutableStateOf("") }
    var sigRef by remember { mutableStateOf<String?>(null) }
    var photoRef by remember { mutableStateOf<String?>(null) }
    var lat by remember { mutableStateOf<Double?>(null) }
    var lng by remember { mutableStateOf<Double?>(null) }
    var gpsStatus by remember { mutableStateOf("GPS not captured") }

    val strokePaths = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                PodMediaManager.savePodPhotoBytes(context, companyId, delivery.id, bytes)
                    .onSuccess { res ->
                        photoRef = res.relativeRef
                        onShowMessage("PoD photo saved privately.")
                    }
                    .onFailure { onShowMessage(it.localizedMessage ?: "Photo failed.") }
            }
        }
    }

    val locPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
        val ok = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true || perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (ok) {
            scope.launch {
                val res = LocationHelper.captureCurrentLocation(context)
                lat = res.latitude
                lng = res.longitude
                gpsStatus = res.statusNote
            }
        } else {
            gpsStatus = "GPS permission denied (logged as optional)"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Proof of Delivery • ${delivery.deliveryNumber}", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Confirm Delivered Quantities", style = MaterialTheme.typography.labelLarge)
                delivery.items.forEach { item ->
                    OutlinedTextField(
                        value = deliveredQtyMap[item.productId] ?: item.scheduledQty.toString(),
                        onValueChange = { deliveredQtyMap[item.productId] = it.filter(Char::isDigit) },
                        label = { Text("${item.productName} (Sched: ${item.scheduledQty})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text("Customer Signature Pad", style = MaterialTheme.typography.labelLarge)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start -> currentStroke = listOf(start) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    currentStroke = currentStroke + change.position
                                },
                                onDragEnd = {
                                    if (currentStroke.isNotEmpty()) strokePaths.add(currentStroke)
                                    currentStroke = emptyList()
                                }
                            )
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        (strokePaths + listOf(currentStroke)).forEach { pts ->
                            if (pts.size >= 2) {
                                val path = Path().apply {
                                    moveTo(pts.first().x, pts.first().y)
                                    pts.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                drawPath(path, Color.Black, style = Stroke(width = 4f, cap = StrokeCap.Round))
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { strokePaths.clear(); sigRef = null }) { Text("Clear Signature") }
                    OutlinedButton(onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text(if (photoRef == null) "Attach Photo" else "Photo Ready") }
                    OutlinedButton(onClick = {
                        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        if (hasFine) {
                            scope.launch {
                                val res = LocationHelper.captureCurrentLocation(context)
                                lat = res.latitude
                                lng = res.longitude
                                gpsStatus = res.statusNote
                            }
                        } else {
                            locPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    }) { Text("GPS") }
                }
                Text(gpsStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentChecked, onCheckedChange = { consentChecked = it }, modifier = Modifier.testTag("pod_consent_checkbox"))
                    Text("Customer consented to PoD signature/photo capture", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(value = podNotes, onValueChange = { podNotes = it }, label = { Text("Recipient Name / PoD Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                enabled = consentChecked,
                modifier = Modifier.testTag("pod_confirm_button"),
                onClick = {
                    val finalSigRef = if (strokePaths.isNotEmpty() && sigRef == null) {
                        val bmp = Bitmap.createBitmap(480, 180, Bitmap.Config.ARGB_8888)
                        val c = AndroidCanvas(bmp)
                        c.drawColor(android.graphics.Color.WHITE)
                        val p = AndroidPaint().apply {
                            color = android.graphics.Color.BLACK
                            strokeWidth = 4f
                            style = AndroidPaint.Style.STROKE
                            strokeCap = AndroidPaint.Cap.ROUND
                        }
                        strokePaths.forEach { pts ->
                            if (pts.size >= 2) {
                                val ap = AndroidPath().apply {
                                    moveTo(pts.first().x, pts.first().y)
                                    pts.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                c.drawPath(ap, p)
                            }
                        }
                        val saved = PodMediaManager.savePodSignatureBitmap(context, companyId, delivery.id, bmp).getOrNull()?.relativeRef
                        bmp.recycle()
                        saved
                    } else sigRef

                    val updatedItems = delivery.items.map { item ->
                        val delQty = (deliveredQtyMap[item.productId]?.toLongOrNull() ?: item.scheduledQty).coerceIn(0L, item.scheduledQty)
                        item.copy(deliveredQty = delQty)
                    }
                    onConfirm(updatedItems, finalSigRef, photoRef, lat, lng, consentChecked, podNotes.trim().ifBlank { null })
                }
            ) { Text("Confirm ${targetStatus.label}") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
