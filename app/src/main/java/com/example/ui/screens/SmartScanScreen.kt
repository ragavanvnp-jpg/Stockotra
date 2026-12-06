package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.barcode.BarcodeGraphic
import com.example.core.barcode.DualQrCodeCodec
import com.example.core.barcode.QrLabelSpec
import com.example.core.barcode.QrMatrixGraphic
import com.example.core.export.ReportExporter
import com.example.domain.logic.AttendanceCalculator
import com.example.domain.logic.StockInventoryLogic
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.ScanResolution
import com.example.ui.components.ScannerCaptureMode
import com.example.ui.components.SmartScannerOverlay
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.UUID

@Composable
fun SmartScanScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onRecordStockMovement: (
        product: ProductDoc,
        movementType: StockMovementType,
        qtyDelta: Long,
        fromLocId: String?,
        toLocId: String?,
        trackedItem: TrackedItemDoc?,
        allowNegativeOverride: Boolean,
        negativeOverrideReason: String?,
        notes: String?
    ) -> Unit,
    onRegisterTrackedItem: (TrackedItemDoc) -> Unit,
    onTransitionItemStatus: (TrackedItemDoc, TrackedItemStatus, String?, String?, String?, String?) -> Unit,
    onReplaceItemQr: (TrackedItemDoc, String, String) -> Unit,
    onSubmitCycleCount: (ProductDoc, Long, String?, String?, String?) -> Unit,
    onApproveCycleCount: (StockVerificationDoc, Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current

    var subTab by remember { mutableIntStateOf(0) } // 0=Scanner, 1=TrackedItems, 2=CycleCount&Ledger
    var showCameraScanner by remember { mutableStateOf(false) }
    var lastScan by remember { mutableStateOf<ScanResolution?>(null) }
    var showRegisterItemDialog by remember { mutableStateOf(false) }
    var replaceQrTarget by remember { mutableStateOf<TrackedItemDoc?>(null) }
    var cycleCountTarget by remember { mutableStateOf<ProductDoc?>(null) }

    if (showCameraScanner) {
        SmartScannerOverlay(
            companyId = company.id,
            products = snapshot.products,
            trackedItems = snapshot.trackedItems,
            initialMode = ScannerCaptureMode.SINGLE,
            onSingleResult = { res ->
                lastScan = res
                showCameraScanner = false
            },
            onBatchConfirm = { list ->
                list.forEach { res ->
                    when (res) {
                        is ScanResolution.MatchedProduct -> onRecordStockMovement(
                            res.product,
                            StockMovementType.QR_SCAN_OP,
                            1L,
                            null,
                            res.product.warehouseId,
                            null,
                            false,
                            null,
                            "Batch QR Scan (+1)"
                        )
                        is ScanResolution.MatchedTrackedItem -> {
                            onTransitionItemStatus(res.item, TrackedItemStatus.IN_TRANSIT, null, null, null, "Batch Scan")
                        }
                        is ScanResolution.UnknownCode -> Unit
                    }
                }
                lastScan = list.firstOrNull()
                showCameraScanner = false
            },
            onClose = { showCameraScanner = false }
        )
        return
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("STOCKORA SMART SCAN", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val labels = buildList {
                                snapshot.products.take(20).forEach { p ->
                                    add(
                                        QrLabelSpec(
                                            title = p.name,
                                            subtitle = "SKU: ${p.sku} | ${p.unitOfMeasure}",
                                            qrPayload = DualQrCodeCodec.encodeProductQr(company.id, p.id, p.sku),
                                            barcodeText = p.barcode?.takeIf { it.isNotBlank() } ?: p.sku,
                                            footer = "Stock ${p.stockQuantity} • ${formatMoney(p.sellingPrice, company.currencyCode)}"
                                        )
                                    )
                                }
                                snapshot.trackedItems.take(20).forEach { item ->
                                    add(
                                        QrLabelSpec(
                                            title = item.productName,
                                            subtitle = "Item ${item.itemId} (${item.status})",
                                            qrPayload = DualQrCodeCodec.encodeItemQr(company.id, item.itemId, item.activeQrCode),
                                            barcodeText = item.activeQrCode,
                                            footer = item.currentLocationName ?: company.name
                                        )
                                    )
                                }
                            }
                            if (labels.isEmpty()) {
                                onShowMessage("Add products or tracked items first to print QR labels.")
                            } else {
                                ReportExporter.exportQrLabelsPdf(context, company, labels)
                                    .onSuccess { file ->
                                        ReportExporter.shareFile(context, file, "application/pdf", "STOCKORA QR Labels")
                                    }
                                    .onFailure { onShowMessage(it.localizedMessage ?: "PDF export failed.") }
                            }
                        },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("print_labels_pdf_button")
                    ) {
                        Icon(Icons.Default.Print, contentDescription = "Print QR labels PDF")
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
                Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("Scan Hub") })
                Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("Items (${snapshot.trackedItems.size})") })
                Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("Count & Ledger") })
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                when (subTab) {
                    0 -> {
                        item {
                            Button(
                                onClick = { showCameraScanner = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("launch_camera_scanner_button")
                            ) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Open Live Camera QR / Barcode Scanner")
                            }
                        }

                        lastScan?.let { res ->
                            item {
                                ScannedResolutionActionCard(
                                    company = company,
                                    resolution = res,
                                    snapshot = snapshot,
                                    onStockDelta = { prod, type, delta, fromLoc, toLoc, override, reason, note ->
                                        onRecordStockMovement(prod, type, delta, fromLoc, toLoc, null, override, reason, note)
                                    },
                                    onTransitionItem = { item, status, locId, locName, veh ->
                                        onTransitionItemStatus(item, status, locId, locName, veh, "Smart Scan update")
                                    },
                                    onReplaceQr = { item -> replaceQrTarget = item }
                                )
                            }
                        }

                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Product QR & Barcode Catalog", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                if (snapshot.isCompanyAdmin) {
                                    TextButton(
                                        onClick = { showRegisterItemDialog = true },
                                        modifier = Modifier.testTag("admin_register_qr_button")
                                    ) {
                                        Text("+ Register Physical QR Item")
                                    }
                                }
                            }
                        }

                        items(snapshot.products, key = { it.id }) { prod ->
                            val qrPayload = remember(company.id, prod.id, prod.sku) {
                                DualQrCodeCodec.encodeProductQr(company.id, prod.id, prod.sku)
                            }
                            var showCodePreview by remember { mutableStateOf(false) }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(prod.name, fontWeight = FontWeight.Bold)
                                            Text("SKU: ${prod.sku} • Stock: ${prod.stockQuantity} ${prod.unitOfMeasure}", style = MaterialTheme.typography.bodySmall)
                                        }
                                        IconButton(onClick = { showCodePreview = !showCodePreview }) {
                                            Icon(Icons.Default.QrCode2, contentDescription = "Toggle QR preview")
                                        }
                                        if (!snapshot.isViewOnlyOwner) {
                                            IconButton(onClick = { cycleCountTarget = prod }) {
                                                Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = "Cycle count product")
                                            }
                                        }
                                    }
                                    if (showCodePreview) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            QrMatrixGraphic(payload = qrPayload)
                                            BarcodeGraphic(code = prod.barcode ?: prod.sku, modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        if (snapshot.isCompanyAdmin) {
                            item {
                                OutlinedButton(
                                    onClick = { showRegisterItemDialog = true },
                                    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("admin_register_tracked_item_button")
                                ) {
                                    Icon(Icons.Default.AddCircleOutline, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Register Individual Tracked Item QR")
                                }
                            }
                        }
                        if (snapshot.trackedItems.isEmpty()) {
                            item {
                                EmptyStateView(
                                    title = "No Tracked Physical Items",
                                    hint = "Assign unique item QRs to serialized assets or containers to track status & authorized QR replacements."
                                )
                            }
                        } else {
                            items(snapshot.trackedItems, key = { it.id }) { item ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text("${item.itemId} • ${item.productName}", fontWeight = FontWeight.Bold)
                                            StatusPill(item.status, stockoraLavenderChipBg(), stockoraLavenderTextColor())
                                        }
                                        Text("Active QR: ${item.activeQrCode}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "Location: ${item.currentLocationName ?: "Unassigned"}${item.vehicleId?.let { " • Vehicle: $it" } ?: ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (item.qrHistory.isNotEmpty()) {
                                            Text("Retired QRs (${item.qrHistory.size}): ${item.qrHistory.joinToString { it.oldQrCode }}", style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor())
                                        }
                                        if (!snapshot.isViewOnlyOwner) {
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                items(listOf(TrackedItemStatus.AVAILABLE, TrackedItemStatus.FULL, TrackedItemStatus.EMPTY, TrackedItemStatus.IN_TRANSIT, TrackedItemStatus.DELIVERED, TrackedItemStatus.DAMAGED)) { st ->
                                                    AssistChip(
                                                        onClick = { onTransitionItemStatus(item, st, item.currentLocationId, item.currentLocationName, item.vehicleId, "Scan transition") },
                                                        label = { Text(st.label) }
                                                    )
                                                }
                                            }
                                        }
                                        if (snapshot.canReplaceItemQr) {
                                            OutlinedButton(
                                                onClick = { replaceQrTarget = item },
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(Icons.Default.FindReplace, contentDescription = null)
                                                Spacer(Modifier.width(6.dp))
                                                Text("Admin: Replace Damaged/Lost QR")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        item {
                            Text("Pending & Recent Cycle Counts (${snapshot.stockVerifications.size})", fontWeight = FontWeight.Bold)
                        }
                        items(snapshot.stockVerifications, key = { it.id }) { ver ->
                            val st = TransactionStatus.fromRaw(ver.status)
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${ver.referenceNo} • ${ver.productName}", fontWeight = FontWeight.Bold)
                                        StatusPill(st.label, stockoraLavenderChipBg(), stockoraLavenderTextColor())
                                    }
                                    Text("System: ${ver.systemStock} | Counted: ${ver.countedStock} | Variance: ${ver.variance}", style = MaterialTheme.typography.bodySmall)
                                    ver.reason?.let { Text("Reason: $it", style = MaterialTheme.typography.bodySmall) }
                                    if (st == TransactionStatus.PENDING_APPROVAL && snapshot.canManageCycleCounts) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = { onApproveCycleCount(ver, true) }, modifier = Modifier.weight(1f)) {
                                                Text("Approve & Adjust")
                                            }
                                            OutlinedButton(onClick = { onApproveCycleCount(ver, false) }, modifier = Modifier.weight(1f)) {
                                                Text("Reject")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            HorizontalDivider()
                            Text("Unified Stock Movement Ledger (${snapshot.stockMovements.size})", fontWeight = FontWeight.Bold)
                        }
                        items(snapshot.stockMovements.take(30), key = { it.id }) { mov ->
                            ListItem(
                                headlineContent = { Text("${mov.productName} (${mov.movementType})", fontWeight = FontWeight.SemiBold) },
                                supportingContent = {
                                    Text("In +${mov.qtyIn} / Out -${mov.qtyOut} | ${mov.previousStock} -> ${mov.newStock} | Ref ${mov.referenceNo}")
                                },
                                trailingContent = {
                                    Text(
                                        mov.createdAt?.toDate()?.time?.let { AttendanceCalculator.formatDubaiDateYmd(it) } ?: "",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRegisterItemDialog && snapshot.products.isNotEmpty()) {
        RegisterTrackedItemDialog(
            company = company,
            products = snapshot.products,
            locations = snapshot.locations,
            onDismiss = { showRegisterItemDialog = false },
            onSave = { item ->
                showRegisterItemDialog = false
                onRegisterTrackedItem(item)
            }
        )
    }

    replaceQrTarget?.let { item ->
        var newQr by remember { mutableStateOf("QR-${UUID.randomUUID().toString().take(8).uppercase()}") }
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { replaceQrTarget = null },
            title = { Text("Replace QR on ${item.itemId}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Old QR '${item.activeQrCode}' will be retired permanently and blocked from future scans.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = newQr, onValueChange = { newQr = it }, label = { Text("New Unique QR Code *") }, singleLine = true)
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Audit Reason (min 3 chars) *") })
                }
            },
            confirmButton = {
                Button(
                    enabled = newQr.isNotBlank() && reason.trim().length >= 3,
                    onClick = {
                        val target = item
                        replaceQrTarget = null
                        onReplaceItemQr(target, newQr.trim(), reason.trim())
                    }
                ) { Text("Replace & Retire Old") }
            },
            dismissButton = { TextButton(onClick = { replaceQrTarget = null }) { Text("Cancel") } }
        )
    }

    cycleCountTarget?.let { prod ->
        var countedStr by remember { mutableStateOf(prod.stockQuantity.toString()) }
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { cycleCountTarget = null },
            title = { Text("Cycle Count: ${prod.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("System Stock: ${prod.stockQuantity} ${prod.unitOfMeasure}")
                    OutlinedTextField(
                        value = countedStr,
                        onValueChange = { countedStr = it },
                        label = { Text("Physical Counted Qty") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Count Remarks / Reason") })
                }
            },
            confirmButton = {
                val qty = countedStr.toLongOrNull() ?: 0L
                Button(
                    onClick = {
                        cycleCountTarget = null
                        onSubmitCycleCount(prod, qty, prod.warehouseId, null, reason.trim().takeIf { it.isNotBlank() })
                    }
                ) { Text("Submit for Approval") }
            },
            dismissButton = { TextButton(onClick = { cycleCountTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ScannedResolutionActionCard(
    company: CompanyDoc,
    resolution: ScanResolution,
    snapshot: WorkspaceSnapshot,
    onStockDelta: (ProductDoc, StockMovementType, Long, String?, String?, Boolean, String?, String?) -> Unit,
    onTransitionItem: (TrackedItemDoc, TrackedItemStatus, String?, String?, String?) -> Unit,
    onReplaceQr: (TrackedItemDoc) -> Unit
) {
    when (resolution) {
        is ScanResolution.UnknownCode -> {
            Surface(shape = MaterialTheme.shapes.medium, color = stockoraDangerBg(), modifier = Modifier.fillMaxWidth()) {
                Text("Scan Alert: ${resolution.reason}", color = stockoraDangerColor(), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(14.dp))
            }
        }
        is ScanResolution.MatchedProduct -> {
            val prod = snapshot.products.firstOrNull { it.id == resolution.product.id } ?: resolution.product
            var qtyStr by remember { mutableStateOf("1") }
            var overrideReason by remember { mutableStateOf("") }
            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.5.dp, LemonYellow)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scanned Product: ${prod.name}", fontWeight = FontWeight.Bold)
                    Text(
                        "SKU: ${prod.sku} • On Hand: ${prod.stockQuantity} ${prod.unitOfMeasure}${prod.warehouseId?.let { locId -> snapshot.locations.firstOrNull { it.id == locId }?.let { " • ${it.name}" } } ?: ""}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    val expiry = StockInventoryLogic.classifyExpiry(prod.expiryDateEpochMs)
                    if (expiry != com.example.domain.logic.ExpiryAlertState.NONE) {
                        StatusPill(
                            expiry.label,
                            if (expiry == com.example.domain.logic.ExpiryAlertState.EXPIRED) stockoraDangerBg() else stockoraWarningBg(),
                            if (expiry == com.example.domain.logic.ExpiryAlertState.EXPIRED) stockoraDangerColor() else stockoraWarningColor()
                        )
                    }
                    if (snapshot.isCompanyAdmin) {
                        OutlinedTextField(
                            value = qtyStr,
                            onValueChange = { qtyStr = it },
                            label = { Text("Admin Manual Stock Qty") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                        val qty = (qtyStr.toLongOrNull() ?: 1L).coerceAtLeast(1L)
                        if (prod.stockQuantity - qty < 0) {
                            OutlinedTextField(value = overrideReason, onValueChange = { overrideReason = it }, label = { Text("Admin Negative-Stock Override Reason") })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onStockDelta(prod, StockMovementType.QR_SCAN_OP, qty, null, prod.warehouseId, false, null, "Admin Smart Scan +$qty")
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Stock IN (+$qty)") }
                            OutlinedButton(
                                onClick = {
                                    val needsOverride = prod.stockQuantity - qty < 0 && overrideReason.isNotBlank()
                                    onStockDelta(prod, StockMovementType.SALE_OUT, -qty, prod.warehouseId, null, needsOverride, overrideReason.takeIf { it.isNotBlank() }, "Admin Smart Scan -$qty")
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Issue (-$qty)") }
                        }
                    } else if (!snapshot.isViewOnlyOwner) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onStockDelta(prod, StockMovementType.QR_SCAN_OP, 1L, null, prod.warehouseId, false, null, "Staff QR Scan (+1)")
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Record Scan (+1)") }
                            OutlinedButton(
                                enabled = prod.stockQuantity >= 1L,
                                onClick = {
                                    onStockDelta(prod, StockMovementType.SALE_OUT, -1L, prod.warehouseId, null, false, null, "Staff Dispatch Scan (-1)")
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Dispatch (-1)") }
                        }
                    }
                }
            }
        }
        is ScanResolution.MatchedTrackedItem -> {
            val item = snapshot.trackedItems.firstOrNull { it.id == resolution.item.id } ?: resolution.item
            Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.5.dp, stockoraSuccessColor())) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scanned Physical Item: ${item.itemId}", fontWeight = FontWeight.Bold)
                    Text("${item.productName} • Active QR: ${item.activeQrCode} • Status: ${item.status}", style = MaterialTheme.typography.bodySmall)
                    if (!snapshot.isViewOnlyOwner) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf(TrackedItemStatus.FULL, TrackedItemStatus.EMPTY, TrackedItemStatus.IN_TRANSIT, TrackedItemStatus.DELIVERED)) { st ->
                                Button(onClick = { onTransitionItem(item, st, item.currentLocationId, item.currentLocationName, item.vehicleId) }) {
                                    Text(st.label)
                                }
                            }
                        }
                    }
                    if (snapshot.canReplaceItemQr) {
                        OutlinedButton(onClick = { onReplaceQr(item) }) { Text("Replace Damaged/Lost QR") }
                    }
                }
            }
        }
    }
}

@Composable
private fun RegisterTrackedItemDialog(
    company: CompanyDoc,
    products: List<ProductDoc>,
    locations: List<LocationDoc>,
    onDismiss: () -> Unit,
    onSave: (TrackedItemDoc) -> Unit
) {
    var selectedProd by remember { mutableStateOf(products.first()) }
    var selectedLoc by remember { mutableStateOf(locations.firstOrNull()) }
    var qrCode by remember { mutableStateOf("ITM-${UUID.randomUUID().toString().take(8).uppercase()}") }
    var serial by remember { mutableStateOf("") }
    var vehicle by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Register Physical Item QR") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select Product:", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(products, key = { it.id }) { p ->
                        FilterChip(selected = selectedProd.id == p.id, onClick = { selectedProd = p }, label = { Text(p.name) })
                    }
                }
                OutlinedTextField(value = qrCode, onValueChange = { qrCode = it }, label = { Text("Unique Active QR Code *") }, singleLine = true)
                OutlinedTextField(value = serial, onValueChange = { serial = it }, label = { Text("Serial / Cylinder No.") }, singleLine = true)
                OutlinedTextField(value = vehicle, onValueChange = { vehicle = it }, label = { Text("Vehicle ID (Optional)") }, singleLine = true)
                if (locations.isNotEmpty()) {
                    Text("Location:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(locations, key = { it.id }) { l ->
                            FilterChip(selected = selectedLoc?.id == l.id, onClick = { selectedLoc = l }, label = { Text(l.name) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = qrCode.isNotBlank(),
                onClick = {
                    onSave(
                        TrackedItemDoc(
                            companyId = company.id,
                            itemId = "ITM-${qrCode.takeLast(6).uppercase()}",
                            activeQrCode = qrCode.trim(),
                            productId = selectedProd.id,
                            productSku = selectedProd.sku,
                            productName = selectedProd.name,
                            serialNumber = serial.trim().takeIf { it.isNotBlank() },
                            currentLocationId = selectedLoc?.id,
                            currentLocationName = selectedLoc?.name,
                            vehicleId = vehicle.trim().takeIf { it.isNotBlank() },
                            status = TrackedItemStatus.AVAILABLE.name
                        )
                    )
                }
            ) { Text("Register QR Item") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
