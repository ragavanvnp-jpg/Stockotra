package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import coil.compose.AsyncImage
import com.example.domain.logic.PurchaseCalculator
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.UUID

@Composable
fun SmartPurchaseScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveOrReceivePo: (
        po: PurchaseOrderDoc,
        allowNegativeOverride: Boolean,
        negativeOverrideReason: String?
    ) -> Unit,
    onRecordSupplierPayment: (supplierId: String, poId: String, amount: Double, notes: String?) -> Unit,
    onOpenPurchaseCompanies: () -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    var statusFilter by remember { mutableStateOf<PurchaseStatus?>(null) }
    var editingPo by remember { mutableStateOf<PurchaseOrderDoc?>(null) }
    var detailPo by remember { mutableStateOf<PurchaseOrderDoc?>(null) }
    var receivingPo by remember { mutableStateOf<PurchaseOrderDoc?>(null) }

    val filtered = remember(snapshot.purchaseOrders, statusFilter) {
        snapshot.purchaseOrders.filter { po ->
            statusFilter == null || po.status == statusFilter?.name
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Smart Purchase Orders", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onOpenPurchaseCompanies) { Text("Suppliers") }
                    if (snapshot.canManagePurchasesAndSuppliers) {
                        IconButton(
                            onClick = {
                                val firstSup = snapshot.suppliers.firstOrNull()
                                editingPo = PurchaseOrderDoc(
                                    companyId = company.id,
                                    poNumber = "PO-${UUID.randomUUID().toString().take(5).uppercase()}",
                                    status = PurchaseStatus.PURCHASE_ORDER.name,
                                    supplierId = firstSup?.id.orEmpty(),
                                    supplierName = firstSup?.companyName.orEmpty(),
                                    vatPercent = company.taxRatePercent,
                                    warehouseId = snapshot.locations.firstOrNull()?.id,
                                    warehouseName = snapshot.locations.firstOrNull()?.name
                                )
                            },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("new_po_button")
                        ) {
                            Icon(Icons.Default.AddShoppingCart, contentDescription = "Create Purchase Order")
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = stockoraLavenderChipBg(),
                    border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Stock Invariant: Draft & Purchase Order documents never modify stock. Inventory updates only on Partial/Full Receiving or Purchase Return.",
                        style = MaterialTheme.typography.bodySmall,
                        color = stockoraLavenderTextColor(),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text("All (${snapshot.purchaseOrders.size})") })
                    }
                    items(PurchaseStatus.entries) { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { statusFilter = st },
                            label = { Text(st.label) }
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateView(
                        title = "No Purchase Documents",
                        hint = if (snapshot.suppliers.isEmpty()) "Add a Purchase Company first, then create multi-line Purchase Orders or Direct Receives."
                        else "Create a Purchase Draft, Purchase Order, or Receive stock from a supplier.",
                        actionLabel = if (snapshot.suppliers.isEmpty()) "Add Supplier" else if (snapshot.canManagePurchasesAndSuppliers) "New Purchase Order" else null,
                        onAction = {
                            if (snapshot.suppliers.isEmpty()) onOpenPurchaseCompanies()
                            else editingPo = PurchaseOrderDoc(
                                companyId = company.id,
                                poNumber = "PO-${UUID.randomUUID().toString().take(5).uppercase()}",
                                supplierId = snapshot.suppliers.first().id,
                                supplierName = snapshot.suppliers.first().companyName,
                                vatPercent = company.taxRatePercent
                            )
                        }
                    )
                }
            } else {
                items(filtered, key = { it.id }) { po ->
                    val st = PurchaseStatus.fromRaw(po.status)
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { detailPo = po },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(po.poNumber, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                StatusPill(
                                    text = st.label,
                                    containerColor = when (st) {
                                        PurchaseStatus.RECEIVED -> stockoraSuccessBg()
                                        PurchaseStatus.PARTIALLY_RECEIVED -> stockoraWarningBg()
                                        PurchaseStatus.RETURNED, PurchaseStatus.CANCELLED -> stockoraDangerBg()
                                        else -> stockoraLavenderChipBg()
                                    },
                                    contentColor = when (st) {
                                        PurchaseStatus.RECEIVED -> stockoraSuccessColor()
                                        PurchaseStatus.PARTIALLY_RECEIVED -> stockoraWarningColor()
                                        PurchaseStatus.RETURNED, PurchaseStatus.CANCELLED -> stockoraDangerColor()
                                        else -> stockoraLavenderTextColor()
                                    }
                                )
                            }
                            Text("${po.supplierName}${po.supplierInvoiceNo?.let { " • Inv #$it" } ?: ""}", style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${po.items.size} items • ${po.paymentStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatMoney(po.grandTotal, company.currencyCode), fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
                            }
                        }
                    }
                }
            }
        }
    }

    detailPo?.let { po ->
        val st = PurchaseStatus.fromRaw(po.status)
        var returnReason by remember { mutableStateOf("") }
        var showReturnConfirm by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { detailPo = null },
            title = { Text("${po.poNumber} • ${st.label}", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Supplier: ${po.supplierName}")
                    Text("Invoice No: ${po.supplierInvoiceNo ?: "-"}")
                    Text("Warehouse: ${po.warehouseName ?: "-"}")
                    if (!po.invoiceAttachmentRef.isNullOrBlank()) {
                        AsyncImage(
                            model = po.invoiceAttachmentRef,
                            contentDescription = "Supplier invoice attachment",
                            modifier = Modifier.fillMaxWidth().height(120.dp)
                        )
                    }
                    HorizontalDivider()
                    po.items.forEach { line ->
                        Text(
                            "• ${line.productName} (${line.productSku}): Ord ${line.orderedQty} / Rec ${line.receivedQty} @ ${formatMoney(line.unitCost, company.currencyCode)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    HorizontalDivider()
                    Text("Subtotal: ${formatMoney(po.subtotal, company.currencyCode)}")
                    Text("VAT (${po.vatPercent}%): ${formatMoney(po.vatAmount, company.currencyCode)}")
                    Text("Grand Total: ${formatMoney(po.grandTotal, company.currencyCode)}", fontWeight = FontWeight.Bold)
                    Text("Paid: ${formatMoney(po.paidAmount, company.currencyCode)} (${po.paymentStatus})")
                    if (showReturnConfirm) {
                        OutlinedTextField(
                            value = returnReason,
                            onValueChange = { returnReason = it },
                            label = { Text("Return Reason / Negative Override Reason") }
                        )
                        Button(
                            onClick = {
                                detailPo = null
                                onSaveOrReceivePo(
                                    po.copy(status = PurchaseStatus.RETURNED.name),
                                    snapshot.isCompanyAdmin && returnReason.isNotBlank(),
                                    returnReason.takeIf { it.isNotBlank() }
                                )
                            }
                        ) { Text("Confirm Purchase Return") }
                    }
                }
            },
            confirmButton = {
                if (snapshot.canManagePurchasesAndSuppliers) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (st == PurchaseStatus.DRAFT || st == PurchaseStatus.PURCHASE_ORDER || st == PurchaseStatus.PARTIALLY_RECEIVED) {
                            Button(onClick = {
                                detailPo = null
                                receivingPo = po
                            }) { Text("Receive") }
                        }
                        if (st == PurchaseStatus.RECEIVED && !showReturnConfirm) {
                            OutlinedButton(onClick = { showReturnConfirm = true }) { Text("Return") }
                        }
                        if (st == PurchaseStatus.DRAFT || st == PurchaseStatus.PURCHASE_ORDER) {
                            TextButton(onClick = {
                                detailPo = null
                                editingPo = po
                            }) { Text("Edit") }
                        }
                    }
                } else {
                    TextButton(onClick = { detailPo = null }) { Text("Close") }
                }
            },
            dismissButton = {
                if (snapshot.canManagePurchasesAndSuppliers) {
                    TextButton(onClick = { detailPo = null }) { Text("Close") }
                }
            }
        )
    }

    receivingPo?.let { po ->
        ReceivePurchaseDialog(
            po = po,
            onDismiss = { receivingPo = null },
            onConfirmReceive = { updatedPo ->
                receivingPo = null
                onSaveOrReceivePo(updatedPo, false, null)
            }
        )
    }

    editingPo?.let { po ->
        PurchaseOrderEditorDialog(
            company = company,
            initial = po,
            suppliers = snapshot.suppliers,
            products = snapshot.products,
            locations = snapshot.locations,
            existingPos = snapshot.purchaseOrders,
            isAdmin = snapshot.isCompanyAdmin,
            onDismiss = { editingPo = null },
            onSave = { finalPo ->
                editingPo = null
                onSaveOrReceivePo(finalPo, false, null)
            }
        )
    }
}

@Composable
private fun ReceivePurchaseDialog(
    po: PurchaseOrderDoc,
    onDismiss: () -> Unit,
    onConfirmReceive: (PurchaseOrderDoc) -> Unit
) {
    val qtyMap = remember(po) {
        mutableStateMapOf<String, String>().apply {
            po.items.forEach { put(it.productId, it.orderedQty.toString()) }
        }
    }
    var invoiceNo by remember { mutableStateOf(po.supplierInvoiceNo ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Receive ${po.poNumber}", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = invoiceNo, onValueChange = { invoiceNo = it }, label = { Text("Supplier Invoice Number") }, singleLine = true)
                po.items.forEach { line ->
                    OutlinedTextField(
                        value = qtyMap[line.productId] ?: line.orderedQty.toString(),
                        onValueChange = { qtyMap[line.productId] = it },
                        label = { Text("${line.productName} (Ord: ${line.orderedQty}, Prev Rec: ${line.receivedQty})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val updatedLines = po.items.map { line ->
                        val rec = (qtyMap[line.productId]?.toLongOrNull() ?: line.orderedQty).coerceIn(0L, line.orderedQty)
                        line.copy(receivedQty = rec)
                    }
                    val allReceived = updatedLines.all { it.receivedQty >= it.orderedQty }
                    val anyReceived = updatedLines.any { it.receivedQty > 0L }
                    val nextStatus = when {
                        allReceived -> PurchaseStatus.RECEIVED
                        anyReceived -> PurchaseStatus.PARTIALLY_RECEIVED
                        else -> PurchaseStatus.fromRaw(po.status)
                    }
                    onConfirmReceive(po.copy(status = nextStatus.name, supplierInvoiceNo = invoiceNo.trim(), items = updatedLines))
                }
            ) { Text("Confirm Receive") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PurchaseOrderEditorDialog(
    company: CompanyDoc,
    initial: PurchaseOrderDoc,
    suppliers: List<SupplierDoc>,
    products: List<ProductDoc>,
    locations: List<LocationDoc>,
    existingPos: List<PurchaseOrderDoc>,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onSave: (PurchaseOrderDoc) -> Unit
) {
    var poNumber by remember { mutableStateOf(initial.poNumber) }
    var selectedSup by remember { mutableStateOf(suppliers.firstOrNull { it.id == initial.supplierId } ?: suppliers.firstOrNull()) }
    var selectedWh by remember { mutableStateOf(locations.firstOrNull { it.id == initial.warehouseId } ?: locations.firstOrNull()) }
    var invoiceNo by remember { mutableStateOf(initial.supplierInvoiceNo ?: "") }
    var vatPctStr by remember { mutableStateOf(initial.vatPercent.toString()) }
    var discStr by remember { mutableStateOf(initial.discountTotal.toString()) }
    var paidStr by remember { mutableStateOf(initial.paidAmount.toString()) }
    var attachmentUri by remember { mutableStateOf(initial.invoiceAttachmentRef ?: "") }
    var dupOverrideReason by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(PurchaseStatus.fromRaw(initial.status)) }
    val lines = remember { mutableStateListOf<PurchaseLineItem>().apply { addAll(initial.items) } }

    var addProd by remember { mutableStateOf(products.firstOrNull()) }
    var addQty by remember { mutableStateOf("10") }
    var addCost by remember { mutableStateOf(products.firstOrNull()?.costPrice?.toString() ?: "0") }

    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { attachmentUri = it.toString() }
    }

    val isDupInvoice = remember(selectedSup, invoiceNo, existingPos) {
        selectedSup != null && PurchaseCalculator.isDuplicateSupplierInvoice(existingPos, selectedSup!!.id, invoiceNo, initial.id)
    }

    val totals = remember(lines.toList(), discStr, vatPctStr, paidStr) {
        PurchaseCalculator.calculateTotals(
            items = lines,
            orderDiscount = discStr.toDoubleOrNull() ?: 0.0,
            vatPercent = vatPctStr.toDoubleOrNull() ?: company.taxRatePercent,
            paidAmount = paidStr.toDoubleOrNull() ?: 0.0
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Purchase Order Builder", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = poNumber, onValueChange = { poNumber = it }, label = { Text("PO Number") }, singleLine = true)

                if (suppliers.isNotEmpty()) {
                    Text("Supplier:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(suppliers, key = { it.id }) { sup ->
                            FilterChip(
                                selected = selectedSup?.id == sup.id,
                                onClick = { selectedSup = sup },
                                label = { Text(sup.companyName) }
                            )
                        }
                    }
                }
                if (locations.isNotEmpty()) {
                    Text("Warehouse:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(locations, key = { it.id }) { loc ->
                            FilterChip(
                                selected = selectedWh?.id == loc.id,
                                onClick = { selectedWh = loc },
                                label = { Text(loc.name) }
                            )
                        }
                    }
                }

                OutlinedTextField(value = invoiceNo, onValueChange = { invoiceNo = it }, label = { Text("Supplier Invoice No.") }, singleLine = true)
                if (isDupInvoice) {
                    Surface(shape = MaterialTheme.shapes.small, color = stockoraDangerBg()) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Duplicate supplier invoice detected!", color = stockoraDangerColor(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                            if (isAdmin) {
                                OutlinedTextField(value = dupOverrideReason, onValueChange = { dupOverrideReason = it }, label = { Text("Admin Override Reason *") })
                            }
                        }
                    }
                }

                Text("Document Mode:", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(PurchaseStatus.DRAFT, PurchaseStatus.PURCHASE_ORDER, PurchaseStatus.RECEIVED)) { mode ->
                        FilterChip(selected = status == mode, onClick = { status = mode }, label = { Text(mode.label) })
                    }
                }

                HorizontalDivider()
                Text("Add Product Line:", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                if (products.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(products, key = { it.id }) { prod ->
                            FilterChip(
                                selected = addProd?.id == prod.id,
                                onClick = {
                                    addProd = prod
                                    addCost = prod.costPrice.toString()
                                },
                                label = { Text(prod.name) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = addQty,
                            onValueChange = { addQty = it },
                            label = { Text("Qty") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = addCost,
                            onValueChange = { addCost = it },
                            label = { Text("Cost") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val p = addProd ?: return@Button
                                val q = (addQty.toLongOrNull() ?: 1L).coerceAtLeast(1L)
                                val c = (addCost.toDoubleOrNull() ?: p.costPrice).coerceAtLeast(0.0)
                                val vatPct = vatPctStr.toDoubleOrNull() ?: company.taxRatePercent
                                lines.add(
                                    PurchaseCalculator.computeLineItem(
                                        productId = p.id,
                                        productSku = p.sku,
                                        productName = p.name,
                                        orderedQty = q,
                                        receivedQty = 0L,
                                        unitCost = c,
                                        discountAmount = 0.0,
                                        taxPercent = vatPct
                                    )
                                )
                            }
                        ) { Text("Add") }
                    }
                }

                lines.forEachIndexed { idx, line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${line.productName} x${line.orderedQty} = ${formatMoney(line.lineTotal, company.currencyCode)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { lines.removeAt(idx) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove line")
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = discStr, onValueChange = { discStr = it }, label = { Text("Discount") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = vatPctStr, onValueChange = { vatPctStr = it }, label = { Text("VAT %") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = paidStr, onValueChange = { paidStr = it }, label = { Text("Paid") }, modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = { attachmentPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (attachmentUri.isBlank()) "Attach Invoice Image (Photo Picker)" else "Invoice Image Attached ✓")
                }
                Text("Grand Total: ${formatMoney(totals.grandTotal, company.currencyCode)} (${totals.paymentStatus})", fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
            }
        },
        confirmButton = {
            val dupOk = !isDupInvoice || (isAdmin && dupOverrideReason.trim().length >= 3)
            Button(
                enabled = selectedSup != null && lines.isNotEmpty() && dupOk,
                onClick = {
                    val sup = selectedSup ?: return@Button
                    onSave(
                        initial.copy(
                            poNumber = poNumber.trim(),
                            supplierInvoiceNo = invoiceNo.trim(),
                            status = status.name,
                            supplierId = sup.id,
                            supplierName = sup.companyName,
                            warehouseId = selectedWh?.id,
                            warehouseName = selectedWh?.name,
                            invoiceAttachmentRef = attachmentUri.trim(),
                            discountTotal = discStr.toDoubleOrNull() ?: 0.0,
                            vatPercent = vatPctStr.toDoubleOrNull() ?: company.taxRatePercent,
                            paidAmount = paidStr.toDoubleOrNull() ?: 0.0,
                            duplicateInvoiceOverrideReason = dupOverrideReason.trim().takeIf { isDupInvoice },
                            items = lines.toList()
                        )
                    )
                }
            ) { Text("Save PO") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
