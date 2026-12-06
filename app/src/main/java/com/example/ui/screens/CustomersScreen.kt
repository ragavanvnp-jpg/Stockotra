package com.example.ui.screens

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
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
import com.example.core.export.ReportTable
import com.example.domain.logic.SalesBillingCalculator
import com.example.domain.model.*
import com.example.ui.components.EmptyStateView
import com.example.ui.components.KpiMetricCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.*
import com.example.ui.viewmodel.WorkspaceSnapshot
import java.util.Date

@Composable
fun CustomersScreen(
    snapshot: WorkspaceSnapshot,
    onBack: () -> Unit,
    onSaveCustomer: (CustomerDoc) -> Unit,
    onOpenSalesBilling: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler { onBack() }
    val company = snapshot.activeCompany ?: return
    val context = LocalContext.current
    val canManage = snapshot.canManageSalesAndCustomers

    var search by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") } // ALL, RECEIVABLE, ACTIVE
    var editingCustomer by remember { mutableStateOf<CustomerDoc?>(null) }
    var selectedProfile by remember { mutableStateOf<CustomerDoc?>(null) }

    val filtered = remember(snapshot.customers, search, filterMode) {
        snapshot.customers.filter { c ->
            val matchesQuery = search.isBlank() ||
                c.name.contains(search, ignoreCase = true) ||
                c.customerCode.contains(search, ignoreCase = true) ||
                (c.mobile?.contains(search, ignoreCase = true) == true) ||
                (c.vatTrnNumber?.contains(search, ignoreCase = true) == true)
            val matchesFilter = when (filterMode) {
                "RECEIVABLE" -> c.currentBalance > 0.01
                "ACTIVE" -> c.active
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    val totalReceivable = remember(snapshot.customers) { snapshot.customers.sumOf { it.currentBalance.coerceAtLeast(0.0) } }
    val totalInvoiced = remember(snapshot.customers) { snapshot.customers.sumOf { it.totalInvoiced } }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Customer Master & AR", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("customers_back")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (canManage) {
                        IconButton(
                            onClick = { editingCustomer = CustomerDoc(companyId = company.id) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("add_customer_button")
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = "Add customer")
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
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (snapshot.isViewOnlyOwner) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = stockoraLavenderChipBg(),
                        border = BorderStroke(1.dp, ElectricLavender.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Owner Monitoring Mode: View customer TRNs, credit limits, aging buckets & export statements.",
                            style = MaterialTheme.typography.bodySmall,
                            color = stockoraLavenderTextColor(),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KpiMetricCard(
                        title = "Total Invoiced",
                        value = formatMoney(totalInvoiced, company.currencyCode),
                        subtitle = "${snapshot.customers.size} customer accounts",
                        icon = Icons.AutoMirrored.Filled.ReceiptLong,
                        accentColor = ElectricLavender,
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                    KpiMetricCard(
                        title = "Receivable (AR)",
                        value = formatMoney(totalReceivable, company.currencyCode),
                        subtitle = "${snapshot.countOverdueInvoices()} overdue invoice(s)",
                        icon = Icons.Default.AccountBalanceWallet,
                        accentColor = if (totalReceivable > 0.0) stockoraWarningColor() else stockoraSuccessColor(),
                        highlightValue = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search name, customer code, mobile, VAT TRN") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("customer_search_input")
                )
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ALL" to "All", "RECEIVABLE" to "Balance Due", "ACTIVE" to "Active").forEach { (key, label) ->
                        item {
                            FilterChip(selected = filterMode == key, onClick = { filterMode = key }, label = { Text(label) })
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateView(
                        title = "No customers found",
                        hint = "Create retail, wholesale, or corporate customers with UAE VAT TRN, credit limit, and delivery addresses.",
                        actionLabel = if (canManage) "Add Customer" else null,
                        onAction = if (canManage) { { editingCustomer = CustomerDoc(companyId = company.id) } } else null
                    )
                }
            } else {
                items(filtered, key = { it.id }) { cust ->
                    val creditExceeded = cust.creditLimit > 0.0 && cust.currentBalance > cust.creditLimit
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                        shadowElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth().clickable { selectedProfile = cust }
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${cust.customerCode} • ${cust.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        listOfNotNull(cust.customerType, cust.mobile, cust.vatTrnNumber?.let { "TRN: $it" }).joinToString(" • "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = if (!cust.active) "Inactive" else if (creditExceeded) "Over Limit" else cust.customerType,
                                    containerColor = if (!cust.active || creditExceeded) stockoraDangerBg() else stockoraSuccessBg(),
                                    contentColor = if (!cust.active || creditExceeded) stockoraDangerColor() else stockoraSuccessColor()
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Balance: ${formatMoney(cust.currentBalance, company.currencyCode)}",
                                    fontWeight = FontWeight.Bold,
                                    color = if (cust.currentBalance > 0.01) stockoraWarningColor() else stockoraSuccessColor()
                                )
                                Text(
                                    "Terms: Net ${cust.paymentTermsDays}d • Limit ${formatMoney(cust.creditLimit, company.currencyCode)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { selectedProfile = cust }) { Text("Profile & Aging") }
                                if (canManage) {
                                    FilledTonalButton(onClick = { editingCustomer = cust }) { Text("Edit") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingCustomer?.let { init ->
        CustomerEditDialog(
            companyId = company.id,
            initial = init,
            onDismiss = { editingCustomer = null },
            onSave = { c -> onSaveCustomer(c); editingCustomer = null }
        )
    }

    selectedProfile?.let { cust ->
        CustomerProfileDialog(
            company = company,
            customer = cust,
            orders = snapshot.salesOrders.filter { it.customerId == cust.id },
            payments = snapshot.payments.filter { it.customerId == cust.id },
            deliveries = snapshot.deliveries.filter { it.customerId == cust.id },
            onDismiss = { selectedProfile = null },
            onOpenSalesBilling = {
                selectedProfile = null
                onOpenSalesBilling()
            },
            onExportStatement = { asExcel ->
                val aging = SalesBillingCalculator.calculateCustomerAging(cust, snapshot.salesOrders)
                val custOrders = snapshot.salesOrders.filter { it.customerId == cust.id }
                val custPayments = snapshot.payments.filter { it.customerId == cust.id }
                val rows = buildList {
                    custOrders.forEach { o ->
                        add(
                            listOf(
                                DateFormat.format("yyyy-MM-dd", Date(o.issueEpochMs)).toString(),
                                o.docNumber,
                                SalesDocType.fromRaw(o.docType).label,
                                formatMoney(o.grandTotal, company.currencyCode),
                                formatMoney(o.grandTotal - o.paidAmount, company.currencyCode)
                            )
                        )
                    }
                    custPayments.forEach { p ->
                        add(
                            listOf(
                                DateFormat.format("yyyy-MM-dd", Date(p.paymentEpochMs)).toString(),
                                p.receiptNumber,
                                PaymentEntryKind.fromRaw(p.entryKind).label,
                                formatMoney(p.amount, company.currencyCode),
                                p.method
                            )
                        )
                    }
                }
                val table = ReportTable(
                    title = "Customer Statement - ${cust.name}",
                    subtitle = "Code: ${cust.customerCode} • TRN: ${cust.vatTrnNumber ?: "N/A"}",
                    headers = listOf("Date", "Doc #", "Type", "Amount", "Open / Method"),
                    rows = rows.ifEmpty { listOf(listOf("-", "-", "No transactions", "0.00", "-")) },
                    summaryItems = listOf(
                        "Total Outstanding" to formatMoney(aging.totalOutstanding, company.currencyCode),
                        "Current" to formatMoney(aging.currentAmount, company.currencyCode),
                        "1-30d" to formatMoney(aging.days1To30, company.currencyCode),
                        "31-60d" to formatMoney(aging.days31To60, company.currencyCode),
                        "61-90d" to formatMoney(aging.days61To90, company.currencyCode),
                        "90+d" to formatMoney(aging.days90Plus, company.currencyCode)
                    )
                )
                val res = if (asExcel) {
                    ReportExporter.exportCsv(context, company, table, asExcelCompatible = true)
                } else {
                    ReportExporter.exportBrandedPdf(context, company, table)
                }
                res.onSuccess { f ->
                    ReportExporter.shareFile(
                        context,
                        f,
                        if (asExcel) "application/vnd.ms-excel" else "application/pdf",
                        "Statement - ${cust.name}"
                    )
                }.onFailure { err ->
                    onShowMessage(err.localizedMessage ?: "Export failed.")
                }
            }
        )
    }
}

@Composable
private fun CustomerEditDialog(
    companyId: String,
    initial: CustomerDoc,
    onDismiss: () -> Unit,
    onSave: (CustomerDoc) -> Unit
) {
    var code by remember { mutableStateOf(initial.customerCode) }
    var name by remember { mutableStateOf(initial.name) }
    var contact by remember { mutableStateOf(initial.contactPerson.orEmpty()) }
    var mobile by remember { mutableStateOf(initial.mobile.orEmpty()) }
    var whatsapp by remember { mutableStateOf(initial.whatsapp.orEmpty()) }
    var email by remember { mutableStateOf(initial.email.orEmpty()) }
    var billingAddr by remember { mutableStateOf(initial.billingAddress.orEmpty()) }
    var deliveryAddr by remember { mutableStateOf(initial.deliveryAddress.orEmpty()) }
    var trn by remember { mutableStateOf(initial.vatTrnNumber.orEmpty()) }
    var custType by remember { mutableStateOf(initial.customerType) }
    var termsText by remember { mutableStateOf(initial.paymentTermsDays.toString()) }
    var creditLimitText by remember { mutableStateOf(initial.creditLimit.toString()) }
    var openingBalText by remember { mutableStateOf(initial.openingBalance.toString()) }
    var active by remember { mutableStateOf(initial.active) }
    var notes by remember { mutableStateOf(initial.notes.orEmpty()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Add Customer" else "Edit ${initial.name}", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = code, onValueChange = { code = it.uppercase() }, label = { Text("Customer Code") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = trn, onValueChange = { trn = it }, label = { Text("VAT / TRN") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMsg = null },
                    label = { Text("Customer Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("customer_name_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = mobile, onValueChange = { mobile = it }, label = { Text("Mobile") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = whatsapp, onValueChange = { whatsapp = it }, label = { Text("WhatsApp") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = contact, onValueChange = { contact = it }, label = { Text("Contact Person") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = billingAddr, onValueChange = { billingAddr = it }, label = { Text("Billing Address") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = deliveryAddr, onValueChange = { deliveryAddr = it }, label = { Text("Delivery Address") }, modifier = Modifier.fillMaxWidth())

                Text("Customer Type", style = MaterialTheme.typography.labelLarge)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("RETAIL", "WHOLESALE", "CORPORATE", "VIP").forEach { t ->
                        FilterChip(selected = custType == t, onClick = { custType = t }, label = { Text(t) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = termsText,
                        onValueChange = { termsText = it.filter(Char::isDigit) },
                        label = { Text("Terms (days)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = creditLimitText,
                        onValueChange = { creditLimitText = it },
                        label = { Text("Credit Limit") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (initial.id.isBlank()) {
                    OutlinedTextField(
                        value = openingBalText,
                        onValueChange = { openingBalText = it },
                        label = { Text("Opening Balance") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = active, onCheckedChange = { active = it })
                    Text("Active Customer Account")
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                errorMsg?.let { Text(it, color = stockoraDangerColor(), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                modifier = Modifier.testTag("customer_save_submit"),
                onClick = {
                    if (name.isBlank()) {
                        errorMsg = "Customer name is required."
                        return@Button
                    }
                    val openBal = openingBalText.toDoubleOrNull() ?: initial.openingBalance
                    onSave(
                        initial.copy(
                            companyId = companyId,
                            customerCode = code.trim().ifBlank { "CUS-${System.currentTimeMillis() % 10000}" },
                            name = name.trim(),
                            contactPerson = contact.trim().ifBlank { null },
                            mobile = mobile.trim().ifBlank { null },
                            whatsapp = whatsapp.trim().ifBlank { null },
                            email = email.trim().ifBlank { null },
                            billingAddress = billingAddr.trim().ifBlank { null },
                            deliveryAddress = deliveryAddr.trim().ifBlank { null },
                            vatTrnNumber = trn.trim().ifBlank { null },
                            customerType = custType,
                            paymentTermsDays = (termsText.toIntOrNull() ?: 30).coerceIn(0, 365),
                            creditLimit = (creditLimitText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0),
                            openingBalance = openBal,
                            currentBalance = if (initial.id.isBlank()) openBal else initial.currentBalance,
                            active = active,
                            notes = notes.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Save Customer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CustomerProfileDialog(
    company: CompanyDoc,
    customer: CustomerDoc,
    orders: List<SalesOrderDoc>,
    payments: List<PaymentDoc>,
    deliveries: List<DeliveryDoc>,
    onDismiss: () -> Unit,
    onOpenSalesBilling: () -> Unit,
    onExportStatement: (asExcel: Boolean) -> Unit
) {
    val aging = remember(customer, orders) { SalesBillingCalculator.calculateCustomerAging(customer, orders) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${customer.name} (${customer.customerCode})", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("AR Aging Summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AgingRow("Current (Not Overdue)", formatMoney(aging.currentAmount, company.currencyCode))
                        AgingRow("1–30 Days Overdue", formatMoney(aging.days1To30, company.currencyCode))
                        AgingRow("31–60 Days Overdue", formatMoney(aging.days31To60, company.currencyCode))
                        AgingRow("61–90 Days Overdue", formatMoney(aging.days61To90, company.currencyCode))
                        AgingRow("90+ Days Overdue", formatMoney(aging.days90Plus, company.currencyCode))
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        AgingRow("Total Outstanding", formatMoney(aging.totalOutstanding, company.currencyCode), bold = true)
                    }
                }
                Text("Activity Summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Invoices/Orders: ${orders.size} • Payments: ${payments.size} • Deliveries: ${deliveries.size}",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onExportStatement(false) }, modifier = Modifier.weight(1f)) {
                        Text("Statement PDF")
                    }
                    OutlinedButton(onClick = { onExportStatement(true) }, modifier = Modifier.weight(1f)) {
                        Text("Statement Excel")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onOpenSalesBilling) { Text("Create Invoice / Payment") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun AgingRow(label: String, value: String, bold: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold)
    }
}
