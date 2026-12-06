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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.export.ReportExporter
import com.example.domain.logic.SalesBillingCalculator
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Date

@Composable
fun SalesBillingScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveOrFinalizeOrder: (SalesOrderDoc) -> Unit,
    onRecordPayment: (PaymentDoc) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val canManage = snapshot.canManageSalesAndCustomers
    val canCancel = snapshot.isCompanyAdmin || (!snapshot.isViewOnlyOwner && snapshot.hasPermission(Permission.APPROVE))

    var selectedFilter by remember { mutableStateOf<SalesDocType?>(null) }
    var search by remember { mutableStateOf("") }
    var editingOrder by remember { mutableStateOf<SalesOrderDoc?>(null) }
    var paymentTarget by remember { mutableStateOf<SalesOrderDoc?>(null) }
    var cancelTarget by remember { mutableStateOf<SalesOrderDoc?>(null) }

    val filteredOrders = remember(snapshot.salesOrders, selectedFilter, search) {
        snapshot.salesOrders.filter { o ->
            val matchesType = selectedFilter == null || SalesDocType.fromRaw(o.docType) == selectedFilter
            val matchesSearch = search.isBlank() ||
                o.docNumber.contains(search, ignoreCase = true) ||
                o.customerName.contains(search, ignoreCase = true) ||
                (o.customerTrn?.contains(search, ignoreCase = true) == true)
            matchesType && matchesSearch
        }
    }

    val totalInvoiced = remember(snapshot.salesOrders) {
        snapshot.salesOrders.filter {
            SalesDocType.fromRaw(it.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER)
        }.sumOf { it.grandTotal }
    }
    val totalVat = remember(snapshot.salesOrders) {
        snapshot.salesOrders.filter {
            SalesDocType.fromRaw(it.docType) in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER)
        }.sumOf { it.vatAmount }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Sales, Billing & UAE VAT", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("sales_billing_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (canManage) {
                        IconButton(
                            onClick = {
                                editingOrder = SalesOrderDoc(
                                    companyId = company.id,
                                    docType = SalesDocType.SALES_INVOICE.name,
                                    vatPercent = company.taxRatePercent,
                                    issueEpochMs = System.currentTimeMillis(),
                                    dueEpochMs = System.currentTimeMillis()
                                )
                            },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("new_sales_doc_button")
                        ) {
                            Icon(Icons.Default.PostAdd, contentDescription = "New sales document")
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
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = stockoraLavenderChipBg(),
                    border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Operational Invoicing & UAE ${company.taxRatePercent}% VAT Tracker (confirm statutory UAE FTA tax compliance independently). Quotations & Orders reserve 0 stock; Invoices/Delivery Orders deduct stock once.",
                        style = MaterialTheme.typography.labelSmall,
                        color = stockoraLavenderTextColor(),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KpiMetricCard(
                        title = "Billed Sales",
                        value = formatMoney(totalInvoiced, company.currencyCode),
                        subtitle = "VAT: ${formatMoney(totalVat, company.currencyCode)}",
                        icon = Icons.Default.PointOfSale,
                        accentColor = ElectricLavender,
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                    KpiMetricCard(
                        title = "Overdue AR",
                        value = "${snapshot.countOverdueInvoices()}",
                        subtitle = "${snapshot.payments.size} payment receipts",
                        icon = Icons.Default.Receipt,
                        accentColor = AmberWarning,
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search Doc #, Customer, VAT TRN") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("sales_search_input")
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = selectedFilter == null, onClick = { selectedFilter = null }, label = { Text("All (${snapshot.salesOrders.size})") })
                    }
                    items(SalesDocType.entries) { docType ->
                        FilterChip(selected = selectedFilter == docType, onClick = { selectedFilter = docType }, label = { Text(docType.label) })
                    }
                }
            }

            if (canManage) {
                item {
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SalesDocType.QUOTATION to "New Quotation",
                            SalesDocType.SALES_ORDER to "New Sales Order",
                            SalesDocType.SALES_INVOICE to "New Tax Invoice",
                            SalesDocType.DELIVERY_ORDER to "New Delivery Order",
                            SalesDocType.SALES_RETURN to "Sales Return",
                            SalesDocType.CREDIT_NOTE to "Credit Note"
                        ).forEach { (dt, label) ->
                            FilledTonalButton(onClick = {
                                editingOrder = SalesOrderDoc(
                                    companyId = company.id,
                                    docType = dt.name,
                                    vatPercent = company.taxRatePercent,
                                    issueEpochMs = System.currentTimeMillis(),
                                    dueEpochMs = System.currentTimeMillis()
                                )
                            }) { Text(label) }
                        }
                    }
                }
            }

            if (filteredOrders.isEmpty()) {
                item {
                    EmptyStateView(
                        title = "No sales documents yet",
                        hint = "Create Quotations, Sales Orders, UAE VAT Tax Invoices, Delivery Orders, Sales Returns, or Credit Notes.",
                        actionLabel = if (canManage) "Create Tax Invoice" else null,
                        onAction = if (canManage) {
                            {
                                editingOrder = SalesOrderDoc(
                                    companyId = company.id,
                                    docType = SalesDocType.SALES_INVOICE.name,
                                    vatPercent = company.taxRatePercent,
                                    issueEpochMs = System.currentTimeMillis(),
                                    dueEpochMs = System.currentTimeMillis()
                                )
                            }
                        } else null
                    )
                }
            } else {
                items(filteredOrders, key = { it.id }) { order ->
                    val docEnum = SalesDocType.fromRaw(order.docType)
                    val balance = (order.grandTotal - order.paidAmount).coerceAtLeast(0.0)
                    val linkedCustomer = snapshot.customers.firstOrNull { it.id == order.customerId }
                    val docPayments = snapshot.payments.filter { it.salesOrderId == order.id }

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
                                    Text("${order.docNumber} • ${docEnum.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${order.customerName} • ${DateFormat.format("yyyy-MM-dd", Date(order.issueEpochMs))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = if (docEnum == SalesDocType.CANCELLED) "CANCELLED" else order.paymentStatus,
                                    containerColor = when {
                                        docEnum == SalesDocType.CANCELLED -> stockoraDangerBg()
                                        order.paymentStatus == "PAID" -> stockoraSuccessBg()
                                        order.paymentStatus == "PARTIAL" -> stockoraWarningBg()
                                        else -> stockoraLavenderChipBg()
                                    },
                                    contentColor = when {
                                        docEnum == SalesDocType.CANCELLED -> stockoraDangerColor()
                                        order.paymentStatus == "PAID" -> stockoraSuccessColor()
                                        order.paymentStatus == "PARTIAL" -> stockoraWarningColor()
                                        else -> stockoraLavenderTextColor()
                                    }
                                )
                            }

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Total: ${formatMoney(order.grandTotal, company.currencyCode)} (VAT ${formatMoney(order.vatAmount, company.currencyCode)})",
                                    fontWeight = FontWeight.Bold,
                                    color = stockoraHighlightTextColor()
                                )
                                Text(
                                    if (order.stockDeducted) "Stock Deducted" else "0 Stock Impact",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (order.stockDeducted) stockoraSuccessColor() else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (balance > 0.01 && docEnum in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER)) {
                                Text(
                                    "Balance Due: ${formatMoney(balance, company.currencyCode)} (Paid: ${formatMoney(order.paidAmount, company.currencyCode)})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = stockoraWarningColor()
                                )
                            }
                            order.cancellationReason?.let {
                                Text("Cancellation Reason: $it", style = MaterialTheme.typography.labelSmall, color = stockoraDangerColor())
                            }

                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (canManage && docEnum in setOf(SalesDocType.QUOTATION, SalesDocType.SALES_ORDER)) {
                                    Button(onClick = {
                                        val converted = order.copy(
                                            id = "",
                                            docNumber = "",
                                            docType = SalesDocType.SALES_INVOICE.name,
                                            linkedSourceDocId = order.id,
                                            issueEpochMs = System.currentTimeMillis(),
                                            dueEpochMs = System.currentTimeMillis() + order.paymentTermsDays * 86400000L,
                                            paidAmount = 0.0,
                                            paymentStatus = "UNPAID",
                                            stockDeducted = false
                                        )
                                        onSaveOrFinalizeOrder(converted)
                                    }) { Text("Convert -> Invoice") }
                                }
                                if (canManage && docEnum in setOf(SalesDocType.SALES_INVOICE, SalesDocType.DELIVERY_ORDER)) {
                                    FilledTonalButton(onClick = { paymentTarget = order }) { Text("Payment / Refund") }
                                }
                                OutlinedButton(onClick = {
                                    ReportExporter.exportSalesDocumentPdf(
                                        context = context,
                                        company = company,
                                        order = order,
                                        customer = linkedCustomer,
                                        payments = docPayments,
                                        simplified = false
                                    ).onSuccess { f ->
                                        ReportExporter.shareFile(context, f, "application/pdf", "${order.docNumber}.pdf")
                                    }.onFailure { err -> onShowMessage(err.localizedMessage ?: "PDF failed.") }
                                }) { Text("Tax PDF") }
                                OutlinedButton(onClick = {
                                    ReportExporter.exportSalesDocumentPdf(
                                        context = context,
                                        company = company,
                                        order = order,
                                        customer = linkedCustomer,
                                        payments = docPayments,
                                        simplified = true
                                    ).onSuccess { f ->
                                        ReportExporter.shareFile(context, f, "application/pdf", "${order.docNumber}_simplified.pdf")
                                    }.onFailure { err -> onShowMessage(err.localizedMessage ?: "PDF failed.") }
                                }) { Text("Simplified PDF") }
                                if (canCancel && docEnum != SalesDocType.CANCELLED) {
                                    TextButton(onClick = { cancelTarget = order }) { Text("Cancel", color = stockoraDangerColor()) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingOrder?.let { init ->
        SalesDocBuilderDialog(
            company = company,
            initial = init,
            customers = snapshot.customers.filter { it.active },
            products = snapshot.products.filter { it.active },
            locations = snapshot.locations,
            vehicles = snapshot.vehicles.filter { it.active },
            onDismiss = { editingOrder = null },
            onSave = { doc -> onSaveOrFinalizeOrder(doc); editingOrder = null }
        )
    }

    paymentTarget?.let { ord ->
        RecordCustomerPaymentDialog(
            company = company,
            order = ord,
            accounts = snapshot.financeAccounts.filter { it.active },
            onDismiss = { paymentTarget = null },
            onSubmit = { pay -> onRecordPayment(pay); paymentTarget = null }
        )
    }

    cancelTarget?.let { ord ->
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("Cancel ${ord.docNumber}?", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Provide an audit reason for cancelling this sales document.")
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("Cancellation Reason *") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = reason.trim().length >= 3,
                    onClick = {
                        onSaveOrFinalizeOrder(
                            ord.copy(
                                docType = SalesDocType.CANCELLED.name,
                                cancellationReason = reason.trim()
                            )
                        )
                        cancelTarget = null
                    }
                ) { Text("Confirm Cancel") }
            },
            dismissButton = { TextButton(onClick = { cancelTarget = null }) { Text("Back") } }
        )
    }
}

@Composable
private fun SalesDocBuilderDialog(
    company: CompanyDoc,
    initial: SalesOrderDoc,
    customers: List<CustomerDoc>,
    products: List<ProductDoc>,
    locations: List<LocationDoc>,
    vehicles: List<VehicleDoc>,
    onDismiss: () -> Unit,
    onSave: (SalesOrderDoc) -> Unit
) {
    var selectedType by remember { mutableStateOf(SalesDocType.fromRaw(initial.docType)) }
    var selectedCustomer by remember { mutableStateOf<CustomerDoc?>(customers.firstOrNull { it.id == initial.customerId }) }
    var selectedLocation by remember { mutableStateOf(locations.firstOrNull()) }
    var selectedVehicle by remember { mutableStateOf<VehicleDoc?>(null) }
    var paymentMethod by remember { mutableStateOf(PaymentMethodType.fromRaw(initial.paymentMethod)) }
    var discountText by remember { mutableStateOf("0") }
    var vatPctText by remember { mutableStateOf(initial.vatPercent.toString()) }
    var paidNowText by remember { mutableStateOf("0") }
    var notes by remember { mutableStateOf(initial.notes.orEmpty()) }

    val lineItems = remember { mutableStateListOf<SalesLineItem>() }
    var pickerProduct by remember { mutableStateOf(products.firstOrNull()) }
    var pickerQtyText by remember { mutableStateOf("1") }
    var pickerPriceText by remember { mutableStateOf((products.firstOrNull()?.sellingPrice ?: 0.0).toString()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val vatPct = vatPctText.toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: company.taxRatePercent
    val orderDisc = discountText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val paidNow = paidNowText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val totals = SalesBillingCalculator.calculateOrderTotals(lineItems, orderDisc, vatPct, paidNow)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create ${selectedType.label}", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Document Type", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        SalesDocType.QUOTATION, SalesDocType.SALES_ORDER, SalesDocType.SALES_INVOICE,
                        SalesDocType.DELIVERY_ORDER, SalesDocType.SALES_RETURN, SalesDocType.CREDIT_NOTE
                    ).forEach { dt ->
                        FilterChip(selected = selectedType == dt, onClick = { selectedType = dt }, label = { Text(dt.label) })
                    }
                }

                Text("Customer", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedCustomer == null, onClick = { selectedCustomer = null }, label = { Text("Walk-In Customer") })
                    customers.forEach { c ->
                        FilterChip(selected = selectedCustomer?.id == c.id, onClick = { selectedCustomer = c }, label = { Text("${c.name} (${c.customerCode})") })
                    }
                }

                Text("Payment Method", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaymentMethodType.entries.forEach { pm ->
                        FilterChip(selected = paymentMethod == pm, onClick = { paymentMethod = pm }, label = { Text(pm.label) })
                    }
                }

                if (vehicles.isNotEmpty()) {
                    Text("Dispatch Vehicle (Optional)", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = selectedVehicle == null, onClick = { selectedVehicle = null }, label = { Text("Store Counter") })
                        vehicles.forEach { v ->
                            FilterChip(selected = selectedVehicle?.id == v.id, onClick = { selectedVehicle = v }, label = { Text(v.registrationNumber) })
                        }
                    }
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add Line Item", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            products.forEach { p ->
                                FilterChip(
                                    selected = pickerProduct?.id == p.id,
                                    onClick = {
                                        pickerProduct = p
                                        pickerPriceText = p.sellingPrice.toString()
                                    },
                                    label = { Text("${p.name} (Stk:${p.stockQuantity})") }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = pickerQtyText,
                                onValueChange = { pickerQtyText = it.filter(Char::isDigit) },
                                label = { Text("Qty") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f).testTag("sales_line_qty_input")
                            )
                            OutlinedTextField(
                                value = pickerPriceText,
                                onValueChange = { pickerPriceText = it },
                                label = { Text("Unit Price") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        FilledTonalButton(
                            enabled = pickerProduct != null,
                            modifier = Modifier.fillMaxWidth().testTag("sales_add_line_button"),
                            onClick = {
                                val p = pickerProduct ?: return@FilledTonalButton
                                val q = (pickerQtyText.toLongOrNull() ?: 0L).coerceAtLeast(1L)
                                val pr = (pickerPriceText.toDoubleOrNull() ?: p.sellingPrice).coerceAtLeast(0.0)
                                lineItems.add(
                                    SalesBillingCalculator.computeLineItem(
                                        productId = p.id,
                                        productSku = p.sku,
                                        productName = p.name,
                                        quantity = q,
                                        unitPrice = pr,
                                        discountAmount = 0.0,
                                        vatPercent = vatPct
                                    )
                                )
                                errorMsg = null
                            }
                        ) { Text("+ Add Line Item (${lineItems.size} added)") }
                    }
                }

                lineItems.forEachIndexed { idx, line ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${line.productName} x${line.quantity} = ${formatMoney(line.lineTotal, company.currencyCode)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { lineItems.removeAt(idx) }) { Text("Remove", color = stockoraDangerColor()) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = discountText, onValueChange = { discountText = it }, label = { Text("Discount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = vatPctText, onValueChange = { vatPctText = it }, label = { Text("VAT %") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = paidNowText, onValueChange = { paidNowText = it }, label = { Text("Paid Now") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = stockoraLavenderChipBg(),
                    border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(
                            "Subtotal: ${formatMoney(totals.subtotal, company.currencyCode)} • VAT: ${formatMoney(totals.vatAmount, company.currencyCode)} • Grand Total: ${formatMoney(totals.grandTotal, company.currencyCode)}",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodySmall,
                            color = stockoraHighlightTextColor()
                        )
                    }
                }

                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes / Terms") }, modifier = Modifier.fillMaxWidth())
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("sales_save_submit"),
                onClick = {
                    if (lineItems.isEmpty()) {
                        errorMsg = "Add at least one line item."
                        return@Button
                    }
                    val now = System.currentTimeMillis()
                    val terms = selectedCustomer?.paymentTermsDays ?: if (paymentMethod == PaymentMethodType.CREDIT) 30 else 0
                    onSave(
                        initial.copy(
                            companyId = company.id,
                            docType = selectedType.name,
                            customerId = selectedCustomer?.id,
                            customerName = selectedCustomer?.name ?: "Walk-In Customer",
                            customerTrn = selectedCustomer?.vatTrnNumber,
                            customerAddress = selectedCustomer?.deliveryAddress ?: selectedCustomer?.billingAddress,
                            warehouseId = selectedLocation?.id,
                            vehicleId = selectedVehicle?.id,
                            vehicleRegNo = selectedVehicle?.registrationNumber,
                            paymentMethod = paymentMethod.name,
                            paymentTermsDays = terms,
                            issueEpochMs = now,
                            dueEpochMs = now + terms * 86400000L,
                            subtotal = totals.subtotal,
                            discountTotal = totals.discountTotal,
                            taxableAmount = totals.taxableAmount,
                            vatPercent = vatPct,
                            vatAmount = totals.vatAmount,
                            grandTotal = totals.grandTotal,
                            paidAmount = totals.grandTotal - totals.balanceDue,
                            paymentStatus = totals.paymentStatus,
                            items = lineItems.toList(),
                            notes = notes.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Save & Issue") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RecordCustomerPaymentDialog(
    company: CompanyDoc,
    order: SalesOrderDoc,
    accounts: List<FinanceAccountDoc>,
    onDismiss: () -> Unit,
    onSubmit: (PaymentDoc) -> Unit
) {
    val openDue = (order.grandTotal - order.paidAmount).coerceAtLeast(0.0)
    var kind by remember { mutableStateOf(PaymentEntryKind.RECEIPT) }
    var method by remember { mutableStateOf(PaymentMethodType.CASH) }
    var amountText by remember { mutableStateOf(String.format(java.util.Locale.US, "%.2f", openDue)) }
    var extRef by remember { mutableStateOf("") }
    var selectedAccount by remember { mutableStateOf(accounts.firstOrNull()) }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Payment for ${order.docNumber}", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Open Due: ${formatMoney(openDue, company.currencyCode)}", fontWeight = FontWeight.Bold, color = stockoraHighlightTextColor())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaymentEntryKind.entries.forEach { k ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaymentMethodType.entries.filter { it != PaymentMethodType.CREDIT }.forEach { m ->
                        FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m.label) })
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = extRef,
                    onValueChange = { extRef = it },
                    label = { Text("Bank Ref / Cheque # / POS Auth Code (No Card # or CVV)") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (accounts.isNotEmpty()) {
                    Text("Deposit / Refund Account", style = MaterialTheme.typography.labelLarge)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { acc ->
                            FilterChip(selected = selectedAccount?.id == acc.id, onClick = { selectedAccount = acc }, label = { Text(acc.accountName) })
                        }
                    }
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            val amt = amountText.toDoubleOrNull() ?: 0.0
            Button(
                enabled = amt > 0.0,
                onClick = {
                    onSubmit(
                        PaymentDoc(
                            companyId = company.id,
                            entryKind = kind.name,
                            method = method.name,
                            customerId = order.customerId,
                            customerName = order.customerName,
                            salesOrderId = order.id,
                            salesDocNumber = order.docNumber,
                            financeAccountId = selectedAccount?.id,
                            amount = amt,
                            externalRef = extRef.trim().ifBlank { null },
                            paymentEpochMs = System.currentTimeMillis(),
                            notes = notes.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Post ${kind.label}") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
